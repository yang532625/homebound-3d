package homebound;

import homebound.R3.Mesh;
import homebound.R3.Model;
import homebound.R3.Surf;

/**
 * Procedural 3D models of the gameplay layer, built for {@link R3}. Units are final screen pixels.
 * Object space: +x is the nose/forward direction, +y starboard (screen down at angle 0), +z toward the camera.
 */
final class Models {
    private Models() { }

    static double[] v(double x, double y, double z) { return new double[]{x, y, z}; }

    // ============================================================================================ HALCYON
    static final double HULL_R = 7.6, HULL_AFT = -22, HULL_FWD = 12, NOSE_TIP = 31.5;
    /** Screen pixels per model unit for the ship (visual size only; the hitbox radius stays 14). */
    static final double SHIP_PPU = 1.1;
    /** Engine bell exits (x, y) for the plumes, in screen pixels relative to the ship centre (facing +x). */
    static final double[][] ENGINES = {{-30.2 * SHIP_PPU, -4.4 * SHIP_PPU}, {-30.6 * SHIP_PPU, 0}, {-30.2 * SHIP_PPU, 4.4 * SHIP_PPU}};

    static Model ship() {
        Mesh m = new Mesh();
        final int STEEL = 0, FLAP = 1, BELL = 2, DARK = 3, RACE = 4, FLAP_TILE = 5;
        double R = HULL_R;
        double[] X = v(1, 0, 0), UP = v(0, 0, 1);
        // hull: aft skirt -> barrel -> ogive nose
        int nn = 16;
        double[] ts = new double[4 + nn], rs = new double[4 + nn];
        ts[0] = -24.6; rs[0] = 0;
        ts[1] = -24.5; rs[1] = R * 0.93;
        ts[2] = -23.0; rs[2] = R * 0.985;
        ts[3] = HULL_AFT; rs[3] = R;
        for (int i = 0; i < nn; i++) {
            double s = i / (nn - 1.0);
            ts[4 + i] = HULL_FWD + s * (NOSE_TIP - HULL_FWD);
            double k = Math.pow(1 - Math.pow(s, 2.0), 0.6);
            if (i == nn - 1) k = 0;
            rs[4 + i] = R * k;
        }
        m.lathe(v(0, 0, 0), X, UP, ts, rs, 64, -Math.PI, Math.PI, STEEL);
        // raceway (chine) along the starboard top
        double ra = -0.85; // phi
        double ry = -Math.sin(ra) * R * 0.98, rz = Math.cos(ra) * R * 0.98;
        m.lathe(v(0, ry, rz), X, UP, new double[]{-21.4, -21.0, 10, 13.5, 14.6}, new double[]{0, 0.75, 0.75, 0.6, 0},
                10, -Math.PI, Math.PI, RACE);
        // flaps (forward small, aft large), hinge fairings
        for (int sgn = -1; sgn <= 1; sgn += 2) {
            int mat = sgn < 0 ? FLAP_TILE : FLAP;
            double[] fx = {20.5, 10.5, 12.2, 17.8}, fy = {5.5, 5.5, 14.0, 13.2};
            double[] ax = {-5.0, -21.5, -21.8, -13.6}, ay = {5.5, 5.5, 19.2, 18.6};
            double[] fyy = new double[4], ayy = new double[4];
            for (int i = 0; i < 4; i++) { fyy[i] = fy[i] * sgn; ayy[i] = ay[i] * sgn; }
            m.plate(fx, fyy, 0.55, -0.55, 0.45, v(0, 0, -0.3), X, v(0, 1, 0), UP, mat);
            m.plate(ax, ayy, 0.6, -0.6, 0.5, v(0, 0, -0.3), X, v(0, 1, 0), UP, mat);
            m.lathe(v(0, sgn * (R - 0.4), 0.9), X, UP, new double[]{-21.9, -21.6, -6, -5.4}, new double[]{0, 1.35, 1.35, 0}, 12, -Math.PI, Math.PI, DARK);
            m.lathe(v(0, sgn * (R - 0.5), 0.8), X, UP, new double[]{10.0, 10.3, 19.8, 20.6}, new double[]{0, 1.05, 1.05, 0}, 12, -Math.PI, Math.PI, DARK);
            // RCS pods
            m.lathe(v(0, sgn * (R - 0.2), 2.4), X, UP, new double[]{21.2, 21.4, 23.6, 23.8}, new double[]{0, 0.9, 0.9, 0}, 8, -Math.PI, Math.PI, DARK);
        }
        // engine bells (point aft)
        double[] bx = v(-1, 0, 0);
        for (double[] e : ENGINES) {
            int nb = 10;
            double[] bt = new double[nb + 1], br = new double[nb + 1];
            double len = -e[0] / SHIP_PPU - 24.0;
            for (int i = 0; i < nb; i++) {
                double s = i / (nb - 1.0);
                bt[i] = s * len;
                br[i] = 1.25 + 1.75 * Math.pow(s, 0.65);
            }
            bt[nb] = len + 0.02; br[nb] = br[nb - 1] - 0.55; // lip
            m.lathe(v(-23.8, e[1] / SHIP_PPU, 0.0), bx, UP, bt, br, 28, -Math.PI, Math.PI, BELL);
        }

        Model md = new Model();
        md.mesh = m;
        md.ppu = SHIP_PPU;
        md.size = 92;
        md.ss = 3;
        md.outline = 0.55;
        md.aoRadius = 3.0;
        md.aoStrength = 1.0;
        md.emissiveLayer = true;
        md.shadowBias = 0.2;
        md.mats = new R3.Material[]{Models::steelHull, s -> flap(s, false), Models::bell, Models::darkMetal, Models::raceway, s -> flap(s, true)};
        return md;
    }

