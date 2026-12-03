package homebound;

import homebound.R3.Mesh;
import homebound.R3.Model;
import homebound.R3.Surf;

/**
 * The alien swarm ("bio-mechanical, hard sci-fi horror") plus two small player props (seeker missile, escort
 * drone). Family language shared by every alien: near-black iridescent chitin over dark metal, a wet clear-coat
 * sheen, segmented armour plates whose seams leak sub-surface magenta light, ridged vein networks, and a pulsing
 * emissive organ (the overlay layer, animated at runtime).
 */
final class AlienModels {
    private AlienModels() { }

    static double[] v(double x, double y, double z) { return new double[]{x, y, z}; }

    static final double[] MAGENTA = R3.col(0xD65CFF), RED = R3.col(0xFF3D5A), PINKC = R3.col(0xFF4FA3), HOT = R3.col(0xFFB070);

    /** Gunner hull symmetry (3 armoured claws): frames only need to cover 120 degrees. */
    static final int GUNNER_SYM = 3;

    static void queue() {
        Assets.drone = Sprites.inPlane(drone(), 48, Math.PI * 2);
        Assets.lancer = Sprites.inPlane(lancer(), 48, Math.PI * 2);
        Assets.gunner = Sprites.inPlane(gunner(), 24, Math.PI * 2 / GUNNER_SYM);
        Assets.gunnerGun = Sprites.inPlane(gunnerGun(), 48, Math.PI * 2);
        Assets.missile = Sprites.inPlane(missile(), 32, Math.PI * 2);
        Assets.orbiter = Sprites.inPlane(orbiter(), 1, Math.PI * 2);
        BossModels.queue();
    }

    // ============================================================================================ materials
    /**
     * Chitin shell. vein = sub-surface light colour; seam(s) decides plate seams (returns 0..1 seam strength);
     * veinFreq scales the ridged vein network.
     */
    static void chitin(Surf s, double[] vein, double seam, double veinFreq, double veinAmt) {
        double n = R3.fbm(s.px * 0.35 + 3, s.py * 0.35, s.pz * 0.35, 3);
        s.r = 0.020 + 0.018 * n; s.g = 0.016 + 0.012 * n; s.b = 0.030 + 0.02 * n;
        s.metal = 0.25; s.rough = 0.36 + 0.12 * n;
        s.clear = 0.8; s.clearRough = 0.1;
        s.irid = 0.5;
        // fine growth ridges as bump
        double g = Math.sin(s.px * 1.7 + n * 4) * 0.12;
        s.dt += g;
        // seams: dark grooves with light leaking from below
        if (seam > 0) {
            s.cavity = 1 - 0.55 * seam;
            double k = seam * seam;
            s.er += vein[0] * 0.3 * k; s.eg += vein[1] * 0.3 * k; s.eb += vein[2] * 0.3 * k;
            s.xr += vein[0] * 1.6 * k; s.xg += vein[1] * 1.6 * k; s.xb += vein[2] * 1.6 * k;
        }
        // vein web under the translucent shell
        if (veinAmt > 0) {
            double r = R3.ridge(s.px * veinFreq + 7, s.py * veinFreq, s.pz * veinFreq + 1.3);
            double w = R3.smooth(0.93, 0.985, r) * veinAmt;
            if (w > 0) {
                s.er += vein[0] * 0.12 * w; s.eg += vein[1] * 0.12 * w; s.eb += vein[2] * 0.12 * w;
                s.xr += vein[0] * 0.7 * w; s.xg += vein[1] * 0.7 * w; s.xb += vein[2] * 0.7 * w;
                s.cavity *= 1 - 0.2 * w;
            }
        }
    }

