package homebound;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;

/** "The Hollow Crown": three-phase bullet-pattern boss. */
public final class Boss extends Enemy {
    public static final String NAME = "THE HOLLOW CROWN";

    public int phase = 1;
    private boolean entering = true, dying;
    private double enterT, dyingT, boomT;
    /** Entrance start height and sway amplitude, fixed at spawn / eased, so a window resize never makes the crown jump. */
    private final double enterY0;
    private double amp = 330 * ViewExtent.x;
    private double burstCd = 2.0, aimCd = 1.4, spiralAng, spiralT, spiralCd, spawnCd = 6, ringAng;
    private boolean spiralOn;
    private final double hpMul;
    public double displayHp;

    public Boss(double hpMul, double spdMul) {
        super(Art.W / 2.0, Field.y0() - 170, spdMul);
        enterY0 = y;
        this.hpMul = hpMul;
        r = 84;
        maxHp = hp = 1500 * hpMul;
        displayHp = maxHp;
        contactDamage = 30;
        score = 8000;
        shards = 0;
    }

    @Override
    protected Color mainColor() { return Art.GOLD; }

    @Override
    public boolean invulnerable() { return entering || dying; }

    public boolean dying() { return dying; }

    // read-only views for the GPU renderer (G3Actors)
    public double ringAng() { return ringAng; }
    public boolean entering() { return entering; }
    public double dyingT() { return dyingT; }

    public Color coreColor() {
        return phase == 1 ? Art.GOLD : phase == 2 ? Art.ORANGE : Art.RED;
    }

    @Override
    public boolean hit(World w, double dmg, double hx, double hy) {
        if (dead || invulnerable()) return false;
        hp -= dmg;
        flash = 0.06;
        if (hp <= 0) {
            hp = 0;
            dying = true;
            dyingT = 0;
            w.clearEnemyBullets(true);
            w.sfx("alarm", 0.6, 0.5);
            w.hitStop(0.35);
        }
        return false;
    }

    @Override
    public void update(World w, double dt) {
        t += dt;
        if (flash > 0) flash -= dt;
        displayHp = Art.approach(displayHp, hp, maxHp * dt * 0.6);
        ringAng += dt * (0.6 + phase * 0.35);
        if (entering) {
            enterT += dt;
            double p = Art.easeOutCubic(enterT / 2.6);
            y = Art.lerp(enterY0, 190, p); // rests at the same distance from the ship on any screen (fair fight)
            if (enterT >= 2.6) { entering = false; t = 0; }
            return;
        }
        if (dying) {
            dyingT += dt;
            boomT -= dt;
            if (boomT <= 0) {
                boomT = 0.09;
                double a = Art.RNG.nextDouble() * Math.PI * 2, rr = Art.rand(0, r);
                w.fx.explosion(x + Math.cos(a) * rr, y + Math.sin(a) * rr, Art.rand(0.6, 1.3), Art.GOLD, Color.WHITE);
                w.shake(7);
                w.sfx("boom_mid", 0.6, 0.04);
            }
            if (dyingT > 2.6) {
                dead = true;
                w.fx.explosion(x, y, 5, Art.GOLD, Color.WHITE);
                w.fx.ring(x, y, 520, 1.2, Art.GOLD, 10);
                w.fx.ring(x, y, 340, 0.9, Color.WHITE, 6);
                w.fx.burst(Particles.SHARD, x, y, 70, 120, 620, 0.8, 1.8, 4, Art.GOLD, 1.2);
                w.shake(32);
                w.whiteFlash = 1;
                w.sfx("boss_boom", 1.0, 0.5);
                w.addScore(score, x, y);
                w.stats.enemies++;
                for (int i = 0; i < 4; i++) w.addPickup(new Pickup(Pickup.REPAIR, x, y));
                for (int i = 0; i < 30; i++) w.addPickup(new Pickup(Pickup.SHARD, x, y));
                w.onBossDefeated();
            }
            return;
        }
        // movement
        double sway = phase == 3 ? 0.55 : 0.35;
        amp += (330 * ViewExtent.x - amp) * Math.min(1, dt * 1.5); // wider screens: the crown sweeps the wider field
        x = Art.W / 2.0 + Math.sin(t * sway) * amp;
        y = 190 + Math.sin(t * 0.7) * 34;

        // phase transitions
        if (phase == 1 && hp < maxHp * 0.66) shift(w, 2);
        else if (phase == 2 && hp < maxHp * 0.33) shift(w, 3);

        Ship s = w.ship;
        double aim = Math.atan2(s.y - y, s.x - x);
        burstCd -= dt;
        aimCd -= dt;
        spawnCd -= dt;
        switch (phase) {
            case 1 -> {
                if (burstCd <= 0) { burstCd = 1.8; radial(w, 16, 200, Art.RED); }
                if (aimCd <= 0) { aimCd = 1.15; fan(w, aim, 3, 0.16, 300, Art.PINK); }
            }
            case 2 -> {
                spiralT -= dt;
                if (spiralT <= 0) { spiralOn = !spiralOn; spiralT = spiralOn ? 3.0 : 1.8; }
                if (spiralOn) {
                    spiralCd -= dt;
                    if (spiralCd <= 0) {
                        spiralCd = 0.075;
                        spiralAng += 0.24;
                        for (int k = 0; k < 2; k++) shoot(w, spiralAng + k * Math.PI, 230, Art.ORANGE, 6);
                    }
                } else if (aimCd <= 0) {
                    aimCd = 0.6;
                    fan(w, aim, 5, 0.14, 320, Art.PINK);
                }
                if (spawnCd <= 0 && w.foes.size() < 6) {
                    spawnCd = 7;
                    for (int i = -1; i <= 1; i += 2) w.addFoe(new Drone(x + i * 90, y + 40, 2.0 * hpMul, 1.1));
                    w.sfx("charge", 0.4, 0.1);
                }
            }
            default -> {
                spiralCd -= dt;
                if (spiralCd <= 0) {
                    spiralCd = 0.11;
                    spiralAng -= 0.19;
                    for (int k = 0; k < 3; k++) shoot(w, spiralAng + k * Math.PI * 2 / 3, 210, Art.RED, 6);
                }
                if (burstCd <= 0) { burstCd = 1.5; radial(w, 20, 170, Art.PINK); }
                if (aimCd <= 0) { aimCd = 1.3; fan(w, aim, 3, 0.12, 360, Art.PINK); }
                if (spawnCd <= 0 && w.foes.size() < 5) {
                    spawnCd = 8;
                    w.addFoe(new Lancer(x, y + 60, 2.0 * hpMul, 1.1));
                }
            }
        }
    }

