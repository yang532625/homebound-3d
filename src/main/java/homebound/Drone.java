package homebound;

import java.awt.*;
import java.awt.geom.*;

/** Fast kamikaze that swarms the player. */
public final class Drone extends Enemy {
    private static final Path2D BODY = new Path2D.Double();
    static {
        BODY.moveTo(15, 0); BODY.lineTo(2, -9); BODY.lineTo(-11, -7); BODY.lineTo(-6, 0);
        BODY.lineTo(-11, 7); BODY.lineTo(2, 9); BODY.closePath();
    }
    private final double speed, wobble;

    public Drone(double x, double y, double hpMul, double spdMul) {
        super(x, y, spdMul);
        r = 13;
        maxHp = hp = 3 * hpMul;
        contactDamage = 18;
        score = 150;
        speed = 250 * spdMul;
        wobble = Art.rand(0, 10);
        shards = 3;
        powerDrop = 0.04;
    }

    /** Read-only view for the GPU renderer (G3Actors). */
    public double wobble() { return wobble; }

    @Override
    protected Color mainColor() { return Art.RED; }

    @Override
    protected Color hotColor() { return Art.hex(0xffc2c8); }

    @Override
    public void update(World w, double dt) {
        t += dt;
        if (flash > 0) flash -= dt;
        Ship s = w.ship;
        double tx = s.dead ? Art.W / 2.0 : s.x, ty = s.dead ? Art.H / 2.0 : s.y;
        double dx = tx - x, dy = ty - y, d = Math.max(1, Math.hypot(dx, dy));
        double px = -dy / d, py = dx / d;
        double wob = Math.sin(t * 3.2 + wobble) * 90;
        double dvx = dx / d * speed + px * wob, dvy = dy / d * speed + py * wob;
        double k = Math.min(1, 2.6 * dt);
        vx += (dvx - vx) * k;
        vy += (dvy - vy) * k;
        separate(w, dt);
        x += vx * dt;
        y += vy * dt;
        facing = Math.atan2(vy, vx);
        keepInside(14);
        if (Art.RNG.nextDouble() < 0.35) {
            w.fx.add(Particles.DOT, x - Math.cos(facing) * 10, y - Math.sin(facing) * 10, 0, 0, 0.2, 2, Art.RED, 0);
        }
    }

    @Override
    public void draw(Graphics2D g, World w) {
        double pulse = 0.7 + 0.3 * Math.sin(t * 10 + wobble);
        Art.glow(g, x, y, 24, Art.RED, 0.2);
        Sprites.Set set = Assets.drone;
        if (set != null && set.draw(g, x, y, facing, 1, 0.3 + 0.7 * pulse, flash > 0 ? flash / 0.09 * 0.85 : 0)) {
            double ex = x + Math.cos(facing) * 7.5, ey = y + Math.sin(facing) * 7.5;
            Art.glow(g, ex, ey, 7 + 5 * pulse, Art.RED, 0.55 + 0.3 * pulse);
            return;
        }
        drawBody(g, facing, () -> {
            g.setPaint(new GradientPaint(0, -9, Art.hex(0x7a1428), 0, 9, Art.hex(0x22050c)));
            g.fill(BODY);
            g.setColor(Art.hex(0xff5a6e));
            g.setStroke(new BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(BODY);
            g.setColor(Art.hex(0x16030a));
            g.fill(new Ellipse2D.Double(1, -4, 8, 8));
            Art.glow(g, 5, 0, 12 * pulse, Art.RED, 0.9);
            g.setColor(Art.hex(0xffd0d6));
            g.fill(new Ellipse2D.Double(3.2, -1.8, 3.6, 3.6));
        }, () -> g.fill(BODY));
    }
}
