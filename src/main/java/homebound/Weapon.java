package homebound;

import java.awt.Color;

/** The ship's gun. Power (1-5) sets the firing pattern and colour; upgrades modify the stats. */
public final class Weapon {
    public static final int MAX_POWER = 5;
    public static final Color[] COLORS = {
            Art.hex(0x36E2FF), Art.hex(0x6BFF8E), Art.hex(0xFFC94A), Art.hex(0xA98BFF), Art.hex(0xF4F0FF)};
    public static final String[] NAMES = {"PULSE", "TWIN PULSE", "TRIDENT", "STORM", "NOVA ARRAY"};

    public int power = 1, pierce, bounce, missiles;
    public double rate = 1, dmgMul = 1, speedMul = 1, sizeMul = 1;
    public double overdrive;
    private double cd, missileCd = 1;
    private boolean missileSide;
    public double recoilKick; // for the visual muzzle

    public Color color() { return COLORS[power - 1]; }

    public String name() { return NAMES[power - 1]; }

    public void update(World w, Ship s, double dt, boolean firing) {
        cd -= dt;
        missileCd -= dt;
        if (overdrive > 0) overdrive -= dt;
        if (recoilKick > 0) recoilKick = Math.max(0, recoilKick - dt * 8);
        double interval = 0.15 / rate / (overdrive > 0 ? 1.8 : 1);
        if (firing && cd <= 0) {
            cd = interval;
            fire(w, s);
        }
        if (missiles > 0 && missileCd <= 0 && w.hasHostiles()) {
            missileCd = 1.7 / (1 + 0.45 * (missiles - 1));
            for (int i = 0; i < missiles; i++) {
                missileSide = !missileSide;
                double side = s.angle + (missileSide ? Math.PI / 2 : -Math.PI / 2);
                double mx = s.x + Math.cos(side) * 12, my = s.y + Math.sin(side) * 12;
                double a = s.angle + (missileSide ? 0.9 : -0.9);
                w.addPBullet(Bullet.missile(mx, my, Math.cos(a) * 260 + s.vx * 0.5, Math.sin(a) * 260 + s.vy * 0.5, 2.4 * dmgMul));
            }
            w.sfx("missile", 0.35, 0.05);
        }
    }

    private void fire(World w, Ship s) {
        double[] angles, offsets;
        switch (power) {
            case 1 -> { angles = new double[]{0}; offsets = new double[]{0}; }
            case 2 -> { angles = new double[]{0, 0}; offsets = new double[]{-5.5, 5.5}; }
            case 3 -> { angles = new double[]{0, -0.12, 0.12}; offsets = new double[]{0, -3, 3}; }
            case 4 -> { angles = new double[]{0, 0, -0.2, 0.2}; offsets = new double[]{-5, 5, -4, 4}; }
            default -> { angles = new double[]{0, -0.1, 0.1, -0.22, 0.22}; offsets = new double[]{0, -4, 4, -6, 6}; }
        }
        double a = s.angle;
        double ca = Math.cos(a), sa = Math.sin(a);
        double nx = s.x + ca * 27, ny = s.y + sa * 27;
        double spd = 980 * speedMul;
        Color c = color();
        double size = 3.0 * sizeMul * (power == 5 ? 1.15 : 1);
        for (int i = 0; i < angles.length; i++) {
            double ang = a + angles[i];
            double px = nx - sa * offsets[i], py = ny + ca * offsets[i];
            Bullet b = Bullet.player(px, py, Math.cos(ang) * spd + s.vx * 0.25, Math.sin(ang) * spd + s.vy * 0.25,
                    dmgMul, pierce, bounce, c, size);
            if (power >= 4) b.life = 1.0 * Field.reach(); // dense patterns: shorter reach keeps the screen readable
            w.addPBullet(b);
        }
        // visual muzzle sits just past the 3D nose tip; bullets still spawn at 27 px (gameplay unchanged)
        double tip = Models.NOSE_TIP * Models.SHIP_PPU + 1;
        double mx = s.x + ca * tip, my = s.y + sa * tip;
        w.fx.add(Particles.GLOW, mx, my, s.vx, s.vy, 0.07, 14 + power * 2, c, 0);
        w.fx.flash(mx, my, a, 8 + power * 1.5, c, 0.055);
        w.fx.cone(Particles.SPARK, mx, my, a, 0.35, 2, 200, 420, 0.06, 0.12, 1.2, c, 6);
        recoilKick = 1;
        s.vx -= ca * 5;
        s.vy -= sa * 5;
        w.sfx("shoot", 0.22 + power * 0.03, 0.045);
    }
}
