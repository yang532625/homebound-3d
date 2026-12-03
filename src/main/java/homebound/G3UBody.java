package homebound;

import com.jme3.asset.AssetManager;
import com.jme3.material.Material;
import com.jme3.material.RenderState;
import com.jme3.math.ColorRGBA;
import com.jme3.math.FastMath;
import com.jme3.math.Quaternion;
import com.jme3.math.Vector3f;
import com.jme3.renderer.queue.RenderQueue;
import com.jme3.scene.Geometry;
import com.jme3.scene.Mesh;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.scene.VertexBuffer;
import com.jme3.util.BufferUtils;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * One waypoint body as a true 3D object: a high-poly globe (custom shader over the PlanetTex maps), an additive
 * atmosphere shell, Earth's cloud shell and a ring annulus. The body's local frame faces the camera the way the 2D
 * {@link Sphere} faced the viewer, so axial tilt, ring opening and texture longitudes match the 2D designs.
 */
final class G3UBody {
    final String id;
    final Node node = new Node("g3u-body");
    private final Sphere.Look look;
    private final Planet planet;
    private final Geometry globe, halo, clouds, ring;
    private final Material mGlobe, mHalo, mClouds, mRing;
    private final float gain;
    /** GPU-only spin phase so the signature face shows on arrival (Mars: Tharsis and Valles Marineris). */
    private final float rotOffset;
    private final Vector3f sunK = new Vector3f();

    private static Mesh haloSphere;
    /** Halo shell radius in planet radii (covers the gas, the haze and a detached layer). */
    private float haloScale = 1;

    // ---- cinematic controls (set through G3Universe; applied on every place, whoever calls it)
    /** Earth's city lights, 0..1. */
    float cityLights = 1f;
    /** Multiplier on the limb / twilight scattering (1 = physical calibration). */
    float limbGlow = 1f;
    /** Bloom of the limb glow (0 = none). */
    float limbBloom = 0f;
    /** The globe writes black into the bloom's glow buffer, hiding glowing objects behind it. */
    boolean occlude = true;

    /** Linear colour of sunlight that grazed Earth's atmosphere (sunrise orange-red). */
    private static final Vector3f SUNSET_EARTH = new Vector3f(1.0f, 0.36f, 0.10f);

    /** Per-body limb scattering: haze colour, sunset transmission, forward lobe and Titan's detached haze layer. */
    private static final class Atmo {
        Vector3f mieColor, sunset, detColor = new Vector3f();
        float mie = 0.25f, forward = 0.5f, maxBoost = 6f, detached, detWidth = 0.01f, detStrength;
    }

    private static Atmo atmo(String id, Vector3f halo) {
        Atmo a = new Atmo();
        a.mieColor = halo.clone();
        a.sunset = halo.mult(0.7f);
        switch (id) {
            case "earth":
                // aerosols scatter near-white light; at the terminator they glow with the reddened sunlight
                a.mieColor = new Vector3f(0.55f, 0.6f, 0.7f);
                a.sunset = SUNSET_EARTH.clone();
                a.mie = 0.8f; a.forward = 0.74f; a.maxBoost = 11f;
                break;
            case "titan":
                // thick orange photochemical haze, strongly forward-scattering; the detached layer ~500 km up
                // (0.19 radii in 2005, ~0.12 later) is bluish-violet: small particles scatter the blue
                a.mieColor = new Vector3f(0.85f, 0.48f, 0.16f);
                a.sunset = new Vector3f(0.55f, 0.2f, 0.05f);
                a.mie = 0.7f; a.forward = 0.62f; a.maxBoost = 10f;
                a.detached = 0.065f; a.detWidth = 0.009f; a.detStrength = 0.2f;
                a.detColor = new Vector3f(0.30f, 0.40f, 1.0f);
                break;
            case "mars":
                // dust: strongly forward-scattering, and the famous blue sunset (dust scatters blue forward)
                a.mieColor = new Vector3f(0.85f, 0.55f, 0.38f);
                a.sunset = new Vector3f(0.45f, 0.62f, 1.0f);
                a.mie = 0.6f; a.forward = 0.65f; a.maxBoost = 8f;
                break;
            case "neptune": case "uranus":
                a.mie = 0.2f; a.forward = 0.4f;
                break;
            default: break;
        }
        return a;
    }

