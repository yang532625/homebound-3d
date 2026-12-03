package homebound;

import com.jme3.app.SimpleApplication;
import com.jme3.asset.AssetManager;
import com.jme3.material.Material;
import com.jme3.math.FastMath;
import com.jme3.math.Quaternion;
import com.jme3.math.Vector3f;
import com.jme3.math.Vector4f;
import com.jme3.post.Filter;
import com.jme3.post.FilterPostProcessor;
import com.jme3.post.filters.BloomFilter;
import com.jme3.post.filters.FXAAFilter;
import com.jme3.renderer.Camera;
import com.jme3.renderer.RenderManager;
import com.jme3.renderer.ViewPort;
import com.jme3.renderer.queue.RenderQueue;
import com.jme3.scene.Geometry;
import com.jme3.scene.Mesh;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.scene.shape.Sphere;

import java.awt.Color;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * GPU actors: ship, aliens, boss, asteroids, bullets, pickups, and combat effects, rendered every frame in true 3D.
 * <p>
 * Sync model: every frame the world's entity lists are diffed against an identity map (entity -> actor); new
 * entities get an actor from a per-kind pool, survivors get their transform and state, vanished ones go back to
 * the pool. A different World object resets everything. Meshes are the R3 procedural models re-tessellated and
 * baked per vertex on background threads (G3AMesh); shading is the R3 BRDF per pixel (G3AActor shader).
 * Bullets, particles, telegraphs and plumes are procedural billboards in two streamed batches (G3ABatch);
 * debris chunks are a streamed 3D triangle soup. Nothing allocates scene objects per frame.
 */
public final class G3Actors {
    /** Dev only: our own bloom + ACES + FXAA and a 3D copy of the 2D background, so the actors can be judged alone. */
    public static boolean OWN_POST = false; // merged build: the universe layer owns the post chain

    public final Node root = new Node("actors");
    private final SimpleApplication app;
    private final AssetManager am;
    private final G3ALib lib;
    private final Node world3 = new Node("g3a-world");
    private final G3ABatch under, mid, over;
    private final G3AXplo xplo = new G3AXplo();
    /** Render-side randomness (never Art.RNG: the simulation owns that stream). */
    private final java.util.Random rnd = new java.util.Random(0xA2);
    private double rand(double a, double b) { return a + (b - a) * rnd.nextDouble(); }
    private final G3AMesh.Soup soup = new G3AMesh.Soup(18000);
    private final Geometry soupGeo;
    private final Camera cam;

    private World lastWorld;
    private Background.Palette lastPalette;
    private double clock;
    private final Dev dev;

    public G3Actors(SimpleApplication app) {
        this.app = app;
        this.am = app.getAssetManager();
        this.cam = app.getCamera();
        app.getRootNode().attachChild(root);
        root.attachChild(world3);
        lib = new G3ALib(am);
        under = new G3ABatch("g3a-under", 1200, lib.fxUnder, -6000);
        over = new G3ABatch("g3a-over", 7000, lib.fxOver, 1200);
        // explosions: depth-tested just under the plane (actors stay on top), drawn before the bullets
        mid = new G3ABatch("g3a-mid", 6000, lib.fxUnder, 600);
        root.attachChild(under.geo);
        root.attachChild(mid.geo);
        root.attachChild(over.geo);
        soupGeo = new Geometry("g3a-debris", soup.mesh);
        Material sm = lib.steelTpl.clone();
        G3ALib.bindLights(sm);
        soupGeo.setMaterial(sm);
        soupGeo.setCullHint(Spatial.CullHint.Never);
        world3.attachChild(soupGeo);

        Layers.entities = false;
        Layers.effects = false;
        dev = OWN_POST || Dev.wanted() ? new Dev() : null;
    }

    // ================================================================================================= actors
    /** One pooled scene object for an entity. */
    private static final class Actor {
        final String kind;
        final Node node = new Node();
        final Node spin = new Node();
        final List<Geometry> geos = new ArrayList<>();
        final List<Material> mats = new ArrayList<>();
        int seen;
        Object key;
        double a0, a1, a2, a3; // smoothing state (bank, pitch, previous values)
        boolean fresh = true;

        Actor(String kind) { this.kind = kind; node.attachChild(spin); }

        Material mat(int i) { return mats.get(i); }
    }

    private final IdentityHashMap<Object, Actor> live = new IdentityHashMap<>();
    private final ArrayList<Actor> liveList = new ArrayList<>(); // same actors, for allocation-free iteration
    private final Map<String, ArrayDeque<Actor>> pools = new HashMap<>();
    private int frame;

    private Geometry geo(Actor a, Node parent, String meshKey, Material tpl, float scale) {
        Mesh m = lib.mesh(meshKey);
        Geometry g = new Geometry(meshKey, m);
        Material mm = tpl.clone();
        G3ALib.bindLights(mm);
        g.setMaterial(mm);
        g.setLocalScale(scale);
        g.setShadowMode(RenderQueue.ShadowMode.Off);
        parent.attachChild(g);
        a.geos.add(g);
        a.mats.add(mm);
        return g;
    }

    /** Builds a fresh actor of a kind; null while its meshes are still baking. */
    private Actor create(String kind) {
        Actor a = new Actor(kind);
        switch (kind) {
            case "ship" -> {
                if (lib.mesh("ship") == null) return null;
                geo(a, a.spin, "ship", lib.steelTpl, (float) (Models.SHIP_PPU * SHIP_VIS));
                // cool Fresnel rim (with a touch of bloom) so the hull separates from black space and bright planets
                a.mat(0).setVector3("Rim", new Vector3f(0.10f, 0.20f, 0.32f));
                a.mat(0).setFloat("RimGlow", 0.55f);
            }
            case "drone", "lancer" -> { if (lib.mesh(kind) == null) return null; geo(a, a.spin, kind, lib.alienTpl, 1); }
            case "gunner" -> {
                if (lib.mesh("gunner") == null || lib.mesh("gunnerGun") == null) return null;
                geo(a, a.spin, "gunner", lib.alienTpl, 1);
                Node gun = new Node("gun");
                a.node.attachChild(gun);
                geo(a, gun, "gunnerGun", lib.alienTpl, 1);
            }
            case "boss" -> {
                for (String k : new String[]{"boss0", "boss1", "boss2", "ring", "eye0", "eye1", "eye2"}) if (lib.mesh(k) == null) return null;
                geo(a, a.spin, "boss0", lib.alienTpl, 1).getMaterial().setFloat("GlowAmt", 0.55f);
                Node ring = new Node("ring");
                a.spin.attachChild(ring);
                geo(a, ring, "ring", lib.alienTpl, 1);
                geo(a, a.spin, "eye0", lib.alienTpl, 1);
                a.mat(2).setVector3("Rim", Vector3f.ZERO);
            }
            case "missile" -> { if (lib.mesh("missile") == null) return null; geo(a, a.spin, "missile", lib.propTpl, 1.15f); }
            case "orbiter" -> { if (lib.mesh("orbiter") == null) return null; geo(a, a.spin, "orbiter", lib.propTpl, 1.1f); }
            default -> {
                if (kind.startsWith("rock") || kind.startsWith("pk") || kind.startsWith("plate") || kind.startsWith("spire")) {
                    if (lib.mesh(kind) == null) return null;
                    Material tpl = kind.startsWith("rock") ? lib.steelTpl : kind.startsWith("pk") ? lib.propTpl : lib.alienTpl;
                    geo(a, a.spin, kind, tpl, 1);
                    if (kind.startsWith("rock")) {
                        int kd = kind.charAt(4) - '0', sz = kind.charAt(5) - '0', vr = kind.charAt(6) - '0';
                        a.mat(0).setVector3("Rim", new Vector3f(0.015f, 0.015f, 0.02f));
                        a.mat(0).setFloat("Seed", G3ALib.rockSeed(kd, sz, vr));
                        a.mat(0).setFloat("RockR", (float) Asteroid.RADIUS[sz]);
                    }
                } else if (kind.equals("ghost")) {
                    if (lib.mesh("ship") == null) return null;
                    Geometry g = new Geometry("ghost", lib.mesh("ship"));
                    Material m = lib.shellTpl.clone();
                    m.setInt("Mode", 1);
                    m.setVector4("Color", new Vector4f(0.25f, 0.85f, 1f, 1));
                    g.setMaterial(m);
                    g.setQueueBucket(RenderQueue.Bucket.Transparent);
                    g.setLocalScale((float) (Models.SHIP_PPU * SHIP_VIS));
                    a.spin.attachChild(g);
                    a.geos.add(g);
                    a.mats.add(m);
                } else if (kind.equals("shield")) {
                    Geometry g = new Geometry("shield", new Sphere(28, 40, 1f));
                    Material m = lib.shellTpl.clone();
                    m.setVector4("Color", new Vector4f(0.12f, 0.62f, 1f, 1));
                    g.setMaterial(m);
                    g.setQueueBucket(RenderQueue.Bucket.Transparent);
                    a.spin.attachChild(g);
                    a.geos.add(g);
                    a.mats.add(m);
                } else return null;
            }
        }
        return a;
    }