    private static final double[] STEEL_C = R3.col(0xD2D4D8);

    /** Brushed stainless steel barrel with welded ring sections, plus the black hex heat shield on the port side. */
    static void steelHull(Surf s) {
        double x = s.px;
        double phi = Math.atan2(-s.py, s.pz);      // 0 = top, + = port (y < 0)
        double rr = Math.sqrt(s.py * s.py + s.pz * s.pz);
        double arc = phi * HULL_R;
        boolean nose = x > HULL_FWD;
        // ---------------- hex heat-shield tiles (port side), jagged boundary from whole tiles
        double tileSize = 2.1;
        double[] hx = hexCell(x, arc, tileSize);
        double cPhi = hx[1] / HULL_R;
        boolean tiled = cPhi > 0.18 && x > -23.6 && x < NOSE_TIP - 3.5;
        // crew window band
        double wb0 = 9.6, wb1 = 11.4;
        boolean winBand = x > wb0 && x < wb1 && Math.abs(phi) < 1.25;
        if (winBand) {
            double wa = arc / 1.45;
            double f = wa - Math.floor(wa);
            double fx = (x - wb0) / (wb1 - wb0);
            boolean glass = f > 0.22 && f < 0.78 && fx > 0.18 && fx < 0.82;
            if (glass) {
                s.r = 0.012; s.g = 0.02; s.b = 0.035; s.metal = 0; s.rough = 0.06; s.clear = 1; s.clearRough = 0.04;
                int idx = (int) Math.floor(wa);
                double lit = R3.hash2(idx, 77) > 0.25 ? 1 : 0.25;
                s.er = 0.05 * lit; s.eg = 0.035 * lit; s.eb = 0.015 * lit;
                s.xr = 0.9 * lit; s.xg = 0.55 * lit; s.xb = 0.2 * lit;
                return;
            }
            // frame: dark anodised
            s.r = 0.06; s.g = 0.065; s.b = 0.075; s.metal = 0.6; s.rough = 0.35;
            return;
        }
        if (tiled) {
            double edge = hx[2]; // distance to the hex edge (units)
            int ti = (int) hx[3], tj = (int) hx[4];
            double h = R3.hash(ti, tj, 5);
            double tone = 0.010 + 0.008 * h;
            if (R3.hash(ti, tj, 9) > 0.965) tone = 0.035; // replaced tile
            double gap = 0.13;
            if (edge < gap) { // grout
                s.r = 0.004; s.g = 0.004; s.b = 0.004; s.metal = 0; s.rough = 0.95; s.cavity = 0.3;
            } else {
                s.r = tone; s.g = tone * 0.98; s.b = tone * 0.97; s.metal = 0; s.rough = 0.62 + 0.16 * R3.hash(ti, tj, 3);
                // pillowed tile: tilt toward the edges
                double k = R3.smooth(gap + 0.3, gap, edge) * 0.25;
                s.dt = (x - hx[0]) * k; s.db = -(arc - hx[1]) * k;
            }
            s.sheen = 0.12;
            return;
        }
        // ---------------- steel
        double ring = (x + 22) / 3.7;
        int ri = (int) Math.floor(ring);
        double rf = ring - ri;
        double rt = R3.hash(ri, 3, 1) - 0.5;
        double streak = R3.noise(x * 0.22, arc * 5.5, 3.1) * 0.6 + R3.noise(x * 0.06, arc * 2.2, 8.4) * 0.4;
        double br = 0.92 + 0.12 * rt + 0.16 * (streak - 0.5);
        s.r = STEEL_C[0] * br; s.g = STEEL_C[1] * br; s.b = STEEL_C[2] * br * 1.02;
        s.metal = 1;
        s.rough = 0.24 + 0.06 * rt + 0.10 * (streak - 0.5);
        s.aniso = -0.6;
        // weld seam between ring sections (not on the nose)
        if (!nose) {
            double d = Math.min(rf, 1 - rf) * 3.7;
            if (d < 0.32) {
                double k = (rf < 0.5 ? 1 : -1) * 0.9 * (1 - d / 0.32);
                s.dt = k;
                s.rough += 0.1;
                s.cavity = 0.7 + 0.3 * d / 0.32;
            }
        } else {
            // nose panels: two lateral seams
            double pd = Math.abs(((x - HULL_FWD) / 6.3) % 1.0 - 0.5);
            if (pd > 0.46) s.cavity = 0.8;
        }
        // seam along the tile boundary
        double dB = Math.abs(phi - 0.18) * HULL_R;
        if (dB < 0.5) s.cavity *= 0.75 + 0.5 * dB;
        // weathering: soot and heat tint toward the engines, faint vertical drips
        double soot = R3.smooth(-12, -23.5, x) * (0.45 + 0.55 * R3.fbm(x * 0.35, arc * 0.8, 2.2, 3));
        double heat = R3.smooth(-15, -23.5, x);
        s.r *= 1 - 0.55 * soot; s.g *= 1 - 0.57 * soot; s.b *= 1 - 0.6 * soot;
        s.r *= 1 + 0.10 * heat; s.b *= 1 - 0.12 * heat;
        s.rough += 0.18 * soot;
        double drip = R3.noise(x * 0.05, arc * 1.7, 5.5);
        s.r *= 0.96 + 0.06 * drip; s.g *= 0.96 + 0.06 * drip; s.b *= 0.96 + 0.06 * drip;
        // aft bulkhead disk (the cap behind the barrel)
        if (x < -24.0 && rr < HULL_R * 0.9) {
            s.r = 0.05; s.g = 0.05; s.b = 0.055; s.metal = 0.8; s.rough = 0.5; s.aniso = 0;
        }
    }