    G3UBody(AssetManager am, String id) {
        this.id = id;
        Bodies.Body b = Bodies.get(id);
        this.planet = Background.planet(id, b.radius);
        this.look = planet.look();
        G3UTex.Set tx = G3UTex.get(id);
        this.tex = tx;
        rotOffset = id.equals("mars") ? 1.8f : 0f;
        // very bright worlds (Jupiter's zones, Saturn) are exposed down a little so gameplay keeps the contrast
        gain = Math.max(0.76f, Math.min(1f, 0.30f / Math.max(1e-3f, tx.meanLum)));
        if (G3Universe.DEBUG) System.out.printf("G3U body %s meanLum %.3f gain %.2f%n", id, tx.meanLum, gain);

        mGlobe = new Material(am, "homebound/G3UPlanet.j3md");
        mGlobe.setTexture("ColorMap", tx.color);
        // relief needs the two-channel slope map (Earth's four-channel map carries clouds and lights instead)
        boolean bump = look.bump > 0 && tx.detail != null && tx.detail.getImage().getFormat() == com.jme3.texture.Image.Format.Luminance8Alpha8;
        if (tx.detail != null && (bump || look.earth)) mGlobe.setTexture("DetailMap", tx.detail);
        // the 3D detail map carries true slopes at 2K, so the 2D layer's exaggerated relief is toned down here
        float bumpK = id.equals("moon") ? 0.55f : 0.8f;
        mGlobe.setFloat("Bump", bump ? (float) look.bump * bumpK : 0f);
        mGlobe.setFloat("SlopeScale", tx.slopeScale);
        switch (id) {
            case "jupiter": mGlobe.setFloat("Desat", 0.22f); mGlobe.setFloat("Lift", 0.35f); break;
            case "triton": mGlobe.setFloat("Desat", 0.35f); mGlobe.setFloat("Lift", 0.3f); break;
            case "saturn": mGlobe.setFloat("Desat", 0.3f); mGlobe.setFloat("Lift", 0.2f); break;
            case "mars": mGlobe.setFloat("Desat", 0.3f); mGlobe.setFloat("Lift", 0.25f); break;
            case "titan": mGlobe.setFloat("Desat", 0.45f); mGlobe.setFloat("Lift", 0.2f); break;
            case "uranus": mGlobe.setFloat("Desat", 0.25f); mGlobe.setFloat("Lift", 0.8f); break;
            case "moon": mGlobe.setFloat("Desat", 0.2f); break;
            default: break;
        }
        if (tx.ring != null) {
            mGlobe.setTexture("RingMap", tx.ring);
            mGlobe.setFloat("RingInner", (float) look.rings.inner);
            mGlobe.setFloat("RingOuter", (float) look.rings.outer);
        }
        if (look.earth) {
            mGlobe.setBoolean("Earth", true);
            mGlobe.setVector3("SunsetColor", SUNSET_EARTH);
        }
        if (id.equals("titan")) {
            // Titan's disk is haze, not ground: no limb darkening, light wraps round the terminator
            mGlobe.setFloat("Haze", 0.85f);
            mGlobe.setVector3("EdgeColor", new Vector3f(0.10f, 0.12f, 0.30f));
        }
        mGlobe.setFloat("Soft", (float) Math.max(0.012, look.soft));
        mGlobe.setFloat("Gamma", (float) look.gamma);
        mGlobe.setFloat("Limb", look.limb > 0 ? (float) (look.limb * 1.35) : 0f);
        mGlobe.setVector3("RimColor", G3UTex.lin(look.rimColor));
        mGlobe.setFloat("RimStrength", (float) (id.equals("mars") ? 0.38 : look.rimStrength));
        mGlobe.setFloat("RimPower", (float) look.rimPower);
        mGlobe.setVector3("Ambient", new Vector3f(0.004f, 0.005f, 0.008f));
        mGlobe.setFloat("Grain", look.limb > 0 ? 0.025f : look.earth ? 0f : 0.07f);

        globe = new Geometry("g3u-globe-" + id, tx.mesh);
        globe.setMaterial(mGlobe);
        node.attachChild(globe);

        if (look.haloStrength > 0 && look.haloSize > 0) {
            mHalo = new Material(am, "homebound/G3UHalo.j3md");
            mHalo.setVector3("HaloColor", G3UTex.lin(look.haloColor));
            mHalo.setFloat("HaloSize", (float) look.haloSize);
            mHalo.setFloat("Strength", (float) look.haloStrength * 2.4f * (id.equals("titan") ? 0.75f : 1f));
            Atmo at = atmo(id, G3UTex.lin(look.haloColor));
            mHalo.setVector3("MieColor", at.mieColor);
            mHalo.setVector3("SunsetColor", at.sunset);
            mHalo.setFloat("Mie", at.mie);
            mHalo.setFloat("Forward", at.forward);
            mHalo.setFloat("MaxBoost", at.maxBoost);
            mHalo.setVector3("DetachedColor", at.detColor);
            mHalo.setFloat("Detached", at.detached);
            mHalo.setFloat("DetachedWidth", at.detWidth);
            mHalo.setFloat("DetachedStrength", at.detStrength);
            haloScale = 1 + Math.max((float) look.haloSize * 3.4f, at.detached > 0 ? at.detached + 4 * at.detWidth : 0) + 0.01f;
            RenderState rs = mHalo.getAdditionalRenderState();
            rs.setBlendMode(RenderState.BlendMode.Additive);
            rs.setDepthWrite(false);
            rs.setFaceCullMode(RenderState.FaceCullMode.Front);
            halo = new Geometry("g3u-halo-" + id, haloMesh());
            halo.setMaterial(mHalo);
            halo.setQueueBucket(RenderQueue.Bucket.Transparent);
            halo.setLocalScale(haloScale);
            node.attachChild(halo);
        } else { mHalo = null; halo = null; }

        if (look.earth) {
            mClouds = new Material(am, "homebound/G3UPlanet.j3md");
            mClouds.setTexture("ColorMap", tx.color);
            mClouds.setTexture("DetailMap", tx.detail);
            mClouds.setBoolean("Clouds", true);
            mClouds.setFloat("Soft", 0.09f);
            mClouds.setFloat("Gamma", 0.9f);
            mClouds.setFloat("Limb", 0.25f);
            mClouds.setVector3("SunsetColor", SUNSET_EARTH);
            RenderState rs = mClouds.getAdditionalRenderState();
            rs.setBlendMode(RenderState.BlendMode.Alpha);
            rs.setDepthWrite(false);
            clouds = new Geometry("g3u-clouds", G3UTex.unit());
            clouds.setMaterial(mClouds);
            clouds.setQueueBucket(RenderQueue.Bucket.Transparent);
            clouds.setLocalScale(1.007f);
            node.attachChild(clouds);
        } else { mClouds = null; clouds = null; }

        if (tx.ring != null) {
            Sphere.Rings rg = look.rings;
            mRing = new Material(am, "homebound/G3URing.j3md");
            mRing.setTexture("RingMap", tx.ring);
            mRing.setFloat("Inner", (float) rg.inner);
            mRing.setFloat("Outer", (float) rg.outer);
            mRing.setFloat("Unlit", (float) rg.unlit);
            mRing.setFloat("Gain", id.equals("neptune") ? 0.45f : 1f);
            if (rg.arcs != null) {
                float[] a = new float[16];
                for (int i = 0; i < Math.min(16, rg.arcs.length); i++) a[i] = (float) rg.arcs[i];
                mRing.setParam("Arcs", com.jme3.shader.VarType.FloatArray, a);
                mRing.setInt("ArcCount", rg.arcs.length);
                mRing.setFloat("ArcR0", (float) rg.arcR0);
                mRing.setFloat("ArcR1", (float) rg.arcR1);
                mRing.setFloat("ArcAlpha", (float) rg.arcAlpha);
            }
            RenderState rs = mRing.getAdditionalRenderState();
            rs.setBlendMode(RenderState.BlendMode.Alpha);
            rs.setDepthWrite(false);
            rs.setFaceCullMode(RenderState.FaceCullMode.Off);
            ring = new Geometry("g3u-ring-" + id, annulus((float) rg.inner, (float) rg.outer, 360));
            ring.setMaterial(mRing);
            ring.setQueueBucket(RenderQueue.Bucket.Transparent);
        } else { mRing = null; ring = null; }
        node.setCullHint(Spatial.CullHint.Never);
    }

