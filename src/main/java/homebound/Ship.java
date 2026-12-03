package homebound;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.util.EnumMap;
import java.util.Map;

/** The player's fighter: drifting inertia, mouse aim, dash, shield, drones. */
public final class Ship extends Entity {
    /** RCS thruster quads (model space: +x forward): nose pair and aft pair. */
    private static final double K = Models.SHIP_PPU;
    private static final double[][] RCS = {{22.5 * K, -8.4 * K}, {22.5 * K, 8.4 * K}, {-17 * K, -9.2 * K}, {-17 * K, 9.2 * K}};
    private static final Color PLUME_GLOW = Art.hex(0x7FB8FF), RCS_PUFF = Art.hex(0xDCE6F2);

    public final Weapon weapon = new Weapon();
    public final EnumMap<Upgrade, Integer> levels = new EnumMap<>(Upgrade.class);
    public double angle = -Math.PI / 2, hp = 100, maxHp = 100, invuln, dashCd, dashTime, dashCdMul = 1, speedMul = 1;
    public int shield, shieldMax, drones, nova;
    public double shieldTimer;
    public boolean magnet, god;
    public double thrust, hurtFlash, droneAngle, droneCd, engineT;
    private final double[] gx = new double[8], gy = new double[8], ga = new double[8], gl = new double[8];
    private int gi;
    private double prevAngle = -Math.PI / 2, turnRate;

    public Ship(double x, double y) {
        this.x = x; this.y = y;
        r = 14;
    }

    public int level(Upgrade u) { return levels.getOrDefault(u, 0); }

    public void addUpgrade(Upgrade u) {
        levels.merge(u, 1, Integer::sum);
        u.apply(this);
    }

    /** Rebuilds a fresh ship with the same loadout (used for "retry sector"). */
    public static Ship fromLoadout(Map<Upgrade, Integer> loadout, int power, double hp, double x, double y) {
        Ship s = new Ship(x, y);
        for (Map.Entry<Upgrade, Integer> e : loadout.entrySet()) {
            for (int i = 0; i < e.getValue(); i++) s.addUpgrade(e.getKey());
        }
        s.weapon.power = Math.max(s.weapon.power, power);
        // restore the hull you started the sector with (min 40), so restarting is never a free heal
        s.hp = Math.min(s.maxHp, Math.max(40, hp));
        return s;
    }

    public double magnetRadius() { return magnet ? 340 : 95; }

    private double shieldRecharge() { return level(Upgrade.SHIELD) >= 2 ? 6 : 9; }

    public void resetForSector(double nx, double ny) {
        x = nx; y = ny; vx = vy = 0; angle = -Math.PI / 2; invuln = 1.2; dashCd = 0; dashTime = 0;
        dead = false;
        shield = shieldMax;
    }

