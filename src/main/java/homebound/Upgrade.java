package homebound;

import java.awt.*;
import java.awt.geom.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Upgrade cards offered after every wave. */
public enum Upgrade {
    POWER("Power Core", "Weapon power +1. More streams of fire, new colour.", 4, 0),
    RAPID("Rapid Cycler", "+25% fire rate.", 4, 0),
    HEAVY("Heavy Rounds", "+30% damage on every shot.", 4, 0),
    PIERCE("Phase Rounds", "Shots pass through +1 extra target.", 3, 0),
    RICOCHET("Ricochet", "Shots bounce off the edges of space.", 2, 0),
    SEEKER("Seeker Pods", "Launch homing missiles. More pods per level.", 3, 0),
    DRONE("Wing Drone", "An orbiting drone shoots the closest threat.", 2, 0),
    OVERCHARGE("Overcharge", "Bigger, faster shots and +15% damage.", 2, 0),
    SHIELD("Deflector", "A shield absorbs one hit, then recharges.", 2, 1),
    HULL("Hull Plating", "+25 max hull and a full repair.", 3, 1),
    THRUST("Ion Thrusters", "+15% speed. Dash recharges faster.", 2, 2),
    NOVA("Nova Dash", "Dashing releases a damaging shockwave.", 2, 2),
    MAGNET("Tractor Field", "Pickups fly to you from far away.", 1, 2);

    public static final String[] CATEGORY = {"OFFENSE", "DEFENSE", "UTILITY"};
    public static final Color[] CAT_COLOR = {Art.ORANGE, Art.CYAN, Art.GREEN};

    public final String title, desc;
    public final int max, cat;

    Upgrade(String title, String desc, int max, int cat) {
        this.title = title; this.desc = desc; this.max = max; this.cat = cat;
    }

    public Color color() { return CAT_COLOR[cat]; }

    public boolean available(Ship s) {
        if (this == POWER) return s.weapon.power < Weapon.MAX_POWER;
        return s.level(this) < max;
    }

    public void apply(Ship s) {
        Weapon w = s.weapon;
        switch (this) {
            case POWER -> w.power = Math.min(Weapon.MAX_POWER, w.power + 1);
            case RAPID -> w.rate *= 1.25;
            case HEAVY -> w.dmgMul *= 1.3;
            case PIERCE -> w.pierce++;
            case RICOCHET -> w.bounce++;
            case SEEKER -> w.missiles++;
            case DRONE -> s.drones++;
            case OVERCHARGE -> { w.sizeMul *= 1.3; w.speedMul *= 1.2; w.dmgMul *= 1.15; }
            case SHIELD -> { s.shieldMax++; s.shield = s.shieldMax; }
            case HULL -> { s.maxHp += 25; s.hp = s.maxHp; }
            case THRUST -> { s.speedMul *= 1.15; s.dashCdMul *= 0.75; }
            case NOVA -> s.nova++;
            case MAGNET -> s.magnet = true;
        }
    }

    /** Three distinct cards; at least one offensive so the gun keeps growing. */
    public static List<Upgrade> offer(Ship s, Random rnd) {
        List<Upgrade> pool = new ArrayList<>();
        List<Double> weights = new ArrayList<>();
        for (Upgrade u : values()) {
            if (!u.available(s)) continue;
            double wgt = u.cat == 0 ? 3 : 2;
            if (u == HULL && s.hp < s.maxHp * 0.5) wgt = 5;
            if (u == POWER) wgt = 4;
            pool.add(u);
            weights.add(wgt);
        }
        List<Upgrade> out = new ArrayList<>();
        while (out.size() < 3 && !pool.isEmpty()) {
            double total = 0;
            for (double d : weights) total += d;
            double pick = rnd.nextDouble() * total;
            int idx = 0;
            for (; idx < weights.size() - 1; idx++) { pick -= weights.get(idx); if (pick <= 0) break; }
            out.add(pool.remove(idx));
            weights.remove(idx);
        }
        boolean hasOffense = out.stream().anyMatch(u -> u.cat == 0);
        if (!hasOffense) {
            for (Upgrade u : values()) {
                if (u.cat == 0 && u.available(s) && !out.contains(u)) { out.set(0, u); break; }
            }
        }
        return out;
    }