    /** The actor bound to entity e (pooled per kind), or null while its meshes bake. */
    private Actor bind(Object e, String kind) {
        Actor a = live.get(e);
        if (a != null && !a.kind.equals(kind)) { release(e, a); a = null; }
        if (a == null) {
            ArrayDeque<Actor> p = pools.get(kind);
            a = p != null && !p.isEmpty() ? p.pop() : create(kind);
            if (a == null) return null;
            a.fresh = true;
            a.a0 = a.a1 = a.a2 = a.a3 = 0;
            live.put(e, a);
            a.key = e;
            liveList.add(a);
            world3.attachChild(a.node);
        }
        a.seen = frame;
        return a;
    }

    // ring of recently vanished actors: kind and position, so an explosion can be sized by what died there
    private static final int GONE_N = 32;
    private final String[] goneKind = new String[GONE_N];
    private final double[] goneX = new double[GONE_N], goneY = new double[GONE_N];
    private final int[] goneFrame = new int[GONE_N];
    private int goneIdx;

    private void release(Object e, Actor a) {
        if (a.kind.charAt(0) != 'p' && !a.kind.equals("ghost") && !a.kind.equals("shield")) {
            int g = goneIdx++ & (GONE_N - 1);
            Vector3f t = a.node.getLocalTranslation();
            goneKind[g] = a.kind; goneX[g] = t.x; goneY[g] = t.z; goneFrame[g] = frame;
        }
        live.remove(e);
        liveList.remove(a);
        a.key = null;
        a.node.removeFromParent();
        pools.computeIfAbsent(a.kind, k -> new ArrayDeque<>()).push(a);
    }

    private final List<Object> gone = new ArrayList<>();

    private void sweep() {
        gone.clear();
        for (int i = 0; i < liveList.size(); i++) { Actor a = liveList.get(i); if (a.seen != frame) gone.add(a.key); }
        for (int i = 0; i < gone.size(); i++) { Object o = gone.get(i); release(o, live.get(o)); }
    }

    private void resetAll() {
        gone.clear();
        for (int i = 0; i < liveList.size(); i++) gone.add(liveList.get(i).key);
        for (int i = 0; i < gone.size(); i++) { Object o = gone.get(i); release(o, live.get(o)); }
        debris.clear();
        shieldPrev = -1;
        xplo.clear();
        seenN = 0;
    }

    // ================================================================================================= sync
    private final Quaternion q1 = new Quaternion(), q2 = new Quaternion(), q3 = new Quaternion();
    private final Vector3f v1 = new Vector3f(), v2 = new Vector3f();
    private static final Vector3f UP = Vector3f.UNIT_Y, FWD = Vector3f.UNIT_X, SIDE = Vector3f.UNIT_Z;

    /** Called every frame after the simulation step. world is the visible world (attract or game), or null. */
    public void sync(World world, float tpf) {
        long a0 = PROF ? allocBytes() : 0;
        long t0 = System.nanoTime();
        syncInner(world, tpf);
        if (PROF) {
            profNs += System.nanoTime() - t0;
            long a1 = allocBytes();
            profAlloc += a1 - a0 - (allocBytes() - a1); // minus the probe's own cost
            profN++;
            if (profN >= 360) {
                long gNow = allocBytes();
                System.out.printf("G3A sync %.3f ms | live %d | fx %d | blasts %d | soup %d | sync alloc %.0f B/frame | thread alloc %.1f KB/frame%n", profNs / 1e6 / profN, live.size(),
                        over.count() + under.count() + mid.count(), xplo.count(), soup.n, profAlloc / (double) profN, (gNow - allocPrev) / 1024.0 / profN);
                allocPrev = gNow;
                profNs = 0; profN = 0; profAlloc = 0;
            }
        }
    }

    private static final boolean PROF = Boolean.getBoolean("hb.g3a.prof");
    private long allocPrev, profAlloc;

    /** Bytes allocated so far by the render thread (HotSpot), for the garbage check in the profile line. */
    private static long allocBytes() {
        java.lang.management.ThreadMXBean tb = java.lang.management.ManagementFactory.getThreadMXBean();
        if (tb instanceof com.sun.management.ThreadMXBean st) return st.getThreadAllocatedBytes(Thread.currentThread().getId());
        return 0;
    }
    private long profNs;
    private int profN;

    private void syncInner(World world, float tpf) {
        frame++;
        clock += tpf;
        if (world != lastWorld) {
            resetAll();
            lastWorld = world;
        }
        if (dev != null) dev.frame(world, tpf);
        if (world == null) {
            root.setCullHint(Spatial.CullHint.Always);
            for (int i = 0; i < 4; i++) G3ALib.XC[i].set(0, 0, 0, 0);
            return;
        }
        root.setCullHint(Spatial.CullHint.Inherit);
        Background.Palette pal = world.bg.palette();
        if (pal != lastPalette) { lastPalette = pal; lib.setSky(G3ALib.buildSky(pal)); }

        world3.setLocalTranslation((float) world.shakeX(), 0, (float) world.shakeY());
        under.begin();
        mid.begin();
        over.begin();
        over.h = 0;
        G3ALib.XC[0].set(0, 0, 0, 0);
        float sx = (float) world.shakeX(), sy = (float) world.shakeY();
        shX = sx; shY = sy;

        for (int i = 0; i < world.rocks.size(); i++) syncRock(world.rocks.get(i));
        for (int i = 0; i < world.foes.size(); i++) {
            Enemy e = world.foes.get(i);
            if (e instanceof Boss b) syncBoss(b, tpf);
            else if (e instanceof Drone d) syncDrone(d, tpf);
            else if (e instanceof Gunner g) syncGunner(g, tpf);
            else if (e instanceof Lancer l) syncLancer(l, tpf);
        }
        for (int i = 0; i < world.pickups.size(); i++) syncPickup(world.pickups.get(i));
        syncShip(world, tpf);
        updateDebris(tpf);
        drawParticles(world.fx);
        for (int i = 0; i < world.pbullets.size(); i++) syncPBullet(world.pbullets.get(i));
        for (int i = 0; i < world.ebullets.size(); i++) syncEBullet(world.ebullets.get(i));
        sweep();
        detectExplosions(world.fx);
        xplo.update(tpf);
        xplo.render(mid, sx, sy);
        xplo.lights(1, 4, sx, sy);
        under.end();
        mid.end();
        over.end();
    }

    private float shX, shY;

    // ------------------------------------------------------------------------------------------ helpers
    private static float[] c(Color col) { return G3ALib.lin(col); }

    // Material.setFloat boxes a new Float every call; per-frame values go through a table of shared, quantised Floats
    private static final int FQ = 512, FMAX = 8 * FQ;
    private static final Float[] FLOATS = new Float[FMAX + 1];
    static { for (int i = 0; i <= FMAX; i++) FLOATS[i] = (float) i / FQ; }

    private static void setF(Material m, String name, double v) {
        if (v >= 0 && v <= 8) {
            Float f = FLOATS[(int) Math.round(v * FQ)];
            com.jme3.material.MatParam p = m.getParam(name);
            if (p != null && p.getValue() == f) return;
            m.setParam(name, com.jme3.shader.VarType.Float, f);
        } else m.setFloat(name, (float) v);
    }

    /** Additive soft glow (Art.glow equivalent) in a batch, in shaken world coordinates. */
    private void glow(G3ABatch b, double x, double y, double h, double rad, float[] col, double inten) {
        b.h = (float) h;
        b.quad(G3ABatch.GLOW, x + shX, y + shY, rad, col[0], col[1], col[2], (float) inten, rad, 0, 0);
    }

