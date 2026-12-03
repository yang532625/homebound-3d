package homebound;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;

/**
 * Developer tool: renders preview sheets of the baked 3D gameplay assets.
 * Usage: java -cp Homebound.jar homebound.ArtLab OUTDIR [ship|all]
 */
final class ArtLab {
    private ArtLab() { }

    public static void main(String[] a) throws Exception {
        System.setProperty("java.awt.headless", "true");
        File dir = new File(a.length > 0 ? a[0] : "artlab");
        dir.mkdirs();
        String what = a.length > 1 ? a[1] : "all";
        long t0 = System.nanoTime();
        if (what.equals("ship") || what.equals("all")) { sheet(dir, "ship", Models.ship(), 8, 1.0); hero(dir, "ship_hero", Models.ship(), 4, -0.6); }
        if (what.equals("rocks") || what.equals("all")) {
            for (int k = 0; k < 4; k++) {
                for (int sz = 1; sz <= 3; sz++) {
                    R3.Model md = Models.asteroid(k, Asteroid.RADIUS[sz], 0);
                    sheetSeq(dir, "rocks_k" + k + "_s" + sz, md, 8, new double[]{0.4, 0.8, 0.45});
                }
            }
            hero(dir, "rocks_hero0", Models.asteroid(0, 52, 1), 3, 0.3);
            hero(dir, "rocks_hero3", Models.asteroid(3, 52, 1), 3, 0.3);
        }
        if (what.equals("aliens") || what.equals("all")) {
            sheet(dir, "alien_drone", AlienModels.drone(), 8, 0.7);
            sheet(dir, "alien_lancer", AlienModels.lancer(), 8, 0.7);
            sheet(dir, "alien_gunner", AlienModels.gunner(), 8, 0.7);
            sheet(dir, "alien_gun", AlienModels.gunnerGun(), 8, 0.7);
            sheet(dir, "prop_missile", AlienModels.missile(), 8, 1);
            sheet(dir, "prop_orbiter", AlienModels.orbiter(), 2, 1);
            hero(dir, "alien_drone_hero", AlienModels.drone(), 6, -0.5);
            hero(dir, "alien_lancer_hero", AlienModels.lancer(), 5, -0.5);
            hero(dir, "alien_gunner_hero", AlienModels.gunner(), 5, -0.5);
        }
        if (what.equals("boss") || what.equals("all")) {
            for (int p = 0; p < 3; p++) sheet(dir, "boss_body" + p, BossModels.body(p), 1, 0.7);
            sheet(dir, "boss_ring", BossModels.ring(), 2, 0.7);
            for (int p = 0; p < 3; p++) sheet(dir, "boss_eye" + p, BossModels.eye(p), 1, 0.8);
            hero(dir, "boss_eye_hero", BossModels.eye(2), 5, 0);
        }
        System.out.printf("done in %.2f s%n", (System.nanoTime() - t0) / 1e9);
    }

    /** Tumble sequence about an axis, on dark and on a warm mid-tone background. */
    static void sheetSeq(File dir, String name, R3.Model md, int n, double[] axis) throws Exception {
        int s = md.size;
        BufferedImage img = new BufferedImage(n * s, s * 2, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Art.hex(0x05060C)); g.fillRect(0, 0, n * s, s);
        g.setColor(Art.hex(0x6a4a3a)); g.fillRect(0, s, n * s, s);
        long t = 0;
        for (int i = 0; i < n; i++) {
            long a0 = System.nanoTime();
            R3.Out o = R3.render(md, R3.rotAxis(axis[0], axis[1], axis[2], i * Math.PI * 2 / n));
            t += System.nanoTime() - a0;
            for (int r = 0; r < 2; r++) {
                g.drawImage(o.base, i * s, r * s, null);
                if (o.emis != null) g.drawImage(o.emis, i * s, r * s, null);
            }
        }
        g.dispose();
        System.out.printf("%s: %.1f ms/frame (%d tris)%n", name, t / 1e6 / n, md.mesh.nt);
        ImageIO.write(img, "png", new File(dir, name + ".png"));
    }

    // ------------------------------------------------------------------------------------------ contact sheet
    private static int cx, cy, rowH;
    private static Graphics2D cg;

