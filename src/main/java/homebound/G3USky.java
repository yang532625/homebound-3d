package homebound;

import com.jme3.asset.AssetManager;
import com.jme3.material.Material;
import com.jme3.material.RenderState;
import com.jme3.math.Vector2f;
import com.jme3.math.Vector3f;
import com.jme3.math.Vector4f;
import com.jme3.renderer.queue.RenderQueue;
import com.jme3.scene.Geometry;
import com.jme3.scene.Mesh;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.scene.VertexBuffer;
import com.jme3.util.BufferUtils;

import java.awt.Color;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Random;

/**
 * The deep-space backdrop: a procedural HDR nebula + Milky Way pass at the far plane, and three parallax layers of
 * real-coloured stars (blackbody colours, magnitude-distributed fluxes) that turn into radial streaks during a warp.
 */
final class G3USky {
    final Node node = new Node("g3u-sky");
    private final Material neb;
    private final Material[] layers = new Material[3];
    private static final float[] PAR = {0.06f, 0.14f, 0.3f};
    private static final float[] DRIFT = {4, 9, 18};
    private static final int[] CYCLES = {0, 1, 2};   // whole log-radius cycles per warp: the field ends where it began
    private static final float SPAN = (float) (Math.log(900) - Math.log(6));
    /** The wrapped star field (1480x920, covering the 16:9 frame plus a 100 px margin). */
    private static final float WRAP_W = Art.W + 200, WRAP_H = Art.H + 200;
    /**
     * Wider or taller screens draw copies of the same field beside it, tile (tx, ty) in field periods, kx in
     * [-TX, TX], ky in [-TY, TY]: 2 x 1 covers about 6.6x the frame width and 3.5x its height. Only the copies the
     * view reaches are drawn, so a 16:9 screen draws exactly the original field.
     */
    private static final int TX = 2, TY = 1;
    private final Material[][] tiles = new Material[3][(2 * TX + 1) * (2 * TY + 1)];
    private final Geometry[][] tileGeo = new Geometry[3][(2 * TX + 1) * (2 * TY + 1)];

    G3USky(AssetManager am) {
        neb = new Material(am, "homebound/G3USky.j3md");
        neb.getAdditionalRenderState().setDepthWrite(false);
        Geometry g = new Geometry("g3u-nebula", screenQuad());
        g.setMaterial(neb);
        g.setQueueBucket(RenderQueue.Bucket.Sky);
        g.setCullHint(Spatial.CullHint.Never);
        node.attachChild(g);
        for (int l = 0; l < 3; l++) {
            Material m = new Material(am, "homebound/G3UStars.j3md");
            RenderState rs = m.getAdditionalRenderState();
            rs.setBlendMode(RenderState.BlendMode.Additive);
            rs.setDepthWrite(false);
            rs.setFaceCullMode(RenderState.FaceCullMode.Off);
            m.setVector2("Wrap", new Vector2f(Art.W + 200, Art.H + 200));
            m.setFloat("Twinkle", l == 0 ? 0.0f : 0.07f * l);
            m.setFloat("Gain", 1f);
            layers[l] = m;
            int i = 0;
            for (int ty = -TY; ty <= TY; ty++) for (int tx = -TX; tx <= TX; tx++) {
                Material t = tx == 0 && ty == 0 ? m : m.clone();
                t.setVector2("Tile", new Vector2f(tx, ty));
                tiles[l][i++] = t;
            }
        }
    }