    private static double approach(double cur, double target, double rate, double dt) {
        return cur + (target - cur) * (1 - Math.exp(-rate * dt));
    }

    private void yaw(Actor a, double ang) { a.node.setLocalRotation(q1.fromAngleNormalAxis((float) -ang, UP)); }

    private void place(Actor a, double x, double y, double h) { a.node.setLocalTranslation((float) x, (float) h, (float) y); }

    /** Bank (roll about the nose) and pitch for a hull, smoothed; dAng is the heading change this frame. */
    private void bankFrom(Actor a, double ang, double dt, double rollGain, double max) {
        if (a.fresh) { a.a2 = ang; a.fresh = false; }
        double turn = Art.wrapAngle(ang - a.a2) / Math.max(1e-4, dt);
        a.a2 = ang;
        a.a0 = approach(a.a0, Art.clamp(turn * rollGain, -max, max), 6, dt);
        a.spin.setLocalRotation(q2.fromAngleNormalAxis((float) a.a0, FWD));
    }

    // ------------------------------------------------------------------------------------------ ship
    private Actor shield;
    private int shieldPrev = -1;
    private double shieldHit, shipBank, shipPitch, prevVf;
    private final Object shipKey = new Object(), shieldKey = new Object();
    private final Object[] ghostKeys = new Object[8], orbKeys = new Object[8];
    { for (int i = 0; i < 8; i++) { ghostKeys[i] = new Object(); orbKeys[i] = new Object(); } }

    /**
     * Visual scale of the HALCYON (hitbox untouched, r = 14 at the hull's centre): about 110 x 17 px instead of
     * 95 x 15, so the player's ship has presence without outgrowing its collision circle by much.
     */
    static final double SHIP_VIS = 1.16;
    private static final float[] SHIP_SPILL = G3ALib.lin(0x9CC8FF), SHIMMER = G3ALib.lin(0xBFD8FF);
    private final float[] hazeXY = new float[8];

    private void syncShip(World w, double dt) {
        Ship s = w.ship;
        if (s == null || s.dead) return;
        Actor a = bind(shipKey, "ship");
        if (a == null) return;
        double ang = s.angle, ca = Math.cos(ang), sa = Math.sin(ang);
        place(a, s.x, s.y, 0);
        yaw(a, ang);
        // cinematic bank: into turns and strafes; slight pitch with acceleration (visual only)
        double vf = s.vx * ca + s.vy * sa, vl = -s.vx * sa + s.vy * ca;
        double acc = (vf - prevVf) / Math.max(1e-3, dt);
        prevVf = vf;
        double bankT = Art.clamp(vl / 410.0 * 0.38 + Art.clamp(s.turnRate(), -12, 12) * 0.03, -0.5, 0.5);
        shipBank = approach(shipBank, bankT, 7, dt);
        shipPitch = approach(shipPitch, Art.clamp(acc / 1750.0 * 0.10, -0.12, 0.12), 5, dt);
        q2.fromAngleNormalAxis((float) shipBank, FWD);
        q3.fromAngleNormalAxis((float) shipPitch, SIDE);
        a.spin.setLocalRotation(q2.multLocal(q3));
        Geometry hull = a.geos.get(0);
        hull.setLocalTranslation((float) (-s.weapon.recoilKick * 1.5), 0, 0);
        Material m = a.mat(0);
        boolean blink = s.invuln > 0 && s.dashTime <= 0 && ((int) (s.invuln * 18)) % 2 == 0;
        setF(m, "Flash", (float) (s.hurtFlash > 0 ? s.hurtFlash / 0.25 * 0.85 : 0));
        setF(m, "Dim", blink ? 0.45f : 1f);
        double th = Math.min(1, s.thrust + (s.dashTime > 0 ? 1 : 0));
        setF(m, "Emis", (float) (0.35 + 0.65 * th));

        // methane plumes from the three bell exits (follow the bank), shock diamonds scale with thrust
        Quaternion rot = q3.set(a.node.getLocalRotation()).multLocal(a.spin.getLocalRotation());
        double flick = 0.93 + 0.07 * Math.sin(s.engineT * 70) + rand(-0.04, 0.04);
        double bk = blink ? 0.35 : 1;
        float[] pg = PLUME_GLOW;
        // readability backing: a soft dark pool with a faint cyan rim, so the hull reads over bright planets too
        under.h = -18;
        under.quad(G3ABatch.BACKING, s.x + shX, s.y + shY, 56, CYAN[0], CYAN[1], CYAN[2], 0.24f, 56, 0.05, 0);
        double sumX = 0, sumY = 0;
        Vector3f back = rot.mult(FWD, v2).negateLocal();
        float bl = (float) Math.hypot(back.x, back.z);
        float bx = back.x / bl, bz = back.z / bl;
        for (int k = 0; k < Models.ENGINES.length; k++) {
            double[] e = Models.ENGINES[k];
            rot.mult(v1.set((float) (e[0] * SHIP_VIS), 0, (float) (e[1] * SHIP_VIS)), v1);
            double ex = s.x + shX + v1.x, ey = s.y + shY + v1.z, eh = v1.y;
            sumX += ex; sumY += ey;
            double len = (38 + 96 * th) * flick * (1 + 0.04 * k);
            double hw = (3.8 + 4.4 * th) * (0.9 + 0.1 * flick);
            float nx = -bz, nz = bx;
            float x0 = (float) ex, y0 = (float) ey, x1 = (float) (ex + bx * len), y1 = (float) (ey + bz * len);
            under.h = (float) eh;
            plumeXY[0] = (float) (x0 - nx * hw * 0.55); plumeXY[1] = (float) (y0 - nz * hw * 0.55);
            plumeXY[2] = (float) (x1 - nx * hw); plumeXY[3] = (float) (y1 - nz * hw);
            plumeXY[4] = (float) (x1 + nx * hw); plumeXY[5] = (float) (y1 + nz * hw);
            plumeXY[6] = (float) (x0 + nx * hw * 0.55); plumeXY[7] = (float) (y0 + nz * hw * 0.55);
            under.corners(G3ABatch.PLUME, plumeXY, PLUME_UV, 1, 1, 1, (float) ((0.8 + 0.8 * th) * bk), th, clock + k * 0.37, k * 0.31);
            glow(under, ex - shX, ey - shY, eh + 1, 8 + th * 10, pg, (0.35 + 0.45 * th) * bk);
            if (k == 1) {
                // heat shimmer trailing the plumes
                double hl = len * 1.9, hh = hw * 3.2;
                double hx0 = ex + bx * len * 0.35, hy0 = ey + bz * len * 0.35;
                double hx1 = hx0 + bx * hl, hy1 = hy0 + bz * hl;
                hazeXY[0] = (float) (hx0 - nx * hh * 0.6); hazeXY[1] = (float) (hy0 - nz * hh * 0.6);
                hazeXY[2] = (float) (hx1 - nx * hh); hazeXY[3] = (float) (hy1 - nz * hh);
                hazeXY[4] = (float) (hx1 + nx * hh); hazeXY[5] = (float) (hy1 + nz * hh);
                hazeXY[6] = (float) (hx0 + nx * hh * 0.6); hazeXY[7] = (float) (hy0 + nz * hh * 0.6);
                under.h = (float) eh - 2;
                under.corners(G3ABatch.HAZE_PLUME, hazeXY, PLUME_UV, SHIMMER[0], SHIMMER[1], SHIMMER[2], (float) ((0.4 + 0.8 * th) * bk), 0, clock, 3.7);
            }
        }
        // engine light spill: a blue-white point light just aft of the bells, lighting the hull's tail and anything close
        int ne = Models.ENGINES.length;
        double lx = sumX / ne + bx * 10, ly = sumY / ne + bz * 10;
        double li = (0.9 + 2.4 * th) * flick * bk;
        G3ALib.XP[0].set((float) lx, 7f, (float) ly, (float) (70 + 50 * th));
        G3ALib.XC[0].set((float) (SHIP_SPILL[0] * li), (float) (SHIP_SPILL[1] * li), (float) (SHIP_SPILL[2] * li), (float) li);

        // shield bubble (hex Fresnel), flaring when a charge is spent or restored
        if (s.shield != shieldPrev) {
            if (shieldPrev >= 0) shieldHit = s.shield < shieldPrev ? 1.0 : 0.55;
            shieldPrev = s.shield;
        }
        shieldHit *= Math.exp(-5 * dt);
        if (s.shield > 0 || shieldHit > 0.03) {
            Actor sh = bind(shieldKey, "shield");
            place(sh, s.x, s.y, 0);
            sh.spin.setLocalScale((float) (36 * SHIP_VIS * 0.97), 22, (float) (36 * SHIP_VIS * 0.97));
            sh.spin.setLocalRotation(q1.fromAngleNormalAxis((float) (clock * 0.25), UP));
            Material mm = sh.mat(0);
            double p = 0.5 + 0.5 * Math.sin(s.engineT * 3);
            setF(mm, "Strength", (float) ((s.shield > 0 ? 0.55 + 0.25 * p : 0.2) * 1.0));
            setF(mm, "Hit", (float) shieldHit);
            setF(mm, "Time", (float) clock);
        }

        // dash afterimages
        for (int i = 0; i < s.ghostCount() && i < ghostKeys.length; i++) {
            double gl = s.ghostLife(i);
            if (gl <= 0) continue;
            Actor g = bind(ghostKeys[i], "ghost");
            if (g == null) break;
            place(g, s.ghostX(i), s.ghostY(i), -2);
            yaw(g, s.ghostA(i));
            setF(g.mat(0), "Strength", (float) (gl / 0.25 * 0.22));
        }

        // escort drones
        float[] green = GREEN;
        for (int k = 0; k < s.drones && k < orbKeys.length; k++) {
            double da = s.droneAngle + k * Math.PI * 2 / s.drones;
            double dx = s.x + Math.cos(da) * 34, dy = s.y + Math.sin(da) * 34;
            Actor o = bind(orbKeys[k], "orbiter");
            glow(under, dx, dy, -8, 13, green, 0.45);
            if (o == null) continue;
            place(o, dx, dy, 0);
            o.spin.setLocalRotation(q1.fromAngleNormalAxis((float) (clock * 1.7 + k), UP));
        }

        // dash cooldown arc (gameplay readout from the 2D ship layer)
        if (s.dashCd > 0) {
            double frac = 1 - s.dashCd / (1.05 * s.dashCdMul);
            float[] cy = CYAN;
            over.h = 0;
            over.quad(G3ABatch.ARC, s.x + shX, s.y + shY, 34, cy[0], cy[1], cy[2], 0.55f, 30, 2.0, frac);
        }
    }

