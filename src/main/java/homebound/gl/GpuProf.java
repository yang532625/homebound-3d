package homebound.gl;

import com.jme3.profile.AppProfiler;
import com.jme3.profile.AppStep;
import com.jme3.profile.SpStep;
import com.jme3.profile.VpStep;
import com.jme3.renderer.ViewPort;
import com.jme3.renderer.queue.RenderQueue;
import com.jme3.scene.Geometry;
import com.jme3.scene.Spatial;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Dev-only GPU profiler (-Dhb.gpuprof=true): OpenGL GL_TIMESTAMP queries at every pass boundary, read back a few
 * frames later (a ring of frames, never waiting on the GPU), averaged and printed every 2 s as one GPUPROF line.
 * <p>
 * Passes: the main viewport's buckets are split per geometry into sky (nebula), stars, bodies (planets, atmospheres,
 * rings, clouds), actors, fx (billboard batches, explosions, debris), flare (the Sun) and cine (cutscene props); then
 * the bloom glow pre-pass, each post filter, and the GUI viewport (overlay canvas, UI quads, cursor). Each line also
 * gives the CPU time spent submitting the same span: a pass whose GPU time is close to its CPU time is probably
 * limited by submission, not by the GPU. Timer queries measure the GPU itself, so the numbers hold even when the
 * window is hidden and the frame rate is throttled.
 */
final class GpuProf implements AppProfiler {
    static final boolean ON = Boolean.getBoolean("hb.gpuprof");

    private static final int RING = 6, MARKS = 96;
    private final int[][] ids = new int[RING][MARKS];
    private final String[][] cats = new String[RING][MARKS];
    private final long[][] cpu = new long[RING][MARKS];
    private final int[] count = new int[RING];
    private final boolean[] pending = new boolean[RING];
    private int slot = -1;
    private String cur;
    private boolean inBuckets;
    private ViewPort mainVp, guiVp;

    private final Map<String, double[]> sum = new LinkedHashMap<>(); // cat -> {gpu ns, cpu ns}
    private double frameGpu, frameCpu, frameGpuMax;
    private int frames;
    private long lastPrint = System.nanoTime();
    private long updateNs, updateSum;
    String label = "";

    void install(com.jme3.app.Application app) {
        mainVp = app.getViewPort();
        guiVp = app.getGuiViewPort();
        for (int[] r : ids) GL15.glGenQueries(r);
        app.setAppProfiler(this); // the application's frame steps and the render manager's passes
        app.getRenderManager().setRenderFilter(this::geometry);
    }

    /** CPU time of the game update (simulation, scene sync, overlay paint), reported beside the GPU passes. */
    void update(long ns) { updateSum += ns; }

    private void mark(String cat) {
        if (slot < 0 || cat.equals(cur)) return;
        int n = count[slot];
        if (n >= MARKS) return;
        GL33.glQueryCounter(ids[slot][n], GL33.GL_TIMESTAMP);
        cats[slot][n] = cat;
        cpu[slot][n] = System.nanoTime();
        count[slot] = n + 1;
        cur = cat;
    }

    private boolean geometry(Geometry g) {
        if (inBuckets) mark(inGlow ? "glow:" + category(g) : category(g));
        else if (inPost && g.getMaterial() != null) mark("post:" + g.getMaterial().getMaterialDef().getName()); // each filter's full-screen pass
        return true;
    }

    private boolean inPost, inGlow;
    private ViewPort curVp;

    private static String category(Geometry g) {
        String n = g.getName();
        if (n != null) {
            if (n.equals("g3u-nebula")) return "sky";
            if (n.startsWith("g3u-stars") || n.startsWith("g3c-stars")) return "stars";
            if (n.equals("g3u-flare") || n.startsWith("g3c-flare")) return "flare";
            if (n.startsWith("g3a-under") || n.startsWith("g3a-mid") || n.startsWith("g3a-over") || n.equals("g3a-debris")) return "fx";
        }
        for (Spatial s = g.getParent(); s != null; s = s.getParent()) {
            String p = s.getName();
            if (p == null) continue;
            if (p.equals("g3u-bodies") || p.equals("g3u-body")) return "bodies";
            if (p.equals("g3c-flare")) return "flare";
            if (p.equals("g3c")) return "cine";
            if (p.equals("actors")) return "actors";
            if (p.equals("g3u-sky")) return "stars";
            if (p.equals("universe")) return "universe-other";
        }
        return "scene-other:" + n;
    }

