package homebound;

import java.awt.*;
import java.awt.font.TextAttribute;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Shared drawing helpers, palette, fonts and math utilities. */
public final class Art {
    public static final int W = 1280, H = 720;
    public static final Random RNG = new Random();

    public static final Color CYAN = hex(0x36E2FF), VIOLET = hex(0xD65CFF), GOLD = hex(0xFFC94A),
            RED = hex(0xFF3D5A), GREEN = hex(0x5CFF9D), PINK = hex(0xFF4FA3), ORANGE = hex(0xFF8A2A),
            INK = hex(0x05060C), PAPER = hex(0xEAF2FF), MUTED = hex(0xA7B0D4);

    private static final Map<Integer, BufferedImage> GLOW = new ConcurrentHashMap<>();
    private static final Map<String, Font> FONTS = new ConcurrentHashMap<>();
    private static String family;

    private Art() {}

    public static Color hex(int rgb) { return new Color(rgb); }

    public static String family() {
        if (family == null) {
            String found = "SansSerif";
            try {
                Set<String> avail = new HashSet<>(Arrays.asList(
                        GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
                for (String p : new String[]{"Bahnschrift", "Segoe UI", "Helvetica Neue", "Arial"}) {
                    if (avail.contains(p)) { found = p; break; }
                }
            } catch (Throwable ignored) { }
            family = found;
        }
        return family;
    }

    public static Font font(int style, float size) { return font(style, size, 0f); }

    public static Font font(int style, float size, float tracking) {
        // quantise so animated sizes/tracking reuse a bounded set of cached fonts
        size = Math.round(size * 2) / 2f;
        tracking = Math.round(tracking * 50) / 50f;
        final float fs = size, ft = tracking;
        String key = style + ":" + size + ":" + tracking;
        return FONTS.computeIfAbsent(key, k -> {
            Font f = new Font(family(), style, Math.max(1, Math.round(fs))).deriveFont(fs);
            if (ft != 0f) {
                Map<TextAttribute, Object> attrs = new HashMap<>();
                attrs.put(TextAttribute.TRACKING, ft);
                f = f.deriveFont(attrs);
            }
            return f;
        });
    }

    // ------------------------------------------------------------------ glow sprites
    public static BufferedImage glow(Color c) {
        int key = c.getRGB() | 0xFF000000;
        return GLOW.computeIfAbsent(key, k -> {
            int s = 64;
            BufferedImage img = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
            int r = c.getRed(), gg = c.getGreen(), b = c.getBlue();
            for (int y = 0; y < s; y++) {
                for (int x = 0; x < s; x++) {
                    double dx = (x + 0.5 - s / 2.0) / (s / 2.0), dy = (y + 0.5 - s / 2.0) / (s / 2.0);
                    double d = Math.sqrt(dx * dx + dy * dy);
                    if (d >= 1) continue;
                    double a = Math.pow(1 - d, 2.2);
                    img.setRGB(x, y, ((int) (a * 255) << 24) | (r << 16) | (gg << 8) | b);
                }
            }
            return img;
        });
    }

    public static void glow(Graphics2D g, double x, double y, double radius, Color c, double alpha) {
        if (alpha <= 0.01 || radius <= 0.5) return;
        Composite old = g.getComposite();
        float base = old instanceof AlphaComposite ac && ac.getRule() == AlphaComposite.SRC_OVER ? ac.getAlpha() : 1f;
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) Math.min(1, alpha * base)));
        java.awt.geom.AffineTransform tx = g.getTransform();
        if (tx.getShearX() == 0 && tx.getShearY() == 0 && tx.getScaleX() == tx.getScaleY() && tx.getScaleX() > 0) {
            // device-resolution sprite per colour and size: an unscaled blit instead of a bilinear resample
            double s = tx.getScaleX();
            int d = (int) Math.max(2, Math.round(radius * 2 * s));
            BufferedImage img = glowSprite(c, d);
            g.setTransform(IDENT);
            g.drawImage(img, (int) Math.round(tx.getTranslateX() + x * s - d / 2.0), (int) Math.round(tx.getTranslateY() + y * s - d / 2.0), null);
            g.setTransform(tx);
        } else {
            int d = (int) (radius * 2);
            g.drawImage(glow(c), (int) (x - radius), (int) (y - radius), d, d, null);
        }
        g.setComposite(old);
    }

    private static final java.awt.geom.AffineTransform IDENT = new java.awt.geom.AffineTransform();
    private static final LinkedHashMap<Long, BufferedImage> GLOW_SIZED = new LinkedHashMap<>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, BufferedImage> e) { return size() > 400; }
    };

    private static BufferedImage glowSprite(Color c, int d) {
        // sizes quantise to 4 px steps above 64 px so animated radii reuse a few sprites
        if (d > 64) d = (d + 3) / 4 * 4;
        long key = ((long) (c.getRGB() & 0xFFFFFF) << 20) | d;
        BufferedImage img = GLOW_SIZED.get(key);
        if (img == null) {
            img = new BufferedImage(d, d, BufferedImage.TYPE_INT_ARGB_PRE);
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(glow(c), 0, 0, d, d, null);
            g.dispose();
            GLOW_SIZED.put(key, img);
        }
        return img;
    }

    // ------------------------------------------------------------------ text
    public static double width(Graphics2D g, String s) {
        return UIText.width(g.getFont(), s);
    }

    /** align: -1 left, 0 center, 1 right. y is the baseline. Colour fills go through the glyph-run cache. */
    public static void text(Graphics2D g, String s, double x, double y, int align) {
        double w = align < 0 ? 0 : width(g, s);
        double dx = align < 0 ? 0 : align == 0 ? -w / 2 : -w;
        if (g.getPaint() instanceof Color c) UIText.draw(g, s, x + dx, y, c, null, 0);
        else g.drawString(s, (float) (x + dx), (float) y);
    }

    public static void glowText(Graphics2D g, String s, double x, double y, int align, Color fill, Color glow, double spread) {
        double w = align < 0 ? 0 : width(g, s);
        double dx = align < 0 ? 0 : align == 0 ? -w / 2 : -w;
        UIText.draw(g, s, x + dx, y, fill, glow, spread);
    }

    /** Multiplies every Art.alpha() call: lets a screen drawn with absolute alphas fade as a whole (UI layering). */
    public static double layerAlpha = 1;

    public static void alpha(Graphics2D g, double a) {
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) clamp(a * layerAlpha, 0, 1)));
    }

    // ------------------------------------------------------------------ colors & math
    public static Color alpha(Color c, double a) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), (int) clamp(a * 255, 0, 255));
    }

    public static Color mix(Color a, Color b, double t) {
        t = clamp(t, 0, 1);
        return new Color((int) lerp(a.getRed(), b.getRed(), t), (int) lerp(a.getGreen(), b.getGreen(), t),
                (int) lerp(a.getBlue(), b.getBlue(), t), (int) lerp(a.getAlpha(), b.getAlpha(), t));
    }

    public static double clamp(double v, double lo, double hi) { return v < lo ? lo : v > hi ? hi : v; }
    public static double lerp(double a, double b, double t) { return a + (b - a) * t; }
    public static double rand(double a, double b) { return a + RNG.nextDouble() * (b - a); }

    public static double approach(double v, double target, double step) {
        return v < target ? Math.min(target, v + step) : Math.max(target, v - step);
    }

    public static double wrapAngle(double a) {
        while (a > Math.PI) a -= Math.PI * 2;
        while (a < -Math.PI) a += Math.PI * 2;
        return a;
    }

    /** Smoothly rotates angle a toward b (rate ~ responsiveness per second). */
    public static double angleApproach(double a, double b, double rate) {
        double d = wrapAngle(b - a);
        return a + d * Math.min(1, rate);
    }

    public static double easeOutCubic(double t) { t = clamp(t, 0, 1); return 1 - Math.pow(1 - t, 3); }
    public static double easeInOut(double t) { t = clamp(t, 0, 1); return t * t * (3 - 2 * t); }
    public static double easeOutBack(double t) {
        t = clamp(t, 0, 1);
        double c1 = 1.70158, c3 = c1 + 1;
        return 1 + c3 * Math.pow(t - 1, 3) + c1 * Math.pow(t - 1, 2);
    }

    public static void hints(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
    }

    public static BufferedImage image(int w, int h) {
        return new BufferedImage(Math.max(1, w), Math.max(1, h), BufferedImage.TYPE_INT_ARGB);
    }
}
