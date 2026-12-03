package homebound;

import com.jme3.math.FastMath;
import com.jme3.renderer.Renderer;
import com.jme3.scene.Mesh;
import com.jme3.texture.Image;
import com.jme3.texture.Texture;
import com.jme3.texture.Texture2D;
import com.jme3.texture.image.ColorSpace;
import com.jme3.util.BufferUtils;

import java.nio.ByteBuffer;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingDeque;

/**
 * GPU resources for the waypoint bodies, converted from the procedural {@link PlanetTex} equirectangular maps:
 * albedo (sRGB, ocean mask in alpha), a detail map (east/north surface slope, cloud cover, city lights; RGBA8 with
 * square-root companding of the slopes; two-channel for bodies that only carry the slopes, see {@link #mipImage}) and the radial ring profile, plus
 * the body's globe mesh.
 * <p>
 * Everything CPU-side (texture generation, conversion, mesh building) runs on a background thread in priority order
 * ({@link #prioritize}); the GL upload is done by the render thread one texture per frame ({@link #uploadStep}).
 * Mipmaps are built on the CPU, sampling is trilinear with 16x anisotropy.
 * <p>
 * GPU copies are not permanent: {@link #release} frees a set's textures (the CPU data stays, so a later
 * {@link #uploadStep} brings them back), which lets the universe keep only the bodies of the current level resident.
 */
final class G3UTex {
    private G3UTex() { }

    static final class Set {
        final String id;
        Texture2D color, detail, ring;
        /** Mean linear luminance of the albedo map. */
        float meanLum;
        /** Slope decode scale for the detail map's xy (slope = sign(e) e^2 * slopeScale, e = 2 v - 1). */
        float slopeScale = 1;
        /** The globe mesh (shared unit sphere, or this body's irregular outline). */
        Mesh mesh;
        /** The GL textures were freed at least once (see {@link #release}): re-uploads reset jME's binding cache. */
        boolean released;
        Set(String id) { this.id = id; }
    }

    private static final ConcurrentHashMap<String, Set> CACHE = new ConcurrentHashMap<>();
    private static final LinkedBlockingDeque<String> QUEUE = new LinkedBlockingDeque<>();
    private static volatile Mesh unitSphere;
    private static Thread worker;

    /** The body's resources; built synchronously (on the caller's thread) if the background worker has not got there. */
    static Set get(String id) {
        Set s = CACHE.get(id);
        if (s != null) return s;
        if (G3Universe.DEBUG) System.out.println("G3UTex: synchronous build of " + id + " on " + Thread.currentThread().getName());
        return CACHE.computeIfAbsent(id, G3UTex::build);
    }

    static long up() { return java.lang.management.ManagementFactory.getRuntimeMXBean().getUptime(); }

    static boolean ready(String id) { return CACHE.containsKey(id); }

    /** Starts the background builder over every body (once). */
    static synchronized void prebuild() {
        if (worker != null) return;
        for (Bodies.Body b : Bodies.all()) QUEUE.addLast(b.id);
        worker = new Thread(() -> {
            unit();
            G3UBody.haloMesh();
            while (true) {
                String id;
                try { id = QUEUE.takeFirst(); } catch (InterruptedException e) { return; }
                if (CACHE.containsKey(id)) continue;
                long t0 = System.nanoTime();
                try { CACHE.computeIfAbsent(id, G3UTex::build); } catch (Throwable e) { e.printStackTrace(); }
                if (G3Universe.DEBUG) System.out.printf("G3UTex: [%d] built %s in %.0f ms%n", up(), id, (System.nanoTime() - t0) / 1e6);
            }
        }, "g3u-tex");
        worker.setDaemon(true);
        worker.setPriority(Thread.MIN_PRIORITY + 1);
        worker.start();
    }

    /** Moves these bodies to the front of the build queue (in this order). */
    static void prioritize(java.util.List<String> ids) {
        for (int i = ids.size() - 1; i >= 0; i--) {
            String id = ids.get(i);
            if (CACHE.containsKey(id)) continue;
            QUEUE.remove(id);
            QUEUE.addFirst(id);
        }
    }

