package homebound;

import java.awt.*;
import java.awt.geom.*;

/** Player shots, homing missiles and enemy orbs. */
public final class Bullet extends Entity {
    public boolean enemy, missile;
    public double dmg, life, size;
    public int pierce, bounce;
    public Color color;
    public Target lastHit;
    private double age;
    private final Ellipse2D.Double ell = new Ellipse2D.Double();

    public static Bullet player(double x, double y, double vx, double vy, double dmg, int pierce, int bounce,
                                Color c, double size) {
        Bullet b = new Bullet();
        b.x = x; b.y = y; b.vx = vx; b.vy = vy; b.dmg = dmg; b.pierce = pierce; b.bounce = bounce;
        b.color = c; b.size = size; b.r = size + 1; b.life = 1.6 * Field.reach(); // reaches the screen edges on any monitor
        return b;
    }

    public static Bullet missile(double x, double y, double vx, double vy, double dmg) {
        Bullet b = player(x, y, vx, vy, dmg, 0, 0, Art.CYAN, 3.5);
        b.missile = true;
        b.life = 3.0 * Field.reach();
        b.r = 6;
        return b;
    }

    public static Bullet enemy(double x, double y, double vx, double vy, Color c, double size) {
        Bullet b = new Bullet();
        b.enemy = true;
        b.x = x; b.y = y; b.vx = vx; b.vy = vy; b.color = c; b.size = size; b.r = size; b.life = 9;
        return b;
    }

    /** Read-only view for the GPU renderer (G3Actors). */
    public double age() { return age; }

    @Override
    public void update(World w, double dt) {
        age += dt;
        life -= dt;
        if (life <= 0) { dead = true; return; }
        if (missile) {
            Target t = w.nearestHostile(x, y, 700 * Math.sqrt(Field.reach()));
            double sp = Math.min(760, Math.hypot(vx, vy) + 900 * dt);
            double cur = Math.atan2(vy, vx);
            if (t != null) {
                double want = Math.atan2(t.y - y, t.x - x);
                double d = Art.wrapAngle(want - cur);
                cur += Art.clamp(d, -6 * dt, 6 * dt);
            }
            vx = Math.cos(cur) * sp;
            vy = Math.sin(cur) * sp;
            if (Art.RNG.nextDouble() < 0.7) {
                w.fx.add(Particles.SMOKE, x - vx * 0.02, y - vy * 0.02, Art.rand(-15, 15), Art.rand(-15, 15), 0.5, 4, Art.hex(0x6a6070), 2);
                w.fx.add(Particles.DOT, x - vx * 0.015, y - vy * 0.015, 0, 0, 0.12, 2.6, Art.GOLD, 0);
            }
        }
        x += vx * dt;
        y += vy * dt;
        double m = enemy ? 30 : 4;
        boolean outX = x < Field.x0() - m || x > Field.x1() + m, outY = y < Field.y0() - m || y > Field.y1() + m;
        if (outX || outY) {
            if (!enemy && bounce > 0) {
                bounce--;
                if (outX) { vx = -vx; x = Art.clamp(x, Field.x0(), Field.x1()); }
                if (outY) { vy = -vy; y = Art.clamp(y, Field.y0(), Field.y1()); }
                w.fx.burst(Particles.SPARK, x, y, 4, 60, 180, 0.15, 0.3, 1.4, color, 4);
                lastHit = null;
            } else {
                dead = true;
            }
        }
    }

    @Override
    public void draw(Graphics2D g, World w) {
        if (enemy) {
            // plasma orb: white-hot core, saturated rim, soft bloom (baked; 4 pulse phases)
            int ph = ((int) (age * 12)) & 3;
            java.awt.image.BufferedImage img = Fx.orb(color, (int) Math.round(size), ph);
            int h = img.getWidth() / 2;
            Sprites.blit(g, img, x - h, y - h);
        } else if (missile) {
            double a = Math.atan2(vy, vx);
            Art.glow(g, x - Math.cos(a) * 7, y - Math.sin(a) * 7, 11, Art.CYAN, 0.75);
            Art.glow(g, x - Math.cos(a) * 7, y - Math.sin(a) * 7, 4, Color.WHITE, 0.8);
            Sprites.Set set = Assets.missile;
            if (set == null || !set.draw(g, x, y, a, 1, 0, 0)) {
                g.setColor(Art.hex(0xd8dde8));
                ell.setFrame(x - 4, y - 2, 8, 4);
                g.fill(ell);
            }
        } else {
            // tracer: white-hot core in a coloured sheath with bloom, stretched along the flight path
            double a = Math.atan2(vy, vx);
            double k = size / 3.0;
            AffineTransform at = g.getTransform();
            g.translate(x, y);
            g.rotate(a);
            if (k != 1) g.scale(1, k);
            g.drawImage(Fx.tracer(color), -(Fx.TRACER_W - 7), -Fx.TRACER_H / 2, null);
            g.setTransform(at);
        }
    }
}
