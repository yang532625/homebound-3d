package homebound;

import com.jme3.app.SimpleApplication;
import com.jme3.material.MatParam;
import com.jme3.material.Material;
import com.jme3.material.RenderState;
import com.jme3.math.ColorRGBA;
import com.jme3.math.FastMath;
import com.jme3.math.Quaternion;
import com.jme3.math.Vector2f;
import com.jme3.math.Vector3f;
import com.jme3.post.filters.DepthOfFieldFilter;
import com.jme3.renderer.Camera;
import com.jme3.renderer.queue.RenderQueue;
import com.jme3.scene.Geometry;
import com.jme3.scene.Mesh;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.scene.VertexBuffer;
import com.jme3.util.BufferUtils;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Map;
import java.util.Random;

/**
 * Cinematic set dressing for the camera director (homebound.gl.CineDirector), layered over the universe and actor
 * renderers without changing them:
 * <ul>
 *   <li>a world-space star sphere and a camera-locked Sun flare that replace the screen-space gameplay sky and
 *       flare while the camera leaves the top-down framing (cross-faded by the "cine weight");</li>
 *   <li>bodies re-oriented from the gameplay viewpoint, so a moving camera sees a fixed globe, not a billboard;</li>
 *   <li>props: the alien swarm, the Hollow Crown and Triton, built from the actors' own meshes and the universe's
 *       own body rigs;</li>
 *   <li>a depth-of-field pass, enabled only during cutscenes.</li>
 * </ul>
 * Everything here is visual: no simulation state is ever written.
 */
public final class G3CScene {
    private final SimpleApplication app;
    private final G3Universe uni;
    private final G3Actors act;
    public final Node root = new Node("g3c");
    private final Node props = new Node("g3c-props");

    // sky + flare
    private final Geometry stars;
    private final Material starMat;
    private final Node flareNode = new Node("g3c-flare");
    private final Material flareMat;
    private Geometry uniFlare;
    private Material uniNeb;
    private final Material[] uniStars = new Material[3];
    private final Vector2f nebOff = new Vector2f(), nebBand = new Vector2f();

    // bodies / props
    private Map<String, G3UBody> rigs;
    private G3ALib lib;
    private final DepthOfFieldFilter dof;
    private boolean dofOn;

    /** The gameplay camera position: bodies keep the face they show in play. */
    private static final Vector3f PLAY_EYE = new Vector3f(640, (Art.H / 2f) / FastMath.tan(15f * FastMath.DEG_TO_RAD), 360);

    @SuppressWarnings("unchecked")
    public G3CScene(SimpleApplication app, G3Universe uni, G3Actors act) {
        this.app = app;
        this.uni = uni;
        this.act = act;
        app.getRootNode().attachChild(root);
        root.attachChild(props);

        starMat = new Material(app.getAssetManager(), "homebound/CineStars.j3md");
        RenderState rs = starMat.getAdditionalRenderState();
        rs.setBlendMode(RenderState.BlendMode.Additive);
        rs.setDepthWrite(false);
        rs.setFaceCullMode(RenderState.FaceCullMode.Off);
        starMat.setFloat("Gain", 0f);
        stars = new Geometry("g3c-stars", starMesh(5200, 77));
        stars.setMaterial(starMat);
        stars.setQueueBucket(RenderQueue.Bucket.Sky);
        stars.setCullHint(Spatial.CullHint.Always);
        root.attachChild(stars);

        flareMat = new Material(app.getAssetManager(), "homebound/G3UFlare.j3md");
        RenderState fr = flareMat.getAdditionalRenderState();
        fr.setBlendMode(RenderState.BlendMode.Additive);
        fr.setDepthWrite(false);
        fr.setDepthTest(false);
        fr.setFaceCullMode(RenderState.FaceCullMode.Off);
        Geometry fq = new Geometry("g3c-flare", flareQuad());
        fq.setMaterial(flareMat);
        fq.setQueueBucket(RenderQueue.Bucket.Transparent);
        fq.setCullHint(Spatial.CullHint.Never);
        flareNode.attachChild(fq);
        flareNode.setCullHint(Spatial.CullHint.Always);
        root.attachChild(flareNode);

        for (Spatial s : uni.root.getChildren()) {
            if (s.getName().equals("g3u-flare")) uniFlare = (Geometry) s;
            if (s instanceof Node n && n.getName().equals("g3u-sky")) {
                for (Spatial c : n.getChildren()) if (c instanceof Geometry g && g.getName().equals("g3u-nebula")) uniNeb = g.getMaterial();
            }
        }
        try {
            java.lang.reflect.Field f = G3Universe.class.getDeclaredField("rigs");
            f.setAccessible(true);
            rigs = (Map<String, G3UBody>) f.get(uni);
        } catch (Exception e) { rigs = null; System.out.println("G3C: no body rigs (" + e + ")"); }
        try {
            java.lang.reflect.Field f = G3Actors.class.getDeclaredField("lib");
            f.setAccessible(true);
            lib = (G3ALib) f.get(act);
        } catch (Exception e) { lib = null; System.out.println("G3C: no actor lib (" + e + ")"); }

        dof = new DepthOfFieldFilter();
        dof.setFocusDistance(400f);
        dof.setFocusRange(600f);
        dof.setBlurScale(1.4f);
        dof.setEnabled(false);
        uni.addHdrFilter(dof);
    }

