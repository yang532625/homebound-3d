package homebound;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Procedural effect textures (generated per pixel at runtime, cached): engine plumes with shock diamonds, bullet
 * tracers, enemy plasma orbs, fireballs, smoke puffs, muzzle flashes and the shield bubble.
 * Every texture is premultiplied ARGB and drawn with SRC_OVER; bright cores are painted near-white with a
 * saturated falloff so they read as emissive on the dark playfield.
 */
final class Fx {
    private Fx() { }

    private static final Map<Long, BufferedImage> CACHE = new ConcurrentHashMap<>();

    /**
     * Pre-builds every effect texture the game uses on the bake pool, so the first explosion or volley never
     * hitches. Anything missed is still built on demand.
     */
    static void warmUp() {
        Sprites.submit(() -> { for (int i = 0; i < PLUME_LEVELS; i++) plume(i); for (int i = 0; i < 4; i++) shield(i); });
        Sprites.submit(() -> {
            for (Color c : Weapon.COLORS) { tracer(c); flash(c); }
            tracer(Art.GREEN); tracer(Art.CYAN);
            for (Color c : new Color[]{Art.PINK, Art.RED, Art.ORANGE}) for (int r = 6; r <= 7; r++) for (int p = 0; p < 4; p++) orb(c, r, p);
            for (Color c : new Color[]{Art.hex(0x2a2238), Art.hex(0x6a6070), Art.hex(0xDCE6F2)}) for (int v = 0; v < 3; v++) smoke(c, v);
        });
        Color[] fire = {Art.RED, Art.VIOLET, Art.ORANGE, Art.GOLD, Art.CYAN,
                Asteroid.debrisColor(0), Asteroid.debrisColor(1), Asteroid.debrisColor(2)};
        for (Color c : fire) Sprites.submit(() -> { for (int v = 0; v < FIRE_VARIANTS; v++) for (int st = 0; st < FIRE_STAGES; st++) fire(c, v, st); });
    }

