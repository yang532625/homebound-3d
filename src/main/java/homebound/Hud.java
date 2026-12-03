package homebound;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;

/**
 * In-game heads-up display, drawn as a quiet holographic layer at the frame's edges: hull and weapon (top left),
 * leg and wave track (top centre), score and chain (top right), distance home and signal delay (bottom right), the
 * scan card (bottom left), the boss bar and wave banners. Large surfaces (scrim, vignette, flashes) are GPU quads
 * via {@link UIFx}; every string comes from the {@link UIText} cache.
 */
public final class Hud {
    private static final BufferedImage RED_VIGNETTE = vignette(new Color(255, 30, 60), 0.85);
    private static final Color DANGER_TINT = new Color(255, 30, 60), FLASH_TINT = new Color(255, 236, 214);

    static BufferedImage vignette(Color c, double strength) {
        BufferedImage img = Art.image(Art.W / 4, Art.H / 4);
        int w = img.getWidth(), h = img.getHeight();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double dx = (x - w / 2.0) / (w / 2.0), dy = (y - h / 2.0) / (h / 2.0);
                double d = Math.sqrt(dx * dx * 0.8 + dy * dy);
                double a = Art.clamp((d - 0.55) / 0.75, 0, 1);
                a = a * a * strength;
                img.setRGB(x, y, ((int) (a * 255) << 24) | (c.getRGB() & 0xFFFFFF));
            }
        }
        return img;
    }

    /** UI-only smoothing (never fed back to the game): the hull bar's damage trail and the HUD's entrance. */
    private double hullTrail = -1, lastT, shown;
    private World lastWorld;

    /** Base opacity of this frame's HUD (the composite alpha draw() was called with). */
    private double ba = 1;
    /** This frame's outward HUD shift (logical px, {@link ViewExtent#hudX} / {@link ViewExtent#hudY}). */
    private double hx, hy;

    public void draw(Graphics2D g, World w, double t) {
        Composite oc = g.getComposite();
        ba = oc instanceof AlphaComposite ac0 ? ac0.getAlpha() : 1;
        Ship s = w.ship;
        double dt = Art.clamp(t - lastT, 0, 0.1);
        lastT = t;
        if (w != lastWorld) { lastWorld = w; hullTrail = s.hp; shown = 0; }
        shown = Math.min(1, shown + dt / 0.6);
        hullTrail = hullTrail < s.hp ? s.hp : Art.approach(hullTrail, s.hp, dt * Math.max(8, (hullTrail - s.hp) * 2.5));

        // damage / low-hull vignette
        double low = s.hp < s.maxHp * 0.3 && !s.dead ? 0.35 + 0.25 * Math.sin(t * 6) : 0;
        double red = Math.max(low, Math.max(0, w.damageFlash) * 1.6);
        if (red > 0.01 && UIFx.enabled) UIFx.vignette(DANGER_TINT, Math.min(1, red) * 0.85 * ba);
        else if (red > 0.01) {
            Art.alpha(g, Math.min(1, red));
            g.drawImage(RED_VIGNETTE, 0, 0, Art.W, Art.H, null);
            g.setComposite(oc);
        }
        // the boss-kill flash is light added to the scene under the HUD: warm, short, never a grey veil over it
        if (w.whiteFlash > 0 && UIFx.enabled) {
            double f = Math.min(1, w.whiteFlash);
            UIFx.add(FLASH_TINT, f * 0.30);
            if (w.boss != null) UIFx.glow(w.boss.x, w.boss.y, 520, FLASH_TINT, f * 0.55);
        }

        // wide / tall screens: the corner readouts sit at the real screen edges, outside the 16:9 play frame
        hx = ViewExtent.hudX();
        hy = ViewExtent.hudY();
        // soft scrims so HUD text stays legible over bright nebula and passing rocks
        UIKit.vgrad(g, 0, -hy, Art.W, 120, Art.INK, 0.55 * ba, Art.INK, 0);
        UIKit.vgrad(g, Art.W - 520 + hx, Art.H - 110 + hy, 520, 110, Art.INK, 0, Art.INK, 0.45 * ba);

        double e = Art.easeOutCubic(shown);
        Art.alpha(g, e * ba);
        AffineTransform at = g.getTransform();
        g.translate(-hx, -hy - (1 - e) * 10);
        drawHull(g, s, t);
        drawWeapon(g, s, t);
        g.translate(2 * hx, 0);
        drawScore(g, w, t);
        g.translate(-hx, 0);
        drawProgress(g, w, t);
        g.setTransform(at);
        g.setComposite(oc);
        if (w.boss != null && !w.boss.dead) {
            g.translate(0, -hy); // the bar stays with the top HUD, above the crown, on tall screens
            drawBossBar(g, w.boss, t);
            g.setTransform(at);
        }
        // behind a modal screen (ba < 0.5) only the core readouts stay
        if (ba >= 0.5) {
            drawBanner(g, w);
            Art.alpha(g, e * ba);
            g.translate(hx, hy);
            drawHome(g, w, t);
            g.setComposite(oc);
            g.translate(-2 * hx, 0);
            drawScanCard(g, w, t);
            g.setTransform(at);
        }

        if (w.whiteFlash > 0 && !UIFx.enabled) {
            Art.alpha(g, Math.min(1, w.whiteFlash) * 0.5);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, Art.W, Art.H);
        }
        g.setComposite(oc);
    }

    private static void label(Graphics2D g, String s, double x, double y, int align) {
        g.setFont(Art.font(Font.BOLD, 10.5f, 0.32f));
        g.setColor(Art.alpha(Art.MUTED, 0.9));
        Art.text(g, s, x, y, align);
    }

    // ------------------------------------------------------------------ hull + weapon (top left)
    private static final int SEGS = 20;

    private void drawHull(Graphics2D g, Ship s, double t) {
        double x = 28, y = 28, bw = 252, bh = 7;
        double frac = Art.clamp(s.hp / s.maxHp, 0, 1), trail = Art.clamp(hullTrail / s.maxHp, 0, 1);
        boolean crit = frac < 0.3;
        label(g, "HULL", x, y, -1);
        g.setFont(Art.font(Font.BOLD, 15f, 0.04f));
        String hp = String.valueOf((int) Math.ceil(s.hp));
        String max = " / " + (int) s.maxHp;
        g.setFont(Art.font(Font.BOLD, 10.5f, 0.1f));
        double mw = Art.width(g, max);
        g.setColor(Art.alpha(Art.MUTED, 0.8));
        Art.text(g, max, x + bw, y + 0.5, 1);
        g.setFont(Art.font(Font.BOLD, 15f, 0.04f));
        g.setColor(crit ? Art.mix(Art.RED, Color.WHITE, 0.5 + 0.5 * Math.sin(t * 8)) : Color.WHITE);
        Art.text(g, hp, x + bw - mw, y + 1, 1);

        // segmented bar: slanted cells, cool gradient (hot when critical), a white trail where hull was just lost
        double gap = 2.5, cw = (bw - gap * (SEGS - 1)) / SEGS, by = y + 9;
        Color c1 = crit ? Art.RED : Art.GREEN, c2 = crit ? Art.ORANGE : Art.CYAN;
        for (int i = 0; i < SEGS; i++) {
            double sx = x + i * (cw + gap);
            double f0 = i / (double) SEGS, f1 = (i + 1) / (double) SEGS;
            Path2D cell = cell(sx, by, cw, bh);
            g.setColor(Art.alpha(Color.WHITE, 0.09));
            g.fill(cell);
            double fill = Art.clamp((frac - f0) / (f1 - f0), 0, 1);
            double tr = Art.clamp((trail - f0) / (f1 - f0), 0, 1);
            if (tr > fill) {
                g.setColor(Art.alpha(Color.WHITE, 0.75));
                g.fill(cell(sx + cw * fill, by, cw * (tr - fill), bh));
            }
            if (fill > 0) {
                g.setColor(Art.mix(c1, c2, (f0 + f1) / 2));
                g.fill(cell(sx, by, cw * fill, bh));
            }
        }
        if (frac > 0) Art.glow(g, x + bw * frac, by + bh / 2, 16, c2, 0.45);
        // shield cells
        for (int i = 0; i < s.shieldMax; i++) {
            double px = x + bw + 18 + i * 17, py = by + bh / 2;
            Path2D hex = new Path2D.Double();
            for (int k = 0; k < 6; k++) {
                double a = k * Math.PI / 3 + Math.PI / 6;
                if (k == 0) hex.moveTo(px + Math.cos(a) * 6.5, py + Math.sin(a) * 6.5); else hex.lineTo(px + Math.cos(a) * 6.5, py + Math.sin(a) * 6.5);
            }
            hex.closePath();
            if (i < s.shield) {
                Art.glow(g, px, py, 13, Art.CYAN, 0.5);
                g.setColor(Art.CYAN);
                g.fill(hex);
            } else {
                g.setColor(Art.alpha(Art.CYAN, 0.35));
                g.setStroke(new BasicStroke(1.1f));
                g.draw(hex);
            }
        }
    }

    /** A slanted bar cell. */
    private static Path2D cell(double x, double y, double w, double h) {
        double k = Math.min(2.5, w);
        Path2D p = new Path2D.Double();
        p.moveTo(x + k, y); p.lineTo(x + w + k, y); p.lineTo(x + w, y + h); p.lineTo(x, y + h); p.closePath();
        return p;
    }

    private void drawWeapon(Graphics2D g, Ship s, double t) {
        double x = 28, y = 66;
        Weapon wp = s.weapon;
        label(g, "WEAPON", x, y, -1);
        g.setFont(Art.font(Font.BOLD, 12.5f, 0.12f));
        g.setColor(wp.color());
        Art.text(g, wp.name(), x + 74, y + 0.5, -1);
        if (wp.overdrive > 0) {
            double nx = x + 74 + Art.width(g, wp.name()) + 12;
            g.setFont(Art.font(Font.BOLD, 10.5f, 0.3f));
            g.setColor(((int) (t * 8)) % 2 == 0 ? Art.GOLD : Color.WHITE);
            Art.text(g, "OVERDRIVE " + (int) Math.ceil(wp.overdrive), nx, y, -1);
        }
        // power tiers: five slanted chips in the tier colours
        for (int i = 0; i < Weapon.MAX_POWER; i++) {
            double px = x + i * 27, py = y + 9;
            Path2D chip = cell(px, py, 22, 5);
            if (i < wp.power) {
                Color c = Weapon.COLORS[i];
                Art.glow(g, px + 12, py + 3, 12, c, 0.4);
                g.setColor(c);
            } else g.setColor(Art.alpha(Color.WHITE, 0.1));
            g.fill(chip);
        }
        // collected upgrades: a compact row of icons
        double ix = x + 10;
        for (Upgrade u : Upgrade.values()) {
            int lv = s.level(u);
            if (lv == 0 || u == Upgrade.POWER) continue;
            Composite oc = g.getComposite();
            g.setColor(Art.alpha(u.color(), 0.12));
            g.fill(new Ellipse2D.Double(ix - 12, y + 26, 24, 24));
            g.setColor(Art.alpha(u.color(), 0.35));
            g.setStroke(new BasicStroke(1f));
            g.draw(new Ellipse2D.Double(ix - 12, y + 26, 24, 24));
            u.drawIcon(g, ix, y + 38, 12, t);
            g.setComposite(oc);
            if (lv > 1) {
                g.setFont(Art.font(Font.BOLD, 10f));
                g.setColor(Color.WHITE);
                Art.text(g, "" + lv, ix + 10, y + 52, -1);
            }
            ix += 32;
        }
    }

    // ------------------------------------------------------------------ score + chain (top right)
    private void drawScore(Graphics2D g, World w, double t) {
        double x = Art.W - 28, y = 58;
        String digits = String.format("%08d", (long) w.displayScore);
        int lead = 0;
        while (lead < digits.length() - 1 && digits.charAt(lead) == '0') lead++;
        g.setFont(Art.font(Font.BOLD, 32f, 0.06f));
        double total = Art.width(g, digits);
        String dim = digits.substring(0, lead), bright = digits.substring(lead);
        g.setColor(Art.alpha(Color.WHITE, 0.14));
        Art.text(g, dim, x - total, y, -1);
        Art.glowText(g, bright, x, y, 1, Color.WHITE, Art.CYAN, 2.5);
        label(g, "SCORE", x, y - 32, 1);
        if (w.combo >= 2) {
            double m = w.multiplier();
            double pop = 1 + Math.max(0, w.comboTimer - 2.2) * 2;
            Color c = m >= 4 ? Art.PINK : m >= 2.5 ? Art.GOLD : Art.CYAN;
            g.setFont(Art.font(Font.BOLD, (float) (19 * pop), 0.04f));
            Art.glowText(g, String.format("x%.1f", m), x, y + 29, 1, c, c, 2.5);
            g.setFont(Art.font(Font.BOLD, 10.5f, 0.3f));
            g.setColor(Art.alpha(Art.MUTED, 0.9));
            Art.text(g, w.combo + " CHAIN", x - 62, y + 27, 1);
            double frac = Art.clamp(w.comboTimer / 2.4, 0, 1);
            g.setColor(Art.alpha(Color.WHITE, 0.08));
            g.fill(new Rectangle2D.Double(x - 150, y + 37, 150, 2));
            g.setColor(Art.alpha(c, 0.9));
            g.fill(new Rectangle2D.Double(x - 150 * frac, y + 37, 150 * frac, 2));
        }
    }

    // ------------------------------------------------------------------ leg + wave track (top centre)
    private void drawProgress(Graphics2D g, World w, double t) {
        double cx = Art.W / 2.0, y = 28;
        g.setFont(Art.font(Font.BOLD, 10.5f, 0.36f));
        g.setColor(Art.alpha(Art.MUTED, 0.9));
        Art.text(g, w.level.code + "   ·   " + w.level.name, cx, y, 0);
        if (w.wave < 0) return;
        if (w.level.endless) {
            g.setFont(Art.font(Font.BOLD, 14f, 0.18f));
            g.setColor(Art.PAPER);
            Art.text(g, "WAVE " + (w.wave + 1), cx, y + 22, 0);
        } else {
            int n = w.level.waveCount();
            double gap = 34, x0 = cx - (n - 1) * gap / 2, ny = y + 15;
            double done = Math.min(n - 1, w.wave + (w.phase == World.Phase.CLEARED ? 1 : 0));
            // the track: dim rail, lit up to the current wave
            g.setColor(Art.alpha(Color.WHITE, 0.12));
            g.fill(new Rectangle2D.Double(x0, ny - 0.5, gap * (n - 1), 1));
            g.setColor(Art.alpha(Art.CYAN, 0.7));
            g.fill(new Rectangle2D.Double(x0, ny - 0.5, gap * Math.max(0, Math.min(w.wave, n - 1)), 1));
            for (int i = 0; i < n; i++) {
                double px = x0 + i * gap;
                boolean boss = w.level.isBossWave(i);
                Color c = boss ? Art.RED : Art.CYAN;
                boolean past = i < w.wave || (i == w.wave && w.phase == World.Phase.CLEARED);
                Shape node = boss ? diamond(px, ny, 5.5) : new Ellipse2D.Double(px - 3.5, ny - 3.5, 7, 7);
                if (past) {
                    g.setColor(c);
                    g.fill(node);
                } else if (i == w.wave) {
                    double p = 0.5 + 0.5 * Math.sin(t * 4);
                    Art.glow(g, px, ny, 14, c, 0.5 + 0.2 * p);
                    g.setColor(Color.WHITE);
                    g.fill(boss ? diamond(px, ny, 6) : new Ellipse2D.Double(px - 4.5, ny - 4.5, 9, 9));
                    g.setColor(Art.alpha(c, 0.5 * (1 - p)));
                    g.setStroke(new BasicStroke(1f));
                    double rr = 7 + 4 * p;
                    g.draw(new Ellipse2D.Double(px - rr, ny - rr, rr * 2, rr * 2));
                } else {
                    g.setColor(Art.INK);
                    g.fill(node);
                    g.setColor(Art.alpha(c, 0.6));
                    g.setStroke(new BasicStroke(1.2f));
                    g.draw(node);
                }
            }
            if (done < 0) done = 0;
        }
        if (w.phase == World.Phase.FIGHT && w.hostileCount() > 0 && (w.boss == null || w.boss.dead)) {
            g.setFont(Art.font(Font.BOLD, 10.5f, 0.32f));
            g.setColor(Art.alpha(Art.MUTED, 0.85));
            Art.text(g, "HOSTILES  " + w.hostileCount(), cx, y + 40, 0);
        }
    }

    private static Path2D diamond(double x, double y, double r) {
        Path2D p = new Path2D.Double();
        p.moveTo(x, y - r); p.lineTo(x + r, y); p.lineTo(x, y + r); p.lineTo(x - r, y); p.closePath();
        return p;
    }

    // ------------------------------------------------------------------ boss
    private void drawBossBar(Graphics2D g, Boss b, double t) {
        // lives at the top, next to the boss, so it never covers the player's dodge space
        double bw = 520, x = (Art.W - bw) / 2, y = 96;
        // fade back when the crown rises under the bar, so its body and shots stay visible
        Composite oc0 = g.getComposite();
        Art.alpha(g, (b.y - b.r < 116 - hy ? 0.35 : 1) * ba);
        g.setFont(Art.font(Font.BOLD, 12f, 0.5f));
        Art.glowText(g, Boss.NAME, Art.W / 2.0, y - 11, 0, Art.PAPER, b.coreColor(), 3);
        double ghost = Art.clamp(b.displayHp / b.maxHp, 0, 1), frac = Art.clamp(b.hp / b.maxHp, 0, 1);
        g.setColor(Art.alpha(Art.INK, 0.7));
        g.fill(new Rectangle2D.Double(x - 2, y - 2, bw + 4, 10));
        g.setColor(Art.alpha(Color.WHITE, 0.55));
        g.fill(new Rectangle2D.Double(x, y, bw * ghost, 6));
        g.setPaint(new GradientPaint((float) x, 0, Art.RED, (float) (x + bw), 0, Art.GOLD));
        g.fill(new Rectangle2D.Double(x, y, bw * frac, 6));
        Art.glow(g, x + bw * frac, y + 3, 18, b.coreColor(), 0.5);
        g.setColor(Art.alpha(Art.INK, 0.9));
        g.fill(new Rectangle2D.Double(x + bw * 0.33 - 1, y - 3, 2, 12));
        g.fill(new Rectangle2D.Double(x + bw * 0.66 - 1, y - 3, 2, 12));
        UIKit.brackets(g, x - 6, y - 6, bw + 12, 18, 5, Art.alpha(b.coreColor(), 0.7), 1.2f);
        g.setComposite(oc0);
    }

    // ------------------------------------------------------------------ distance home (bottom right)
    /** Bottom-right: real distance home and the one-way radio delay to Houston, with a travelling signal pulse. */
    private void drawHome(Graphics2D g, World w, double t) {
        Bodies.Body b = w.bg.body();
        if (b == null || w.attract) return;
        double shownKm = w.homeKm > 0 ? w.homeKm : Math.max(1, Bodies.kmToEarth(b));
        double x = Art.W - 28, y = Art.H - 24;
        String delay = Bodies.lightDelay(shownKm);
        // signal delay row: label, a dotted link with a pulse running home, the delay
        g.setFont(Art.font(Font.BOLD, 12f, 0.12f));
        g.setColor(Art.PAPER);
        double dw = Art.width(g, delay);
        Art.text(g, delay, x, y, 1);
        double lx1 = x - dw - 12, lx0 = lx1 - 44;
        g.setColor(Art.alpha(Art.CYAN, 0.28));
        for (double dx = lx0; dx < lx1; dx += 4) g.fill(new Rectangle2D.Double(dx, y - 4.5, 2, 1));
        double p = (t * 0.6) % 1.0;
        double px = lx0 + (lx1 - lx0) * p;
        Art.glow(g, px, y - 4, 8, Art.CYAN, 0.8 * Math.sin(p * Math.PI));
        g.setColor(Art.alpha(Color.WHITE, Math.sin(p * Math.PI)));
        g.fill(new Ellipse2D.Double(px - 1.5, y - 5.5, 3, 3));
        label(g, "SIGNAL DELAY TO HOUSTON", lx0 - 10, y, 1);
        // distance
        label(g, "FROM HOME", x, y - 22.5, 1);
        double fw = Art.width(g, "FROM HOME");
        g.setFont(Art.font(Font.BOLD, 17f, 0.1f));
        Art.glowText(g, Bodies.formatKm(shownKm), x - fw - 10, y - 22, 1, Color.WHITE, Art.CYAN, 2);
        // waypoint tag
        g.setFont(Art.font(Font.BOLD, 10.5f, 0.36f));
        g.setColor(Art.alpha(Art.CYAN, 0.95));
        Art.text(g, "PASSING  " + b.name, x, y - 48, 1);
        double tw = Art.width(g, "PASSING  " + b.name);
        g.setColor(Art.alpha(Art.CYAN, 0.5));
        g.fill(new Rectangle2D.Double(x - tw - 34, y - 52.5, 24, 1));
    }

    static java.util.List<String> wrap(Graphics2D g, String s, double width) {
        java.util.List<String> out = new java.util.ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : s.split(" ")) {
            String test = line.length() == 0 ? word : line + " " + word;
            if (Art.width(g, test) > width && line.length() > 0) { out.add(line.toString()); line = new StringBuilder(word); }
            else line = new StringBuilder(test);
        }
        if (line.length() > 0) out.add(line.toString());
        return out;
    }

    // ------------------------------------------------------------------ scan card (bottom left)
    private double cardFade = 1;
    private long lastFade;

    private void drawScanCard(Graphics2D g, World w, double t) {
        Bodies.Body b = w.scanBody;
        double st = w.scanT, dur = 8;
        if (b == null || st < 0 || st > dur) return;
        double in = Art.easeOutCubic(Math.min(1, st / 0.45)), out = st > dur - 0.5 ? (dur - st) / 0.5 : 1;
        // ghost the card whenever the ship or enemy fire is underneath, so it never hides a threat
        // (the card is drawn shifted by (-hx, +hy) on wide or tall screens, so its footprint on the field shrinks)
        boolean busy = w.ship.x < 440 - hx && w.ship.y > Art.H - 300 + hy;
        for (Bullet eb : w.ebullets) if (eb.x < 420 - hx && eb.y > Art.H - 290 + hy) { busy = true; break; }
        long now = System.nanoTime();
        double fdt = lastFade == 0 ? 0 : Math.min(0.1, (now - lastFade) / 1e9);
        lastFade = now;
        cardFade = Art.approach(cardFade, busy ? 0.22 : 1, fdt * 5); // real time, not per frame
        double a = Math.min(in, out) * cardFade;
        drawCard(g, b, 24 - (1 - in) * 40, Art.H - 24, a, t, 1, true, 3, true);
    }

    private record CardKey(String id, int facts, boolean compact, int rows, boolean visited, double width) { }

    /** Text layout of a card, computed once per card and width. */
    private record CardLayout(double h, java.util.List<String> lines) { }

    private static final java.util.Map<CardKey, CardLayout> LAYOUTS = new java.util.HashMap<>();

    /**
     * A data card for a real body, anchored at its bottom-left corner. compact = the in-flight scan card (fewer
     * rows, one fact); otherwise the full archive sheet. Returns its height.
     */
    static double drawCard(Graphics2D g, Bodies.Body b, double x, double bottom, double a, double t, int factCount, boolean compact,
                           int maxRows, boolean visited) {
        return drawCard(g, b, x, bottom, a, t, factCount, compact, maxRows, visited, compact ? 380 : 560, true);
    }

    static double drawCard(Graphics2D g, Bodies.Body b, double x, double bottom, double a, double t, int factCount, boolean compact,
                           int maxRows, boolean visited, double w, boolean thumb) {
        if (a <= 0.01) return 0;
        int rows = Math.min(maxRows, b.stats.length);
        CardKey key = new CardKey(b.id, factCount, compact, rows, visited, w);
        CardLayout lay = LAYOUTS.computeIfAbsent(key, k -> {
            Font ff = Art.font(Font.PLAIN, compact ? 13.5f : 14.5f);
            Font of = g.getFont();
            g.setFont(ff);
            java.util.List<String> lines = new java.util.ArrayList<>();
            for (int i = 0; i < Math.min(factCount, b.facts.length); i++) {
                if (i > 0) lines.add("");
                lines.addAll(wrap(g, b.facts[i], w - 44));
            }
            g.setFont(of);
            double lh = compact ? 19 : 21;
            double h = (compact ? 100 : 112) + rows * (compact ? 21 : 26) + 18 + lines.size() * lh + 14;
            return new CardLayout(h, lines);
        });
        double h = lay.h, y = bottom - h;
        Composite oc = g.getComposite();
        float base = oc instanceof AlphaComposite ac ? ac.getAlpha() : 1f;
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) (base * a)));
        UICache.blitGpu(g, key, x, y, w, h, 8, cg -> paintCard(cg, b, w, h, lay.lines, compact, rows, visited));
        // live layer: the scan sweep and the turning globe
        double sweep = (t * 0.45) % 1.0;
        double sx = x + 4 + (w - 48) * sweep;
        g.setPaint(new GradientPaint((float) (sx - 36), 0, Art.alpha(Art.CYAN, 0), (float) sx, 0, Art.alpha(Art.CYAN, 0.08)));
        g.fill(new Rectangle2D.Double(sx - 36, y + 1, 36, h - 2));
        g.setColor(Art.alpha(Art.CYAN, 0.22));
        g.fill(new Rectangle2D.Double(sx, y + 1, 1, h - 2));
        if (thumb) Background.drawThumb(g, b.id, Game.iconRadius(b.id, compact ? 26 : 30), x + w - 46, y + 48);
        double blink = ((int) (t * 2.2)) % 2 == 0 ? 1 : 0.35;
        g.setColor(Art.alpha(visited ? Art.GREEN : Art.GOLD, blink));
        g.fill(new Ellipse2D.Double(x + 22, y + 24, 6, 6));
        g.setComposite(oc);
        return h;
    }

    private static void paintCard(Graphics2D g, Bodies.Body b, double w, double h, java.util.List<String> lines, boolean compact,
                                  int rows, boolean visited) {
        UIKit.glass(g, 0, 0, w, h, Art.CYAN, 1);
        g.setColor(Art.CYAN);
        g.fill(new Rectangle2D.Double(0, 22, 2, 34));
        g.setFont(Art.font(Font.BOLD, 10.5f, 0.36f));
        g.setColor(visited ? Art.CYAN : Art.GOLD);
        Art.text(g, visited ? "SCAN COMPLETE" : "ARCHIVE DATA  ·  NOT YET VISITED", 36, 31, -1);
        g.setFont(Art.font(Font.BOLD, compact ? 25f : 31f, 0.08f));
        g.setColor(Color.WHITE);
        Art.text(g, b.name, 21, compact ? 62 : 68, -1);
        g.setFont(Art.font(Font.BOLD, 10.5f, 0.3f));
        g.setColor(Art.GOLD);
        Art.text(g, b.kind, 22, compact ? 82 : 90, -1);
        double ry = compact ? 110 : 124;
        UIKit.hairline(g, 22, ry - 18, w - 44, Art.PAPER, 0.14);
        g.setFont(Art.font(Font.BOLD, 10.5f, 0.28f));
        double lw = 0;
        for (int i = 0; i < rows; i++) lw = Math.max(lw, Art.width(g, b.stats[i][0]));
        double vx = Math.max(compact ? 148 : 196, 22 + lw + 16);
        for (int i = 0; i < rows; i++) {
            g.setFont(Art.font(Font.BOLD, 10.5f, 0.28f));
            g.setColor(Art.alpha(Art.MUTED, 0.9));
            Art.text(g, b.stats[i][0], 22, ry, -1);
            g.setFont(Art.font(Font.BOLD, compact ? 13.5f : 15f, 0.02f));
            g.setColor(Art.PAPER);
            Art.text(g, b.stats[i][1], vx, ry + 0.5, -1);
            ry += compact ? 21 : 26;
        }
        ry += 4;
        UIKit.hairline(g, 22, ry - 8, w - 44, Art.GOLD, 0.3);
        g.setFont(Art.font(Font.PLAIN, compact ? 13.5f : 14.5f));
        g.setColor(Art.mix(Art.GOLD, Art.PAPER, 0.3));
        double lh = compact ? 19 : 21;
        for (String ln : lines) { Art.text(g, ln, 22, ry + 12, -1); ry += lh; }
    }

    // ------------------------------------------------------------------ banners
    private void drawBanner(Graphics2D g, World w) {
        double bt = w.bannerT, dur = 2.3;
        if (bt > dur || w.bannerText == null) return;
        Composite oc = g.getComposite();
        double in = Art.easeOutCubic(bt / 0.45), out = bt > dur - 0.5 ? 1 - (bt - (dur - 0.5)) / 0.5 : 1;
        double a = Math.min(in, out);
        double cy = Art.H * 0.4;
        a *= ba;
        // a soft shadow pool keeps the title legible over explosions and bright planets
        UIFx.radial(UIFx.UNDER, Art.W / 2.0, cy + 8, 460, 92, Art.INK, 0.5 * a);
        // two light rails open out from the centre, the title tightens its tracking as it lands
        Art.alpha(g, a);
        double sw = 720 * in;
        UIKit.hairline2(g, Art.W / 2.0 - sw / 2, cy - 46, sw, w.bannerColor, 0.8);
        UIKit.hairline2(g, Art.W / 2.0 - sw / 2, cy + 38, sw, w.bannerColor, 0.8);
        float track = (float) (0.6 - 0.36 * in);
        g.setFont(Art.font(Font.BOLD, 44f, Math.round(track * 20) / 20f));
        Art.glowText(g, w.bannerText, Art.W / 2.0, cy + 14, 0, Color.WHITE, w.bannerColor, 5);
        if (w.bannerSub != null) {
            Art.alpha(g, a * Art.clamp((bt - 0.2) / 0.4, 0, 1));
            g.setFont(Art.font(Font.BOLD, 12f, 0.34f));
            g.setColor(Art.alpha(Art.PAPER, 0.85));
            Art.text(g, w.bannerSub, Art.W / 2.0, cy + 66, 0);
        }
        g.setComposite(oc);
    }
}