    // ================================================================================================ per frame
    private final Vector3f tmp = new Vector3f(), tmp2 = new Vector3f(), lastFwd = new Vector3f(0, -1, 0), lastLeft = new Vector3f(-1, 0, 0);

    /**
     * Called after the universe and actors have synced this frame. w = cine weight (0 = exact gameplay look, 1 =
     * full cinematic sky/flare); world may be null.
     */
    public void after(World world, float w, float tpf) {
        Camera cam = app.getCamera();
        // --- the screen-space gameplay sky fades out, the world-space star sphere fades in
        for (Spatial s : uni.root.getChildren()) {
            if (s instanceof Node n && n.getName().equals("g3u-sky")) {
                int k = 0;
                for (Spatial c : n.getChildren()) if (c instanceof Geometry g && g.getName().startsWith("g3u-stars") && k < 3) uniStars[k++] = g.getMaterial();
            }
        }
        float gw = 1f - smooth(0.05f, 0.6f, w);
        for (Material m : uniStars) if (m != null) m.setFloat("Gain", gw);
        // a Sun in frame (close to it) washes the faint stars out, as on a real exposure
        starMat.setFloat("Gain", (1f - gw) * (1f - 0.75f * sunGlare));
        stars.setCullHint(gw < 0.999f ? Spatial.CullHint.Never : Spatial.CullHint.Always);
        float pxW = cam.getWidth() * (cam.getViewPortRight() - cam.getViewPortLeft()), pxH = cam.getHeight() * (cam.getViewPortTop() - cam.getViewPortBottom());
        starMat.setVector2("Px", new Vector2f(2f / Math.max(1, pxW), 2f / Math.max(1, pxH)));
        starMat.setFloat("PxScale", Math.max(0.75f, pxH / ViewExtent.y / 720f));   // per px of the 16:9 frame

        // --- the nebula is a screen-space backdrop: pan it with the camera's rotation so it reads as far away
        Vector3f fwd = cam.getDirection(), left = cam.getLeft(), up = cam.getUp();
        if (w > 0.001f) {
            // logical px per unit of tan: the frame's half height (360) spans the frustum's top / extent
            float tanTop = cam.getFrustumTop() / cam.getFrustumNear();
            float focal = 360f * ViewExtent.y / (tanTop > 0 ? tanTop : 0.26f);
            // angular step since last frame about the camera's up (pan) and left (tilt) axes
            float yaw = tmp.set(lastFwd).crossLocal(fwd).dot(up);
            float pitch = tmp.set(lastFwd).crossLocal(fwd).dot(left);
            nebOff.addLocal(-yaw * focal, -pitch * focal);
        } else {
            nebOff.multLocal(Math.max(0, 1 - tpf * 3));
        }
        nebOff.x = Math.max(-2600, Math.min(2600, nebOff.x));
        nebOff.y = Math.max(-2600, Math.min(2600, nebOff.y));
        lastFwd.set(fwd);
        lastLeft.set(left);
        if (uniNeb != null && (nebOff.x != 0 || nebOff.y != 0)) {
            MatParam o = uniNeb.getParam("Offset"), b = uniNeb.getParam("BandOffset");
            if (o != null) { Vector2f v = (Vector2f) o.getValue(); uniNeb.setVector2("Offset", new Vector2f(v.x + nebOff.x, v.y + nebOff.y)); }
            if (b != null) { Vector2f v = (Vector2f) b.getValue(); uniNeb.setVector2("BandOffset", new Vector2f(v.x + nebOff.x * 0.5f, v.y + nebOff.y * 0.5f)); }
        }

        // --- Sun flare: the gameplay flare is a screen-space layout, the cinematic one tracks the real Sun direction
        syncFlare(cam, w);

        // --- bodies keep their gameplay face while the camera moves around them
        if (w > 0.001f && rigs != null && world != null && !world.bg.transitioning()) {
            for (G3UBody r : rigs.values()) {
                if (r.node.getParent() == null || r == borrowed) continue;
                Spatial globe = r.node.getChild(0);
                r.place(r.node.getLocalTranslation().clone(), r.node.getLocalTranslation().clone(), globe.getLocalScale().x, viewFrom(r.node.getLocalTranslation(), globe.getLocalScale().x), G3Universe.SUN_DIR, sunColor());
            }
        }
        // borrowed body (Triton in the opening)
        if (borrowed != null) {
            if (borrowedOn && borrowed.node.getParent() == null) props.attachChild(borrowed.node);
            if (!borrowedOn) { if (borrowed.node.getParent() == props) borrowed.node.removeFromParent(); borrowed = null; }
            else borrowed.place(borrowPos, borrowPos, borrowR, viewFrom(borrowPos, borrowR), G3Universe.SUN_DIR, sunColor());
        }
        borrowedOn = false;
        if (DEBUG && (dbgT += tpf) > 1f) {
            dbgT = 0;
            StringBuilder sb = new StringBuilder("G3C cam " + cam.getLocation() + " dir " + cam.getDirection() + " w " + w);
            if (rigs != null) for (G3UBody r : rigs.values()) if (r.node.getParent() != null)
                sb.append(" | ").append(r.id).append(" @").append(r.node.getWorldTranslation()).append(" r=").append(r.node.getChild(0).getLocalScale().x)
                        .append(" cull=").append(r.node.getChild(0).getCullHint()).append(" parent=").append(r.node.getParent().getName()).append(" pc=").append(r.node.getParent().getCullHint());
            System.out.println(sb);
        }

        // --- props visibility (each prop must be requested every frame)
        for (int i = 0; i < swarm.length; i++) if (swarm[i] != null) swarm[i].setCullHint(i < swarmShown ? Spatial.CullHint.Inherit : Spatial.CullHint.Always);
        swarmShown = 0;
        if (crown != null) crown.setCullHint(crownShown ? Spatial.CullHint.Inherit : Spatial.CullHint.Always);
        crownShown = false;
        if (dofOn != dof.isEnabled()) dof.setEnabled(dofOn);
        dofOn = false;
    }

