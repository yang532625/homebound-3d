package homebound;

import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/** All gameplay state for one sector: entities, waves, scoring, collisions and screen effects. */
public final class World {
    public enum Phase { IDLE, INTRO, FIGHT, CLEARED, DEAD }
    public enum Event { NONE, WAVE_CLEARED, LEVEL_CLEARED, PLAYER_DEAD }

    public static final class Stats {
        public int rocks, enemies, maxCombo;
        public double damageTaken, time;
    }

    private static final class FloatText {
        double x, y, t, life;
        String text;
        Color color;
        float size;
    }

    public final Particles fx = new Particles();
    public final Ship ship;
    public final List<Asteroid> rocks = new ArrayList<>();
    public final List<Enemy> foes = new ArrayList<>();
    public final List<Bullet> pbullets = new ArrayList<>(), ebullets = new ArrayList<>();
    public final List<Pickup> pickups = new ArrayList<>();
    private final List<Asteroid> newRocks = new ArrayList<>();
    private final List<Enemy> newFoes = new ArrayList<>();
    private final List<Bullet> newP = new ArrayList<>(), newE = new ArrayList<>();
    private final List<Pickup> newPickups = new ArrayList<>();
    private final List<Target> hostiles = new ArrayList<>();
    private final List<FloatText> texts = new ArrayList<>();

    public final Levels.Level level;
    public final Background bg;
    public final Stats stats = new Stats();
    public final boolean attract;
    public int wave = -1;
    private List<Levels.Entry> entries = new ArrayList<>();
    private double spawnT;
    public Boss boss;

    public Phase phase = Phase.IDLE;
    public double phaseT;
    public Event event = Event.NONE;

    public long score;
    public double displayScore;
    public int combo;
    public double comboTimer;
    private double powerPity;

    private double trauma, shakeX, shakeY, hitStop;
    public double damageFlash, whiteFlash, time;

    public String bannerText, bannerSub;
    public Color bannerColor = Color.WHITE;
    public double bannerT = 99;

    public World(Levels.Level level, Ship ship, long score, boolean attract) {
        this.level = level;
        this.ship = ship;
        this.score = score;
        this.displayScore = score;
        this.attract = attract;
        this.bg = new Background(Background.PALETTES[level.palette], level.palette * 977L + 41);
        bg.setBody(level.bodyFor(0), true);
    }

    /** The waypoint scan card: which body, and how long it has been shown. */
    /** Distance home in km, easing toward the current waypoint (log space: billions down to thousands). */
    public double homeKm = -1;

    private void easeHome(double dt) {
        Bodies.Body b = bg.body();
        if (b == null) return;
        double target = Math.max(1, Bodies.kmToEarth(b));
        if (homeKm <= 0) { homeKm = target; return; }
        double lk = Math.log(homeKm), lt = Math.log(target);
        homeKm = Math.exp(lk + (lt - lk) * Math.min(1, dt * 1.4));
        if (Math.abs(homeKm - target) < target * 0.001) homeKm = target;
    }

    public Bodies.Body scanBody;
    public double scanT = 99;
    private final java.util.Set<String> scanned = new java.util.HashSet<>();

    private void arriveAt(String id, boolean instant) {
        bg.setBody(id, instant);
        if (attract || scanned.contains(id)) return;
        scanned.add(id);
        scanBody = Bodies.get(id);
        scanT = instant ? 0 : -1.6; // the card waits until the body has swept into view
        Save.best("seen." + id, 1);
    }

    // ------------------------------------------------------------------ waves
    public void startWave(int idx) {
        wave = idx;
        arriveAt(level.bodyFor(idx), idx == 0);
        entries = level.entries(idx);
        // a bigger screen gets proportionally more rocks (by the square root of the field area, arriving over the same
        // time window), so it feels as full as 16:9; aliens home in on the ship and keep their counts
        double fill = Math.sqrt(Field.area());
        if (fill > 1.01) {
            for (int i = 0; i < entries.size(); i++) {
                Levels.Entry e = entries.get(i);
                if (!e.type.equals("rock") || e.count <= 0) continue;
                int n = (int) Math.round(e.count * fill);
                entries.set(i, new Levels.Entry(e.type, n, e.size, e.kind, e.at, e.interval * e.count / n));
            }
        }
        spawnT = 0;
        phase = Phase.INTRO;
        phaseT = 0;
        if (level.isBossWave(idx)) {
            banner("WARNING", "A massive signature is closing in", Art.RED);
            sfx("alarm", 0.7, 0.5);
        } else {
            String total = level.endless ? "" : " / " + level.waveCount();
            banner("WAVE " + (idx + 1) + total, level.code + "  ·  " + level.name, Color.WHITE);
        }
    }

