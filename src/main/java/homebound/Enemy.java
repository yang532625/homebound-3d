package homebound;

import java.awt.*;
import java.awt.geom.AffineTransform;

/** Shared behaviour for hostile ships. */
public abstract class Enemy extends Target {
    protected double t;
    protected double facing;
    protected boolean entered;
    private double outsideT;
    protected final double spdMul;
    protected double powerDrop = 0.05, repairDrop = 0.02;
    protected int shards = 3;

    protected Enemy(double x, double y, double spdMul) {
        this.x = x; this.y = y; this.spdMul = spdMul;
    }

    protected abstract Color mainColor();

    protected Color hotColor() { return Color.WHITE; }

    /** Keeps the ship on-screen once it has flown in. */
    protected void keepInside(double margin) {
        double fx0 = Field.x0(), fx1 = Field.x1(), fy0 = Field.y0(), fy1 = Field.y1();
        if (!entered) {
            if (x > fx0 + margin && x < fx1 - margin && y > fy0 + margin && y < fy1 - margin) { entered = true; return; }
            // safety net: nothing may loiter off-screen and stall a wave; drift in after 2.5 s
            outsideT += 1 / 120.0;
            if (outsideT > 2.5) {
                x += (Art.W / 2.0 - x) * 0.012;
                y += (Art.H / 2.0 - y) * 0.012;
            }
            return;
        }
        if (x < fx0 + margin) { x = fx0 + margin; vx = Math.abs(vx); }
        if (x > fx1 - margin) { x = fx1 - margin; vx = -Math.abs(vx); }
        if (y < fy0 + margin) { y = fy0 + margin; vy = Math.abs(vy); }
        if (y > fy1 - margin) { y = fy1 - margin; vy = -Math.abs(vy); }
    }

    /** Pushes away from nearby allies so swarms don't stack into one blob. */
    protected void separate(World w, double dt) {
        for (Enemy o : w.foes) {
            if (o == this || o.dead) continue;
            double dx = x - o.x, dy = y - o.y, d2 = dx * dx + dy * dy, min = (r + o.r) * 1.4;
            if (d2 < min * min && d2 > 0.01) {
                double d = Math.sqrt(d2);
                vx += dx / d * 260 * dt;
                vy += dy / d * 260 * dt;
            }
        }
    }

    @Override
    protected void destroyed(World w) {
        w.fx.explosion(x, y, r / 22.0 + 0.3, mainColor(), hotColor());
        w.fx.burst(Particles.SHARD, x, y, 10, 80, 300, 0.4, 0.9, 2.4, mainColor(), 1.8);
        w.shake(5 + r * 0.2);
        w.sfx("boom_mid", 0.7, 0.03);
        w.addScore(score, x, y);
        w.stats.enemies++;
        w.drops(x, y, powerDrop, repairDrop, shards);
    }

    /** Draws the body in local space (facing +x). Subclasses implement shape(). */
    protected void drawBody(Graphics2D g, double ang, Runnable shape, Runnable whiteShape) {
        AffineTransform at = g.getTransform();
        g.translate(x, y);
        g.rotate(ang);
        shape.run();
        if (flash > 0) {
            Composite oc = g.getComposite();
            Art.alpha(g, flash / 0.09 * 0.85);
            g.setColor(Color.WHITE);
            whiteShape.run();
            g.setComposite(oc);
        }
        g.setTransform(at);
    }
}