    private static final boolean DEBUG = Boolean.getBoolean("hb.cine.debug");
    private float dbgT;

    private Vector3f sunColor() { ColorRGBA c = uni.sunColor(); return new Vector3f(c.r, c.g, c.b); }

    private float flareBoost = 1f, sunGlare;

    /** Extra cinematic Sun (1 = as in play). */
    /**
     * Where a body's globe should face: the gameplay eye (so its surface does not swim while the camera moves), turned
     * only as far as needed toward the real camera so the whole visible cap stays on the globe's camera-facing mesh.
     */
    private Vector3f viewFrom(Vector3f c, float radius) {
        Vector3f dP = PLAY_EYE.subtract(c);
        float lp = dP.length();
        dP.divideLocal(lp);
        Vector3f dC = app.getCamera().getLocation().subtract(c);
        float lc = dC.length();
        dC.divideLocal(lc);
        float maxA = 0.85f * FastMath.asin(Math.min(1f, radius / Math.max(lc, radius)));
        float ang = FastMath.acos(Math.max(-1f, Math.min(1f, dP.dot(dC))));
        if (ang <= maxA) return PLAY_EYE;
        // rotate dC toward dP by maxA (in their common plane; any perpendicular when they are opposite)
        Vector3f perp = dP.subtract(dC.mult(dC.dot(dP)));
        if (perp.lengthSquared() < 1e-6f) perp = dC.cross(Vector3f.UNIT_X);
        perp.normalizeLocal();
        Vector3f out = dC.mult(FastMath.cos(maxA)).addLocal(perp.multLocal(FastMath.sin(maxA)));
        return out.normalizeLocal().multLocal(lp).addLocal(c);
    }