    static void flap(Surf s, boolean tiles) {
        double x = s.px, y = Math.abs(s.py);
        if (tiles) {
            double[] hx = hexCell(x, y, 2.0);
            int ti = (int) hx[3], tj = (int) hx[4];
            double tone = 0.010 + 0.008 * R3.hash(ti, tj, 7);
            if (hx[2] < 0.13) { s.r = 0.004; s.g = 0.004; s.b = 0.004; s.rough = 0.9; s.cavity = 0.6; }
            else { s.r = tone; s.g = tone; s.b = tone * 1.03; s.rough = 0.65;
                double k = R3.smooth(0.45, 0.15, hx[2]) * 0.25; s.dt = (x - hx[0]) * k; s.db = (y - hx[1]) * k; }
            s.metal = 0;
            s.sheen = 0.12;
            return;
        }
        double streak = R3.noise(x * 0.2, y * 4.5, 1.7);
        double br = 0.86 + 0.14 * (streak - 0.5);
        s.r = STEEL_C[0] * br; s.g = STEEL_C[1] * br; s.b = STEEL_C[2] * br;
        s.metal = 1; s.rough = 0.34 + 0.1 * (streak - 0.5); s.aniso = -0.5;
        // hinge-line panel seam
        if (Math.abs(y - 9.4) < 0.25) s.cavity = 0.65;
        double soot = R3.smooth(-8, -22, x) * 0.5 * R3.fbm(x * 0.4, y * 0.4, 4.4, 2);
        s.r *= 1 - soot; s.g *= 1 - soot; s.b *= 1 - soot;
    }

