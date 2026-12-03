package homebound;

import homebound.R3.Mesh;
import homebound.R3.Model;
import homebound.R3.Surf;

/**
 * "The Hollow Crown": an armoured chitin torus crowned with ten tarnished-gold spires around an exposed eye.
 * Three body bakes (one per phase) show escalating damage: cracked plates, then torn-off plates exposing the
 * glowing interior and snapped spires. The turret ring (8-fold symmetric, so its frames only span 45 degrees)
 * and the eye (one bake per phase colour) are separate layers animated at runtime.
 */
final class BossModels {
    private BossModels() { }

    static double[] v(double x, double y, double z) { return new double[]{x, y, z}; }

    static final int SPIRES = 10;
    static final double RING_R = 60;
    static final double[][] PHASE_COL = {R3.col(0xFFC94A), R3.col(0xFF8A2A), R3.col(0xFF3D5A)};
    static Sprites.Set[] eye = new Sprites.Set[3];

    static void queue() {
        for (int p = 0; p < 3; p++) Assets.boss[p] = Sprites.inPlane(body(p), 1, Math.PI * 2);
        Assets.bossRing = Sprites.inPlane(ring(), 12, Math.PI / 4);
        for (int p = 0; p < 3; p++) eye[p] = Sprites.inPlane(eye(p), 1, Math.PI * 2);
    }

    /** True if spire i is snapped off in this damage state. */
    static boolean snapped(int dmg, int i) {
        return dmg >= 2 && (i == 2 || i == 5 || i == 9) || dmg >= 1 && i == 7;
    }

    static final int PLATES = 12;

    /** Armour plates missing in each damage state. */
    static boolean torn(int dmg, int i) {
        return dmg >= 1 && i == 4 || dmg >= 2 && (i == 1 || i == 7 || i == 9 || i == 10);
    }

    static Model body(int dmg) {
        Mesh m = new Mesh();
        // inner frame torus (visible between and under the armour)
        double[] rs = {40, 43, 50, 62, 76, 87, 92.5, 93, 90, 78, 58, 44, 40};
        double[] zs = {1, 8, 13.5, 16, 15, 10.5, 5, 0, -5, -9, -10, -6, 1};
        m.revolve(rs, zs, 120, 0, Math.PI * 2, 0, 0, 0);
        // armour plates: a shell offset above the frame, split into 12 segments with gaps
        double[] pr = {41.5, 44.2, 51, 62, 76, 88, 94.2, 95};
        double[] pz = {4, 10.6, 16, 18.4, 17.4, 12.6, 5.6, 0.5};
        double gap = Math.toRadians(2.6);
        for (int i = 0; i < PLATES; i++) {
            if (torn(dmg, i)) continue;
            double a0 = i * Math.PI * 2 / PLATES + gap, a1 = (i + 1) * Math.PI * 2 / PLATES - gap;
            m.revolve(pr, pz, 16, a0, a1, 0, 0, 4);
        }
        // the hollow: ribbed inner lip and the dark socket floor
        m.revolve(new double[]{24, 27, 33, 40.5, 42}, new double[]{-3, 3.5, 6, 4, -2}, 90, 0, Math.PI * 2, 0, 0, 1);
        m.revolve(new double[]{0, 12, 25}, new double[]{-4, -4.2, -3.5}, 48, 0, Math.PI * 2, 0, 0, 1);
        // crown blades
        for (int i = 0; i < SPIRES; i++) {
            double a = -Math.PI / 2 + i * Math.PI * 2 / SPIRES;
            double len = (i % 2 == 0 ? 47 : 33);
            boolean snap = snapped(dmg, i);
            if (snap) len *= 0.32;
            double c = Math.cos(a), s = Math.sin(a);
            double[] ts = {0, len * 0.22, len * 0.55, len * 0.85, len};
            double w = i % 2 == 0 ? 11.5 : 9.5;
            double[] rr = {w, w * 0.9, w * 0.58, w * 0.25, snap ? w * 0.55 : 0};
            m.lathe(v(c * 86, s * 86, 3), v(c, s, 0.05), v(0, 0, 1), ts, rr, 6, -Math.PI, Math.PI, 2, 1, 0.5);
            m.lathe(v(c * 82, s * 82, 5), v(c, s, 0), v(0, 0, 1), new double[]{0, 0.5, 6.5, 7}, new double[]{0, w + 2.2, w + 1.6, 0}, 8, -Math.PI, Math.PI, 3, 1, 0.6);
        }
        Model md = new Model();
        md.rig = R3.ALIEN;
        md.mesh = m; md.size = 276; md.ss = 2; md.outline = 0.45; md.aoRadius = 6; md.aoStrength = 1.0;
        md.shadowBias = 0.5;
        md.emissiveLayer = true;
        final int d = dmg;
        md.mats = new R3.Material[]{s -> frame(s, d), s -> lip(s), s -> spire(s, d), s -> gold(s), s -> plate(s, d)};
        return md;
    }