    /** Star meshes per palette seed, built off the render thread (see {@link #prebuild}). */
    private static final java.util.concurrent.ConcurrentHashMap<Long, Mesh[]> STARS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Builds the star fields of every palette in the background (each costs a few ms of CPU). */
    static void prebuild() {
        Thread t = new Thread(() -> {
            for (int i = 0; i < Background.PALETTES.length; i++) STARS.computeIfAbsent(i * 977L + 41, G3USky::stars);
        }, "g3u-stars");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static Mesh[] stars(long seed) {
        Random r = new Random(seed * 7919 + 13);
        skipNebula(r);
        int[] counts = {2600, 900, 170};
        double[] range = {3.2, 3.6, 4.2};             // magnitude spread per layer
        float[] top = {0.35f, 1.6f, 7f};               // brightest flux per layer
        Mesh[] m = new Mesh[3];
        for (int l = 0; l < 3; l++) m[l] = starMesh(r, counts[l], range[l], top[l], l);
        return m;
    }

    /** Consumes the random draws setPalette makes for the nebula, so the star field matches what it always was. */
    private static void skipNebula(Random r) {
        for (int i = 0; i < 7; i++) r.nextDouble();
    }

    /** Rebuild for a palette (a new World). */
    void setPalette(Background.Palette p, long seed) {
        Random r = new Random(seed * 7919 + 13);
        neb.setVector3("Top", lin(p.top, 0.9f));
        neb.setVector3("Bottom", lin(p.bottom, 0.9f));
        for (int i = 0; i < 4; i++) neb.setVector3("Neb" + i, lin(p.neb[i % p.neb.length], 1f));
        neb.setVector3("Accent", lin(p.accent, 1f));
        neb.setFloat("Seed", (float) (r.nextDouble() * 50));
        // a diagonal "river" of gas (as in the 2D bake) and a Milky Way band crossing it
        double ang = r.nextDouble() * Math.PI;
        neb.setVector4("River", new Vector4f((float) (Art.W * (0.3 + r.nextDouble() * 0.4)), (float) (Art.H * (0.3 + r.nextDouble() * 0.4)), (float) ang, 150));
        double bang = ang + Math.PI / 2 + (r.nextDouble() - 0.5) * 0.8;
        neb.setVector4("Band", new Vector4f((float) (Art.W * (0.35 + r.nextDouble() * 0.3)), (float) (Art.H * (0.35 + r.nextDouble() * 0.3)), (float) bang, 170));
        neb.setFloat("Intensity", 0.2f);
        // star layers
        while (node.getQuantity() > 1) node.detachChildAt(1);
        Mesh[] sm = STARS.computeIfAbsent(seed, G3USky::stars);
        for (int l = 0; l < 3; l++) {
            for (int i = 0; i < tiles[l].length; i++) {
                Geometry g = new Geometry("g3u-stars" + l + "-" + i, sm[l]);
                g.setMaterial(tiles[l][i]);
                g.setQueueBucket(RenderQueue.Bucket.Sky);
                g.setCullHint(Spatial.CullHint.Never);
                node.attachChild(g);
                tileGeo[l][i] = g;
            }
        }
    }

    private final Vector2f tmp2 = new Vector2f();

    /**
     * camX/camY: the 2D camera drift; time: seconds; swap: 0..1 warp progress (1 = none); pxScale: device px per
     * logical px.
     */
    void update(double camX, double camY, double time, double swap, float pxScale) {
        double warp = swap >= 1 ? 0 : Math.sin(Math.PI * swap);
        double flowK = swap >= 1 ? 0 : (1 - Math.cos(Math.PI * swap)) / 2;   // 0 -> 1 over the warp
        neb.setVector2("Offset", tmp2.set((float) (camX * 0.025), (float) (camY * 0.025)));
        neb.setVector2("BandOffset", new Vector2f((float) (camX * 0.012), (float) (camY * 0.012)));
        neb.setFloat("Warp", (float) warp);
        neb.setFloat("Zoom", (float) (0.05 * warp));
        // the view spans logical x in [640 - 640 ex, 640 + 640 ex], y likewise; tile k spans [-100, 1380] + k WRAP_W
        float vx0 = 640f - 640f * ViewExtent.x, vx1 = 640f + 640f * ViewExtent.x;
        float vy0 = 360f - 360f * ViewExtent.y, vy1 = 360f + 360f * ViewExtent.y;
        Vector2f ext = new Vector2f(ViewExtent.x, ViewExtent.y);
        neb.setVector2("Extent", ext);
        for (int l = 0; l < 3; l++) for (int i = 0; i < tiles[l].length; i++) {
            Material m = tiles[l][i];
            int tx = i % (2 * TX + 1) - TX, ty = i / (2 * TX + 1) - TY;
            boolean seen = -100 + tx * WRAP_W < vx1 && Art.W + 100 + tx * WRAP_W > vx0
                    && -100 + ty * WRAP_H < vy1 && Art.H + 100 + ty * WRAP_H > vy0;
            if (tileGeo[l][i] != null) tileGeo[l][i].setCullHint(seen ? Spatial.CullHint.Never : Spatial.CullHint.Always);
            if (!seen) continue;
            m.setVector2("Extent", ext);
            float ox = (float) (-camX * PAR[l] - time * DRIFT[l]), oy = (float) (-camY * PAR[l]);
            m.setVector2("Offset", new Vector2f(ox, oy));
            m.setFloat("Flow", (float) (CYCLES[l] * SPAN * flowK));
            // streak = log-radius travelled during a short shutter
            double rate = (Math.max(CYCLES[l], 0.15)) * SPAN * Math.PI / 2 * warp / 2.4;
            m.setFloat("Streak", (float) (rate * 0.06));
            m.setFloat("Warp", (float) warp);
            m.setFloat("PxScale", pxScale);
            m.setFloat("Time", (float) time);
        }
    }

    // ------------------------------------------------------------------ meshes
    private static Mesh screenQuad() {
        Mesh m = new Mesh();
        m.setBuffer(VertexBuffer.Type.Position, 3, new float[]{0, 0, 0, 1, 0, 0, 1, 1, 0, 0, 1, 0});
        m.setBuffer(VertexBuffer.Type.Index, 3, new int[]{0, 1, 2, 0, 2, 3});
        m.updateBound();
        return m;
    }

    private static Mesh starMesh(Random r, int count, double magRange, float topFlux, int layer) {
        FloatBuffer pos = BufferUtils.createFloatBuffer(count * 4 * 3), tc = BufferUtils.createFloatBuffer(count * 4 * 2),
                tc2 = BufferUtils.createFloatBuffer(count * 4 * 2), col = BufferUtils.createFloatBuffer(count * 4 * 4);
        IntBuffer idx = BufferUtils.createIntBuffer(count * 6);
        float[][] corners = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
        double k = Math.pow(10, 0.5 * magRange) - 1;
        for (int i = 0; i < count; i++) {
            double x = r.nextDouble() * (Art.W + 200), y = r.nextDouble() * (Art.H + 200);
            // N(<m) ~ 10^(0.5 m): many faint stars, few bright ones
            double dm = Math.log10(1 + r.nextDouble() * k) / 0.5;
            double flux = topFlux * Math.pow(10, -0.4 * (magRange - dm));
            double bright = 1 - dm / magRange; // 0 = brightest in layer
            float[] c = starColor(r, flux, bright < 0.15);
            float spike = (layer == 2 && flux > topFlux * 0.45) ? (float) (0.02 + 0.03 * flux / topFlux) : 0f;
            float phase = r.nextFloat();
            float psf = 1f;
            for (int v = 0; v < 4; v++) {
                pos.put((float) x).put((float) y).put(psf);
                tc.put(corners[v][0]).put(corners[v][1]);
                tc2.put(spike).put(0);
                col.put(c[0]).put(c[1]).put(c[2]).put(phase);
            }
            int b = i * 4;
            idx.put(b).put(b + 1).put(b + 2).put(b).put(b + 2).put(b + 3);
        }
        Mesh m = new Mesh();
        m.setBuffer(VertexBuffer.Type.Position, 3, pos);
        m.setBuffer(VertexBuffer.Type.TexCoord, 2, tc);
        m.setBuffer(VertexBuffer.Type.TexCoord2, 2, tc2);
        m.setBuffer(VertexBuffer.Type.Color, 4, col);
        m.setBuffer(VertexBuffer.Type.Index, 3, idx);
        m.setStatic();
        m.updateBound();
        return m;
    }

    /** Blackbody colour of a random main-sequence/giant star, slightly desaturated as the eye sees it, times flux. */
    private static float[] starColor(Random r, double flux, boolean bright) {
        double u = r.nextDouble(), T;
        if (bright) {
            // bright stars skew to hot B/A and to orange giants
            if (u < 0.45) T = 9000 + r.nextDouble() * 16000;
            else if (u < 0.7) T = 6000 + r.nextDouble() * 3000;
            else T = 3600 + r.nextDouble() * 1400;
        } else {
            if (u < 0.08) T = 9500 + r.nextDouble() * 12000;
            else if (u < 0.28) T = 6000 + r.nextDouble() * 1500;
            else if (u < 0.55) T = 5200 + r.nextDouble() * 800;
            else if (u < 0.85) T = 3900 + r.nextDouble() * 1300;
            else T = 3000 + r.nextDouble() * 900;
        }
        float[] c = blackbody(T);
        double l = 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
        float[] o = new float[3];
        for (int i = 0; i < 3; i++) o[i] = (float) ((l + (c[i] - l) * 0.7) / Math.max(1e-3, l) * flux);
        return o;
    }

    /** Approximate linear sRGB of a blackbody (Tanner Helland's fit, then linearised), normalised to max 1. */
    static float[] blackbody(double kelvin) {
        double t = kelvin / 100, r, g, b;
        if (t <= 66) r = 255; else r = 329.698727446 * Math.pow(t - 60, -0.1332047592);
        if (t <= 66) g = 99.4708025861 * Math.log(t) - 161.1195681661; else g = 288.1221695283 * Math.pow(t - 60, -0.0755148492);
        if (t >= 66) b = 255; else if (t <= 19) b = 0; else b = 138.5177312231 * Math.log(t - 10) - 305.0447927307;
        float[] c = {G3UTex.lin(clamp(r) / 255), G3UTex.lin(clamp(g) / 255), G3UTex.lin(clamp(b) / 255)};
        float mx = Math.max(c[0], Math.max(c[1], c[2]));
        for (int i = 0; i < 3; i++) c[i] /= mx;
        return c;
    }

    private static double clamp(double v) { return Math.max(0, Math.min(255, v)); }

    private static Vector3f lin(Color c, float k) {
        return new Vector3f(G3UTex.lin(c.getRed() / 255.0) * k, G3UTex.lin(c.getGreen() / 255.0) * k, G3UTex.lin(c.getBlue() / 255.0) * k);
    }
}