    private static BufferedImage img(int w, int h) { return new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE); }

    private static int[] px(BufferedImage b) { return ((DataBufferInt) b.getRaster().getDataBuffer()).getData(); }

    /** Writes an emissive pixel: colour (0..1, may exceed 1 for white-hot) with alpha a; premultiplied. */
    private static int emit(double r, double g, double b, double a) {
        a = Math.max(0, Math.min(1, a));
        // hot overflow bleeds into white
        double m = Math.max(r, Math.max(g, b));
        if (m > 1) { double k = (m - 1) / m * 0.8; r = r + (m - r) * k; g = g + (m - g) * k; b = b + (m - b) * k; r /= m; g /= m; b /= m; }
        int ia = (int) Math.round(a * 255);
        int ir = (int) Math.round(Math.min(1, r) * a * 255), ig = (int) Math.round(Math.min(1, g) * a * 255), ib = (int) Math.round(Math.min(1, b) * a * 255);
        return (ia << 24) | (Math.min(ia, ir) << 16) | (Math.min(ia, ig) << 8) | Math.min(ia, ib);
    }

    // ------------------------------------------------------------------------------------------ engine plume
    static final int PLUME_LEVELS = 8;
    static final int PLUME_LEN = 78, PLUME_H = 22;

    /**
     * Methane engine plume pointing toward -x, its root (the nozzle exit) at the right edge centre of the image.
     * level 0..7 scales length, brightness and the number of shock diamonds.
     */
    static BufferedImage plume(int level) {
        long key = 1_000_000L + level;
        return CACHE.computeIfAbsent(key, kk -> buildPlume(level));
    }

    private static BufferedImage buildPlume(int level) {
        int W = PLUME_LEN, H = PLUME_H;
        BufferedImage b = img(W, H);
        int[] p = px(b);
        double th = (level + 1.0) / PLUME_LEVELS;          // thrust 0..1
        double L = 10 + (W - 12) * th;                        // visible length
        double w0 = 2.5;                                      // exit radius
        int nd = (int) Math.round(1 + th * 4);                // shock diamonds
        double dsp = 4.6 + th * 2.2;
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                double u = (W - 0.5 - x);                      // distance from the exit
                double v = (y + 0.5 - H / 2.0);
                if (u < 0) continue;
                double f = u / L;
                double w = w0 * (1 + 0.55 * f) + 0.3;
                double env = Math.exp(-(v * v) / (w * w) * 1.6) * Math.pow(Math.max(0, 1 - f), 1.4);
                double core = Math.exp(-(v * v) / (w0 * w0 * 0.22)) * Math.exp(-u / (L * 0.22 + 2));
                double dia = 0;
                for (int k = 0; k < nd; k++) {
                    double uk = 3.2 + k * dsp;
                    double du = u - uk;
                    double s = 1 - k / (double) (nd + 1);
                    dia += Math.exp(-(du * du) / 1.3 - (v * v) / (0.7 * w0 * w0 * s)) * s;
                }
                dia *= Math.max(0, 1 - f * 1.1);
                double halo = Math.exp(-(v * v) / (w * w * 4)) * Math.pow(Math.max(0, 1 - f * 0.9), 2) * 0.35;
                // colour: white-hot core -> methane blue -> violet fringe
                double r = 0.25 * env + 1.2 * core + 1.0 * dia + 0.10 * halo;
                double g = 0.55 * env + 1.25 * core + 1.0 * dia + 0.35 * halo;
                double bl = 1.05 * env + 1.35 * core + 1.05 * dia + 0.95 * halo;
                double a = Math.min(1, 0.85 * env + core + dia * 0.9 + halo);
                if (a < 0.004) continue;
                double s = (0.6 + 0.4 * th);
                p[y * W + x] = emit(r / Math.max(a, 1e-3) * s, g / Math.max(a, 1e-3) * s, bl / Math.max(a, 1e-3) * s, a * (0.75 + 0.25 * th));
            }
        }
        return b;
    }

    // ------------------------------------------------------------------------------------------ tracers
    static final int TRACER_W = 44, TRACER_H = 14;

    /** Player tracer along +x with its head at x = TRACER_W - 7: white-hot core, coloured sheath and bloom. */
    static BufferedImage tracer(Color c) {
        long key = 2_000_000L + (c.getRGB() & 0xFFFFFF);
        return CACHE.computeIfAbsent(key, kk -> {
            int W = TRACER_W, H = TRACER_H;
            BufferedImage b = img(W, H);
            int[] p = px(b);
            double cr = c.getRed() / 255.0, cg = c.getGreen() / 255.0, cb = c.getBlue() / 255.0;
            double head = W - 7, len = 26;
            for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
                double u = x + 0.5, v = y + 0.5 - H / 2.0;
                // distance to the segment [head-len, head]
                double du = u > head ? u - head : u < head - len ? (head - len) - u : 0;
                double t = Math.max(0, Math.min(1, (u - (head - len)) / len)); // 0 tail .. 1 head
                double d2 = du * du + v * v;
                double w = 0.7 + 1.0 * t;
                double core = Math.exp(-d2 / (w * w * 0.5)) * (0.25 + 0.75 * t);
                double sheath = Math.exp(-d2 / (w * w * 2.2)) * (0.2 + 0.8 * t);
                double bloom = Math.exp(-d2 / 18.0) * (0.15 + 0.6 * t) * 0.55;
                double a = Math.min(1, core + sheath * 0.9 + bloom);
                if (a < 0.004) continue;
                double r = (core * 1.6 + sheath * cr * 1.2 + bloom * cr) / a;
                double g = (core * 1.6 + sheath * cg * 1.2 + bloom * cg) / a;
                double bb = (core * 1.6 + sheath * cb * 1.2 + bloom * cb) / a;
                p[y * W + x] = emit(r, g, bb, a);
            }
            return b;
        });
    }

    // ------------------------------------------------------------------------------------------ enemy orb
    /** Enemy plasma orb of radius r (pixels), pulse phase 0..3: white core, hot rim in c, soft bloom. */
    static BufferedImage orb(Color c, int r, int phase) {
        long key = 3_000_000_000L + ((long) (c.getRGB() & 0xFFFFFF) << 8) + r * 4L + phase;
        return CACHE.computeIfAbsent(key, kk -> {
            double pulse = 1 + 0.12 * Math.sin(phase * Math.PI / 2);
            int R = (int) Math.ceil(r * 3.0 * pulse) + 1, S = R * 2;
            BufferedImage b = img(S, S);
            int[] p = px(b);
            double cr = c.getRed() / 255.0, cg = c.getGreen() / 255.0, cb = c.getBlue() / 255.0;
            for (int y = 0; y < S; y++) for (int x = 0; x < S; x++) {
                double dx = x + 0.5 - R, dy = y + 0.5 - R, d = Math.sqrt(dx * dx + dy * dy) / r;
                double body = 1 / (1 + Math.exp((d - 1.0) * 9));          // solid disc with a soft edge
                double core = Math.exp(-d * d / 0.22);
                double rim = Math.exp(-(d - 0.82) * (d - 0.82) / 0.03) * 0.6;
                double bloom = Math.exp(-d * d / (1.6 * pulse)) * 0.45 + Math.exp(-d / (1.1 * pulse)) * 0.18;
                double a = Math.min(1, body + bloom);
                if (a < 0.004) continue;
                double rr = body * (cr * 0.85 + rim) + core * 1.7 + bloom * cr;
                double gg = body * (cg * 0.85 + rim) + core * 1.7 + bloom * cg;
                double bb = body * (cb * 0.85 + rim) + core * 1.7 + bloom * cb;
                p[y * S + x] = emit(rr / a, gg / a, bb / a, a);
            }
            return b;
        });
    }

    // ------------------------------------------------------------------------------------------ fireball
    static final int FIRE_STAGES = 6, FIRE_VARIANTS = 3, FIRE_S = 48;

    /**
     * Turbulent fireball texture. stage 0 is white-hot, later stages cool through the tint colour toward dark
     * smoke with glowing embers.
     */
    static BufferedImage fire(Color tint, int variant, int stage) {
        long key = 4_000_000_000L + ((long) (tint.getRGB() & 0xFFFFFF) << 8) + variant * 16L + stage;
        return CACHE.computeIfAbsent(key, kk -> {
            int S = FIRE_S;
            BufferedImage b = img(S, S);
            int[] p = px(b);
            double heat = 1 - stage / (FIRE_STAGES - 1.0);
            double tr = tint.getRed() / 255.0, tg = tint.getGreen() / 255.0, tb = tint.getBlue() / 255.0;
            double seed = variant * 31.7 + 5;
            for (int y = 0; y < S; y++) for (int x = 0; x < S; x++) {
                double dx = (x + 0.5 - S / 2.0) / (S / 2.0), dy = (y + 0.5 - S / 2.0) / (S / 2.0);
                double d = Math.sqrt(dx * dx + dy * dy);
                // billowing edge: low-frequency lumps plus fine turbulence, no regular lobes
                double n = R3.fbm(dx * 1.7 + seed, dy * 1.7, seed * 0.3 + stage * 0.18, 4);
                double fine = R3.fbm(dx * 6 - seed, dy * 6, 7 + stage * 0.4, 2);
                double edge = 0.55 + 0.42 * n + 0.1 * (fine - 0.5);
                double m = R3.smooth(edge, edge - 0.25, d);
                if (m <= 0.003) continue;
                double tex = R3.fbm(dx * 5 + seed, dy * 5 - seed, 3.3 + stage * 0.3, 3);
                double t = Math.max(0, Math.min(1, (1 - d / edge) * 0.9 + (tex - 0.5) * 0.9));
                double h = heat * (0.45 + 0.75 * t);           // local temperature
                // white -> yellow -> tint -> deep red -> smoke
                double r, g, bl;
                if (h > 0.75) { double k = (h - 0.75) / 0.25; r = 1.6; g = 1.3 + 0.3 * k; bl = 0.8 + 0.8 * k; }
                else if (h > 0.45) { double k = (h - 0.45) / 0.3; r = R3.lerp(tr * 1.3 + 0.2, 1.6, k); g = R3.lerp(tg * 1.1 + 0.15, 1.3, k); bl = R3.lerp(tb * 0.9, 0.8, k); }
                else if (h > 0.18) { double k = (h - 0.18) / 0.27; r = R3.lerp(0.35, tr * 1.3 + 0.2, k); g = R3.lerp(0.08, tg * 1.1 + 0.15, k); bl = R3.lerp(0.06, tb * 0.9, k); }
                else { double k = h / 0.18; r = R3.lerp(0.13, 0.35, k); g = R3.lerp(0.11, 0.08, k); bl = R3.lerp(0.14, 0.06, k); }
                double a = m * (heat > 0.5 ? 1 : 0.55 + 0.45 * heat * 2) * (0.75 + 0.25 * tex);
                p[y * S + x] = emit(r, g, bl, a);
            }
            return b;
        });
    }

    // ------------------------------------------------------------------------------------------ smoke
    static final int SMOKE_S = 48;

    static BufferedImage smoke(Color c, int variant) {
        long key = 5_000_000_000L + ((long) (c.getRGB() & 0xFFFFFF) << 4) + variant;
        return CACHE.computeIfAbsent(key, kk -> {
            int S = SMOKE_S;
            BufferedImage b = img(S, S);
            int[] p = px(b);
            double cr = c.getRed() / 255.0, cg = c.getGreen() / 255.0, cb = c.getBlue() / 255.0;
            double seed = variant * 17.3 + 2;
            for (int y = 0; y < S; y++) for (int x = 0; x < S; x++) {
                double dx = (x + 0.5 - S / 2.0) / (S / 2.0), dy = (y + 0.5 - S / 2.0) / (S / 2.0);
                double d = Math.sqrt(dx * dx + dy * dy);
                double n = R3.fbm(dx * 2.2 + seed, dy * 2.2, seed, 4);
                double a = R3.smooth(1.0, 0.25, d + (n - 0.5) * 0.7) * (0.55 + 0.45 * n);
                if (a < 0.004) continue;
                // lit from the upper-left like everything else
                double lit = 0.75 + 0.5 * Math.max(0, -(dx * 0.62 + dy * 0.5)) * (1 - d) + (n - 0.5) * 0.4;
                p[y * S + x] = emit(cr * lit, cg * lit, cb * lit, a);
            }
            return b;
        });
    }

    /**
     * Smoke puff pre-scaled to diameter d (quantised: 2 px steps up to 24, then 4 px, capped at 200) so particles
     * take Java2D's unscaled blit path instead of a per-particle bilinear resample. Built lazily, cached.
     */
    static BufferedImage smokeAt(Color c, int variant, int d) {
        d = d <= 24 ? Math.max(2, (d + 1) & ~1) : Math.min(200, (d + 2) & ~3);
        long key = 9_000_000_000L + ((long) (c.getRGB() & 0xFFFFFF) << 12) + ((long) variant << 8) + d;
        final int dd = d;
        BufferedImage hit = CACHE.get(key);
        if (hit != null) return hit;
        // build the source puff OUTSIDE the mapping function: ConcurrentHashMap forbids touching other keys inside it
        final BufferedImage src = smoke(c, variant);
        return CACHE.computeIfAbsent(key, kk -> {
            BufferedImage b = img(dd, dd);
            Graphics2D g = b.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(src, 0, 0, dd, dd, null);
            g.dispose();
            return b;
        });
    }

    // ------------------------------------------------------------------------------------------ muzzle flash
    static final int FLASH_S = 40;

    /** Forward-pointing muzzle flash (toward +x), centre of the image at the muzzle. */
    static BufferedImage flash(Color c) {
        long key = 6_000_000_000L + (c.getRGB() & 0xFFFFFF);
        return CACHE.computeIfAbsent(key, kk -> {
            int S = FLASH_S;
            BufferedImage b = img(S, S);
            int[] p = px(b);
            double cr = c.getRed() / 255.0, cg = c.getGreen() / 255.0, cb = c.getBlue() / 255.0;
            for (int y = 0; y < S; y++) for (int x = 0; x < S; x++) {
                double dx = x + 0.5 - S / 2.0, dy = y + 0.5 - S / 2.0;
                double d = Math.sqrt(dx * dx + dy * dy);
                double ang = Math.atan2(dy, dx);
                double fwd = Math.max(0, Math.cos(ang));
                double petals = Math.pow(Math.abs(Math.cos(ang * 2)), 12) * 0.5 + Math.pow(fwd, 6) * 1.2;
                double reach = 3 + 15 * petals;
                double a = Math.exp(-d / reach * 2.2) * Math.min(1, 0.4 + petals) + Math.exp(-d * d / 10.0);
                a = Math.min(1, a);
                if (a < 0.004) continue;
                double core = Math.exp(-d * d / 8.0);
                p[y * S + x] = emit(cr + core * 1.5, cg + core * 1.5, cb + core * 1.5, a);
            }
            return b;
        });
    }

    // ------------------------------------------------------------------------------------------ shield
    static final int SHIELD_S = 84;

    /** Shield bubble: Fresnel rim plus a faint hex lattice, in the player's cyan. */
    static BufferedImage shield(int phase) {
        long key = 7_000_000_000L + phase;
        return CACHE.computeIfAbsent(key, kk -> {
            int S = SHIELD_S;
            BufferedImage b = img(S, S);
            int[] p = px(b);
            double R = S / 2.0 - 3;
            for (int y = 0; y < S; y++) for (int x = 0; x < S; x++) {
                double dx = x + 0.5 - S / 2.0, dy = y + 0.5 - S / 2.0;
                double d = Math.sqrt(dx * dx + dy * dy) / R;
                if (d > 1.12) continue;
                double a;
                if (d <= 1) {
                    double nz = Math.sqrt(1 - d * d);
                    double fres = Math.pow(1 - nz, 2.5);
                    // hex lattice on the sphere (projected), animated by phase
                    double[] h = Models.hexCell(dx / nz * 0.9 + phase * 1.7, dy / nz * 0.9, 6.0);
                    double line = Math.exp(-h[2] * h[2] / 0.25) * 0.35 * (0.3 + fres);
                    double sun = Math.max(0, -(dx * 0.55 + dy * 0.45) / R + nz * 0.7);
                    double glint = Math.pow(sun, 30) * 0.5;
                    a = Math.min(1, fres * 0.85 + line + glint + 0.03);
                } else {
                    a = Math.exp(-(d - 1) * (d - 1) / 0.0025) * 0.5;
                }
                if (a < 0.004) continue;
                p[y * S + x] = emit(0.25 + a * 0.5, 0.9, 1.1, a);
            }
            return b;
        });
    }
}
