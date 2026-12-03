package homebound;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.File;

/** Headless developer tools: an automated play-through test and screenshot capture. */
final class DevTools {
    private static final double DT = 1 / 120.0;

    private DevTools() { }

    private static void step(Game g, Input in, double seconds) {
        for (double s = 0; s < seconds; s += DT) {
            in.poll();
            g.update(DT);
            in.consume();
        }
    }

    // ------------------------------------------------------------------ self test
    static void selfTest() {
        boolean ok = true;
        long start = System.currentTimeMillis();
        long b0 = System.nanoTime();
        Assets.start();
        Fx.warmUp();
        Assets.await();
        double bakeS = (System.nanoTime() - b0) / 1e9;

        String r1 = runCampaign(true, 60 * 40);
        System.out.println("[god campaign]     " + r1);
        ok &= r1.startsWith("VICTORY");

        String r2 = runEndless(12, 60 * 30);
        System.out.println("[god endless x12]  " + r2);
        ok &= r2.startsWith("REACHED");

        for (double skill : new double[]{1.0, 0.5, 0.0}) {
            for (int i = 0; i < 3; i++) {
                String r3 = runCampaign(false, 60 * 40, skill);
                System.out.printf("[bot skill %.2f #%d] %s%n", skill, i + 1, r3);
                ok &= !r3.startsWith("TIMEOUT"); // a stalled wave is a softlock
            }
        }

        double ms = renderBenchmark();
        System.out.printf("[render]           avg %.2f ms/frame (software, busy scene)%n", ms);
        System.out.printf("[bake]             3D sprites %.2f s on %d threads, %.1f MB%n", bakeS, Sprites.threads(), Assets.bytes() / 1e6);
        System.out.printf("[time]             %.1f s%n", (System.currentTimeMillis() - start) / 1000.0);
        System.out.println(ok ? "SELFTEST PASS" : "SELFTEST FAIL");
        if (!ok) System.exit(1);
    }

    private static String runCampaign(boolean god, double maxSec) { return runCampaign(god, maxSec, 1); }

    private static String runCampaign(boolean god, double maxSec, double skill) {
        Input in = new Input();
        Game g = new Game(in);
        g.bot = new Bot(skill);
        g.startCampaign();
        g.world.ship.god = god;
        int peakEntities = 0, peakParticles = 0;
        double sim = 0, minHp = 999, lastHp = 100, dmgTaken = 0;
        while (sim < maxSec) {
            in.poll();
            g.update(DT);
            in.consume();
            sim += DT;
            World w = g.world;
            peakEntities = Math.max(peakEntities, w.rocks.size() + w.foes.size() + w.pbullets.size() + w.ebullets.size() + w.pickups.size());
            peakParticles = Math.max(peakParticles, w.fx.count());
            if (g.state == Game.State.PLAY && !w.ship.dead) {
                minHp = Math.min(minHp, w.ship.hp);
                if (w.ship.hp < lastHp) dmgTaken += lastHp - w.ship.hp;
            }
            lastHp = w.ship.hp;
            switch (g.state) {
                case CARDS -> { if (g.stateTime() > 0.5) g.chooseCard(0); }
                case STORY -> g.skipStory();
                case LEVEL_CLEAR -> { if (g.stateTime() > 0.5) g.pressButton(0); }
                case VICTORY -> {
                    return String.format("VICTORY in %s sim, score %d, min hull %.0f, damage taken %.0f, peak entities %d",
                            clock(sim), w.score, minHp, dmgTaken, peakEntities);
                }
                case GAMEOVER -> {
                    return String.format("DIED at %s wave %d after %s, score %d, power %d",
                            w.level.code, w.wave + 1, clock(sim), w.score, w.ship.weapon.power);
                }
                default -> { }
            }
        }
        return "TIMEOUT at " + g.world.level.code + " wave " + (g.world.wave + 1) + " state " + g.state;
    }

    private static String runEndless(int waves, double maxSec) {
        Input in = new Input();
        Game g = new Game(in);
        g.bot = new Bot();
        g.startEndless();
        g.world.ship.god = true;
        double sim = 0;
        while (sim < maxSec) {
            in.poll();
            g.update(DT);
            in.consume();
            sim += DT;
            if (g.state == Game.State.CARDS && g.stateTime() > 0.5) g.chooseCard(0);
            if (g.state == Game.State.STORY) g.skipStory();
            if (g.world.wave + 1 > waves) return "REACHED wave " + (g.world.wave + 1) + " in " + clock(sim) + ", score " + g.world.score;
        }
        return "TIMEOUT at wave " + (g.world.wave + 1);
    }

