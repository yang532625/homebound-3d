package homebound;

import com.jme3.app.SimpleApplication;
import com.jme3.asset.AssetManager;
import com.jme3.material.Material;
import com.jme3.material.RenderState;
import com.jme3.math.ColorRGBA;
import com.jme3.math.FastMath;
import com.jme3.math.Vector2f;
import com.jme3.math.Vector3f;
import com.jme3.post.Filter;
import com.jme3.post.FilterPostProcessor;
import com.jme3.renderer.Camera;
import com.jme3.renderer.queue.RenderQueue;
import com.jme3.scene.Geometry;
import com.jme3.scene.Mesh;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.scene.VertexBuffer;

import java.util.HashMap;
import java.util.Map;

/** GPU universe: sky, nebula, stars, Sun, planets and moons, warp transitions, scene lighting and post FX. */
public final class G3Universe {
    public final Node root = new Node("universe");
    /** The main viewport's post chain (bloom in GlowMode.Objects + ACES tone map, then FXAA + grain). See {@link #addHdrFilter}. */
    public FilterPostProcessor post;

    /** Direction toward the Sun in world space (the light travels along the negation). Shared with the 2D art. */
    public static final Vector3f SUN_DIR = new Vector3f(-0.55f, 0.7f, -0.45f).normalizeLocal();

    private static final float CAM_H = (Art.H / 2f) / FastMath.tan(15f * FastMath.DEG_TO_RAD);
    /** Camera-to-body distance for a settled waypoint body (it sits ~9000 units below the play plane). */
    private static final float DIST = CAM_H + 9000f;

    private final SimpleApplication app;
    private final AssetManager am;
    private final G3USky sky;
    private final G3UPost postChain;
    private final Geometry flare;
    private final Material flareMat;
    private final Node bodies = new Node("g3u-bodies");
    private final Map<String, G3UBody> rigs = new HashMap<>();
    private final Vector3f sunColor = new Vector3f(0.88f, 0.85f, 0.81f);
    private World world;
    private double camX, camY, time;
    private java.lang.reflect.Field gameField;
    private final String forceBody = System.getProperty("g3u.body"), warpTest = System.getProperty("g3u.warpTest");
    private boolean warpTested;
    private String lastViewport;

    public G3Universe(SimpleApplication app) {
        this.app = app;
        this.am = app.getAssetManager();
        app.getRootNode().attachChild(root);
        G3UTex.prebuild();
        G3USky.prebuild();
        sky = new G3USky(am);
        root.attachChild(sky.node);
        root.attachChild(bodies);
        flareMat = new Material(am, "homebound/G3UFlare.j3md");
        RenderState rs = flareMat.getAdditionalRenderState();
        rs.setBlendMode(RenderState.BlendMode.Additive);
        rs.setDepthWrite(false);
        rs.setFaceCullMode(RenderState.FaceCullMode.Off);
        flare = new Geometry("g3u-flare", flareQuad(-40f));
        flare.setMaterial(flareMat);
        flare.setQueueBucket(RenderQueue.Bucket.Transparent);
        flare.setCullHint(Spatial.CullHint.Never);
        root.attachChild(flare);
        postChain = new G3UPost(am, app.getViewPort());
        post = postChain.fpp;
        try {
            gameField = app.getClass().getDeclaredField("game");
            gameField.setAccessible(true);
        } catch (Exception e) { gameField = null; }
        Layers.background = false;
        Layers.bodies = false;
        compileShaders();
        // dev: preview the cinematic controls
        if (System.getProperty("g3u.cityLights") != null) setCityLights(Float.parseFloat(System.getProperty("g3u.cityLights")));
        if (System.getProperty("g3u.limbGlow") != null) setLimbGlow(Float.parseFloat(System.getProperty("g3u.limbGlow")));
        if (System.getProperty("g3u.limbBloom") != null) setLimbBloom(Float.parseFloat(System.getProperty("g3u.limbBloom")));
        if (System.getProperty("g3u.bloomOcclusion") != null) setBloomOcclusion(Boolean.getBoolean("g3u.bloomOcclusion"));
    }