    /** Glossy emissive organ (eye / core). */
    static void organ(Surf s, double[] c, double base, double over) {
        s.r = c[0] * 0.05; s.g = c[1] * 0.05; s.b = c[2] * 0.05;
        s.metal = 0; s.rough = 0.15; s.clear = 1; s.clearRough = 0.04; s.transl = 1;
        double nz = Math.max(0, s.nz);
        double hot = 0.6 + 0.4 * nz;
        s.er = c[0] * base * hot; s.eg = c[1] * base * hot; s.eb = c[2] * base * hot;
        double w = nz * nz * nz * 0.25;
        s.xr = over * (c[0] + w); s.xg = over * (c[1] + w * 0.6); s.xb = over * (c[2] + w * 0.6);
    }

    /** Dark gunmetal bones / exposed frame. */
    static void bone(Surf s) {
        double n = R3.noise(s.px * 0.6, s.py * 0.6, s.pz * 0.6);
        s.r = 0.05 + 0.03 * n; s.g = 0.045 + 0.025 * n; s.b = 0.055 + 0.03 * n;
        s.metal = 0.8; s.rough = 0.42; s.aniso = 0.3; s.clear = 0.3;
    }

    // ============================================================================================ drone
    /** Small fast kamikaze: a seed-shaped carapace, swept blades, forward mandibles and one red eye. */
    static Model drone() {
        Mesh m = new Mesh();
        // body: teardrop carapace
        m.blob(0, 0, 0, 1, 1, 1, 18, 28, d -> {
            double x = d[0];
            double rx = x > 0 ? 9.5 : 12.5, ry = 6.4, rz = 4.6;
            double taper = x < 0 ? 1 - 0.35 * x * x : 1;
            double seg = 1 - 0.05 * Math.abs(Math.sin(x * 9));
            double ex = d[0] * rx, ey = d[1] * ry * taper * seg, ez = d[2] * rz * taper * seg;
            return Math.sqrt(ex * ex + ey * ey + ez * ez);
        }, 0);
        // dorsal crest
        m.lathe(v(0, 0, 3.6), v(1, 0, 0), v(0, 0, 1), new double[]{-10.5, -8, 3, 6.2}, new double[]{0, 1.3, 1.1, 0}, 10, -Math.PI, Math.PI, 1, 1, 0.6);
        for (int sg = -1; sg <= 1; sg += 2) {
            // swept blades
            m.plate(new double[]{3.5, -6.5, -12.5, -7.5}, new double[]{4.4 * sg, 13.2 * sg, 12.6 * sg, 4.2 * sg}, 0.5, -0.5, 0.45, v(0, 0, 0.2), v(1, 0, 0), v(0, 1, 0), v(0, 0, 1), 2);
            // mandibles
            double[] dir = R3.norm(v(1, 0.32 * sg, -0.05));
            m.lathe(v(5.5, 3.2 * sg, 0.4), dir, v(0, 0, 1), new double[]{0, 4, 8.5, 9.6}, new double[]{1.7, 1.3, 0.5, 0}, 10, -Math.PI, Math.PI, 3);
        }
        // eye
        m.blob(7.4, 0, 1.4, 3.0, 2.6, 1.9, 10, 16, d -> 1, 4);
        Model md = new Model();
        md.rig = R3.ALIEN;
        md.mesh = m; md.size = 40; md.ss = 3; md.outline = 0.5; md.aoRadius = 2.2; md.emissiveLayer = true;
        md.shadowBias = 0.15;
        md.mats = new R3.Material[]{
                s -> chitin(s, mix(MAGENTA, RED, 0.7), Math.max(seamBands(s.px + Math.abs(s.py) * 0.9, 4.6, 0.22) * R3.smooth(5, 2, s.px), R3.smooth(0.5, 0, Math.abs(s.py)) * R3.smooth(-6, -3, s.px)), 0.45, 0.6),
                s -> chitin(s, MAGENTA, 0, 0, 0),
                s -> { chitin(s, RED, 0, 0, 0); double e = R3.smooth(0.6, 0.0, Math.abs(Math.abs(s.py) - 8.5) / 4.0) * R3.smooth(-12, -2, s.px) * 0.7;
                       s.xr += RED[0] * e; s.xg += RED[1] * e; s.xb += RED[2] * e; },
                AlienModels::bone,
                s -> organ(s, RED, 1.4, 2.4)};
        return md;
    }