    private static double renderBenchmark() {
        Input in = new Input();
        Game g = new Game(in);
        g.bot = new Bot();
        Ship s = new Ship(0, 0);
        s.weapon.power = 5;
        s.addUpgrade(Upgrade.SEEKER);
        s.addUpgrade(Upgrade.DRONE);
        g.startLevel(2, s, 0);
        s.god = true;
        step(g, in, 3.2);
        step(g, in, 8);
        BufferedImage img = new BufferedImage(Art.W, Art.H, BufferedImage.TYPE_INT_RGB);
        long t0 = System.nanoTime();
        int frames = 120;
        for (int i = 0; i < frames; i++) {
            step(g, in, 1 / 60.0);
            Graphics2D gg = img.createGraphics();
            g.render(gg);
            gg.dispose();
        }
        return (System.nanoTime() - t0) / 1e6 / frames;
    }

    private static String clock(double s) { return String.format("%d:%02d", (int) s / 60, (int) s % 60); }

    // ------------------------------------------------------------------ screenshots
    static void snapshots(String dir) throws Exception {
        File out = new File(dir);
        out.mkdirs();
        Assets.start();
        Fx.warmUp();
        Assets.await();
        Input in = new Input();
        Game g = new Game(in);
        BufferedImage img = new BufferedImage(Art.W, Art.H, BufferedImage.TYPE_INT_RGB);

        in.mouseX = 980; in.mouseY = 250; in.mouseDown = true;
        step(g, in, 3.0);
        in.mouseDown = false;
        in.mouseX = 230; in.mouseY = 405;
        step(g, in, 0.4);
        save(g, img, out, "01_title");

        g.pressButton(3);
        step(g, in, 0.6);
        save(g, img, out, "02_help");
        g.toTitle();
        step(g, in, 0.5);
        g.pressButton(2);
        step(g, in, 0.8);
        save(g, img, out, "02b_codex");
        g.toTitle();

        g.bot = new Bot();
        g.startCampaign();
        in.mouseX = 700; in.mouseY = 200;
        step(g, in, 1.3);
        save(g, img, out, "03_intro");
        g.story(Story.OPENING, () -> { });
        step(g, in, 4.0);
        save(g, img, out, "03b_story_log");
        g.story(Story.LEG_START[1], () -> { });
        step(g, in, 4.0);
        save(g, img, out, "03c_story_comms");
        g.skipStory();
        g.startCampaign();
        step(g, in, 1.3);
        step(g, in, 2.0);
        step(g, in, 9.0);
        save(g, img, out, "04_sector1");

        g.openCards(() -> { });
        in.mouseX = Art.W / 2.0; in.mouseY = 380;
        in.simulateClick(Art.W / 2.0 + 1, 380);
        in.mouseDown = false;
        step(g, in, 0.05);
        in.mouseX = Art.W / 2.0 + 2;
        step(g, in, 0.9);
        save(g, img, out, "05_cards");

        Ship s = new Ship(0, 0);
        s.weapon.power = 3;
        s.addUpgrade(Upgrade.SEEKER);
        s.addUpgrade(Upgrade.SHIELD);
        s.addUpgrade(Upgrade.RAPID);
        g.startLevel(1, s, 23450);
        s.god = true;
        step(g, in, 3.2);
        step(g, in, 10);
        save(g, img, out, "06_sector2");

        s.weapon.power = 4;
        s.addUpgrade(Upgrade.DRONE);
        g.startLevel(2, s, 61200);
        step(g, in, 3.2);
        step(g, in, 9);
        save(g, img, out, "07_sector3");

        s.weapon.power = 5;
        g.startLevel(3, s, 98760);
        step(g, in, 3.2);
        g.world.startWave(2);
        step(g, in, 9);
        save(g, img, out, "08_boss");
        if (g.world.boss != null) g.world.boss.hp = g.world.boss.maxHp * 0.5;
        step(g, in, 6);
        save(g, img, out, "09_boss_phase2");

        in.simulatePress(KeyEvent.VK_P);
        step(g, in, 0.5);
        save(g, img, out, "10_pause");
        in.simulatePress(KeyEvent.VK_P);
        step(g, in, 0.1);

        g.levelClear();
        step(g, in, 1.6);
        save(g, img, out, "11_level_clear");

        g.startLevel(1, s, 4321);
        step(g, in, 3.2);
        step(g, in, 2);
        s.god = false;
        s.invuln = 0;
        s.shield = 0;
        s.damage(g.world, 9999);
        step(g, in, 4.0);
        save(g, img, out, "12_gameover");

        g.victory();
        step(g, in, 2.0);
        save(g, img, out, "13_victory");

        g.startEndless();
        g.world.ship.god = true;
        step(g, in, 3.2);
        step(g, in, 10);
        save(g, img, out, "14_endless");
        System.out.println("Snapshots written to " + out.getAbsolutePath());
    }

    private static void save(Game g, BufferedImage img, File dir, String name) throws Exception {
        Graphics2D gg = img.createGraphics();
        g.render(gg);
        gg.dispose();
        ImageIO.write(img, "png", new File(dir, name + ".png"));
    }
}
