package homebound;

/**
 * Cinematic explosions for the GPU actors layer (visual only: never touches the simulation or Art.RNG).
 * <p>
 * The simulation's Particles.explosion() always adds one motionless FIRE core; G3Actors detects it, works out
 * what died there (drone, lancer, gunner, rock size, boss, the HALCYON) and calls {@link #spawn}. Each blast is
 * then rebuilt on the GPU from a seed, with no per-frame allocation:
 * <ul>
 *   <li>a white-hot detonation core with a short anamorphic streak;</li>
 *   <li>a cluster of volumetric fireball lobes (domain-warped fbm on spheres, black-body temperature that cools
 *       white, orange, deep red, then black smoke, eroding as it burns out);</li>
 *   <li>billowing smoke lit by the Sun and from below by the fire, drifting up the screen and thinning out;</li>
 *   <li>a soft heat-haze ring (the shockwave itself comes from the simulation's ring, restyled);</li>
 *   <li>motion-blurred embers (a pooled particle set);</li>
 *   <li>a brief point light that lights nearby actors (up to three at once, see {@link #lights}).</li>
 * </ul>
 * Everything is drawn into the "mid" batch, depth-tested just under the play plane, so actors stay on top and
 * enemy bullets (drawn later, in the "over" batch) are never hidden by fire or smoke.
 */
final class G3AXplo {
    static final int NORMAL = 0, BOSS = 1, SHIP = 2;

    private static final int MAX = 96;
    private final double[] x = new double[MAX], y = new double[MAX], R = new double[MAX], age = new double[MAX], life = new double[MAX],
            hgt = new double[MAX];
    private final int[] kind = new int[MAX], seed = new int[MAX];
    private final float[] cr = new float[MAX], cg = new float[MAX], cb = new float[MAX];
    private int n;

    private static final int EMAX = 1800;
    private final double[] ex = new double[EMAX], ey = new double[EMAX], evx = new double[EMAX], evy = new double[EMAX],
            el = new double[EMAX], em = new double[EMAX], es = new double[EMAX];
    private int en;

    private final java.util.Random rnd = new java.util.Random(0x5EED);
    private int seedCtr = 1;

    void clear() { n = 0; en = 0; }

    int count() { return n; }

    /** A new blast of visual radius r (px) at (px, py); col is the victim's main colour (linear rgb). */
    void spawn(double px, double py, double r, int k, float[] col, double delay) { spawn(px, py, r, k, col, delay, -20); }

    /**
     * height: world height of the blast's billboards. Ordinary kills burn just under the plane (actors stay on top);
     * blasts tearing through the boss's hull burn above it (+45) so the Crown does not hide its own damage.
     */
    void spawn(double px, double py, double r, int k, float[] col, double delay, double height) {
        if (n >= MAX) return;
        int i = n++;
        hgt[i] = height;
        x[i] = px; y[i] = py; R[i] = r; kind[i] = k; age[i] = -delay; seed[i] = seedCtr++ * 0x9E3779B1;
        cr[i] = col[0]; cg[i] = col[1]; cb[i] = col[2];
        double ts = tscale(r);
        life[i] = k == BOSS ? 6.0 : Math.min(4.5, (1.4 + r / 45) * ts);
        if (delay <= 0) embers(i);
        if (k == BOSS) {
            // multi-stage: a ripple of secondary detonations through the wreck, then the main cloud lingers
            for (int s = 0; s < 9; s++) {
                double a = rnd.nextDouble() * Math.PI * 2, d = r * (0.25 + 0.75 * rnd.nextDouble());
                spawn(px + Math.cos(a) * d, py + Math.sin(a) * d, r * (0.28 + 0.18 * rnd.nextDouble()), NORMAL, col, 0.12 + s * 0.11 + rnd.nextDouble() * 0.08, height);
            }
        }
    }

    private static double tscale(double r) { return Math.pow(Math.max(10, r) / 30.0, 0.35); }

    private void embers(int i) {
        double r = R[i];
        int cnt = (int) Math.min(kind[i] == BOSS ? 140 : 70, 6 + r * 0.45);
        for (int k = 0; k < cnt && en < EMAX; k++) {
            int e = en++;
            double a = rnd.nextDouble() * Math.PI * 2, sp = r * (3.5 + 9.0 * rnd.nextDouble() * rnd.nextDouble()) + 40;
            double d = r * 0.2 * rnd.nextDouble();
            ex[e] = x[i] + Math.cos(a) * d; ey[e] = y[i] + Math.sin(a) * d;
            evx[e] = Math.cos(a) * sp; evy[e] = Math.sin(a) * sp;
            el[e] = em[e] = (0.35 + 0.7 * rnd.nextDouble()) * tscale(r);
            es[e] = 0.7 + 1.0 * rnd.nextDouble() * Math.min(2.0, r / 30);
        }
    }