    private final Vector3f tX = new Vector3f(), tY = new Vector3f(), tZ = new Vector3f(), axis = new Vector3f(),
            front = new Vector3f(), east = new Vector3f(), tmp = new Vector3f();
    private final Quaternion q = new Quaternion();

    /** The body's textures (for the render thread's step-wise upload). */
    final G3UTex.Set tex;

    /**
     * Place and light the body (always opaque). center/radius in world units. The body's orientation (spin axis,
     * which face is shown) is fixed by viewing frameCenter from camPos: pass center for a settled body, or the
     * settled position while it flies past, so it keeps its world orientation and perspective reveals its side.
     */
    void place(Vector3f center, Vector3f frameCenter, float radius, Vector3f camPos, Vector3f sunDir, Vector3f sunColor) {
        float alpha = 1f;
        // view frame of this body: Z toward the camera, X screen-right, Y screen-up (right-handed)
        tZ.set(camPos).subtractLocal(frameCenter).normalizeLocal();
        tX.set(1, 0, 0).subtractLocal(tmp.set(tZ).multLocal(tZ.x)).normalizeLocal();
        tY.set(tZ).crossLocal(tX).normalizeLocal();
        // spin axis from the 2D look (view space: +x right, +y down, +z toward the viewer)
        double t = Math.toRadians(look.tilt), a = Math.toRadians(look.tiltAz);
        float vx = (float) (Math.sin(t) * Math.sin(a)), vy = (float) -Math.cos(t), vz = (float) (Math.sin(t) * Math.cos(a));
        axis.set(tX).multLocal(vx).addLocal(tmp.set(tY).multLocal(-vy)).addLocal(tmp.set(tZ).multLocal(vz)).normalizeLocal();
        front.set(tZ).subtractLocal(tmp.set(axis).multLocal(axis.dot(tZ)));
        if (front.lengthSquared() < 1e-6f) front.set(tY); else front.normalizeLocal();
        east.set(axis).crossLocal(front).normalizeLocal();

        q.fromAxes(tX, tY, tZ);
        node.setLocalTranslation(center);
        globe.setLocalRotation(q);
        globe.setLocalScale(radius);
        float rot = (float) planet.rotation() + rotOffset, cloud = (float) planet.cloudRotation() + rotOffset;
        for (Material m : new Material[]{mGlobe, mClouds}) {
            if (m == null) continue;
            m.setVector3("Axis", axis);
            m.setVector3("East0", east);
            m.setVector3("Front0", front);
            m.setVector3("SunDir", sunDir);
            m.setVector3("SunColor", m == mGlobe ? sunK.set(sunColor).multLocal(gain) : sunColor);
            m.setFloat("Rot", rot);
            m.setFloat("CloudRot", cloud);
            m.setFloat("Alpha", alpha);
        }
        mGlobe.setFloat("Occlude", occlude ? 1f : 0f);
        if (look.earth) {
            mGlobe.setFloat("CityLights", cityLights);
            mGlobe.setFloat("Twilight", limbGlow);
        }
        if (clouds != null) { clouds.setLocalRotation(q); clouds.setLocalScale(radius * 1.007f); }
        if (halo != null) {
            halo.setLocalRotation(q);
            halo.setLocalScale(radius * haloScale);
            mHalo.setFloat("Boost", limbGlow);
            mHalo.setFloat("Glow", limbBloom);
            mHalo.setVector3("SunDir", sunDir);
            mHalo.setVector3("SunColor", sunColor);
            mHalo.setVector3("Center", center);
            mHalo.setFloat("Radius", radius);
            mHalo.setFloat("Alpha", alpha);
        }
        if (ring != null) {
            Vector3f rz = east.cross(axis);
            Quaternion rq = new Quaternion().fromAxes(east, axis, rz);
            ring.setLocalRotation(rq);
            ring.setLocalScale(radius);
            mRing.setVector3("SunDir", sunDir);
            mRing.setVector3("SunColor", sunK.set(sunColor).multLocal(0.5f + 0.5f * gain));
            mRing.setVector3("Axis", axis);
            mRing.setVector3("East0", east);
            mRing.setVector3("Front0", front);
            mRing.setVector3("Center", center);
            mRing.setFloat("Radius", radius);
            mRing.setFloat("Alpha", alpha);
            if (ring.getParent() == null) node.attachChild(ring);
        }
    }

