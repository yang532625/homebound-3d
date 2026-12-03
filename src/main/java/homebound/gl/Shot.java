package homebound.gl;

import com.jme3.post.SceneProcessor;
import com.jme3.profile.AppProfiler;
import com.jme3.renderer.RenderManager;
import com.jme3.renderer.ViewPort;
import com.jme3.renderer.queue.RenderQueue;
import com.jme3.texture.FrameBuffer;
import com.jme3.util.BufferUtils;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.ByteBuffer;

/** Dev screenshots of the final composited frame (3D + overlay): attach to the GUI viewport, call request(file). */
final class Shot implements SceneProcessor {
    private RenderManager rm;
    private volatile File pending;

    void request(File f) { pending = f; }

    @Override public void initialize(RenderManager rm, ViewPort vp) { this.rm = rm; }
    @Override public void reshape(ViewPort vp, int w, int h) { }
    @Override public boolean isInitialized() { return rm != null; }
    @Override public void preFrame(float tpf) { }
    @Override public void postQueue(RenderQueue rq) { }
    @Override public void cleanup() { }
    @Override public void setProfiler(AppProfiler profiler) { }

    @Override
    public void postFrame(FrameBuffer out) {
        File f = pending;
        if (f == null) return;
        pending = null;
        int w = rm.getCurrentCamera().getWidth(), h = rm.getCurrentCamera().getHeight();
        ByteBuffer buf = BufferUtils.createByteBuffer(w * h * 4);
        rm.getRenderer().readFrameBuffer(out, buf);
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int i = ((h - 1 - y) * w + x) * 4; // GL rows run bottom-up; RGBA bytes
            img.setRGB(x, y, (buf.get(i) & 255) << 16 | (buf.get(i + 1) & 255) << 8 | (buf.get(i + 2) & 255));
        }
        try { ImageIO.write(img, "png", f); System.out.println("SHOT " + f); } catch (Exception e) { e.printStackTrace(); }
    }
}