    public boolean isLastWave() { return !level.endless && wave >= level.waveCount() - 1; }

    public void banner(String text, String sub, Color c) {
        bannerText = text; bannerSub = sub; bannerColor = c; bannerT = 0;
    }

    private void runSpawner(double dt) {
        spawnT += dt;
        boolean empty = rocks.isEmpty() && foes.isEmpty() && newRocks.isEmpty() && newFoes.isEmpty();
        if (empty) {
            // nothing on screen: pull the next spawn forward so there is no dead air
            double next = Double.MAX_VALUE;
            for (Levels.Entry e : entries) if (e.spawned < e.count) next = Math.min(next, e.timeOf(e.spawned));
            if (next != Double.MAX_VALUE && next > spawnT + 0.6) spawnT = next - 0.6;
        }
        for (Levels.Entry e : entries) {
            while (e.spawned < e.count && spawnT >= e.timeOf(e.spawned)) {
                spawn(e);
                e.spawned++;
            }
        }
    }

    private boolean spawnerDone() {
        for (Levels.Entry e : entries) if (e.spawned < e.count) return false;
        return true;
    }

    private void spawn(Levels.Entry e) {
        double hp = level.hpMulFor(wave), sp = level.spdMulFor(wave);
        switch (e.type) {
            case "rock" -> spawnRock(e.size, e.kind, hp, sp);
            case "drone" -> { double[] p = edgePoint(); addFoe(new Drone(p[0], p[1], hp, sp)); }
            case "gunner" -> { double[] p = edgePoint(); addFoe(new Gunner(p[0], p[1], hp, sp)); }
            case "lancer" -> { double[] p = edgePoint(); addFoe(new Lancer(p[0], p[1], hp, sp)); }
            case "boss" -> {
                boss = new Boss(level.endless ? 0.55 * hp : 1.15, sp);
                addFoe(boss);
            }
            default -> { }
        }
    }

    public void spawnRock(int size, int kind, double hpMul, double spdMul) {
        double[] p = edgePoint();
        double tx = Art.rand(Field.x0() + 260, Field.x1() - 260), ty = Art.rand(Field.y0() + 180, Field.y1() - 180);
        double a = Math.atan2(ty - p[1], tx - p[0]);
        // (rocks cross a bigger screen a little faster, so they still reach the action in about the same time)
        double sp = (size == 3 ? Art.rand(38, 70) : size == 2 ? Art.rand(60, 100) : Art.rand(90, 140)) * spdMul * Math.sqrt(Field.reach());
        addRock(new Asteroid(size, kind, p[0], p[1], Math.cos(a) * sp, Math.sin(a) * sp, hpMul));
    }

    /** A point just outside the screen, preferring sides away from the player. */
    private double[] edgePoint() {
        double[] best = null;
        for (int tries = 0; tries < 10; tries++) {
            int side = Art.RNG.nextInt(4);
            double x, y;
            switch (side) {
                case 0 -> { x = Art.rand(Field.x0(), Field.x1()); y = Field.y0() - 60; }
                case 1 -> { x = Field.x1() + 60; y = Art.rand(Field.y0(), Field.y1()); }
                case 2 -> { x = Art.rand(Field.x0(), Field.x1()); y = Field.y1() + 60; }
                default -> { x = Field.x0() - 60; y = Art.rand(Field.y0(), Field.y1()); }
            }
            best = new double[]{x, y};
            if (ship == null || Math.hypot(x - ship.x, y - ship.y) > 420) break;
        }
        return best;
    }

    // ------------------------------------------------------------------ spawning API
    public void addRock(Asteroid a) { newRocks.add(a); }
    public void addFoe(Enemy e) { newFoes.add(e); }
    public void addPBullet(Bullet b) { newP.add(b); }
    public void addEBullet(Bullet b) { newE.add(b); }
    public void addPickup(Pickup p) { newPickups.add(p); }

    private void flush() {
        rocks.addAll(newRocks); newRocks.clear();
        foes.addAll(newFoes); newFoes.clear();
        pbullets.addAll(newP); newP.clear();
        ebullets.addAll(newE); newE.clear();
        pickups.addAll(newPickups); newPickups.clear();
    }