    static double seamBands(double x, double period, double width) {
        double f = x / period;
        double d = Math.abs(f - Math.round(f)) * period;
        return R3.smooth(width, 0, d);
    }

    static double[] mix(double[] a, double[] b, double t) {
        return new double[]{a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t};
    }

    // ============================================================================================ lancer
    /** Needle-spear hunter: long spindle, bone-metal lance tip, thin swept vanes and a glowing rear sac. */
    static Model lancer() {
        Mesh m = new Mesh();
        double[] ts = {-17.5, -16.6, -14.5, -12, -8, -3, 3, 9, 14, 19, 23.5};
        double[] rs = {0, 2.2, 3.0, 2.3, 3.3, 4.2, 3.6, 2.4, 1.4, 0.6, 0};
        m.lathe(v(0, 0, 0), v(1, 0, 0), v(0, 0, 1), ts, rs, 36, -Math.PI, Math.PI, 0, 1, 0.78);
        // lance blade (bone-metal) over the front
        m.lathe(v(0, 0, 0.6), v(1, 0, 0), v(0, 0, 1), new double[]{6, 9, 16, 24.6}, new double[]{0, 2.0, 1.3, 0}, 6, -Math.PI, Math.PI, 2, 1.9, 0.5);
        for (int sg = -1; sg <= 1; sg += 2) {
            m.plate(new double[]{1, -10, -15.5, -6}, new double[]{2.8 * sg, 12.5 * sg, 12.0 * sg, 2.6 * sg}, 0.35, -0.35, 0.3, v(0, 0, 0.3), v(1, 0, 0), v(0, 1, 0), v(0, 0, 1), 1);
        }
        // rear sac
        m.blob(-14.8, 0, 0.5, 2.7, 2.2, 1.8, 10, 14, d -> 1, 3);
        Model md = new Model();
        md.rig = R3.ALIEN;
        md.mesh = m; md.size = 52; md.ss = 3; md.outline = 0.5; md.aoRadius = 2.2; md.emissiveLayer = true;
        md.shadowBias = 0.12;
        double[] hotRed = mix(RED, HOT, 0.25);
        md.mats = new R3.Material[]{
                s -> chitin(s, MAGENTA, seamBands(s.px, 3.4, 0.2) * R3.smooth(12, 6, s.px), 0.5, 0.7),
                s -> { chitin(s, MAGENTA, 0, 0, 0);
                       double e = R3.smooth(0.7, 0, Math.abs(Math.abs(s.py) - (2.8 + (1 - s.px) * -0.85)) ) * 0.6; // leading-edge vein
                       s.xr += MAGENTA[0] * e; s.xg += MAGENTA[1] * e; s.xb += MAGENTA[2] * e; },
                s -> { bone(s); s.r = 0.16; s.g = 0.14; s.b = 0.13; s.rough = 0.25; s.metal = 0.9;
                       double e = R3.smooth(10, 24, s.px); // the lance heats up when charging
                       s.xr = hotRed[0] * 2.5 * e; s.xg = hotRed[1] * 2.5 * e; s.xb = hotRed[2] * 2.5 * e; },
                s -> organ(s, hotRed, 0.6, 1.6)};
        return md;
    }