    private static final float[] PLUME_GLOW = G3ALib.lin(0x7FB8FF);
    private final float[] plumeXY = new float[8];
    private static final float[] PLUME_UV = {0, -1, 1, -1, 1, 1, 0, 1};

    // ------------------------------------------------------------------------------------------ aliens
    private static final float[] RED = G3ALib.lin(0xFF3D5A), PINK = G3ALib.lin(0xFF4FA3), VIOLET = G3ALib.lin(0xD65CFF),
            ORANGE = G3ALib.lin(0xFF8A2A), WHITE = {1, 1, 1}, GOLD = G3ALib.lin(0xFFC94A), CYAN = G3ALib.lin(0x36E2FF),
            SAC = G3ALib.lin(0xFF5A3A), GREEN = G3ALib.lin(Art.GREEN), MOLTEN_GLOW = G3ALib.lin(0xff5a1a), CRYSTAL_GLOW = G3ALib.lin(0x9b6bff);

    /** The 2D overlay emission was alpha-blended; on the GPU it is added light, so it is scaled down. */
    private static final double ALIEN_EMIS = 0.8;

    /** Readability backing under an alien: dark pool (reads on bright planets) with a faint violet rim (reads on space). */
    private void backing(double x, double y, double r, double rim) {
        under.h = -16;
        under.quad(G3ABatch.BACKING, x + shX, y + shY, r, VIOLET[0], VIOLET[1], VIOLET[2], 0.34f, r, rim, 0);
    }

    private void flash(Actor a, double f) {
        float v = (float) Art.clamp(f, 0, 1);
        for (int i = 0; i < a.mats.size(); i++) setF(a.mats.get(i), "Flash", v);
    }

    private void syncDrone(Drone d, double dt) {
        Actor a = bind(d, "drone");
        double pulse = 0.7 + 0.3 * Math.sin(d.t * 10 + d.wobble());
        backing(d.x, d.y, 30, 0.08);
        glow(under, d.x, d.y, -14, 26, RED, 0.22);
        if (a == null) return;
        place(a, d.x, d.y, 0);
        yaw(a, d.facing);
        bankFrom(a, d.facing, dt, 0.12, 0.8);
        setF(a.mat(0), "Emis", (float) ((0.3 + 0.7 * pulse) * ALIEN_EMIS));
        flash(a, d.flash > 0 ? d.flash / 0.09 * 0.6 : 0);
        double ex = d.x + Math.cos(d.facing) * 7.5, ey = d.y + Math.sin(d.facing) * 7.5;
        glow(under, ex, ey, 5, 6 + 5 * pulse, RED, 0.45 + 0.3 * pulse);
    }

    private void syncGunner(Gunner g, double dt) {
        Actor a = bind(g, "gunner");
        double pulse = 0.5 + 0.5 * Math.sin(g.t * 3.1);
        backing(g.x, g.y, 44, 0.08);
        glow(under, g.x, g.y, -14, 36, VIOLET, 0.16);
        boolean ch = g.cooldown() < 0.6 && g.entered;
        double cc = ch ? 1 - g.cooldown() / 0.6 : 0;
        double aim = g.aim();
        double mx = g.x + Math.cos(aim) * 20, my = g.y + Math.sin(aim) * 20;
        if (a != null) {
            place(a, g.x, g.y, 0);
            a.spin.setLocalRotation(q1.fromAngleNormalAxis((float) -(g.t * 0.6), UP));
            Node gun = (Node) a.node.getChild("gun");
            gun.setLocalRotation(q2.fromAngleNormalAxis((float) -aim, UP));
            setF(a.mat(0), "Emis", (float) ((0.35 + 0.45 * pulse) * ALIEN_EMIS));
            setF(a.mat(1), "Emis", (float) ((0.25 + 0.75 * cc) * ALIEN_EMIS));
            flash(a, g.flash > 0 ? g.flash / 0.09 * 0.6 : 0);
        }
        if (ch) {
            // the maw swells with light and a faint aim line shows where the volley will go
            under.h = 9;
            under.quad(G3ABatch.BACKING, mx + shX, my + shY, 12 + cc * 10, PINK[0], PINK[1], PINK[2], (float) (0.45 * cc), 12 + cc * 10, 0.6, 0);
            glow(under, mx, my, 11, 8 + cc * 22, PINK, 0.35 + cc * 0.65);
            glow(under, mx, my, 11.5, 4 + cc * 6, WHITE, 0.3 + cc * 0.6);
            over.h = 0;
            over.seg(G3ABatch.BEAM, mx + shX, my + shY, mx + shX + Math.cos(aim) * 260 * cc, my + shY + Math.sin(aim) * 260 * cc,
                    4, 0, PINK[0], PINK[1], PINK[2], (float) (0.5 * cc), 3.5, 0.7, -1);
        } else {
            glow(under, mx, my, 11, 7, PINK, 0.45);
        }
    }