    /**
     * Compiles every shader variant the bodies use, on the first frame (startup), so no warm-up step or warp ever
     * pays for a GLSL compile later.
     */
    private void compileShaders() {
        long t0 = System.nanoTime();
        com.jme3.texture.Texture2D dummy = new com.jme3.texture.Texture2D(new com.jme3.texture.Image(com.jme3.texture.Image.Format.RGBA8, 4, 4,
                com.jme3.util.BufferUtils.createByteBuffer(64), com.jme3.texture.image.ColorSpace.Linear));
        Node n = new Node("g3u-shaders");
        String[][] variants = {{}, {"DetailMap"}, {"RingMap"}, {"DetailMap", "Earth"}, {"DetailMap", "Clouds"}};
        Mesh quad = flareQuad(-9000f);
        for (String[] v : variants) {
            Material m = new Material(am, "homebound/G3UPlanet.j3md");
            m.setTexture("ColorMap", dummy);
            for (String p : v) {
                if (p.endsWith("Map")) m.setTexture(p, dummy); else m.setBoolean(p, true);
            }
            Geometry g = new Geometry("v", quad);
            g.setMaterial(m);
            n.attachChild(g);
        }
        Material halo = new Material(am, "homebound/G3UHalo.j3md");
        Geometry gh = new Geometry("h", quad);
        gh.setMaterial(halo);
        n.attachChild(gh);
        for (int arcs = 0; arcs < 2; arcs++) {
            Material rm = new Material(am, "homebound/G3URing.j3md");
            rm.setTexture("RingMap", dummy);
            if (arcs == 1) { rm.setParam("Arcs", com.jme3.shader.VarType.FloatArray, new float[16]); rm.setInt("ArcCount", 8); }
            Geometry gr = new Geometry("r", quad);
            gr.setMaterial(rm);
            n.attachChild(gr);
        }
        app.getRenderManager().preloadScene(n);
        // the bodies' glow-pass occluder technique too (the bloom renders it on the first frame a body shows)
        for (Spatial c : n.getChildren()) {
            Material m = ((Geometry) c).getMaterial();
            if (m.getMaterialDef().getTechniqueDefs("Glow") == null) continue;
            m.selectTechnique("Glow", app.getRenderManager());
            app.getRenderManager().preloadScene(c);
            m.selectTechnique(com.jme3.material.TechniqueDef.DEFAULT_TECHNIQUE_NAME, app.getRenderManager());
        }
        if (DEBUG) System.out.printf("G3U shaders compiled in %.1f ms%n", (System.nanoTime() - t0) / 1e6);
    }

    /** Direction toward the Sun (world). */
    public Vector3f sunDirection() { return SUN_DIR; }

    // ------------------------------------------------------------------ cinematic hooks
    private float cityLights = 1f, limbGlow = 1f;
    private boolean bloomOcclusion = true;

    /** Earth's city lights, 0 (off, e.g. faded out at sunrise) .. 1 (full). Persists until changed. */
    public void setCityLights(float k) {
        cityLights = Math.max(0f, Math.min(1f, k));
        for (G3UBody r : rigs.values()) r.cityLights = cityLights;
    }

    public float cityLights() { return cityLights; }

    /**
     * Multiplier on every body's limb / twilight scattering (the atmosphere halo, Earth's twilight band at the
     * terminator). 1 = the physical calibration; the finale may push it to ~1.5-2 for the sunrise. Persists.
     */
    public void setLimbGlow(float k) {
        limbGlow = Math.max(0f, k);
        for (G3UBody r : rigs.values()) r.limbGlow = limbGlow;
    }

    public float limbGlow() { return limbGlow; }

    /** Explicit limb bloom, or -1 = automatic (off for the top-down play camera, AUTO_BLOOM for cinematic cameras). */
    private float limbBloom = -1f;
    private static final float AUTO_BLOOM = 0.5f;

    /**
     * Lets the atmosphere halos (the limb glow, Earth's sunrise band) feed the bloom: 0 = off, ~0.5-1 for a cinematic
     * sunrise flare; a negative value restores the default (automatic: off in play, 0.5 whenever the camera leaves the
     * top-down view). The bodies' bloom occluders keep it from blooming over the disk. Persists.
     */
    public void setLimbBloom(float k) { limbBloom = k < 0 ? -1f : k; }

