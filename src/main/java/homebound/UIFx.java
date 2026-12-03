package homebound;

import java.awt.Color;

/**
 * GPU-side UI layers. Large, smooth UI surfaces (screen dims, scrims, the damage vignette, flashes, the
 * fade to black) cost a lot as Java2D fills at window resolution but nothing on the GPU, so screens queue them
 * here during render and the 3D front end draws them as quads, either under the Java2D overlay (so text and
 * the HUD stay crisp on top) or over it (the fade). Without a GPU front end the queue is simply ignored and
 * {@link #enabled} stays false, so callers draw the Java2D fallback instead.
 * <p>
 * All rectangles are logical 1280x720 coordinates.
 */
public final class UIFx {
    private UIFx() { }

    /** True when a GPU front end consumes the queue (set by homebound.gl.Overlay). */
    public static volatile boolean enabled;

    public static final int UNDER = 0, OVER = 1;
    public static final int FILL = 0, VGRAD = 1, HGRAD = 2, VIGNETTE = 3, ADD = 4, GLOW_ADD = 5, RADIAL = 6, SPRITE = 7;

    public static final int MAX = 48;
    public static final int[] kind = new int[MAX], layer = new int[MAX], c0 = new int[MAX], c1 = new int[MAX];
    public static final double[] x = new double[MAX], y = new double[MAX], w = new double[MAX], h = new double[MAX];
    /** SPRITE: the premultiplied image to show (uploaded once per image by the front end). */
    public static final java.awt.image.BufferedImage[] image = new java.awt.image.BufferedImage[MAX];
    public static int count;
    /** Device px of logical (0, 0) on the overlay canvas (the canvas spans the window; the play frame sits inside it). */
    public static double devOx, devOy;

    /**
     * Screen-transition counter: bump it when the UI changes screen, and the front end cross-fades the
     * previous overlay out over the new one.
     */
    public static int epoch;

    public static void begin() {
        java.util.Arrays.fill(image, 0, count, null);
        count = 0;
    }

    /**
     * A retained image as its own GPU quad (logical rect, alpha): large static panels cost nothing per frame.
     * It sits under the Java2D layer, in call order with the other UNDER surfaces. Returns false if not queued.
     */
    public static boolean sprite(java.awt.image.BufferedImage img, double rx, double ry, double rw, double rh, double a) {
        if (!enabled || count >= MAX) return false;
        if (a <= 0.003) return true;
        image[count] = img;
        int al = (int) Math.round(Art.clamp(a, 0, 1) * 255);
        add(SPRITE, UNDER, rx, ry, rw, rh, al << 24, al << 24);
        return true;
    }

    private static void add(int k, int l, double rx, double ry, double rw, double rh, int a, int b) {
        if (count >= MAX) return;
        kind[count] = k; layer[count] = l;
        x[count] = rx; y[count] = ry; w[count] = rw; h[count] = rh;
        c0[count] = a; c1[count] = b;
        count++;
    }

    private static int argb(Color c, double a) {
        int al = (int) Math.round(Art.clamp(a, 0, 1) * c.getAlpha());
        return (al << 24) | (c.getRGB() & 0xFFFFFF);
    }

    /** Solid fill, alpha-blended. */
    public static void fill(int l, double rx, double ry, double rw, double rh, Color c, double a) {
        if (a <= 0.003) return;
        int v = argb(c, a);
        add(FILL, l, rx, ry, rw, rh, v, v);
    }

    /** Full-screen dim under the overlay. */
    public static void dim(Color c, double a) { fill(UNDER, 0, 0, Art.W, Art.H, c, a); }

    /** Vertical gradient: top colour to bottom colour (alphas included). */
    public static void vgrad(int l, double rx, double ry, double rw, double rh, Color top, double at, Color bottom, double ab) {
        if (at <= 0.003 && ab <= 0.003) return;
        add(VGRAD, l, rx, ry, rw, rh, argb(top, at), argb(bottom, ab));
    }

    /** Horizontal gradient: left colour to right colour. */
    public static void hgrad(int l, double rx, double ry, double rw, double rh, Color left, double al, Color right, double ar) {
        if (al <= 0.003 && ar <= 0.003) return;
        add(HGRAD, l, rx, ry, rw, rh, argb(left, al), argb(right, ar));
    }

    /** Edge vignette in colour c (damage, low hull). */
    public static void vignette(Color c, double a) {
        if (a <= 0.003) return;
        int v = argb(c, a);
        add(VIGNETTE, UNDER, 0, 0, Art.W, Art.H, v, v);
    }

    /** Additive light over the 3D scene, under the HUD (flashes). */
    public static void add(Color c, double a) {
        if (a <= 0.003) return;
        int v = argb(c, a);
        add(ADD, UNDER, 0, 0, Art.W, Art.H, v, v);
    }

    /** Additive soft radial glow centred at (cx, cy) with radius r. */
    public static void glow(double cx, double cy, double r, Color c, double a) {
        if (a <= 0.003) return;
        int v = argb(c, a);
        add(GLOW_ADD, UNDER, cx - r, cy - r, r * 2, r * 2, v, v);
    }

    /** Alpha-blended soft radial shade centred at (cx, cy) with radius r (spotlight pools, soft shadows). */
    public static void radial(int l, double cx, double cy, double rx, double ry, Color c, double a) {
        if (a <= 0.003) return;
        int v = argb(c, a);
        add(RADIAL, l, cx - rx, cy - ry, rx * 2, ry * 2, v, v);
    }

    // ------------------------------------------------------------------ cursor (a GPU sprite: moving it never dirties the overlay)
    public static final int CURSOR_NONE = 0, CURSOR_ARROW = 1, CURSOR_RETICLE = 2;
    public static int cursorKind;
    public static double cursorX, cursorY, cursorRot, cursorScale = 1;
    public static int cursorColor;

    public static void cursor(int kind, double cx, double cy, double rot, double scale, Color c) {
        cursorKind = kind; cursorX = cx; cursorY = cy; cursorRot = rot; cursorScale = scale;
        cursorColor = c == null ? 0xFFFFFFFF : c.getRGB();
    }
}
