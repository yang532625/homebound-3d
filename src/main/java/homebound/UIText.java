package homebound;

import java.awt.*;
import java.awt.font.FontRenderContext;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Glyph-run cache for the UI overlay. Every string is rasterised once (at the overlay's device scale, with its glow
 * baked in) and then blitted, so a frame of menus or HUD costs a few image copies instead of dozens of tracked
 * TextLayouts. Colour alpha is applied at blit time, so pulsing text never re-rasterises.
 * <p>
 * Used through {@link Art#text}, {@link Art#glowText} and {@link Art#width}; drawing code does not change.
 */
public final class UIText {
    private UIText() { }

    /** Device pixels per logical pixel of the canvas being painted (set by the overlay before each paint). */
    private static double base = 1;

    public static void setBaseScale(double s) {
        if (Math.abs(s - base) > 1e-6) { base = s; CACHE.clear(); WIDTH.clear(); }
    }

    public static double baseScale() { return base; }

    private record Key(String s, Font f, int fill, int glow, float spread) { }

    private static final class Run {
        BufferedImage img;
        int ox, oy; // image top-left relative to the text origin (left end of the baseline), device px
    }

    private static final int MAX = 1600;
    private static final LinkedHashMap<Key, Run> CACHE = new LinkedHashMap<>(512, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Key, Run> e) { return size() > MAX; }
    };
    private static final Map<Font, HashMap<String, Double>> WIDTH = new HashMap<>();
    private static final FontRenderContext[] FRC = new FontRenderContext[1];

    private static FontRenderContext frc() {
        FontRenderContext f = FRC[0];
        if (f == null || f.getTransform().getScaleX() != base) {
            f = new FontRenderContext(AffineTransform.getScaleInstance(base, base), true, false);
            FRC[0] = f;
        }
        return f;
    }

    /** Logical advance width of s in font f (cached). */
    public static double width(Font f, String s) {
        if (s.isEmpty()) return 0;
        HashMap<String, Double> m = WIDTH.computeIfAbsent(f, k -> new HashMap<>());
        Double w = m.get(s);
        if (w == null) {
            if (m.size() > 4000) m.clear();
            w = f.getStringBounds(s, frc()).getWidth();
            m.put(s, w);
        }
        return w;
    }

    private static Run build(Key k) {
        Run r = new Run();
        Font f = k.f;
        double pad = k.spread + 3;
        TextLayout tl = new TextLayout(k.s, f, frc());
        Rectangle2D b = tl.getBounds();
        double lx = b.getX() - pad, ly = b.getY() - pad, lw = b.getWidth() + pad * 2, lh = b.getHeight() + pad * 2;
        int x0 = (int) Math.floor(lx * base), y0 = (int) Math.floor(ly * base);
        int iw = (int) Math.ceil((lx + lw) * base) - x0 + 1, ih = (int) Math.ceil((ly + lh) * base) - y0 + 1;
        BufferedImage img = new BufferedImage(Math.max(1, iw), Math.max(1, ih), BufferedImage.TYPE_INT_ARGB_PRE);
        Graphics2D g = img.createGraphics();
        Art.hints(g);
        g.translate(-x0, -y0);
        g.scale(base, base);
        g.setFont(f);
        if (k.glow != 0) {
            g.setColor(new Color(k.glow, true));
            for (int ring = 3; ring >= 1; ring--) {
                double rr = k.spread * ring / 3.0;
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.11f));
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4;
                    g.drawString(k.s, (float) (Math.cos(a) * rr), (float) (Math.sin(a) * rr));
                }
            }
            g.setComposite(AlphaComposite.SrcOver);
        }
        g.setColor(new Color(k.fill, true));
        g.drawString(k.s, 0f, 0f);
        g.dispose();
        r.img = img;
        r.ox = x0;
        r.oy = y0;
        return r;
    }

    private static Run run(String s, Font f, int fill, int glow, float spread) {
        Key k = new Key(s, f, fill, glow, spread);
        Run r = CACHE.get(k);
        if (r == null) { r = build(k); CACHE.put(k, r); }
        return r;
    }

    /**
     * Draws s with its left baseline at (x, y) in the current user space. Falls back to plain drawString for
     * non-colour paints or rotated transforms.
     */
    public static void draw(Graphics2D g, String s, double x, double y, Color fill, Color glow, double spread) {
        if (s == null || s.isEmpty()) return;
        AffineTransform tx = g.getTransform();
        if (tx.getShearX() != 0 || tx.getShearY() != 0 || tx.getScaleX() <= 0 || Math.abs(tx.getScaleX() - tx.getScaleY()) > 1e-4) {
            fallback(g, s, x, y, fill, glow, spread);
            return;
        }
        int fa = fill.getAlpha();
        if (fa == 0) return;
        Composite oc = g.getComposite();
        float ca = oc instanceof AlphaComposite ac && ac.getRule() == AlphaComposite.SRC_OVER ? ac.getAlpha() : 1f;
        float a = ca * fa / 255f;
        if (a <= 0.004f) return;
        int fillOpaque = fill.getRGB() | 0xFF000000;
        int gl = glow == null ? 0 : glow.getRGB() | 0xFF000000;
        Run r = run(s, g.getFont(), fillOpaque, gl, glow == null ? 0f : (float) spread);
        double sx = tx.getScaleX();
        double dx = sx * x + tx.getTranslateX(), dy = sx * y + tx.getTranslateY();
        if (a != ca) g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, a));
        g.setTransform(IDENT);
        if (Math.abs(sx - base) < 1e-3) {
            g.drawImage(r.img, (int) Math.round(dx + r.ox), (int) Math.round(dy + r.oy), null);
        } else {
            double k = sx / base;
            g.drawImage(r.img, (int) Math.round(dx + r.ox * k), (int) Math.round(dy + r.oy * k),
                    (int) Math.round(r.img.getWidth() * k), (int) Math.round(r.img.getHeight() * k), null);
        }
        g.setTransform(tx);
        if (a != ca) g.setComposite(oc);
    }

    private static final AffineTransform IDENT = new AffineTransform();

    private static void fallback(Graphics2D g, String s, double x, double y, Color fill, Color glow, double spread) {
        Composite oc = g.getComposite();
        if (glow != null) {
            float base = oc instanceof AlphaComposite ? ((AlphaComposite) oc).getAlpha() : 1f;
            g.setColor(glow);
            for (int ring = 3; ring >= 1; ring--) {
                double rr = spread * ring / 3.0;
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.11f * base));
                for (int k = 0; k < 8; k++) {
                    double a = k * Math.PI / 4;
                    g.drawString(s, (float) (x + Math.cos(a) * rr), (float) (y + Math.sin(a) * rr));
                }
            }
            g.setComposite(oc);
        }
        g.setColor(fill);
        g.drawString(s, (float) x, (float) y);
    }
}