    public float limbBloom() { return limbBloom; }

    private float effectiveLimbBloom() {
        if (limbBloom >= 0) return limbBloom;
        float dy = -app.getCamera().getDirection().y;                 // 1 = the gameplay camera looking straight down
        return AUTO_BLOOM * (1f - (float) smooth(0.9, 0.99, dy));
    }

    /**
     * Depth-aware bloom (on by default): every globe also renders into the bloom's glow buffer as a black, depth-
     * writing occluder (technique "Glow" of G3UPlanet.j3md), so a glowing object behind a planet no longer bleeds
     * its bloom through the planet. Works for every glowing prop; costs one extra draw per visible body.
     */
    public void setBloomOcclusion(boolean on) {
        bloomOcclusion = on;
        for (G3UBody r : rigs.values()) r.occlude = on;
    }

    public boolean bloomOcclusion() { return bloomOcclusion; }

    /** The body's node (child 0 = globe) if the universe or a cutscene currently shows it, else null. */
    public Node bodyNode(String id) {
        G3UBody r = rigs.get(id);
        return r == null || r.node.getParent() == null ? null : r.node;
    }

    /** The body's globe geometry (its local scale is the radius in world units), or null if it has no rig yet. */
    public Geometry bodyGlobe(String id) {
        G3UBody r = rigs.get(id);
        return r == null ? null : (Geometry) r.node.getChild(0);
    }

    /** The Sun flare quad (gameplay layout) and the sky node, for the cinematics layer. */
    public Geometry flare() { return flare; }

    public Node skyNode() { return sky.node; }

    private void applyHooks(G3UBody r) {
        r.cityLights = cityLights;
        r.limbGlow = limbGlow;
        r.occlude = bloomOcclusion;
        r.limbBloom = effectiveLimbBloom();
    }

    /** Linear HDR sunlight colour used on the bodies (actors may match it). */
    public ColorRGBA sunColor() { return new ColorRGBA(sunColor.x, sunColor.y, sunColor.z, 1); }

    /** Adds a filter that must run on the HDR image, before bloom / tone mapping / FXAA / grain. */
    public void addHdrFilter(Filter f) { postChain.addHdrFilter(f); }

    /** Called every frame after the simulation step. world is the visible world (attract or game). */
    public void sync(World world, float tpf) {
        long t0 = System.nanoTime();
        if (DEBUG && renderThread == null) { renderThread = Thread.currentThread(); startWatchdog(); }
        syncImpl(world, tpf);
        if (DEBUG) {
            long dt = System.nanoTime() - t0;
            if (dt > 2_000_000L) System.out.printf("G3Universe.sync slow frame %.2f ms (t=%.2f)%n", dt / 1e6, time);
            if (tpf > 0.025f) System.out.printf("FRAME SPIKE tpf %.1f ms at t=%.2f%n", tpf * 1e3, time);
            prof += dt; profN++;
            lastSyncNs = System.nanoTime();
            if (profN >= 600) { System.out.printf("G3Universe.sync avg %.3f ms%n", prof / 1e6 / profN); prof = 0; profN = 0; }
        }
    }

    static final boolean DEBUG = Boolean.getBoolean("g3u.debug");

    // dev: a watchdog that prints the render thread's stack whenever a frame stalls (find who blocks it)
    private volatile long lastSyncNs = System.nanoTime();
    private volatile Thread renderThread;
    private void startWatchdog() {
        Thread w = new Thread(() -> {
            long reported = 0;
            while (true) {
                try { Thread.sleep(20); } catch (InterruptedException e) { return; }
                long now = System.nanoTime(), last = lastSyncNs;
                Thread rt = renderThread;
                if (rt != null && now - last > 60_000_000L && last != reported) {
                    reported = last;
                    StringBuilder sb = new StringBuilder("STALL > 60 ms at uptime " + G3UTex.up() + " ms; render thread:" + System.lineSeparator());
                    for (StackTraceElement e : rt.getStackTrace()) sb.append("    at ").append(e).append(System.lineSeparator());
                    System.out.print(sb);
                }
            }
        }, "g3u-watchdog");
        w.setDaemon(true);
        w.start();
    }

