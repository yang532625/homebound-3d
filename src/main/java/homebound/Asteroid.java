package homebound;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Asteroid: a lumpy, cratered 3D body (see {@link Models#asteroid}) baked as a tumbling frame sequence and lit by
 * the same Sun as the planets. Four mineral kinds, three sizes, splits when destroyed.
 */
public final class Asteroid extends Target {
    public static final int ROCK = 0, ICE = 1, CRYSTAL = 2, MOLTEN = 3;
    static final double[] RADIUS = {0, 15, 29, 52};

    public final int size, kind;
    private final double hpMul;
    private double rot, rotSpeed, age;
    private final int variant;

    public Asteroid(int size, int kind, double x, double y, double vx, double vy, double hpMul) {
        this.size = size; this.kind = kind; this.hpMul = hpMul;
        this.x = x; this.y = y; this.vx = vx; this.vy = vy;
        r = RADIUS[size];
        double base = size == 3 ? 7 : size == 2 ? 3 : 1;
        double kindMul = kind == ICE ? 0.8 : kind == MOLTEN ? 1.35 : kind == CRYSTAL ? 1.15 : 1;
        maxHp = hp = Math.max(1, base * kindMul * (size == 1 ? 1 : hpMul));
        contactDamage = size * 10 + 4;
        score = size == 3 ? 100 : size == 2 ? 50 : 20;
        rot = Art.RNG.nextDouble() * Math.PI * 2;
        rotSpeed = Art.rand(-1, 1) * 1.3 / size;
        variant = Art.RNG.nextInt(Assets.ROCK_VARIANTS[size]);
        age = Art.RNG.nextDouble() * 10;
    }

    // read-only views for the GPU renderer (G3Actors)
    public double rot() { return rot; }
    public double age() { return age; }
    public int variant() { return variant; }

    public static Color debrisColor(int kind) {
        return switch (kind) {
            case ICE -> Art.hex(0xbfe9ff);
            case CRYSTAL -> Art.hex(0xc9a8ff);
            case MOLTEN -> Art.hex(0xff8a2a);
            default -> Art.hex(0xb09a88);
        };
    }

    @Override
    public void update(World w, double dt) {
        x += vx * dt;
        y += vy * dt;
        rot += rotSpeed * dt;
        age += dt;
        if (flash > 0) flash -= dt;
        double m = r + 24, fx0 = Field.x0(), fx1 = Field.x1(), fy0 = Field.y0(), fy1 = Field.y1();
        if (x < fx0 - m) x = fx1 + m - 1;
        else if (x > fx1 + m) x = fx0 - m + 1;
        if (y < fy0 - m) y = fy1 + m - 1;
        else if (y > fy1 + m) y = fy0 - m + 1;
        // safety net: a rock skimming just outside an edge can't be shot and would stall the wave.
        // After 1.2 s off-screen, guarantee it a minimum inward speed on the offending axis.
        boolean outX = x < fx0 || x > fx1, outY = y < fy0 || y > fy1;
        offT = outX || outY ? offT + dt : 0;
        if (offT > 1.2) {
            if (x < fx0 && vx < 45) vx = 45;
            if (x > fx1 && vx > -45) vx = -45;
            if (y < fy0 && vy < 45) vy = 45;
            if (y > fy1 && vy > -45) vy = -45;
        }
    }

    private double offT;

    @Override
    public void draw(Graphics2D g, World w) {
        if (kind == MOLTEN) Art.glow(g, x, y, r * 1.6, Art.hex(0xff5a1a), 0.16 + 0.05 * Math.sin(age * 2.3));
        else if (kind == CRYSTAL) Art.glow(g, x, y, r * 1.6, Art.hex(0x9b6bff), 0.16);
        Sprites.Set[] sets = Assets.rocks[kind][size];
        Sprites.Set set = sets == null ? null : sets[variant];
        double fa = flash > 0 ? flash / 0.09 * 0.8 : 0;
        double emis = kind == MOLTEN ? 0.55 + 0.45 * Math.sin(age * 2.3 + variant) : 0;
        if (set != null && set.drawSeq(g, x, y, rot / (Math.PI * 2) * set.n, emis, fa)) return;
        // fallback while the frames bake: a shaded disc
        g.setPaint(new RadialGradientPaint(new Point2D.Double(x - r * 0.35, y - r * 0.4), (float) (r * 1.5),
                new float[]{0f, 1f}, new Color[]{debrisColor(kind).darker(), Art.hex(0x0c0a10)}));
        g.fill(new Ellipse2D.Double(x - r * 0.9, y - r * 0.9, r * 1.8, r * 1.8));
    }

    @Override
    protected void onHit(World w, double hx, double hy) {
        double a = Math.atan2(hy - y, hx - x);
        w.fx.cone(Particles.SHARD, hx, hy, a, 0.9, 3, 60, 200, 0.3, 0.6, 2.2, debrisColor(kind), 3);
        // tiny shove so impacts feel physical
        vx -= Math.cos(a) * 6 / size;
        vy -= Math.sin(a) * 6 / size;
    }

    @Override
    protected void destroyed(World w) {
        Color deb = debrisColor(kind);
        Color hot = kind == MOLTEN ? Art.hex(0xffd27a) : kind == CRYSTAL ? Art.hex(0xf0e0ff) : kind == ICE ? Color.WHITE : Art.hex(0xffe0b0);
        w.fx.explosion(x, y, size * 0.42 + 0.15, deb, hot);
        w.fx.burst(Particles.SHARD, x, y, 6 + size * 5, 60, 260, 0.5, 1.1, 2 + size * 0.8, deb, 1.6);
        w.shake(size * 2.6);
        w.sfx(size == 3 ? "boom_big" : size == 2 ? "boom_mid" : "boom_small", 0.55 + size * 0.12, 0.03);
        w.addScore(score, x, y);
        w.stats.rocks++;
        if (size > 1) {
            int n = kind == ICE ? 3 : 2;
            double base = Math.atan2(vy, vx) + Math.PI / 2;
            double sp = Math.hypot(vx, vy);
            for (int k = 0; k < n; k++) {
                double ang = base + (k * Math.PI * 2 / n) + Art.rand(-0.35, 0.35);
                double spd = sp * 0.55 + Art.rand(55, 110) * (1 + (3 - size) * 0.25);
                double ox = Math.cos(ang) * r * 0.45, oy = Math.sin(ang) * r * 0.45;
                w.addRock(new Asteroid(size - 1, kind, x + ox, y + oy,
                        vx * 0.4 + Math.cos(ang) * spd, vy * 0.4 + Math.sin(ang) * spd, hpMul));
            }
        }
        double pPower = size == 3 ? (kind == CRYSTAL ? 0.3 : 0.05) : size == 2 ? (kind == CRYSTAL ? 0.12 : 0.015) : 0;
        double pRepair = size == 3 ? 0.05 : 0;
        w.drops(x, y, pPower, pRepair, size == 3 ? 2 : size == 2 ? 1 : (Art.RNG.nextBoolean() ? 1 : 0));
    }
}
