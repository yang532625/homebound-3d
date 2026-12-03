package homebound.gl;

import com.jme3.asset.AssetManager;
import com.jme3.material.Material;
import com.jme3.material.RenderState;
import com.jme3.math.ColorRGBA;
import com.jme3.renderer.Renderer;
import com.jme3.renderer.queue.RenderQueue;
import com.jme3.scene.Geometry;
import com.jme3.scene.Mesh;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.scene.VertexBuffer;
import com.jme3.scene.shape.Quad;
import com.jme3.texture.Image;
import com.jme3.texture.Texture;
import com.jme3.texture.Texture2D;
import com.jme3.texture.image.ColorSpace;
import com.jme3.util.BufferUtils;
import homebound.Art;
import homebound.UIFx;
import homebound.UIText;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * The UI compositor. The Java2D layer (menus, HUD, story panels, cards, codex) is drawn into a transparent image at
 * window resolution (capped at 1920 px wide) and shown as a screen-space quad over the 3D scene, with three
 * savings over a plain full-frame upload:
 * <ul>
 *   <li>only the rectangles that changed since the last frame are re-uploaded (glTexSubImage2D), and nothing at
 *   all when the UI is still;</li>
 *   <li>large smooth surfaces (dims, scrims, vignettes, flashes, the fade) are GPU quads queued through
 *   {@link UIFx}, under the Java2D layer or over it, instead of full-window Java2D fills;</li>
 *   <li>text is blitted from the {@link UIText} glyph-run cache.</li>
 * </ul>
 * Screen changes ({@link UIFx#epoch}) cross-fade: the overlay flips to its second texture and the previous frame
 * fades out on top for a quarter second, so every screen animates out as well as in.
 */
final class Overlay {
    private static final float MAX_W = 2560f;   // 1440p-class frames (21:9 3440x1440) stay sharp
    private static final float MAX_CW = 5120f;  // canvas width cap (32:9 5120x1440 still 1:1)
    private static final float XFADE = 0.24f;
    private final Node gui;
    private final AssetManager assets;
    private final Renderer renderer;
    /**
     * The canvas rotates through RING textures, so the texture written this frame is never one the GPU may still be
     * reading (a glTexSubImage2D into a texture in flight stalls the driver for milliseconds); each keeps the pixels
     * it last received, so it catches up on everything it missed. One more slot holds the fading previous screen.
     */
    private static final int RING = Integer.getInteger("hb.uiring", 3);
    private final Layer[] layers = new Layer[RING + 1];
    private int cur, ghostIdx = -1;
    private ByteBuffer buf;
    private BufferedImage canvas;
    private int[] px;
    private int w, h;
    private int epoch = Integer.MIN_VALUE;
    private float ghost; // 1 -> 0 while the previous screen fades out
    private final Image sub = new Image();

    /** One GPU copy of the canvas: texture, upload buffer, last uploaded pixels. */
    private final class Layer {
        Geometry quad;
        Texture2D tex;
        Image img;
        Material mat;
        int[] prev;
        boolean full = true;
        final ColorRGBA tint = new ColorRGBA(1, 1, 1, 1);

        void build() {
            prev = new int[w * h];
            img = new Image(Image.Format.BGRA8, w, h, buf, ColorSpace.sRGB);
            tex = new Texture2D(img);
            tex.setMagFilter(Texture.MagFilter.Nearest);
            tex.setMinFilter(Texture.MinFilter.NearestNoMipMaps);
            if (quad != null) quad.removeFromParent();
            quad = new Geometry("overlay", new Quad(w, h, true)); // flipped: BufferedImage rows run top-down
            mat = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
            mat.setTexture("ColorMap", tex);
            mat.setColor("Color", tint);
            mat.getAdditionalRenderState().setBlendMode(RenderState.BlendMode.PremultAlpha);
            quad.setMaterial(mat);
            quad.setQueueBucket(RenderQueue.Bucket.Gui);
            gui.attachChild(quad);
            full = true;
        }
    }

    Overlay(Node gui, AssetManager assets, Renderer renderer) {
        this.gui = gui;
        this.assets = assets;
        this.renderer = renderer;
        UIFx.enabled = true;
    }

    /**
     * Redraws the overlay. painter receives a Graphics2D in logical 1280x720 play-frame space; on a wider or taller
     * window it may also paint outside [0,1280]x[0,720] (the HUD does, see {@link homebound.ViewExtent#hudX}).
     */
    void paint(int winW, int winH, Rect r, Consumer<Graphics2D> painter, float tpf) {
        // the UI is drawn at window resolution up to 1920 px wide (CPU cost and upload stay bounded at 4K),
        // then scaled to the window on the GPU
        // the canvas spans the whole window (the HUD reaches the screen edges on wide and tall monitors); the 16:9
        // play frame sits inside it at (fx0, fy0), the logical origin of everything painted
        float k = Math.min(1f, Math.min(MAX_W / r.w, MAX_CW / winW));
        int cw = Math.max(1, Math.round(winW * k)), ch = Math.max(1, Math.round(winH * k));
        if (cw != w || ch != h) rebuild(cw, ch);
        if (UIFx.epoch != epoch) {
            boolean first = epoch == Integer.MIN_VALUE;
            epoch = UIFx.epoch;
            if (!first) { ghostIdx = cur; ghost = 1f; }
        }
        long p0 = System.nanoTime();
        double fs = r.w * k / Art.W;                       // canvas px per logical px
        int fx0 = Math.round(r.x * k), fy0 = Math.round(r.y * k);
        UIText.setBaseScale(fs);
        UIFx.devOx = fx0;
        UIFx.devOy = fy0;
        UIFx.begin();
        Graphics2D g = canvas.createGraphics();
        g.setComposite(AlphaComposite.Clear);
        g.fillRect(0, 0, w, h);
        g.setComposite(AlphaComposite.SrcOver);
        g.translate(fx0, fy0);
        g.scale(fs, fs);
        g.clipRect((int) Math.floor(-fx0 / fs), (int) Math.floor(-fy0 / fs), (int) Math.ceil(w / fs) + 2, (int) Math.ceil(h / fs) + 2);
        long p1 = System.nanoTime();
        painter.accept(g);
        g.dispose();
        long p2 = System.nanoTime();
        // next ring slot (skipping the one that shows the fading previous screen)
        do cur = (cur + 1) % layers.length; while (cur == ghostIdx && ghost > 0);
        int rows = upload(layers[cur]);
        long p3 = System.nanoTime();

        float sx = winW / (float) w, sy = winH / (float) h;
        boolean scaled = Math.abs(winW - w) > 0.5f;
        for (int i = 0; i < layers.length; i++) {
            Layer L = layers[i];
            boolean on = i == cur || (i == ghostIdx && ghost > 0);
            L.quad.setCullHint(on ? Spatial.CullHint.Inherit : Spatial.CullHint.Always);
            L.tex.setMagFilter(scaled ? Texture.MagFilter.Bilinear : Texture.MagFilter.Nearest);
            if (i == cur) {
                L.quad.setLocalTranslation(0, 0, 0);
                L.quad.setLocalScale(sx, sy, 1);
                L.mat.setColor("Color", L.tint.set(1, 1, 1, 1));
            } else if (on) {
                // the previous screen lifts away: fades, and grows a touch about the centre
                float e = 1 - ghost;
                float grow = 1 + 0.025f * e * e;
                L.quad.setLocalTranslation(-winW * (grow - 1) / 2, -winH * (grow - 1) / 2, 0.5f);
                L.quad.setLocalScale(sx * grow, sy * grow, 1);
                float f = ghost * ghost;
                L.mat.setColor("Color", L.tint.set(f, f, f, f));
            }
        }
        if (ghost > 0) ghost = Math.max(0, ghost - Math.min(0.05f, tpf) / XFADE);
        fx(winW, winH, r);
        cursor(winH, r);
        prof(p1 - p0, p2 - p1, p3 - p2, rows);
    }

    private static final int STRIP = 16;
    private ByteBuffer scratch;

    /**
     * Uploads what differs from the layer's last upload: the canvas is cut into 16-row strips, each changed strip
     * is narrowed to its changed columns, neighbouring strips merge when that wastes little, and each rectangle goes
     * up with one glTexSubImage2D. Returns the number of pixels sent.
     */
    private int upload(Layer L) {
        int n = w * h;
        if (L.full || L.img.isUpdateNeeded() || L.img.getId() == -1) {
            System.arraycopy(px, 0, L.prev, 0, n);
            buf.clear();
            buf.asIntBuffer().put(px); // little-endian ints 0xAARRGGBB = bytes B,G,R,A
            buf.position(0).limit(n * 4);
            L.img.setData(buf);
            L.img.setUpdateNeeded();
            L.full = false;
            return n;
        }
        if (Arrays.mismatch(px, L.prev) < 0) return 0;
        int sent = 0;
        int ry0 = -1, ry1 = 0, rx0 = 0, rx1 = 0; // pending merged rectangle (inclusive rows / cols)
        for (int y0 = 0; y0 < h; y0 += STRIP) {
            int y1 = Math.min(h, y0 + STRIP) - 1;
            int o0 = y0 * w, o1 = (y1 + 1) * w;
            int m = Arrays.mismatch(px, o0, o1, L.prev, o0, o1);
            if (m < 0) {
                if (ry0 >= 0) { sent += send(L, rx0, ry0, rx1, ry1); ry0 = -1; }
                continue;
            }
            int x0 = w, x1 = -1, top = y0 + m / w, bot = top;
            for (int y = top; y <= y1; y++) {
                int o = y * w;
                int f = Arrays.mismatch(px, o, o + w, L.prev, o, o + w);
                if (f < 0) continue;
                bot = y;
                if (f < x0) x0 = f;
                // last changed column: scan 32-px chunks from the right, down to what is already known
                for (int ce = w; ce > x1 + 1 && ce > f; ce -= 32) {
                    int cs = Math.max(ce - 32, Math.max(f, x1 + 1));
                    if (Arrays.mismatch(px, o + cs, o + ce, L.prev, o + cs, o + ce) < 0) continue;
                    for (int x = ce - 1; x >= cs; x--) if (px[o + x] != L.prev[o + x]) { x1 = x; break; }
                    break;
                }
                if (f > x1) x1 = f;
            }
            if (ry0 >= 0) {
                int ux0 = Math.min(rx0, x0), ux1 = Math.max(rx1, x1);
                long merged = (long) (ux1 - ux0 + 1) * (bot - ry0 + 1);
                long apart = (long) (rx1 - rx0 + 1) * (ry1 - ry0 + 1) + (long) (x1 - x0 + 1) * (bot - top + 1);
                if (merged <= apart * 13 / 10) { rx0 = ux0; rx1 = ux1; ry1 = bot; continue; }
                sent += send(L, rx0, ry0, rx1, ry1);
            }
            ry0 = top; ry1 = bot; rx0 = x0; rx1 = x1;
        }
        if (ry0 >= 0) sent += send(L, rx0, ry0, rx1, ry1);
        return sent;
    }

    private int send(Layer L, int x0, int y0, int x1, int y1) {
        int rw = x1 - x0 + 1, rh = y1 - y0 + 1;
        if (scratch == null || scratch.capacity() < rw * rh * 4) scratch = BufferUtils.createByteBuffer(w * h * 4).order(ByteOrder.LITTLE_ENDIAN);
        IntBuffer ib = scratch.clear().asIntBuffer();
        for (int y = y0; y <= y1; y++) {
            int o = y * w + x0;
            System.arraycopy(px, o, L.prev, o, rw);
            ib.put(px, o, rw);
        }
        scratch.position(0).limit(rw * rh * 4);
        sub.setFormat(Image.Format.BGRA8);
        sub.setWidth(rw);
        sub.setHeight(rh);
        sub.setData(scratch);
        sub.setColorSpace(ColorSpace.sRGB);
        renderer.modifyTexture(L.tex, sub, x0, y0);
        return rw * rh;
    }

    private void rebuild(int cw, int ch) {
        w = cw; h = ch;
        canvas = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE); // Java2D's fast blending path
        px = ((DataBufferInt) canvas.getRaster().getDataBuffer()).getData();
        buf = BufferUtils.createByteBuffer(w * h * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < layers.length; i++) { if (layers[i] == null) layers[i] = new Layer(); layers[i].build(); }
        ghost = 0;
        ghostIdx = -1;
    }

    // ------------------------------------------------------------------ GPU quads (UIFx)
    private final List<Geometry> pool = new ArrayList<>();
    private Material mAlpha, mAdd, mVig, mGlow, mRadial;

    private Material mat(String map, RenderState.BlendMode blend) {
        Material m = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
        m.setBoolean("VertexColor", true);
        // additive blending ignores alpha, so its mask carries the falloff in colour (premultiplied white)
        if (map != null) m.setTexture("ColorMap", texture(map, blend == RenderState.BlendMode.Additive));
        m.getAdditionalRenderState().setBlendMode(blend);
        m.getAdditionalRenderState().setDepthTest(false);
        m.getAdditionalRenderState().setDepthWrite(false);
        return m;
    }

    /** White masks: an edge vignette and a soft radial falloff. */
    private Texture2D texture(String which, boolean premult) {
        int tw = which.equals("vig") ? 256 : 128, th = which.equals("vig") ? 144 : 128;
        ByteBuffer b = BufferUtils.createByteBuffer(tw * th * 4);
        for (int y = 0; y < th; y++) for (int x = 0; x < tw; x++) {
            double dx = (x + 0.5 - tw / 2.0) / (tw / 2.0), dy = (y + 0.5 - th / 2.0) / (th / 2.0);
            double a;
            if (which.equals("vig")) {
                double d = Math.sqrt(dx * dx * 0.8 + dy * dy);
                a = Art.clamp((d - 0.55) / 0.75, 0, 1);
                a = a * a;
            } else {
                double d = Math.sqrt(dx * dx + dy * dy);
                a = d >= 1 ? 0 : Math.pow(1 - d, 2.2);
            }
            byte c = (byte) (premult ? Math.round(a * 255) : 255);
            b.put(c).put(c).put(c).put((byte) Math.round(a * 255));
        }
        b.flip();
        Texture2D t = new Texture2D(new Image(Image.Format.RGBA8, tw, th, b, ColorSpace.Linear));
        t.setMagFilter(Texture.MagFilter.Bilinear);
        t.setMinFilter(Texture.MinFilter.BilinearNoMipMaps);
        t.setWrap(Texture.WrapMode.EdgeClamp);
        return t;
    }

    private static Mesh unitQuad() {
        Mesh m = new Mesh();
        m.setBuffer(VertexBuffer.Type.Position, 3, new float[]{0, 0, 0, 1, 0, 0, 1, 1, 0, 0, 1, 0});
        m.setBuffer(VertexBuffer.Type.TexCoord, 2, new float[]{0, 0, 1, 0, 1, 1, 0, 1});
        m.setBuffer(VertexBuffer.Type.Color, 4, new float[16]);
        m.setBuffer(VertexBuffer.Type.Index, 3, new short[]{0, 1, 2, 0, 2, 3});
        m.updateBound();
        return m;
    }

    private static float lin(int c) { return (float) Math.pow((c & 255) / 255.0, 2.2); }

    private void fx(int winW, int winH, Rect r) {
        if (mAlpha == null) {
            mAlpha = mat(null, RenderState.BlendMode.Alpha);
            mAdd = mat(null, RenderState.BlendMode.Additive);
            mVig = mat("vig", RenderState.BlendMode.Alpha);
            mGlow = mat("glow", RenderState.BlendMode.Additive);
            mRadial = mat("glow", RenderState.BlendMode.Alpha);
        }
        float s = r.w / Art.W;
        int n = UIFx.count, under = 0, over = 0, sprites = 0;
        for (int i = 0; i < n; i++) {
            if (UIFx.kind[i] == UIFx.SPRITE) {
                placeSprite(sprites++, i, winH, r, -1f + 0.001f * (++under));
                if (i < pool.size()) pool.get(i).removeFromParent();
                continue;
            }
            while (pool.size() <= i) {
                Geometry g = new Geometry("uifx", unitQuad());
                g.setQueueBucket(RenderQueue.Bucket.Gui);
                pool.add(g);
            }
            Geometry g = pool.get(i);
            int kind = UIFx.kind[i];
            g.setMaterial(switch (kind) {
                case UIFx.ADD -> mAdd;
                case UIFx.VIGNETTE -> mVig;
                case UIFx.GLOW_ADD -> mGlow;
                case UIFx.RADIAL -> mRadial;
                default -> mAlpha;
            });
            boolean additive = kind == UIFx.ADD || kind == UIFx.GLOW_ADD;
            int a = UIFx.c0[i], b = UIFx.c1[i];
            // vertex order: bottom-left, bottom-right, top-right, top-left (gui space, y up)
            int[] cs = switch (kind) {
                case UIFx.VGRAD -> new int[]{b, b, a, a};
                case UIFx.HGRAD -> new int[]{a, b, b, a};
                default -> new int[]{a, a, a, a};
            };
            FloatBuffer cb = (FloatBuffer) g.getMesh().getBuffer(VertexBuffer.Type.Color).getData();
            cb.clear();
            for (int c : cs) {
                float al = (c >>> 24) / 255f;
                float k = additive ? al : 1f;
                cb.put(lin(c >> 16) * k).put(lin(c >> 8) * k).put(lin(c) * k).put(al);
            }
            cb.flip();
            g.getMesh().getBuffer(VertexBuffer.Type.Color).setUpdateNeeded();
            double lx = UIFx.x[i], ly = UIFx.y[i], lw = UIFx.w[i], lh = UIFx.h[i];
            float z = UIFx.layer[i] == UIFx.OVER ? 1f + 0.001f * (++over) : -1f + 0.001f * (++under);
            // window px. A surface whose edges sit exactly on frame edges is a screen surface (dims, fades, vignettes,
            // flashes, scrims, cinematic bars): each such edge is pushed out to the window edge behind it, while its inner
            // edges stay where the frame puts them, so a scrim still sits behind the text it backs. A surface that merely
            // reaches past the frame (a big glow) keeps its exact size and place.
            float px0 = (float) (r.x + lx * s), px1 = (float) (r.x + (lx + lw) * s);
            float py0 = (float) (winH - r.y - (ly + lh) * s), py1 = (float) (winH - r.y - ly * s);
            boolean onL = Math.abs(lx) < 0.5, onR = Math.abs(lx + lw - Art.W) < 0.5;
            boolean onT = Math.abs(ly) < 0.5, onB = Math.abs(ly + lh - Art.H) < 0.5;
            if (onL) px0 = 0;
            if (onR) px1 = winW;
            if (onT) py1 = winH;
            if (onB) py0 = 0;
            g.setLocalTranslation(px0, py0, z);
            g.setLocalScale(px1 - px0, py1 - py0, 1);
            if (g.getParent() == null) gui.attachChild(g);
        }
        for (int i = n; i < pool.size(); i++) pool.get(i).removeFromParent();
        for (int i = sprites; i < spritePool.size(); i++) spritePool.get(i).removeFromParent();
    }

    // ------------------------------------------------------------------ retained sprites (UICache layers on the GPU)
    private final List<Geometry> spritePool = new ArrayList<>();
    private final java.util.WeakHashMap<BufferedImage, Texture2D> spriteTex = new java.util.WeakHashMap<>();

    private Texture2D spriteTexture(BufferedImage img) {
        Texture2D t = spriteTex.get(img);
        if (t != null) return t;
        int iw = img.getWidth(), ih = img.getHeight();
        int[] d = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
        ByteBuffer b = BufferUtils.createByteBuffer(iw * ih * 4).order(ByteOrder.LITTLE_ENDIAN);
        b.asIntBuffer().put(d, 0, iw * ih);
        t = new Texture2D(new Image(Image.Format.BGRA8, iw, ih, b, ColorSpace.sRGB));
        t.setMagFilter(Texture.MagFilter.Bilinear);
        t.setMinFilter(Texture.MinFilter.BilinearNoMipMaps);
        t.setWrap(Texture.WrapMode.EdgeClamp);
        spriteTex.put(img, t);
        return t;
    }

    private void placeSprite(int slot, int i, int winH, Rect r, float z) {
        while (spritePool.size() <= slot) {
            Mesh m = new Mesh();
            m.setBuffer(VertexBuffer.Type.Position, 3, new float[]{0, 0, 0, 1, 0, 0, 1, 1, 0, 0, 1, 0});
            m.setBuffer(VertexBuffer.Type.TexCoord, 2, new float[]{0, 1, 1, 1, 1, 0, 0, 0}); // image rows run top-down
            m.setBuffer(VertexBuffer.Type.Index, 3, new short[]{0, 1, 2, 0, 2, 3});
            m.updateBound();
            Geometry g = new Geometry("uisprite", m);
            Material mt = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
            mt.setColor("Color", new ColorRGBA(1, 1, 1, 1));
            mt.getAdditionalRenderState().setBlendMode(RenderState.BlendMode.PremultAlpha);
            mt.getAdditionalRenderState().setDepthTest(false);
            mt.getAdditionalRenderState().setDepthWrite(false);
            g.setMaterial(mt);
            g.setQueueBucket(RenderQueue.Bucket.Gui);
            spritePool.add(g);
        }
        Geometry g = spritePool.get(slot);
        BufferedImage img = UIFx.image[i];
        Material mt = g.getMaterial();
        mt.setTexture("ColorMap", spriteTexture(img));
        float a = (UIFx.c0[i] >>> 24) / 255f;
        ((ColorRGBA) mt.getParam("Color").getValue()).set(a, a, a, a); // premultiplied: fade every channel
        mt.setColor("Color", (ColorRGBA) mt.getParam("Color").getValue());
        float s = r.w / Art.W;
        // snap to whole window pixels and, at 1:1, to the image's own size, so cached text stays crisp
        float pw = (float) (UIFx.w[i] * s), ph = (float) (UIFx.h[i] * s);
        if (Math.abs(pw - img.getWidth()) < 0.75f && Math.abs(ph - img.getHeight()) < 0.75f) { pw = img.getWidth(); ph = img.getHeight(); }
        float px = Math.round(r.x + UIFx.x[i] * s), pyTop = Math.round(r.y + UIFx.y[i] * s);
        g.setLocalTranslation(px, winH - pyTop - ph, z);
        g.setLocalScale(pw, ph, 1);
        if (g.getParent() == null) gui.attachChild(g);
    }

    // ------------------------------------------------------------------ cursor sprite
    private final java.util.Map<String, Texture2D> cursorTex = new java.util.HashMap<>();
    private Geometry cA, cB; // arrow or rotating arcs / fixed ticks
    private final com.jme3.math.Quaternion rot = new com.jme3.math.Quaternion();
    private float cursorScale = -1;

    private Texture2D cursorTexture(String key, float s, Consumer<Graphics2D> art) {
        return cursorTex.computeIfAbsent(key + "@" + s, k -> {
            int n = (int) Math.ceil(homebound.UICursor.BOX * 2 * s);
            BufferedImage im = new BufferedImage(n, n, BufferedImage.TYPE_INT_ARGB_PRE);
            Graphics2D g = im.createGraphics();
            Art.hints(g);
            g.translate(n / 2.0, n / 2.0);
            g.scale(s, s);
            art.accept(g);
            g.dispose();
            int[] d = ((DataBufferInt) im.getRaster().getDataBuffer()).getData();
            ByteBuffer b = BufferUtils.createByteBuffer(n * n * 4).order(ByteOrder.LITTLE_ENDIAN);
            b.asIntBuffer().put(d);
            Texture2D t = new Texture2D(new Image(Image.Format.BGRA8, n, n, b, ColorSpace.sRGB));
            t.setMagFilter(Texture.MagFilter.Bilinear);
            t.setMinFilter(Texture.MinFilter.BilinearNoMipMaps);
            return t;
        });
    }

    private Geometry cursorQuad() {
        Mesh m = new Mesh();
        // centred unit quad, texture rows top-down
        m.setBuffer(VertexBuffer.Type.Position, 3, new float[]{-0.5f, -0.5f, 0, 0.5f, -0.5f, 0, 0.5f, 0.5f, 0, -0.5f, 0.5f, 0});
        m.setBuffer(VertexBuffer.Type.TexCoord, 2, new float[]{0, 1, 1, 1, 1, 0, 0, 0});
        m.setBuffer(VertexBuffer.Type.Index, 3, new short[]{0, 1, 2, 0, 2, 3});
        m.updateBound();
        Geometry g = new Geometry("cursor", m);
        Material mt = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
        mt.getAdditionalRenderState().setBlendMode(RenderState.BlendMode.PremultAlpha);
        mt.getAdditionalRenderState().setDepthTest(false);
        g.setMaterial(mt);
        g.setQueueBucket(RenderQueue.Bucket.Gui);
        gui.attachChild(g);
        return g;
    }

    private void cursor(int winH, Rect r) {
        if (cA == null) { cA = cursorQuad(); cB = cursorQuad(); }
        int kind = homebound.UIFx.cursorKind;
        float s = r.w / Art.W;
        // the sprites are baked at the window's scale, rounded so a resize does not rebuild them every frame
        float bake = Math.round(s * 4) / 4f;
        if (bake <= 0) bake = 1;
        cA.setCullHint(kind == 0 ? Spatial.CullHint.Always : Spatial.CullHint.Inherit);
        cB.setCullHint(kind == homebound.UIFx.CURSOR_RETICLE ? Spatial.CullHint.Inherit : Spatial.CullHint.Always);
        if (kind == 0) return;
        float x = (float) (r.x + homebound.UIFx.cursorX * s), y = (float) (winH - r.y - homebound.UIFx.cursorY * s);
        float size = (float) (homebound.UICursor.BOX * 2 * s);
        if (kind == homebound.UIFx.CURSOR_ARROW) {
            cA.getMaterial().setTexture("ColorMap", cursorTexture("arrow", bake, homebound.UICursor::arrow));
            cA.setLocalRotation(com.jme3.math.Quaternion.IDENTITY);
            cA.setLocalTranslation(x, y, 3);
            cA.setLocalScale(size, size, 1);
        } else {
            java.awt.Color c = new java.awt.Color(homebound.UIFx.cursorColor, true);
            String key = Integer.toHexString(homebound.UIFx.cursorColor);
            float k = (float) homebound.UIFx.cursorScale;
            cA.getMaterial().setTexture("ColorMap", cursorTexture("arcs" + key, bake, g -> homebound.UICursor.arcs(g, c)));
            cB.getMaterial().setTexture("ColorMap", cursorTexture("ticks" + key, bake, g -> homebound.UICursor.ticks(g, c)));
            rot.fromAngleAxis((float) -homebound.UIFx.cursorRot, com.jme3.math.Vector3f.UNIT_Z);
            cA.setLocalRotation(rot);
            cA.setLocalTranslation(x, y, 3);
            cA.setLocalScale(size * k, size * k, 1);
            cB.setLocalTranslation(x, y, 3.01f);
            cB.setLocalScale(size * k, size * k, 1);
        }
    }

    // ------------------------------------------------------------------ profiling (-Dhb.uiprof=true)
    private static final boolean PROF = Boolean.getBoolean("hb.uiprof");
    private long pc, pp, pu, pr, pn;

    private void prof(long c, long p, long u, int rows) {
        if (!PROF) return;
        pc += c; pp += p; pu += u; pr += rows;
        if (++pn >= 180) {
            System.out.printf("UIPROF clear %.2f paint %.2f diff+upload %.2f ms | uploaded %.0f%% of canvas (%dx%d)%n",
                    pc / 1e6 / pn, pp / 1e6 / pn, pu / 1e6 / pn, 100.0 * pr / pn / ((double) w * h), w, h);
            pc = pp = pu = pr = pn = 0;
        }
    }

    /** The letterboxed 16:9 rectangle inside the window, in pixels from the top-left. */
    record Rect(float x, float y, float w, float h) {
        static Rect fit(int winW, int winH) {
            float s = Math.min(winW / (float) Art.W, winH / (float) Art.H);
            float w = Art.W * s, h = Art.H * s;
            // whole-pixel origin, so the Java2D canvas and the GPU quads, sprites and cursor line up exactly
            return new Rect(Math.round((winW - w) / 2), Math.round((winH - h) / 2), w, h);
        }
    }
}
