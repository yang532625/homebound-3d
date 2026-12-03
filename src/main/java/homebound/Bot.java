package homebound;

/** Simple autopilot used by the self-test and screenshot tools (never in normal play). */
public final class Bot implements Controls {
    private double mx, my, ax = Art.W / 2.0, ay = 0;
    private boolean dashReq;
    private final double skill;
    private double react, noise, tx, ty;
    private final java.util.Random rnd = new java.util.Random(4);

    public Bot() { this(1); }

    /** skill 1 = perfect aim and dodging; ~0.5 approximates a casual human. */
    public Bot(double skill) { this.skill = skill; }

    public void think(World w) {
        Ship s = w.ship;
        dashReq = false;
        if (s.dead) return;
        react -= 1 / 120.0;
        if (react <= 0) {
            react = (1 - skill) * 0.35;
            Target t = w.nearestHostile(s.x, s.y, 2000);
            if (t != null) {
                double lead = Math.hypot(t.x - s.x, t.y - s.y) / 980 * skill;
                tx = t.x + t.vx * lead;
                ty = t.y + t.vy * lead;
            }
            noise = rnd.nextGaussian() * (1 - skill) * 0.22;
        }
        double ang = Math.atan2(ty - s.y, tx - s.x) + noise, dist = Math.hypot(tx - s.x, ty - s.y);
        ax = s.x + Math.cos(ang) * dist;
        ay = s.y + Math.sin(ang) * dist;
        double fx = 0, fy = 0;
        double closest = 1e9;
        for (Asteroid a : w.rocks) {
            double dx = s.x - a.x, dy = s.y - a.y, d = Math.hypot(dx, dy) - a.r;
            if (d < 170) { fx += dx / (d + 20) * 3; fy += dy / (d + 20) * 3; }
            closest = Math.min(closest, d);
        }
        for (Enemy e : w.foes) {
            double dx = s.x - e.x, dy = s.y - e.y, d = Math.hypot(dx, dy) - e.r;
            if (d < 220) { fx += dx / (d + 20) * 4; fy += dy / (d + 20) * 4; }
            closest = Math.min(closest, d);
        }
        for (Bullet b : w.ebullets) {
            double dx = s.x - b.x, dy = s.y - b.y, d = Math.hypot(dx, dy);
            if (d < 110) { fx += dx / (d + 10) * 3; fy += dy / (d + 10) * 3; }
        }
        fx += (Art.W / 2.0 - s.x) / 500.0;
        fy += (Art.H * 0.6 - s.y) / 400.0;
        double dodge = 0.35 + 0.65 * skill;
        mx = fx * dodge + (Art.W / 2.0 - s.x) / 500.0 * (1 - dodge);
        my = fy * dodge;
        if (closest < 30 && s.dashCd <= 0 && rnd.nextDouble() < skill) dashReq = true;
    }

    @Override public double moveX() { return mx; }
    @Override public double moveY() { return my; }
    @Override public double aimX() { return ax; }
    @Override public double aimY() { return ay; }
    @Override public boolean fire() { return true; }
    @Override public boolean dash() { return dashReq; }
}
