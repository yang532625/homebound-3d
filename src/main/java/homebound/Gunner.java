package homebound;

import java.awt.*;
import java.awt.geom.*;

/** Keeps its distance, strafes, and fires telegraphed triple shots. */
public final class Gunner extends Enemy {
    private static final Path2D HEX = new Path2D.Double();
    static {
        for (int i = 0; i < 6; i++) {
            double a = i * Math.PI / 3;
            if (i == 0) HEX.moveTo(Math.cos(a) * 19, Math.sin(a) * 19); else HEX.lineTo(Math.cos(a) * 19, Math.sin(a) * 19);
        }
        HEX.closePath();
    }
    private double cd, strafeDir = 1, strafeT, aim;

    public Gunner(double x, double y, double hpMul, double spdMul) {
        super(x, y, spdMul);
        r = 19;
        maxHp = hp = 9 * hpMul;
        contactDamage = 18;
        score = 260;
        cd = Art.rand(1.6, 2.6);
        strafeT = Art.rand(2, 4);
        shards = 5;
        powerDrop = 0.12;
        repairDrop = 0.08;
    }

    @Override
    protected Color mainColor() { return Art.VIOLET; }

    @Override
    protected Color hotColor() { return Art.hex(0xf0dcff); }

    // read-only views for the GPU renderer (G3Actors)
    public double aim() { return aim; }
    public double cooldown() { return cd; }

    private boolean charging() { return cd < 0.6; }

    @Override
    public void update(World w, double dt) {
        t += dt;
        if (flash > 0) flash -= dt;
        Ship s = w.ship;
        double tx = s.dead ? Art.W / 2.0 : s.x, ty = s.dead ? Art.H / 2.0 : s.y;
        double dx = tx - x, dy = ty - y, d = Math.max(1, Math.hypot(dx, dy));
        strafeT -= dt;
        if (strafeT <= 0) { strafeDir = -strafeDir; strafeT = Art.rand(2.5, 4.5); }
        double radial = (d - 290) / 290;
        double sp = 170 * spdMul;
        double dvx = dx / d * radial * sp - dy / d * strafeDir * sp * 0.8;
        double dvy = dy / d * radial * sp + dx / d * strafeDir * sp * 0.8;
        if (!entered) { dvx = dx / d * sp; dvy = dy / d * sp; }
        double k = Math.min(1, 2.0 * dt);
        vx += (dvx - vx) * k;
        vy += (dvy - vy) * k;
        separate(w, dt);
        x += vx * dt;
        y += vy * dt;
        keepInside(30);
        double want = Math.atan2(dy, dx);
        aim = Art.angleApproach(aim, want, dt * (charging() ? 3 : 6));
        if (entered && !s.dead) {
            double before = cd;
            cd -= dt;
            if (before >= 0.6 && cd < 0.6) w.sfx("charge", 0.25, 0.1);
            if (cd <= 0) {
                cd = Art.rand(1.7, 2.3);
                double bx = x + Math.cos(aim) * 22, by = y + Math.sin(aim) * 22;
                for (int i = -1; i <= 1; i++) {
                    double a = aim + i * 0.2;
                    w.addEBullet(Bullet.enemy(bx, by, Math.cos(a) * 290, Math.sin(a) * 290, Art.PINK, 6));
                }
                w.fx.cone(Particles.SPARK, bx, by, aim, 0.4, 8, 120, 300, 0.15, 0.3, 1.6, Art.PINK, 4);
                w.sfx("eshoot", 0.4, 0.05);
                vx -= Math.cos(aim) * 80;
                vy -= Math.sin(aim) * 80;
            }
        }
    }

    @Override
    public void draw(Graphics2D g, World w) {
        double spin = t * 0.6;
        Sprites.Set hull = Assets.gunner, gun = Assets.gunnerGun;
        if (hull != null && gun != null && hull.any() && gun.any()) {
            Art.glow(g, x, y, 34, Art.VIOLET, 0.18);
            double fa = flash > 0 ? flash / 0.09 * 0.85 : 0;
            double pulse = 0.5 + 0.5 * Math.sin(t * 3.1);
            hull.draw(g, x, y, spin, 1, 0.35 + 0.45 * pulse, fa);
            boolean ch = charging() && entered;
            double c = ch ? 1 - cd / 0.6 : 0;
            gun.draw(g, x, y, aim, 1, 0.25 + 0.75 * c, fa);
            double mx = x + Math.cos(aim) * 20, my = y + Math.sin(aim) * 20;
            if (ch) {
                // the maw swells with light before the volley, and a faint aim line shows where it will go
                Art.glow(g, mx, my, 8 + c * 22, Art.PINK, 0.35 + c * 0.65);
                Art.glow(g, mx, my, 4 + c * 6, Color.WHITE, 0.3 + c * 0.6);
                g.setColor(Art.alpha(Art.PINK, 0.22 * c));
                g.setStroke(new BasicStroke(1.5f));
                g.draw(new Line2D.Double(mx, my, mx + Math.cos(aim) * 260 * c, my + Math.sin(aim) * 260 * c));
            } else {
                Art.glow(g, mx, my, 7, Art.PINK, 0.45);
            }
            return;
        }
        Art.glow(g, x, y, 36, Art.VIOLET, 0.22);
        drawBody(g, spin, () -> {
            g.setPaint(new RadialGradientPaint(new Point2D.Double(-5, -6), 26f, new float[]{0f, 1f},
                    new Color[]{Art.hex(0x8a4bd8), Art.hex(0x1e0b3a)}));
            g.fill(HEX);
            g.setColor(Art.hex(0xc9a0ff));
            g.setStroke(new BasicStroke(1.4f));
            g.draw(HEX);
            g.setColor(Art.alpha(Art.hex(0xc9a0ff), 0.5));
            g.draw(new Ellipse2D.Double(-11, -11, 22, 22));
        }, () -> g.fill(HEX));
        // turret aims independently of the spinning hull
        AffineTransform at = g.getTransform();
        g.translate(x, y);
        g.rotate(aim);
        g.setColor(Art.hex(0x2a1450));
        g.fill(new RoundRectangle2D.Double(2, -4, 22, 8, 4, 4));
        g.setColor(Art.hex(0xc9a0ff));
        g.setStroke(new BasicStroke(1.2f));
        g.draw(new RoundRectangle2D.Double(2, -4, 22, 8, 4, 4));
        g.setColor(Art.hex(0x12061f));
        g.fill(new Ellipse2D.Double(-8, -8, 16, 16));
        if (charging() && entered) {
            double c = 1 - cd / 0.6;
            Art.glow(g, 24, 0, 8 + c * 20, Art.PINK, 0.4 + c * 0.6);
            g.setColor(Art.alpha(Art.PINK, 0.25 * c));
            g.setStroke(new BasicStroke(1.5f));
            g.draw(new Line2D.Double(24, 0, 24 + 260 * c, 0));
        } else {
            Art.glow(g, 0, 0, 10, Art.PINK, 0.6);
        }
        g.setTransform(at);
    }
}
