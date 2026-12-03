package homebound;

import java.awt.*;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;

/**
 * Array-backed particle system (no per-frame object churn for the particles themselves).
 * Explosions layer a baked turbulent fireball that cools from white-hot through the victim's colour into smoke,
 * hot-core sparks, two-tone debris chunks, a soft double-stroke shockwave and lingering textured smoke.
 */
public final class Particles {
    public static final byte SPARK = 0, DOT = 1, SMOKE = 2, GLOW = 3, SHARD = 4, FIRE = 5, FLASH = 6;
    private static final int MAX = 3500, RMAX = 48;

    private final double[] x = new double[MAX], y = new double[MAX], vx = new double[MAX], vy = new double[MAX],
            life = new double[MAX], max = new double[MAX], size = new double[MAX], drag = new double[MAX], rot = new double[MAX];
    private final Color[] color = new Color[MAX];
    private final byte[] type = new byte[MAX];
    private int n;

    private final double[] rx = new double[RMAX], ry = new double[RMAX], rmax = new double[RMAX],
            rlife = new double[RMAX], rmaxLife = new double[RMAX], rwidth = new double[RMAX];
    private final Color[] rcol = new Color[RMAX];
    private int rn;

    private final Line2D.Double line = new Line2D.Double();
    private final Ellipse2D.Double ell = new Ellipse2D.Double();
    private final int[] px = new int[3], py = new int[3];

    public int count() { return n; }

    public void clear() { n = 0; rn = 0; }

    // read-only views for the GPU renderer (G3Actors)
    public byte type(int i) { return type[i]; }
    public double x(int i) { return x[i]; }
    public double y(int i) { return y[i]; }
    public double vx(int i) { return vx[i]; }
    public double vy(int i) { return vy[i]; }
    public double life(int i) { return life[i]; }
    public double maxLife(int i) { return max[i]; }
    public double size(int i) { return size[i]; }
    public double rot(int i) { return rot[i]; }
    public Color color(int i) { return color[i]; }
    public int ringCount() { return rn; }
    public double ringX(int i) { return rx[i]; }
    public double ringY(int i) { return ry[i]; }
    public double ringMax(int i) { return rmax[i]; }
    public double ringLife(int i) { return rlife[i]; }
    public double ringMaxLife(int i) { return rmaxLife[i]; }
    public double ringWidth(int i) { return rwidth[i]; }
    public Color ringColor(int i) { return rcol[i]; }

    public void add(byte t, double ax, double ay, double avx, double avy, double l, double s, Color c, double dr) {
        if (n >= MAX || l <= 0) return;
        int i = n++;
        type[i] = t; x[i] = ax; y[i] = ay; vx[i] = avx; vy[i] = avy; life[i] = l; max[i] = l;
        size[i] = s; color[i] = c; drag[i] = dr; rot[i] = Art.RNG.nextDouble() * Math.PI * 2;
    }

    public void burst(byte t, double ax, double ay, int count, double smin, double smax, double lmin, double lmax,
                      double s, Color c, double dr) {
        for (int k = 0; k < count; k++) {
            double a = Art.RNG.nextDouble() * Math.PI * 2;
            double sp = Art.rand(smin, smax);
            add(t, ax, ay, Math.cos(a) * sp, Math.sin(a) * sp, Art.rand(lmin, lmax), s * Art.rand(0.6, 1.3), c, dr);
        }
    }

    /** Directional cone burst. */
    public void cone(byte t, double ax, double ay, double dir, double spread, int count, double smin, double smax,
                     double lmin, double lmax, double s, Color c, double dr) {
        for (int k = 0; k < count; k++) {
            double a = dir + Art.rand(-spread, spread);
            double sp = Art.rand(smin, smax);
            add(t, ax, ay, Math.cos(a) * sp, Math.sin(a) * sp, Art.rand(lmin, lmax), s * Art.rand(0.6, 1.3), c, dr);
        }
    }

    public void ring(double ax, double ay, double maxR, double l, Color c, double width) {
        if (rn >= RMAX) return;
        int i = rn++;
        rx[i] = ax; ry[i] = ay; rmax[i] = maxR; rlife[i] = l; rmaxLife[i] = l; rcol[i] = c; rwidth[i] = width;
    }