    public void flareBoost(float k) { flareBoost = k; }

    private static final String[] FLARE_P = {"Core", "Glare", "Spikes", "Streak", "Ghosts"};
    private final float[] flareBase = new float[FLARE_P.length];

    private void syncFlare(Camera cam, float w) {
        if (uniFlare == null) return;
        Material um = uniFlare.getMaterial();
        // the play flare is a screen-sized quad laid out for the top-down camera: it must be gone (edges!) as soon as
        // the camera turns; the cinematic flare takes over
        float fw = smooth(0.0f, 0.12f, w);
        if (fw <= 0.001f) { flareNode.setCullHint(Spatial.CullHint.Always); flareBoost = 1f; sunGlare = 0; return; }
        // copy the current (distance-from-the-Sun) look, then fade the gameplay one out
        for (MatParam p : um.getParams()) {
            if (p.getValue() == null) continue;
            flareMat.setParam(p.getName(), p.getVarType(), p.getValue());
        }
        for (int i = 0; i < FLARE_P.length; i++) {
            MatParam p = um.getParam(FLARE_P[i]);
            flareBase[i] = p == null ? 0f : (Float) p.getValue();
            if (p != null) um.setFloat(FLARE_P[i], flareBase[i] * (1 - fw));
        }
        // project the Sun direction to logical screen space (1280x720, y down)
        Vector3f fwd = cam.getDirection(), left = cam.getLeft(), up = cam.getUp(), s = G3Universe.SUN_DIR;
        float z = s.dot(fwd);
        // the frustum covers the whole window: the 16:9 frame plus ViewExtent around it
        float tanY = cam.getFrustumTop() / cam.getFrustumNear(), tanX = cam.getFrustumRight() / cam.getFrustumNear();
        float hx = 640f * ViewExtent.x, hy = 360f * ViewExtent.y;   // logical half size of the view
        float vis = 0;
        Vector2f sp = new Vector2f(-4000, -4000);
        if (z > 0.02f) {
            float x = -s.dot(left) / z, y = s.dot(up) / z;
            sp.set(640 + x / tanX * hx, 360 - y / tanY * hy);
            // fades as the Sun leaves the view (the glare lingers a little past the edge)
            float ox = Math.max(0, Math.abs(sp.x - 640) - hx), oy = Math.max(0, Math.abs(sp.y - 360) - hy);
            vis = 1f - smooth(0f, 700f, (float) Math.hypot(ox, oy));
            vis *= sunOcclusion(cam.getLocation());
        }
        flareMat.setVector2("SunPos", sp);
        sunGlare = vis * smooth(0.05f, 0.5f, flareBase[1]) * fw;
        // cinematic Sun: far out it is a star, so the cutscenes lift the core, glare and streak toward a hero flare
        float h = Math.max(0, Math.min(1, (flareBoost - 1f) / 3f));
        // close to the Sun the play-tuned glare (meant for a Sun off the frame's corner) would wash the frame out
        flareBase[1] = Math.min(flareBase[1], 0.22f);
        float[] hero = {flareBase[0] * (1 + 1.5f * h), Math.max(flareBase[1], 0.035f + 0.11f * h), Math.max(flareBase[2], 0.3f * h),
                Math.max(flareBase[3], 0.02f + 0.05f * h), Math.max(flareBase[4], 0.03f * h)};
        for (int i = 0; i < FLARE_P.length; i++) flareMat.setFloat(FLARE_P[i], hero[i] * fw * vis);
        MatParam cs = flareMat.getParam("CoreSize");
        if (cs != null) flareMat.setFloat("CoreSize", Math.max((Float) cs.getValue(), 1.6f + 2.4f * h));
        MatParam gr = flareMat.getParam("GlareRadius");
        if (gr != null) flareMat.setFloat("GlareRadius", Math.min(130f, Math.max((Float) gr.getValue(), 40f + 90f * h)));
        flareMat.setFloat("Flash", 0f);
        flareNode.setCullHint(vis > 0 ? Spatial.CullHint.Never : Spatial.CullHint.Always);
        flareMat.setVector2("Extent", new Vector2f(ViewExtent.x, ViewExtent.y));
        flareNode.setLocalTranslation(cam.getLocation());
        flareNode.setLocalRotation(cam.getRotation());
        flareNode.setLocalScale(tanX, tanY, 1f);
    }

