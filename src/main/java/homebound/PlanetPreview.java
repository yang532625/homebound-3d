package homebound;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Random;
import javax.imageio.ImageIO;

/**
 * Dev tool: renders every body to PNGs and prints timings.
 * Usage: java -cp out homebound.PlanetPreview <outDir> [radius]
 */
public final class PlanetPreview {
    static final String[] IDS = {"neptune", "triton", "proteus", "uranus", "miranda", "saturn", "titan", "enceladus", "jupiter",
            "io", "europa", "ganymede", "ceres", "mars", "phobos", "moon", "earth"};

    /** Fingerprint of every mip level of a body's textures. */
    static long texHash(String id) {
        long h = 1125899906842597L;
        for (PlanetTex.Map m : PlanetTex.get(id).mips) {
            for (int v : m.rgb) h = 31 * h + v;
            if (m.grad != null) for (long v : m.grad) h = 31 * h + v;
            if (m.cloud != null) for (byte v : m.cloud) h = 31 * h + v;
            if (m.night != null) for (int v : m.night) h = 31 * h + v;
        }
        return h;
    }

    /**
     * Thread-safety check: builds all bodies from 4 threads at mixed radii (like Background.warmUp racing the game
     * thread), renders them, then prints texture fingerprints. Compare with "--hashes" from a fresh single-threaded JVM.
     */
    static void concurrent(File dir) throws Exception {
        int[] radii = {300, 28, 17, 92, 10, 56, 210, 70};
        Thread[] ts = new Thread[4];
        java.util.concurrent.ConcurrentHashMap<String, Planet> made = new java.util.concurrent.ConcurrentHashMap<>();
        java.util.concurrent.atomic.AtomicReference<Throwable> err = new java.util.concurrent.atomic.AtomicReference<>();
        for (int t = 0; t < ts.length; t++) {
            final int tt = t;
            ts[t] = new Thread(() -> {
                try {
                    for (int k = 0; k < IDS.length; k++) {
                        String id = IDS[(k * (tt + 1) + tt * 5) % IDS.length];
                        int r = radii[(k + tt) % radii.length];
                        Planet p = Planet.create(id, r);
                        BufferedImage img = new BufferedImage(r * 6 + 20, r * 6 + 20, BufferedImage.TYPE_INT_RGB);
                        Graphics2D g = img.createGraphics();
                        p.update(0.1); p.draw(g, img.getWidth() / 2.0, img.getHeight() / 2.0);
                        g.dispose();
                        made.put(id + "@" + r, p);
                    }
                } catch (Throwable e) { err.set(e); }
            });
        }
        for (Thread t : ts) t.start();
        for (Thread t : ts) t.join();
        if (err.get() != null) throw new RuntimeException(err.get());
        hashes();
        Planet u = Planet.create("uranus", 165);
        BufferedImage img = new BufferedImage(500, 500, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        u.drawNow(g, 250, 250);
        g.dispose();
        ImageIO.write(img, "png", new File(dir, "uranus_concurrent.png"));
        long r = 0, gg = 0, b = 0, c = 0;
        for (int y = 150; y < 350; y++) for (int x = 150; x < 300; x++) {
            int v = img.getRGB(x, y); r += (v >> 16) & 255; gg += (v >> 8) & 255; b += v & 255; c++;
        }
        System.out.printf("uranus (concurrent) mean lit colour: r=%d g=%d b=%d%n", r / c, gg / c, b / c);
    }

    static void hashes() {
        for (String id : IDS) System.out.printf("hash %-10s %016x%n", id, texHash(id));
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("--hashes")) { hashes(); return; }
        if (args.length > 1 && args[0].equals("--concurrent")) { File d = new File(args[1]); d.mkdirs(); concurrent(d); return; }
        File dir = new File(args.length > 0 ? args[0] : "planets");
        dir.mkdirs();
        int R = args.length > 1 ? Integer.parseInt(args[1]) : 220;
        String only = args.length > 2 && !args[2].isEmpty() ? args[2] : null;
        System.out.printf("%-10s %9s %9s %9s %9s%n", "body", "tex ms", "init ms", "avg ms", "max ms");
        double worst = 0;
        for (String id : IDS) {
            if (only != null && !only.contains(id)) continue;
            long t0 = System.nanoTime();
            PlanetTex.Tex tx = PlanetTex.get(id);
            long t1 = System.nanoTime();
            if (Boolean.getBoolean("dumptex")) {
                PlanetTex.Map m = tx.mips[0];
                BufferedImage ti = new BufferedImage(m.w, m.h, BufferedImage.TYPE_INT_RGB);
                ti.setRGB(0, 0, m.w, m.h, m.rgb, 0, m.w);
                ImageIO.write(ti, "png", new File(dir, id + "_tex.png"));
            }
            Planet p = Planet.create(id, R);
            BufferedImage canvas = new BufferedImage(1280, 720, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = canvas.createGraphics();
            p.draw(g, 640, 360);
            long t2 = System.nanoTime();
            // timing: realistic game loop (update + draw each frame onto an opaque back buffer)
            for (int i = 0; i < 240; i++) { p.update(1 / 60.0); p.draw(g, 640, 360); }
            int frames = 600;
            long max = 0, sum = 0;
            for (int i = 0; i < frames; i++) {
                long a = System.nanoTime();
                p.update(1 / 60.0);
                p.draw(g, 640, 360);
                long b = System.nanoTime() - a;
                sum += b; max = Math.max(max, b);
            }
            if (Boolean.getBoolean("split")) {
                long ra = System.nanoTime();
                for (int i = 0; i < 50; i++) { p.update(1 / 60.0); p.drawNow(g, 640, 360); }
                long rb = System.nanoTime();
                for (int i = 0; i < 200; i++) p.draw(g, 640, 360);
                long rc = System.nanoTime();
                System.out.printf("   %s full render+blit %.3f ms, blit only %.3f ms%n", id, (rb - ra) / 50e6, (rc - rb) / 200e6);
            }
            g.dispose();
            double avg = sum / 1e6 / frames;
            worst = Math.max(worst, avg);
            System.out.printf("%-10s %9.1f %9.1f %9.3f %9.3f%n", id, (t1 - t0) / 1e6, (t2 - t1) / 1e6, avg, max / 1e6);

            // big render on a dark background
            Planet q = Planet.create(id, R);
            int ext = (int) Math.ceil(Math.max(q.ringExtent(), R * 1.25));
            int W = 2 * ext + 60, H = (int) (2 * Math.max(R * 1.25, q.ringExtent() * (id.equals("uranus") ? 1.0 : 0.75))) + 60;
            BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
            Graphics2D gg = img.createGraphics();
            background(gg, W, H);
            q.drawNow(gg, W / 2.0, H / 2.0);
            gg.dispose();
            ImageIO.write(img, "png", new File(dir, id + ".png"));
        }
        if (only == null || only.contains("earth")) {
            // night side / city lights check: Sun behind and to the right
            Planet e = Planet.create("earth", R);
            e.setLight(0.85, -0.25, -0.45);
            e.setRotation(Math.toRadians(-20));
            int W = (int) (R * 2.6), H = W;
            BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
            Graphics2D gg = img.createGraphics();
            background(gg, W, H);
            e.drawNow(gg, W / 2.0, H / 2.0);
            gg.dispose();
            ImageIO.write(img, "png", new File(dir, "earth_night.png"));
        }
        if (only == null || only.contains("saturn")) sheet(dir, "saturn", 120, 4, 2, 0);
        if (only == null || only.contains("earth")) sheet(dir, "earth", 140, 4, 2, 0);
        if (only == null) icons(dir);
        System.out.printf("worst average draw: %.3f ms at radius %d%n", worst, R);
        System.out.println("wrote PNGs to " + dir.getAbsolutePath());
    }

    static void background(Graphics2D g, int W, int H) {
        g.setColor(new Color(0x05070C));
        g.fillRect(0, 0, W, H);
        Random r = new Random(3);
        for (int i = 0; i < W * H / 3000; i++) {
            int b = 60 + r.nextInt(120);
            g.setColor(new Color(b, b, Math.min(255, b + 15)));
            g.fillRect(r.nextInt(W), r.nextInt(H), 1, 1);
        }
    }

    static void sheet(File dir, String id, int R, int cols, int rows, int unused) throws Exception {
        Planet p = Planet.create(id, R);
        double ext = Math.max(p.ringExtent(), R * 1.15);
        int cw = (int) (2 * ext + 20), ch = (int) (2 * Math.max(R * 1.15, p.ringExtent() * 0.62) + 20);
        BufferedImage img = new BufferedImage(cw * cols, ch * rows, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        background(g, img.getWidth(), img.getHeight());
        int k = 0;
        for (int y = 0; y < rows; y++) for (int x = 0; x < cols; x++) {
            p.setRotation(Math.toRadians(k * 360.0 / (cols * rows)) + (id.equals("earth") ? Math.toRadians(-15) : 0));
            p.drawNow(g, x * cw + cw / 2.0, y * ch + ch / 2.0);
            k++;
        }
        g.dispose();
        ImageIO.write(img, "png", new File(dir, id + "_sheet.png"));
    }

    /** Game sizes: row 0 codex hero (92; ringed 56), row 1 card (28; saturn/uranus 14, neptune 18), row 2 codex row (17; 10, neptune 12). */
    static int iconRadius(String id, int row) {
        boolean su = id.equals("saturn") || id.equals("uranus"), ne = id.equals("neptune");
        if (row == 0) return su || ne ? 56 : 92;
        if (row == 1) return su ? 14 : ne ? 18 : 28;
        return su ? 10 : ne ? 12 : 17;
    }

    static void icons(File dir) throws Exception {
        int cw = 210;
        int[] rowH = {220, 80, 60};
        BufferedImage img = new BufferedImage(IDS.length * cw, rowH[0] + rowH[1] + rowH[2], BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        background(g, img.getWidth(), img.getHeight());
        int y = 0;
        for (int s = 0; s < 3; s++) {
            for (int i = 0; i < IDS.length; i++) {
                Planet p = Planet.create(IDS[i], iconRadius(IDS[i], s));
                p.drawNow(g, i * cw + cw / 2.0, y + rowH[s] / 2.0);
            }
            y += rowH[s];
        }
        g.dispose();
        ImageIO.write(img, "png", new File(dir, "icons.png"));
    }
}
