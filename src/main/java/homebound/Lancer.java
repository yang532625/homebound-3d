package homebound;

import java.awt.*;
import java.awt.geom.*;

/** Hovers, locks on with a visible warning line, then lunges. */
public final class Lancer extends Enemy {
    private static final Path2D BLADE = new Path2D.Double();
    static {
        BLADE.moveTo(22, 0); BLADE.lineTo(-2, -7); BLADE.lineTo(-14, -5); BLADE.lineTo(-9, 0);
        BLADE.lineTo(-14, 5); BLADE.lineTo(-2, 7); BLADE.closePath();
    }
    private static final int DRIFT = 0, AIM = 1, DASH = 2, RECOVER = 3;
    private int state = DRIFT;
    private double stateT, dir;

    public Lancer(double x, double y, double hpMul, double spdMul) {
        super(x, y, spdMul);
        r = 15;
        maxHp = hp = 6 * hpMul;
        contactDamage = 22;
        score = 230;
        stateT = Art.rand(1.4, 2.2);
        shards = 4;
        powerDrop = 0.1;
    }

    @Override
    protected Color mainColor() { return Art.ORANGE; }

    @Override
    protected Color hotColor() { return Art.hex(0xffe6c0); }

    public boolean dashing() { return state == DASH; }

    // read-only views for the GPU renderer (G3Actors)
    public boolean aiming() { return state == AIM; }
    public double stateT() { return stateT; }
    public double dir() { return dir; }

    @Override
    public void update(World w, double dt) {
        t += dt;
        if (flash > 0) flash -= dt;
        stateT -= dt;
        Ship s = w.ship;
        double tx = s.dead ? Art.W / 2.0 : s.x, ty = s.dead ? Art.H / 2.0 : s.y;
        double dx = tx - x, dy = ty - y, d = Math.max(1, Math.hypot(dx, dy));
        switch (state) {
            case DRIFT -> {
                double want = (d - 330) / 330 * 160 * spdMul;
                double gx = dx / d * want, gy = dy / d * want;
                if (!entered) { // fly in first (like the Gunner), never park off-screen
                    double cx = Art.W / 2.0 - x, cy = Art.H / 2.0 - y, cd = Math.max(1, Math.hypot(cx, cy));
                    gx = cx / cd * 200 * spdMul; gy = cy / cd * 200 * spdMul;
                }
                vx += (gx - vx) * Math.min(1, 2 * dt);
                vy += (gy - vy) * Math.min(1, 2 * dt);
                dir = Math.atan2(dy, dx);
                if (stateT <= 0 && entered && !s.dead) {
                    state = AIM; stateT = 0.8;
                    w.sfx("charge", 0.3, 0.1);
                }
            }
            case AIM -> {
                vx *= Math.exp(-6 * dt); vy *= Math.exp(-6 * dt);
                double px = tx + s.vx * 0.25, py = ty + s.vy * 0.25;
                if (stateT > 0.25) dir = Art.angleApproach(dir, Math.atan2(py - y, px - x), dt * 10);
                if (stateT <= 0) {
                    state = DASH; stateT = 0.5;
                    vx = Math.cos(dir) * 940 * spdMul;
                    vy = Math.sin(dir) * 940 * spdMul;
                    w.sfx("lancer", 0.45, 0.05);
                }
            }
            case DASH -> {
                w.fx.add(Particles.DOT, x, y, Art.rand(-30, 30), Art.rand(-30, 30), 0.35, 3, Art.ORANGE, 2);
                if (stateT <= 0) { state = RECOVER; stateT = 0.7; }
            }
            default -> {
                vx *= Math.exp(-4 * dt); vy *= Math.exp(-4 * dt);
                if (stateT <= 0) { state = DRIFT; stateT = Art.rand(1.2, 2.2); }
            }
        }
        if (state != DASH) separate(w, dt);
        x += vx * dt;
        y += vy * dt;
        boolean wasEntered = entered;
        keepInside(20);
        if (wasEntered && state == DASH && (x <= Field.x0() + 20 || x >= Field.x1() - 20 || y <= Field.y0() + 20 || y >= Field.y1() - 20)) {
            state = RECOVER; stateT = 0.7;
            w.fx.burst(Particles.SPARK, x, y, 10, 80, 260, 0.2, 0.4, 1.6, Art.ORANGE, 4);
        }
    }

    @Override
    public void draw(Graphics2D g, World w) {
        if (state == AIM) {
            double p = 0.5 + 0.5 * Math.sin(t * 40);
            double c = 1 - stateT / 0.8;
            Stroke os = g.getStroke();
            // soft wide warning band under a dashed bright core, long enough to cross the whole screen
            double beam = Math.hypot(Field.w(), Field.h());
            g.setColor(Art.alpha(Art.RED, 0.08 + 0.12 * c));
            g.setStroke(new BasicStroke((float) (4 + c * 6), BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
            g.draw(new Line2D.Double(x, y, x + Math.cos(dir) * beam, y + Math.sin(dir) * beam));
            g.setColor(Art.alpha(Art.RED, 0.3 + 0.5 * c * p));
            g.setStroke(new BasicStroke((float) (1 + c * 2), BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{14f, 10f}, (float) (t * 120)));
            g.draw(new Line2D.Double(x, y, x + Math.cos(dir) * beam, y + Math.sin(dir) * beam));
            g.setStroke(os);
        }
        double jitter = state == AIM ? Art.rand(-1.2, 1.2) : 0;
        Sprites.Set set = Assets.lancer;
        if (set != null && set.any()) {
            double c = state == AIM ? 1 - stateT / 0.8 : state == DASH ? 1 : 0;
            double ca = Math.cos(dir), sa = Math.sin(dir);
            Art.glow(g, x, y, state == DASH ? 38 : 24, Art.ORANGE, state == AIM ? 0.3 + 0.3 * c : state == DASH ? 0.4 : 0.16);
            // rear sac glow (its drive) and the heating lance tip
            Art.glow(g, x - ca * 15, y - sa * 15, 7 + (state == DASH ? 8 : 0), Art.hex(0xff5a3a), 0.6);
            set.draw(g, x + jitter, y, dir, 1, 0.2 + 0.8 * c, flash > 0 ? flash / 0.09 * 0.85 : 0);
            if (c > 0) {
                Art.glow(g, x + ca * 23, y + sa * 23, 5 + 12 * c, Art.ORANGE, 0.4 + 0.5 * c);
                Art.glow(g, x + ca * 23, y + sa * 23, 3 + 4 * c, Color.WHITE, 0.5 * c);
            }
            return;
        }
        Art.glow(g, x, y, state == DASH ? 40 : 28, Art.ORANGE, state == AIM ? 0.55 : 0.28);
        x += jitter;
        drawBody(g, dir, () -> {
            g.setPaint(new GradientPaint(16, 0, Art.hex(0xffb35c), -14, 0, Art.hex(0x3a1400)));
            g.fill(BLADE);
            g.setColor(Art.hex(0xffe0a8));
            g.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(BLADE);
            g.setColor(Art.hex(0xfff2d0));
            g.draw(new Line2D.Double(-6, 0, 16, 0));
        }, () -> g.fill(BLADE));
        x -= jitter;
    }
}