    /**
     * 1 when the Sun is clear, 0 when a body hides it from the camera, with a soft edge of a fraction of a degree
     * at the limb (the sunrise over Earth).
     */
    private float sunOcclusion(Vector3f eye) {
        float v = 1f;
        Vector3f s = G3Universe.SUN_DIR;
        for (Spatial b : bodiesOnScreen()) {
            Vector3f c = b.getWorldTranslation();
            float r = ((Node) b).getChild(0).getLocalScale().x;
            Vector3f d = c.subtract(eye);
            float dist = d.length();
            if (dist <= r) continue;
            float angC = FastMath.acos(Math.max(-1, Math.min(1, d.dot(s) / dist)));
            float angR = FastMath.asin(Math.min(1, r / dist));
            float edge = (angC - angR) * FastMath.RAD_TO_DEG;   // > 0: clear of the limb
            v = Math.min(v, smooth(-0.15f, 0.55f, edge));
        }
        return v;
    }

    private final java.util.ArrayList<Spatial> onScreen = new java.util.ArrayList<>();

    private java.util.List<Spatial> bodiesOnScreen() {
        onScreen.clear();
        if (rigs != null) for (G3UBody r : rigs.values()) if (r.node.getParent() != null) onScreen.add(r.node);
        return onScreen;
    }

    /** A quad at distance 50 in camera space (+z forward, +x left, +y up) covering a frustum with tan = 1. */
    private static Mesh flareQuad() {
        float d = 50f;
        Mesh m = new Mesh();
        // uv (0,0) = logical top-left
        m.setBuffer(VertexBuffer.Type.Position, 3, new float[]{d, d, d, -d, d, d, -d, -d, d, d, -d, d});
        m.setBuffer(VertexBuffer.Type.TexCoord, 2, new float[]{0, 0, 1, 0, 1, 1, 0, 1});
        m.setBuffer(VertexBuffer.Type.Index, 3, new int[]{0, 1, 2, 0, 2, 3});
        m.updateBound();
        return m;
    }

    // ================================================================================================ anchors
    /** Centre of a shown body (world), or null if it is not on screen. */
    public Vector3f bodyCenter(String id) {
        G3UBody r = rigs == null ? null : rigs.get(id);
        if (r == null || r.node.getParent() == null || r == borrowed) return null;
        return r.node.getLocalTranslation();
    }

    public float bodyRadius(String id) {
        G3UBody r = rigs == null ? null : rigs.get(id);
        if (r == null) return 0;
        return r.node.getChild(0).getLocalScale().x;
    }