    private void syncLancer(Lancer l, double dt) {
        Actor a = bind(l, "lancer");
        boolean aim = l.aiming();
        double c = aim ? 1 - l.stateT() / 0.8 : l.dashing() ? 1 : 0;
        double dir = l.dir(), ca = Math.cos(dir), sa = Math.sin(dir);
        if (aim) {
            double p = 0.5 + 0.5 * Math.sin(l.t * 40);
            over.h = 0;
            double beam = Math.hypot(Field.w(), Field.h()); // the warning beam crosses the whole screen
            over.seg(G3ABatch.BEAM, l.x + shX, l.y + shY, l.x + shX + ca * beam, l.y + shY + sa * beam, 2 + c * 3, 4,
                    RED[0], RED[1], RED[2], (float) (0.35 + 0.65 * c * (0.6 + 0.4 * p)), 2 + c * 3, 0.5 + c * 1.0, l.t * 120);
        }
        double jitter = aim ? rand(-1.2, 1.2) : 0;
        backing(l.x, l.y, 36, 0.08);
        glow(under, l.x, l.y, -14, l.dashing() ? 40 : 26, ORANGE, aim ? 0.3 + 0.3 * c : l.dashing() ? 0.4 : 0.16);
        glow(under, l.x - ca * 15, l.y - sa * 15, 3, 7 + (l.dashing() ? 8 : 0), SAC, 0.6);
        if (a != null) {
            place(a, l.x + jitter, l.y, 0);
            yaw(a, dir);
            bankFrom(a, dir, dt, 0.08, 0.6);
            setF(a.mat(0), "Emis", (float) ((0.2 + 0.8 * c) * ALIEN_EMIS));
            flash(a, l.flash > 0 ? l.flash / 0.09 * 0.6 : 0);
        }
        if (c > 0) {
            glow(under, l.x + ca * 23, l.y + sa * 23, 4, 5 + 12 * c, ORANGE, 0.4 + 0.5 * c);
            glow(under, l.x + ca * 23, l.y + sa * 23, 4.5, 3 + 4 * c, WHITE, 0.5 * c);
        }
    }

    // ------------------------------------------------------------------------------------------ boss
    private int bossDmg = -1;
    private static final String[] BOSS_KEYS = {"boss0", "boss1", "boss2"}, EYE_KEYS = {"eye0", "eye1", "eye2"};

    private void syncBoss(Boss b, double dt) {
        Actor a = bind(b, "boss");
        float[] core = c(b.coreColor());
        int phase = b.phase;
        double pulse = 0.8 + 0.2 * Math.sin(b.t * (4 + phase * 2));
        boolean dying = b.dying();
        glow(under, b.x, b.y, -40, 200, core, 0.16 + (dying ? 0.3 : 0));
        if (a == null) return;
        double jx = dying ? rand(-4, 4) : 0, jy = dying ? rand(-4, 4) : 0;
        double cx = b.x + jx, cy = b.y + jy;
        double wob = Math.sin(b.t * 0.5) * 0.06;
        int dmg = Math.min(2, phase - 1 + (dying ? 1 : 0));
        if (a.fresh) { bossDmg = dmg; a.fresh = false; }
        if (dmg != bossDmg) {
            if (dmg > bossDmg) tearOff(b, bossDmg, dmg, cx, cy, wob);
            bossDmg = dmg;
        }
        Geometry body = a.geos.get(0), ring = a.geos.get(1), eye = a.geos.get(2);
        Mesh bm = lib.mesh(BOSS_KEYS[dmg]), em = lib.mesh(EYE_KEYS[phase - 1]);
        if (body.getMesh() != bm) body.setMesh(bm);
        if (eye.getMesh() != em) eye.setMesh(em);
        place(a, cx, cy, 0);
        a.spin.setLocalRotation(q1.fromAngleNormalAxis((float) -wob, UP));
        ring.getParent().setLocalRotation(q2.fromAngleNormalAxis((float) -b.ringAng(), UP));
        double vein = 0.45 + 0.35 * Math.sin(b.t * (2.2 + phase)) + (dying ? 0.4 : 0);
        setF(a.mat(0), "Emis", (float) (vein * 0.5));
        setF(a.mat(1), "Emis", 0.6f);
        if (a.a3 != phase) { a.a3 = phase; a.mat(1).setVector3("EmisTint", new Vector3f(core[0] * 0.9f, core[1] * 0.9f, core[2] * 0.9f)); }
        setF(a.mat(2), "Emis", (float) (0.55 + 0.45 * pulse));
        double fa = b.flash > 0 ? b.flash / 0.06 * 0.25 : 0;
        setF(a.mat(0), "Flash", (float) fa);
        setF(a.mat(1), "Flash", (float) fa);
        setF(a.mat(2), "Flash", (float) (fa * 0.6));
        // turret pod lenses and the exposed eye
        for (int i = 0; i < 8; i++) {
            double an = b.ringAng() + wob + i * Math.PI / 4;
            glow(under, cx + Math.cos(an) * BossModels.RING_R, cy + Math.sin(an) * BossModels.RING_R, 27, 10, core, 0.32);
        }
        glow(under, cx, cy, 10, 58 * pulse, core, 0.55);
    }

    // ------------------------------------------------------------------------------------------ debris (torn plates, snapped spires)
    private static final class Piece {
        Actor a;
        final Object key = new Object();
        double x, y, h, vx, vy, vh, ang, spin, tilt, tiltV, life, max;
    }

    private final List<Piece> debris = new ArrayList<>();
    private static final float[] DEBRIS_GLOW = G3ALib.lin(0xFF7A2A);

    private void tearOff(Boss b, int from, int to, double cx, double cy, double wob) {
        for (int i = 0; i < BossModels.PLATES; i++) {
            if (!BossModels.torn(to, i) || BossModels.torn(from, i)) continue;
            double mid = (i + 0.5) * Math.PI * 2 / BossModels.PLATES - wob;
            spawnPiece("plate" + i, cx, cy, 0, mid, 0);
            xplo.spawn(cx + Math.cos(mid) * 70, cy + Math.sin(mid) * 70, 30, G3AXplo.NORMAL, c(b.coreColor()), rnd.nextDouble() * 0.12, 45);
        }
        for (int i = 0; i < BossModels.SPIRES; i++) {
            if (!BossModels.snapped(to, i) || BossModels.snapped(from, i)) continue;
            double a = -Math.PI / 2 + i * Math.PI * 2 / BossModels.SPIRES - wob;
            double len = i % 2 == 0 ? 47 : 33;
            double r0 = 86 + len * 0.32;
            spawnPiece("spire" + (i % 2), cx + Math.cos(a) * r0, cy + Math.sin(a) * r0, a, a, 1);
            xplo.spawn(cx + Math.cos(a) * 86, cy + Math.sin(a) * 86, 20, G3AXplo.NORMAL, c(b.coreColor()), rnd.nextDouble() * 0.12, 45);
        }
    }

    private void spawnPiece(String kind, double x, double y, double ang, double outDir, int type) {
        Piece p = new Piece();
        p.a = bind(p.key, kind);
        if (p.a == null) return;
        p.x = x; p.y = y; p.h = 0;
        double sp = rand(90, 170);
        p.vx = Math.cos(outDir) * sp; p.vy = Math.sin(outDir) * sp;
        p.vh = rand(-60, -20);
        p.ang = type == 1 ? ang : 0;
        p.spin = rand(-1.6, 1.6);
        p.tiltV = rand(1.2, 2.6) * (rnd.nextBoolean() ? 1 : -1);
        p.life = p.max = 2.6;
        debris.add(p);
    }

    private void updateDebris(double dt) {
        for (int di = debris.size() - 1; di >= 0; di--) {
            Piece p = debris.get(di);
            p.life -= dt;
            if (p.life <= 0) { release(p.key, p.a); debris.remove(di); continue; }
            p.x += p.vx * dt; p.y += p.vy * dt; p.h += p.vh * dt;
            p.ang += p.spin * dt; p.tilt += p.tiltV * dt;
            p.a.seen = frame;
            place(p.a, p.x, p.y, p.h);
            q1.fromAngleNormalAxis((float) -p.ang, UP);
            q2.fromAngleNormalAxis((float) p.tilt, FWD);
            p.a.node.setLocalRotation(q1.multLocal(q2));
            double k = p.life / p.max;
            setF(p.a.mat(0), "Emis", (float) (1.5 * k));
            setF(p.a.mat(0), "Dim", (float) Math.min(1, k * 1.5));
            glow(under, p.x, p.y, p.h - 6, 30, DEBRIS_GLOW, 0.35 * k);
        }
    }