    // ============================================================================================ gunner
    /** Heavy turret creature: armoured dome with three hooked claws (3-fold symmetric hull). */
    static Model gunner() {
        Mesh m = new Mesh();
        m.blob(0, 0, 0, 1, 1, 1, 20, 36, d -> {
            double a = Math.atan2(d[1], d[0]);
            double lobe = 1 + 0.08 * Math.cos(a * 3);
            double r = 10.5 * lobe;
            double ex = d[0] * r, ey = d[1] * r, ez = d[2] * 7.2;
            return Math.sqrt(ex * ex + ey * ey + ez * ez);
        }, 0);
        for (int k = 0; k < 3; k++) {
            double a = k * Math.PI * 2 / 3;
            double c = Math.cos(a), s = Math.sin(a);
            double[] ex = v(c, s, 0), ey = v(-s, c, 0);
            // hooked claw plate
            double[] px = {6, 15, 21.5, 20.5, 15, 7}, py = {-5.2, -6.2, -2.5, 1.0, 2.2, 4.8};
            m.plate(px, py, 1.4, -1.0, 0.9, v(0, 0, -0.6), ex, ey, v(0, 0, 1), 1);
            // vein sac between claws
            double b = a + Math.PI / 3;
            m.blob(Math.cos(b) * 11.0, Math.sin(b) * 11.0, -0.8, 3.4, 3.4, 2.2, 10, 14, d -> 1 + 0.1 * Math.sin(d[0] * 7 + d[1] * 5), 2);
        }
        Model md = new Model();
        md.rig = R3.ALIEN;
        md.mesh = m; md.size = 48; md.ss = 3; md.outline = 0.5; md.aoRadius = 2.6; md.emissiveLayer = true;
        md.shadowBias = 0.15;
        md.mats = new R3.Material[]{
                s -> { double a = Math.atan2(s.py, s.px), rr = Math.hypot(s.px, s.py);
                       double seam = Math.max(R3.smooth(0.16, 0, Math.abs(Math.sin(a * 6)) * rr * 0.5), R3.smooth(0.5, 0, Math.abs(rr - 7.0)));
                       chitin(s, MAGENTA, seam, 0.5, 0.6); },
                s -> { chitin(s, MAGENTA, 0, 0.45, 0.5); s.metal = 0.3; s.irid = 0.3; s.r *= 0.7; s.g *= 0.7; s.b *= 0.7; },
                s -> { chitin(s, MAGENTA, 0, 0.9, 1.0); s.r = 0.035; s.g = 0.008; s.b = 0.045; s.irid = 0.1; s.transl = 0.5;
                       double nz = Math.max(0, s.nz);
                       s.er += MAGENTA[0] * 0.12 * nz; s.eg += MAGENTA[1] * 0.12 * nz; s.eb += MAGENTA[2] * 0.12 * nz;
                       s.xr += MAGENTA[0] * 0.45 * nz; s.xg += MAGENTA[1] * 0.45 * nz; s.xb += MAGENTA[2] * 0.45 * nz; }};
        return md;
    }

    /** The gunner's head: a fleshy mound with a ribbed gun maw and four jaw prongs, facing +x. */
    static Model gunnerGun() {
        Mesh m = new Mesh();
        m.blob(0, 0, 7.5, 6.8, 6.2, 3.8, 14, 22, d -> 1 + 0.05 * Math.sin(d[0] * 12), 0);
        m.lathe(v(0, 0, 8.4), v(1, 0, 0), v(0, 0, 1), new double[]{2, 6, 12, 17, 19, 19.6}, new double[]{3.6, 3.4, 3.0, 3.1, 3.5, 2.2}, 20, -Math.PI, Math.PI, 1);
        for (int k = 0; k < 4; k++) {
            double a = Math.PI / 4 + k * Math.PI / 2;
            double cy = Math.cos(a), cz = Math.sin(a);
            double[] dir = R3.norm(v(1, cy * 0.35, cz * 0.35));
            m.lathe(v(17.5, cy * 3.0, 8.4 + cz * 3.0), dir, v(0, -cz, cy), new double[]{0, 3, 5.6}, new double[]{1.1, 0.7, 0}, 8, -Math.PI, Math.PI, 2);
        }
        // the maw: glowing throat at the muzzle
        m.blob(19.4, 0, 8.4, 0.8, 2.3, 2.3, 8, 12, d -> 1, 3);
        Model md = new Model();
        md.rig = R3.ALIEN;
        md.mesh = m; md.size = 50; md.ss = 3; md.outline = 0.45; md.aoRadius = 2.0; md.emissiveLayer = true;
        md.shadowBias = 0.12;
        md.mats = new R3.Material[]{
                s -> chitin(s, PINKC, R3.smooth(0.6, 0, Math.abs(Math.hypot(s.px, s.py) - 4.2)), 0.6, 0.5),
                s -> { chitin(s, PINKC, 0, 0, 0); s.metal = 0.6;
                       double rib = Math.abs(Math.sin(s.u * 2.2));
                       s.dt += (rib - 0.5) * 0.5;
                       double charge = R3.smooth(8, 19, s.u) * R3.smooth(0.35, 0.0, rib); // vents light up toward the muzzle
                       s.xr += PINKC[0] * 2.2 * charge; s.xg += PINKC[1] * 2.2 * charge; s.xb += PINKC[2] * 2.2 * charge; },
                AlienModels::bone,
                s -> organ(s, PINKC, 0.4, 2.2)};
        return md;
    }

