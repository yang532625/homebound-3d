package homebound;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.util.Random;

/** Procedural deep-space backdrop: baked nebula, parallax star layers and a feature body per sector. */
public final class Background {

    public static final class Palette {
        public final String name;
        public final Color top, bottom, accent;
        public final Color[] neb;
        public final int feature; // 0 none, 1 ringed giant, 2 molten world, 3 ice world, 4 black hole, 5 aurora
        Palette(String name, int top, int bottom, int accent, int feature, int... neb) {
            this.name = name; this.top = Art.hex(top); this.bottom = Art.hex(bottom); this.accent = Art.hex(accent);
            this.feature = feature;
            this.neb = new Color[neb.length];
            for (int i = 0; i < neb.length; i++) this.neb[i] = Art.hex(neb[i]);
        }
    }

    public static final Palette[] PALETTES = {
            new Palette("belt", 0x04061a, 0x0b0f2e, 0x36E2FF, 0, 0x3b2a8c, 0x1f5fbf, 0x6a2bd8, 0x1a8fb0),
            new Palette("red", 0x12030a, 0x1d0610, 0xFF6A3D, 0, 0xb0203a, 0xff6a3d, 0x6a1050, 0x8a1e1e),
            new Palette("glass", 0x020f12, 0x04191d, 0x7CFFCB, 0, 0x19c3a6, 0x2b6cff, 0x7cffcb, 0x1a5f8a),
            new Palette("crown", 0x0a0705, 0x140d07, 0xFFC94A, 0, 0xd4a017, 0xff7a1a, 0x5a2a8a, 0x8a3a10),
            new Palette("deep", 0x07031a, 0x10062a, 0xFF4FA3, 0, 0x8a2be2, 0xff4fa3, 0x2b3bff, 0x5a1a8a),
    };

    private static final Color[] STAR_WHITE = new Color[16], STAR_BLUE = new Color[16];
    static {
        for (int i = 0; i < 16; i++) {
            STAR_WHITE[i] = new Color(255, 255, 255, Math.min(255, i * 17));
            STAR_BLUE[i] = new Color(175, 195, 255, Math.min(255, i * 17));
        }
    }

    private final Palette p;
    private BufferedImage nebula;   // null until first drawn when the GPU renders the backdrop (Layers.background off)
    private final long seed;
    private BufferedImage feature;
    private double fx, fy;
    private final double[][] sx = new double[3][], sy = new double[3][], sb = new double[3][], sp = new double[3][];
    private double time;