    // ------------------------------------------------------------------------------------------ rocks
    private void syncRock(Asteroid r) {
        String[][] byKind = ROCK_KEYS[r.kind];
        Actor a = bind(r, byKind[r.size][r.variant()]);
        if (r.kind == Asteroid.MOLTEN) glow(under, r.x, r.y, -r.r - 4, r.r * 1.6, MOLTEN_GLOW, 0.16 + 0.05 * Math.sin(r.age() * 2.3));
        else if (r.kind == Asteroid.CRYSTAL) glow(under, r.x, r.y, -r.r - 4, r.r * 1.6, CRYSTAL_GLOW, 0.16);
        if (a == null) return;
        place(a, r.x, r.y, 0);
        double[] ax = Assets.rockAxis(r.kind, r.size, r.variant());
        a.spin.setLocalRotation(q1.fromAngleNormalAxis((float) r.rot(), v1.set((float) ax[0], (float) ax[2], (float) ax[1]).normalizeLocal()));
        Material m = a.mat(0);
        setF(m, "Flash", (float) (r.flash > 0 ? r.flash / 0.09 * 0.4 : 0));
        double emis = r.kind == Asteroid.MOLTEN ? 0.55 + 0.45 * Math.sin(r.age() * 2.3 + r.variant())
                : r.kind == Asteroid.CRYSTAL ? 0.75 + 0.25 * Math.sin(r.age() * 1.7 + r.variant()) : 1;
        setF(m, "Emis", (float) emis);
    }

    private static final String[][][] ROCK_KEYS = new String[4][4][];
    static {
        for (int k = 0; k < 4; k++) for (int sz = 1; sz <= 3; sz++) {
            ROCK_KEYS[k][sz] = new String[Assets.ROCK_VARIANTS[sz]];
            for (int v = 0; v < ROCK_KEYS[k][sz].length; v++) ROCK_KEYS[k][sz][v] = G3ALib.rockKey(k, sz, v);
        }
    }
    private static final String[] PK_KEYS = {"pk0", "pk1", "pk2"};

    // ------------------------------------------------------------------------------------------ pickups
    private void syncPickup(Pickup p) {
        double life = p.life(), t = p.t();
        boolean hide = life < 2.5 && ((int) (life * 10)) % 2 == 0;
        double bob = Math.sin(t * 4) * 2;
        Actor a = bind(p, PK_KEYS[p.kind]);
        if (hide) { if (a != null) a.node.setCullHint(Spatial.CullHint.Always); return; }
        switch (p.kind) {
            case Pickup.SHARD -> glow(under, p.x, p.y, -10, 14, CYAN, 0.55);
            case Pickup.POWER -> {
                double pulse = 0.75 + 0.25 * Math.sin(t * 6);
                glow(under, p.x, p.y + bob, -10, 38 * pulse, GOLD, 0.6);
                under.h = -9;
                under.quad(G3ABatch.HALO, p.x + shX, p.y + bob + shY, 30, GOLD[0], GOLD[1], GOLD[2], (float) (0.5 * pulse), 30, 0, 0);
            }
            default -> {
                double pulse = 0.8 + 0.2 * Math.sin(t * 5);
                glow(under, p.x, p.y + bob, -10, 32 * pulse, GREEN, 0.5);
            }
        }
        if (a == null) return;
        a.node.setCullHint(Spatial.CullHint.Inherit);
        if (p.kind == Pickup.SHARD) {
            place(a, p.x, p.y, 0);
            q1.fromAngleNormalAxis((float) (t * 3), UP);
            q2.fromAngleNormalAxis((float) (t * 2.1), FWD);
            a.spin.setLocalRotation(q1.multLocal(q2));
        } else {
            place(a, p.x, p.y + bob, 0);
            q1.fromAngleNormalAxis((float) -(p.kind == Pickup.POWER ? t * 1.4 : t * 0.6), UP);
            q2.fromAngleNormalAxis((float) (Math.sin(t * 1.3) * 0.35), FWD);
            a.spin.setLocalRotation(q1.multLocal(q2));
            setF(a.mat(0), "Emis", (float) (0.75 + 0.25 * Math.sin(t * 6)));
        }
    }

    // ------------------------------------------------------------------------------------------ bullets
    private void syncPBullet(Bullet b) {
        if (b.missile) {
            Actor a = bind(b, "missile");
            double ang = Math.atan2(b.vy, b.vx);
            double tx = b.x - Math.cos(ang) * 7, ty = b.y - Math.sin(ang) * 7;
            if (a != null) { place(a, b.x, b.y, 0); yaw(a, ang); a.spin.setLocalRotation(q2.fromAngleNormalAxis((float) (b.age() * 9), FWD)); }
            over.h = 0;
            glow(over, tx, ty, 0, 12, CYAN, 0.7);
            glow(over, tx, ty, 0, 4.5, WHITE, 0.8);
            return;
        }
        float[] col = c(b.color);
        double sp = Math.hypot(b.vx, b.vy);
        double dx = sp > 1 ? b.vx / sp : 1, dy = sp > 1 ? b.vy / sp : 0;
        double k = b.size / 3.0;
        double len = 30 * Math.min(1, b.age() * 30 + 0.2) * (0.8 + 0.2 * k);
        double hw = 2.6 * k;
        over.h = 0;
        double hx = b.x + shX, hy = b.y + shY;
        over.seg(G3ABatch.TRACER, hx - dx * len, hy - dy * len, hx, hy, hw, hw * 2.2, col[0], col[1], col[2], 1f, hw, len, 0);
    }

    private static final float[] EB_ORANGE = G3ALib.lin(0xFF4630);

    private void syncEBullet(Bullet b) {
        float[] col = b.color == Art.ORANGE || (b.color.getRGB() & 0xFFFFFF) == (Art.ORANGE.getRGB() & 0xFFFFFF) ? EB_ORANGE : c(b.color);
        double pulse = 0.5 + 0.5 * Math.sin(b.age() * 12 * Math.PI / 2);
        double r = b.size;
        over.h = 0;
        over.quad(G3ABatch.ORB, b.x + shX, b.y + shY, r * 2.0 + 9, col[0], col[1], col[2], 1f, r, pulse, 0);
    }

    // ------------------------------------------------------------------------------------------ explosions
    // Particles.explosion() always adds exactly one motionless FIRE core; remember the ones already seen
    private static final int SEEN_N = 64;
    private final double[] seenX = new double[SEEN_N], seenY = new double[SEEN_N], seenL = new double[SEEN_N], seenT = new double[SEEN_N];
    private int seenN;

    private void detectExplosions(Particles fx) {
        int n = fx.count();
        for (int i = 0; i < n; i++) {
            if (fx.type(i) != Particles.FIRE || fx.vx(i) != 0 || fx.vy(i) != 0) continue;
            if (fx.maxLife(i) - fx.life(i) > 0.3) continue;
            double x = fx.x(i), y = fx.y(i), ml = fx.maxLife(i);
            boolean known = false;
            for (int k = 0, m = Math.min(seenN, SEEN_N); k < m; k++)
                if (seenX[k] == x && seenY[k] == y && seenL[k] == ml && clock - seenT[k] < 1.5) { known = true; break; }
            if (known) continue;
            int sI = seenN++ % SEEN_N;
            seenX[sI] = x; seenY[sI] = y; seenL[sI] = ml; seenT[sI] = clock;
            double scale = (fx.size(i) - 12) / 26.0;
            blast(x, y, scale, c(fx.color(i)));
        }
    }

    /** Sizes a detected blast by what vanished there this frame (drone small, rocks by size, boss huge). */
    private void blast(double x, double y, double scale, float[] col) {
        String kind = null;
        double best = 60 * 60;
        for (int g = 0; g < GONE_N; g++) {
            if (goneKind[g] == null || frame - goneFrame[g] > 1) continue;
            double dx = goneX[g] - x, dy = goneY[g] - y, d2 = dx * dx + dy * dy;
            if (d2 < best) { best = d2; kind = goneKind[g]; }
        }
        double r, hgt = -20;
        int type = G3AXplo.NORMAL;
        // blasts ripping through a live boss burn above its hull
        Boss boss = lastWorld != null ? lastWorld.boss : null;
        if (boss != null && !boss.dead && Math.hypot(x - boss.x, y - boss.y) < boss.r + 10) hgt = 45;
        if (scale >= 4.5) { r = 150; type = G3AXplo.BOSS; hgt = 45; }
        else if (kind == null) r = scale >= 2.5 ? 85 : 10 + 22 * scale;
        else if (kind.equals("ship")) { r = 85; type = G3AXplo.SHIP; }
        else if (kind.equals("drone")) r = 22;
        else if (kind.equals("lancer")) r = 28;
        else if (kind.equals("gunner")) r = 36;
        else if (kind.equals("missile")) r = 16;
        else if (kind.startsWith("rock")) { int sz = kind.charAt(5) - '0'; r = sz == 1 ? 22 : sz == 2 ? 38 : 58; }
        else r = 10 + 22 * scale;
        xplo.spawn(x, y, r, type, col, 0, hgt);
    }