    public void drops(double x, double y, double pPower, double pRepair, int shards) {
        if (attract) return;
        powerPity += pPower;
        double roll = Art.RNG.nextDouble();
        boolean power = roll < pPower || (powerPity > 1.2 && pPower > 0.04);
        if (power && ship.weapon.power < Weapon.MAX_POWER) {
            addPickup(new Pickup(Pickup.POWER, x, y));
            powerPity = 0;
        } else if (Art.RNG.nextDouble() < pRepair + (ship.hp < ship.maxHp * 0.35 ? pRepair : 0)) {
            addPickup(new Pickup(Pickup.REPAIR, x, y));
        }
        for (int i = 0; i < shards; i++) addPickup(new Pickup(Pickup.SHARD, x, y));
    }

    // ------------------------------------------------------------------ queries
    public boolean hasHostiles() { return !rocks.isEmpty() || !foes.isEmpty(); }

    public Target nearestHostile(double x, double y, double maxDist) {
        Target best = null;
        double bd = maxDist * maxDist;
        for (Enemy e : foes) {
            if (e.dead || e.invulnerable()) continue;
            double d = (e.x - x) * (e.x - x) + (e.y - y) * (e.y - y);
            if (d < bd * 1.6) { bd = d / 1.6; best = e; } // ships are prioritised over rocks
        }
        for (Asteroid a : rocks) {
            if (a.dead || a.x < Field.x0() || a.x > Field.x1() || a.y < Field.y0() || a.y > Field.y1()) continue;
            double d = (a.x - x) * (a.x - x) + (a.y - y) * (a.y - y);
            if (d < bd) { bd = d; best = a; }
        }
        return best;
    }

    public int hostileCount() { return rocks.size() + foes.size(); }

    // ------------------------------------------------------------------ effects API
    public void shake(double amount) { trauma = Math.min(1.0, trauma + amount / 30.0); }

    public void hitStop(double s) { hitStop = Math.max(hitStop, s); }

    public void sfx(String name, double vol, double minGap) {
        if (!attract || name.startsWith("boom") || name.equals("shoot") || name.equals("hit")) Sfx.play(name, vol, minGap);
    }

    public void breakCombo() { combo = 0; comboTimer = 0; }

    public double multiplier() { return 1 + Math.min(combo, 40) * 0.1; }

    public void addScore(int base, double x, double y) {
        if (attract) return;
        combo++;
        comboTimer = 2.4;
        stats.maxCombo = Math.max(stats.maxCombo, combo);
        long pts = Math.round(base * multiplier());
        score += pts;
        if (base >= 50) floatText("+" + pts, x, y, base >= 1000 ? Art.GOLD : Color.WHITE, base >= 1000 ? 30f : base >= 150 ? 18f : 14f);
    }

    public void floatText(String s, double x, double y, Color c, float size) {
        FloatText f = new FloatText();
        f.text = s; f.x = x; f.y = y; f.color = c; f.size = size; f.life = 0.9;
        texts.add(f);
    }

    public void clearEnemyBullets(boolean sparkle) {
        if (sparkle) for (Bullet b : ebullets) fx.add(Particles.GLOW, b.x, b.y, 0, 0, 0.3, 10, b.color, 0);
        ebullets.clear();
        newE.clear();
    }

    public void novaBlast(double x, double y, double rad, double dmg) {
        fx.ring(x, y, rad, 0.5, Art.VIOLET, 6);
        fx.ring(x, y, rad * 0.7, 0.4, Color.WHITE, 3);
        shake(6);
        for (Target t : allHostiles()) {
            if (t.dead) continue;
            if (Math.hypot(t.x - x, t.y - y) < rad + t.r) t.hit(this, dmg, t.x, t.y);
        }
        for (Bullet b : ebullets) if (Math.hypot(b.x - x, b.y - y) < rad) { b.dead = true; fx.add(Particles.GLOW, b.x, b.y, 0, 0, 0.25, 9, b.color, 0); }
    }

    private List<Target> allHostiles() {
        hostiles.clear();
        hostiles.addAll(foes);
        hostiles.addAll(rocks);
        return hostiles;
    }

    public void playerDied() {
        phase = Phase.DEAD;
        phaseT = 0;
        ship.dead = true;
        fx.explosion(ship.x, ship.y, 3, Art.CYAN, Color.WHITE);
        fx.burst(Particles.SHARD, ship.x, ship.y, 40, 100, 500, 0.8, 1.6, 3, Art.hex(0xc8d3e4), 1.2);
        fx.ring(ship.x, ship.y, 260, 0.9, Art.CYAN, 6);
        shake(30);
        whiteFlash = 0.6;
        sfx("boom_big", 1.0, 0);
    }