    @Override
    public void appStep(AppStep step) {
        switch (step) {
            case BeginFrame -> begin();
            case EndFrame -> mark("end");
            default -> { }
        }
    }

    @Override public void appSubStep(String... additionalInfo) { }

    @Override
    public void vpStep(VpStep step, ViewPort vp, RenderQueue.Bucket bucket) {
        boolean gui = vp == guiVp;
        curVp = vp;
        if (step == VpStep.FlushQueue || step == VpStep.PostFrame || step == VpStep.EndRender) inGlow = false;
        switch (step) {
            case BeginRender -> mark(gui ? "gui" : vp == mainVp ? "clear+setup" : "vp:" + vp.getName());
            case RenderBucket -> {
                if (gui) { mark("gui"); return; }
                inBuckets = vp == mainVp;
                mark((inGlow ? "glow:bucket-" : "bucket-") + bucket);
            }
            case PostFrame -> { inBuckets = false; inPost = !gui; if (!gui) mark("post"); }
            case EndRender -> { inBuckets = false; inPost = false; mark(gui ? "gui" : "other"); }
            case PostQueue -> { if (!gui) { inBuckets = false; inPost = false; mark("other"); } }
            default -> { if (!gui) { inBuckets = false; inPost = false; inGlow = false; mark("other"); } }
        }
    }

    @Override
    public void spStep(SpStep step, String... names) {
        switch (step) {
            case ProcPreFrame -> mark(curVp == guiVp ? "gui" : "post-pre");
            case ProcPostQueue -> { if (curVp != guiVp) { inGlow = true; mark("bloom-glow-scene"); } }
            case ProcPostFrame -> { }
        }
    }

    private void begin() {
        if (slot >= 0) pending[slot] = count[slot] > 1;
        slot = (slot + 1) % RING;
        if (pending[slot]) collect(slot); // RING frames old: long since done, but never stall on it
        count[slot] = 0;
        cur = null;
        inBuckets = false;
        mark("frame-start");
        print();
    }

    private void collect(int s) {
        pending[s] = false;
        int n = count[s];
        if (GL15.glGetQueryObjecti(ids[s][n - 1], GL15.GL_QUERY_RESULT_AVAILABLE) == 0) return; // drop it rather than wait
        long first = GL33.glGetQueryObjecti64(ids[s][0], GL15.GL_QUERY_RESULT), prev = first;
        for (int i = 1; i < n; i++) {
            long t = GL33.glGetQueryObjecti64(ids[s][i], GL15.GL_QUERY_RESULT);
            double[] a = sum.computeIfAbsent(cats[s][i - 1], k -> new double[2]);
            a[0] += t - prev;
            a[1] += cpu[s][i] - cpu[s][i - 1];
            prev = t;
        }
        double g = prev - first;
        frameGpu += g;
        frameGpuMax = Math.max(frameGpuMax, g);
        frameCpu += cpu[s][n - 1] - cpu[s][0];
        frames++;
    }

    private void print() {
        long now = System.nanoTime();
        if (now - lastPrint < 2_000_000_000L || frames == 0) return;
        StringBuilder sb = new StringBuilder("GPUPROF ").append(label).append(String.format(
                " | frames %d | gpu frame %.3f ms (max %.2f) | cpu render %.3f ms | cpu update %.3f ms |",
                frames, frameGpu / 1e6 / frames, frameGpuMax / 1e6, frameCpu / 1e6 / frames, updateSum / 1e6 / Math.max(1, frames)));
        for (Map.Entry<String, double[]> e : sum.entrySet())
            sb.append(String.format(" %s %.3f/%.3f", e.getKey(), e.getValue()[0] / 1e6 / frames, e.getValue()[1] / 1e6 / frames));
        System.out.println(sb);
        sum.clear();
        frames = 0;
        frameGpu = frameCpu = frameGpuMax = 0;
        updateSum = 0;
        lastPrint = now;
    }
}