    private static final double[] VEIN = R3.col(0xD65CFF), BREACH = R3.col(0xFF7A2A), GOLD = R3.col(0xC9A24A);

    /** Inner frame: dark ribbed bio-metal lattice; violet light leaks through, hot orange where plates were torn off. */
    static void frame(Surf s, int dmg) {
        double a = Math.atan2(s.py, s.px), r = Math.hypot(s.px, s.py);
        int pi = (int) Math.floor((a / (Math.PI * 2) + 1) * PLATES) % PLATES;
        boolean open = torn(dmg, pi);
        AlienModels.bone(s);
        s.r = 0.03; s.g = 0.025; s.b = 0.035;
        double rib = Math.abs(Math.sin(a * 60));
        double vr = R3.ridge(s.px * 0.16 + 3, s.py * 0.16, s.pz * 0.3), vr2 = R3.ridge(s.px * 0.37 - 5, s.py * 0.37, s.pz * 0.5);
        double lat = 1 - Math.max(R3.smooth(0.9, 0.985, vr), 0.7 * R3.smooth(0.92, 0.99, vr2));
        s.dt += (rib - 0.5) * 0.4;
        s.cavity = 0.45 + 0.4 * lat;
        double[] c = open ? BREACH : VEIN;
        double gl = R3.smooth(0.6, 0.0, lat) * (open ? 1.0 : 0.55);
        double pulse = open ? 1.3 : 0.6;
        s.er = c[0] * gl * pulse; s.eg = c[1] * gl * pulse; s.eb = c[2] * gl * pulse;
        s.xr = c[0] * gl * 2.0; s.xg = c[1] * gl * 2.0; s.xb = c[2] * gl * 2.0;
        if (open) { // charred rim around the hole
            double fa = (a / (Math.PI * 2) + 1) * PLATES; double da = Math.abs(fa - Math.floor(fa) - 0.5);
            double hot = R3.smooth(0.35, 0.5, da);
            s.er += BREACH[0] * 1.5 * hot; s.eg += BREACH[1] * 1.2 * hot; s.eb += BREACH[2] * hot;
        }
    }

