package homebound;

import com.jme3.asset.AssetManager;
import com.jme3.material.Material;
import com.jme3.material.RenderState;
import com.jme3.math.FastMath;
import com.jme3.math.Vector3f;
import com.jme3.scene.Mesh;
import com.jme3.texture.Image;
import com.jme3.texture.Texture;
import com.jme3.texture.TextureCubeMap;
import com.jme3.texture.image.ColorSpace;
import com.jme3.util.BufferUtils;

import java.awt.Color;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Asset library for the GPU actors: background-baked meshes (all R3 models), material templates, the procedural
 * sky cube used for reflections, and colour helpers.
 */
final class G3ALib {
    final AssetManager am;
    private final Map<String, Future<Mesh>> meshes = new ConcurrentHashMap<>();
    private final Map<String, Mesh> ready = new HashMap<>();
    private final ExecutorService pool;
    final Material steelTpl, alienTpl, propTpl, fxUnder, fxOver, shellTpl;
    TextureCubeMap sky;

    /** Exposure of the universe finish pass (applied to everything after the actors render). */
    static final float POST_EXPOSURE = 1.6f;
    /** Actor-side exposure: actors were tuned at a total of 1.2, the finish pass supplies 1.6 of it. */
    static final float EXPOSURE = 1.2f / POST_EXPOSURE;