    public void onBossDefeated() {
        boss = null;
        banner("CROWN SHATTERED", "The core is silent", Art.GOLD);
    }

    // ------------------------------------------------------------------ update
    public void update(double dt, Controls c) {
        if (hitStop > 0) {
            hitStop -= dt;
            fx.update(dt * 0.15);
            return;
        }
        time += dt;
        phaseT += dt;
        bannerT += dt;
        bg.update(dt);
        scanT += dt;
        easeHome(dt);
        if (phase == Phase.FIGHT || phase == Phase.INTRO) stats.time += dt;

        switch (phase) {
            case INTRO -> { if (phaseT > 1.7) { phase = Phase.FIGHT; phaseT = 0; } }
            case FIGHT -> {
                runSpawner(dt);
                if (spawnerDone() && rocks.isEmpty() && foes.isEmpty() && newRocks.isEmpty() && newFoes.isEmpty()) {
                    phase = Phase.CLEARED;
                    phaseT = 0;
                    if (boss == null && !(level.isBossWave(wave))) {
                        banner(isLastWave() ? "LEG COMPLETE" : "WAVE CLEAR",
                                isLastWave() ? "The way ahead is open" : "Incoming: upgrade options", Art.CYAN);
                    }
                    sfx("wave", 0.6, 0.5);
                    for (Pickup p : pickups) p.pulled = true;
                    clearEnemyBullets(true);
                }
            }
            case CLEARED -> {
                if (phaseT > 1.9 && event == Event.NONE) event = isLastWave() ? Event.LEVEL_CLEARED : Event.WAVE_CLEARED;
            }
            case DEAD -> { if (phaseT > 1.1 && event == Event.NONE) event = Event.PLAYER_DEAD; }
            default -> { }
        }

        if (!ship.dead) ship.update(this, c, dt);
        for (Asteroid a : rocks) a.update(this, dt);
        for (Enemy e : foes) e.update(this, dt);
        for (Bullet b : pbullets) b.update(this, dt);
        for (Bullet b : ebullets) b.update(this, dt);
        for (Pickup p : pickups) p.update(this, dt);
        collide();
        rocks.removeIf(a -> a.dead);
        foes.removeIf(e -> e.dead);
        pbullets.removeIf(b -> b.dead);
        ebullets.removeIf(b -> b.dead);
        pickups.removeIf(p -> p.dead);
        flush();

        if (attract) keepAttractField();

        if (comboTimer > 0) { comboTimer -= dt; if (comboTimer <= 0) combo = 0; }
        displayScore += (score - displayScore) * Math.min(1, dt * 10);
        if (Math.abs(score - displayScore) < 1) displayScore = score;
        updateEffects(dt);
    }

    /** Only background, particles and texts: used behind menus/cards. */
    public void updateAmbient(double dt) {
        time += dt;
        bannerT += dt;
        bg.update(dt);
        scanT += dt;
        easeHome(dt);
        for (Asteroid a : rocks) a.update(this, dt);
        updateEffects(dt);
    }

    private void updateEffects(double dt) {
        fx.update(dt);
        trauma = Math.max(0, trauma - dt * 1.5);
        double s = trauma * trauma * 22;
        shakeX = Art.rand(-1, 1) * s;
        shakeY = Art.rand(-1, 1) * s;
        if (damageFlash > 0) damageFlash -= dt;
        if (whiteFlash > 0) whiteFlash -= dt * 1.6;
        for (FloatText f : texts) { f.t += dt; f.y -= dt * 40; }
        texts.removeIf(f -> f.t >= f.life);
    }

    private void keepAttractField() {
        if (rocks.size() < 7 && Art.RNG.nextDouble() < 0.02) {
            int kind = Art.RNG.nextInt(4);
            spawnRock(Art.RNG.nextDouble() < 0.6 ? 3 : 2, kind, 1, 0.8);
        }
    }