    // ------------------------------------------------------------------------------------------ particles
    private static final float[] SMOKE_DEF = {0.03f, 0.025f, 0.04f};

    private void drawParticles(Particles fx) {
        int n = fx.count();
        over.h = 0;
        // smoke first (alpha), then fire, shockwaves and the additive light
        for (int i = 0; i < n; i++) {
            if (fx.type(i) != Particles.SMOKE || (fx.color(i).getRGB() & 0xFFFFFF) == 0x2a2238) continue;
            double t = fx.life(i) / fx.maxLife(i);
            double s = fx.size(i) * (1.6 - 0.6 * t);
            double a = Math.min(1, t * 1.6) * Math.min(1, (1 - t) * 6 + 0.2) * 0.45;
            if (a < 0.01 || s < 0.5) continue;
            float[] col = c(fx.color(i));
            over.quad(G3ABatch.SMOKE, fx.x(i) + shX, fx.y(i) + shY, s * 1.15, col[0], col[1], col[2], (float) a, s * 1.15, fx.rot(i) * 0.08, (i * 0.618) % 1.0);
        }
        for (int i = 0; i < fx.ringCount(); i++) {
            double t = fx.ringLife(i) / fx.ringMaxLife(i);
            double rad = fx.ringMax(i) * Art.easeOutCubic(1 - t);
            // soft pressure front: wide and bright while young, thinning and fading fast (never a hard sticker circle)
            double wide = fx.ringWidth(i) * (t * 3 + 1) + 3, thin = fx.ringWidth(i) * t * 0.8 + 1.8;
            float[] col = c(fx.ringColor(i));
            over.quad(G3ABatch.RING, fx.ringX(i) + shX, fx.ringY(i) + shY, rad + wide * 1.6 + 4, col[0], col[1], col[2], (float) (t * t * 1.15), rad, wide, thin);
        }
        soup.begin();
        for (int i = 0; i < n; i++) {
            byte ty = fx.type(i);
            double t = fx.life(i) / fx.maxLife(i);
            double x = fx.x(i) + shX, y = fx.y(i) + shY;
            switch (ty) {
                case Particles.GLOW -> {
                    if (fx.maxLife(i) == 0.22) continue; // the explosion's flash disc: G3AXplo draws a real detonation core
                    double r = fx.size(i) * (0.6 + 0.4 * t);
                    float[] col = c(fx.color(i));
                    over.quad(G3ABatch.GLOW, x, y, r, col[0], col[1], col[2], (float) t, r, 0, 0);
                }
                case Particles.DOT -> {
                    double s = fx.size(i) * (0.3 + 0.7 * t) * 1.7;
                    float[] col = c(fx.color(i));
                    over.quad(G3ABatch.DOT, x, y, s, col[0], col[1], col[2], (float) t, s, t, 0);
                }
                case Particles.SPARK -> {
                    double w = (fx.size(i) * t + 0.6) * 0.75;
                    double k = 0.05;
                    float[] col = c(fx.color(i));
                    over.seg(G3ABatch.STREAK, x - fx.vx(i) * k, y - fx.vy(i) * k, x, y, w, w * 2.2, col[0], col[1], col[2], (float) t,
                            w, Math.hypot(fx.vx(i), fx.vy(i)) * k, Art.clamp((t - 0.25) * 3, 0, 1));
                }
                case Particles.FLASH -> {
                    double s = fx.size(i) * (0.8 + 0.4 * (1 - t));
                    float[] col = c(fx.color(i));
                    over.quadRot(G3ABatch.FLASH, x, y, s * 1.3, fx.rot(i), col[0], col[1], col[2], (float) Math.min(1, t * 1.5), s, 0, 0);
                }
                case Particles.SHARD -> {
                    shard(fx, i, t);
                    // hot debris: a glowing ember trail behind every chunk while it is still hot
                    double hot = Art.clamp((t - 0.35) * 1.6, 0, 1);
                    if (hot > 0.02) {
                        double k = 0.07;
                        double w = fx.size(i) * 0.55 + 0.4;
                        over.seg(G3ABatch.STREAK, x - fx.vx(i) * k, y - fx.vy(i) * k, x, y, w, w * 2.4, 1f, (float) (0.3 + 0.3 * hot), 0.08f,
                                (float) (hot * 0.9), w, Math.hypot(fx.vx(i), fx.vy(i)) * k, hot * 0.6);
                    }
                }
                default -> { }
            }
        }
        soup.end();
        soupGeo.setCullHint(soup.n == 0 ? Spatial.CullHint.Always : Spatial.CullHint.Never);
    }

    // tetrahedral debris chunks (4 variants), tumbling in 3D
    private static final float[][] SHARD_V = new float[4][];
    static {
        java.util.Random r = new java.util.Random(7);
        for (int k = 0; k < 4; k++) {
            float[] v = new float[12];
            double[][] base = {{1.3, 0, 0}, {-0.6, 0.9, 0}, {-0.6, -0.8, 0.2}, {0, 0.1, 0.9}};
            for (int i = 0; i < 4; i++) for (int j = 0; j < 3; j++) v[i * 3 + j] = (float) (base[i][j] * (0.75 + 0.5 * r.nextDouble()));
            SHARD_V[k] = v;
        }
    }
    private static final int[][] TET = {{0, 1, 2}, {0, 3, 1}, {0, 2, 3}, {1, 3, 2}};
    private final float[] tv = new float[12];

    private void shard(Particles fx, int i, double t) {
        if (!soup.room(12)) return;
        double s = fx.size(i) * 1.35 * Math.min(1, t * 1.5 + 0.15);
        int var = (int) (fx.size(i) * 37) & 3;
        float[] base = SHARD_V[var];
        double ang = fx.rot(i);
        // tumble: spin about a tilted axis that depends on the variant
        q1.fromAngleNormalAxis((float) ang, v1.set(0.4f + var * 0.2f, 0.8f, 0.3f - var * 0.15f).normalizeLocal());
        for (int k = 0; k < 4; k++) {
            v2.set(base[k * 3], base[k * 3 + 2], base[k * 3 + 1]);
            q1.multLocal(v2);
            tv[k * 3] = (float) (fx.x(i) + shX + v2.x * s);
            tv[k * 3 + 1] = (float) (4 + v2.y * s);
            tv[k * 3 + 2] = (float) (fx.y(i) + shY + v2.z * s);
        }
        float[] col = c(fx.color(i));
        float hot = (float) Math.max(0, (t - 0.72) * 3.0);
        float er = col[0] * hot * 1.5f, eg = col[1] * hot * 1.2f, eb = col[2] * hot;
        float cx = (tv[0] + tv[3] + tv[6] + tv[9]) / 4, cy = (tv[1] + tv[4] + tv[7] + tv[10]) / 4, cz = (tv[2] + tv[5] + tv[8] + tv[11]) / 4;
        for (int[] f : TET) {
            int a = f[0] * 3, b = f[1] * 3, d = f[2] * 3;
            float ux = tv[b] - tv[a], uy = tv[b + 1] - tv[a + 1], uz = tv[b + 2] - tv[a + 2];
            float wx = tv[d] - tv[a], wy = tv[d + 1] - tv[a + 1], wz = tv[d + 2] - tv[a + 2];
            float nx = uy * wz - uz * wy, ny = uz * wx - ux * wz, nz = ux * wy - uy * wx;
            float fx0 = (tv[a] + tv[b] + tv[d]) / 3 - cx, fy0 = (tv[a + 1] + tv[b + 1] + tv[d + 1]) / 3 - cy, fz0 = (tv[a + 2] + tv[b + 2] + tv[d + 2]) / 3 - cz;
            boolean flip = nx * fx0 + ny * fy0 + nz * fz0 < 0;
            float l = (float) Math.sqrt(nx * nx + ny * ny + nz * nz) + 1e-9f;
            nx /= l; ny /= l; nz /= l;
            if (flip) { nx = -nx; ny = -ny; nz = -nz; }
            int o1 = flip ? d : b, o2 = flip ? b : d;
            for (int q = 0; q < 3; q++) {
                int o = q == 0 ? a : q == 1 ? o1 : o2;
                soup.vert(tv[o], tv[o + 1], tv[o + 2], nx, ny, nz, col[0] * 0.5f, col[1] * 0.48f, col[2] * 0.5f, 0.1f, 0.55f, er, eg, eb);
            }
        }
    }