    private static void label(String t) {
        cg.setColor(Art.MUTED);
        cg.setFont(Art.font(Font.BOLD, 12, 0.08f));
        cg.drawString(t, 14, cy + 16);
        cy += 22; cx = 14; rowH = 0;
    }

    private static void cell(int w, int h) {
        if (cx + w > 1586) { cx = 14; cy += rowH + 8; rowH = 0; }
        rowH = Math.max(rowH, h);
    }

    private static void put(java.awt.image.BufferedImage img, double scale) {
        int w = (int) (img.getWidth() * scale), h = (int) (img.getHeight() * scale);
        cell(w, h);
        cg.drawImage(img, cx, cy, w, h, null);
        cx += w + 6;
    }

    private static void putSet(Sprites.Set s, int frames, double emis, boolean seq) {
        for (int i = 0; i < frames; i++) {
            int sz = s.size;
            cell(sz, sz);
            if (seq) s.drawSeq(cg, cx + sz / 2.0, cy + sz / 2.0, i * s.n / (double) frames, emis, 0);
            else s.draw(cg, cx + sz / 2.0, cy + sz / 2.0, -Math.PI / 2 + i * Math.PI * 2 / frames, 1, emis, 0);
            cx += sz + 6;
        }
    }

    private static void endRow() { cy += rowH + 10; cx = 14; rowH = 0; }

    /** Renders every baked gameplay asset (from the live caches) into one PNG. */
    static void contactSheet(String dirName) throws Exception {
        File dir = new File(dirName);
        dir.mkdirs();
        long t0 = System.nanoTime();
        Assets.start();
        Fx.warmUp();
        Assets.await();
        double bake = (System.nanoTime() - t0) / 1e9;
        BufferedImage img = new BufferedImage(1600, 2000, BufferedImage.TYPE_INT_RGB);
        cg = img.createGraphics();
        Art.hints(cg);
        cg.setColor(Art.hex(0x05060C));
        cg.fillRect(0, 0, 1600, 2000);
        cx = 14; cy = 10; rowH = 0;
        label("HALCYON  (72 frames, 3x SS, anisotropic steel + hex heat shield; emissive overlay = engine heat / windows)");
        putSet(Assets.ship, 8, 0.6, false); endRow();
        label("ALIENS  drone (48) / lancer (48) / gunner hull (24 over 120 deg) + head (48) / player seeker missile + escort drone");
        putSet(Assets.drone, 6, 0.8, false); putSet(Assets.lancer, 6, 0.6, false); endRow();
        for (int i = 0; i < 6; i++) {
            int sz = Assets.gunner.size; cell(sz, sz);
            double a = -Math.PI / 2 + i * Math.PI / 3;
            Assets.gunner.draw(cg, cx + sz / 2.0, cy + sz / 2.0, a * 0.3, 1, 0.6, 0);
            Assets.gunnerGun.draw(cg, cx + sz / 2.0, cy + sz / 2.0, a, 1, i * 0.2, 0);
            cx += sz + 6;
        }
        putSet(Assets.missile, 4, 0, false); putSet(Assets.orbiter, 1, 0, false); endRow();
        label("THE HOLLOW CROWN  body per damage state (phase I / II / III) with turret ring and eye");
        for (int p = 0; p < 3; p++) {
            Sprites.Set b = Assets.boss[p];
            cell(b.size, b.size);
            double ox = cx + b.size / 2.0, oy = cy + b.size / 2.0;
            b.draw(cg, ox, oy, 0, 1, 0.6, 0);
            Assets.bossRing.draw(cg, ox, oy, 0.2, 1, 0.85, 0);
            BossModels.eye[p].draw(cg, ox, oy, 0, 1, 0.9, 0);
            cx += b.size + 8;
        }
        endRow();
        label("ASTEROIDS  rock / ice / crystal / molten, sizes L-M-S (tumbling 3D sequences, 24 frames each)");
        for (int k = 0; k < 4; k++) {
            for (int sz = 3; sz >= 1; sz--) putSet(Assets.rocks[k][sz][0], sz == 3 ? 3 : 2, k == 3 ? 0.8 : 0, true);
            endRow();
        }
        label("EFFECTS  plume levels / tracers per weapon tier / enemy orbs / fireball stages / smoke / muzzle flash / shield");
        for (int i = 0; i < Fx.PLUME_LEVELS; i += 2) put(Fx.plume(i), 1);
        for (java.awt.Color c : Weapon.COLORS) put(Fx.tracer(c), 1);
        put(Fx.tracer(Art.GREEN), 1);
        endRow();
        for (java.awt.Color c : new java.awt.Color[]{Art.PINK, Art.RED, Art.ORANGE}) put(Fx.orb(c, 7, 0), 1);
        for (int st = 0; st < Fx.FIRE_STAGES; st++) put(Fx.fire(Art.RED, 0, st), 1);
        for (int st = 0; st < Fx.FIRE_STAGES; st += 2) put(Fx.fire(Art.VIOLET, 1, st), 1);
        put(Fx.smoke(Art.hex(0x2a2238), 0), 1);
        put(Fx.flash(Weapon.COLORS[0]), 1);
        put(Fx.shield(0), 1);
        endRow();
        cg.setColor(Art.MUTED);
        cg.setFont(Art.font(Font.PLAIN, 12));
        cg.drawString(String.format("bake %.2f s on %d threads, %.1f MB of frames", bake, Sprites.threads(), Assets.bytes() / 1e6), 14, cy + 14);
        cg.dispose();
        BufferedImage out = img.getSubimage(0, 0, 1600, Math.min(2000, cy + 26));
        ImageIO.write(out, "png", new File(dir, "contact_sheet.png"));
        System.out.printf("contact sheet written (bake %.2f s, %.1f MB)%n", bake, Assets.bytes() / 1e6);
    }

