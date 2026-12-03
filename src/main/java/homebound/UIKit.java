package homebound;

import java.awt.*;
import java.awt.geom.*;

/**
 * HALCYON-OS, the UI's component kit: one visual language for every screen.
 * <ul>
 *   <li><b>Glass:</b> deep ink panels (never pure black) with a faint top highlight and corner brackets instead of
 *   full borders, so panels read as holographic projections over the scene.</li>
 *   <li><b>Type:</b> letter-spaced caps for labels (eyebrows), heavy caps for headlines, sentence case for prose.</li>
 *   <li><b>Accent:</b> one colour per element (the palette of ART_DIRECTION.md); focus is always white.</li>
 *   <li><b>Motion:</b> easeOutCubic entrances with staggers, springs for selections, nothing linear.</li>
 * </ul>
 */
public final class UIKit {
    private UIKit() { }

    public static final Color GLASS = Art.hex(0x080C1E), GLASS_HI = Art.hex(0x121A3A), LINE = Art.hex(0xA7B0D4);

    // ------------------------------------------------------------------ type
    public static Font eyebrowFont() { return Art.font(Font.BOLD, 11.5f, 0.42f); }

    public static Font labelFont() { return Art.font(Font.BOLD, 11f, 0.3f); }

    /** Letter-spaced caps label. */
    public static void eyebrow(Graphics2D g, String s, double x, double y, int align, Color c) {
        g.setFont(eyebrowFont());
        g.setColor(c);
        Art.text(g, s, x, y, align);
    }

    /** Eyebrow with a short leading rule: "—— TEXT". Returns the x after the text. */
    public static double ruledEyebrow(Graphics2D g, String s, double x, double y, Color c, double a) {
        g.setColor(Art.alpha(c, a));
        g.fill(new Rectangle2D.Double(x, y - 4.5, 26, 1.5));
        g.setFont(eyebrowFont());
        Art.text(g, s, x + 38, y, -1);
        return x + 38 + Art.width(g, s);
    }

    // ------------------------------------------------------------------ surfaces
    /** Soft full-screen dim under the overlay (GPU when available). */
    public static void dim(Graphics2D g, Color c, double a) {
        if (a <= 0.003) return;
        if (UIFx.enabled) { UIFx.dim(c, a); return; }
        Composite oc = g.getComposite();
        Art.alpha(g, a);
        g.setColor(c);
        g.fillRect(0, 0, Art.W, Art.H);
        g.setComposite(oc);
    }

    public static void hgrad(Graphics2D g, double x, double y, double w, double h, Color c0, double a0, Color c1, double a1) {
        if (UIFx.enabled) { UIFx.hgrad(UIFx.UNDER, x, y, w, h, c0, a0, c1, a1); return; }
        g.setPaint(new GradientPaint((float) x, 0, Art.alpha(c0, a0), (float) (x + w), 0, Art.alpha(c1, a1)));
        g.fill(new Rectangle2D.Double(x, y, w, h));
    }

    public static void vgrad(Graphics2D g, double x, double y, double w, double h, Color c0, double a0, Color c1, double a1) {
        if (UIFx.enabled) { UIFx.vgrad(UIFx.UNDER, x, y, w, h, c0, a0, c1, a1); return; }
        g.setPaint(new GradientPaint(0, (float) y, Art.alpha(c0, a0), 0, (float) (y + h), Art.alpha(c1, a1)));
        g.fill(new Rectangle2D.Double(x, y, w, h));
    }