    /** The body the universe is settled on (no warp running), else null. */
    public String settledBody(World w) {
        if (w == null || w.bg.transitioning() || w.bg.body() == null) return null;
        return w.bg.body().id;
    }

    // ================================================================================================ props
    private G3UBody borrowed;
    private boolean borrowedOn;
    private final Vector3f borrowPos = new Vector3f();
    private float borrowR;

    /** Shows a second body (e.g. Triton) this frame at a world position and radius. False while it is not ready. */
    public boolean body(String id, Vector3f pos, float radius) {
        if (rigs == null) return false;
        G3UBody r = rigs.get(id);
        if (r == null) return false;
        if (r.node.getParent() != null && r.node.getParent() != props) return false; // the universe is showing it
        borrowed = r;
        borrowedOn = true;
        borrowPos.set(pos);
        borrowR = radius;
        if (r.node.getParent() == null) props.attachChild(r.node);
        return true;
    }

    private final Node[] swarm = new Node[40];
    private int swarmShown;
    private final Material[] swarmMat = new Material[40];
    private final Quaternion q = new Quaternion(), q2 = new Quaternion();

    /** Shows alien drone i this frame at pos, heading (radians, in the XZ plane), pitch, scale, glow 0..1. */
    public void drone(int i, Vector3f pos, float heading, float pitch, float scale, float glow) {
        if (i >= swarm.length || lib == null) return;
        if (swarm[i] == null) {
            Mesh m = lib.mesh("drone");
            if (m == null) return;
            Node n = new Node("g3c-drone" + i);
            Geometry g = new Geometry("g3c-drone", m);
            Material mm = lib.alienTpl.clone();
            G3ALib.bindLights(mm);
            g.setMaterial(mm);
            n.attachChild(g);
            props.attachChild(n);
            swarm[i] = n;
            swarmMat[i] = mm;
        }
        Node n = swarm[i];
        n.setLocalTranslation(pos);
        q.fromAngleNormalAxis(-heading, Vector3f.UNIT_Y);
        q2.fromAngleNormalAxis(pitch, Vector3f.UNIT_Z);
        n.setLocalRotation(q.mult(q2));
        n.setLocalScale(scale);
        swarmMat[i].setFloat("Emis", 0.4f + 1.2f * glow);
        swarmShown = Math.max(swarmShown, i + 1);
    }

    private Node crown, crownRing;
    private Material[] crownMat;
    private boolean crownShown;

    /** Shows the Hollow Crown this frame. spin = ring angle, emis = vein glow 0..2. */
    public void crown(Vector3f pos, float scale, float yaw, float tiltX, float spin, float emis, float glow) {
        if (lib == null) return;
        if (crown == null) {
            for (String k : new String[]{"boss0", "ring", "eye0"}) if (lib.mesh(k) == null) return;
            crown = new Node("g3c-crown");
            crownRing = new Node("g3c-ring");
            crown.attachChild(crownRing);
            crownMat = new Material[3];
            String[] keys = {"boss0", "ring", "eye0"};
            for (int i = 0; i < 3; i++) {
                Geometry g = new Geometry(keys[i], lib.mesh(keys[i]));
                Material m = lib.alienTpl.clone();
                G3ALib.bindLights(m);
                g.setMaterial(m);
                crownMat[i] = m;
                (i == 1 ? crownRing : crown).attachChild(g);
            }
            crownMat[0].setFloat("GlowAmt", 0.55f);
            crownMat[2].setVector3("Rim", Vector3f.ZERO);
            float[] core = G3ALib.lin(Art.GOLD);
            crownMat[1].setVector3("EmisTint", new Vector3f(core[0] * 0.9f, core[1] * 0.9f, core[2] * 0.9f));
            props.attachChild(crown);
        }
        crown.setLocalTranslation(pos);
        crown.setLocalScale(scale);
        crown.setLocalRotation(q.fromAngles(tiltX, -yaw, 0));
        crownRing.setLocalRotation(q2.fromAngleNormalAxis(-spin, Vector3f.UNIT_Y));
        crownMat[0].setFloat("GlowAmt", 0.55f * glow);
        crownMat[1].setFloat("GlowAmt", glow);
        crownMat[2].setFloat("GlowAmt", glow);
        crownMat[0].setFloat("Emis", emis * 0.5f);
        crownMat[1].setFloat("Emis", 0.6f);
        crownMat[2].setFloat("Emis", 0.55f + 0.45f * Math.min(1, emis));
        crownShown = true;
    }