    /** Armour plate: chitin with bevelled edges and growth ridges; cracks glow from phase II. */
    static void plate(Surf s, int dmg) {
        double a = Math.atan2(s.py, s.px), r = Math.hypot(s.px, s.py);
        double fa = (a / (Math.PI * 2) + 1) * PLATES;
        int ia = (int) Math.floor(fa) % PLATES;
        double da = fa - Math.floor(fa) - 0.5;     // -0.5..0.5 across the plate
        AlienModels.chitin(s, VEIN, 0, 0.16, 0.6);
        s.irid = 0.3; s.r *= 0.55; s.g *= 0.55; s.b *= 0.55; s.clear = 0.6;
        double edge = R3.smooth(0.36, 0.47, Math.abs(da));
        s.db += da * 0.5 + Math.signum(da) * edge * 0.9;
        s.cavity *= 1 - 0.35 * edge;
        // radial growth ridges
        double ridge = Math.abs(Math.sin(r * 0.42 + ia));
        s.dt += (ridge - 0.5) * 0.15;
        // central spine groove leaking violet
        double sp = R3.smooth(0.05, 0.0, Math.abs(da)) * R3.smooth(48, 56, r) * R3.smooth(90, 82, r);
        s.er += VEIN[0] * 0.4 * sp; s.eg += VEIN[1] * 0.4 * sp; s.eb += VEIN[2] * 0.4 * sp;
        s.xr += VEIN[0] * 1.8 * sp; s.xg += VEIN[1] * 1.8 * sp; s.xb += VEIN[2] * 1.8 * sp;
        if (dmg >= 1) {
            double h = R3.hash(ia, 41, 3);
            double cr = R3.ridge(s.px * 0.09 + ia * 3, s.py * 0.09, s.pz * 0.15);
            double w = R3.smooth(0.95, 0.99, cr) * (dmg >= 2 ? 1 : (h < 0.5 ? 0.8 : 0.25));
            if (w > 0) {
                s.cavity *= 1 - 0.6 * w; s.r *= 0.5; s.g *= 0.5; s.b *= 0.5;
                s.er += BREACH[0] * 1.4 * w; s.eg += BREACH[1] * 1.4 * w; s.eb += BREACH[2] * 1.4 * w;
                s.xr += BREACH[0] * 1.5 * w; s.xg += BREACH[1] * 1.5 * w; s.xb += BREACH[2] * 1.5 * w;
            }
            double scorch = R3.smooth(0.55, 0.72, R3.fbm(s.px * 0.05 + 4, s.py * 0.05, 1, 3)) * (dmg >= 2 ? 0.85 : 0.45);
            s.r *= 1 - 0.7 * scorch; s.g *= 1 - 0.7 * scorch; s.b *= 1 - 0.7 * scorch; s.irid *= 1 - scorch; s.clear *= 1 - scorch * 0.8;
        }
    }

    static void lip(Surf s) {
        AlienModels.bone(s);
        double a = Math.atan2(s.py, s.px);
        double rib = Math.abs(Math.sin(a * 18));
        s.db += (rib - 0.5) * 0.6;
        s.cavity = 0.55 + 0.45 * rib;
        double r = Math.hypot(s.px, s.py);
        if (r < 24.5) { s.r = 0.012; s.g = 0.008; s.b = 0.012; s.metal = 0; s.rough = 0.5; s.clear = 0.6; }
    }

    static void spire(Surf s, int dmg) {
        AlienModels.chitin(s, VEIN, 0, 0.3, 0.5);
        double r = Math.hypot(s.px, s.py);
        // tarnished gold edges toward the tips
        double t = R3.smooth(100, 126, r);
        s.r = R3.lerp(s.r, GOLD[0], t); s.g = R3.lerp(s.g, GOLD[1], t); s.b = R3.lerp(s.b, GOLD[2], t);
        s.metal = R3.lerp(s.metal, 1, t); s.rough = R3.lerp(s.rough, 0.3, t); s.irid *= 1 - t;
        // a snapped spire glows where it broke
        if (dmg >= 1 && s.u > 0) {
            double broken = 0;
            int idx = (int) Math.round(((Math.atan2(s.py, s.px) + Math.PI / 2) / (Math.PI * 2) * SPIRES + SPIRES)) % SPIRES;
            if (snapped(dmg, idx)) broken = R3.smooth(0.5, 0.0, Math.abs(r - (86 + (idx % 2 == 0 ? 47 : 33) * 0.32)) / 3.0);
            if (broken > 0) { s.er += BREACH[0] * 2.5 * broken; s.eg += BREACH[1] * 2.5 * broken; s.eb += BREACH[2] * 2.5 * broken; }
        }
    }

    static void gold(Surf s) {
        double n = R3.noise(s.px * 0.4, s.py * 0.4, s.pz * 0.4);
        s.r = GOLD[0] * (0.7 + 0.3 * n); s.g = GOLD[1] * (0.7 + 0.3 * n); s.b = GOLD[2] * (0.7 + 0.3 * n);
        s.metal = 1; s.rough = 0.32 + 0.15 * n; s.aniso = 0.3;
    }