    void update(double dt) {
        for (int i = 0; i < n; i++) {
            double before = age[i];
            age[i] += dt;
            if (before < 0 && age[i] >= 0) embers(i);
            if (age[i] >= life[i]) { n--; copy(n, i); i--; }
        }
        for (int e = 0; e < en; e++) {
            el[e] -= dt;
            if (el[e] <= 0) {
                en--;
                ex[e] = ex[en]; ey[e] = ey[en]; evx[e] = evx[en]; evy[e] = evy[en]; el[e] = el[en]; em[e] = em[en]; es[e] = es[en];
                e--;
                continue;
            }
            double d = Math.exp(-2.6 * dt);
            evx[e] *= d; evy[e] *= d;
            evy[e] -= 18 * dt; // a little buoyancy up the screen, like the smoke
            ex[e] += evx[e] * dt; ey[e] += evy[e] * dt;
        }
    }

    private void copy(int f, int t) {
        x[t] = x[f]; y[t] = y[f]; R[t] = R[f]; hgt[t] = hgt[f]; age[t] = age[f]; life[t] = life[f]; kind[t] = kind[f]; seed[t] = seed[f];
        cr[t] = cr[f]; cg[t] = cg[f]; cb[t] = cb[f];
    }

    /** Deterministic per-element random in [0, 1). */
    private static double h(int s, int j, int k) {
        int v = s ^ (j * 0x27D4EB2D) ^ (k * 0x165667B1);
        v = (v ^ (v >>> 15)) * 0x2C1B3C6D;
        v = (v ^ (v >>> 12)) * 0x297A2D39;
        v ^= v >>> 15;
        return (v & 0xFFFFFF) / 16777216.0;
    }

    private static double easeOut(double u) { u = Math.max(0, Math.min(1, u)); double v = 1 - u; return 1 - v * v * v; }