    static void bell(Surf s) {
        double t = s.u;             // 0 at the throat, ~6.5 at the exit
        double ph = s.v;
        double len = 6.6;
        double f = R3.clamp(t / len, 0, 1);
        // regeneratively cooled wall: fine tubes along the bell
        double tube = Math.sin(ph * 36);
        s.db = tube * 0.22;
        // heat tint bands: straw -> bronze -> blue/violet toward the exit
        double[] a = {0.62, 0.36, 0.22}, b = {0.42, 0.25, 0.16}, c = {0.22, 0.20, 0.34};
        double k1 = R3.smooth(0.15, 0.5, f), k2 = R3.smooth(0.55, 0.95, f);
        s.r = R3.lerp(R3.lerp(a[0], b[0], k1), c[0], k2);
        s.g = R3.lerp(R3.lerp(a[1], b[1], k1), c[1], k2);
        s.b = R3.lerp(R3.lerp(a[2], b[2], k1), c[2], k2);
        s.metal = 1; s.rough = 0.3; s.aniso = -0.4;
        if (t > len - 0.05) { // inner lip: hot
            s.r = 0.05; s.g = 0.04; s.b = 0.04; s.metal = 0.5; s.rough = 0.5;
            s.xr = 2.2; s.xg = 0.9; s.xb = 0.35;
        }
        if (t < 0.9) s.cavity = 0.6 + 0.4 * t / 0.9;
        // engine heat glow near the exit, shown with thrust (overlay layer)
        double glow = R3.smooth(0.75, 1.0, f);
        s.xr += 0.9 * glow; s.xg += 0.42 * glow; s.xb += 0.25 * glow;
    }

    static void darkMetal(Surf s) {
        double n = R3.noise(s.px * 0.5, s.py * 0.5, s.pz * 0.5);
        s.r = 0.07 + 0.02 * n; s.g = 0.075 + 0.02 * n; s.b = 0.085 + 0.02 * n;
        s.metal = 0.85; s.rough = 0.38; s.aniso = 0.3;
    }

    static void raceway(Surf s) {
        double br = 0.8 + 0.1 * R3.noise(s.px * 0.3, 0, 2);
        s.r = STEEL_C[0] * br; s.g = STEEL_C[1] * br; s.b = STEEL_C[2] * br;
        s.metal = 1; s.rough = 0.28; s.aniso = 0.6;
        double seg = (s.px + 21) / 2.4;
        if (seg - Math.floor(seg) < 0.12) s.cavity = 0.6;
    }

    // ============================================================================================ asteroids
    static final int ROCK = 0, ICE = 1, CRYSTAL = 2, MOLTEN = 3;

    /** Visual canvas size for an asteroid of collision radius R. */
    static int rockCanvas(double R) { return (int) Math.ceil(R * 2.2 + 6) | 1; }