    private long prof; private int profN;

    // ------------------------------------------------------------------ warm-up: one small GPU step per frame
    private final java.util.ArrayList<String> warmFirst = new java.util.ArrayList<>();
    private G3UBody warming;
    private int warmPart;

    /**
     * The bodies whose maps stay on the GPU: this level's waypoints (with Earth beside the Moon) and the next level's
     * first one (endless mode: the previous, current and next two worlds of the tour). A 2K body costs 11 to 22 MB of
     * video memory and all seventeen together ~165 MB, more than a small VRAM budget can spare, so the rest are
     * released ({@link #evict}) and re-uploaded in the background when a level needs them again.
     */
    private final java.util.HashSet<String> keep = new java.util.HashSet<>();
    private Bodies.Body keptFor;

    /**
     * Brings bodies onto the GPU in the background of normal frames: at most one step per frame (create the rig, upload
     * one texture, or compile/upload one part), current level first, so a warp or a new level never hitches.
     */
    private void warmTick() {
        evict();
        if (warming != null) {
            if (G3UTex.uploadStep(app.getRenderer(), warming.tex)) return;
            if (warmPart < warming.node.getQuantity()) {
                long t0 = System.nanoTime();
                if (warmPart == 0) warming.place(PARK, PARK, 100, app.getCamera().getLocation(), SUN_DIR, sunColor);
                app.getRenderManager().preloadScene(warming.node.getChild(warmPart));
                if (DEBUG) System.out.printf("G3U warm %s part %d in %.2f ms%n", warming.id, warmPart, (System.nanoTime() - t0) / 1e6);
                warmPart++;
                return;
            }
            warming = null;
        }
        String next = null;
        for (String id : warmFirst) if (!rigs.containsKey(id) && G3UTex.ready(id)) { next = id; break; }
        if (next == null) return;
        long t0 = System.nanoTime();
        warming = new G3UBody(am, next);
        applyHooks(warming);
        rigs.put(next, warming);
        warmPart = 0;
        if (DEBUG) System.out.printf("G3U warm %s rig in %.2f ms%n", next, (System.nanoTime() - t0) / 1e6);
    }

    private static final Vector3f PARK = new Vector3f(640, -9000, 360);

    /**
     * Frees the GPU maps of rigs outside {@link #keep} that are not on screen (still attached from last frame: shown,
     * departing or borrowed by a cinematic). Runs before this frame attaches anything, at most one body per frame.
     */
    private void evict() {
        if (world == null) return;
        for (java.util.Iterator<Map.Entry<String, G3UBody>> it = rigs.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, G3UBody> e = it.next();
            G3UBody r = e.getValue();
            if (keep.contains(e.getKey()) || r.node.getParent() != null) continue;
            it.remove();
            if (warming == r) warming = null;
            arriveAt.remove(e.getKey());
            G3UTex.release(app.getRenderer(), r.tex);
            if (DEBUG) System.out.printf("G3U: [%d] released %s%n", G3UTex.up(), e.getKey());
            return;
        }
    }

    /** Endless mode: the kept window follows the tour (recomputed when the shown world changes). */
    private void followTour(World w) {
        Bodies.Body b = w.bg.body();
        if (!w.level.endless || b == keptFor) return;
        keptFor = b;
        java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>();
        int i = 0;
        if (b != null) {
            ids.add(b.id);
            i = java.util.Arrays.asList(Levels.TOUR).indexOf(b.id);
        }
        for (int k = 1; k <= 2; k++) ids.add(Levels.TOUR[Math.floorMod(i + k, Levels.TOUR.length)]);
        if (w.bg.previousBody() != null) ids.add(w.bg.previousBody().id);
        if (ids.contains("moon")) ids.add("earth");
        setKeep(ids);
    }

    private void setKeep(java.util.LinkedHashSet<String> ids) {
        keep.clear();
        keep.addAll(ids);
        warmFirst.clear();
        warmFirst.addAll(ids);
        G3UTex.prioritize(warmFirst);
    }