    /** One large render (ppu x zoom) for detail inspection. */
    static void hero(File dir, String name, R3.Model md, double zoom, double ang) throws Exception {
        md.ppu *= zoom; md.size = (int) (md.size * zoom); md.aoRadius *= 1;
        R3.Out o = R3.render(md, R3.rotZ(ang));
        BufferedImage img = new BufferedImage(md.size, md.size, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Art.hex(0x05060C)); g.fillRect(0, 0, md.size, md.size);
        g.drawImage(o.base, 0, 0, null);
        if (o.emis != null) g.drawImage(o.emis, 0, 0, null);
        g.dispose();
        md.ppu /= zoom; md.size = (int) Math.round(md.size / zoom);
        ImageIO.write(img, "png", new File(dir, name + ".png"));
    }

    /** n angles in a row on three backgrounds (space, nebula, bright planet), plus overlay variants. */
    static void sheet(File dir, String name, R3.Model md, int n, double emisAlpha) throws Exception {
        int s = md.size;
        int cols = n, rows = 3;
        BufferedImage img = new BufferedImage(cols * s, rows * s, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        long t = 0;
        for (int r = 0; r < rows; r++) {
            Color bg = r == 0 ? Art.hex(0x05060C) : r == 1 ? Art.hex(0x3a2030) : Art.hex(0xd8c8a8);
            g.setColor(bg);
            g.fillRect(0, r * s, cols * s, s);
            if (r == 2) { // banded "planet"
                for (int y = 0; y < s; y += 6) { g.setColor(new Color(200 - (y * 3 % 50), 170 - (y * 2 % 40), 130)); g.fillRect(0, r * s + y, cols * s, 3); }
            }
        }
        for (int i = 0; i < n; i++) {
            double ang = -Math.PI / 2 + i * Math.PI * 2 / n;
            long a0 = System.nanoTime();
            R3.Out o = R3.render(md, R3.rotZ(ang));
            t += System.nanoTime() - a0;
            for (int r = 0; r < rows; r++) {
                g.drawImage(o.base, i * s, r * s, null);
                if (o.emis != null && emisAlpha > 0) {
                    g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) emisAlpha));
                    g.drawImage(o.emis, i * s, r * s, null);
                    g.setComposite(AlphaComposite.SrcOver);
                }
            }
        }
        g.dispose();
        System.out.printf("%s: %.1f ms/frame%n", name, t / 1e6 / n);
        ImageIO.write(img, "png", new File(dir, name + ".png"));
    }
}