    /** Draws every live blast into the batch (shake offset sx, sy). */
    void render(G3ABatch b, double sx, double sy) {
        b.h = -20;
        // 1) smoke (alpha) first so the fire sits in it
        for (int i = 0; i < n; i++) {
            double t = age[i];
            if (t <= 0) continue;
            double r = R[i], ts = tscale(r);
            b.h = (float) hgt[i];
            int ns = (int) Math.min(kind[i] == BOSS ? 22 : 14, 3 + r / 9);
            double smokeLife = kind[i] == BOSS ? 5.6 : life[i];
            // dust tint: smoke picks up a little of the victim's colour (rock dust, alien ichor)
            float sr = 0.085f + cr[i] * 0.03f, sg = 0.078f + cg[i] * 0.03f, sb = 0.080f + cb[i] * 0.03f;
            for (int j = 0; j < ns; j++) {
                double d0 = (0.10 + 0.20 * h(seed[i], j, 1)) * ts;
                double L = smokeLife * (0.65 + 0.35 * h(seed[i], j, 2)) - d0;
                double u = (t - d0) / L;
                if (u <= 0 || u >= 1) continue;
                double a = h(seed[i], j, 3) * Math.PI * 2;
                double dist = r * (0.15 + 0.55 * h(seed[i], j, 4)) * (0.4 + 0.9 * easeOut(u * 1.6));
                double px = x[i] + Math.cos(a) * dist, py = y[i] + Math.sin(a) * dist - r * 0.55 * u * (0.6 + 0.6 * h(seed[i], j, 5));
                double rad = r * (0.38 + 0.30 * h(seed[i], j, 6)) * (0.55 + 0.75 * Math.sqrt(u));
                double op = Math.min(1, u * 8) * Math.pow(1 - u, 1.3) * 0.74;
                b.quad(G3ABatch.BILLOW, px + sx, py + sy, rad, sr, sg, sb, (float) op, rad, u, h(seed[i], j, 7) * 10);
            }
        }
        // 2) fireball lobes
        for (int i = 0; i < n; i++) {
            double t = age[i];
            if (t <= 0) continue;
            double r = R[i], ts = tscale(r);
            b.h = (float) hgt[i] + 0.5f;
            double tf = (0.42 + r / 240) * ts * (kind[i] == BOSS ? 1.5 : 1);
            int nl = (int) Math.min(kind[i] == BOSS ? 16 : 11, 3 + r / 11);
            for (int j = 0; j < nl; j++) {
                double dj = j == 0 ? 0 : 0.07 * ts * h(seed[i], j, 11);
                double dur = tf * (j == 0 ? 1.0 : 0.65 + 0.45 * h(seed[i], j, 12));
                double u = (t - dj) / dur;
                if (u <= 0 || u >= 1) continue;
                double a = h(seed[i], j, 13) * Math.PI * 2;
                double df = j == 0 ? 0 : r * (0.22 + 0.45 * h(seed[i], j, 14));
                double grow = easeOut(u * 1.7);
                double px = x[i] + Math.cos(a) * df * (0.3 + 0.7 * grow), py = y[i] + Math.sin(a) * df * (0.3 + 0.7 * grow) - r * 0.18 * u;
                double sf = j == 0 ? 0.78 : 0.42 + 0.3 * h(seed[i], j, 15);
                double rad = r * sf * (0.35 + 0.75 * grow);
                double burn = Math.pow(u, 0.85);
                // p3 packs the heat (integer percent: huge blasts burn a little cooler so they keep their structure) and the seed
                double heat = kind[i] == BOSS ? 78 : r > 60 ? 88 : 100;
                b.quad(G3ABatch.FIREBALL, px + sx, py + sy, rad, cr[i], cg[i], cb[i], (float) Math.min(1, u * 14), rad, burn, heat + h(seed[i], j, 16) * 0.99);
            }
        }
        // 3) detonation cores and heat haze
        for (int i = 0; i < n; i++) {
            double t = age[i];
            if (t <= 0) continue;
            double r = R[i], ts = tscale(r);
            b.h = (float) hgt[i] + 1f;
            double tc = (kind[i] == BOSS ? 0.42 : 0.13) * ts;
            if (t < tc) {
                double u = t / tc;
                double I = (u < 0.15 ? u / 0.15 : Math.pow(1 - (u - 0.15) / 0.85, 2)) * (kind[i] == BOSS ? 1.3 : 1.0);
                double rad = r * (1.1 + 0.5 * u) * (kind[i] == BOSS ? 0.75 : 1);
                b.quad(G3ABatch.CORE, x[i] + sx, y[i] + sy, rad, cr[i] * 0.5f + 0.5f, cg[i] * 0.5f + 0.45f, cb[i] * 0.5f + 0.4f, (float) I, rad, 0, 0);
            }
            double th = 0.75 * ts * (kind[i] == BOSS ? 1.8 : 1);
            if (t < th) {
                double u = t / th;
                double rad = r * (0.8 + 2.2 * easeOut(u)) * (kind[i] == BOSS ? 1.4 : 1);
                double I = Math.sin(Math.PI * Math.min(1, u * 1.3)) * (1 - u);
                b.quad(G3ABatch.HAZE, x[i] + sx, y[i] + sy, rad, 1f, 0.75f, 0.55f, (float) I, rad, t, h(seed[i], 0, 21) * 10);
            }
        }
        b.h = 30;
        // 4) embers: white-hot streaks cooling to orange and deep red, motion-blurred along their velocity
        for (int e = 0; e < en; e++) {
            double t = el[e] / em[e];
            double heat = t;
            float r = 1f, g = (float) (0.25 + 0.6 * heat * heat), bl = (float) (0.06 + 0.45 * heat * heat * heat);
            double k = 0.045;
            double w = es[e] * (0.5 + 0.5 * t);
            double len = Math.hypot(evx[e], evy[e]) * k;
            b.seg(G3ABatch.STREAK, ex[e] + sx - evx[e] * k, ey[e] + sy - evy[e] * k, ex[e] + sx, ey[e] + sy, w, w * 2.4,
                    r, g, bl, (float) Math.min(1, t * 1.6) * 1.3f, w, len, Math.max(0, (heat - 0.35) * 1.5));
        }
    }

    /**
     * Fills light slots [from, to) of G3ALib.XP / XC with the strongest blasts (world coordinates incl. shake);
     * unused slots are switched off.
     */
    void lights(int from, int to, double sx, double sy) {
        for (int s = from; s < to; s++) G3ALib.XC[s].set(0, 0, 0, 0);
        for (int i = 0; i < n; i++) {
            double t = age[i];
            if (t <= 0) continue;
            double r = R[i], ts = tscale(r);
            double I = (t < 0.04 ? t / 0.04 : Math.exp(-(t - 0.04) * 6.5 / ts)) * (2.2 + r / 22) * (kind[i] == BOSS ? 2.0 : 1);
            if (I < 0.03) continue;
            // replace the weakest slot if this one is brighter
            int weakest = -1;
            float wv = Float.MAX_VALUE;
            for (int s = from; s < to; s++) {
                float v = G3ALib.XC[s].w;
                if (v < wv) { wv = v; weakest = s; }
            }
            if (weakest < 0 || I <= wv) continue;
            float k = (float) I;
            G3ALib.XP[weakest].set((float) (x[i] + sx), (float) (Math.max(12, hgt[i] + 20) + r * 0.35), (float) (y[i] + sy), (float) (60 + r * 3.4));
            G3ALib.XC[weakest].set(k * 1.0f, k * 0.58f, k * 0.28f, k);
        }
    }
}