    // ------------------------------------------------------------------ dev hooks
    private final double playAt = Double.parseDouble(System.getProperty("g3u.playAt", "-1"));
    private final double warpAt = Double.parseDouble(System.getProperty("g3u.warpAt", "3"));
    private boolean played;
    // dev: -Dg3u.gallery=jupiter,moon,...  shows each body for g3u.galleryDt seconds (with -Dg3u.zoom / -Dg3u.center)
    private final String[] gallery = System.getProperty("g3u.gallery") == null ? null : System.getProperty("g3u.gallery").split(",");
    private final double galleryDt = Double.parseDouble(System.getProperty("g3u.galleryDt", "2"));
    private final double galleryAt = Double.parseDouble(System.getProperty("g3u.galleryAt", "9"));
    private final float zoom = Float.parseFloat(System.getProperty("g3u.zoom", "1"));
    private final boolean center = Boolean.getBoolean("g3u.center");
    private int dbgTick;

    private void devHooks(World world) {
        if (playAt >= 0 && !played && time > playAt && gameField != null) {
            played = true;
            try { ((Game) gameField.get(app)).startCampaign(); } catch (Exception e) { e.printStackTrace(); }
        }
        if (played && gameField != null) {
            try {
                Game g = (Game) gameField.get(app);
                if (g.state == Game.State.STORY && g.stateTime() > 0.5) g.skipStory();
            } catch (Exception e) { e.printStackTrace(); }
        }
        if (warpTest != null && world != null && time > warpAt && !warpTested) { warpTested = true; world.bg.setBody(warpTest, false); }
    }

    // ------------------------------------------------------------------ per frame
    /** The waypoint transition: the departing body sweeps past until SWAP, the new one approaches after it. */
    static final double SWAP = 0.5;