    /**
     * Lumpy cratered asteroid. Mean radius ~0.92 R, silhouette never far beyond R (R = collision radius).
     * Shape: elongated ellipsoid x fBm lumps x crater bowls with raised rims. Crystal rocks also grow prisms.
     */
    static Model asteroid(int kind, double R, int variant) {
        java.util.Random rnd = new java.util.Random(variant * 7919L + kind * 131L + (long) R * 17);
        double seed = rnd.nextDouble() * 100;
        double ex = 1 + rnd.nextDouble() * 0.22, ey = 1 - rnd.nextDouble() * 0.12, ez = 1 - rnd.nextDouble() * 0.15;
        int nc = kind == ICE ? 4 : 7 + (int) (R / 8);
        double[][] cr = new double[nc][];
        for (int i = 0; i < nc; i++) {
            double[] d = R3.norm(new double[]{rnd.nextGaussian(), rnd.nextGaussian(), rnd.nextGaussian()});
            double size = (i < 2 ? 0.45 : 0.16 + rnd.nextDouble() * 0.28);
            cr[i] = new double[]{d[0], d[1], d[2], size, 0.08 + rnd.nextDouble() * 0.08};
        }
        double lump = kind == ICE ? 0.12 : kind == MOLTEN ? 0.16 : 0.2;
        java.util.function.ToDoubleFunction<double[]> rad = d -> {
            double x = d[0] * ex, y = d[1] * ey, z = d[2] * ez;
            double base = Math.sqrt(x * x + y * y + z * z);
            double n = R3.fbm(d[0] * 1.6 + seed, d[1] * 1.6, d[2] * 1.6, 4) - 0.5;
            double fine = R3.fbm(d[0] * 5 + seed, d[1] * 5, d[2] * 5, 2) - 0.5;
            double r = base * (1 + n * lump * 2 + fine * 0.04);
            for (double[] c : cr) {
                double dot = d[0] * c[0] + d[1] * c[1] + d[2] * c[2];
                double ang = Math.acos(Math.max(-1, Math.min(1, dot)));
                double q = ang / c[3];
                if (q < 1.6) {
                    double bowl = q < 1 ? (q * q - 1) * c[4] : 0;
                    double rim = Math.exp(-(q - 1) * (q - 1) / 0.04) * c[4] * 0.35;
                    r += bowl + rim;
                }
            }
            return r * 0.86;
        };
        Mesh m = new Mesh();
        int sub = R > 40 ? 5 : R > 20 ? 4 : 3;
        m.icoBlob(sub, d -> rad.applyAsDouble(d) * R, 0);
        if (kind == CRYSTAL && R > 20) {
            int np = R > 40 ? 5 : 3;
            for (int i = 0; i < np; i++) {
                double[] d = R3.norm(new double[]{rnd.nextGaussian(), rnd.nextGaussian(), Math.abs(rnd.nextGaussian()) * 0.7});
                double base = rad.applyAsDouble(d) * R * 0.82;
                double len = R * (0.22 + rnd.nextDouble() * 0.16), w = R * (0.07 + rnd.nextDouble() * 0.04);
                double[] o = {d[0] * base, d[1] * base, d[2] * base};
                double[] tilt = R3.norm(new double[]{d[0] + rnd.nextGaussian() * 0.3, d[1] + rnd.nextGaussian() * 0.3, d[2] + rnd.nextGaussian() * 0.3});
                double[] r0 = R3.norm(R3.cross(tilt, new double[]{0.3, 0.5, 0.8}));
                m.lathe(o, tilt, r0, new double[]{0, len * 0.72, len}, new double[]{w, w * 0.95, 0}, 6, 0, Math.PI * 2, 1);
            }
        }
        Model md = new Model();
        md.mesh = m;
        md.size = rockCanvas(R);
        md.ss = R > 20 ? 2 : 3;
        md.outline = 0.4;
        md.aoRadius = R * 0.18;
        md.aoStrength = 0.8;
        md.shadowBias = 0.25 + R * 0.006;
        md.emissiveLayer = kind == MOLTEN;
        md.vertexShade = true;
        final double sd = seed, RR = R;
        R3.Material crystal = s -> {
            s.r = 0.30; s.g = 0.16; s.b = 0.62; s.metal = 0; s.rough = 0.12; s.clear = 1; s.clearRough = 0.05;
            s.transl = 0.9; s.irid = 0.3;
            s.er = 0.10; s.eg = 0.04; s.eb = 0.30;
            double f = Math.abs(Math.sin(s.v * 3)); // facets
            s.db = (f - 0.5) * 0.6;
        };
        R3.Material surf = switch (kind) {
            case ICE -> s -> ice(s, sd, RR);
            case CRYSTAL -> s -> crystalRock(s, sd, RR);
            case MOLTEN -> s -> molten(s, sd, RR);
            default -> s -> regolith(s, sd, RR);
        };
        md.mats = new R3.Material[]{surf, crystal};
        return md;
    }