    // ------------------------------------------------------------------ render-thread upload
    /**
     * Uploads the next not-yet-uploaded texture of this set (one per call, so no frame carries more than one big
     * transfer). Returns false when everything is on the GPU.
     */
    static boolean uploadStep(Renderer r, Set s) {
        for (Texture2D t : new Texture2D[]{s.color, s.detail, s.ring}) {
            if (t == null || !t.getImage().isUpdateNeeded()) continue;
            long t0 = System.nanoTime();
            // a freed image keeps its Java identity: jME's texture-unit cache may still name it as bound, and would then
            // skip the bind before uploading into the new GL name
            if (s.released) { r.invalidateState(); s.released = false; }
            String what;
            if (t.getImage().getWidth() * t.getImage().getHeight() > STREAM_TEXELS) what = streamStep(t);
            else {
                try { r.setTexture(0, t); } catch (Exception e) { throw new RuntimeException(e); }
                what = "whole";
            }
            if (G3Universe.DEBUG) System.out.printf("G3UTex: [%d] uploaded %s %dx%d %s %s in %.2f ms%n", up(), s.id, t.getImage().getWidth(),
                    t.getImage().getHeight(), t.getImage().getFormat(), what, (System.nanoTime() - t0) / 1e6);
            return true;
        }
        return false;
    }

    // ---- streaming upload for the big maps: a few hundred KB to ~1.5 MB of texels per frame, straight to GL
    /** Textures larger than this are streamed (a 1024x512 map uploads whole in well under a millisecond). */
    private static final int STREAM_TEXELS = 1024 * 512;
    private static final int STREAM_BYTES = 1 << 19;
    private static final int GL_TEXTURE_2D = 0x0DE1, GL_TEXTURE_BINDING_2D = 0x8069, GL_RGBA = 0x1908, GL_UNSIGNED_BYTE = 0x1401,
            GL_SRGB8_ALPHA8 = 0x8C43, GL_RGBA8 = 0x8058, GL_TEXTURE_MAX_LEVEL = 0x813D, GL_TEXTURE_BASE_LEVEL = 0x813C,
            GL_UNPACK_ALIGNMENT = 0x0CF5, GL_PIXEL_UNPACK_BUFFER_BINDING = 0x88EF, GL_RG = 0x8227, GL_RG8 = 0x822B,
            GL_TEXTURE_SWIZZLE_RGBA = 0x8E46, GL_RED = 0x1903, GL_GREEN = 0x1904;

    private static final class Stream { int id, level, row; }
    private static final java.util.IdentityHashMap<Texture2D, Stream> STREAMS = new java.util.IdentityHashMap<>();
    /** Images whose GL name was made here (streamed), not by jME: jME's object manager does not know them. */
    private static final java.util.Set<Image> OWN_NAMES = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    /**
     * Frees this set's GPU textures (render thread). The CPU-side images stay, flagged for upload, so
     * {@link #uploadStep} (or jME on first use) brings them back. The caller must no longer render materials that
     * use them this frame.
     */
    static void release(Renderer r, Set s) {
        for (Texture2D t : new Texture2D[]{s.color, s.detail, s.ring}) {
            if (t == null) continue;
            Image img = t.getImage();
            Stream st = STREAMS.remove(t);
            if (st != null && st.id != 0) org.lwjgl.opengl.GL11.glDeleteTextures(st.id); // a half-streamed upload
            if (OWN_NAMES.remove(img)) r.deleteImage(img);   // immediate; resets the image (id -1, update needed)
            else if (img.getId() != -1) img.dispose();         // jME's: deleted (and reset) at the end of this frame
        }
        s.released = true;
    }