    private void syncImpl(World world, float tpf) {
        time += tpf;
        devHooks(world);
        warmTick();
        float lb = effectiveLimbBloom();
        for (G3UBody r : rigs.values()) r.limbBloom = lb;
        if (world == null) { bodies.setCullHint(Spatial.CullHint.Always); return; }
        if (world != this.world) reset(world);
        followTour(world);
        if (!world.ship.dead) { camX = world.ship.x - Art.W / 2.0; camY = world.ship.y - Art.H / 2.0; }
        Camera cam = app.getCamera();
        // the letterbox can change after the processors were reshaped (window resize / fullscreen): re-fit the
        // post chain's buffers to the camera's current viewport
        String vpKey = cam.getWidth() + "x" + cam.getHeight() + ":" + cam.getViewPortLeft() + "," + cam.getViewPortRight() + "," + cam.getViewPortBottom() + "," + cam.getViewPortTop();
        if (!vpKey.equals(lastViewport)) {
            if (lastViewport != null && post.isInitialized()) post.reshape(app.getViewPort(), cam.getWidth(), cam.getHeight());
            lastViewport = vpKey;
        }
        // device px per logical px, measured on the 16:9 play frame (the view may extend around it: ViewExtent)
        float pxScale = cam.getHeight() * (cam.getViewPortTop() - cam.getViewPortBottom()) / ViewExtent.y / Art.H;
        // the screen-space Sun flare quad covers the whole view: stretch it about the frame centre
        // (8% oversize: the quad lies a little below the plane and the camera breathes / shakes, so it must not
        // end short of the screen edge; Extent grows with it, so the flare maps to the same logical points)
        float fxk = ViewExtent.x * 1.08f, fyk = ViewExtent.y * 1.08f;
        flare.setLocalTranslation(640f * (1f - fxk), 0f, 360f * (1f - fyk));
        flare.setLocalScale(fxk, 1f, fyk);
        flareMat.setVector2("Extent", new Vector2f(fxk, fyk));
        Background bg = world.bg;
        double swap = bg.swapProgress();
        if (DEBUG && swap < 1 && (int) (time * 10) != dbgTick) { dbgTick = (int) (time * 10); System.out.printf("WARP t=%.2f bgTime=%.2f swap=%.3f%n", time, bg.time(), swap); }
        sky.update(camX, camY, bg.time(), swap, pxScale);

        boolean codex = codex();
        bodies.setCullHint(codex ? Spatial.CullHint.Always : Spatial.CullHint.Inherit);
        flare.setCullHint(codex ? Spatial.CullHint.Always : Spatial.CullHint.Never);
        if (codex) return;

        Bodies.Body body = bg.body(), prev = bg.previousBody();
        if (forceBody != null && swap >= 1) body = Bodies.get(forceBody);
        if (gallery != null && swap >= 1 && time > galleryAt) body = Bodies.get(gallery[Math.min(gallery.length - 1, (int) ((time - galleryAt) / galleryDt))]);
        expo = 1f;
        for (G3UBody r : rigs.values()) r.node.removeFromParent();
        Vector3f camPos = cam.getLocation();
        double au = body == null ? 30 : body.au;
        boolean moving = swap < 1;
        if (moving && prev != null && swap < SWAP) {
            // leg 1: we fly past the departing world; it stays solid and sweeps off-frame, growing in true perspective
            double u = swap / SWAP;
            if (prev.id.equals("moon"))
                depart("earth", 380 - camX * 0.03, 900 - camY * 0.03, 300, DIST * 1.5f, u, camPos);
            depart(prev.id, prev.x - camX * 0.05, prev.y - camY * 0.05, prev.radius, DIST, u, camPos);
        } else if (body != null) {
            // leg 2 (after the flash): the new world approaches along its own view ray
            double v = !moving ? 1 : prev == null ? swap : (swap - SWAP) / (1 - SWAP);
            float k = (float) (K_FAR + (1 - K_FAR) * Art.easeOutCubic(Math.max(0, Math.min(1, v))));
            // the new world fades up from black right after the cut (opaque all the while: it hides the stars behind)
            expo = moving && prev != null ? (float) smooth(0.0, 0.12, v) : 1f;
            if (moving && prev != null) { arriveAt.putIfAbsent(body.id, -1e9); arriveAt.putIfAbsent("earth", -1e9); }
            if (body.id.equals("moon")) show("earth", 380 - camX * 0.03, 900 - camY * 0.03, 300, DIST * 1.5f, k, camPos);
            show(body.id, body.x - camX * 0.05, body.y - camY * 0.05, body.radius, DIST, k, camPos);
        }
        if (prev != null && moving) {
            double t = smooth(0.25, 0.85, swap);
            au = Math.exp(Math.log(prev.au) + (Math.log(au) - Math.log(prev.au)) * t);
        }
        // the jump flash: a short star-burst at the swap, hiding the cut between the two legs
        float flash = moving && prev != null ? (float) Math.exp(-Math.pow((swap - SWAP) / 0.03, 2)) : 0f;
        flareMat.setFloat("Flash", flash);
        updateFlare(au);
    }

    /** When each shown body first appeared in this world (it then approaches from far away, see show). */
    private final Map<String, Double> arriveAt = new HashMap<>();
    /** Dev scenes and screenshots want the body from the first frame (built synchronously if needed). */
    private static final boolean SYNC_BODIES = System.getProperty("hb.scene") != null && !"title".equals(System.getProperty("hb.scene"));

    /** Arriving bodies start this far along their view ray (relative size), then approach. */
    private static final float K_FAR = 0.07f;

    private G3UBody rig(String id) {
        G3UBody r = rigs.get(id);
        if (r == null) {
            long t0 = System.nanoTime();
            r = new G3UBody(am, id);
            applyHooks(r);
            rigs.put(id, r);
            if (DEBUG) System.out.printf("G3U: rig %s built on demand in %.1f ms%n", id, (System.nanoTime() - t0) / 1e6);
        }
        return r;
    }

    private final Vector3f c0 = new Vector3f(), cNow = new Vector3f();