    /** Outer extent in planet radii (rings, halo shell or irregular outline), for keeping the body clear of the frame. */
    float extent() {
        float e = 1.02f;
        if (look.rings != null) e = Math.max(e, (float) look.rings.outer);
        if (halo != null) e = Math.max(e, haloScale);
        if (look.lumps != null) e = Math.max(e, 1.4f);
        return e;
    }

    // ------------------------------------------------------------------ meshes (built off the render thread, see G3UTex)
    static synchronized Mesh haloMesh() {
        if (haloSphere == null) haloSphere = new com.jme3.scene.shape.Sphere(48, 96, 1f);
        return haloSphere;
    }

    /** Unit sphere with its poles on local z (the view axis), so the silhouette is a 192-gon. lumps: 2D outline. */
    static Mesh sphere(double[] lumps) {
        int rings = 96, seg = 192;
        int nv = (rings + 1) * (seg + 1);
        FloatBuffer pos = BufferUtils.createFloatBuffer(nv * 3), nor = BufferUtils.createFloatBuffer(nv * 3);
        for (int i = 0; i <= rings; i++) {
            // concentrate rings near the silhouette (theta ~ 90 deg) where curvature shows
            double u = i / (double) rings;
            double th = Math.PI * (u + 0.3 * Math.sin(2 * Math.PI * u) / (2 * Math.PI));
            double z = Math.cos(th), s = Math.sin(th);
            for (int j = 0; j <= seg; j++) {
                double ph = 2 * Math.PI * j / seg;
                double x = s * Math.cos(ph), y = s * Math.sin(ph);
                double k = 1;
                if (lumps != null) {
                    double phi2d = Math.atan2(-y, x);   // 2D outline angle (screen y down)
                    for (int l = 0; l + 2 < lumps.length; l += 3) k += lumps[l] * Math.cos(lumps[l + 1] * phi2d + lumps[l + 2]);
                    k = 1 + (k - 1) * Math.min(1, s * 1.2); // keep the front cap smooth
                }
                pos.put((float) (x * k)).put((float) (y * k)).put((float) (z * k));
                nor.put((float) x).put((float) y).put((float) z);
            }
        }
        IntBuffer idx = BufferUtils.createIntBuffer(rings * seg * 6);
        for (int i = 0; i < rings; i++) for (int j = 0; j < seg; j++) {
            int a = i * (seg + 1) + j, b = a + seg + 1;
            idx.put(a).put(a + 1).put(b);
            idx.put(b).put(a + 1).put(b + 1);
        }
        Mesh m = new Mesh();
        m.setBuffer(VertexBuffer.Type.Position, 3, pos);
        m.setBuffer(VertexBuffer.Type.Normal, 3, nor);
        m.setBuffer(VertexBuffer.Type.Index, 3, idx);
        m.updateBound();
        fixWinding(m);
        return m;
    }