    public void update(World w, Controls c, double dt) {
        engineT += dt;
        if (invuln > 0) invuln -= dt;
        if (dashCd > 0) dashCd -= dt;
        if (hurtFlash > 0) hurtFlash -= dt;
        for (int i = 0; i < gl.length; i++) if (gl[i] > 0) gl[i] -= dt;

        double mx = c.moveX(), my = c.moveY();
        double ml = Math.hypot(mx, my);
        if (ml > 1) { mx /= ml; my /= ml; ml = 1; }
        double accel = 1750 * speedMul;
        if (dashTime > 0) {
            dashTime -= dt;
            gx[gi] = x; gy[gi] = y; ga[gi] = angle; gl[gi] = 0.25; gi = (gi + 1) % gx.length;
        } else {
            vx += mx * accel * dt;
            vy += my * accel * dt;
        }
        double drag = Math.exp(-(dashTime > 0 ? 0.6 : 2.7) * dt);
        vx *= drag; vy *= drag;
        double max = dashTime > 0 ? 1250 : 410 * speedMul;
        double sp = Math.hypot(vx, vy);
        if (sp > max) { vx *= max / sp; vy *= max / sp; }
        thrust = Art.approach(thrust, ml, dt * 6);

        if (c.dash() && dashCd <= 0) dash(w, ml > 0.1 ? Math.atan2(my, mx) : angle);

        x += vx * dt;
        y += vy * dt;
        double fx0 = Field.x0(), fx1 = Field.x1(), fy0 = Field.y0(), fy1 = Field.y1();
        if (x < fx0 + r) { x = fx0 + r; vx = Math.abs(vx) * 0.4; }
        if (x > fx1 - r) { x = fx1 - r; vx = -Math.abs(vx) * 0.4; }
        if (y < fy0 + r) { y = fy0 + r; vy = Math.abs(vy) * 0.4; }
        if (y > fy1 - r) { y = fy1 - r; vy = -Math.abs(vy) * 0.4; }

        double target = Math.atan2(c.aimY() - y, c.aimX() - x);
        angle = Art.angleApproach(angle, target, dt * 24);

        double ca = Math.cos(angle), sa = Math.sin(angle);
        if (ml > 0.1 || dashTime > 0) {
            double back = angle + Math.PI;
            for (double[] e : Models.ENGINES) {
                double ex = x + ca * (e[0] - 1) - sa * e[1], ey = y + sa * (e[0] - 1) + ca * e[1];
                if (Art.RNG.nextDouble() < 0.45) {
                    double a = back + Art.rand(-0.18, 0.18);
                    double v = Art.rand(160, 300);
                    w.fx.add(Particles.DOT, ex, ey, Math.cos(a) * v + vx * 0.3, Math.sin(a) * v + vy * 0.3,
                            Art.rand(0.08, 0.2), 1.6, Art.mix(Art.hex(0xBFE2FF), Art.CYAN, Art.RNG.nextDouble()), 3);
                }
            }
        }
        // RCS: attitude thrusters puff when the hull swings hard
        turnRate = Art.wrapAngle(angle - prevAngle) / Math.max(1e-4, dt);
        prevAngle = angle;
        if (Math.abs(turnRate) > 5 && Art.RNG.nextDouble() < Math.min(0.8, Math.abs(turnRate) * 0.04)) {
            int side = turnRate > 0 ? -1 : 1;           // nose thrusters fire against the turn
            rcsPuff(w, RCS[side < 0 ? 0 : 1], side, ca, sa);
            rcsPuff(w, RCS[side < 0 ? 3 : 2], -side, ca, sa);
        }

        weapon.update(w, this, dt, c.fire());

        if (drones > 0) {
            droneAngle += dt * 2.4;
            droneCd -= dt;
            if (droneCd <= 0) {
                Target t = w.nearestHostile(x, y, 560);
                if (t != null) {
                    droneCd = 0.34;
                    for (int k = 0; k < drones; k++) {
                        double da = droneAngle + k * Math.PI * 2 / drones;
                        double dx = x + Math.cos(da) * 34, dy = y + Math.sin(da) * 34;
                        double a = Math.atan2(t.y - dy, t.x - dx);
                        w.addPBullet(Bullet.player(dx, dy, Math.cos(a) * 900, Math.sin(a) * 900,
                                0.7 * weapon.dmgMul, 0, 0, Art.GREEN, 2.4));
                    }
                } else {
                    droneCd = 0.1;
                }
            }
        }

        if (shield < shieldMax) {
            shieldTimer -= dt;
            if (shieldTimer <= 0) {
                shield++;
                shieldTimer = shieldRecharge();
                w.fx.ring(x, y, 34, 0.4, Art.CYAN, 2);
                w.sfx("shield", 0.3, 0.1);
            }
        }
    }

    private void dash(World w, double dir) {
        dashTime = 0.16;
        dashCd = 1.05 * dashCdMul;
        invuln = Math.max(invuln, 0.32);
        vx = Math.cos(dir) * 1150;
        vy = Math.sin(dir) * 1150;
        w.sfx("dash", 0.5, 0.05);
        w.fx.cone(Particles.SPARK, x, y, dir + Math.PI, 0.6, 14, 150, 420, 0.2, 0.4, 1.6, Art.CYAN, 4);
        w.fx.ring(x, y, 30, 0.25, Art.CYAN, 2);
        double ca = Math.cos(angle), sa = Math.sin(angle);
        for (int i = 0; i < RCS.length; i++) {
            double[] p = RCS[i];
            for (int k = 0; k < 2; k++) rcsPuff(w, p, p[1] < 0 ? -1 : 1, ca, sa);
        }
        if (nova > 0) {
            double rad = 110 + 55 * nova;
            w.novaBlast(x, y, rad, (2.5 + 2.5 * nova) * weapon.dmgMul);
        }
    }

    public void damage(World w, double amount) {
        if (god || invuln > 0 || dead || w.phase == World.Phase.DEAD) return;
        if (shield > 0) {
            shield--;
            shieldTimer = shieldRecharge();
            invuln = 0.7;
            w.fx.ring(x, y, 70, 0.5, Art.CYAN, 4);
            w.fx.burst(Particles.SPARK, x, y, 16, 120, 380, 0.2, 0.45, 1.6, Art.CYAN, 4);
            w.sfx("shield", 0.7, 0.05);
            w.shake(6);
            return;
        }
        hp -= amount;
        invuln = 0.8;
        hurtFlash = 0.25;
        w.damageFlash = 0.5;
        w.shake(9 + amount * 0.35);
        w.sfx("hurt", 0.75, 0.05);
        w.hitStop(0.05);
        w.fx.burst(Particles.SPARK, x, y, 20, 120, 420, 0.2, 0.5, 1.8, Art.ORANGE, 4);
        w.stats.damageTaken += amount;
        w.breakCombo();
        if (hp <= 0) {
            hp = 0;
            w.playerDied();
        }
    }