    // ============================================================================================ player props
    /** Seeker missile: steel body, cyan sensor nose, four small fins. Faces +x. */
    static Model missile() {
        Mesh m = new Mesh();
        m.lathe(v(0, 0, 0), v(1, 0, 0), v(0, 0, 1), new double[]{-6.2, -6.0, 3.2, 5.0, 6.4}, new double[]{0, 1.55, 1.55, 1.1, 0}, 16, -Math.PI, Math.PI, 0);
        for (int sg = -1; sg <= 1; sg += 2) {
            m.plate(new double[]{-2.5, -6.2, -6.2}, new double[]{1.3 * sg, 3.6 * sg, 1.2 * sg}, 0.25, -0.25, 0.15, v(0, 0, 0), v(1, 0, 0), v(0, 1, 0), v(0, 0, 1), 0);
        }
        Model md = new Model();
        md.mesh = m; md.size = 18; md.ss = 4; md.outline = 0.5; md.aoRadius = 1.0;
        double[] steel = R3.col(0xD2D4D8), cyan = R3.col(0x36E2FF);
        md.mats = new R3.Material[]{s -> {
            s.r = steel[0]; s.g = steel[1]; s.b = steel[2]; s.metal = 1; s.rough = 0.25; s.aniso = -0.5;
            if (s.px > 3.6) { s.r = 0.02; s.g = 0.05; s.b = 0.06; s.rough = 0.1; s.metal = 0; s.clear = 1; s.er = cyan[0] * 0.8; s.eg = cyan[1] * 0.8; s.eb = cyan[2] * 0.8; }
            else if (s.px < -5.2) { s.r = 0.06; s.g = 0.06; s.b = 0.06; }
        }};
        return md;
    }

    /** Escort drone: small dark sphere with a green emissive equator band and a sensor lens. */
    static Model orbiter() {
        Mesh m = new Mesh();
        m.blob(0, 0, 0, 4.6, 4.6, 4.6, 14, 20, d -> 1, 0);
        m.revolve(new double[]{4.3, 5.6, 5.6, 4.3}, new double[]{0.5, 0.35, -0.35, -0.5}, 32, 0, Math.PI * 2, 0, 0, 1);
        Model md = new Model();
        md.mesh = m; md.size = 16; md.ss = 4; md.outline = 0.5; md.aoRadius = 1.0;
        double[] green = R3.col(0x5CFF9D);
        md.mats = new R3.Material[]{
                s -> { s.r = 0.35; s.g = 0.37; s.b = 0.4; s.metal = 1; s.rough = 0.3;
                       if (s.pz > 3.4) { s.r = 0.01; s.g = 0.02; s.b = 0.02; s.metal = 0; s.rough = 0.05; s.clear = 1; s.er = green[0] * 0.5; s.eg = green[1] * 0.5; s.eb = green[2] * 0.5; } },
                s -> { s.r = 0.05; s.g = 0.1; s.b = 0.07; s.metal = 0; s.rough = 0.3; s.er = green[0] * 2.2; s.eg = green[1] * 2.2; s.eb = green[2] * 2.2; }};
        return md;
    }
}