    private void shift(World w, int p) {
        phase = p;
        t = 0;
        burstCd = 1.6;
        aimCd = 1.2;
        spawnCd = 3;
        w.hitStop(0.3);
        w.shake(18);
        w.clearEnemyBullets(true);
        w.fx.ring(x, y, 300, 0.8, coreColor(), 8);
        w.fx.burst(Particles.SPARK, x, y, 50, 200, 600, 0.3, 0.8, 2.4, coreColor(), 3);
        w.banner("PHASE " + (p == 2 ? "II" : "III"), p == 2 ? "The Crown is splintering" : "It has nothing left to lose", coreColor());
        w.sfx("alarm", 0.6, 0.5);
    }

    private void shoot(World w, double a, double sp, Color c, double size) {
        w.addEBullet(Bullet.enemy(x + Math.cos(a) * 60, y + Math.sin(a) * 60, Math.cos(a) * sp, Math.sin(a) * sp, c, size));
    }

    private void radial(World w, int n, double sp, Color c) {
        double off = t * 0.7;
        for (int i = 0; i < n; i++) shoot(w, off + i * Math.PI * 2 / n, sp, c, 7);
        w.sfx("eshoot", 0.5, 0.05);
        w.fx.ring(x, y, 110, 0.35, c, 3);
    }

    private void fan(World w, double aim, int n, double spread, double sp, Color c) {
        for (int i = 0; i < n; i++) shoot(w, aim + (i - (n - 1) / 2.0) * spread, sp, c, 6);
        w.sfx("eshoot", 0.4, 0.05);
    }

    @Override
    protected void destroyed(World w) { }

    @Override
    public void draw(Graphics2D g, World w) {
        Color core = coreColor();
        double pulse = 0.8 + 0.2 * Math.sin(t * (4 + phase * 2));
        Art.glow(g, x, y, 190, core, 0.16 + (dying ? 0.3 : 0));
        double shakeX = dying ? Art.rand(-4, 4) : 0, shakeY = dying ? Art.rand(-4, 4) : 0;
        double cx = x + shakeX, cy = y + shakeY;
        double wob = Math.sin(t * 0.5) * 0.06;
        int dmg = Math.min(2, phase - 1 + (dying ? 1 : 0));
        Sprites.Set body = Assets.boss[Math.min(2, dmg)], ring = Assets.bossRing, eye = BossModels.eye[phase - 1];
        double fa = flash > 0 ? flash / 0.06 * 0.25 : 0; // capped so sustained fire keeps the dark chitin look
        if (body == null || ring == null || eye == null || !body.any() || !ring.any() || !eye.any()) {
            g.setColor(Art.hex(0x15101a));
            g.fill(new Ellipse2D.Double(cx - 92, cy - 92, 184, 184));
            Art.glow(g, cx, cy, 50 * pulse, core, 0.9);
            return;
        }
        double vein = 0.45 + 0.35 * Math.sin(t * (2.2 + phase)) + (dying ? 0.4 : 0);
        body.draw(g, cx, cy, wob, 1, vein, fa);
        // rotating turret ring: pod lenses lit in the phase colour
        ring.draw(g, cx, cy, ringAng + wob, 1, 0.85, fa);
        for (int i = 0; i < 8; i++) {
            double a = ringAng + wob + i * Math.PI / 4;
            double nx = cx + Math.cos(a) * BossModels.RING_R, ny = cy + Math.sin(a) * BossModels.RING_R;
            Art.glow(g, nx, ny, 13, core, 0.75);
        }
        // the exposed eye
        Art.glow(g, cx, cy, 58 * pulse, core, 0.75);
        eye.draw(g, cx, cy, wob, 1, 0.55 + 0.45 * pulse, fa * 0.6);
    }
}