    /**
     * Shows a settled body whose 2D layout is (sx, sy, radius) at camera distance dist; k below 1 places it further
     * out along its own view ray (same screen position, smaller), for the approach after a warp.
     */
    private void show(String id, double sx, double sy, double radius, float dist, float k, Vector3f camPos) {
        // never stall the render thread on a body whose maps are still being generated: it arrives once ready
        if (!rigs.containsKey(id) && !G3UTex.ready(id) && !SYNC_BODIES) { arriveAt.remove(id); return; }
        Double t0 = arriveAt.get(id);
        if (t0 == null) arriveAt.put(id, t0 = time);
        double ai = (time - t0) / 1.6;
        if (ai < 1) k = Math.min(k, (float) (K_FAR + (1 - K_FAR) * Art.easeOutCubic(Math.max(0, ai))));
        G3UBody r = rig(id);
        if (center) { sx = 640; sy = 360; }
        k *= zoom;
        float s = dist / CAM_H;
        float wx = 640 + (float) (sx - 640) * s, wz = 360 + (float) (sy - 360) * s;
        float d = dist / k;
        cNow.set(640 + (wx - 640) / k, CAM_H - d, 360 + (wz - 360) / k);
        r.place(cNow, cNow, (float) radius * s, camPos, SUN_DIR, expo >= 1 ? sunColor : sunExpo.set(sunColor).multLocal(expo));
        bodies.attachChild(r.node);
        if (OCC_TEST) occTest(cNow, (float) radius * s / k);
    }

    // dev: -Dg3u.occTest=true puts a glowing orb behind the shown body's limb (checks the bloom occluders)
    private static final boolean OCC_TEST = Boolean.getBoolean("g3u.occTest");
    private Geometry occOrb;

    private void occTest(Vector3f c, float r) {
        if (occOrb == null) {
            occOrb = new Geometry("g3u-occtest", new com.jme3.scene.shape.Sphere(16, 24, 1f));
            Material m = new Material(am, "Common/MatDefs/Misc/Unshaded.j3md");
            m.setColor("Color", new ColorRGBA(1f, 0.3f, 1f, 1f));
            m.setColor("GlowColor", new ColorRGBA(1f, 0.3f, 1f, 1f));
            occOrb.setMaterial(m);
            root.attachChild(occOrb);
        }
        // straddling the left limb, far behind the planet
        occOrb.setLocalTranslation(c.x - r * 1.0f, c.y - r * 2.5f, c.z);
        occOrb.setLocalScale(r * 0.35f);
    }

    private float expo = 1f;
    private final Vector3f sunExpo = new Vector3f();

    /**
     * The departing body at progress u (0..1): we close in on it and pass it, so it moves toward the camera (never
     * above the play plane) and sideways out of the frame along its screen direction, keeping its world orientation.
     * At u = 1 the whole body, rings and halo included, is outside the frame.
     */
    private void depart(String id, double sx, double sy, double radius, float dist, double u, Vector3f camPos) {
        G3UBody r = rig(id);
        float s = dist / CAM_H;
        float rw = (float) radius * s;
        c0.set(640 + (float) (sx - 640) * s, CAM_H - dist, 360 + (float) (sy - 360) * s);
        double dx = sx - 640, dy = sy - 360, len = Math.hypot(dx, dy);
        if (len < 1) { dx = 1; dy = 0; len = 1; }
        double ux = dx / len, uy = dy / len;
        float ext = r.extent();
        double dEnd = Math.max(CAM_H + ext * rw * 1.05 + 250, dist * 0.25);
        double l0 = len * s;
        double need = 780 * dEnd / CAM_H + ext * rw * 1.12;
        double a = Math.max(0, need - l0);
        double eA = u * u, eL = u * u * u * (2 - u);          // approach first, then the sideways sweep
        double d = dist + (dEnd - dist) * eA;
        double l = l0 + a * eL;
        cNow.set((float) (640 + ux * l), (float) (CAM_H - d), (float) (360 + uy * l));
        r.place(cNow, c0, rw, camPos, SUN_DIR, sunColor);
        bodies.attachChild(r.node);
    }