    private void rcsPuff(World w, double[] p, int side, double ca, double sa) {
        double px = x + ca * p[0] - sa * p[1], py = y + sa * p[0] + ca * p[1];
        double dx = -sa * side, dy = ca * side; // outward, perpendicular to the hull
        double v = Art.rand(90, 160);
        w.fx.add(Particles.SMOKE, px, py, dx * v + vx * 0.5, dy * v + vy * 0.5, Art.rand(0.18, 0.3), Art.rand(2.2, 3.4), RCS_PUFF, 7);
        w.fx.add(Particles.DOT, px, py, dx * v * 1.4 + vx * 0.5, dy * v * 1.4 + vy * 0.5, 0.07, 1.3, Color.WHITE, 6);
    }

    public void heal(double amount) { hp = Math.min(maxHp, hp + amount); }

    // read-only views for the GPU renderer (G3Actors)
    public int ghostCount() { return gx.length; }
    public double ghostX(int i) { return gx[i]; }
    public double ghostY(int i) { return gy[i]; }
    public double ghostA(int i) { return ga[i]; }
    public double ghostLife(int i) { return gl[i]; }
    public double turnRate() { return turnRate; }

    @Override
    public void update(World w, double dt) { /* driven by update(World, Controls, double) */ }

    /** Draws the hull alone (title/icon use); returns false while the sprite is still baking. */
    static boolean drawHull(Graphics2D g, double x, double y, double ang, double emis) {
        Sprites.Set set = Assets.ship;
        return set != null && set.draw(g, x, y, ang, 1, emis, 0);
    }

    @Override
    public void draw(Graphics2D g, World w) {
        if (dead) return;
        Composite oc = g.getComposite();
        Sprites.Set set = Assets.ship;
        boolean ready = set != null && set.any();
        // dash afterimages: white silhouettes
        if (ready) {
            for (int i = 0; i < gx.length; i++) {
                if (gl[i] <= 0) continue;
                Art.alpha(g, gl[i] / 0.25 * 0.35);
                set.drawWhite(g, gx[i], gy[i], ga[i]);
            }
        }
        g.setComposite(oc);
        // escort drones
        for (int k = 0; k < drones; k++) {
            double da = droneAngle + k * Math.PI * 2 / drones;
            double dx = x + Math.cos(da) * 34, dy = y + Math.sin(da) * 34;
            Art.glow(g, dx, dy, 13, Art.GREEN, 0.5);
            Sprites.Set o = Assets.orbiter;
            if (o == null || !o.draw(g, dx, dy, 0, 1, 0, 0)) {
                g.setColor(Art.hex(0x1d3a2a));
                g.fill(new Ellipse2D.Double(dx - 5, dy - 5, 10, 10));
            }
        }

        boolean blink = invuln > 0 && dashTime <= 0 && ((int) (invuln * 18)) % 2 == 0;
        // methane plumes: length, brightness and shock diamonds scale with thrust
        double ca = Math.cos(angle), sa = Math.sin(angle);
        double th = Math.min(1, thrust + (dashTime > 0 ? 1 : 0));
        double flick = 0.93 + 0.07 * Math.sin(engineT * 70) + Art.rand(-0.04, 0.04);
        int level = (int) Math.round(th * (Fx.PLUME_LEVELS - 1));
        java.awt.image.BufferedImage plume = Fx.plume(level);
        AffineTransform at = g.getTransform();
        if (blink) Art.alpha(g, 0.35);
        for (double[] e : Models.ENGINES) {
            double ex = x + ca * e[0] - sa * e[1], ey = y + sa * e[0] + ca * e[1];
            Art.glow(g, ex, ey, 7 + th * 9, PLUME_GLOW, (0.35 + 0.4 * th) * (blink ? 0.35 : 1));
            g.translate(ex, ey);
            g.rotate(angle);
            g.scale(flick, 0.9 + 0.1 * flick);
            g.drawImage(plume, -Fx.PLUME_LEN + 1, -Fx.PLUME_H / 2, null);
            g.setTransform(at);
        }
        double kick = -weapon.recoilKick * 1.5;
        double emis = 0.35 + 0.65 * th;
        if (!ready || !set.draw(g, x + ca * kick, y + sa * kick, angle, 1, emis, hurtFlash > 0 ? hurtFlash / 0.25 : 0)) {
            // fallback while the first frame bakes: a soft silhouette
            g.translate(x, y);
            g.rotate(angle);
            g.setColor(Art.hex(0xb8c0cc));
            g.fill(new RoundRectangle2D.Double(-24, -7.5, 50, 15, 15, 15));
            g.setTransform(at);
        }
        g.setComposite(oc);

        if (shield > 0) {
            double p = 0.5 + 0.5 * Math.sin(engineT * 3);
            int ph = (int) (engineT * 2.5) % 4;
            Art.alpha(g, 0.55 + 0.25 * p);
            Sprites.blit(g, Fx.shield(ph), x - Fx.SHIELD_S / 2.0, y - Fx.SHIELD_S / 2.0);
            g.setComposite(oc);
        }
        if (dashCd > 0) {
            double frac = 1 - dashCd / (1.05 * dashCdMul);
            g.setColor(Art.alpha(Art.CYAN, 0.35));
            g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(new Arc2D.Double(x - 30, y - 30, 60, 60, 90, -360 * frac, Arc2D.OPEN));
        }
    }

}