    // ================================================================================================= dev
    /** Dev-only helpers: own post stack, the 2D background as a 3D backdrop, and a zoomed inspection camera. */
    private final class Dev {
        private final java.awt.image.BufferedImage canvas;
        private final com.jme3.texture.Image img;
        private final java.nio.ByteBuffer buf;
        private final G3ABatch back;
        private final boolean bg;
        private final String camSpec = System.getProperty("hb.g3a.cam");
        private final boolean fxTest = Boolean.getBoolean("hb.g3a.fxtest"), kit = Boolean.getBoolean("hb.g3a.kit");
        private World kitWorld;
        private double fxT = 0.5;
        private int fxN;

        /** Dev inspection switches that work in the merged build too (no own post chain). */
        static boolean wanted() {
            return System.getProperty("hb.g3a.cam") != null || Boolean.getBoolean("hb.g3a.fxtest") || Boolean.getBoolean("hb.g3a.kit")
                    || System.getProperty("hb.g3a.boss") != null;
        }

        private final String bossSpec = System.getProperty("hb.g3a.boss"); // p3 | die : force the boss's HP (dev runs only)
        private boolean bossDone;

        Dev() {
            if (!OWN_POST) { canvas = null; img = null; buf = null; back = null; bg = false; return; }
            FilterPostProcessor fpp = new FilterPostProcessor(am);
            BloomFilter bloom = new BloomFilter(BloomFilter.GlowMode.Objects);
            // same settings as the universe layer's post chain
            bloom.setBloomIntensity(1.5f);
            bloom.setExposurePower(1.2f);
            bloom.setBlurScale(1.6f);
            bloom.setDownSamplingFactor(2f);
            fpp.addFilter(bloom);
            fpp.addFilter(new Tone());
            fpp.addFilter(new FXAAFilter());
            app.getViewPort().addProcessor(fpp);
            bg = !"off".equals(System.getProperty("hb.g3a.bg"));
            int w = 960, h = 540;
            canvas = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB_PRE);
            buf = com.jme3.util.BufferUtils.createByteBuffer(w * h * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            img = new com.jme3.texture.Image(com.jme3.texture.Image.Format.BGRA8, w, h, buf, com.jme3.texture.image.ColorSpace.sRGB);
            com.jme3.texture.Texture2D tex = new com.jme3.texture.Texture2D(img);
            Material m = new Material(am, "homebound/G3AFx.j3md");
            m.setBoolean("Plane", true);
            m.setFloat("GlowAmt", 0);
            m.setFloat("Exposure", 1f / G3ALib.POST_EXPOSURE);
            m.setTexture("Tex", tex);
            m.getAdditionalRenderState().setFaceCullMode(com.jme3.material.RenderState.FaceCullMode.Off);
            back = new G3ABatch("g3a-backdrop", 1, m, -9000);
            back.geo.setQueueBucket(RenderQueue.Bucket.Opaque);
            if (bg) {
                root.attachChild(back.geo);
                Layers.background = false;
                Layers.bodies = false;
            }
        }

        void frame(World w, float tpf) {
            if (bg && w != null) {
                java.awt.Graphics2D g = canvas.createGraphics();
                g.scale(canvas.getWidth() / (double) Art.W, canvas.getHeight() / (double) Art.H);
                double cx = w.ship.dead ? 0 : w.ship.x - Art.W / 2.0, cy = w.ship.dead ? 0 : w.ship.y - Art.H / 2.0;
                w.bg.draw(g, cx, cy);
                w.bg.drawBodies(g, cx, cy);
                g.dispose();
                int[] px = ((java.awt.image.DataBufferInt) canvas.getRaster().getDataBuffer()).getData();
                buf.clear();
                buf.asIntBuffer().put(px);
                buf.position(0).limit(px.length * 4);
                img.setData(buf);
                img.setUpdateNeeded();
                back.begin();
                back.h = -3000;
                back.corners(G3ABatch.BACKDROP, new float[]{0, 0, Art.W, 0, Art.W, Art.H, 0, Art.H}, new float[]{0, 1, 1, 1, 1, 0, 0, 0}, 1, 1, 1, 1, 0, 0, 0);
                back.end();
            }
            if (kit && w != null && !w.attract && w.ship != null && kitWorld != w) {
                // dev loadout to inspect the shield, escort drones, seekers and pickups (never in normal runs)
                kitWorld = w;
                w.ship.shieldMax = 2; w.ship.shield = 2; w.ship.drones = 2; w.ship.weapon.missiles = 2;
                w.addPickup(new Pickup(Pickup.POWER, w.ship.x + 120, w.ship.y - 60));
                w.addPickup(new Pickup(Pickup.REPAIR, w.ship.x - 120, w.ship.y - 60));
            }
            if (bossSpec != null && !bossDone && w != null && w.boss != null && !w.boss.entering() && w.boss.t > 1.0) {
                // dev only: jump the Crown to phase III (HP 25%) or kill it, to inspect damage states and the death
                bossDone = true;
                if (bossSpec.equals("die")) w.boss.hit(w, w.boss.hp + 1, w.boss.x, w.boss.y);
                else w.boss.hp = w.boss.maxHp * (bossSpec.equals("p2") ? 0.6 : 0.25);
            }
            if (fxTest && w != null) {
                // dev only: a drone-, gunner- and big-rock-sized blast in turn at the screen centre
                fxT -= tpf;
                if (fxT <= 0) {
                    fxT = 1.6;
                    String[] fp = System.getProperty("hb.g3a.fxpos", "640:330").split(":");
                    double x = Double.parseDouble(fp[0]), y = Double.parseDouble(fp[1]);
                    Color[] cs = {Art.RED, Art.VIOLET, Asteroid.debrisColor(0), Art.ORANGE};
                    double[] sc = {0.89, 1.16, 1.41, 0.98};
                    int k = fxN++ % cs.length;
                    w.fx.explosion(x, y, sc[k], cs[k], Color.WHITE);
                    w.fx.burst(Particles.SHARD, x, y, 10, 80, 300, 0.4, 0.9, 2.4, cs[k], 1.8);
                }
            }
            if (camSpec != null && w != null) {
                // -Dhb.g3a.cam=ship|boss|x:y , zoom , tilt degrees   e.g. ship,4,35
                String[] p = camSpec.split(",");
                double tx = Art.W / 2.0, ty = Art.H / 2.0;
                if (p[0].equals("ship") && !w.ship.dead) { tx = w.ship.x; ty = w.ship.y; }
                else if (p[0].equals("boss") && w.boss != null) { tx = w.boss.x; ty = w.boss.y; }
                else if (p[0].equals("foe") && !w.foes.isEmpty()) { tx = w.foes.get(0).x; ty = w.foes.get(0).y; }
                else if (p[0].equals("rock") && !w.rocks.isEmpty()) { tx = w.rocks.get(0).x; ty = w.rocks.get(0).y; }
                else if (p[0].contains(":")) { String[] xy = p[0].split(":"); tx = Double.parseDouble(xy[0]); ty = Double.parseDouble(xy[1]); }
                double zoom = p.length > 1 ? Double.parseDouble(p[1]) : 3;
                double tilt = Math.toRadians(p.length > 2 ? Double.parseDouble(p[2]) : 0);
                float camH = cam.getLocation().y;
                double d = camH / zoom;
                cam.setLocation(new Vector3f((float) tx, (float) (d * Math.cos(tilt)), (float) (ty + d * Math.sin(tilt))));
                Vector3f dir = new Vector3f(0, (float) -Math.cos(tilt), (float) -Math.sin(tilt));
                cam.lookAtDirection(dir, new Vector3f(0, (float) Math.sin(tilt), (float) -Math.cos(tilt)));
            }
        }
    }

    /** ACES filmic tone map (the curve of the 2D bakes). */
    private static final class Tone extends Filter {
        Tone() { super("G3ATone"); }

        @Override
        protected void initFilter(AssetManager manager, RenderManager rm, ViewPort vp, int w, int h) {
            material = new Material(manager, "homebound/G3ATone.j3md");
            material.setFloat("Exposure", G3ALib.POST_EXPOSURE);
        }

        @Override
        protected Material getMaterial() { return material; }
    }
}