    // ------------------------------------------------------------------ waypoint bodies (3D)
    private static final java.util.concurrent.ConcurrentHashMap<String, Planet> PLANETS = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Shared, cached 3D body. Thread-safe so a warm-up thread can pre-build them. The texture is generated before
     * (and outside) any lock, so a caller wanting an already-built body never waits for another body's generation.
     */
    private static final java.util.Set<String> REQUESTED = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final java.util.concurrent.ExecutorService THUMBS = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "thumb-tex");
        t.setDaemon(true);
        return t;
    });
    private static final java.util.concurrent.ExecutorService HERO_THUMBS = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "thumb-hero");
        t.setDaemon(true);
        return t;
    });

    /**
     * UI thumbnails (codex rows, hero globe, scan cards): never block the frame. If the body's texture is still being
     * generated, request it in the background and draw a soft placeholder disc this frame.
     */
    public static void drawThumb(Graphics2D g, String id, int radius, double x, double y) {
        Planet p = PLANETS.get(id + "@" + radius);
        if (p != null) { p.draw(g, x, y); return; }
        // the big hero globe gets its own lane so it never waits behind the 16 list thumbnails
        if (REQUESTED.add(id + "@" + radius)) (radius >= 60 ? HERO_THUMBS : THUMBS).submit(() -> planet(id, radius));
        g.setPaint(new RadialGradientPaint(new java.awt.geom.Point2D.Double(x - radius * 0.35, y - radius * 0.35), radius * 1.3f,
                new float[]{0f, 1f}, new Color[]{new Color(60, 70, 96), new Color(10, 12, 20)}));
        g.fill(new Ellipse2D.Double(x - radius, y - radius, radius * 2, radius * 2));
    }

    public static Planet planet(String id, int radius) {
        String key = id + "@" + radius;
        Planet p = PLANETS.get(key);
        if (p != null) return p;
        PlanetTex.get(id);
        return PLANETS.computeIfAbsent(key, k -> Planet.create(id, radius));
    }

    /** Builds every waypoint body ahead of time so wave changes never hitch. */
    public static void warmUp() {
        Art.family(); // the font-family scan takes ~0.5 s on macOS: do it here, not on the first title frame
        // first text layout per font style builds the platform's font cascade (up to ~1.5 s on macOS, ~0.2 s on
        // Windows): do it off the game thread so the title, the level intro and the HUD never pay for it
        try {
            BufferedImage scratch = new BufferedImage(64, 32, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = scratch.createGraphics();
            Art.hints(g);
            for (int style : new int[]{Font.PLAIN, Font.BOLD, Font.ITALIC, Font.BOLD | Font.ITALIC})
                for (float size : new float[]{12f, 22f, 48f}) {
                    g.setFont(Art.font(style, size));
                    g.drawString("HOMEBOUND leg 1 · NEPTUNE 0123456789 %", 0, 20);
                    g.getFontMetrics().getStringBounds("Wg", g);
                    g.setFont(Art.font(style, size, 0.2f));
                    g.drawString("LEG 1 · WASD FLY", 0, 20);
                }
            g.dispose();
        } catch (Throwable ignored) { }
        for (Bodies.Body b : Bodies.all()) planet(b.id, b.radius);
        // sizes used by the scan card and the Astro-Log
        for (Bodies.Body b : Bodies.all()) { planet(b.id, Game.iconRadius(b.id, 28)); planet(b.id, Game.iconRadius(b.id, 17)); }
        for (Bodies.Body b : Bodies.all()) planet(b.id, Game.iconRadius(b.id, 92));
        planet("neptune", 210);
        // pre-render the scan-card / Astro-Log thumbnails, so their first draw on the game thread is only a blit
        for (Bodies.Body b : Bodies.all()) {
            planet(b.id, Game.iconRadius(b.id, 28)).prewarm();
            planet(b.id, Game.iconRadius(b.id, 17)).prewarm();
            planet(b.id, Game.iconRadius(b.id, 92)).prewarm();
        }
    }

    private Bodies.Body body, prevBody;
    private Planet bodyP, prevP, companion;
    private double swap = 1;          // 0..1 progress of the waypoint transition
    private static final double SWAP_TIME = 2.4;

    /** Fly to a new waypoint body; the previous one sweeps past the camera. */
    public void setBody(String id, boolean instant) {
        Bodies.Body b = Bodies.get(id);
        if (body != null && body.id.equals(id)) return;
        prevBody = instant ? null : body;
        prevP = instant ? null : bodyP;
        body = b;
        bodyP = planet(b.id, b.radius);
        companion = b.id.equals("moon") ? planet("earth", 300) : null; // Earth is ~3.7x the Moon: a vast limb in the corner
        swap = instant ? 1 : 0;
    }

    public Bodies.Body body() { return body; }

    /** 0 normally, rises toward 1 mid-transition (used for star streaks and HUD). */
    public double warp() { return swap >= 1 ? 0 : Math.sin(Math.PI * swap); }

    public boolean transitioning() { return swap < 1; }

    // ---- read-only state for the GPU universe (G3Universe)
    /** 0..1 progress of the current waypoint transition (1 = settled). */
    public double swapProgress() { return swap; }
    /** The body we are leaving during a transition, else null. */
    public Bodies.Body previousBody() { return prevBody; }
    /** Seconds since this backdrop was created. */
    public double time() { return time; }

    public Background(Palette p, long seed) {
        this.p = p;
        this.seed = seed;
        Random r = new Random(seed);
        // the ~1.5k x 1k nebula bake costs tens of ms; skip it when the 2D backdrop is not drawn (3D front end)
        if (Layers.background) nebula = buildNebula(p, r);
        int[] counts = {170, 90, 40};
        for (int l = 0; l < 3; l++) {
            int c = counts[l];
            sx[l] = new double[c]; sy[l] = new double[c]; sb[l] = new double[c]; sp[l] = new double[c];
            for (int i = 0; i < c; i++) {
                sx[l][i] = r.nextDouble() * (Art.W + 200);
                sy[l][i] = r.nextDouble() * (Art.H + 200);
                sb[l][i] = 0.35 + r.nextDouble() * 0.65;
                sp[l][i] = r.nextDouble() * Math.PI * 2;
            }
        }
    }

    public Palette palette() { return p; }

    public void update(double dt) {
        time += dt;
        if (swap < 1) {
            warpDist += dt * 900 * Math.sin(Math.PI * swap);
            swap = Math.min(1, swap + dt / SWAP_TIME);
            if (swap >= 1) { prevBody = null; prevP = null; }
        }
        if (bodyP != null) bodyP.update(dt);
        if (prevP != null) prevP.update(dt);
        if (companion != null) companion.update(dt);
    }

    public void draw(Graphics2D g, double camX, double camY) {
        if (nebula == null) nebula = buildNebula(p, new Random(seed ^ 0x5DEECE66DL));
        g.drawImage(nebula, (int) (-100 - camX * 0.025), (int) (-100 - camY * 0.025), null);
        double wp = warp();
        double[] par = {0.06, 0.14, 0.3};
        double[] drift = {4, 9, 18};
        for (int l = 0; l < 3; l++) {
            double ox = -camX * par[l] - time * drift[l] - warpDist * (l + 1) * 0.6;
            double oy = -camY * par[l];
            for (int i = 0; i < sx[l].length; i++) {
                double x = mod(sx[l][i] + ox, Art.W + 200) - 100;
                double y = mod(sy[l][i] + oy, Art.H + 200) - 100;
                if (x < -4 || x > Art.W + 4 || y < -4 || y > Art.H + 4) continue;
                if (wp > 0.05) { // light-speed streaks while travelling between worlds
                    double len = wp * (40 + l * 70) * sb[l][i];
                    g.setColor(l == 0 ? STAR_BLUE[(int) (sb[l][i] * 15)] : STAR_WHITE[(int) (sb[l][i] * 15)]);
                    g.fillRect((int) x, (int) y, (int) Math.max(1, len), l == 0 ? 1 : 2);
                    continue;
                }
                double tw = 0.65 + 0.35 * Math.sin(time * (1.3 + l) + sp[l][i]);
                double b = sb[l][i] * tw;
                if (l == 2 && sb[l][i] > 0.85) {
                    Art.glow(g, x, y, 7, p.accent, b * 0.55);
                    g.setColor(STAR_WHITE[(int) (b * 15)]);
                    g.fillRect((int) x - 3, (int) y, 7, 1);
                    g.fillRect((int) x, (int) y - 3, 1, 7);
                } else {
                    g.setColor(l == 0 ? STAR_BLUE[(int) (b * 15)] : STAR_WHITE[(int) (b * 15)]);
                    int sz = l == 0 ? 1 : 2;
                    g.fillRect((int) x, (int) y, sz, sz);
                }
            }
        }
    }

    private double warpDist;

    /** Draws the waypoint bodies; call after the stars. */
    public void drawBodies(Graphics2D g, double camX, double camY) {
        double e = Art.easeInOut(swap);
        if (prevP != null && prevBody != null) {
            // we fly past it: it slides off toward its side of the screen and swells
            double dx = prevBody.x - Art.W / 2.0, dy = prevBody.y - Art.H / 2.0;
            double k = 1 + e * 1.3;
            drawPlanet(g, prevP, prevBody.x + dx * e * 1.4 - camX * 0.05, prevBody.y + dy * e * 1.4 - camY * 0.05, k, 1 - e);
        }
        if (bodyP != null) {
            double in = swap >= 1 ? 1 : Art.easeOutCubic(Math.max(0, (swap - 0.25) / 0.75));
            double k = 0.3 + 0.7 * in;
            double bx = body.x, by = body.y;
            if (companion != null) drawPlanet(g, companion, 380 - camX * 0.03, 900 - camY * 0.03, k, in);
            drawPlanet(g, bodyP, bx - camX * 0.05, by - camY * 0.05, k, in);
        }
    }

    private static void drawPlanet(Graphics2D g, Planet p, double x, double y, double scale, double alpha) {
        if (alpha <= 0.01) return;
        Composite oc = g.getComposite();
        if (alpha < 0.99) Art.alpha(g, alpha);
        if (Math.abs(scale - 1) > 0.01) {
            java.awt.geom.AffineTransform at = g.getTransform();
            g.translate(x, y);
            g.scale(scale, scale);
            p.draw(g, 0, 0);
            g.setTransform(at);
        } else {
            p.draw(g, x, y);
        }
        g.setComposite(oc);
    }

    private static double mod(double v, double m) { double r = v % m; return r < 0 ? r + m : r; }

    // ------------------------------------------------------------------ baking
    private static BufferedImage buildNebula(Palette p, Random r) {
        int w = Art.W + 200, h = Art.H + 200;
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        Art.hints(g);
        g.setPaint(new GradientPaint(0, 0, p.top, 0, h, p.bottom));
        g.fillRect(0, 0, w, h);
        // a soft diagonal "river" of gas so the nebula has a composition, not just noise
        double ang = r.nextDouble() * Math.PI;
        double cx = w * (0.3 + r.nextDouble() * 0.4), cy = h * (0.3 + r.nextDouble() * 0.4);
        for (int i = 0; i < 46; i++) {
            double along = (r.nextDouble() - 0.5) * w * 1.1;
            double across = r.nextGaussian() * 120;
            double x = cx + Math.cos(ang) * along - Math.sin(ang) * across;
            double y = cy + Math.sin(ang) * along + Math.cos(ang) * across;
            double rad = 120 + r.nextDouble() * 320;
            Color c = p.neb[r.nextInt(p.neb.length)];
            int a = 18 + r.nextInt(38);
            g.setPaint(new RadialGradientPaint(new Point2D.Double(x, y), (float) rad, new float[]{0f, 1f},
                    new Color[]{new Color(c.getRed(), c.getGreen(), c.getBlue(), a), new Color(c.getRed(), c.getGreen(), c.getBlue(), 0)}));
            g.fill(new Rectangle2D.Double(x - rad, y - rad, rad * 2, rad * 2));
        }
        // dark dust lanes
        for (int i = 0; i < 14; i++) {
            double x = r.nextDouble() * w, y = r.nextDouble() * h, rad = 90 + r.nextDouble() * 220;
            g.setPaint(new RadialGradientPaint(new Point2D.Double(x, y), (float) rad, new float[]{0f, 1f},
                    new Color[]{new Color(0, 0, 0, 70), new Color(0, 0, 0, 0)}));
            g.fill(new Rectangle2D.Double(x - rad, y - rad, rad * 2, rad * 2));
        }
        // bright cores
        for (int i = 0; i < 6; i++) {
            double along = (r.nextDouble() - 0.5) * w * 0.8;
            double x = cx + Math.cos(ang) * along, y = cy + Math.sin(ang) * along, rad = 40 + r.nextDouble() * 90;
            Color c = Art.mix(p.neb[r.nextInt(p.neb.length)], Color.WHITE, 0.35);
            g.setPaint(new RadialGradientPaint(new Point2D.Double(x, y), (float) rad, new float[]{0f, 1f},
                    new Color[]{new Color(c.getRed(), c.getGreen(), c.getBlue(), 45), new Color(c.getRed(), c.getGreen(), c.getBlue(), 0)}));
            g.fill(new Rectangle2D.Double(x - rad, y - rad, rad * 2, rad * 2));
        }
        g.dispose();
        // film grain + faint baked star dust
        int[] px = img.getRGB(0, 0, w, h, null, 0, w);
        for (int i = 0; i < px.length; i++) {
            int n = r.nextInt(9) - 4;
            int c = px[i];
            int rr = Math.max(0, Math.min(255, ((c >> 16) & 255) + n));
            int gg = Math.max(0, Math.min(255, ((c >> 8) & 255) + n));
            int bb = Math.max(0, Math.min(255, (c & 255) + n));
            px[i] = (rr << 16) | (gg << 8) | bb;
        }
        for (int i = 0; i < 900; i++) {
            int x = r.nextInt(w), y = r.nextInt(h);
            int v = 60 + r.nextInt(90);
            px[y * w + x] = (v << 16) | (v << 8) | Math.min(255, v + 30);
        }
        img.setRGB(0, 0, w, h, px, 0, w);
        Graphics2D v = img.createGraphics();
        v.setPaint(new RadialGradientPaint(new Point2D.Double(w / 2.0, h / 2.0), (float) (w * 0.62), new float[]{0.45f, 1f},
                new Color[]{new Color(0, 0, 0, 0), new Color(0, 0, 0, 190)}));
        v.fillRect(0, 0, w, h);
        v.dispose();
        return img;
    }

    private void buildFeature(Palette p, Random r) {
        switch (p.feature) {
            case 1 -> { feature = ringedGiant(); fx = 1040; fy = 170; }
            case 2 -> { feature = moltenWorld(r); fx = 190; fy = 560; }
            case 3 -> { feature = iceWorld(r); fx = 1060; fy = 590; }
            case 4 -> { feature = blackHole(r); fx = 960; fy = 210; }
            case 5 -> { feature = null; }
            default -> feature = null;
        }
        if (feature != null) feature = distant(feature);
    }

    private static Graphics2D canvas(BufferedImage img) {
        Graphics2D g = img.createGraphics();
        Art.hints(g);
        g.translate(img.getWidth() / 2.0, img.getHeight() / 2.0);
        return g;
    }

    /** Soften and fade a background body so it reads as far away, never as a shootable object. */
    private static BufferedImage distant(BufferedImage src) {
        float[] k = new float[25];
        java.util.Arrays.fill(k, 1f / 25);
        BufferedImage out = new java.awt.image.ConvolveOp(new java.awt.image.Kernel(5, 5, k),
                java.awt.image.ConvolveOp.EDGE_NO_OP, null).filter(src, null);
        int[] px = out.getRGB(0, 0, out.getWidth(), out.getHeight(), null, 0, out.getWidth());
        for (int i = 0; i < px.length; i++) {
            int a = (px[i] >>> 24) * 7 / 10;
            px[i] = (a << 24) | (px[i] & 0xFFFFFF);
        }
        out.setRGB(0, 0, out.getWidth(), out.getHeight(), px, 0, out.getWidth());
        return out;
    }

    private static void shade(Graphics2D g, double R, Shape clip) {
        Shape old = g.getClip();
        g.clip(clip);
        g.setPaint(new RadialGradientPaint(new Point2D.Double(-R * 0.45, -R * 0.45), (float) (R * 2.1),
                new float[]{0f, 0.45f, 1f}, new Color[]{new Color(0, 0, 0, 0), new Color(0, 0, 0, 120), new Color(0, 0, 0, 245)}));
        g.fill(clip);
        g.setClip(old);
    }

    private static BufferedImage ringedGiant() {
        double R = 110;
        BufferedImage img = Art.image(560, 360);
        Graphics2D g = canvas(img);
        Art.glow(g, 0, 0, R * 1.6, Art.hex(0x2fb3c9), 0.35);
        g.rotate(-0.32);
        Ellipse2D planet = new Ellipse2D.Double(-R, -R, R * 2, R * 2);
        Stroke s = g.getStroke();
        // back half of the rings
        drawRings(g, R, true);
        g.setPaint(new GradientPaint(0, (float) -R, Art.hex(0x7fd6d0), 0, (float) R, Art.hex(0x1d4f6a)));
        g.fill(planet);
        Shape old = g.getClip();
        g.clip(planet);
        Random rr = new Random(5);
        for (int i = 0; i < 14; i++) {
            double y = -R + rr.nextDouble() * 2 * R, hgt = 4 + rr.nextDouble() * 16;
            g.setColor(Art.alpha(rr.nextBoolean() ? Art.hex(0xe0a65a) : Art.hex(0x123a52), 0.25 + rr.nextDouble() * 0.25));
            g.fill(new Rectangle2D.Double(-R, y, 2 * R, hgt));
        }
        g.setClip(old);
        shade(g, R, planet);
        drawRings(g, R, false);
        g.setStroke(s);
        g.dispose();
        return img;
    }

    private static void drawRings(Graphics2D g, double R, boolean back) {
        Shape old = g.getClip();
        if (back) g.clip(new Rectangle2D.Double(-R * 3, -R * 3, R * 6, R * 3));
        else g.clip(new Rectangle2D.Double(-R * 3, 0, R * 6, R * 3));
        for (int i = 0; i < 18; i++) {
            double rr = R * (1.35 + i * 0.045);
            g.setColor(Art.alpha(i % 3 == 0 ? Art.hex(0xf0d7a0) : Art.hex(0xa7c9d8), back ? 0.16 : 0.32));
            g.setStroke(new BasicStroke(i % 4 == 0 ? 3f : 1.5f));
            g.draw(new Ellipse2D.Double(-rr, -rr * 0.26, rr * 2, rr * 0.52));
        }
        g.setClip(old);
    }

    private static BufferedImage moltenWorld(Random r) {
        double R = 80;
        BufferedImage img = Art.image(300, 300);
        Graphics2D g = canvas(img);
        Art.glow(g, 0, 0, R * 1.7, Art.hex(0xff4a1a), 0.45);
        Ellipse2D planet = new Ellipse2D.Double(-R, -R, R * 2, R * 2);
        g.setPaint(new RadialGradientPaint(new Point2D.Double(-R * 0.3, -R * 0.3), (float) (R * 1.4),
                new float[]{0f, 1f}, new Color[]{Art.hex(0x5a2418), Art.hex(0x1a0806)}));
        g.fill(planet);
        Shape old = g.getClip();
        g.clip(planet);
        g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        // smooth, flowing lava bands that follow the planet's latitude (reads as a world, not a rock)
        for (int i = 0; i < 9; i++) {
            double y0 = -R + (i + 0.5) * 2 * R / 9 + r.nextGaussian() * 4;
            double amp = 6 + r.nextDouble() * 10;
            Path2D band = new Path2D.Double();
            band.moveTo(-R * 1.1, y0);
            band.curveTo(-R * 0.4, y0 - amp, R * 0.3, y0 + amp, R * 1.1, y0 + r.nextGaussian() * 5);
            g.setColor(Art.alpha(Art.hex(0xff7a22), 0.22));
            g.setStroke(new BasicStroke(9f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(band);
            g.setColor(Art.alpha(Art.hex(0xffc46b), 0.55));
            g.setStroke(new BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(band);
        }
        g.setClip(old);
        shade(g, R, planet);
        g.dispose();
        return img;
    }

    private static BufferedImage iceWorld(Random r) {
        double R = 95;
        BufferedImage img = Art.image(340, 340);
        Graphics2D g = canvas(img);
        Art.glow(g, 0, 0, R * 1.6, Art.hex(0x7cffcb), 0.32);
        Ellipse2D planet = new Ellipse2D.Double(-R, -R, R * 2, R * 2);
        g.setPaint(new RadialGradientPaint(new Point2D.Double(-R * 0.3, -R * 0.35), (float) (R * 1.5),
                new float[]{0f, 0.6f, 1f}, new Color[]{Art.hex(0xe6fbff), Art.hex(0x7cc7e0), Art.hex(0x1e4f6e)}));
        g.fill(planet);
        Shape old = g.getClip();
        g.clip(planet);
        for (int i = 0; i < 30; i++) {
            double x = (r.nextDouble() - 0.5) * 2 * R, y = (r.nextDouble() - 0.5) * 2 * R, s = 6 + r.nextDouble() * 26;
            g.setColor(Art.alpha(Color.WHITE, 0.12 + r.nextDouble() * 0.15));
            g.fill(new Ellipse2D.Double(x - s, y - s * 0.35, s * 2, s * 0.7));
        }
        g.setColor(Art.alpha(Color.WHITE, 0.6));
        g.fill(new Ellipse2D.Double(-R * 0.55, -R * 1.08, R * 1.1, R * 0.42));
        g.setClip(old);
        shade(g, R, planet);
        g.setColor(Art.alpha(Art.hex(0xbff9ff), 0.55));
        g.setStroke(new BasicStroke(2f));
        g.draw(new Arc2D.Double(-R, -R, R * 2, R * 2, 95, 130, Arc2D.OPEN));
        g.dispose();
        return img;
    }

    private static BufferedImage blackHole(Random r) {
        double R = 46;
        BufferedImage img = Art.image(560, 360);
        Graphics2D g = canvas(img);
        Art.glow(g, 0, 0, 230, Art.hex(0xff9a2a), 0.35);
        g.rotate(-0.18);
        // back of the accretion disk
        disk(g, R, true);
        g.setColor(Color.BLACK);
        g.fill(new Ellipse2D.Double(-R, -R, R * 2, R * 2));
        g.setColor(Art.alpha(Art.hex(0xffe2a0), 0.9));
        g.setStroke(new BasicStroke(2.2f));
        g.draw(new Ellipse2D.Double(-R - 2, -R - 2, R * 2 + 4, R * 2 + 4));
        disk(g, R, false);
        g.dispose();
        return img;
    }

    private static void disk(Graphics2D g, double R, boolean back) {
        Shape old = g.getClip();
        if (back) g.clip(new Rectangle2D.Double(-400, -300, 800, 300));
        else g.clip(new Rectangle2D.Double(-400, 0, 800, 300));
        for (int i = 0; i < 26; i++) {
            double rr = R * (1.25 + i * 0.12);
            double t = i / 26.0;
            Color c = Art.mix(Art.hex(0xfff0c0), Art.hex(0xff5a1a), t);
            g.setColor(Art.alpha(c, (back ? 0.35 : 0.6) * (1 - t * 0.8)));
            g.setStroke(new BasicStroke(3.2f - (float) (t * 2)));
            g.draw(new Ellipse2D.Double(-rr, -rr * 0.22, rr * 2, rr * 0.44));
        }
        // the lensed arc over the top
        if (back) {
            g.setClip(old);
            g.setColor(Art.alpha(Art.hex(0xffd27a), 0.55));
            g.setStroke(new BasicStroke(3f));
            g.draw(new Arc2D.Double(-R * 1.5, -R * 1.5, R * 3, R * 3, 10, 160, Arc2D.OPEN));
        }
        g.setClip(old);
    }
}