    /** Rotating turret ring: a raised track with eight domed turret pods (lens lit at runtime by phase). */
    static Model ring() {
        Mesh m = new Mesh();
        m.revolve(new double[]{54, 56, 64, 66}, new double[]{15, 18.5, 18.5, 15}, 96, 0, Math.PI * 2, 0, 0, 0);
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4;
            double cx = Math.cos(a) * RING_R, cy = Math.sin(a) * RING_R;
            m.revolve(new double[]{5.6, 8.2, 8.4, 7.4}, new double[]{17.5, 19.5, 21.5, 23}, 24, 0, Math.PI * 2, cx, cy, 0);
            m.blob(cx, cy, 22.5, 5.4, 5.4, 3.2, 10, 16, d -> 1, 1);
        }
        Model md = new Model();
        md.mesh = m; md.size = 150; md.ss = 2; md.outline = 0.35; md.aoRadius = 3;
        md.shadowBias = 0.3;
        md.emissiveLayer = true;
        md.mats = new R3.Material[]{
                s -> { AlienModels.bone(s); s.r = 0.09; s.g = 0.08; s.b = 0.075; s.rough = 0.3;
                       double a = Math.atan2(s.py, s.px);
                       double notch = Math.abs(Math.sin(a * 32));
                       s.cavity = 0.6 + 0.4 * notch; },
                s -> { s.r = 0.03; s.g = 0.025; s.b = 0.02; s.metal = 0; s.rough = 0.08; s.clear = 1;
                       double nz = Math.max(0, s.nz);
                       s.er = 0.25 * nz; s.eg = 0.2 * nz; s.eb = 0.15 * nz;
                       s.xr = 2.0 * nz; s.xg = 1.8 * nz; s.xb = 1.5 * nz; }};
        return md;
    }

    /** The exposed eye: a glossy lens over a fibrous emissive iris in the phase colour and a slit pupil. */
    static Model eye(int phase) {
        Mesh m = new Mesh();
        m.blob(0, 0, 0, 23, 23, 8.5, 18, 40, d -> 1, 0);
        Model md = new Model();
        md.mesh = m; md.size = 52; md.ss = 3; md.outline = 0.6; md.aoRadius = 2; md.aoStrength = 0.3;
        md.emissiveLayer = true;
        double[] c = PHASE_COL[phase];
        md.mats = new R3.Material[]{s -> {
            double r = Math.hypot(s.px, s.py) / 23;
            double a = Math.atan2(s.py, s.px);
            s.r = 0.004; s.g = 0.004; s.b = 0.006; s.metal = 0; s.rough = 0.05; s.clear = 1; s.clearRough = 0.03;
            double fib = 0.65 + 0.35 * R3.noise(a * 9, r * 6, phase);
            double fib2 = 0.5 + 0.5 * Math.abs(Math.sin(a * 23 + 3 * R3.noise(a * 4, r * 3, 1)));
            double iris = R3.smooth(0.12, 0.24, r) * R3.smooth(0.66, 0.5, r) * fib * (0.55 + 0.45 * fib2);
            double limbal = R3.smooth(0.08, 0.0, Math.abs(r - 0.66)) * 0.5;
            double pupil = R3.smooth(0.13, 0.08, Math.abs(s.px) / 23 + 0.35 * (s.py / 23) * (s.py / 23));
            double inner = R3.smooth(0.4, 0.12, r) * 0.6;
            iris += limbal;
            double e = Math.max(0, iris + inner) * (1 - pupil);
            s.er = c[0] * 0.55 * e; s.eg = c[1] * 0.55 * e; s.eb = c[2] * 0.55 * e;
            s.xr = (c[0] * 1.1 + 0.25 * inner) * e; s.xg = (c[1] * 1.1 + 0.2 * inner) * e; s.xb = (c[2] * 1.1 + 0.15 * inner) * e;
            s.cavity = 1 - 0.3 * R3.smooth(0.85, 1.0, r);
        }};
        return md;
    }
}
