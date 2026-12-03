package homebound;

import com.jme3.asset.AssetManager;
import com.jme3.material.Material;
import com.jme3.post.Filter;
import com.jme3.post.FilterPostProcessor;
import com.jme3.post.filters.BloomFilter;
import com.jme3.post.filters.FXAAFilter;
import com.jme3.renderer.RenderManager;
import com.jme3.renderer.ViewPort;
import com.jme3.texture.Image;

/**
 * The main viewport's post chain: HDR scene (RGBA16F) -> bloom (GlowMode.Objects: only GlowColor / GlowMap
 * materials bloom) -> finish (edge chromatic aberration, exposure, ACES filmic tone map, vignette) -> FXAA ->
 * light film grain + dither.
 */
final class G3UPost {
    final FilterPostProcessor fpp;
    final BloomFilter bloom;
    final Pass finish, grain;
    final FXAAFilter fxaa;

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
            if (mat.getMaterialDef().getMaterialParam("Time") != null) mat.setFloat("Time", time % 1000f);
            if (mat.getMaterialDef().getMaterialParam("Extent") != null)
                mat.setVector2("Extent", new com.jme3.math.Vector2f(ViewExtent.x, ViewExtent.y));
        }
    }

    G3UPost(AssetManager am, ViewPort vp) {
        fpp = new FilterPostProcessor(am);
        fpp.setFrameBufferFormat(Image.Format.RGBA16F);
        bloom = new BloomFilter(BloomFilter.GlowMode.Objects);
        bloom.setDownSamplingFactor(2f);
        bloom.setBlurScale(1.6f);
        bloom.setExposurePower(1.2f);
        bloom.setExposureCutOff(0f);
        bloom.setBloomIntensity(1.5f);
        finish = new Pass(am, "g3u-finish", "homebound/G3UFinish.j3md");
        finish.mat.setFloat("Exposure", 1.6f);
        finish.mat.setFloat("Vignette", 0.28f);
        finish.mat.setFloat("Aberration", 0.0025f);
        finish.mat.setFloat("Saturation", 1.06f);
        fxaa = new FXAAFilter();
        grain = new Pass(am, "g3u-grain", "homebound/G3UGrain.j3md");
        grain.mat.setFloat("Grain", 0.014f);
        fpp.addFilter(bloom);
        fpp.addFilter(finish);
        fpp.addFilter(fxaa);
        fpp.addFilter(grain);
        vp.addProcessor(fpp);
    }
}