    private void reset(World w) {
        this.world = w;
        arriveAt.clear();
        Background.Palette p = w.bg.palette();
        int idx = 0;
        for (int i = 0; i < Background.PALETTES.length; i++) if (Background.PALETTES[i] == p) idx = i;
        sky.setPalette(p, idx * 977L + 41);
        // this level's bodies go to the front of both the CPU build queue and the GPU warm-up, and only they (with the
        // next level's first world, so the next level opens without an upload) stay on the GPU
        keptFor = null;
        if (w.level.endless) return; // followTour picks the window
        java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>();
        if (w.bg.body() != null) ids.add(w.bg.body().id);
        for (int i = 0; i < w.level.waveCount(); i++) ids.add(w.level.bodyFor(i));
        int li = java.util.Arrays.asList(Levels.CAMPAIGN).indexOf(w.level);
        if (li >= 0 && li + 1 < Levels.CAMPAIGN.length) ids.add(Levels.CAMPAIGN[li + 1].bodyFor(0));
        if (ids.contains("moon")) ids.add("earth");
        setKeep(ids);
    }

    private boolean codex() {
        if (gameField == null) return false;
        try {
            Game g = (Game) gameField.get(app);
            return g != null && g.state == Game.State.CODEX;
        } catch (Exception e) { return false; }
    }

    // ------------------------------------------------------------------ the Sun
    /** Key frames by distance from the Sun (AU): sunX, sunY, core, coreSize, glare, glareRadius, spikes, streak, ghosts. */
    private static final double[][] SUN = {
            {1.0, -200, -150, 60, 9, 0.95, 240, 0.25, 0.07, 0.050},
            {1.52, -160, -120, 60, 8, 0.85, 210, 0.30, 0.07, 0.045},
            {5.2, -40, -30, 70, 5, 0.75, 150, 0.50, 0.06, 0.035},
            {9.54, 440, 74, 80, 1.9, 0.05, 20, 0.35, 0.03, 0.012},
            {30.1, 450, 70, 60, 1.4, 0.03, 14, 0.25, 0.02, 0.0},
    };

    private void updateFlare(double au) {
        double la = Math.log(Math.max(1, Math.min(30.1, au)));
        int i = 0;
        while (i < SUN.length - 2 && la > Math.log(SUN[i + 1][0])) i++;
        double t = (la - Math.log(SUN[i][0])) / (Math.log(SUN[i + 1][0]) - Math.log(SUN[i][0]));
        t = Math.max(0, Math.min(1, t));
        double[] v = new double[SUN[0].length];
        for (int k = 1; k < v.length; k++) v[k] = SUN[i][k] + (SUN[i + 1][k] - SUN[i][k]) * t;
        // the Sun drifts with the far parallax layer
        flareMat.setVector2("SunPos", new Vector2f((float) (v[1] - camX * 0.02), (float) (v[2] - camY * 0.02)));
        flareMat.setVector3("Tint", new Vector3f(1.0f, 0.93f, 0.84f));
        flareMat.setFloat("Core", (float) v[3]);
        flareMat.setFloat("CoreSize", (float) v[4]);
        flareMat.setFloat("Glare", (float) v[5]);
        flareMat.setFloat("GlareRadius", (float) v[6]);
        flareMat.setFloat("Spikes", (float) v[7]);
        flareMat.setFloat("Streak", (float) v[8]);
        flareMat.setFloat("Ghosts", (float) v[9]);
        flareMat.setFloat("Rays", 1f);
        flareMat.setFloat("Time", (float) time);
    }

    /** A quad exactly covering the view at height y (the camera looks straight down), uv = logical screen / size. */
    private static Mesh flareQuad(float y) {
        float s = (CAM_H - y) / CAM_H;
        float x0 = 640 - 640 * s, x1 = 640 + 640 * s, z0 = 360 - 360 * s, z1 = 360 + 360 * s;
        Mesh m = new Mesh();
        m.setBuffer(VertexBuffer.Type.Position, 3, new float[]{x0, y, z0, x1, y, z0, x1, y, z1, x0, y, z1});
        m.setBuffer(VertexBuffer.Type.TexCoord, 2, new float[]{0, 0, 1, 0, 1, 1, 0, 1});
        m.setBuffer(VertexBuffer.Type.Index, 3, new int[]{0, 1, 2, 0, 2, 3});
        m.updateBound();
        return m;
    }

    private static double smooth(double a, double b, double x) {
        double t = Math.max(0, Math.min(1, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }
}
