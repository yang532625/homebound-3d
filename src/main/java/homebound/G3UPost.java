package homebound;

import com.jme3.asset.AssetManager;
import com.jme3.material.Material;
import com.jme3.material.MatParamTexture;
import com.jme3.post.Filter;
import com.jme3.post.FilterPostProcessor;
import com.jme3.post.filters.BloomFilter;
import com.jme3.renderer.Caps;
import com.jme3.renderer.RenderManager;
import com.jme3.renderer.ViewPort;
import com.jme3.texture.FrameBuffer;
import com.jme3.texture.Image;
import com.jme3.texture.Texture2D;
import com.jme3.texture.image.ColorSpace;

import java.util.EnumSet;

/**
 * The main viewport's post chain, in two full-screen passes:
 * <ol>
 * <li>{@link BloomFinish}: jME's bloom (GlowMode.Objects: only GlowColor / GlowMap materials bloom, blurred at half
 * resolution) composited straight into the finish shader (edge chromatic aberration, exposure, ACES filmic tone map,
 * vignette). Its output is display-referred, so it is stored as 8-bit sRGB (dithered before the store);</li>
 * <li>{@link #out}: FXAA + light film grain / dither, drawn straight to the screen.</li>
 * </ol>
 * The HDR scene buffer is R11G11B10F (RGBA16F where packed floats cannot be rendered to). Filters added with
 * {@link #addHdrFilter} run on the HDR scene before bloom + tone mapping.
 * <p>
 * VRAM: jME gives every filter a full-resolution target in the scene format plus a depth buffer, and every bloom pass
 * a depth buffer too, though none of those passes draws geometry. At 3440x1440 the old five-target chain (scene,
 * bloom, finish, FXAA, grain) held ~277 MB; this one holds ~85 MB. Only the scene and bloom's glow pass keep depth.
 */
final class G3UPost {
    final FilterPostProcessor fpp;
    final BloomFinish finish;
    final Pass out;

    /** A single full-screen pass with one of our materials. */
    static final class Pass extends Filter {
        final Material mat;
        private float time;
        Pass(AssetManager am, String name, String def) {
            super(name);
            mat = new Material(am, def);
        }
        @Override protected void initFilter(AssetManager am, RenderManager rm, ViewPort vp, int w, int h) { material = mat; }
        @Override protected Material getMaterial() { return mat; }
        @Override protected void preFrame(float tpf) {
            time += tpf;
            tick(mat, time);
        }
    }

    static void tick(Material mat, float time) {
        if (mat.getMaterialDef().getMaterialParam("Time") != null) mat.setFloat("Time", time % 1000f);
        if (mat.getMaterialDef().getMaterialParam("Extent") != null)
            mat.setVector2("Extent", new com.jme3.math.Vector2f(ViewExtent.x, ViewExtent.y));
    }

    /**
     * Bloom whose final composite is our finish shader: the scene + bloom sum is tone mapped in the same pass instead of
     * going through a full-resolution HDR target of its own. The output (tone mapped, 0..1) is stored as sRGB RGBA8.
     */
    static final class BloomFinish extends BloomFilter {
        final Material mat;
        private float time;
        private boolean srgbOut, inited;

        BloomFinish(AssetManager am) {
            super(GlowMode.Objects);
            setName("g3u-bloom-finish");
            mat = new Material(am, "homebound/G3UFinish.j3md");
        }

        @Override protected Image.Format getDefaultPassTextureFormat() {
            // 8-bit is only enough when stored in sRGB (decoded to linear on read, so FXAA filters in linear light)
            return srgbOut ? Image.Format.RGBA8 : super.getDefaultPassTextureFormat();
        }

        @Override protected void initFilter(AssetManager am, RenderManager rm, ViewPort vp, int w, int h) {
            super.initFilter(am, rm, vp, w, h); // bloom passes + its BloomFinal material, which we replace
            MatParamTexture bloomTex = material.getTextureParam("BloomTex");
            mat.setTexture("BloomTex", bloomTex.getTextureValue());
            material = mat; // BloomFilter.getMaterial() sets BloomIntensity on it and returns it
            // the extract / blur passes draw one full-screen quad each: no depth buffer needed
            for (Pass p : postRenderPasses) p.setRenderFrameBuffer(colorOnly(p.getRenderedTexture(), false));
            defaultPass.setRenderFrameBuffer(colorOnly(defaultPass.getRenderedTexture(), srgbOut));
            mat.setBoolean("Dither", srgbOut);
            inited = true;
        }