    /** Make every triangle face outward (counter-clockwise seen from outside). */
    private static void fixWinding(Mesh m) {
        FloatBuffer p = m.getFloatBuffer(VertexBuffer.Type.Position);
        FloatBuffer n = m.getFloatBuffer(VertexBuffer.Type.Normal);
        IntBuffer ib = (IntBuffer) m.getBuffer(VertexBuffer.Type.Index).getData();
        Vector3f a = new Vector3f(), b = new Vector3f(), c = new Vector3f(), nn = new Vector3f();
        for (int t = 0; t < ib.limit(); t += 3) {
            int i0 = ib.get(t), i1 = ib.get(t + 1), i2 = ib.get(t + 2);
            a.set(p.get(i0 * 3), p.get(i0 * 3 + 1), p.get(i0 * 3 + 2));
            b.set(p.get(i1 * 3), p.get(i1 * 3 + 1), p.get(i1 * 3 + 2));
            c.set(p.get(i2 * 3), p.get(i2 * 3 + 1), p.get(i2 * 3 + 2));
            nn.set(n.get(i0 * 3) + n.get(i1 * 3) + n.get(i2 * 3), n.get(i0 * 3 + 1) + n.get(i1 * 3 + 1) + n.get(i2 * 3 + 1),
                    n.get(i0 * 3 + 2) + n.get(i1 * 3 + 2) + n.get(i2 * 3 + 2));
            Vector3f f = b.subtract(a).crossLocal(c.subtract(a));
            if (f.dot(nn) < 0) { ib.put(t + 1, i2); ib.put(t + 2, i1); }
        }
    }

    /** Flat annulus in the local xz plane, radii in planet radii. */
    private static Mesh annulus(float r0, float r1, int seg) {
        FloatBuffer pos = BufferUtils.createFloatBuffer((seg + 1) * 2 * 3);
        for (int j = 0; j <= seg; j++) {
            float ph = FastMath.TWO_PI * j / seg, c = FastMath.cos(ph), s = FastMath.sin(ph);
            // outer edge pushed out slightly so the polygon never cuts the round outer ring
            float ro = r1 / FastMath.cos(FastMath.PI / seg);
            pos.put(c * r0).put(0).put(s * r0);
            pos.put(c * ro).put(0).put(s * ro);
        }
        IntBuffer idx = BufferUtils.createIntBuffer(seg * 6);
        for (int j = 0; j < seg; j++) {
            int a = j * 2, b = a + 2;
            idx.put(a).put(a + 1).put(b);
            idx.put(b).put(a + 1).put(b + 1);
        }
        Mesh m = new Mesh();
        m.setBuffer(VertexBuffer.Type.Position, 3, pos);
        m.setBuffer(VertexBuffer.Type.Index, 3, idx);
        m.updateBound();
        return m;
    }

    static ColorRGBA rgba(Vector3f v) { return new ColorRGBA(v.x, v.y, v.z, 1); }
}