    G3ALib(AssetManager am) {
        this.am = am;
        int threads = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 3));
        pool = Executors.newFixedThreadPool(threads, r -> { Thread t = new Thread(r, "g3a-bake"); t.setDaemon(true); t.setPriority(Thread.NORM_PRIORITY - 1); return t; });

        steelTpl = actorMat(0.56f, 0.56f, 0.58f, 0.09f, 0.12f, 0.22f);
        steelTpl.setVector3("Rim", new Vector3f(0.02f, 0.03f, 0.05f));
        alienTpl = actorMat(0.16f, 0.13f, 0.20f, 0.12f, 0.06f, 0.20f);
        // violet Fresnel rim (slightly blooming) so dark chitin reads over black space and bright planets alike
        alienTpl.setVector3("Rim", new Vector3f(0.30f, 0.08f, 0.50f));
        alienTpl.setFloat("RimGlow", 0.35f);
        propTpl = actorMat(0.40f, 0.40f, 0.42f, 0.10f, 0.11f, 0.20f);
        propTpl.setVector3("Rim", new Vector3f(0.04f, 0.04f, 0.06f));

        fxUnder = fxMat(true);
        fxOver = fxMat(false);
        shellTpl = new Material(am, "homebound/G3AShell.j3md");
        shellTpl.setFloat("Exposure", EXPOSURE);
        shellTpl.setFloat("GlowAmt", 0.8f);
        shellTpl.setFloat("Hit", 0);
        shellTpl.setFloat("Time", 0);
        shellTpl.setFloat("Strength", 1);
        shellTpl.setInt("Mode", 0);
        shellTpl.setVector4("Color", new com.jme3.math.Vector4f(0.1f, 0.6f, 1f, 1f));
        RenderState rs = shellTpl.getAdditionalRenderState();
        rs.setBlendMode(RenderState.BlendMode.Additive);
        rs.setDepthWrite(false);
        rs.setFaceCullMode(RenderState.FaceCullMode.Back);

        queueAll();
    }

    private Material actorMat(float cr, float cg, float cb, float fr, float fg, float fb) {
        Material m = new Material(am, "homebound/G3AActor.j3md");
        m.setFloat("Flash", 0);
        m.setFloat("Emis", 1);
        m.setVector3("EmisTint", new Vector3f(1, 1, 1));
        m.setFloat("GlowAmt", 1);
        m.setVector3("RigCam", new Vector3f(cr, cg, cb));
        m.setVector3("RigFill", new Vector3f(fr, fg, fb));
        m.setFloat("SunGlow", 0.5f);
        m.setFloat("Sun", 3.1f);
        m.setFloat("Exposure", EXPOSURE);
        m.setVector3("Rim", new Vector3f(0, 0, 0));
        m.setFloat("Dim", 1);
        m.setInt("Debug", Integer.getInteger("hb.g3a.debug", 0));
        m.setFloat("Seed", 0);
        m.setFloat("RockR", 30);
        m.setFloat("SkyAmt", 1);
        m.setFloat("RimGlow", 0);
        bindLights(m);
        m.getAdditionalRenderState().setFaceCullMode(RenderState.FaceCullMode.Off);
        return m;
    }

    /**
     * Dynamic point lights shared by every actor material: the same Vector4f objects are bound to all of them and
     * mutated in place each frame (jME copies the value into the shader uniform at every draw).
     */
    static final com.jme3.math.Vector4f[] XP = new com.jme3.math.Vector4f[4], XC = new com.jme3.math.Vector4f[4];
    private static final String[] XPN = {"XP0", "XP1", "XP2", "XP3"}, XCN = {"XC0", "XC1", "XC2", "XC3"};
    static { for (int i = 0; i < 4; i++) { XP[i] = new com.jme3.math.Vector4f(0, 0, 0, 1); XC[i] = new com.jme3.math.Vector4f(); } }

    static void bindLights(Material m) {
        for (int i = 0; i < 4; i++) { m.setVector4(XPN[i], XP[i]); m.setVector4(XCN[i], XC[i]); }
    }

    private Material fxMat(boolean depthTest) {
        Material m = new Material(am, "homebound/G3AFx.j3md");
        m.setBoolean("Plane", true);
        m.setFloat("GlowAmt", 0.85f);
        m.setFloat("Exposure", EXPOSURE);
        RenderState rs = m.getAdditionalRenderState();
        rs.setBlendMode(RenderState.BlendMode.PremultAlpha);
        rs.setDepthWrite(false);
        rs.setDepthTest(depthTest);
        rs.setFaceCullMode(RenderState.FaceCullMode.Off);
        return m;
    }

    void setSky(TextureCubeMap t) {
        sky = t;
        for (Material m : new Material[]{steelTpl, alienTpl, propTpl}) m.setTexture("Sky", t);
    }

    // ------------------------------------------------------------------------------------------ meshes
    private void submit(String key, java.util.function.Supplier<Mesh> job) {
        meshes.put(key, pool.submit(job::get));
    }

    /** The mesh for key, or null while it is still baking. */
    Mesh mesh(String key) {
        Mesh m = ready.get(key);
        if (m != null) return m;
        Future<Mesh> f = meshes.get(key);
        if (f == null || !f.isDone()) return null;
        try { m = f.get(); } catch (Exception e) { e.printStackTrace(); meshes.remove(key); return null; }
        if (Boolean.getBoolean("hb.g3a.prof")) System.out.println("G3A mesh " + key + ": " + m.getVertexCount() + " verts, " + m.getTriangleCount() + " tris");
        ready.put(key, m);
        return m;
    }

    boolean allReady() {
        for (Future<Mesh> f : meshes.values()) if (!f.isDone()) return false;
        return true;
    }

    static String rockKey(int kind, int size, int variant) { return "rock" + kind + size + variant; }

    private void queueAll() {
        submit("ship", () -> G3AMesh.build(Models.ship(), 0.7, new int[]{1, 3, 0, 0, 0, 4}, 0, 0.25));
        submit("drone", () -> G3AMesh.build(AlienModels.drone(), 0.5, new int[]{2, 2, 2, 0, 0}, 0, 0.22));
        submit("lancer", () -> G3AMesh.build(AlienModels.lancer(), 0.5, new int[]{2, 2, 0, 0}, 0, 0.22));
        submit("gunner", () -> G3AMesh.build(AlienModels.gunner(), 0.55, new int[]{2, 2, 2}, 0, 0.25));
        submit("gunnerGun", () -> G3AMesh.build(AlienModels.gunnerGun(), 0.5, new int[]{2, 2, 0, 0}, 0, 0.22));
        submit("missile", () -> G3AMesh.build(AlienModels.missile(), 0.4, new int[]{0}));
        submit("orbiter", () -> G3AMesh.build(AlienModels.orbiter(), 0.4, new int[]{0, 0}));
        for (int k = 0; k < 3; k++) { final int kk = k; submit("pk" + k, () -> G3AMesh.build(pickupModel(kk), 0.4, new int[]{0, 0, 0})); }
        for (int size : new int[]{3, 2, 1}) for (int kind = 0; kind < 4; kind++) for (int v = 0; v < Assets.ROCK_VARIANTS[size]; v++) {
            final int sz = size, kd = kind, vv = v;
            double edge = size == 3 ? 1.35 : size == 2 ? 1.0 : 0.7;
            int[] cls = kind == Asteroid.MOLTEN ? new int[]{6, 0} : kind == Asteroid.CRYSTAL ? new int[]{7, 8} : kind == Asteroid.ICE ? new int[]{9, 0} : new int[]{5, 0};
            submit(rockKey(kind, size, v), () -> G3AMesh.build(kd == Asteroid.ICE ? iceRock(Asteroid.RADIUS[sz], vv) : Models.asteroid(kd, Asteroid.RADIUS[sz], vv), edge, cls, Asteroid.RADIUS[sz] * 0.06));
        }
        for (int d = 0; d < 3; d++) { final int dd = d; submit("boss" + d, () -> G3AMesh.build(BossModels.body(dd), 1.3, new int[]{0, 0, 2, 0, 2}, 0, 0.6)); }
        submit("ring", () -> G3AMesh.build(BossModels.ring(), 1.0, new int[]{0, 0}, 0, 0.4));
        for (int p = 0; p < 3; p++) { final int pp = p; submit("eye" + p, () -> G3AMesh.build(BossModels.eye(pp), 0.9, new int[]{0}, 0, 0.3)); }
        for (int i = 0; i < BossModels.PLATES; i++) { final int ii = i; submit("plate" + i, () -> G3AMesh.build(bossPlate(ii), 1.3, new int[]{0, 0, 2, 0, 2}, 0, 0.6)); }
        for (int i = 0; i < 2; i++) { final int ii = i; submit("spire" + i, () -> G3AMesh.build(spireTip(ii == 0), 1.0, new int[]{0, 0, 2, 0, 2})); }
    }

    /** The noise seed Models.asteroid uses for a rock (shader-side detail must match the per-vertex bake). */
    static float rockSeed(int kind, int size, int variant) {
        double R = Asteroid.RADIUS[size];
        return (float) (new java.util.Random(variant * 7919L + kind * 131L + (long) R * 17).nextDouble() * 100);
    }

    /**
     * Ice rocks: the same body as Models.asteroid(ICE) (same random stream, same material), but tessellated two
     * levels coarser so the shader's face normals give crisp, glassy facets.
     */
    static R3.Model iceRock(double R, int variant) {
        int kind = Asteroid.ICE;
        R3.Model md = Models.asteroid(kind, R, variant);
        java.util.Random rnd = new java.util.Random(variant * 7919L + kind * 131L + (long) R * 17);
        double seed = rnd.nextDouble() * 100;
        double ex = 1 + rnd.nextDouble() * 0.22, ey = 1 - rnd.nextDouble() * 0.12, ez = 1 - rnd.nextDouble() * 0.15;
        int nc = 4;
        double[][] cr = new double[nc][];
        for (int i = 0; i < nc; i++) {
            double[] d = R3.norm(new double[]{rnd.nextGaussian(), rnd.nextGaussian(), rnd.nextGaussian()});
            double size = (i < 2 ? 0.45 : 0.16 + rnd.nextDouble() * 0.28);
            cr[i] = new double[]{d[0], d[1], d[2], size, 0.08 + rnd.nextDouble() * 0.08};
        }
        double lump = 0.12;
        java.util.function.ToDoubleFunction<double[]> rad = d -> {
            double x = d[0] * ex, y = d[1] * ey, z = d[2] * ez;
            double base = Math.sqrt(x * x + y * y + z * z);
            double n = R3.fbm(d[0] * 1.6 + seed, d[1] * 1.6, d[2] * 1.6, 4) - 0.5;
            double fine = R3.fbm(d[0] * 5 + seed, d[1] * 5, d[2] * 5, 2) - 0.5;
            double r = base * (1 + n * lump * 2 + fine * 0.04);
            for (double[] c : cr) {
                double dot = d[0] * c[0] + d[1] * c[1] + d[2] * c[2];
                double ang = Math.acos(Math.max(-1, Math.min(1, dot)));
                double q = ang / c[3];
                if (q < 1.6) {
                    double bowl = q < 1 ? (q * q - 1) * c[4] : 0;
                    double rim = Math.exp(-(q - 1) * (q - 1) / 0.04) * c[4] * 0.35;
                    r += bowl + rim;
                }
            }
            return r * 0.86;
        };
        R3.Mesh m = new R3.Mesh();
        int sub = R > 40 ? 3 : R > 20 ? 2 : 1;
        m.icoBlob(sub, d -> rad.applyAsDouble(d) * R, 0);
        md.mesh = m;
        return md;
    }

    /** One torn armour plate of the Crown (same profile and material as BossModels.body), centred on its own pivot. */
    static R3.Model bossPlate(int i) {
        R3.Model body = BossModels.body(1);
        R3.Mesh m = new R3.Mesh();
        double[] pr = {41.5, 44.2, 51, 62, 76, 88, 94.2, 95};
        double[] pz = {4, 10.6, 16, 18.4, 17.4, 12.6, 5.6, 0.5};
        double gap = Math.toRadians(2.6);
        double a0 = i * Math.PI * 2 / BossModels.PLATES + gap, a1 = (i + 1) * Math.PI * 2 / BossModels.PLATES - gap;
        m.revolve(pr, pz, 16, a0, a1, 0, 0, 4);
        R3.Model md = new R3.Model();
        md.mesh = m;
        md.mats = body.mats;
        md.rig = R3.ALIEN;
        return md;
    }

    /** The snapped-off outer part of a crown blade, along +x from the break. */
    static R3.Model spireTip(boolean longBlade) {
        R3.Model body = BossModels.body(0);
        R3.Mesh m = new R3.Mesh();
        double len = longBlade ? 47 : 33, w = longBlade ? 11.5 : 9.5;
        double[] ts = {len * 0.32, len * 0.55, len * 0.85, len};
        double[] rr = {w * 0.72, w * 0.58, w * 0.25, 0};
        m.lathe(new double[]{86 - len * 0.32, 0, 3}, new double[]{1, 0, 0.05}, new double[]{0, 0, 1}, ts, rr, 6, -Math.PI, Math.PI, 2, 1, 0.5);
        R3.Model md = new R3.Model();
        md.mesh = m;
        md.mats = body.mats;
        md.rig = R3.ALIEN;
        return md;
    }

    /** Pickups: 0 score shard (cyan crystal), 1 weapon power core (gold hex cell), 2 hull repair canister (green). */
    static R3.Model pickupModel(int kind) {
        R3.Mesh m = new R3.Mesh();
        double[] cyan = R3.col(0x36E2FF), gold = R3.col(0xFFC94A), green = R3.col(0x5CFF9D);
        R3.Model md = new R3.Model();
        md.mesh = m;
        switch (kind) {
            case 0 -> {
                m.lathe(new double[]{0, 0, 0}, new double[]{1, 0, 0}, new double[]{0, 0, 1}, new double[]{-5.5, -1.2, 1.2, 5.5}, new double[]{0, 3.2, 3.2, 0}, 6, -Math.PI, Math.PI, 0);
                md.mats = new R3.Material[]{s -> {
                    s.r = 0.05; s.g = 0.25; s.b = 0.32; s.metal = 0; s.rough = 0.06; s.clear = 1; s.clearRough = 0.03; s.transl = 0.8;
                    double f = Math.abs(s.px) / 5.5;
                    s.er = cyan[0] * (0.9 - 0.5 * f); s.eg = cyan[1] * (0.9 - 0.5 * f); s.eb = cyan[2] * (0.9 - 0.5 * f);
                    s.xr = 0.6 * cyan[0]; s.xg = 0.6 * cyan[1]; s.xb = 0.6 * cyan[2];
                }, s -> { }, s -> { }};
            }
            case 1 -> {
                // hexagonal cell: bevelled gold frame around a glowing core with a chevron
                m.revolve(new double[]{6.5, 12.4, 13.4, 13.4, 12.4, 6.5}, new double[]{4.2, 4.2, 3.0, -3.0, -4.2, -4.2}, 6, Math.PI / 6, Math.PI / 6 + Math.PI * 2, 0, 0, 0);
                m.revolve(new double[]{0, 6.6, 6.6}, new double[]{3.2, 3.2, -3.2}, 6, Math.PI / 6, Math.PI / 6 + Math.PI * 2, 0, 0, 1);
                for (int c = 0; c < 2; c++) for (int sg = -1; sg <= 1; sg += 2) chevronBar(m, 0, -2.6 + c * 4.6, sg * 4.6, 2.0 + c * 4.6, 0.95, 2);
                md.mats = new R3.Material[]{
                        s -> { s.r = gold[0] * 0.95; s.g = gold[1] * 0.85; s.b = gold[2] * 0.6; s.metal = 1; s.rough = 0.22; s.aniso = 0.4;
                               double n = R3.noise(s.px * 0.8, s.py * 0.8, s.pz); s.rough += 0.08 * n; },
                        s -> { s.r = 0.4; s.g = 0.22; s.b = 0.02; s.metal = 0; s.rough = 0.1; s.clear = 1; s.transl = 1;
                               double rr = Math.hypot(s.px, s.py) / 6.6;
                               s.er = gold[0] * (2.2 - 1.2 * rr); s.eg = gold[1] * (2.0 - 1.2 * rr); s.eb = gold[2] * (1.4 - 1.0 * rr);
                               s.xr = gold[0] * 1.5; s.xg = gold[1] * 1.3; s.xb = gold[2] * 0.8; },
                        s -> { s.r = 0.05; s.g = 0.03; s.b = 0.0; s.metal = 0.6; s.rough = 0.3; }};
            }
            default -> {
                m.blob(0, 0, 0, 11, 11, 7, 14, 24, d -> 1, 0);
                m.revolve(new double[]{10.4, 11.6, 11.6, 10.4}, new double[]{1.4, 1.0, -1.0, -1.4}, 32, 0, Math.PI * 2, 0, 0, 1);
                // the cross is non-convex: two bars
                m.plate(new double[]{-2.4, 2.4, 2.4, -2.4}, new double[]{-7.4, -7.4, 7.4, 7.4}, 7.9, 5.0, 0.6, new double[]{0, 0, 0}, new double[]{1, 0, 0}, new double[]{0, 1, 0}, new double[]{0, 0, 1}, 2);
                m.plate(new double[]{-7.4, 7.4, 7.4, -7.4}, new double[]{-2.4, -2.4, 2.4, 2.4}, 7.9, 5.0, 0.6, new double[]{0, 0, 0}, new double[]{1, 0, 0}, new double[]{0, 1, 0}, new double[]{0, 0, 1}, 2);
                md.mats = new R3.Material[]{
                        s -> { s.r = 0.03; s.g = 0.07; s.b = 0.05; s.metal = 0.3; s.rough = 0.25; s.clear = 0.8; s.clearRough = 0.08; },
                        s -> { s.r = 0.55; s.g = 0.58; s.b = 0.6; s.metal = 1; s.rough = 0.25; s.aniso = 0.5; },
                        s -> { s.r = 0.1; s.g = 0.4; s.b = 0.2; s.metal = 0; s.rough = 0.15; s.clear = 1;
                               s.er = green[0] * 1.6; s.eg = green[1] * 1.6; s.eb = green[2] * 1.6;
                               s.xr = green[0]; s.xg = green[1]; s.xb = green[2]; }};
            }
        }
        return md;
    }

    private static void chevronBar(R3.Mesh m, double x0, double y0, double x1, double y1, double w, int mat) {
        double dx = x1 - x0, dy = y1 - y0, l = Math.hypot(dx, dy), nx = -dy / l * w, ny = dx / l * w;
        m.plate(new double[]{x0 + nx, x1 + nx, x1 - nx, x0 - nx}, new double[]{y0 + ny, y1 + ny, y1 - ny, y0 - ny}, 4.4, 2.8, 0.35,
                new double[]{0, 0, 0}, new double[]{1, 0, 0}, new double[]{0, 1, 0}, new double[]{0, 0, 1}, mat);
    }

    // ------------------------------------------------------------------------------------------ sky cube
    /** Procedural reflection sky for a level palette: deep space, soft palette nebula and a sprinkle of stars (HDR). */
    static TextureCubeMap buildSky(Background.Palette p) {
        int S = 64;
        ArrayList<ByteBuffer> faces = new ArrayList<>();
        float[] top = lin(p.top), bot = lin(p.bottom), acc = lin(p.accent);
        float[][] neb = new float[p.neb.length][];
        for (int i = 0; i < neb.length; i++) neb[i] = lin(p.neb[i]);
        for (int f = 0; f < 6; f++) {
            ByteBuffer b = BufferUtils.createByteBuffer(S * S * 8);
            for (int j = 0; j < S; j++) for (int i = 0; i < S; i++) {
                float u = (i + 0.5f) / S * 2 - 1, v = (j + 0.5f) / S * 2 - 1;
                float x, y, z;
                switch (f) {
                    case 0 -> { x = 1; y = -v; z = -u; }
                    case 1 -> { x = -1; y = -v; z = u; }
                    case 2 -> { x = u; y = 1; z = v; }
                    case 3 -> { x = u; y = -1; z = -v; }
                    case 4 -> { x = u; y = -v; z = 1; }
                    default -> { x = -u; y = -v; z = -1; }
                }
                float l = (float) Math.sqrt(x * x + y * y + z * z);
                x /= l; y /= l; z /= l;
                float g = 0.5f + 0.5f * z;
                float r0 = (top[0] + (bot[0] - top[0]) * g) * 0.12f, g0 = (top[1] + (bot[1] - top[1]) * g) * 0.12f, b0 = (top[2] + (bot[2] - top[2]) * g) * 0.12f;
                double n = R3.fbm(x * 2.2 + 5, y * 2.2, z * 2.2, 4);
                double k = Math.max(0, n - 0.42) * 1.8;
                float[] nc = neb.length > 0 ? neb[(int) (R3.noise(x * 1.3, y * 1.3, z * 1.3 + 9) * neb.length * 0.999)] : acc;
                r0 += nc[0] * k * 0.22f; g0 += nc[1] * k * 0.22f; b0 += nc[2] * k * 0.22f;
                double st = R3.hash((int) Math.floor(x * 90), (int) Math.floor(y * 90), (int) Math.floor(z * 90));
                if (st > 0.985) { float s = (float) ((st - 0.985) / 0.015) * 2.5f; r0 += s; g0 += s; b0 += s * 1.05f; }
                b.putShort(FastMath.convertFloatToHalf(r0)).putShort(FastMath.convertFloatToHalf(g0))
                        .putShort(FastMath.convertFloatToHalf(b0)).putShort(FastMath.convertFloatToHalf(1f));
            }
            b.flip();
            faces.add(b);
        }
        Image img = new Image(Image.Format.RGBA16F, S, S, 0, faces, ColorSpace.Linear);
        TextureCubeMap t = new TextureCubeMap(img);
        t.setMagFilter(Texture.MagFilter.Bilinear);
        t.setMinFilter(Texture.MinFilter.Trilinear);
        return t;
    }

    // ------------------------------------------------------------------------------------------ colour
    // open-addressed int -> linear rgb cache: no boxing, no allocation after the first lookup of a colour
    // (Art.hex makes a fresh Color per call, so the key must be the rgb value, never the object)
    private static final int LIN_CAP = 4096;
    private static final int[] LIN_KEY = new int[LIN_CAP];
    private static final float[][] LIN_VAL = new float[LIN_CAP][];
    private static int linN;

    /** sRGB colour to linear rgb (cached; render thread). */
    static float[] lin(Color c) { return lin(c.getRGB() & 0xFFFFFF); }

    static float[] lin(int rgb) {
        rgb &= 0xFFFFFF;
        int h = (rgb * 0x9E3779B1) >>> 20; // 12 bits
        for (int p = 0; p < LIN_CAP; p++) {
            int s = (h + p) & (LIN_CAP - 1);
            float[] v = LIN_VAL[s];
            if (v == null) {
                double[] d = R3.col(rgb);
                v = new float[]{(float) d[0], (float) d[1], (float) d[2]};
                if (linN < LIN_CAP * 3 / 4) { LIN_KEY[s] = rgb; LIN_VAL[s] = v; linN++; }
                return v;
            }
            if (LIN_KEY[s] == rgb) return v;
        }
        double[] d = R3.col(rgb);
        return new float[]{(float) d[0], (float) d[1], (float) d[2]};
    }
}
