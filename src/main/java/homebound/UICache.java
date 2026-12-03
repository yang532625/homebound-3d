package homebound;

import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Retained UI layers: a panel, logo or list that only changes when its key changes is painted once into an image
 * at the overlay's device scale and blitted afterwards (an integer-aligned copy, Java2D's fastest path).
 * Keys must capture everything the painter depends on.
 */
public final class UICache {
    private UICache() { }

    /** A baked layer: image plus where its top-left sits relative to the logical origin it was painted from. */
    public static final class Layer {
        public BufferedImage img;
        int ox, oy;
        double scale;
        public double lw, lh;
    }

    private static final long BUDGET = 96L << 20; // bytes of cached pixels
    private static long bytes;
    private static final LinkedHashMap<Object, Layer> CACHE = new LinkedHashMap<>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Object, Layer> e) {
            if (bytes > BUDGET && size() > 1) { bytes -= UICache.size(e.getValue()); return true; }
            return false;
        }
    };

    private static long size(Layer l) { return (long) l.img.getWidth() * l.img.getHeight() * 4; }

    /**
     * The layer for key, painting it if missing. painter draws in logical units with (0,0) at the layer's origin;
     * the layer covers [-pad, w + pad] x [-pad, h + pad].
     */
    public static Layer get(Object key, double w, double h, double pad, Consumer<Graphics2D> painter) {
        double s = UIText.baseScale();
        Layer l = CACHE.get(key);
        if (l != null && l.scale == s) return l;
        if (l != null) { CACHE.remove(key); bytes -= size(l); }
        l = new Layer();
        l.scale = s;
        l.lw = w; l.lh = h;
        int x0 = (int) Math.floor(-pad * s), y0 = (int) Math.floor(-pad * s);
        int iw = (int) Math.ceil((w + pad) * s) - x0, ih = (int) Math.ceil((h + pad) * s) - y0;
        l.img = new BufferedImage(Math.max(1, iw), Math.max(1, ih), BufferedImage.TYPE_INT_ARGB_PRE);
        l.ox = x0; l.oy = y0;
        Graphics2D g = l.img.createGraphics();
        Art.hints(g);
        g.translate(-x0, -y0);
        g.scale(s, s);
        painter.accept(g);
        g.dispose();
        bytes += size(l);
        CACHE.put(key, l);
        return l;
    }

    /** Paints (or reuses) the layer for key and draws it at logical (x, y) with the current composite. */
    public static void blit(Graphics2D g, Object key, double x, double y, double w, double h, double pad, Consumer<Graphics2D> painter) {
        draw(g, get(key, w, h, pad, painter), x, y);
    }

    private static final AffineTransform IDENT = new AffineTransform();

    /**
     * Shows the layer as a GPU quad (uploaded once) under the Java2D layer, at logical (x, y) in the current user
     * space and with the current composite alpha; falls back to a blit when there is no GPU front end or the
     * transform is rotated. Use it for big static panels that nothing else in the Java2D layer sits under.
     */
    public static void drawGpu(Graphics2D g, Layer l, double x, double y) {
        AffineTransform tx = g.getTransform();
        Composite oc = g.getComposite();
        if (UIFx.enabled && tx.getShearX() == 0 && tx.getShearY() == 0 && Math.abs(tx.getScaleX() - tx.getScaleY()) < 1e-4
                && oc instanceof AlphaComposite ac && ac.getRule() == AlphaComposite.SRC_OVER) {
            double sx = tx.getScaleX(), base = UIText.baseScale();
            double k = sx / l.scale;
            double dx = sx * x + tx.getTranslateX() + l.ox * k, dy = sx * y + tx.getTranslateY() + l.oy * k;
            if (UIFx.sprite(l.img, (dx - UIFx.devOx) / base, (dy - UIFx.devOy) / base, l.img.getWidth() * k / base, l.img.getHeight() * k / base, ac.getAlpha())) return;
        }
        draw(g, l, x, y);
    }

    public static void blitGpu(Graphics2D g, Object key, double x, double y, double w, double h, double pad, Consumer<Graphics2D> painter) {
        drawGpu(g, get(key, w, h, pad, painter), x, y);
    }

    public static void draw(Graphics2D g, Layer l, double x, double y) {
        drawPart(g, l, x, y, 0, 1);
    }

    /** Draws the horizontal slice [f0, f1] (fractions of the image width) of the layer, for wipes. */
    public static void drawPart(Graphics2D g, Layer l, double x, double y, double f0, double f1) {
        AffineTransform tx = g.getTransform();
        if (tx.getShearX() != 0 || tx.getShearY() != 0 || Math.abs(tx.getScaleX() - tx.getScaleY()) > 1e-4) {
            // rare: rotated or skewed context, draw through the transform
            g.translate(x, y);
            g.scale(1 / l.scale, 1 / l.scale);
            g.drawImage(l.img, l.ox, l.oy, null);
            g.setTransform(tx);
            return;
        }
        double sx = tx.getScaleX();
        double k = sx / l.scale;
        double dx = sx * x + tx.getTranslateX() + l.ox * k, dy = sx * y + tx.getTranslateY() + l.oy * k;
        int iw = l.img.getWidth(), ih = l.img.getHeight();
        int s0 = (int) Math.round(Art.clamp(f0, 0, 1) * iw), s1 = (int) Math.round(Art.clamp(f1, 0, 1) * iw);
        if (s1 <= s0) return;
        g.setTransform(IDENT);
        if (Math.abs(k - 1) < 1e-3 && s0 == 0 && s1 == iw) {
            g.drawImage(l.img, (int) Math.round(dx), (int) Math.round(dy), null);
        } else {
            int x0 = (int) Math.round(dx + s0 * k), x1 = (int) Math.round(dx + s1 * k);
            int y0 = (int) Math.round(dy), y1 = (int) Math.round(dy + ih * k);
            g.drawImage(l.img, x0, y0, x1, y1, s0, 0, s1, ih, null);
        }
        g.setTransform(tx);
    }

    /** Draws the part of the layer between logical layer x-coordinates lx0 and lx1 (wipes, sheens). */
    public static void drawSpan(Graphics2D g, Layer l, double x, double y, double lx0, double lx1) {
        double iw = l.img.getWidth();
        drawPart(g, l, x, y, (lx0 * l.scale - l.ox) / iw, (lx1 * l.scale - l.ox) / iw);
    }
}
