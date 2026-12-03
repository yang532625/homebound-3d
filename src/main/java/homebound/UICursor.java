package homebound;

import java.awt.*;
import java.awt.geom.*;

/** Cursor artwork, drawn about the hotspot at the origin (logical px). The GPU front end bakes it once per colour. */
public final class UICursor {
    private UICursor() { }

    /** Reticle radius at rest (logical px); the GPU sprite is scaled for recoil. */
    public static final double R = 11;
    /** Half size of the box the cursor sprites are baked into (logical px). */
    public static final double BOX = 24;

    public static void arrow(Graphics2D g) {
        Path2D p = new Path2D.Double();
        p.moveTo(0, 0); p.lineTo(13, 10); p.lineTo(6, 11); p.lineTo(2, 17); p.closePath();
        g.setColor(Art.alpha(Color.BLACK, 0.6));
        g.setStroke(new BasicStroke(2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(p);
        g.setColor(Color.WHITE);
        g.fill(p);
    }

    /** The two rotating arcs of the aiming reticle. */
    public static void arcs(Graphics2D g, Color c) {
        double r = R;
        g.setColor(Art.alpha(Color.BLACK, 0.5));
        g.setStroke(new BasicStroke(3.5f));
        g.draw(new Arc2D.Double(-r, -r, r * 2, r * 2, 20, 50, Arc2D.OPEN));
        g.draw(new Arc2D.Double(-r, -r, r * 2, r * 2, 200, 50, Arc2D.OPEN));
        g.setColor(c);
        g.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Arc2D.Double(-r, -r, r * 2, r * 2, 20, 50, Arc2D.OPEN));
        g.draw(new Arc2D.Double(-r, -r, r * 2, r * 2, 200, 50, Arc2D.OPEN));
    }

    /** The fixed ticks and centre dot of the aiming reticle. */
    public static void ticks(Graphics2D g, Color c) {
        double r = R;
        g.setStroke(new BasicStroke(3.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(Art.alpha(Color.BLACK, 0.45));
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < 4; i++) {
                double a = i * Math.PI / 2;
                g.draw(new Line2D.Double(Math.cos(a) * (r - 4), Math.sin(a) * (r - 4), Math.cos(a) * (r + 5), Math.sin(a) * (r + 5)));
            }
            g.fill(new Ellipse2D.Double(-1.6, -1.6, 3.2, 3.2));
            g.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(c);
        }
    }
}