    /** Depth of field this frame (cutscenes only): focus distance and in-focus range, world units. */
    public void dof(float focus, float range, float blur) {
        dofOn = true;
        dof.setFocusDistance(focus);
        dof.setFocusRange(range);
        dof.setBlurScale(blur);
    }

    /** Offsets the whole actor layer (the HALCYON flying in the opening); zero in play. */
    public void actorOffset(Vector3f t, Quaternion r) {
        act.root.setLocalTranslation(t);
        act.root.setLocalRotation(r == null ? Quaternion.IDENTITY : r);
    }

    // ================================================================================================ star sphere
    private static Mesh starMesh(int count, long seed) {
        Random r = new Random(seed);
        FloatBuffer pos = BufferUtils.createFloatBuffer(count * 4 * 3), tc = BufferUtils.createFloatBuffer(count * 4 * 2),
                col = BufferUtils.createFloatBuffer(count * 4 * 4);
        IntBuffer idx = BufferUtils.createIntBuffer(count * 6);
        float[][] corners = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
        // a Milky Way plane: half the stars crowd toward one great circle
        Vector3f bandN = new Vector3f(0.3f, 0.5f, 0.81f).normalizeLocal();
        double magRange = 4.0, k = Math.pow(10, 0.5 * magRange) - 1;
        Vector3f d = new Vector3f();
        for (int i = 0; i < count; i++) {
            double z = r.nextDouble() * 2 - 1, a = r.nextDouble() * Math.PI * 2, s = Math.sqrt(1 - z * z);
            d.set((float) (s * Math.cos(a)), (float) z, (float) (s * Math.sin(a)));
            if (i % 2 == 0) { // pull toward the band
                float h = d.dot(bandN);
                float squeeze = (float) (0.12 + 0.25 * r.nextDouble());
                d.subtractLocal(bandN.mult(h * (1 - squeeze))).normalizeLocal();
            }
            double dm = Math.log10(1 + r.nextDouble() * k) / 0.5;
            double flux = 2.2 * Math.pow(10, -0.4 * (magRange - dm)) + 0.02;
            double bright = 1 - dm / magRange;
            double T = bright < 0.15 ? (r.nextDouble() < 0.5 ? 9000 + r.nextDouble() * 15000 : 3600 + r.nextDouble() * 2500)
                    : 3400 + r.nextDouble() * 6500;
            float[] c = G3USky.blackbody(T);
            double l = 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
            float size = (float) (1.6 + 2.6 * Math.sqrt(flux / 2.2));
            for (int v = 0; v < 4; v++) {
                pos.put(d.x).put(d.y).put(d.z);
                tc.put(corners[v][0]).put(corners[v][1]);
                for (int ch = 0; ch < 3; ch++) col.put((float) ((l + (c[ch] - l) * 0.7) / Math.max(1e-3, l) * flux));
                col.put(size);
            }
            int b = i * 4;
            idx.put(b).put(b + 1).put(b + 2).put(b).put(b + 2).put(b + 3);
        }
        Mesh m = new Mesh();
        m.setBuffer(VertexBuffer.Type.Position, 3, pos);
        m.setBuffer(VertexBuffer.Type.TexCoord, 2, tc);
        m.setBuffer(VertexBuffer.Type.Color, 4, col);
        m.setBuffer(VertexBuffer.Type.Index, 3, idx);
        m.setStatic();
        m.updateBound();
        return m;
    }

    static float smooth(float a, float b, float x) {
        float t = Math.max(0, Math.min(1, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }
}
