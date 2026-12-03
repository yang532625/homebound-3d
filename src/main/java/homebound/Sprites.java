package homebound;

import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.IntFunction;

/**
 * Baked 3D sprite sets and the background bake queue.
 *
 * <p>A set holds N frames of one model rendered by {@link R3}. "In-plane" sets cover a turn about the view axis
 * (the light stays fixed, so highlights stay glued to the Sun while the model turns); at draw time the nearest
 * frame is picked and the small residual angle is applied as a 2D rotation so turning stays perfectly smooth.
 * "Sequence" sets are free 3D tumbles (asteroids) played back with a cross-fade between neighbouring frames.
 *
 * <p>Frames are baked on background threads in a progressive order (bit-reversed), so a set becomes usable as
 * soon as its first frame lands and then converges to full quality. Nothing blocks the game loop.
 */
final class Sprites {
    private Sprites() { }

    // ============================================================================================ bake queue
    private static final int THREADS = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 1));
    private static final ExecutorService POOL = Executors.newFixedThreadPool(THREADS, r -> {
        Thread t = new Thread(r, "bake");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    private static final List<Future<?>> PENDING = new CopyOnWriteArrayList<>();
    static volatile long bakeStart = System.nanoTime(), bakeEnd;
    private static final java.util.concurrent.atomic.AtomicInteger OPEN = new java.util.concurrent.atomic.AtomicInteger();

    static void submit(Runnable r) {
        OPEN.incrementAndGet();
        PENDING.add(POOL.submit(() -> {
            try { r.run(); }
            catch (Throwable t) { t.printStackTrace(); }
            finally { if (OPEN.decrementAndGet() == 0) bakeEnd = System.nanoTime(); }
        }));
    }

    /** Blocks until every queued bake has finished (developer tools only). */
    static void awaitAll() {
        for (Future<?> f : PENDING) {
            try { f.get(); } catch (Exception e) { e.printStackTrace(); }
        }
    }

    static boolean idle() { return OPEN.get() == 0; }

    static int threads() { return THREADS; }

    /** Bit-reversal permutation of 0..n-1 (frames 0, n/2, n/4, 3n/4, ... so coverage fills in evenly). */
    static int[] progressiveOrder(int n) {
        int bits = 0;
        while ((1 << bits) < n) bits++;
        int[] out = new int[n];
        int k = 0;
        for (int i = 0; i < (1 << bits) && k < n; i++) {
            int r = Integer.reverse(i) >>> (32 - Math.max(1, bits));
            if (bits == 0) r = 0;
            if (r < n) out[k++] = r;
        }
        return out;
    }

    // ============================================================================================ sets
    static final class Set {
        final int n;
        final double span;              // in-plane: angle covered by n frames (2*pi / symmetry); sequence: 0
        final BufferedImage[] base, emis;
        private final BufferedImage[] white;
        final int size;
        volatile int ready;             // number of baked frames

        Set(int n, double span, int size) {
            this.n = n; this.span = span; this.size = size;
            base = new BufferedImage[n];
            emis = new BufferedImage[n];
            white = new BufferedImage[n];
        }

        boolean any() { return ready > 0; }

        boolean complete() { return ready >= n; }

        void put(int i, R3.Out o) {
            emis[i] = o.emis;
            base[i] = o.base;
            synchronized (this) { ready++; }
        }

        /** Nearest baked frame to fractional index f (wrapping), or -1. */
        int nearest(double f) {
            if (ready == 0) return -1; // volatile read first: publishes the frames counted so far
            int k = (int) Math.floor(f + 0.5);
            for (int d = 0; d < n; d++) {
                int a = Math.floorMod(k + d, n);
                if (base[a] != null) return a;
                int b = Math.floorMod(k - d, n);
                if (base[b] != null) return b;
            }
            return -1;
        }

        BufferedImage white(int i) {
            BufferedImage w = white[i];
            if (w == null && base[i] != null) {
                w = whiteMask(base[i]);
                white[i] = w;
            }
            return w;
        }

        /**
         * Draws an in-plane set centred at (x, y) turned to angle ang. emisA scales the emissive overlay,
         * whiteA the hit flash. scale enlarges the sprite (1 = baked size).
         */
        boolean draw(Graphics2D g, double x, double y, double ang, double scale, double emisA, double whiteA) {
            double f = ang / span * n;
            int k = nearest(f);
            if (k < 0) return false;
            double residual = Art.wrapAngle(ang - k * span / n);
            if (span < Math.PI * 2 - 1e-6) { // symmetric model: residual within one sector
                residual = ang - k * span / n;
                residual -= Math.floor(residual / span + 0.5) * span;
            }
            AffineTransform at = g.getTransform();
            g.translate(x, y);
            if (Math.abs(residual) > 1e-4) g.rotate(residual);
            if (scale != 1) g.scale(scale, scale);
            int h = size / 2;
            Composite oc = g.getComposite();
            float baseA = oc instanceof AlphaComposite ? ((AlphaComposite) oc).getAlpha() : 1f;
            g.drawImage(base[k], -h, -h, null);
            if (emisA > 0.01 && emis[k] != null) {
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) Math.min(1, emisA) * baseA));
                g.drawImage(emis[k], -h, -h, null);
            }
            if (whiteA > 0.01) {
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) Math.min(1, whiteA) * baseA));
                g.drawImage(white(k), -h, -h, null);
            }
            g.setComposite(oc);
            g.setTransform(at);
            return true;
        }

        /** White silhouette only (dash afterimages); uses the current composite alpha. */
        void drawWhite(Graphics2D g, double x, double y, double ang) {
            int k = nearest(ang / span * n);
            if (k < 0) return;
            double residual = Art.wrapAngle(ang - k * span / n);
            AffineTransform at = g.getTransform();
            g.translate(x, y);
            g.rotate(residual);
            g.drawImage(white(k), -size / 2, -size / 2, null);
            g.setTransform(at);
        }

        /** Draws frame position f (fractional, wrapping) of a sequence set with a cross-fade between frames. */
        boolean drawSeq(Graphics2D g, double x, double y, double f, double emisA, double whiteA) {
            f = f - Math.floor(f / n) * n;
            int k0 = (int) Math.floor(f) % n, k1 = (k0 + 1) % n;
            double t = f - Math.floor(f);
            if (base[k0] == null || base[k1] == null) {
                int k = nearest(f);
                if (k < 0) return false;
                k0 = k; k1 = k; t = 0;
            }
            int h = size / 2;
            double ix = x - h, iy = y - h;
            Composite oc = g.getComposite();
            float baseA = oc instanceof AlphaComposite ? ((AlphaComposite) oc).getAlpha() : 1f;
            blit(g, base[k0], ix, iy);
            if (t > 0.06 && k1 != k0) {
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) t * baseA));
                blit(g, base[k1], ix, iy);
            }
            int ke = t < 0.5 ? k0 : k1;
            if (emisA > 0.01 && emis[ke] != null) {
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) Math.min(1, emisA) * baseA));
                blit(g, emis[ke], ix, iy);
            }
            if (whiteA > 0.01) {
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) Math.min(1, whiteA) * baseA));
                blit(g, white(ke), ix, iy);
            }
            g.setComposite(oc);
            return true;
        }
    }

    private static final AffineTransform IDENTITY = new AffineTransform();

    /**
     * Blits img with its top-left at (x, y). When the current transform is a pure translation (the 1280x720
     * window, or a headless render) the position is snapped to whole device pixels so Java2D takes its fast
     * unscaled blit loop instead of the interpolating transform loop; otherwise it draws normally.
     */
    static void blit(Graphics2D g, BufferedImage img, double x, double y) {
        AffineTransform at = g.getTransform();
        if ((at.getType() & ~AffineTransform.TYPE_TRANSLATION) == 0) {
            int ix = (int) Math.round(at.getTranslateX() + x), iy = (int) Math.round(at.getTranslateY() + y);
            g.setTransform(IDENTITY);
            g.drawImage(img, ix, iy, null);
            g.setTransform(at);
        } else {
            g.drawImage(img, (int) Math.round(x), (int) Math.round(y), null);
        }
    }

    static BufferedImage whiteMask(BufferedImage src) {
        int w = src.getWidth(), h = src.getHeight();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE);
        int[] s = ((DataBufferInt) src.getRaster().getDataBuffer()).getData();
        int[] d = ((DataBufferInt) out.getRaster().getDataBuffer()).getData();
        for (int i = 0; i < s.length; i++) {
            int a = s[i] >>> 24;
            d[i] = (a << 24) | (a << 16) | (a << 8) | a;
        }
        return out;
    }

    /** Queues an in-plane rotation set: n frames covering 'span' radians. */
    static Set inPlane(R3.Model md, int n, double span) {
        Set set = new Set(n, span, md.size);
        int[] order = progressiveOrder(n);
        // first frame alone (usable immediately), then the rest in small batches
        int batch = 4;
        for (int s = 0; s < n; s += batch) {
            final int from = s, to = Math.min(n, s + batch);
            submit(() -> {
                for (int i = from; i < to; i++) {
                    int k = order[i];
                    set.put(k, R3.render(md, R3.rotZ(k * span / n)));
                }
            });
        }
        return set;
    }

    /** Queues a sequence set whose frame i uses rotation rot.apply(i). */
    static Set sequence(R3.Model md, int n, IntFunction<double[]> rot, int batch) {
        Set set = new Set(n, 0, md.size);
        int[] order = progressiveOrder(n);
        for (int s = 0; s < n; s += batch) {
            final int from = s, to = Math.min(n, s + batch);
            submit(() -> {
                for (int i = from; i < to; i++) {
                    int k = order[i];
                    set.put(k, R3.render(md, rot.apply(k)));
                }
            });
        }
        return set;
    }

    static void listSizes(StringBuilder sb, Set s, String name) {
        long px = 0;
        for (BufferedImage b : s.base) if (b != null) px += (long) b.getWidth() * b.getHeight();
        for (BufferedImage b : s.emis) if (b != null) px += (long) b.getWidth() * b.getHeight();
        sb.append(String.format("%s: %d frames, %.1f MB%n", name, s.n, px * 4 / 1e6));
    }

    static List<Object[]> REGISTRY = new ArrayList<>();
}