    /**
     * Glass panel: translucent ink body, a light catch along the top edge, a hairline frame and corner brackets.
     * Draw it inside a cached layer when its content is static.
     */
    public static void glass(Graphics2D g, double x, double y, double w, double h, Color accent, double a) {
        Composite oc = g.getComposite();
        Shape body = new RoundRectangle2D.Double(x, y, w, h, 10, 10);
        g.setPaint(new GradientPaint(0, (float) y, Art.alpha(GLASS_HI, 0.86 * a), 0, (float) (y + h), Art.alpha(GLASS, 0.9 * a)));
        g.fill(body);
        g.setPaint(new GradientPaint((float) x, 0, Art.alpha(Color.WHITE, 0), (float) (x + w * 0.5), 0, Art.alpha(Color.WHITE, 0.16 * a), true));
        g.fill(new Rectangle2D.Double(x + 8, y, w - 16, 1));
        g.setColor(Art.alpha(LINE, 0.13 * a));
        g.setStroke(new BasicStroke(1f));
        g.draw(body);
        if (accent != null) brackets(g, x, y, w, h, 12, Art.alpha(accent, 0.75 * a), 1.4f);
        g.setComposite(oc);
    }

    /** Corner brackets: four L-shaped ticks of length len at the corners of the rectangle. */
    public static void brackets(Graphics2D g, double x, double y, double w, double h, double len, Color c, float stroke) {
        g.setColor(c);
        g.setStroke(new BasicStroke(stroke, BasicStroke.CAP_SQUARE, BasicStroke.JOIN_MITER));
        Path2D p = new Path2D.Double();
        p.moveTo(x, y + len); p.lineTo(x, y); p.lineTo(x + len, y);
        p.moveTo(x + w - len, y); p.lineTo(x + w, y); p.lineTo(x + w, y + len);
        p.moveTo(x + w, y + h - len); p.lineTo(x + w, y + h); p.lineTo(x + w - len, y + h);
        p.moveTo(x + len, y + h); p.lineTo(x, y + h); p.lineTo(x, y + h - len);
        g.draw(p);
    }

    /** A hairline that fades out toward its right end. */
    public static void hairline(Graphics2D g, double x, double y, double w, Color c, double a) {
        g.setPaint(new GradientPaint((float) x, 0, Art.alpha(c, a), (float) (x + w), 0, Art.alpha(c, 0)));
        g.fill(new Rectangle2D.Double(x, y, w, 1));
    }

    /** A hairline that fades out at both ends. */
    public static void hairline2(Graphics2D g, double x, double y, double w, Color c, double a) {
        g.setPaint(new GradientPaint((float) x, 0, Art.alpha(c, 0), (float) (x + w / 2), 0, Art.alpha(c, a), true));
        g.fill(new Rectangle2D.Double(x, y, w, 1));
    }

    /** A key cap: small rounded key with its legend. Returns its width. */
    public static double keycap(Graphics2D g, String k, double x, double baseline, Color accent) {
        g.setFont(Art.font(Font.BOLD, 11.5f, 0.12f));
        double w = Math.max(26, Art.width(g, k) + 16);
        RoundRectangle2D r = new RoundRectangle2D.Double(x, baseline - 16, w, 22, 6, 6);
        g.setColor(Art.alpha(Color.WHITE, 0.06));
        g.fill(r);
        g.setColor(Art.alpha(accent, 0.45));
        g.setStroke(new BasicStroke(1f));
        g.draw(r);
        g.setColor(Art.alpha(Color.WHITE, 0.92));
        Art.text(g, k, x + w / 2, baseline - 1, 0);
        return w;
    }

    /** Label left, value right, hairline under: result screens and data sheets. */
    public static void statRow(Graphics2D g, String label, String value, double x, double w, double y, double a, Color valueColor) {
        if (a <= 0.01) return;
        Composite oc = g.getComposite();
        Art.alpha(g, a);
        g.setFont(labelFont());
        g.setColor(Art.MUTED);
        Art.text(g, label, x, y, -1);
        g.setFont(Art.font(Font.BOLD, 19f, 0.04f));
        g.setColor(valueColor);
        Art.text(g, value, x + w, y + 1, 1);
        g.setColor(Art.alpha(LINE, 0.12));
        g.fill(new Rectangle2D.Double(x, y + 13, w, 1));
        g.setComposite(oc);
    }

    /** Eased 0..1 for an element that starts at delay and takes dur seconds. */
    public static double in(double t, double delay, double dur) {
        return Art.easeOutCubic((t - delay) / dur);
    }
}