    public void explosion(double ax, double ay, double scale, Color main, Color hot) {
        burst(SPARK, ax, ay, (int) (10 + 14 * scale), 120 * scale + 60, 480 * scale + 120, 0.25, 0.6, 2.2, hot, 3.2);
        burst(DOT, ax, ay, (int) (5 + 6 * scale), 40, 260 * scale + 60, 0.3, 0.8, 2.6 * Math.sqrt(scale) + 1, main, 2.5);
        burst(SMOKE, ax, ay, (int) (4 + 6 * scale), 10, 70 * scale + 20, 1.0, 2.0, 14 * scale + 7, Art.hex(0x2a2238), 1.6);
        // fireball: one core plus a few lobes drifting outward
        add(FIRE, ax, ay, 0, 0, 0.55 + 0.1 * scale, 26 * scale + 12, main, 0);
        int lobes = (int) (2 + 2 * scale);
        for (int k = 0; k < lobes; k++) {
            double a = Art.RNG.nextDouble() * Math.PI * 2, sp = Art.rand(30, 110) * Math.sqrt(scale + 0.3);
            add(FIRE, ax + Math.cos(a) * 6 * scale, ay + Math.sin(a) * 6 * scale, Math.cos(a) * sp, Math.sin(a) * sp,
                    Art.rand(0.35, 0.6), (12 * scale + 6) * Art.rand(0.6, 1.0), main, 2.2);
        }
        add(GLOW, ax, ay, 0, 0, 0.22, 70 * scale + 20, hot, 0);
        ring(ax, ay, 60 * scale + 24, 0.45, main, 3 + scale * 2);
    }

    /** Directional muzzle flash (dir in radians). */
    public void flash(double ax, double ay, double dir, double s, Color c, double l) {
        if (n >= MAX) return;
        add(FLASH, ax, ay, 0, 0, l, s, c, 0);
        rot[n - 1] = dir;
    }

    public void update(double dt) {
        for (int i = 0; i < n; i++) {
            life[i] -= dt;
            if (life[i] <= 0) { n--; copy(n, i); i--; continue; }
            double d = Math.exp(-drag[i] * dt);
            vx[i] *= d; vy[i] *= d;
            x[i] += vx[i] * dt; y[i] += vy[i] * dt;
            if (type[i] != FLASH) rot[i] += dt * 5;
        }
        for (int i = 0; i < rn; i++) {
            rlife[i] -= dt;
            if (rlife[i] <= 0) {
                rn--;
                rx[i] = rx[rn]; ry[i] = ry[rn]; rmax[i] = rmax[rn]; rlife[i] = rlife[rn];
                rmaxLife[i] = rmaxLife[rn]; rcol[i] = rcol[rn]; rwidth[i] = rwidth[rn];
                i--;
            }
        }
    }

    private void copy(int from, int to) {
        x[to] = x[from]; y[to] = y[from]; vx[to] = vx[from]; vy[to] = vy[from]; life[to] = life[from];
        max[to] = max[from]; size[to] = size[from]; drag[to] = drag[from]; rot[to] = rot[from];
        color[to] = color[from]; type[to] = type[from];
    }

    private static final BasicStroke[] STROKES = new BasicStroke[64];