    private void collide() {
        List<Target> hs = allHostiles();
        for (Bullet b : pbullets) {
            if (b.dead) continue;
            for (Target t : hs) {
                if (t.dead || t == b.lastHit) continue;
                if (!t.overlaps(b)) continue;
                if (t.invulnerable()) {
                    b.dead = true;
                    fx.burst(Particles.SPARK, b.x, b.y, 3, 60, 160, 0.1, 0.2, 1.2, Color.WHITE, 4);
                    break;
                }
                t.hit(this, b.dmg, b.x, b.y);
                fx.burst(Particles.SPARK, b.x, b.y, 3, 80, 220, 0.08, 0.2, 1.4, b.color, 4);
                sfx("hit", 0.25, 0.03);
                if (b.missile) {
                    fx.explosion(b.x, b.y, 0.5, Art.CYAN, Color.WHITE);
                    for (Target o : hs) {
                        if (o != t && !o.dead && Math.hypot(o.x - b.x, o.y - b.y) < 55 + o.r) o.hit(this, b.dmg * 0.6, o.x, o.y);
                    }
                    sfx("boom_small", 0.4, 0.04);
                }
                if (b.pierce > 0) { b.pierce--; b.lastHit = t; } else { b.dead = true; break; }
            }
        }
        if (ship.dead) return;
        double hitR = ship.r * 0.6;
        for (Bullet b : ebullets) {
            if (b.dead) continue;
            if (b.overlaps(ship.x, ship.y, hitR)) {
                b.dead = true;
                ship.damage(this, 18);
            }
        }
        for (Target t : hs) {
            if (t.dead || !t.overlaps(ship)) continue;
            double dx = ship.x - t.x, dy = ship.y - t.y, d = Math.max(1, Math.hypot(dx, dy));
            boolean wasInvuln = ship.invuln > 0 || ship.god;
            ship.damage(this, t.contactDamage);
            if (attract) continue;
            ship.vx += dx / d * 380;
            ship.vy += dy / d * 380;
            if (t instanceof Drone) t.hit(this, 999, t.x, t.y);
            else if (t instanceof Asteroid a && a.size == 1 && !wasInvuln) t.hit(this, 999, t.x, t.y);
            else if (!(t instanceof Boss)) { t.vx -= dx / d * 120; t.vy -= dy / d * 120; }
        }
        for (Pickup p : pickups) {
            if (p.dead || !p.overlaps(ship.x, ship.y, ship.r + 6)) continue;
            p.dead = true;
            collect(p);
        }
    }

    private void collect(Pickup p) {
        switch (p.kind) {
            case Pickup.SHARD -> {
                score += Math.round(10 * multiplier());
                comboTimer = Math.max(comboTimer, 1.2);
                sfx("pickup", 0.18, 0.04);
            }
            case Pickup.POWER -> {
                Weapon w = ship.weapon;
                if (w.power < Weapon.MAX_POWER) {
                    w.power++;
                    floatText("WEAPON LV " + w.power + "  " + w.name(), ship.x, ship.y - 30, w.color(), 22f);
                } else {
                    w.overdrive = 6;
                    score += 1000;
                    floatText("OVERDRIVE!", ship.x, ship.y - 30, Art.GOLD, 24f);
                }
                fx.ring(ship.x, ship.y, 90, 0.5, w.color(), 4);
                fx.burst(Particles.SPARK, ship.x, ship.y, 24, 150, 420, 0.2, 0.5, 1.8, w.color(), 3);
                sfx("power", 0.7, 0.1);
            }
            default -> {
                ship.heal(22);
                floatText("+25 HULL", ship.x, ship.y - 30, Art.GREEN, 20f);
                fx.ring(ship.x, ship.y, 60, 0.4, Art.GREEN, 3);
                sfx("repair", 0.6, 0.1);
            }
        }
    }

    // ------------------------------------------------------------------ render
    private double camX, camY;

    public double shakeX() { return shakeX; }

    public double shakeY() { return shakeY; }

    public void render(Graphics2D g) {
        if (!ship.dead) { camX = ship.x - Art.W / 2.0; camY = ship.y - Art.H / 2.0; } // frozen while dead: no star snap
        if (Layers.background) bg.draw(g, camX, camY);
        if (Layers.bodies) bg.drawBodies(g, camX, camY);
        java.awt.geom.AffineTransform at = g.getTransform();
        g.translate(shakeX, shakeY);
        if (Layers.entities) {
            for (Pickup p : pickups) p.draw(g, this);
            for (Asteroid a : rocks) a.draw(g, this);
            for (Enemy e : foes) e.draw(g, this);
            for (Bullet b : pbullets) b.draw(g, this);
            ship.draw(g, this);
            for (Bullet b : ebullets) b.draw(g, this);
        }
        if (Layers.effects) fx.draw(g);
        Composite oc = g.getComposite();
        for (FloatText f : texts) {
            double k = f.t / f.life;
            Art.alpha(g, 1 - k * k);
            g.setFont(Art.font(Font.BOLD, f.size));
            Art.glowText(g, f.text, f.x, f.y, 0, f.color, Color.BLACK, 2);
        }
        g.setComposite(oc);
        g.setTransform(at);
    }
}