    /** Bump from 3D noise: adds to s.dt / s.db from the noise gradient along the tangent frame. */
    private static double bump(Surf s, double freq, double amp, double seed) {
        double bx = s.ny * s.tz - s.nz * s.ty, by = s.nz * s.tx - s.nx * s.tz, bz = s.nx * s.ty - s.ny * s.tx;
        double e = 0.35 / freq;
        double x = s.px, y = s.py, z = s.pz;
        double h0 = R3.fbm(x * freq + seed, y * freq, z * freq, 3);
        double ht = R3.fbm((x + s.tx * e) * freq + seed, (y + s.ty * e) * freq, (z + s.tz * e) * freq, 3);
        double hb = R3.fbm((x + bx * e) * freq + seed, (y + by * e) * freq, (z + bz * e) * freq, 3);
        s.dt += (ht - h0) / e * amp;
        s.db += (hb - h0) / e * amp;
        return h0;
    }

    static void regolith(Surf s, double seed, double R) {
        double k = 1.0 / Math.max(6, R * 0.35);
        double n = R3.fbm(s.px * k * 0.6 + seed, s.py * k * 0.6, s.pz * k * 0.6, 4);
        double h = bump(s, k * 2.2, 0.9, seed + 3);
        double dark = R3.smooth(0.35, 0.6, n);
        s.r = R3.lerp(0.050, 0.105, dark) * (0.8 + 0.4 * h);
        s.g = R3.lerp(0.043, 0.088, dark) * (0.8 + 0.4 * h);
        s.b = R3.lerp(0.038, 0.074, dark) * (0.8 + 0.4 * h);
        double speck = R3.noise(s.px * 1.3 + seed, s.py * 1.3, s.pz * 1.3);
        if (speck > 0.82) { double f = (speck - 0.82) * 2.5; s.r += 0.06 * f; s.g += 0.055 * f; s.b += 0.05 * f; }
        s.rough = 0.92; s.metal = 0; s.sheen = 0.25;
        s.cavity = 0.75 + 0.25 * h;
    }

    static void ice(Surf s, double seed, double R) {
        double k = 1.0 / Math.max(6, R * 0.4);
        double n = R3.fbm(s.px * k + seed, s.py * k, s.pz * k, 4);
        double h = bump(s, k * 2.0, 0.5, seed + 1);
        double frost = R3.smooth(0.64, 0.8, n) * 0.85;
        double deep = R3.smooth(0.5, 0.3, n);
        s.r = R3.lerp(R3.lerp(0.09, 0.035, deep), 0.36, frost); s.g = R3.lerp(R3.lerp(0.16, 0.075, deep), 0.42, frost); s.b = R3.lerp(R3.lerp(0.24, 0.14, deep), 0.5, frost);
        s.rough = R3.lerp(0.18, 0.6, frost); s.clear = 0.7 - frost * 0.5; s.clearRough = 0.06;
        s.transl = 0.35 * (1 - frost * 0.6);
        s.metal = 0;
        double crack = R3.ridge(s.px * k * 2.5 + seed, s.py * k * 2.5, s.pz * k * 2.5);
        if (crack > 0.93) { double f = (crack - 0.93) / 0.07; s.r *= 1 - 0.6 * f; s.g *= 1 - 0.45 * f; s.b *= 1 - 0.25 * f; s.cavity = 0.7; }
        s.cavity *= 0.85 + 0.15 * h;
        s.er = 0.004; s.eg = 0.012; s.eb = 0.03;
    }