    /**
     * One step of a streamed upload: allocate the GL texture with all its (CPU-built) mip levels, then fill level 0 in
     * row bands and the small levels afterwards; finally hand the GL name to jME as an already-uploaded image. The
     * previously bound texture is restored, so jME's state cache stays valid.
     */
    private static String streamStep(Texture2D t) {
        Image img = t.getImage();
        Stream st = STREAMS.computeIfAbsent(t, k -> new Stream());
        int w = img.getWidth(), h = img.getHeight();
        int[] sizes = img.getMipMapSizes();
        boolean rg = img.getFormat() == Image.Format.Luminance8Alpha8;
        int bpp = rg ? 2 : 4, fmt = rg ? GL_RG : GL_RGBA;
        java.nio.ByteBuffer data = img.getData(0);
        int prev = org.lwjgl.opengl.GL11.glGetInteger(GL_TEXTURE_BINDING_2D);
        int prevAlign = org.lwjgl.opengl.GL11.glGetInteger(GL_UNPACK_ALIGNMENT);
        if (org.lwjgl.opengl.GL11.glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING) != 0) org.lwjgl.opengl.GL15.glBindBuffer(0x88EC, 0);
        org.lwjgl.opengl.GL11.glPixelStorei(GL_UNPACK_ALIGNMENT, rg ? 1 : 4);
        String what;
        try {
            if (st.id == 0) {
                st.id = org.lwjgl.opengl.GL11.glGenTextures();
                org.lwjgl.opengl.GL11.glBindTexture(GL_TEXTURE_2D, st.id);
                int ifmt = rg ? GL_RG8 : img.getColorSpace() == ColorSpace.sRGB ? GL_SRGB8_ALPHA8 : GL_RGBA8;
                for (int l = 0; l < sizes.length; l++)
                    org.lwjgl.opengl.GL11.glTexImage2D(GL_TEXTURE_2D, l, ifmt, Math.max(1, w >> l), Math.max(1, h >> l), 0, fmt,
                            GL_UNSIGNED_BYTE, (java.nio.ByteBuffer) null);
                // as jME uploads Luminance8Alpha8 on a core context: RG8 read as (r, r, r, g)
                if (rg) org.lwjgl.opengl.GL11.glTexParameteriv(GL_TEXTURE_2D, GL_TEXTURE_SWIZZLE_RGBA, new int[]{GL_RED, GL_RED, GL_RED, GL_GREEN});
                org.lwjgl.opengl.GL11.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_BASE_LEVEL, 0);
                org.lwjgl.opengl.GL11.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, sizes.length - 1);
                what = "alloc " + sizes.length + " levels";
            } else {
                org.lwjgl.opengl.GL11.glBindTexture(GL_TEXTURE_2D, st.id);
                int off = 0;
                for (int l = 0; l < st.level; l++) off += sizes[l];
                int lw = Math.max(1, w >> st.level), lh = Math.max(1, h >> st.level);
                if (sizes[st.level] > STREAM_BYTES) {
                    int rows = Math.max(1, Math.min(lh - st.row, STREAM_BYTES / (lw * bpp)));
                    java.nio.ByteBuffer b = data.duplicate();
                    b.limit(off + (st.row + rows) * lw * bpp).position(off + st.row * lw * bpp);
                    org.lwjgl.opengl.GL11.glTexSubImage2D(GL_TEXTURE_2D, st.level, 0, st.row, lw, rows, fmt, GL_UNSIGNED_BYTE, b);
                    what = "level " + st.level + " rows " + st.row + ".." + (st.row + rows);
                    st.row += rows;
                    if (st.row >= lh) { st.level++; st.row = 0; }
                } else {
                    // this level and every smaller one that still fits in the frame's budget
                    int bytes = 0, from = st.level;
                    while (st.level < sizes.length && (bytes == 0 || bytes + sizes[st.level] <= STREAM_BYTES)) {
                        int lw2 = Math.max(1, w >> st.level), lh2 = Math.max(1, h >> st.level);
                        java.nio.ByteBuffer b = data.duplicate();
                        b.limit(off + sizes[st.level]).position(off);
                        org.lwjgl.opengl.GL11.glTexSubImage2D(GL_TEXTURE_2D, st.level, 0, 0, lw2, lh2, fmt, GL_UNSIGNED_BYTE, b);
                        bytes += sizes[st.level];
                        off += sizes[st.level];
                        st.level++;
                    }
                    what = "levels " + from + ".." + (st.level - 1);
                }
                if (st.level >= sizes.length) {
                    img.setId(st.id);
                    img.clearUpdateNeeded();
                    OWN_NAMES.add(img);
                    STREAMS.remove(t);
                    what += " (done)";
                }
            }
        } finally {
            org.lwjgl.opengl.GL11.glBindTexture(GL_TEXTURE_2D, prev);
            org.lwjgl.opengl.GL11.glPixelStorei(GL_UNPACK_ALIGNMENT, prevAlign);
        }
        return what;
    }

    // ------------------------------------------------------------------ CPU build (any thread)
    private static Set build(String id) {
        PlanetTex.Tex tx = PlanetTex.get(id);
        PlanetTex.Map m = tx.mips[0];
        Sphere.Look look = Background.planet(id, Bodies.get(id).radius).look();
        Set s = new Set(id);
        int n = m.w * m.h;
        // albedo: mip chain filtered in linear light (then back to sRGB), ocean mask in alpha
        float[] cl = new float[n * 4];
        for (int i = 0; i < n; i++) {
            int v = m.rgb[i];
            cl[i * 4] = LIN[(v >> 16) & 255]; cl[i * 4 + 1] = LIN[(v >> 8) & 255]; cl[i * 4 + 2] = LIN[v & 255];
            cl[i * 4 + 3] = m.ocean != null ? (m.ocean[i] & 255) / 255f : 1f;
        }
        s.color = tex(mipImage(cl, m.w, m.h, ColorSpace.sRGB, (f, k) -> k == 3 ? unorm(f) : srgb(f), 4), true);
        PlanetTex.Map sm = tx.mips[tx.mips.length - 1];
        double acc = 0, wsum = 0;
        for (int j = 0; j < sm.h; j++) {
            double wt = Math.cos(Math.PI * ((j + 0.5) / sm.h - 0.5)); // area weight
            for (int i = 0; i < sm.w; i++) {
                int v = sm.rgb[j * sm.w + i];
                acc += wt * (0.2126 * lin(((v >> 16) & 255) / 255.0) + 0.7152 * lin(((v >> 8) & 255) / 255.0) + 0.0722 * lin((v & 255) / 255.0));
                wsum += wt;
            }
        }
        s.meanLum = (float) (acc / wsum);

        if (m.grad != null || m.cloud != null) {
            // slope range: a high percentile of |slope| (a few steep crater walls must not crush the rest)
            float scale = 1;
            if (m.grad != null) {
                int[] hist = new int[4096];
                for (int i = 0; i < n; i += 7) {
                    long g = m.grad[i];
                    float gx = Math.abs(((int) (g >>> 32) - 32768) / 2048f), gy = Math.abs(((int) (g & 0xFFFFFFFFL) - 32768) / 2048f);
                    hist[Math.min(4095, (int) (Math.max(gx, gy) * 256))]++;
                }
                int total = (n + 6) / 7, cum = 0, k = 0;
                for (; k < 4096; k++) { cum += hist[k]; if (cum >= total * 0.998) break; }
                scale = Math.max(0.05f, (k + 1) / 256f);
            }
            s.slopeScale = scale;
            // only Earth uses z (clouds) and w (city lights) (and x for its cloud tops); the other bodies' shader reads
            // just the slopes, so their map is two-channel (half the memory; the shader reads the slopes as .xw)
            final boolean four = m.ctop != null || m.cloud != null || m.night != null;
            float[] dl = new float[n * 4];
            for (int i = 0; i < n; i++) {
                if (m.grad != null) {
                    long g = m.grad[i];
                    dl[i * 4] = ((int) (g >>> 32) - 32768) / 2048f / scale;
                    dl[i * 4 + 1] = ((int) (g & 0xFFFFFFFFL) - 32768) / 2048f / scale;
                } else if (m.ctop != null) {
                    // Earth has no relief map: x carries the cloud thickness / top height (unorm)
                    dl[i * 4] = (m.ctop[i] & 255) / 255f;
                }
                dl[i * 4 + 2] = m.cloud != null ? (m.cloud[i] & 255) / 255f : 0;
                dl[i * 4 + 3] = m.night != null ? ((m.night[i] >> 16) & 255) / 255f : 0;
            }
            final boolean slopes = m.grad != null;
            s.detail = tex(mipImage(dl, m.w, m.h, ColorSpace.Linear, (f, k) -> k < 2 && slopes ? compand(f) : unorm(f), four ? 4 : 2), true);
        }

        Sphere.Rings rg = look.rings;
        if (rg != null) {
            float[] rf = new float[rg.n * 4];
            for (int i = 0; i < rg.n; i++) {
                float a = rg.a[i];
                rf[i * 4] = lin(rg.r[i]) * a; rf[i * 4 + 1] = lin(rg.g[i]) * a; rf[i * 4 + 2] = lin(rg.b[i]) * a; rf[i * 4 + 3] = a;
            }
            Texture2D t = tex(mipImage(rf, rg.n, 1, ColorSpace.sRGB, (f, k) -> k == 3 ? unorm(f) : srgb(f), 4), false);
            t.setWrap(Texture.WrapMode.EdgeClamp);
            s.ring = t;
        }
        s.mesh = look.lumps != null ? G3UBody.sphere(look.lumps) : unit();
        return s;
    }

    static Mesh unit() {
        Mesh u = unitSphere;
        if (u == null) {
            synchronized (G3UTex.class) {
                if (unitSphere == null) unitSphere = G3UBody.sphere(null);
                u = unitSphere;
            }
        }
        return u;
    }

    private interface Enc { byte enc(float v, int channel); }

    /**
     * RGBA8 (channels 4) or two-channel (channels 2: the first two of each texel) image with a full mip chain built here
     * (box filter on the RGBA float data, longitude wraps), so the GPU never has to generate mipmaps at upload time.
     * jME 3.10 has no plain RG8 format: the two-channel one is Luminance8Alpha8, stored as RG8 and sampled as
     * (c0, c0, c0, c1).
     */
    private static Image mipImage(float[] lvl, int w, int h, ColorSpace cs, Enc enc, int channels) {
        java.util.ArrayList<float[]> levels = new java.util.ArrayList<>();
        java.util.ArrayList<int[]> dims = new java.util.ArrayList<>();
        levels.add(lvl); dims.add(new int[]{w, h});
        int total = w * h;
        while (w > 1 || h > 1) {
            int nw = Math.max(1, w / 2), nh = Math.max(1, h / 2);
            float[] d = new float[nw * nh * 4];
            for (int j = 0; j < nh; j++) {
                int j0 = Math.min(h - 1, j * 2), j1 = Math.min(h - 1, j * 2 + 1);
                for (int i = 0; i < nw; i++) {
                    int i0 = Math.min(w - 1, i * 2), i1 = Math.min(w - 1, i * 2 + 1);
                    for (int k = 0; k < 4; k++)
                        d[(j * nw + i) * 4 + k] = 0.25f * (lvl[(j0 * w + i0) * 4 + k] + lvl[(j0 * w + i1) * 4 + k] + lvl[(j1 * w + i0) * 4 + k] + lvl[(j1 * w + i1) * 4 + k]);
                }
            }
            lvl = d; w = nw; h = nh;
            levels.add(d); dims.add(new int[]{w, h});
            total += w * h;
        }
        ByteBuffer buf = BufferUtils.createByteBuffer(total * channels);
        int[] sizes = new int[levels.size()];
        for (int l = 0; l < levels.size(); l++) {
            float[] f = levels.get(l);
            for (int i = 0; i < f.length; i++) if ((i & 3) < channels) buf.put(enc.enc(f[i], i & 3));
            sizes[l] = f.length / 4 * channels;
        }
        buf.flip();
        int[] d0 = dims.get(0);
        return new Image(channels == 2 ? Image.Format.Luminance8Alpha8 : Image.Format.RGBA8, d0[0], d0[1], buf, sizes, cs);
    }

    private static final float[] LIN = new float[256];
    static { for (int i = 0; i < 256; i++) LIN[i] = lin(i / 255.0); }

    private static byte unorm(float v) { return (byte) Math.round(Math.max(0f, Math.min(1f, v)) * 255f); }

    private static byte srgb(float v) {
        v = Math.max(0f, Math.min(1f, v));
        double c = v <= 0.0031308 ? v * 12.92 : 1.055 * Math.pow(v, 1 / 2.4) - 0.055;
        return (byte) Math.round(c * 255);
    }

    /** sign(v) sqrt(|v|) in 0..255 around 128 (fine resolution for the gentle slopes that dominate a surface). */
    private static byte compand(float v) {
        float e = Math.copySign((float) Math.sqrt(Math.min(1f, Math.abs(v))), v);
        return (byte) Math.round(127.5f + 127.5f * e);
    }

    private static Texture2D tex(Image img, boolean wrapU) {
        Texture2D t = new Texture2D(img);
        t.setMinFilter(Texture.MinFilter.Trilinear);
        t.setMagFilter(Texture.MagFilter.Bilinear);
        t.setAnisotropicFilter(16);
        t.setWrap(Texture.WrapAxis.S, wrapU ? Texture.WrapMode.Repeat : Texture.WrapMode.EdgeClamp);
        t.setWrap(Texture.WrapAxis.T, Texture.WrapMode.EdgeClamp);
        return t;
    }

    /** sRGB component (0..1) to linear. */
    static float lin(double c) {
        return (float) (c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
    }

    /** 0xRRGGBB to a linear colour vector. */
    static com.jme3.math.Vector3f lin(int rgb) {
        return new com.jme3.math.Vector3f(lin(((rgb >> 16) & 255) / 255.0), lin(((rgb >> 8) & 255) / 255.0), lin((rgb & 255) / 255.0));
    }
}