    /** Procedural icon, centred on (cx, cy). */
    public void drawIcon(Graphics2D g, double cx, double cy, double sz, double t) {
        Color c = color();
        Art.glow(g, cx, cy, sz * 1.25, c, 0.35);
        Stroke os = g.getStroke();
        AffineTransform at = g.getTransform();
        g.translate(cx, cy);
        double u = sz / 30.0;
        g.scale(u, u);
        g.setColor(c);
        g.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        switch (this) {
            case POWER -> {
                for (int i = -1; i <= 1; i++) {
                    double ox = i * 9;
                    g.draw(new Line2D.Double(ox, 16, ox + i * 4, -14));
                }
                g.fill(new Ellipse2D.Double(-4, -22, 8, 8));
            }
            case RAPID -> {
                for (int i = -1; i <= 1; i++) {
                    double phase = ((t * 2 + i * 0.3) % 1) * 10;
                    g.draw(new Line2D.Double(-16 + phase, i * 9, -2 + phase, i * 9));
                }
            }
            case HEAVY -> {
                g.fill(new Ellipse2D.Double(-10, -10, 20, 20));
                g.draw(new Ellipse2D.Double(-17, -17, 34, 34));
            }
            case PIERCE -> {
                g.draw(new Ellipse2D.Double(-14, -8, 12, 12));
                g.draw(new Ellipse2D.Double(4, -8, 12, 12));
                g.draw(new Line2D.Double(-22, -2, 22, -2));
                g.draw(new Line2D.Double(16, -8, 22, -2));
                g.draw(new Line2D.Double(16, 4, 22, -2));
            }
            case RICOCHET -> {
                g.draw(new Line2D.Double(18, -20, 18, 20));
                Path2D p = new Path2D.Double();
                p.moveTo(-20, 14); p.lineTo(18, -2); p.lineTo(-14, -18);
                g.draw(p);
            }
            case SEEKER -> {
                Path2D p = new Path2D.Double();
                p.moveTo(-20, 16); p.curveTo(-16, -14, 8, -18, 18, -6);
                g.draw(p);
                g.fill(new Ellipse2D.Double(12, -12, 10, 10));
            }
            case DRONE -> {
                g.draw(new Ellipse2D.Double(-18, -18, 36, 36));
                g.fill(new Ellipse2D.Double(-5, -5, 10, 10));
                double a = t * 3;
                g.fill(new Ellipse2D.Double(Math.cos(a) * 18 - 4, Math.sin(a) * 18 - 4, 8, 8));
            }
            case OVERCHARGE -> {
                Path2D p = new Path2D.Double();
                p.moveTo(4, -22); p.lineTo(-10, 2); p.lineTo(0, 2); p.lineTo(-4, 22); p.lineTo(10, -4); p.lineTo(0, -4); p.closePath();
                g.fill(p);
            }
            case SHIELD -> {
                Path2D p = new Path2D.Double();
                p.moveTo(0, -20); p.lineTo(16, -12); p.lineTo(14, 6); p.lineTo(0, 20); p.lineTo(-14, 6); p.lineTo(-16, -12); p.closePath();
                g.draw(p);
                g.draw(new Line2D.Double(0, -10, 0, 10));
            }
            case HULL -> {
                g.draw(new RoundRectangle2D.Double(-17, -17, 34, 34, 8, 8));
                g.fill(new RoundRectangle2D.Double(-3, -11, 6, 22, 2, 2));
                g.fill(new RoundRectangle2D.Double(-11, -3, 22, 6, 2, 2));
            }
            case THRUST -> {
                for (int i = 0; i < 2; i++) {
                    double ox = -10 + i * 12;
                    Path2D p = new Path2D.Double();
                    p.moveTo(ox, -14); p.lineTo(ox + 12, 0); p.lineTo(ox, 14);
                    g.draw(p);
                }
            }
            case NOVA -> {
                double ph = (t * 1.5) % 1;
                for (int i = 0; i < 3; i++) {
                    double rr = 6 + ((i / 3.0 + ph) % 1) * 16;
                    g.draw(new Ellipse2D.Double(-rr, -rr, rr * 2, rr * 2));
                }
            }
            case MAGNET -> {
                Path2D p = new Path2D.Double();
                p.moveTo(-14, -16); p.lineTo(-14, 2); p.curveTo(-14, 20, 14, 20, 14, 2); p.lineTo(14, -16);
                g.setStroke(new BasicStroke(6f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
                g.draw(p);
                g.setColor(Color.WHITE);
                g.fill(new Rectangle2D.Double(-17, -18, 6, 5));
                g.fill(new Rectangle2D.Double(11, -18, 6, 5));
            }
        }
        g.setTransform(at);
        g.setStroke(os);
    }
}