    private static BasicStroke stroke(double w) {
        int k = Math.max(1, Math.min(63, (int) Math.round(w * 4)));
        BasicStroke b = STROKES[k];
        if (b == null) STROKES[k] = b = new BasicStroke(k / 4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
        return b;
    }

    private final java.awt.geom.AffineTransform tmp = new java.awt.geom.AffineTransform();

    public void draw(Graphics2D g) {
        Composite oc = g.getComposite();
        Stroke os = g.getStroke();
        java.awt.geom.AffineTransform base = g.getTransform();
        // smoke first so fire and sparks sit on top of it
        for (int i = 0; i < n; i++) {
            if (type[i] != SMOKE) continue;
            double t = life[i] / max[i];
            double s = size[i] * (1.6 - 0.6 * t);
            double a = Math.min(1, t * 1.6) * Math.min(1, (1 - t) * 6 + 0.2) * 0.42;
            if (a < 0.01 || s < 0.5) continue;
            Art.alpha(g, a);
            java.awt.image.BufferedImage sm = Fx.smokeAt(color[i], i % 3, (int) (s * 2));
            Sprites.blit(g, sm, x[i] - sm.getWidth() / 2.0, y[i] - sm.getHeight() / 2.0);
        }
        for (int i = 0; i < n; i++) {
            double t = life[i] / max[i];
            switch (type[i]) {
                case SPARK -> {
                    Art.alpha(g, t);
                    g.setColor(color[i]);
                    double w = size[i] * t + 0.6;
                    g.setStroke(stroke(w));
                    double k = 0.035;
                    line.setLine(x[i] - vx[i] * k, y[i] - vy[i] * k, x[i], y[i]);
                    g.draw(line);
                    if (t > 0.35 && w > 1.2) { // white-hot core
                        g.setColor(Color.WHITE);
                        g.setStroke(stroke(w * 0.4));
                        line.setLine(x[i] - vx[i] * k * 0.5, y[i] - vy[i] * k * 0.5, x[i], y[i]);
                        g.draw(line);
                    }
                }
                case DOT -> {
                    Art.alpha(g, t);
                    g.setColor(color[i]);
                    double s = size[i] * (0.3 + 0.7 * t);
                    ell.setFrame(x[i] - s, y[i] - s, s * 2, s * 2);
                    g.fill(ell);
                }
                case SMOKE -> { }
                case GLOW -> {
                    g.setComposite(oc);
                    Art.glow(g, x[i], y[i], size[i] * (0.6 + 0.4 * t), color[i], t);
                }
                case FIRE -> {
                    double age = 1 - t;
                    int stage = Math.min(Fx.FIRE_STAGES - 1, (int) (age * Fx.FIRE_STAGES));
                    double s = size[i] * (0.55 + 0.65 * Math.sqrt(age));
                    Art.alpha(g, Math.min(1, t * 2.2));
                    tmp.setTransform(base);
                    tmp.translate(x[i], y[i]);
                    tmp.rotate(rot[i] * 0.15);
                    tmp.scale(s * 2 / Fx.FIRE_S, s * 2 / Fx.FIRE_S);
                    tmp.translate(-Fx.FIRE_S / 2.0, -Fx.FIRE_S / 2.0);
                    g.drawImage(Fx.fire(color[i], i % Fx.FIRE_VARIANTS, stage), tmp, null);
                }
                case FLASH -> {
                    Art.alpha(g, Math.min(1, t * 1.5));
                    double s = size[i] * (0.8 + 0.4 * (1 - t)) / (Fx.FLASH_S / 2.0);
                    tmp.setTransform(base);
                    tmp.translate(x[i], y[i]);
                    tmp.rotate(rot[i]);
                    tmp.scale(s, s);
                    tmp.translate(-Fx.FLASH_S / 2.0, -Fx.FLASH_S / 2.0);
                    g.drawImage(Fx.flash(color[i]), tmp, null);
                }
                default -> { // SHARD: two-tone debris chunk lit from the upper left
                    Art.alpha(g, Math.min(1, t * 1.5));
                    double s = size[i];
                    for (int k = 0; k < 3; k++) {
                        double a = rot[i] + k * 2.1 + (k == 1 ? 0.5 : 0);
                        double rr = k == 0 ? s * 1.4 : s * 0.8;
                        px[k] = (int) Math.round(x[i] + Math.cos(a) * rr);
                        py[k] = (int) Math.round(y[i] + Math.sin(a) * rr);
                    }
                    g.setColor(shade(color[i]));
                    g.fillPolygon(px, py, 3);
                    if (s > 1.2) { // lit facet: the edge facing the Sun
                        int best = 0;
                        double bd = 1e9;
                        for (int k = 0; k < 3; k++) {
                            int k2 = (k + 1) % 3;
                            double d = (px[k] + px[k2]) * 0.55 + (py[k] + py[k2]) * 0.45;
                            if (d < bd) { bd = d; best = k; }
                        }
                        g.setColor(color[i]);
                        g.setStroke(stroke(Math.max(0.8, s * 0.45)));
                        int k2 = (best + 1) % 3;
                        line.setLine(px[best], py[best], px[k2], py[k2]);
                        g.draw(line);
                    }
                }
            }
        }
        for (int i = 0; i < rn; i++) {
            double t = rlife[i] / rmaxLife[i];
            double rad = rmax[i] * Art.easeOutCubic(1 - t);
            ell.setFrame(rx[i] - rad, ry[i] - rad, rad * 2, rad * 2);
            g.setColor(rcol[i]);
            Art.alpha(g, t * 0.22);
            g.setStroke(stroke(rwidth[i] * t * 3 + 2));
            g.draw(ell);
            Art.alpha(g, t * 0.85);
            g.setStroke(stroke(rwidth[i] * t * 0.7 + 0.5));
            g.draw(ell);
        }
        g.setComposite(oc);
        g.setStroke(os);
    }

    private static final java.util.Map<Integer, Color> SHADE = new java.util.concurrent.ConcurrentHashMap<>();

    private static Color shade(Color c) {
        return SHADE.computeIfAbsent(c.getRGB(), k -> new Color((int) (c.getRed() * 0.42), (int) (c.getGreen() * 0.4), (int) (c.getBlue() * 0.45)));
    }
}