    static void crystalRock(Surf s, double seed, double R) {
        regolith(s, seed, R);
        s.r *= 0.6; s.g *= 0.55; s.b *= 0.8;
        double k = 1.0 / Math.max(5, R * 0.3);
        double v = R3.ridge(s.px * k + seed, s.py * k, s.pz * k);
        if (v > 0.84) {
            double f = R3.smooth(0.84, 0.95, v);
            s.r = R3.lerp(s.r, 0.34, f); s.g = R3.lerp(s.g, 0.15, f); s.b = R3.lerp(s.b, 0.75, f);
            s.rough = R3.lerp(s.rough, 0.1, f); s.clear = f; s.irid = 0.4 * f; s.sheen = 0;
            s.er = 0.16 * f; s.eg = 0.05 * f; s.eb = 0.42 * f;
        }
    }

    static void molten(Surf s, double seed, double R) {
        double k = 1.0 / Math.max(6, R * 0.35);
        double h = bump(s, k * 2.4, 1.0, seed + 5);
        s.r = 0.022 + 0.014 * h; s.g = 0.018 + 0.01 * h; s.b = 0.017 + 0.009 * h;
        s.rough = 0.8; s.metal = 0; s.sheen = 0.2;
        double c1 = R3.ridge(s.px * k * 0.95 + seed, s.py * k * 0.95, s.pz * k * 0.95);
        double c2 = R3.ridge(s.px * k * 3.4 - seed, s.py * k * 3.4, s.pz * k * 3.4);
        double crack = Math.max(R3.smooth(0.92, 0.985, c1), 0.35 * R3.smooth(0.965, 0.995, c2));
        double warm = R3.smooth(0.8, 0.94, c1) * 0.2;
        if (crack > 0.01 || warm > 0.01) {
            double t = crack;
            s.er = 3.2 * t + warm * 0.5; s.eg = 1.1 * t * t + warm * 0.1; s.eb = 0.15 * t * t * t;
            s.xr = 2.5 * t + warm * 0.6; s.xg = 1.3 * t * t + warm * 0.12; s.xb = 0.25 * t * t;
            s.r = R3.lerp(s.r, 0.2, t); s.rough = R3.lerp(s.rough, 0.4, t); s.cavity = 1 - 0.3 * t;
        }
    }

    // ------------------------------------------------------------------------------------------ hex grid
    private static final ThreadLocal<double[]> HEXT = ThreadLocal.withInitial(() -> new double[5]);

    /**
     * Hex cell lookup for a pointy-top grid of the given size in plane (x, y). out = {cx, cy, edgeDist, i, j}.
     */
    static double[] hexCell(double x, double y, double size) {
        double[] out = HEXT.get();
        double q = (Math.sqrt(3) / 3 * x - 1.0 / 3 * y) / size;
        double r = (2.0 / 3 * y) / size;
        // cube round
        double cx = q, cz = r, cy = -q - r;
        double rx = Math.round(cx), ry = Math.round(cy), rz = Math.round(cz);
        double dx = Math.abs(rx - cx), dy = Math.abs(ry - cy), dz = Math.abs(rz - cz);
        if (dx > dy && dx > dz) rx = -ry - rz;
        else if (dy > dz) ry = -rx - rz;
        else rz = -rx - ry;
        double hx = size * Math.sqrt(3) * (rx + rz / 2), hy = size * 1.5 * rz;
        // distance to edge: apothem minus max projection onto the 3 edge normals
        double ox = x - hx, oy = y - hy;
        double ap = size * Math.sqrt(3) / 2;
        double p1 = Math.abs(ox), p2 = Math.abs(ox * 0.5 + oy * 0.8660254), p3 = Math.abs(ox * 0.5 - oy * 0.8660254);
        double edge = ap - Math.max(p1, Math.max(p2, p3));
        out[0] = hx; out[1] = hy; out[2] = edge; out[3] = rx; out[4] = rz;
        return out;
    }
}
