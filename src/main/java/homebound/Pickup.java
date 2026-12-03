package homebound;

import java.awt.*;
import java.awt.geom.*;

/** Collectibles: score shards, weapon power cores and hull repairs. */
public final class Pickup extends Entity {
    public static final int SHARD = 0, POWER = 1, REPAIR = 2;
    public final int kind;
    private double t, life;
    public boolean pulled;

    public Pickup(int kind, double x, double y) {
        this.kind = kind;
        this.x = x; this.y = y;
        double a = Art.RNG.nextDouble() * Math.PI * 2, sp = kind == SHARD ? Art.rand(60, 200) : Art.rand(30, 80);
        vx = Math.cos(a) * sp; vy = Math.sin(a) * sp;
        r = kind == SHARD ? 6 : 14;
        life = (kind == SHARD ? 7 : 14) * Field.reach(); // kills happen farther away on bigger screens
        t = Art.RNG.nextDouble() * 5;
    }

    // read-only views for the GPU renderer (G3Actors)
    public double t() { return t; }
    public double life() { return life; }

    @Override
    public void update(World w, double dt) {
        t += dt;
        life -= dt;
        if (life <= 0) { dead = true; return; }
        Ship s = w.ship;
        double d = Math.exp(-2.2 * dt);
        vx *= d; vy *= d;
        if (s != null && !s.dead) {
            double dx = s.x - x, dy = s.y - y, dist = Math.hypot(dx, dy);
            if (pulled || dist < s.magnetRadius()) {
                pulled = true;
                double pull = 1400 + (s.magnet ? 600 : 0);
                vx += dx / Math.max(1, dist) * pull * dt;
                vy += dy / Math.max(1, dist) * pull * dt;
                double max = 720;
                double sp = Math.hypot(vx, vy);
                if (sp > max) { vx *= max / sp; vy *= max / sp; }
            }
        }
        x = Art.clamp(x + vx * dt, Field.x0() + 8, Field.x1() - 8);
        y = Art.clamp(y + vy * dt, Field.y0() + 110, Field.y1() - 8); // keep clear of the HUD
    }

    @Override
    public void draw(Graphics2D g, World w) {
        if (life < 2.5 && ((int) (life * 10)) % 2 == 0) return;
        Composite oc = g.getComposite();
        AffineTransform at = g.getTransform();
        double bob = Math.sin(t * 4) * 2;
        switch (kind) {
            case SHARD -> {
                Art.glow(g, x, y, 13, Art.CYAN, 0.6);
                g.translate(x, y);
                g.rotate(t * 3);
                Path2D p = new Path2D.Double();
                p.moveTo(0, -5); p.lineTo(3.5, 0); p.lineTo(0, 5); p.lineTo(-3.5, 0); p.closePath();
                g.setColor(Art.hex(0xbff6ff));
                g.fill(p);
            }
            case POWER -> {
                double pulse = 0.75 + 0.25 * Math.sin(t * 6);
                Art.glow(g, x, y + bob, 38 * pulse, Art.GOLD, 0.7);
                g.translate(x, y + bob);
                g.rotate(t * 1.4);
                Path2D hex = new Path2D.Double();
                for (int i = 0; i < 6; i++) {
                    double a = i * Math.PI / 3;
                    if (i == 0) hex.moveTo(Math.cos(a) * 13, Math.sin(a) * 13); else hex.lineTo(Math.cos(a) * 13, Math.sin(a) * 13);
                }
                hex.closePath();
                g.setPaint(new GradientPaint(-10, -10, Art.hex(0xfff1b8), 10, 10, Art.hex(0xd08a10)));
                g.fill(hex);
                g.setColor(Art.hex(0x4a2a00));
                g.setStroke(new BasicStroke(1.4f));
                g.draw(hex);
                g.rotate(-t * 1.4);
                g.setColor(Art.hex(0x3a1c00));
                g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.draw(new Line2D.Double(-5, 2, 0, -3));
                g.draw(new Line2D.Double(0, -3, 5, 2));
                g.draw(new Line2D.Double(-5, 7, 0, 2));
                g.draw(new Line2D.Double(0, 2, 5, 7));
            }
            default -> {
                double pulse = 0.8 + 0.2 * Math.sin(t * 5);
                Art.glow(g, x, y + bob, 32 * pulse, Art.GREEN, 0.6);
                g.translate(x, y + bob);
                g.setColor(Art.hex(0x0e3a24));
                g.fill(new Ellipse2D.Double(-12, -12, 24, 24));
                g.setColor(Art.GREEN);
                g.setStroke(new BasicStroke(1.6f));
                g.draw(new Ellipse2D.Double(-12, -12, 24, 24));
                g.fill(new RoundRectangle2D.Double(-2.5, -7.5, 5, 15, 2, 2));
                g.fill(new RoundRectangle2D.Double(-7.5, -2.5, 15, 5, 2, 2));
            }
        }
        g.setTransform(at);
        g.setComposite(oc);
    }
}