        @Override protected void cleanUpFilter(com.jme3.renderer.Renderer r) {
            // removeFilter() cleans up even a filter that was never initialised: BloomFilter would NPE there
            if (inited) super.cleanUpFilter(r);
            inited = false;
        }

        @Override protected void preFrame(float tpf) {
            super.preFrame(tpf);
            time += tpf;
            tick(mat, time);
        }
    }

    /** A framebuffer with just this colour texture (jME's passes also allocate a full-size depth buffer each). */
    static FrameBuffer colorOnly(Texture2D tex, boolean srgb) {
        Image img = tex.getImage();
        FrameBuffer fb = new FrameBuffer(img.getWidth(), img.getHeight(), 1);
        if (srgb) img.setColorSpace(ColorSpace.sRGB);
        fb.addColorTarget(FrameBuffer.FrameBufferTarget.newTarget(tex));
        fb.setSrgb(srgb);
        fb.setName("G3UPost");
        return fb;
    }

    /** Strips the unused depth buffer from filters we did not write (e.g. depth of field) after jME sizes them. */
    private static final java.lang.reflect.Field DEFAULT_PASS;
    static {
        java.lang.reflect.Field f = null;
        try {
            f = Filter.class.getDeclaredField("defaultPass");
            f.setAccessible(true);
        } catch (Exception e) { System.out.println("G3UPost: filter depth buffers stay (" + e + ")"); }
        DEFAULT_PASS = f;
    }

    private static void stripDepth(Filter f) {
        if (DEFAULT_PASS == null || f instanceof BloomFinish) return;
        try {
            Filter.Pass p = (Filter.Pass) DEFAULT_PASS.get(f);
            if (p != null && p.getRenderedTexture() != null && p.getDepthTexture() == null)
                p.setRenderFrameBuffer(colorOnly(p.getRenderedTexture(), false));
        } catch (Exception e) { System.out.println("G3UPost: " + e); }
    }

    /** The post processor: picks the HDR format from the GPU's caps and strips depth from filters it sizes. */
    private final class Post extends FilterPostProcessor {
        Post(AssetManager am) { super(am); }

        @Override public void initialize(RenderManager rm, ViewPort vp) {
            EnumSet<Caps> caps = rm.getRenderer().getCaps();
            boolean packed = caps.contains(Caps.PackedFloatColorBuffer) && caps.contains(Caps.PackedFloatTexture)
                    && !"16f".equals(System.getProperty("hb.post.hdr"));
            setFrameBufferFormat(packed ? Image.Format.RGB111110F : Image.Format.RGBA16F);
            finish.srgbOut = rm.getRenderer().isLinearizeSrgbImages() && caps.contains(Caps.Srgb)
                    && !"16f".equals(System.getProperty("hb.post.ldr"));
            super.initialize(rm, vp);
        }

        @Override public void reshape(ViewPort vp, int w, int h) {
            super.reshape(vp, w, h);
            for (Filter f : getFilterList()) stripDepth(f);
        }

        @Override public void addFilter(Filter f) {
            super.addFilter(f);
            if (isInitialized()) stripDepth(f);
        }
    }

    G3UPost(AssetManager am, ViewPort vp) {
        finish = new BloomFinish(am);
        fpp = new Post(am);
        finish.setDownSamplingFactor(2f);
        finish.setBlurScale(1.6f);
        finish.setExposurePower(1.2f);
        finish.setExposureCutOff(0f);
        finish.setBloomIntensity(1.5f);
        finish.mat.setFloat("Exposure", 1.6f);
        finish.mat.setFloat("Vignette", 0.28f);
        finish.mat.setFloat("Aberration", 0.0025f);
        finish.mat.setFloat("Saturation", 1.06f);
        out = new Pass(am, "g3u-fxaa-grain", "homebound/G3UGrain.j3md");
        out.mat.setFloat("Grain", 0.014f);
        // jME FXAAFilter's defaults
        out.mat.setFloat("SubPixelShift", 1f / 4f);
        out.mat.setFloat("SpanMax", 8f);
        out.mat.setFloat("ReduceMul", 1f / 8f);
        fpp.addFilter(finish);
        fpp.addFilter(out);
        vp.addProcessor(fpp);
    }

    /** Adds a filter that must run on the HDR scene, before bloom, tone mapping, FXAA and grain. */
    void addHdrFilter(Filter f) {
        fpp.removeFilter(finish);
        fpp.removeFilter(out);
        fpp.addFilter(f);
        fpp.addFilter(finish);
        fpp.addFilter(out);
    }
}
