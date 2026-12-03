package homebound;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;

/**
 * Procedural equirectangular planet textures. Column 0 is longitude -180, the centre column is longitude 0
 * (which faces the viewer at rotation 0); row 0 is latitude +90. Longitude grows eastward (to the right on screen).
 * Every texel is a pure function of its position, so textures are deterministic and built in parallel.
 */
final class PlanetTex {
    private PlanetTex() {}

    // =====================================================================================================
    // containers
    // =====================================================================================================

    /** One mip level of a body texture. Width is always a power of two. */
    static final class Map {
        final int w, h, wBits;
        final int[] rgb;         // opaque RGB (alpha bits ignored)
        long[] grad;             // packed (gx + 32768) << 32 | (gy + 32768); slope * 2048. null if flat
        byte[] ocean;            // Earth: 255 = water (specular)
        byte[] cloud;            // Earth: cloud opacity
        byte[] ctop;             // Earth: cloud optical thickness / top height (0 thin cirrus .. 1 towering convection)
        int[] night;             // Earth: additive city-light colour

        Map(int w, int h, int[] rgb) {
            this.w = w; this.h = h; this.rgb = rgb;
            this.wBits = Integer.numberOfTrailingZeros(w);
        }
    }

    static final class Tex {
        final Map[] mips; // largest first
        Tex(Map[] mips) { this.mips = mips; }

        /** Smallest level that still has about one texel per pixel around the equator. */
        Map forRadius(double r) {
            double want = 2 * Math.PI * r * 1.1;
            Map best = mips[0];
            for (Map m : mips) if (m.w >= want) best = m;
            return best;
        }
    }

    private static final ConcurrentHashMap<String, Tex> CACHE = new ConcurrentHashMap<>();

    /** Thread-safe, cached. */
    /** True once this body's maps are generated (never blocks). */
    static boolean ready(String id) { return CACHE.containsKey(id); }

    static Tex get(String id) {
        return CACHE.computeIfAbsent(id, PlanetTex::make);
    }

    private static Tex make(String id) {
        switch (id) {
            case "neptune": return neptune();
            case "triton": return triton();
            case "proteus": return proteus();
            case "uranus": return uranus();
            case "miranda": return miranda();
            case "saturn": return saturn();
            case "titan": return titan();
            case "enceladus": return enceladus();
            case "jupiter": return jupiter();
            case "io": return io();
            case "europa": return europa();
            case "ganymede": return ganymede();
            case "ceres": return ceres();
            case "mars": return mars();
            case "phobos": return phobos();
            case "moon": return moon();
            case "earth": return earth();
            default: throw new IllegalArgumentException("unknown body " + id);
        }
    }

    // =====================================================================================================
    // generation framework
    // =====================================================================================================

    static final class Px {
        double r, g, b, h, ocean, cloud, ctop, nr, ng, nb;
        void set(double r, double g, double b) { this.r = r; this.g = g; this.b = b; }
        void mix(double r, double g, double b, double t) {
            if (t <= 0) return;
            if (t > 1) t = 1;
            this.r += (r - this.r) * t; this.g += (g - this.g) * t; this.b += (b - this.b) * t;
        }
        void mul(double k) { r *= k; g *= k; b *= k; }
    }

    interface Gen { void px(double lon, double lat, double x, double y, double z, Px o); }

    static final int EARTH = 1;

    /** Equirect widths: hero worlds (planets and the Moon) and small moons. Heights are half the width. */
    static final int HERO = 2048, SMALL = 1024;

    /**
     * Generation runs on its own low-priority pool (not the common pool), so building the big maps in the background
     * never steals the render or simulation thread's cores.
     */
    private static final java.util.concurrent.ForkJoinPool POOL = new java.util.concurrent.ForkJoinPool(
            Math.max(1, Runtime.getRuntime().availableProcessors() / 2 - 1), pool -> {
                java.util.concurrent.ForkJoinWorkerThread t = java.util.concurrent.ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(pool);
                t.setPriority(Thread.MIN_PRIORITY);
                t.setDaemon(true);
                t.setName("planettex-" + t.getPoolIndex());
                return t;
            }, null, false);

    static Tex build(int w, int h, boolean height, int flags, Gen gen) {
        int[] rgb = new int[w * h];
        float[] hh = height ? new float[w * h] : null;
        boolean earth = (flags & EARTH) != 0;
        float[] oc = earth ? new float[w * h] : null, cl = earth ? new float[w * h] : null, ct = earth ? new float[w * h] : null;
        int[] nt = earth ? new int[w * h] : null;
        POOL.submit(() -> IntStream.range(0, h).parallel().forEach(j -> {
            Px o = new Px();
            double lat = 90 - (j + 0.5) * 180.0 / h;
            double cl0 = Math.cos(Math.toRadians(lat)), y = Math.sin(Math.toRadians(lat));
            for (int i = 0; i < w; i++) {
                double lon = -180 + (i + 0.5) * 360.0 / w;
                double lr = Math.toRadians(lon);
                double x = cl0 * Math.sin(lr), z = cl0 * Math.cos(lr);
                o.r = o.g = o.b = o.h = o.ocean = o.cloud = o.ctop = o.nr = o.ng = o.nb = 0;
                gen.px(lon, lat, x, y, z, o);
                int k = j * w + i;
                rgb[k] = pack(o.r, o.g, o.b);
                if (hh != null) hh[k] = (float) o.h;
                if (earth) {
                    oc[k] = (float) o.ocean; cl[k] = (float) o.cloud; ct[k] = (float) o.ctop;
                    nt[k] = pack(o.nr, o.ng, o.nb);
                }
            }
        })).join();
        // mip chain
        java.util.ArrayList<Map> list = new java.util.ArrayList<>();
        int cw = w, ch = h;
        int[] crgb = rgb; float[] chh = hh, coc = oc, ccl = cl, cct = ct; int[] cnt = nt;
        while (true) {
            Map m = new Map(cw, ch, crgb);
            if (chh != null) m.grad = gradient(cw, ch, chh);
            if (earth) { m.ocean = bytes(coc); m.cloud = bytes(ccl); m.ctop = bytes(cct); m.night = cnt; }
            list.add(m);
            if (cw <= 64) break;
            int nw = cw / 2, nh = ch / 2;
            crgb = halveRgb(crgb, cw, ch);
            if (chh != null) chh = halveF(chh, cw, ch);
            if (earth) { coc = halveF(coc, cw, ch); ccl = halveF(ccl, cw, ch); cct = halveF(cct, cw, ch); cnt = halveRgb(cnt, cw, ch); }
            cw = nw; ch = nh;
        }
        return new Tex(list.toArray(new Map[0]));
    }

    static int pack(double r, double g, double b) {
        int ri = (int) (clamp01(r) * 255 + 0.5), gi = (int) (clamp01(g) * 255 + 0.5), bi = (int) (clamp01(b) * 255 + 0.5);
        return 0xFF000000 | (ri << 16) | (gi << 8) | bi;
    }

    private static byte[] bytes(float[] f) {
        byte[] b = new byte[f.length];
        for (int i = 0; i < f.length; i++) b[i] = (byte) (int) (clamp01(f[i]) * 255 + 0.5);
        return b;
    }

    private static int[] halveRgb(int[] s, int w, int h) {
        int nw = w / 2, nh = h / 2;
        int[] d = new int[nw * nh];
        for (int j = 0; j < nh; j++) for (int i = 0; i < nw; i++) {
            int a = s[(2 * j) * w + 2 * i], b = s[(2 * j) * w + 2 * i + 1], c = s[(2 * j + 1) * w + 2 * i], e = s[(2 * j + 1) * w + 2 * i + 1];
            int r = (((a >> 16) & 255) + ((b >> 16) & 255) + ((c >> 16) & 255) + ((e >> 16) & 255) + 2) >> 2;
            int g = (((a >> 8) & 255) + ((b >> 8) & 255) + ((c >> 8) & 255) + ((e >> 8) & 255) + 2) >> 2;
            int bl = ((a & 255) + (b & 255) + (c & 255) + (e & 255) + 2) >> 2;
            d[j * nw + i] = 0xFF000000 | (r << 16) | (g << 8) | bl;
        }
        return d;
    }

    private static float[] halveF(float[] s, int w, int h) {
        int nw = w / 2, nh = h / 2;
        float[] d = new float[nw * nh];
        for (int j = 0; j < nh; j++) for (int i = 0; i < nw; i++)
            d[j * nw + i] = 0.25f * (s[(2 * j) * w + 2 * i] + s[(2 * j) * w + 2 * i + 1] + s[(2 * j + 1) * w + 2 * i] + s[(2 * j + 1) * w + 2 * i + 1]);
        return d;
    }

    /** Surface slopes (height units per radian of arc), packed for bilinear filtering in Sphere. */
    private static long[] gradient(int w, int h, float[] H) {
        long[] g = new long[w * h];
        double dLon = 2 * Math.PI / w, dLat = Math.PI / h;
        for (int j = 0; j < h; j++) {
            double lat = Math.PI / 2 - (j + 0.5) * dLat;
            double c = Math.max(0.1, Math.cos(lat));
            int jn = Math.max(0, j - 1), js = Math.min(h - 1, j + 1);
            for (int i = 0; i < w; i++) {
                double gx = (H[j * w + ((i + 1) & (w - 1))] - H[j * w + ((i - 1) & (w - 1))]) / (2 * dLon * c);
                double gy = (H[jn * w + i] - H[js * w + i]) / ((js - jn) * dLat);
                long a = Math.max(-32767, Math.min(32767, Math.round(gx * 2048))) + 32768;
                long b = Math.max(-32767, Math.min(32767, Math.round(gy * 2048))) + 32768;
                g[j * w + i] = (a << 32) | b;
            }
        }
        return g;
    }

    // =====================================================================================================
    // math & noise
    // =====================================================================================================

    static double clamp01(double v) { return v < 0 ? 0 : v > 1 ? 1 : v; }
    static double ss(double a, double b, double x) {
        double t = clamp01((x - a) / (b - a));
        return t * t * (3 - 2 * t);
    }
    static double gauss(double x, double mu, double s) { double d = (x - mu) / s; return Math.exp(-d * d); }
    static double lerp(double a, double b, double t) { return a + (b - a) * t; }
    static double wrap180(double d) { while (d > 180) d -= 360; while (d < -180) d += 360; return d; }

    /** Normalised elliptical distance in degrees (a along longitude, b along latitude), seam-safe. */
    static double ell(double lon, double lat, double lon0, double lat0, double a, double b) {
        double dx = wrap180(lon - lon0) * Math.cos(Math.toRadians(lat0)) / a, dy = (lat - lat0) / b;
        return Math.sqrt(dx * dx + dy * dy);
    }

    static int hash(int x, int y, int z, int s) {
        int h = x * 0x27d4eb2d ^ y * 0x165667b1 ^ z * 0x1b873593 ^ s * 0x9e3779b9;
        h ^= h >>> 15; h *= 0x85ebca6b; h ^= h >>> 13; h *= 0xc2b2ae35; h ^= h >>> 16;
        return h;
    }
    static double hf(int h) { return (h & 0xFFFFFF) / (double) 0x1000000; }

    /** A point on the unit sphere with a local tangent frame (east, north). */
    static final class Spot {
        final double cx, cy, cz, ex, ez, nx, ny, nz;
        final double lon, lat;
        Spot(double lonDeg, double latDeg) {
            lon = lonDeg; lat = latDeg;
            double lo = Math.toRadians(lonDeg), la = Math.toRadians(latDeg);
            cx = Math.cos(la) * Math.sin(lo); cy = Math.sin(la); cz = Math.cos(la) * Math.cos(lo);
            ex = Math.cos(lo); ez = -Math.sin(lo);
            nx = -Math.sin(la) * Math.sin(lo); ny = Math.cos(la); nz = -Math.sin(la) * Math.cos(lo);
        }
        double dot(double x, double y, double z) { return x * cx + y * cy + z * cz; }
        /** angular distance in degrees */
        double dist(double x, double y, double z) {
            return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, dot(x, y, z)))));
        }
        double X(double x, double y, double z) { return x * ex + z * ez; }
        double Y(double x, double y, double z) { return x * nx + y * ny + z * nz; }
    }

    static final class Noise {
        private final int[] p = new int[512];

        Noise(long seed) {
            int[] perm = new int[256];
            for (int i = 0; i < 256; i++) perm[i] = i;
            Random r = new Random(seed);
            for (int i = 255; i > 0; i--) { int j = r.nextInt(i + 1); int t = perm[i]; perm[i] = perm[j]; perm[j] = t; }
            for (int i = 0; i < 512; i++) p[i] = perm[i & 255];
        }

        private static double fade(double t) { return t * t * t * (t * (t * 6 - 15) + 10); }
        private static double grad(int h, double x, double y, double z) {
            h &= 15;
            double u = h < 8 ? x : y, v = h < 4 ? y : (h == 12 || h == 14) ? x : z;
            return ((h & 1) == 0 ? u : -u) + ((h & 2) == 0 ? v : -v);
        }

        double n(double x, double y, double z) {
            int X = (int) Math.floor(x), Y = (int) Math.floor(y), Z = (int) Math.floor(z);
            x -= X; y -= Y; z -= Z;
            X &= 255; Y &= 255; Z &= 255;
            double u = fade(x), v = fade(y), w = fade(z);
            int A = p[X] + Y, AA = p[A] + Z, AB = p[A + 1] + Z, B = p[X + 1] + Y, BA = p[B] + Z, BB = p[B + 1] + Z;
            return lerp(lerp(lerp(grad(p[AA], x, y, z), grad(p[BA], x - 1, y, z), u),
                            lerp(grad(p[AB], x, y - 1, z), grad(p[BB], x - 1, y - 1, z), u), v),
                        lerp(lerp(grad(p[AA + 1], x, y, z - 1), grad(p[BA + 1], x - 1, y, z - 1), u),
                            lerp(grad(p[AB + 1], x, y - 1, z - 1), grad(p[BB + 1], x - 1, y - 1, z - 1), u), v), w);
        }

        double fbm(double x, double y, double z, int oct) {
            double s = 0, a = 0.5, f = 1;
            for (int i = 0; i < oct; i++) { s += a * n(x * f + i * 17.3, y * f, z * f); f *= 2.03; a *= 0.5; }
            return s;
        }

        /** 0..~1, sharp ridges where the noise crosses zero */
        double ridge(double x, double y, double z, int oct) {
            double s = 0, a = 0.5, f = 1;
            for (int i = 0; i < oct; i++) { double v = 1 - Math.abs(n(x * f + i * 9.1, y * f, z * f)); s += a * v * v; f *= 2.1; a *= 0.5; }
            return s;
        }
    }

    /** Worley noise: out[0]=F1, out[1]=F2, out[2]=hash of nearest cell (as double 0..1). */
    static void worley(double x, double y, double z, int seed, double[] out) {
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y), iz = (int) Math.floor(z);
        double f1 = 9, f2 = 9; int best = 0;
        for (int dz = -1; dz <= 1; dz++) for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
            int cx = ix + dx, cy = iy + dy, cz = iz + dz;
            int h = hash(cx, cy, cz, seed);
            double px = cx + hf(h), py = cy + hf(h * 0x2545F491 + 7), pz = cz + hf(h * 0x6C8E9CF5 + 3);
            double d = (px - x) * (px - x) + (py - y) * (py - y) + (pz - z) * (pz - z);
            if (d < f1) { f2 = f1; f1 = d; best = h; } else if (d < f2) f2 = d;
        }
        out[0] = Math.sqrt(f1); out[1] = Math.sqrt(f2); out[2] = hf(best * 0x9E3779B1 + 11);
    }

    /** Crater height profile against normalised distance d (1 = rim). Bowl depth 1, rim 0.3. */
    static double craterProfile(double d, boolean peak) {
        if (d >= 2.2) return 0;
        double h;
        if (d < 1) h = (d * d - 1) * 0.9 + 0.3 * Math.exp(-(d - 1) * (d - 1) / 0.02);
        else h = 0.3 * Math.exp(-(d - 1) * (d - 1) / 0.06) + 0.04 * (2.2 - d) / 1.2;
        if (peak && d < 0.35) h += 0.35 * Math.exp(-d * d / 0.015);
        return h;
    }

    /**
     * A field of craters at one scale. Returns height in radius units. freq = cells per radius;
     * density = chance a cell holds a crater. fresh[0] (if given) collects a bright-ejecta weight.
     */
    static double craters(double x, double y, double z, double freq, int seed, double density, double depth, double[] fresh) {
        x *= freq; y *= freq; z *= freq;
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y), iz = (int) Math.floor(z);
        double sum = 0;
        for (int dz = -1; dz <= 1; dz++) for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
            int cx = ix + dx, cy = iy + dy, cz = iz + dz;
            int h = hash(cx, cy, cz, seed);
            if (hf(h) > density) continue;
            int h2 = h * 0x2545F491 + 1, h3 = h * 0x6C8E9CF5 + 2, h4 = h * 0x3C6EF372 + 3, h5 = h * 0x7F4A7C15 + 4;
            double px = cx + 0.15 + 0.7 * hf(h2), py = cy + 0.15 + 0.7 * hf(h3), pz = cz + 0.15 + 0.7 * hf(h4);
            double rr = 0.12 + 0.38 * Math.pow(hf(h5), 2.2);
            double ddx = x - px, ddy = y - py, ddz = z - pz;
            double d2 = ddx * ddx + ddy * ddy + ddz * ddz;
            if (d2 > rr * rr * 4.84) continue;
            double d = Math.sqrt(d2) / rr;
            sum += rr * craterProfile(d, rr > 0.32);
            if (fresh != null && hf(h * 0x1B873593 + 5) < 0.12 && d < 2.2) fresh[0] += (1 - d / 2.2) * (d < 1 ? 0.6 : 1);
        }
        return sum / freq * depth;
    }

    /** Stop list colour lookup: rows {lat, r, g, b}, lat descending; smoothstep between stops. */
    static void band(double[][] s, double lat, Px o) {
        if (lat >= s[0][0]) { o.set(s[0][1], s[0][2], s[0][3]); return; }
        for (int i = 1; i < s.length; i++) {
            if (lat >= s[i][0]) {
                double t = (lat - s[i - 1][0]) / (s[i][0] - s[i - 1][0]);
                t = t * t * (3 - 2 * t);
                o.set(lerp(s[i - 1][1], s[i][1], t), lerp(s[i - 1][2], s[i][2], t), lerp(s[i - 1][3], s[i][3], t));
                return;
            }
        }
        double[] l = s[s.length - 1];
        o.set(l[1], l[2], l[3]);
    }

    /** Swirl a point around a vortex: rotates its local tangent coordinates. Returns warped point in w[]. */
    static final class Vortex {
        final Spot s; final double a, b, spin;
        Vortex(double lon, double lat, double a, double b, double spin) { s = new Spot(lon, lat); this.a = Math.toRadians(a); this.b = Math.toRadians(b); this.spin = spin; }
        void warp(double[] p) {
            double d = s.dot(p[0], p[1], p[2]);
            if (d < 0.8) return;
            double X = s.X(p[0], p[1], p[2]), Y = s.Y(p[0], p[1], p[2]);
            double r2 = (X / a) * (X / a) + (Y / b) * (Y / b);
            if (r2 > 6) return;
            double ang = spin * Math.exp(-r2 * 0.9);
            double c = Math.cos(ang), sn = Math.sin(ang);
            // rotate in an ellipse-normalised frame so streamlines follow the oval
            double u = X / a, v = Y / b;
            double u2 = u * c - v * sn, v2 = u * sn + v * c;
            double nX = u2 * a, nY = v2 * b;
            double dX = nX - X, dY = nY - Y;
            p[0] += dX * s.ex + dY * s.nx; p[1] += dY * s.ny; p[2] += dX * s.ez + dY * s.nz;
        }
    }

    // =====================================================================================================
    // NEPTUNE
    // =====================================================================================================
    static Tex neptune() {
        Noise n = new Noise(11), n2 = new Noise(12), n3 = new Noise(13);
        Vortex gds = new Vortex(0, -22, 13, 6, -2.2);
        return build(HERO, HERO / 2, false, 0, (lon, lat, x, y, z, o) -> {
            double[] p = {x, y, z};
            gds.warp(p);
            double px = p[0], py = p[1], pz = p[2];
            double turb = n.fbm(px * 2.2, py * 12, pz * 2.2, 4);
            double streak = n2.fbm(px * 3, py * 38, pz * 3, 5);
            double latR = Math.toRadians(lat);
            double k = 1 + 0.035 * Math.sin(latR * 9 + 0.6) + 0.02 * Math.sin(latR * 21 + 1.1) + 0.05 * turb + 0.025 * streak;
            o.set(0.20 * k, 0.37 * k, 0.80 * k);
            // darker band in the south, lighter haze toward the poles and slightly greener equator
            o.mul(1 - 0.20 * gauss(lat, -62, 9) - 0.08 * gauss(lat, 12, 10));
            o.mix(0.42, 0.58, 0.88, 0.25 * ss(58, 88, Math.abs(lat)) + 0.12 * gauss(lat, -45, 6));
            // Great Dark Spot: a deep-blue oval (darker, more saturated methane-clear window), never a hole, with a
            // soft darker rim and bright orographic companion clouds hugging its southern and poleward edges
            double r = ell(lon, lat, 0, -22, 14, 6.8) + 0.10 * n3.fbm(x * 9, y * 9, z * 9, 3);
            double dark = 1 - ss(0.62, 1.08, r);
            o.mix(0.13, 0.25, 0.66, dark * 0.78);
            o.mul(1 - 0.10 * gauss(r, 0.9, 0.12));
            o.mix(0.18, 0.33, 0.74, (1 - ss(0.0, 0.5, r)) * 0.35);
            double c1 = ell(lon, lat, 4, -28.8, 14, 1.7) + 0.35 * n3.fbm(x * 14, y * 30, z * 14, 3);
            double c2 = ell(lon, lat, -12, -24.5, 6, 1.4) + 0.35 * n3.fbm(x * 16 + 3, y * 30, z * 16, 3);
            double c3 = ell(lon, lat, 9, -16.2, 7, 1.0) + 0.4 * n3.fbm(x * 18 + 7, y * 34, z * 18, 3);
            double white = Math.max(1 - ss(0.35, 1.0, c1), Math.max(0.8 * (1 - ss(0.3, 1.0, c2)), 0.55 * (1 - ss(0.3, 1.0, c3))));
            // streaky high cirrus bands
            double cir = Math.max(0, streak * 1.6 + 0.05) * (gauss(lat, 27, 5) + 0.7 * gauss(lat, -33, 3.5) + 0.6 * gauss(lat, -68, 3) + 0.3 * gauss(lat, 40, 4));
            white = Math.max(white, Math.min(1, cir * 1.4));
            // Scooter
            double sc = ell(lon, lat, 48, -42, 4.6 * (1 + 0.5 * (lat + 42) / 3), 1.9);
            white = Math.max(white, 0.85 * (1 - ss(0.4, 1.0, sc)));
            // Small dark spot D2 with its bright core
            double d2 = ell(lon, lat, 95, -54, 5, 3.2) + 0.1 * n3.fbm(x * 12, y * 12, z * 12, 2);
            o.mix(0.08, 0.15, 0.45, 0.8 * (1 - ss(0.6, 1.0, d2)));
            white = Math.max(white, 0.9 * (1 - ss(0.2, 0.45, d2)));
            o.mix(0.88, 0.92, 0.98, white);
        });
    }

    // =====================================================================================================
    // TRITON
    // =====================================================================================================
    /**
     * Triton as Voyager 2 saw it: the peach-pink southern cap with a bright bluish fresh-frost fringe and ~250
     * geyser wind streaks (clustered sources, log-normal lengths, fans, narrow jets and kinked tails, each broken up
     * along its length), and north of it the cantaloupe terrain (irregular, nested dimples cut by double-ridge
     * sulci) grading east into smooth walled plains and dark maculae with bright aureoles.
     */
    static Tex triton() {
        Noise n = new Noise(21), n2 = new Noise(22), n3 = new Noise(24), n4 = new Noise(25);
        Random rnd = new Random(23);
        // streak sources come in clusters (the active fields Voyager saw), spread over the cap
        int nc = 26;
        double[] cLon = new double[nc], cLat = new double[nc], cDir = new double[nc];
        for (int c = 0; c < nc; c++) {
            cLon[c] = rnd.nextDouble() * 360 - 180;
            cLat[c] = -18 - Math.pow(rnd.nextDouble(), 0.8) * 50;
            cDir[c] = 48 + rnd.nextGaussian() * 10;          // prevailing wind: toward the north-east
        }
        int ns = 250;
        Spot[] st = new Spot[ns];
        double[] sLen = new double[ns], sW0 = new double[ns], sFan = new double[ns], sCa = new double[ns], sSa = new double[ns],
                sCurv = new double[ns], sDark = new double[ns], sCos = new double[ns], sSeed = new double[ns];
        for (int i = 0; i < ns; i++) {
            int c = rnd.nextInt(nc);
            double lat0 = Math.max(-80, Math.min(-12, cLat[c] + rnd.nextGaussian() * 9));
            double lon0 = cLon[c] + rnd.nextGaussian() * 14 / Math.max(0.3, Math.cos(Math.toRadians(lat0)));
            st[i] = new Spot(lon0, lat0);
            double lenDeg = Math.max(1.5, Math.min(16, Math.exp(Math.log(6.5) + 0.45 * rnd.nextGaussian())));
            sLen[i] = Math.toRadians(lenDeg);
            int kind = rnd.nextInt(10);                              // 0-5 tapered streak, 6-8 wide fan, 9 thin jet
            sW0[i] = Math.toRadians(kind == 9 ? 0.22 + 0.1 * rnd.nextDouble() : 0.32 + 0.4 * rnd.nextDouble());
            sFan[i] = kind >= 6 && kind <= 8 ? 0.16 + 0.2 * rnd.nextDouble() : kind == 9 ? 0.015 : 0.04 + 0.08 * rnd.nextDouble();
            double ang = Math.toRadians(cDir[c] + rnd.nextGaussian() * 9);
            sCa[i] = Math.cos(ang); sSa[i] = Math.sin(ang);
            sCurv[i] = rnd.nextGaussian() * 0.3;                     // total turn of the tail (radians)
            sDark[i] = 0.35 + 0.4 * Math.pow(rnd.nextDouble(), 0.6);
            sCos[i] = Math.cos(sLen[i] * 1.15 + 0.02);
            sSeed[i] = rnd.nextDouble() * 100;
        }
        // maculae (dark patches with bright aureoles) on the eastern plains: {lon, lat, a, b}
        double[][] mac = {{25, 2, 4.5, 3.2}, {40, -3, 3.2, 2.4}, {55, 8, 4.0, 2.8}, {14, 12, 2.6, 2.0}, {70, -1, 3.0, 2.0}, {90, 15, 3.4, 2.2}};
        return build(SMALL, SMALL / 2, true, 0, (lon, lat, x, y, z, o) -> {
            double big = n.fbm(x * 3, y * 3, z * 3, 5);
            // cap boundary: irregular, lobed, reaching ~5-20 S
            double capLat = -10 + 7 * n2.fbm(x * 3, y * 3, z * 3, 4) + 3 * Math.sin(Math.toRadians(lon) * 2 + 1);
            double cap = ss(capLat + 3, capLat - 4, lat);
            double h = 0;
            // ---- cantaloupe terrain (western region): nested, irregular dimples and the sulci that cut them
            double cant = ss(-0.35, 0.35, Math.cos(Math.toRadians(lon + 75)) + 0.6 * n3.fbm(x * 2.5, y * 2.5, z * 2.5, 3) + 0.3 * n4.fbm(x * 9, y * 9, z * 9, 3)) * (1 - cap);
            double wx = x + 0.025 * n4.fbm(x * 20, y * 20, z * 20, 2), wy = y + 0.025 * n4.fbm(x * 20 + 5, y * 20, z * 20, 2),
                    wz = z + 0.025 * n4.fbm(x * 20 + 9, y * 20, z * 20, 2);
            double[] wv = new double[3], wv2 = new double[3];
            worley(wx * 36, wy * 36, wz * 36, 7, wv);
            worley(wx * 80 + 3, wy * 80, wz * 80, 8, wv2);
            double dimple = ss(0.0, 0.75, wv[0]) * (0.75 + 0.5 * wv[2]);            // cell floors sit at varied depths
            double rim = 1 - ss(0.0, 0.14 + 0.1 * wv[2], wv[1] - wv[0]);
            double small = ss(0.0, 0.6, wv2[0]);
            double sulci = Math.pow(n.ridge(x * 2.2 + 4, y * 2.2, z * 2.2, 3), 6) * 1.6;
            double sulc2 = Math.pow(Math.max(0, 1 - Math.abs(Math.abs(n2.n(x * 3.1, y * 3.1, z * 3.1)) - 0.03) * 60), 2); // double ridge
            h += cant * (0.0035 * dimple + 0.0022 * rim + 0.0010 * small);
            h += (1 - cap) * (0.0018 * Math.min(1, sulci) + 0.0012 * sulc2);
            // ---- base colour: grey-tan with a faint green-blue cast in the north, darker smooth plains
            o.set(0.66 + 0.05 * big, 0.63 + 0.05 * big, 0.58 + 0.05 * big);
            o.mul(1 + cant * (0.10 * (dimple - 0.5) + 0.07 * rim + 0.04 * (small - 0.5)));
            o.mix(0.60, 0.66, 0.65, 0.32 * ss(0.0, 0.3, n2.fbm(x * 6 + 4, y * 6, z * 6, 3)));
            double plains = ss(0.12, 0.35, n.fbm(x * 4 + 9, y * 4, z * 4, 4)) * (1 - cant) * (1 - cap);
            o.mix(0.52, 0.50, 0.48, 0.40 * plains);
            o.mix(0.78, 0.76, 0.72, 0.6 * Math.min(1, sulci) * (1 - cap));
            for (double[] m : mac) {
                double d = ell(lon, lat, m[0], m[1], m[2], m[3]) + 0.55 * n3.fbm(x * 9, y * 9, z * 9, 4) + 0.2 * n4.fbm(x * 25, y * 25, z * 25, 2);
                if (d > 2.6) continue;
                o.mix(0.82, 0.81, 0.79, 0.35 * gauss(d, 1.35, 0.35));  // aureole
                o.mix(0.40, 0.38, 0.36, 0.7 * (1 - ss(0.5, 1.05, d))); // dark core
                h -= 0.0012 * (1 - ss(0.6, 1.0, d));
            }
            // ---- the cap: peach-pink, mottled, brighter bluish-white frost along its northern fringe
            double mott = n3.fbm(x * 9, y * 9, z * 9, 4), fine = n4.fbm(x * 30, y * 30, z * 30, 3);
            double cr = 0.93 + 0.04 * mott + 0.015 * fine, cg = 0.86 + 0.035 * mott + 0.015 * fine, cb = 0.81 + 0.03 * mott + 0.015 * fine;
            double salmon = ss(-0.05, 0.3, n2.fbm(x * 4 + 7, y * 4, z * 4, 3));
            cr = lerp(cr, 0.92, salmon * 0.5); cg = lerp(cg, 0.80, salmon * 0.5); cb = lerp(cb, 0.74, salmon * 0.5);
            double fringe = gauss(lat - capLat, -5.5 + 2.5 * n4.fbm(x * 7, y * 7, z * 7, 2), 4.0) * ss(-0.25, 0.25, n3.fbm(x * 5 + 2, y * 5, z * 5, 3) + 0.1);
            cr = lerp(cr, 0.88, fringe * 0.6); cg = lerp(cg, 0.90, fringe * 0.6); cb = lerp(cb, 0.94, fringe * 0.6);
            // darker, browner patches inside the cap (older, dust-laden frost)
            double patch = ss(0.1, 0.4, n.fbm(x * 6 + 21, y * 6, z * 6, 4));
            cr = lerp(cr, 0.82, patch * 0.4); cg = lerp(cg, 0.72, patch * 0.4); cb = lerp(cb, 0.67, patch * 0.4);
            o.mix(cr, cg, cb, cap);
            // ---- geyser streaks: dark grey-brown, each one broken up along its length, overlaps darken further
            double clear = 1;
            for (int i = 0; i < ns; i++) {
                Spot s = st[i];
                if (s.dot(x, y, z) < sCos[i]) continue;
                double X = s.X(x, y, z), Y = s.Y(x, y, z);
                double along = X * sSa[i] + Y * sCa[i], across = X * sCa[i] - Y * sSa[i];
                if (along < -0.006 || along > sLen[i] * 1.1) continue;
                double t = along / sLen[i];
                across -= 0.5 * sCurv[i] * along * along / sLen[i];
                double wdt = sW0[i] + sFan[i] * Math.max(0, along);
                double q = across / wdt;
                if (q * q > 9) continue;
                double prof = Math.exp(-q * q) * ss(-0.03, 0.04, t) * Math.pow(Math.max(0, 1 - t), 1.4);
                // gusty breakup along the streak and a fibrous texture across it
                double gust = 0.55 + 0.45 * n4.n(t * 7 + sSeed[i], q * 0.6, sSeed[i]);
                double fib = 0.8 + 0.2 * n3.n(t * 3 + sSeed[i], q * 4, 3.3);
                double head = 0.5 * Math.exp(-(along * along + across * across) / (sW0[i] * sW0[i] * 1.2));
                double a = Math.min(1, (prof * gust * fib + head) * sDark[i]);
                clear *= 1 - a;
            }
            double dk = (1 - clear) * (0.35 + 0.65 * cap);
            double tint = 0.5 + 0.5 * n2.n(x * 5, y * 5, z * 5);
            o.mix(0.24 + 0.08 * tint, 0.21 + 0.04 * tint, 0.21, dk * 0.95);
            o.h = h - 0.0008 * dk;
        });
    }

    // =====================================================================================================
    // PROTEUS
    // =====================================================================================================
    static Tex proteus() {
        Noise n = new Noise(31);
        Spot pharos = new Spot(15, -8);
        return build(SMALL, SMALL / 2, true, 0, (lon, lat, x, y, z, o) -> {
            double h = 0.10 * n.fbm(x * 1.6, y * 1.6, z * 1.6, 3);
            h += craters(x, y, z, 3, 301, 0.5, 0.5, null) + craters(x, y, z, 7, 302, 0.5, 0.45, null)
                    + craters(x, y, z, 16, 303, 0.45, 0.4, null) + craters(x, y, z, 34, 304, 0.4, 0.4, null);
            double pd = pharos.dist(x, y, z) / 26.0;
            h += 0.4 * craterProfile(pd, true) * 0.18;
            double a = 0.24 + 0.025 * n.fbm(x * 6, y * 6, z * 6, 4);
            o.set(a, a * 0.97, a * 0.94);
            o.h = h;
        });
    }

    // =====================================================================================================
    // URANUS
    // =====================================================================================================
    static Tex uranus() {
        Noise n = new Noise(41), n2 = new Noise(42);
        return build(HERO, HERO / 2, false, 0, (lon, lat, x, y, z, o) -> {
            double latR = Math.toRadians(lat);
            double k = 1 + 0.018 * Math.sin(latR * 11) + 0.012 * Math.sin(latR * 23 + 0.7) + 0.012 * n.fbm(x * 2, y * 20, z * 2, 4);
            o.set(0.50 * k, 0.79 * k, 0.86 * k);
            // bright polar hood (north, facing the Sun) with a faint darker collar
            double polar = ss(45, 72, lat + 3 * n.fbm(x * 3, y * 3, z * 3, 3));
            o.mul(1 - 0.05 * gauss(lat, 42, 6));
            o.mix(0.70, 0.90, 0.93, polar * 0.8);
            o.mix(0.45, 0.72, 0.80, 0.25 * ss(-30, -80, lat));
            // a few faint methane clouds
            double cl = Math.max(0, n2.fbm(x * 4, y * 30, z * 4, 4) - 0.22) * 3 * (gauss(lat, 30, 6) + gauss(lat, -25, 5));
            o.mix(0.86, 0.95, 0.96, Math.min(0.6, cl));
        });
    }

    // =====================================================================================================
    // MIRANDA
    // =====================================================================================================
    static Tex miranda() {
        Noise n = new Noise(51), n2 = new Noise(52);
        Spot inv = new Spot(-34, -66), arden = new Spot(74, -29), els = new Spot(-103, -25), ver = new Spot(-10, -22);
        return build(SMALL, SMALL / 2, true, 0, (lon, lat, x, y, z, o) -> {
            double a = 0.58 + 0.05 * n.fbm(x * 5, y * 5, z * 5, 5);
            double h = craters(x, y, z, 6, 501, 0.5, 0.4, null) + craters(x, y, z, 14, 502, 0.45, 0.35, null) + craters(x, y, z, 30, 503, 0.4, 0.3, null);
            double mult = 1;
            // Inverness: rounded-square corona with parallel grooves and the bright chevron
            if (inv.dot(x, y, z) > 0.2) {
                double X = inv.X(x, y, z), Y = inv.Y(x, y, z);
                double c = Math.cos(0.5), s = Math.sin(0.5);
                double u = X * c - Y * s, v = X * s + Y * c;
                double D = Math.pow(Math.pow(Math.abs(u / 0.46), 4) + Math.pow(Math.abs(v / 0.40), 4), 0.25) + 0.04 * n2.fbm(x * 10, y * 10, z * 10, 2);
                if (D < 1.05) {
                    double in = 1 - ss(0.95, 1.05, D);
                    double gr = Math.sin(D * Math.PI * 2 * 5);
                    a = lerp(a, 0.56 + 0.05 * gr, in * 0.6);
                    h = lerp(h, 0.002 * gr, in * 0.7);
                    double chev = Math.abs(v + 0.05 - Math.abs(u) * 0.9);
                    double cb = (1 - ss(0.03, 0.09, chev)) * ss(0.55, 0.3, Math.abs(u));
                    a = lerp(a, 0.80, cb * in * 0.8);
                }
            }
            // Arden: racetrack with strongly contrasting concentric bands
            if (arden.dot(x, y, z) > 0.2) {
                double X = arden.X(x, y, z), Y = arden.Y(x, y, z);
                double c = Math.cos(-0.25), s = Math.sin(-0.25);
                double u = X * c - Y * s, v = X * s + Y * c;
                double D = Math.sqrt((u / 0.8) * (u / 0.8) + (v / 0.38) * (v / 0.38)) + 0.03 * n2.fbm(x * 12 + 2, y * 12, z * 12, 2);
                if (D < 1.05) {
                    double belt = ss(0.45, 0.6, D) * (1 - ss(0.95, 1.05, D));
                    double gr = Math.sin(D * Math.PI * 2 * 6.5);
                    a = lerp(a, gr > 0 ? 0.72 : 0.42, belt * 0.65 * Math.abs(gr));
                    h = lerp(h, 0.003 * gr, belt * 0.7);
                    a = lerp(a, 0.5, (1 - ss(0.4, 0.5, D)) * 0.4);
                }
            }
            // Elsinore: subtler outer belt of grooves
            if (els.dot(x, y, z) > 0.2) {
                double X = els.X(x, y, z), Y = els.Y(x, y, z);
                double D = Math.sqrt((X / 0.65) * (X / 0.65) + (Y / 0.45) * (Y / 0.45)) + 0.03 * n2.fbm(x * 12 + 5, y * 12, z * 12, 2);
                if (D < 1.05) {
                    double belt = ss(0.55, 0.65, D) * (1 - ss(0.95, 1.05, D));
                    double gr = Math.sin(D * Math.PI * 2 * 8);
                    a = lerp(a, 0.6 + 0.06 * gr, belt * 0.7);
                    h = lerp(h, 0.002 * gr, belt * 0.7);
                }
            }
            // Verona Rupes: a bright scarp
            if (ver.dot(x, y, z) > 0.5) {
                double X = ver.X(x, y, z), Y = ver.Y(x, y, z);
                double along = Y, across = X - 0.08 * Math.sin(Y * 6) + 0.02 * n2.fbm(x * 20, y * 20, z * 20, 2);
                if (Math.abs(along) < 0.32) {
                    double t = 1 - ss(0.25, 0.32, Math.abs(along));
                    a = lerp(a, 0.92, t * (1 - ss(0.0, 0.025, Math.abs(across))));
                    h += t * 0.012 * ss(0.02, -0.02, across);
                }
            }
            // patchwork: blocks of slightly different tone
            a *= 0.92 + 0.12 * ss(-0.1, 0.2, n2.fbm(x * 3, y * 3, z * 3, 3));
            o.set(a * mult, a * mult * 0.99, a * mult * 0.98);
            o.h = h;
        });
    }

    // =====================================================================================================
    // SATURN
    // =====================================================================================================
    static Tex saturn() {
        Noise n = new Noise(61), n2 = new Noise(62);
        double[][] stops = {
                {90, .38, .40, .44}, {84, .44, .47, .49}, {78, .55, .57, .56}, {74, .66, .64, .57}, {68, .72, .66, .54},
                {62, .78, .71, .56}, {56, .74, .66, .52}, {50, .82, .74, .58}, {45, .78, .68, .51}, {40, .85, .77, .60},
                {35, .80, .69, .50}, {30, .88, .80, .62}, {24, .83, .71, .51}, {20, .80, .67, .47}, {16, .88, .79, .60},
                {10, .93, .86, .67}, {0, .95, .88, .69}, {-8, .93, .85, .65}, {-14, .86, .75, .55}, {-20, .82, .70, .50},
                {-26, .89, .80, .61}, {-33, .82, .72, .54}, {-40, .86, .78, .61}, {-48, .79, .71, .56}, {-58, .76, .70, .58},
                {-70, .68, .65, .58}, {-90, .58, .58, .56}};
        return build(HERO, HERO / 2, false, 0, (lon, lat, x, y, z, o) -> {
            double w = n.fbm(x * 2.5, y * 10, z * 2.5, 4);
            double latW = lat + 1.2 * w;
            band(stops, latW, o);
            double streak = n2.fbm(x * 3, y * 60, z * 3, 4);
            o.mul(1 + 0.045 * streak + 0.02 * w);
            o.r *= 1.03; o.b *= 0.88;
            // north polar hexagon
            double colat = 90 - lat;
            if (colat < 22) {
                double th = Math.toRadians(lon + 360) + 0.3;
                double seg = Math.PI / 3;
                double m = ((th % seg) + seg) % seg - seg / 2;
                double rh = 12.5 * Math.cos(Math.PI / 6) / Math.cos(m);
                double e = colat - rh;
                double jet = Math.exp(-e * e / 0.9);
                o.mix(0.62, 0.60, 0.52, jet * 0.7);
                double inside = ss(0.8, -0.8, e);
                o.mix(0.55, 0.58, 0.56, inside * 0.5 * ss(0, 9, colat));
                o.mix(0.42, 0.44, 0.46, ss(5, 0.5, colat) * 0.5);
            }
            // storms: a couple of faint white spots
            double ws = ell(lon, lat, 60, 41, 2.2, 1.4);
            o.mix(0.95, 0.92, 0.85, 0.6 * (1 - ss(0.4, 1.0, ws)));
        });
    }

    // =====================================================================================================
    // TITAN
    // =====================================================================================================
    /**
     * Titan's haze top as Cassini saw it in true colour: butterscotch with very low contrast, soft zonal banding
     * (a slightly darker belt north of the equator, a brighter southern hemisphere), the dark north polar hood with
     * its collar near 55-60 N, and faint flow-stretched streaks. The limb haze and the detached layer are drawn by
     * the shaders.
     */
    static Tex titan() {
        Noise n = new Noise(71), n2 = new Noise(72), n3 = new Noise(73);
        double[][] stops = {
                {90, .52, .37, .21}, {80, .55, .39, .21}, {68, .60, .42, .22}, {61, .66, .46, .24},   // hood interior
                {57.5, .76, .55, .28}, {55.5, .70, .50, .26},                                      // hood collar
                {48, .80, .57, .28}, {36, .83, .59, .29}, {24, .81, .57, .28}, {14, .85, .61, .30}, // darker northern belt
                {6, .88, .64, .31}, {-6, .89, .65, .32}, {-14, .87, .63, .31}, {-24, .90, .67, .33},
                {-38, .91, .69, .35}, {-52, .90, .69, .36}, {-66, .88, .68, .37}, {-80, .86, .67, .38}, {-90, .85, .66, .38}};
        return build(SMALL, SMALL / 2, false, 0, (lon, lat, x, y, z, o) -> {
            // the zonal winds stretch every feature east-west: warp latitude gently, then read the band table
            double w = n.fbm(x * 2.2, y * 7, z * 2.2, 3);
            double latW = lat + 2.2 * w;
            band(stops, latW, o);
            double streak = n2.fbm(x * 3, y * 34, z * 3, 4);
            double blot = n3.fbm(x * 4 + 3, y * 5, z * 4, 3);
            o.mul(1 + 0.022 * streak + 0.014 * blot);
            // the hood edge is ragged (planetary waves along the polar jet)
            double hoodEdge = 56.5 + 1.6 * Math.sin(Math.toRadians(lon) * 4 + 0.7) + 1.4 * n3.fbm(x * 6, y * 6, z * 6, 3);
            o.mix(0.60, 0.42, 0.23, 0.35 * ss(hoodEdge - 1, hoodEdge + 3, lat));
            // a faint bright smudge in the south polar collar region (the 2012 vortex is younger than this palette)
            o.mix(0.93, 0.73, 0.40, 0.10 * gauss(lat, -62, 5));
        });
    }

    // =====================================================================================================
    // ENCELADUS
    // =====================================================================================================
    static Tex enceladus() {
        Noise n = new Noise(81), n2 = new Noise(82);
        return build(SMALL, SMALL / 2, true, 0, (lon, lat, x, y, z, o) -> {
            double a = 0.93 + 0.03 * n.fbm(x * 6, y * 6, z * 6, 4);
            double h = 0;
            double north = ss(-30, 0, lat);
            h += north * (craters(x, y, z, 8, 801, 0.55, 0.35, null) + craters(x, y, z, 18, 802, 0.5, 0.3, null));
            // fractured ridged plains elsewhere
            double fr = n2.ridge(x * 6, y * 6, z * 6, 4);
            h += 0.004 * fr * (1 - north);
            a -= 0.04 * Math.pow(fr, 4) * (1 - north);
            o.set(a, a * 1.0, a * 1.02);
            // south polar terrain + tiger stripes
            double colatS = 90 + lat;
            if (colatS < 60) {
                double rr = colatS, th = Math.toRadians(lon) + 0.6;
                double X = rr * Math.cos(th), Y = rr * Math.sin(th);
                double blue = 0;
                for (int k = 0; k < 4; k++) {
                    double off = (k - 1.5) * 8.5;
                    double yy = Y - off - 0.012 * X * X;
                    double len = 17 - Math.abs(k - 1.5) * 2;
                    if (Math.abs(X) > len + 4) continue;
                    double along = 1 - ss(len - 3, len + 3, Math.abs(X));
                    double d = Math.abs(yy + 0.8 * Math.sin(X * 0.25 + k));
                    blue = Math.max(blue, along * Math.exp(-d * d / 4.0));
                    h -= 0.0015 * along * Math.exp(-d * d / 0.8);
                }
                double region = ss(48, 30, colatS);
                o.mix(0.78, 0.88, 0.92, region * 0.5);
                o.mix(0.52, 0.70, 0.80, blue * 0.85);
            }
            o.h = h;
        });
    }

    // =====================================================================================================
    // JUPITER
    // =====================================================================================================
    /**
     * Juno/Cassini-style Jupiter: zones and belts whose edges are bent by a two-level fluid warp (no brush strokes),
     * eddies along every jet, NEB festoons and hot spots, barges, the string of pearls, Oval BA, the Great Red Spot in
     * its hollow with the turbulent SEB wake, and mottled blue-grey polar regions.
     */
    /** Mean brightness of a band table at a latitude. */
    static double lum(double[][] s, double lat) {
        Px t = new Px();
        band(s, lat, t);
        return (t.r + t.g + t.b) / 3;
    }

    static Tex jupiter() {
        Noise n = new Noise(91), n2 = new Noise(92), n3 = new Noise(93), n4 = new Noise(94), n5 = new Noise(95), n6 = new Noise(97), n7 = new Noise(98);
        // {lat, r, g, b}: flat band interiors, ~1.2 degree soft edges (the fluid warp makes them ragged)
        double[][] stops = {
                {90, .44, .45, .48}, {74, .48, .48, .49}, {64, .56, .54, .51}, {57, .63, .60, .54},
                {53, .70, .66, .58}, {51.5, .60, .54, .47}, {48.5, .62, .55, .47},            // NNNTB
                {47, .79, .75, .66}, {43.5, .79, .75, .67},                                   // NNTZ
                {42, .62, .56, .49}, {38.5, .64, .57, .50},                                   // NNTB (grey-brown)
                {37, .85, .81, .71}, {32, .86, .81, .71},                                     // NTZ
                {30.5, .68, .48, .34}, {25.5, .63, .42, .29},                                 // NTB (orange)
                {24, .90, .86, .76}, {18.5, .91, .87, .78},                                   // NTrZ
                {17, .62, .43, .31}, {13, .57, .38, .27}, {9, .61, .41, .29},                 // NEB (red-brown)
                {7.5, .86, .76, .58}, {3, .90, .81, .64}, {-3, .91, .83, .67}, {-6, .89, .80, .63}, // EZ (ochre veil)
                {-7.5, .70, .55, .41}, {-11, .66, .50, .37}, {-15.5, .69, .53, .39}, {-17.5, .73, .58, .44}, // SEB (tan)
                {-19, .90, .86, .77}, {-26, .91, .87, .79},                                   // STrZ
                {-27.5, .63, .55, .48}, {-32, .66, .57, .49},                                 // STB (grey-brown)
                {-33.5, .86, .82, .73}, {-38, .85, .80, .71},                                 // STZ
                {-39.5, .69, .61, .52}, {-43, .70, .62, .53},                                 // SSTB
                {-44.5, .80, .76, .67}, {-48.5, .79, .75, .66},
                {-50, .63, .57, .50}, {-54, .65, .59, .52},
                {-59, .61, .57, .52}, {-72, .50, .49, .49}, {-90, .44, .45, .48}};
        final double GRS_LON = 25, GRS_LAT = -22.5;
        Random rnd = new Random(96);
        java.util.ArrayList<Vortex> vs = new java.util.ArrayList<>();
        vs.add(new Vortex(GRS_LON, GRS_LAT, 8.5, 5.6, 1.9));            // Great Red Spot: anticyclone
        vs.add(new Vortex(-62, -33, 3.6, 2.6, 2.2));                     // Oval BA
        // eddies riding every jet: cyclones and anticyclones alternate with the shear
        double[] jets = {23.5, 17.5, 7.5, -7.5, -18.5, -26.5, -32.5, -38.5, 31, 37, 42.5, -43.5, 47, -49, 52, -54, 58, -60, 64, -66};
        for (int i = 0; i < 200; i++) {
            double jl = jets[i % jets.length];
            double lat = jl + rnd.nextGaussian() * 1.4;
            double lon = rnd.nextDouble() * 360 - 180;
            if (Math.abs(wrap180(lon - GRS_LON)) < 22 && lat < -14 && lat > -31) continue;
            // log-normal sizes: many small eddies, a few big ones
            double s = Math.min(4.5, (Math.abs(jl) > 50 ? 0.9 : 0.7) * Math.exp(0.55 * rnd.nextGaussian() + 0.25));
            double spin = (jl > 0 ? 1 : -1) * (i % 2 == 0 ? 1 : -1) * (1.0 + rnd.nextDouble() * 2.2);
            vs.add(new Vortex(lon, lat, s * (1.3 + 0.8 * rnd.nextDouble()), s, spin));
        }
        // the SEB outbreak / turbulent wake west of the GRS: a train of strong eddies
        for (int i = 0; i < 14; i++)
            vs.add(new Vortex(GRS_LON - 14 - i * 6.5 - rnd.nextDouble() * 3, -15.5 + rnd.nextGaussian() * 2.2, 2.2 + rnd.nextDouble() * 1.8, 1.6 + rnd.nextDouble(),
                    (i % 2 == 0 ? 1 : -1) * (1.6 + rnd.nextDouble() * 1.6)));
        // the south "string of pearls" (white anticyclones at ~41 S)
        double[] pearls = {-150, -112, -78, -20, 48, 92, 128, 168};
        for (double pl : pearls) vs.add(new Vortex(pl, -40.8, 2.0, 1.5, -2.0));
        Vortex[] vv = vs.toArray(new Vortex[0]);
        // NEB festoon roots (the plume heads sit on the NEB's southern edge, with a dark "hot spot" at each)
        int nf = 13;
        double[] fLon = new double[nf], fLen = new double[nf], fW = new double[nf];
        for (int i = 0; i < nf; i++) {
            fLon[i] = -180 + i * 360.0 / nf + rnd.nextGaussian() * 9;
            fLen[i] = 6 + rnd.nextDouble() * 5;
            fW[i] = 1.6 + rnd.nextDouble() * 1.2;
        }
        // barges (dark red-brown cyclones in the NEB) and small white ovals: {lon, lat, a, b, kind}
        double[][] spots = {{140, 15.2, 3.0, 1.2, 0}, {-40, 15.0, 2.6, 1.1, 0}, {62, 15.6, 2.3, 1.0, 0}, {-118, 14.6, 2.0, 0.9, 0},
                {-160, 18.6, 1.5, 1.1, 1}, {-90, 19.0, 1.3, 1.0, 1}, {100, 41.8, 1.4, 1.1, 1}, {-20, 41.5, 1.2, 0.9, 1},
                {175, -18.8, 1.5, 1.1, 1}, {-130, 24.6, 1.6, 1.0, 1}};
        return build(HERO, HERO / 2, false, 0, (lon, lat, x, y, z, o) -> {
            double[] p = {x, y, z};
            for (Vortex v : vv) v.warp(p);
            double pl = Math.sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2]);
            double px = p[0] / pl, py = p[1] / pl, pz = p[2] / pl;
            double latP = Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, py))));
            // flow coordinates in degrees of arc (seamless cylinder): the zonal jets stretch everything along longitude
            double CX = px * 57.3, CZ = pz * 57.3;
            double m1 = n.fbm(CX * 0.05, latP * 0.10, CZ * 0.05, 3);
            double m2 = n2.fbm(CX * 0.12 + 2.5 * m1, latP * 0.33, CZ * 0.12 - 2.5 * m1, 4);
            double m3 = n3.fbm(CX * 0.30 + 2.0 * m2, latP * 1.0, CZ * 0.30 - 2.0 * m2, 4);
            // turbulence peaks where the jets shear (band edges) and in the SEB wake west of the GRS
            // every band edge wanders on its own over tens of degrees of longitude, so belts swell, pinch and fade
            // (Juno/Cassini mosaics never show two longitudes with the same belt widths)
            double es = 4.2 * n6.fbm(CX * 0.05 + 3, latP * 0.2, CZ * 0.05, 3) + 1.5 * n7.fbm(CX * 0.12, latP * 0.3, CZ * 0.12, 2);
            es *= 1 - 0.75 * gauss(latP, -22, 9) * gauss(wrap180(lon - GRS_LON), 0, 30);   // the GRS keeps its hollow
            double eL = lum(stops, latP + es + 1.0) - lum(stops, latP + es - 1.0);
            double edge = ss(0.03, 0.16, Math.abs(eL));
            double wake = gauss(latP, -14, 4.5) * ss(-85, -40, lon) * (1 - ss(5, 17, lon));
            double amp = 0.9 + 1.3 * edge + 2.2 * wake + 1.3 * ss(34, 60, Math.abs(latP));
            // Kelvin-Helmholtz chevrons and breaking waves along the sheared edges
            double kh = Math.sin(Math.toRadians(lon) * (26 + 8 * m1) + 5.0 * m2 + latP * 0.9) * edge * (0.45 + 0.55 * ss(-0.2, 0.3, m3));
            double latW = latP + es + 0.9 * m1 + amp * (1.5 * m2 + 0.75 * m3) + 0.55 * kh;
            band(stops, latW, o);
            // longitudinal intensity of each belt: some segments dark and rusty, others faded toward the zone colour
            double fade = n7.fbm(CX * 0.05 + 11, latP * 0.25, CZ * 0.05, 3);
            double Lb = (o.r + o.g + o.b) / 3;
            double isBelt = ss(0.80, 0.62, Lb);
            o.mix(0.80, 0.75, 0.66, isBelt * 0.45 * ss(0.05, 0.35, fade));
            o.mix(0.55, 0.36, 0.25, isBelt * 0.35 * ss(-0.05, -0.35, fade));
            double L = (o.r + o.g + o.b) / 3;
            double belt = ss(0.80, 0.62, L);
            // flow-aligned filaments (they bend with the warped latitude, and swirl inside every eddy)
            double f1 = n4.fbm(CX * 0.16 + 2.4 * m2, latW * 1.2, CZ * 0.16 - 2.4 * m2, 5);
            double f2 = n5.fbm(CX * 0.6 + 2.0 * m3, latW * 2.6, CZ * 0.6 - 2.0 * m3, 3);
            double seg = n2.fbm(CX * 0.02 + 7, latP * 0.2, CZ * 0.02, 3);
            o.mul(1 + belt * (0.34 * f1 + 0.13 * f2 - 0.12 * seg - 0.03 - 0.07 * edge) + (1 - belt) * (0.13 * f1 + 0.06 * f2));
            o.mix(0.70, 0.72, 0.74, (1 - belt) * 0.18 * ss(0.05, 0.4, n2.fbm(CX * 0.05 + 11, latW * 0.5, CZ * 0.05, 3)) * ss(18, 30, Math.abs(latP)));
            // colour drift: some belt segments redder, some greyer; ochre veils in the low-latitude zones
            o.mix(0.66, 0.40, 0.26, belt * 0.25 * ss(-0.1, 0.3, n3.fbm(CX * 0.03 + 4, latP * 0.3, CZ * 0.03, 3)));
            o.mix(0.60, 0.55, 0.50, belt * 0.25 * ss(0.0, 0.35, -seg));
            o.mix(0.84, 0.70, 0.52, (1 - belt) * (0.14 + 0.2 * ss(30, 10, Math.abs(latP))) * ss(-0.1, 0.35, n.fbm(CX * 0.09 + 2 + m2, latW * 0.8, CZ * 0.09 - m2, 4)));
            // zones are never flat white: faint tan filaments drawn out along the flow
            o.mix(0.78, 0.68, 0.56, (1 - belt) * 0.28 * ss(0.05, 0.45, n3.fbm(CX * 0.22 + 2.2 * m3, latW * 2.2, CZ * 0.22 - 2.2 * m3, 4)));
            // bright rifts and white convective outbreaks inside the belts
            double rift = ss(0.12, 0.40, n5.fbm(CX * 0.16 + 9 + 2 * m2, latW * 1.2, CZ * 0.16 - 2 * m2, 4)) * belt;
            o.mix(0.91, 0.87, 0.79, rift * (0.42 + 0.5 * wake + 0.25 * gauss(latP, 12, 3)));
            // EZ: festoons (wispy blue-grey plumes trailing south-west from the NEB edge) with hot spots at their heads
            if (latP > -8 && latP < 11) {
                double fest = 0, hot = 0;
                for (int i = 0; i < nf; i++) {
                    double dl = wrap180(lon - fLon[i]);
                    if (Math.abs(dl) > 35) continue;
                    double t = (7.8 - latW) / fLen[i];
                    if (t < -0.3 || t > 1.3) continue;
                    double cx = -t * fLen[i] * (1.3 + 0.08 * fLen[i]) - 3.0 * t * t;
                    double w = fW[i] * (0.7 + 1.5 * t);
                    double d = (dl - cx + 2.2 * m3) / w;
                    double f = Math.exp(-d * d) * ss(-0.3, 0.1, t) * (1 - ss(0.5, 1.2, t));
                    fest = Math.max(fest, f);
                    double hd = ell(lon + 0.8 * m3, latW, fLon[i] + 1.5, 7.2, 3.4, 0.75);
                    hot = Math.max(hot, 1 - ss(0.4, 1.1, hd));
                }
                fest *= 0.55 + 0.45 * ss(-0.35, 0.3, f1);
                o.mix(0.55, 0.57, 0.61, fest * 0.5);
                o.mix(0.38, 0.39, 0.45, hot * 0.7);
                double plume = ss(0.2, 0.5, n4.fbm(CX * 0.09 + 1, latW * 0.6, CZ * 0.09, 4)) * gauss(latP, 1, 4) * (1 - fest);
                o.mix(0.97, 0.95, 0.90, plume * 0.5);
            }
            // Great Red Spot in the Red Spot Hollow
            double rG = ell(lon, lat, GRS_LON, GRS_LAT, 8.0, 5.2);
            if (rG < 2.6) {
                double hollow = (1 - ss(1.1, 1.7, rG + 0.15 * m2)) * (1 - ss(0.9, 1.1, rG));
                o.mix(0.92, 0.89, 0.82, hollow * 0.7);
                double inner = n2.fbm(px * 18, py * 18, pz * 18, 4);
                double core = 1 - ss(0.80, 1.06, rG + 0.06 * m3);
                double collar = gauss(rG, 0.86, 0.12);
                double cr = 0.78 + 0.07 * inner, cg = 0.48 + 0.06 * inner, cb = 0.36 + 0.04 * inner;
                cr -= 0.07 * collar; cg -= 0.07 * collar; cb -= 0.04 * collar;
                double ctr = 1 - ss(0.0, 0.55, rG);
                cr += 0.04 * ctr; cg += 0.07 * ctr; cb += 0.06 * ctr;
                o.mix(cr, cg, cb, core * 0.92);
            }
            // Oval BA: pale orange core inside a whiter rim
            double rB = ell(lon, lat, -62, -33, 2.9, 2.2) + 0.08 * m3;
            if (rB < 1.8) {
                o.mix(0.93, 0.90, 0.84, (1 - ss(0.7, 1.1, rB)) * 0.8);
                o.mix(0.82, 0.64, 0.52, (1 - ss(0.2, 0.75, rB)) * 0.6);
            }
            for (double pl2 : pearls) {
                double d = ell(lon, lat, pl2, -40.8, 1.6, 1.2) + 0.1 * m3;
                if (d > 1.6) continue;
                o.mix(0.94, 0.93, 0.90, (1 - ss(0.45, 1.05, d)) * 0.85);
            }
            for (double[] sp : spots) {
                double d = ell(lon, lat, sp[0], sp[1], sp[2], sp[3]) + 0.1 * m3;
                if (d > 1.6) continue;
                double t = 1 - ss(0.45, 1.05, d);
                if (sp[4] == 0) o.mix(0.46, 0.30, 0.23, t * 0.8);
                else o.mix(0.94, 0.92, 0.88, t * 0.8);
            }
            // high latitudes: banding dissolves into blue-grey/brown mottling and small cyclones
            double polar = ss(52, 70, Math.abs(latP));
            double mot = 0, mot2 = 0;
            if (polar > 0.01) {
                // isotropic turbulence (no zonal stretching up here), swirled by a second warp
                double w1 = n5.fbm(px * 9, py * 9, pz * 9, 3);
                mot = n3.fbm(px * 14 + 2.2 * w1, py * 14 - 1.5 * w1, pz * 14 - 2.2 * w1, 5);
                mot2 = n4.fbm(px * 40 + 1.5 * mot, py * 40, pz * 40 - 1.5 * mot, 3);
            }
            o.mix(0.50 + 0.22 * mot + 0.06 * mot2, 0.48 + 0.19 * mot + 0.06 * mot2, 0.50 + 0.14 * mot + 0.05 * mot2, polar * 0.95);
            // Juno's polar cyclones: small bright-rimmed swirls scattered over the mottled cap
            double[] pw = new double[3];
            if (polar > 0.05) {
                worley(px * 26, py * 26, pz * 26, 99, pw);
                double cyc = (1 - ss(0.12, 0.32, pw[0])) * ss(0.55, 0.8, pw[2]);
                o.mix(0.66, 0.64, 0.62, cyc * polar * 0.6);
                o.mix(0.40, 0.38, 0.40, (1 - ss(0.03, 0.10, pw[0])) * ss(0.55, 0.8, pw[2]) * polar * 0.5);
            }
            // overall tone: Cassini/Juno true colour is low contrast and creamy; belts are tan, not chocolate
            o.r = 1 - (1 - o.r) * 0.78; o.g = 1 - (1 - o.g) * 0.80; o.b = 1 - (1 - o.b) * 0.82;
        });
    }

    // =====================================================================================================
    // IO
    // =====================================================================================================
    static Tex io() {
        Noise n = new Noise(101), n2 = new Noise(102), n3 = new Noise(103);
        Random rnd = new Random(104);
        int nv = 55;
        Spot[] vs = new Spot[nv]; double[] vr = new double[nv], vt = new double[nv];
        for (int i = 0; i < nv; i++) {
            vs[i] = new Spot(rnd.nextDouble() * 360 - 180, Math.toDegrees(Math.asin(rnd.nextDouble() * 1.7 - 0.85)));
            vr[i] = 0.5 + rnd.nextDouble() * 1.6; vt[i] = rnd.nextDouble();
        }
        Spot pele = new Spot(38, -19), prom = new Spot(-50, -2), loki = new Spot(-12, 13);
        return build(SMALL, SMALL / 2, true, 0, (lon, lat, x, y, z, o) -> {
            double f1 = n.fbm(x * 3, y * 3, z * 3, 5), f2 = n2.fbm(x * 6, y * 6, z * 6, 4), f3 = n3.fbm(x * 12, y * 12, z * 12, 3);
            o.set(0.88, 0.80, 0.44);
            o.mix(0.92, 0.90, 0.74, ss(0.0, 0.3, f2) * 0.8);          // white SO2 frost
            o.mix(0.84, 0.56, 0.26, ss(0.05, 0.3, f1) * 0.75);         // orange
            o.mix(0.78, 0.72, 0.38, ss(0.1, 0.3, -f1) * 0.5);          // greenish-yellow
            o.mul(0.95 + 0.08 * f3);
            o.mix(0.55, 0.38, 0.24, ss(48, 75, Math.abs(lat)) * 0.75); // reddish-brown poles
            double h = 0.003 * f2;
            for (int i = 0; i < nv; i++) {
                double d = vs[i].dist(x, y, z) / vr[i];
                if (d > 3.5) continue;
                double halo = 1 - ss(1.2, 3.5, d + 0.4 * f3);
                if (vt[i] < 0.35) o.mix(0.80, 0.40, 0.20, halo * 0.6);
                else if (vt[i] < 0.6) o.mix(0.95, 0.93, 0.85, halo * 0.6);
                else o.mix(0.45, 0.32, 0.18, halo * 0.45);
                double core = 1 - ss(0.3, 1.0, d + 0.6 * f2 + 0.4 * f3);
                o.mix(0.22, 0.15, 0.09, core * 0.85);
                h -= 0.003 * core;
            }
            // Pele: red ring
            double pd = pele.dist(x, y, z);
            double pr = pd + 2.5 * f2;
            o.mix(0.66, 0.24, 0.12, gauss(pr, 15, 2.6));
            o.mix(0.62, 0.42, 0.25, (1 - ss(5, 12, pr)) * 0.35);
            o.mix(0.10, 0.08, 0.06, 1 - ss(0.8, 1.8, pd));
            // Prometheus: white/yellow ring with a dark centre
            double qd = prom.dist(x, y, z) + 1.5 * f3;
            o.mix(0.96, 0.93, 0.75, gauss(qd, 7, 1.8) * 0.7);
            o.mix(0.12, 0.1, 0.07, 1 - ss(0.8, 1.6, prom.dist(x, y, z)));
            // Loki: big dark patera
            double ld = ell(lon, lat, -12, 13, 3.0, 4.2) + 0.15 * f3;
            o.mix(0.10, 0.08, 0.06, (1 - ss(0.75, 1.0, ld)) * (1 - 0.6 * (1 - ss(0.25, 0.45, ld))));
            o.h = h;
        });
    }

    // =====================================================================================================
    // EUROPA
    // =====================================================================================================
    static Tex europa() {
        Noise n = new Noise(111), n2 = new Noise(112);
        Random rnd = new Random(113);
        int nl = 70;
        double[][] ln = new double[nl][];
        for (int i = 0; i < nl; i++) {
            double ax = rnd.nextGaussian(), ay = rnd.nextGaussian() * 0.7, az = rnd.nextGaussian();
            double l = Math.sqrt(ax * ax + ay * ay + az * az); ax /= l; ay /= l; az /= l;
            // a centre point on that great circle
            double tx = rnd.nextGaussian(), ty = rnd.nextGaussian(), tz = rnd.nextGaussian();
            double d = tx * ax + ty * ay + tz * az; tx -= d * ax; ty -= d * ay; tz -= d * az;
            l = Math.sqrt(tx * tx + ty * ty + tz * tz); tx /= l; ty /= l; tz /= l;
            double half = Math.cos(Math.toRadians(20 + rnd.nextDouble() * 70));
            double w = Math.toRadians(i < 20 ? 0.5 + rnd.nextDouble() * 0.6 : 0.22 + rnd.nextDouble() * 0.3);
            double dark = i < 20 ? 0.65 : 0.3 + rnd.nextDouble() * 0.3;
            ln[i] = new double[]{ax, ay, az, tx, ty, tz, half, w, dark, rnd.nextDouble() < 0.4 ? 1 : 0};
        }
        return build(SMALL, SMALL / 2, true, 0, (lon, lat, x, y, z, o) -> {
            double f = n.fbm(x * 2.5, y * 2.5, z * 2.5, 5);
            double m = ss(-0.05, 0.25, f + 0.25 * Math.sin(Math.toRadians(lon) + 1.2));
            o.set(0.92, 0.89, 0.82);
            o.mix(0.74, 0.62, 0.50, m * 0.65);                 // brown mottled chaos regions
            o.mix(0.80, 0.84, 0.86, 0.3 * ss(50, 80, Math.abs(lat)));
            double h = 0;
            double line = 0, bright = 0;
            for (double[] L : ln) {
                double c = x * L[3] + y * L[4] + z * L[5];
                if (c < L[6]) continue;
                double d = Math.abs(x * L[0] + y * L[1] + z * L[2]) + 0.0015 * n2.n(x * 30, y * 30, z * 30);
                double w = L[7];
                if (d > w * 3) continue;
                double taper = ss(L[6], L[6] + 0.05, c);
                double g = Math.exp(-(d * d) / (w * w)) * taper * L[8];
                line = Math.max(line, g);
                if (L[9] > 0) bright = Math.max(bright, Math.exp(-(d * d) / (w * w * 0.08)) * taper);
                h += 0.002 * w * 60 * g;
            }
            double fine = Math.pow(n2.ridge(x * 9, y * 9, z * 9, 3), 6);
            line = Math.max(line, fine * 0.5);
            o.mix(0.58, 0.36, 0.23, line);
            o.mix(0.95, 0.93, 0.88, bright * 0.6);
            o.h = h + 0.001 * f;
        });
    }

    // =====================================================================================================
    // GANYMEDE
    // =====================================================================================================
    static Tex ganymede() {
        Noise n = new Noise(121), n2 = new Noise(122);
        Spot galileo = new Spot(-40, 30);
        return build(SMALL, SMALL / 2, true, 0, (lon, lat, x, y, z, o) -> {
            double f = n.fbm(x * 2.2, y * 2.2, z * 2.2, 5);
            double dark = ss(0.02, 0.12, f + 0.35 * (1 - ss(10, 38, galileo.dist(x, y, z))));
            double[] wv = new double[3];
            worley(x * 5, y * 5, z * 5, 3, wv);
            double ang = wv[2] * Math.PI * 2;
            double gx = Math.cos(ang), gy = Math.sin(ang) * 0.7, gz = Math.sin(ang * 1.7);
            double gr = Math.sin((x * gx + y * gy + z * gz) * 55 + n2.n(x * 20, y * 20, z * 20) * 3);
            double edge = ss(0.0, 0.08, wv[1] - wv[0]);
            double light = 0.66 + 0.08 * gr * edge + 0.04 * n2.fbm(x * 8, y * 8, z * 8, 3);
            double dk = 0.36 + 0.05 * n2.fbm(x * 6 + 3, y * 6, z * 6, 4);
            double a = lerp(light, dk, dark);
            o.set(a * 1.02, a * 0.98, a * 0.92);
            o.mix(0.62, 0.55, 0.47, dark * 0.25);
            o.mix(0.82, 0.82, 0.84, 0.45 * ss(45, 70, Math.abs(lat)));
            double[] fr = {0};
            double h = craters(x, y, z, 7, 1201, 0.4, 0.18, fr) + craters(x, y, z, 16, 1202, 0.4, 0.18, fr) + 0.0012 * gr * edge * (1 - dark);
            o.mix(0.88, 0.88, 0.88, Math.min(1, fr[0]) * 0.6);
            o.h = h;
        });
    }

    // =====================================================================================================
    // CERES
    // =====================================================================================================
    static Tex ceres() {
        Noise n = new Noise(131);
        Spot occ = new Spot(18, 20), kerwan = new Spot(-60, -11), ahuna = new Spot(-40, -10);
        return build(SMALL, SMALL / 2, true, 0, (lon, lat, x, y, z, o) -> {
            double a = 0.42 + 0.03 * n.fbm(x * 4, y * 4, z * 4, 5);
            double h = craters(x, y, z, 5, 1301, 0.55, 0.45, null) + craters(x, y, z, 11, 1302, 0.55, 0.42, null)
                    + craters(x, y, z, 24, 1303, 0.5, 0.4, null) + craters(x, y, z, 50, 1304, 0.45, 0.35, null);
            double od = occ.dist(x, y, z);
            h += Math.toRadians(5.6) * 0.3 * craterProfile(od / 5.6, true);
            h += 0.25 * 0.15 * craterProfile(kerwan.dist(x, y, z) / 16, false) * 0.5;
            double ad = ahuna.dist(x, y, z);
            h += 0.012 * Math.exp(-ad * ad / 3);
            o.set(a, a * 0.98, a * 0.96);
            // Occator's bright faculae: Cerealia (centre) and Vinalia (east)
            double X = occ.X(x, y, z), Y = occ.Y(x, y, z);
            double cer = Math.toDegrees(Math.sqrt(X * X + Y * Y));
            double vin = Math.toDegrees(Math.sqrt((X - 0.055) * (X - 0.055) + (Y + 0.02) * (Y + 0.02)));
            double vin2 = Math.toDegrees(Math.sqrt((X - 0.075) * (X - 0.075) + (Y - 0.022) * (Y - 0.022)));
            double b = Math.max(1 - ss(1.3, 2.6, cer + 0.4 * n.fbm(x * 40, y * 40, z * 40, 2)), Math.max(0.9 * (1 - ss(0.6, 1.6, vin)), 0.75 * (1 - ss(0.4, 1.1, vin2))));
            o.mix(0.98, 0.98, 0.97, b);
            o.mix(0.62, 0.6, 0.58, (1 - ss(0.4, 1.8, ad)) * 0.6);
            o.h = h;
        });
    }

    // =====================================================================================================
    // MARS
    // =====================================================================================================
    /**
     * Mars after the Viking/MGS albedo and MOLA maps: butterscotch dust with grey-brown classical dark markings
     * (Syrtis Major's wedge, Sabaeus, Meridiani, Acidalium, Erythraeum, Cimmerium, Sirenum, Solis Lacus...), bright
     * Arabia, Hellas and Argyre; relief from the crustal dichotomy, Tharsis and its shields (Olympus Mons with its
     * escarpment), Hellas/Argyre/Isidis basins, Valles Marineris with Noctis Labyrinthus and the chaos, heavily cratered
     * southern highlands; residual polar caps with spiral troughs, and thin water-ice clouds on the volcano flanks.
     */
    static Tex mars() {
        Noise n = new Noise(141), n2 = new Noise(142), n3 = new Noise(143), n4 = new Noise(144);
        double[] none = null;
        // dark markings (lon, lat, a, b, rot, strength) in true degrees
        Blob[] dark = {
                new Blob(70, 12, 4.5, 9, -8, 0.95, none), new Blob(69, 2, 7, 6, 0, 1, none), new Blob(73, -6, 9, 5, 0, 0.9, none),   // Syrtis Major
                new Blob(30, -9, 16, 4.5, -4, 0.85, none), new Blob(52, -6, 8, 4, 10, 0.85, none), new Blob(12, -7, 9, 3.5, 0, 0.8, none), // Sabaeus
                new Blob(-2, -2, 5, 3, 25, 0.85, none), new Blob(4, -3, 4, 2.4, -20, 0.8, none),                                     // Meridiani fork
                new Blob(-35, -22, 15, 8, 10, 0.7, none), new Blob(-48, -12, 8, 5, 0, 0.6, none), new Blob(-22, -12, 7, 4, -15, 0.65, none), // Erythraeum, Margaritifer
                new Blob(-28, 46, 12, 9, 15, 0.85, none), new Blob(-15, 55, 9, 5, 0, 0.7, none),                                    // Acidalium
                new Blob(110, -18, 14, 6, -10, 0.8, none), new Blob(150, -24, 15, 6, -5, 0.8, none), new Blob(175, -28, 9, 5, 0, 0.7, none),   // Tyrrhenum, Cimmerium
                new Blob(-155, -32, 13, 6, 5, 0.75, none), new Blob(-133, -38, 8, 4, 0, 0.55, none),                               // Sirenum
                new Blob(-88, -25, 3.5, 3, 0, 0.85, none), new Blob(-75, -20, 5, 3, 20, 0.5, none), new Blob(-100, -32, 6, 3, -20, 0.45, none), // Solis Lacus
                new Blob(112, 50, 14, 7, 0, 0.6, none), new Blob(90, 58, 10, 5, 0, 0.55, none), new Blob(-170, 60, 20, 6, 0, 0.45, none),     // Utopia, Boreum
                new Blob(60, -62, 25, 6, 0, 0.6, none), new Blob(-90, -66, 25, 6, 0, 0.5, none), new Blob(130, -60, 18, 5, 0, 0.55, none),   // around the south cap
                new Blob(-63, -5, 6, 3, 0, 0.5, none)};
        // bright regions (lon, lat, a, b, rot, strength)
        Blob[] bright = {new Blob(67, -42, 18, 15, 0, 0.9, none), new Blob(-43, -50, 9, 8, 0, 0.75, none), new Blob(25, 22, 22, 14, 0, 0.6, none),
                new Blob(-115, 5, 22, 20, 0, 0.6, none), new Blob(-160, 10, 15, 12, 0, 0.5, none), new Blob(147, 25, 10, 9, 0, 0.55, none),
                new Blob(-40, 22, 12, 10, 0, 0.35, none), new Blob(88, 13, 8, 7, 0, 0.35, none)};
        // shield volcanoes {lon, lat, base radius deg, height (radius units)}
        double[][] volc = {{-134, 18.4, 5.5, 0.0060}, {-120.5, -8.3, 3.0, 0.0045}, {-113, 0.8, 2.6, 0.0040}, {-104.4, 11.8, 2.6, 0.0045},
                {-109.6, 40.5, 8.0, 0.0018}, {147, 25, 3.0, 0.0030}, {-91, -0.5, 1.3, 0.0012}, {-97.5, 9.0, 1.2, 0.0010}};
        Spot[] vsp = new Spot[volc.length];
        for (int i = 0; i < volc.length; i++) vsp[i] = new Spot(volc[i][0], volc[i][1]);
        // Valles Marineris trough axis (lon, lat) and half-width (deg)
        double[][] vm = {{-98, -6.5, 1.0}, {-90, -8.5, 1.4}, {-82, -9.0, 1.6}, {-74, -9.5, 2.6}, {-67, -8.5, 2.8}, {-60, -10.5, 2.0},
                {-52, -11.5, 1.6}, {-45, -11, 1.8}, {-39, -9, 2.6}};
        Spot noctis = new Spot(-102, -7), hellas = new Spot(67, -42), argyre = new Spot(-43, -50), isidis = new Spot(88, 13), tharsis = new Spot(-110, 2);
        Spot capS = new Spot(-45, -87);
        return build(HERO, HERO / 2, true, 0, (lon, lat, x, y, z, o) -> {
            double f = n.fbm(x * 3, y * 3, z * 3, 6), f2 = n2.fbm(x * 10, y * 10, z * 10, 4), f3 = n3.fbm(x * 28, y * 28, z * 28, 3);
            // warped coordinates for every albedo outline
            double wx = x + 0.10 * n3.fbm(x * 3, y * 3, z * 3, 4) + 0.015 * f2, wy = y + 0.10 * n3.fbm(x * 3 + 5, y * 3, z * 3, 4),
                    wz = z + 0.10 * n3.fbm(x * 3 + 9, y * 3, z * 3, 4) + 0.015 * f2;
            double D = 0;
            double edge = 0.45 * n4.fbm(x * 7, y * 7, z * 7, 4) + 0.2 * f2;
            for (Blob b : dark) {
                double d = b.d(wx, wy, wz) * 0.72 + edge;
                if (d > 2.0) continue;
                double m = b.k * (1 - ss(0.35, 1.35, d));
                D = Math.max(D, m) + 0.3 * Math.min(D, m);
            }
            // a mottled low-contrast network between the classical markings
            double net = ss(0.05, 0.4, n.fbm(x * 4 + 3, y * 4, z * 4, 5)) * (1 - ss(55, 75, Math.abs(lat)));
            D = Math.min(1, D + 0.35 * net) * (0.7 + 0.4 * ss(-0.3, 0.3, n4.fbm(x * 16, y * 16, z * 16, 3)));
            double B = 0;
            for (Blob b : bright) B = Math.max(B, b.k * (1 - ss(0.5, 1.2, b.d(wx, wy, wz))));
            // dust: butterscotch, brighter where it is thick; dark markings are grey-brown basaltic sand
            o.set(0.70, 0.50, 0.35);
            o.mul(0.95 + 0.08 * f + 0.04 * f2);
            o.mix(0.80, 0.61, 0.45, B * 0.6);
            o.mix(0.43, 0.34, 0.27, ss(0.1, 0.85, D) * 0.9);
            o.mul(1 + 0.03 * f3);
            // ---- relief
            double south = ss(-12, 25, -lat + 6 * f);                                  // dichotomy: southern highlands
            double h = 0.0035 * south + 0.0012 * f;
            double tb = tharsis.dist(x, y, z);
            h += 0.0030 * (1 - ss(10, 38, tb));
            double hd = hellas.dist(x, y, z), ad = argyre.dist(x, y, z), id2 = isidis.dist(x, y, z);
            h -= 0.0060 * (1 - ss(8, 22, hd)) + 0.0035 * (1 - ss(4, 10, ad)) + 0.0025 * (1 - ss(3, 9, id2));
            h += 0.0015 * gauss(hd, 23, 3) + 0.0012 * gauss(ad, 10.5, 1.5);           // basin rims
            double crat = 0.35 + 0.65 * south * ss(14, 28, tb);
            h += craters(x, y, z, 6, 1401, 0.45 * crat, 0.10, null) + craters(x, y, z, 14, 1402, 0.5 * crat, 0.09, null)
                    + craters(x, y, z, 30, 1403, 0.5 * crat + 0.05, 0.08, null) + craters(x, y, z, 64, 1404, 0.45 * crat + 0.08, 0.07, null);
            // shields: broad gentle cones, a caldera, Olympus's 6 km escarpment and its aureole
            for (int i = 0; i < volc.length; i++) {
                double d = vsp[i].dist(x, y, z) / volc[i][2];
                if (d > 2.4) continue;
                double cone = d < 1 ? Math.pow(1 - d, 1.4) : 0;
                if (i == 0) {
                    cone = d < 1 ? 0.55 * ss(1.0, 0.93, d + 0.02 * f3) + 0.45 * Math.pow(1 - d, 1.2) : 0;
                    o.mix(0.62, 0.47, 0.36, (1 - ss(1.2, 2.2, d + 0.3 * f2)) * ss(1.0, 1.15, d) * 0.35);  // aureole
                }
                double cal = 1 - ss(0.10, 0.17, d);
                h += volc[i][3] * (cone - 0.35 * cal);
                o.mix(0.76, 0.58, 0.44, cone * 0.25);
                o.mix(0.50, 0.38, 0.30, cal * 0.5);
                // orographic water-ice clouds on the western flanks of the big shields
                if (i < 4) {
                    double wd = ell(lon + 2.0 * volc[i][2], lat, volc[i][0], volc[i][1], volc[i][2] * 1.6, volc[i][2] * 0.9);
                    double cl = (1 - ss(0.4, 1.2, wd)) * ss(-0.2, 0.5, n4.fbm(x * 12, y * 20, z * 12, 3));
                    o.mix(0.88, 0.86, 0.84, cl * 0.22);
                }
            }
            // Valles Marineris: steep-walled troughs, darker floors with bright layered deposits, ending in the chaos
            double best = 9, wid = 1;
            for (int i = 0; i + 1 < vm.length; i++) {
                double ax = vm[i][0], ay = vm[i][1], bx = vm[i + 1][0], by = vm[i + 1][1];
                double vx = bx - ax, vy = by - ay;
                double t = Math.max(0, Math.min(1, ((lon - ax) * vx + (lat - ay) * vy) / (vx * vx + vy * vy)));
                double dx = (lon - (ax + t * vx)) * Math.cos(Math.toRadians(lat)), dy = lat - (ay + t * vy);
                double dd = Math.sqrt(dx * dx + dy * dy);
                double w = vm[i][2] + (vm[i + 1][2] - vm[i][2]) * t;
                if (dd / w < best / wid) { best = dd; wid = w; }
                // the parallel northern chasmata (Ophir, Candor) and Coprates to the south
                if (ax > -80 && ax < -60) {
                    double dd2 = Math.hypot(dx, dy - 3.6);
                    if (dd2 / (w * 0.7) < best / wid) { best = dd2; wid = w * 0.7; }
                }
            }
            double r = best / wid * (0.8 + 0.4 * ss(-0.3, 0.3, n2.fbm(lon * 0.15, lat * 0.15, 1, 2))) + 0.25 * f2 + 0.12 * f3;
            double trough = 1 - ss(0.75, 1.05, r);
            double wall = gauss(r, 0.9, 0.2);
            h -= 0.0045 * trough;
            o.mix(0.52, 0.38, 0.29, trough * 0.45);
            o.mix(0.74, 0.56, 0.42, wall * 0.15 + trough * 0.2 * ss(0.1, 0.4, n4.fbm(x * 40, y * 40, z * 40, 2)));
            // morning fog pooled in the canyons (a soft bright haze over the western troughs)
            o.mix(0.86, 0.84, 0.82, trough * 0.18 * ss(-70, -95, lon));
            double nd = noctis.dist(x, y, z);
            if (nd < 8) {
                double mz = Math.pow(n2.ridge(x * 30, y * 30, z * 30, 2), 5) * (1 - ss(3, 8, nd));
                o.mix(0.48, 0.36, 0.28, mz * 0.6);
                h -= 0.004 * mz;
            }
            // chaos terrain and outflow channels at the eastern end, running north to Chryse
            double ch = (1 - ss(0.6, 1.2, ell(lon, lat, -36, -5, 7, 6) + 0.3 * f2)) * Math.pow(n4.ridge(x * 26, y * 26, z * 26, 2), 4);
            h -= 0.002 * ch;
            o.mix(0.52, 0.40, 0.31, ch * 0.4);
            double chan = gauss(lon - (-36 + 4 * Math.sin(Math.toRadians(lat * 9))) + 2 * f2, 0, 1.0) * ss(-2, 4, lat) * (1 - ss(14, 24, lat));
            h -= 0.0015 * chan;
            // residual polar caps: the north with its spiral troughs, the south small and offset
            double colat = 90 - lat;
            double capN = 1 - ss(5.5, 8.0, colat + 1.6 * n3.fbm(x * 9, y * 9, z * 9, 3));
            double spiral = Math.sin(Math.toRadians(lon) * 2 + colat * 0.85 + 1.5 * f2);
            capN *= 1 - 0.55 * ss(0.75, 0.97, spiral) * ss(1.5, 3.5, colat);
            double cs = capS.dist(x, y, z);
            double capSo = 1 - ss(3.0, 5.0, cs + 1.2 * n3.fbm(x * 9 + 5, y * 9, z * 9, 3));
            double cap = Math.max(capN, capSo);
            o.mix(0.95, 0.94, 0.92, cap);
            // frost/haze fringe around the caps
            o.mix(0.84, 0.78, 0.72, 0.35 * (ss(70, 80, lat) + ss(-72, -82, lat)) * (1 - cap));
            h += 0.0012 * cap;
            o.h = h;
        });
    }

    // =====================================================================================================
    // PHOBOS
    // =====================================================================================================
    static Tex phobos() {
        Noise n = new Noise(151);
        Spot stick = new Spot(-30, 2);
        return build(SMALL, SMALL / 2, true, 0, (lon, lat, x, y, z, o) -> {
            double h = 0.09 * n.fbm(x * 1.5, y * 1.5, z * 1.5, 3);
            h += craters(x, y, z, 5, 1501, 0.5, 0.45, null) + craters(x, y, z, 12, 1502, 0.5, 0.42, null)
                    + craters(x, y, z, 28, 1503, 0.45, 0.4, null);
            double sd = stick.dist(x, y, z) / 22;
            h += 0.32 * craterProfile(sd, false) * 0.35;
            // grooves: parallel striations radiating away from Stickney
            double gr = Math.sin((x * 0.2 + y * 0.97 + z * 0.1) * 70 + 2 * n.n(x * 4, y * 4, z * 4));
            double gm = ss(0.85, 1.0, gr) * ss(0.9, 1.3, sd) * ss(0.0, 0.3, n.fbm(x * 3 + 7, y * 3, z * 3, 2) + 0.2);
            h -= 0.0015 * gm;
            double a = 0.30 + 0.03 * n.fbm(x * 6, y * 6, z * 6, 4);
            o.set(a * 1.04, a * 0.97, a * 0.92);
            o.mix(0.38, 0.38, 0.40, (1 - ss(0.6, 1.1, sd)) * 0.5);   // bluish fresh material inside Stickney
            o.mul(1 - 0.05 * gm);
            o.h = h;
        });
    }

    // =====================================================================================================
    // MOON
    // =====================================================================================================
    /** A rotated, noise-bounded ellipse on the sphere (true degrees of arc). */
    static final class Blob {
        final Spot s; final double a, b, c, sn, k; final double[] tint;
        Blob(double lon, double lat, double a, double b, double rotDeg, double k, double[] tint) {
            s = new Spot(lon, lat); this.a = Math.toRadians(a); this.b = Math.toRadians(b);
            c = Math.cos(Math.toRadians(rotDeg)); sn = Math.sin(Math.toRadians(rotDeg)); this.k = k; this.tint = tint;
        }
        /** Normalised elliptical distance (1 = edge), or 9 on the far side. */
        double d(double x, double y, double z) {
            if (s.dot(x, y, z) < 0.2) return 9;
            double X = s.X(x, y, z), Y = s.Y(x, y, z);
            double u = X * c - Y * sn, v = X * sn + Y * c;
            return Math.sqrt((u / a) * (u / a) + (v / b) * (v / b));
        }
    }

    /**
     * The Moon after LRO/Clementine mosaics: maria as unions of lobed, noise-bounded basins with soft albedo
     * transitions and subtle titanium (blue) / iron (brown) tints, saturated highland cratering at five scales, named
     * craters (dark-floored Plato and Grimaldi, terraced Copernicus, Clavius...), and feathered ray systems (Tycho,
     * Copernicus, Kepler, Aristarchus, Proclus, Anaxagoras, Giordano Bruno).
     */
    static Tex moon() {
        Noise n = new Noise(161), n2 = new Noise(162), n3 = new Noise(163), n4 = new Noise(164);
        double[] TQ = {.405, .412, .435}, GREY = {.43, .428, .422}, BROWN = {.445, .432, .415}, PALE = {.47, .468, .462};
        Blob[] maria = {
                // Oceanus Procellarum (a vast irregular sheet along the western near side) and Insularum
                new Blob(-58, 12, 18, 30, 10, 1, GREY), new Blob(-45, 50, 12, 5, 10, 0.95, GREY), new Blob(-38, -6, 9, 8, 0, 0.95, GREY),
                new Blob(-8, 11, 6, 3.5, 0, 0.9, GREY), new Blob(25, 18, 5, 4, 0, 1, TQ), new Blob(44, -2, 4.5, 4.5, 0, 1, GREY),
                new Blob(30, -9, 3.5, 3.5, 0, 1, TQ), new Blob(-30, -14, 6, 5, 0, 0.95, GREY), new Blob(-50, 25, 10, 10, 0, 1, GREY), new Blob(-48, 38, 12, 8, -25, 1, BROWN), new Blob(-52, -5, 10, 10, 0, 0.95, TQ),
                new Blob(-71, 30, 7, 12, 0, 1, GREY), new Blob(-42, 8, 8, 9, 0, 0.9, GREY), new Blob(-30, 8, 9, 6, 0, 0.9, BROWN),
                // Imbrium with Sinus Iridum, Frigoris along the north
                new Blob(-17, 34, 18, 15, 5, 1, GREY), new Blob(-31.5, 44.5, 4.6, 3.4, 0, 1, GREY),
                new Blob(-30, 57, 14, 3.6, 8, 0.95, PALE), new Blob(-5, 57.5, 12, 3.2, 0, 0.9, PALE), new Blob(18, 56, 10, 3.0, -6, 0.9, PALE),
                new Blob(35, 51, 5, 3, -35, 0.8, PALE),
                // Serenitatis, Vaporum, Tranquillitatis, Medii
                new Blob(17.5, 28, 10, 10.5, 0, 1, BROWN), new Blob(4, 13, 5, 4, 0, 0.95, GREY), new Blob(2, 2, 4, 3, 0, 0.85, PALE),
                new Blob(30, 8, 11, 9, 20, 1, TQ), new Blob(22, 2, 6, 5, 0, 1, TQ), new Blob(40, 14, 5, 5, 0, 1, TQ),
                new Blob(25, -5, 5, 3, -30, 0.9, TQ),
                // Crisium, Fecunditatis, Nectaris, the eastern limb maria
                new Blob(59, 17, 9, 7.5, 0, 1, GREY), new Blob(51, -6, 7, 11, 10, 1, GREY), new Blob(56, 0, 5, 5, 0, 0.9, GREY),
                new Blob(34.5, -15, 5.5, 5.5, 0, 1, GREY), new Blob(68, 7, 2.6, 2, 0, 0.8, GREY),
                new Blob(87, -1, 4.8, 4.8, 0, 0.9, GREY), new Blob(86, 13, 3.6, 3.6, 0, 0.75, GREY),
                // southern near side: Nubium, Cognitum, Humorum
                new Blob(-16, -20, 11, 9, 15, 1, GREY), new Blob(-23, -10, 7, 5, 0, 0.95, GREY), new Blob(-39.5, -24.5, 6.5, 6.5, 0, 1, GREY),
                new Blob(-8, -27, 4, 3, 0, 0.6, GREY),
                // limb and far side
                new Blob(92, -39, 6, 5, 0, 0.55, GREY), new Blob(-93, -19, 3.2, 3.2, 0, 1, GREY), new Blob(148, 27.3, 3.6, 3.0, 0, 1, GREY),
                new Blob(163, -34, 2.6, 2.0, 0, 0.6, GREY), new Blob(129, -20.4, 1.9, 1.9, 0, 1, GREY), new Blob(-151, -36, 4, 3, 0, 0.6, GREY)};
        // named craters {lon, lat, radius deg, depth, flag: 1 dark floor, 2 young (bright ejecta)}
        double[][] named = {{-11.4, -43.3, 1.45, 1, 2}, {-20.1, 9.6, 1.55, 1, 2}, {-38, 8.1, 0.53, 1, 2}, {-47.4, 23.7, 0.66, 1, 2},
                {46.8, -16.1, 0.46, 1, 2}, {-10.1, 73.4, 0.83, 1, 2}, {102.9, 36, 0.37, 1, 2},
                {-9.3, 51.6, 1.65, 0.4, 1}, {-68.3, -5.4, 2.9, 0.5, 1}, {-4, 29.7, 1.4, 0.4, 1}, {-14, -58.4, 3.7, 0.6, 0},
                {-1.9, -9.3, 2.6, 0.5, 0}, {-3.2, -13.4, 1.9, 0.6, 0}, {-1.9, -18.2, 1.6, 0.7, 0}, {26.4, -11.4, 1.65, 1, 0},
                {24.1, -13.2, 1.6, 0.8, 0}, {23.6, -18, 1.6, 0.8, 0}, {60.4, -25.4, 2.9, 0.8, 0}, {61.1, -8.9, 2.1, 0.9, 0},
                {-11.3, 14.5, 0.95, 1, 0}, {29.9, 31.8, 1.6, 0.4, 0}, {-54.6, -44.4, 3.8, 0.5, 0}, {-40.1, -17.5, 1.8, 0.5, 0},
                {17.4, 50.2, 1.4, 0.9, 0}, {-31.5, -24, 0.9, 0.8, 0}, {9.5, 46.5, 1.2, 0.9, 0}, {5, -36, 1.6, 0.7, 0},
                {-60, -60, 2.5, 0.6, 0}, {130, 10, 3.5, 0.5, 0}, {-157, -5, 7, 0.25, 0}, {-129, 2, 9, 0.25, 0}, {120, 34, 3, 0.6, 0},
                {162, 2, 3, 0.6, 0}, {-110, 40, 4, 0.5, 0}, {75, -60, 3, 0.6, 0}};
        Spot[] ns = new Spot[named.length];
        for (int i = 0; i < named.length; i++) ns[i] = new Spot(named[i][0], named[i][1]);
        // ray systems: per crater a set of rays {bearing, half-width (deg of bearing), length (deg), strength}
        int nr = 7;
        double[] reach = {55, 26, 15, 13, 14, 16, 14};
        double[] rayK = {0.55, 0.45, 0.35, 0.40, 0.35, 0.30, 0.40};
        Random rnd = new Random(165);
        double[][][] rays = new double[nr][][];
        for (int c = 0; c < nr; c++) {
            int k = c == 0 ? 46 : c == 1 ? 38 : 26;
            rays[c] = new double[k][];
            for (int i = 0; i < k; i++) {
                double br = rnd.nextDouble() * 2 * Math.PI;
                if (c == 4 && Math.cos(br - Math.PI) > 0.35) br += Math.PI;   // Proclus: the "butterfly" (no rays to the west)
                double len = reach[c] * (0.35 + 0.65 * Math.pow(rnd.nextDouble(), 0.6));
                rays[c][i] = new double[]{br, Math.toRadians(1.2 + rnd.nextDouble() * 2.5), len, 0.5 + rnd.nextDouble() * 0.5};
            }
        }
        // the South Pole-Aitken basin: a vast, slightly darker and redder depression on the far side
        Spot spa = new Spot(-169, -53);
        return build(HERO, HERO / 2, true, 0, (lon, lat, x, y, z, o) -> {
            double f = n.fbm(x * 4, y * 4, z * 4, 6);
            double hf2 = n2.fbm(x * 22, y * 22, z * 22, 3);
            // highlands: bright anorthosite with crater-scale mottling
            double hl = 0.62 + 0.05 * f + 0.035 * hf2;
            o.set(hl, hl * 0.985, hl * 0.965);
            double spaD = spa.dist(x, y, z);
            o.mul(1 - 0.10 * (1 - ss(20, 45, spaD)));
            // maria: noise-bounded union of basins, soft edges, flooded interiors with flow-front variations
            // the basins' outlines: a strong low-frequency domain warp (lobes, bays) plus finer breakup
            double wx = x + 0.11 * n3.fbm(x * 3, y * 3, z * 3, 4) + 0.035 * n2.fbm(x * 12, y * 12, z * 12, 3);
            double wy = y + 0.11 * n3.fbm(x * 3 + 5, y * 3, z * 3, 4) + 0.035 * n2.fbm(x * 12 + 5, y * 12, z * 12, 3);
            double wz = z + 0.11 * n3.fbm(x * 3 + 9, y * 3, z * 3, 4) + 0.035 * n2.fbm(x * 12 + 9, y * 12, z * 12, 3);
            double mEdge = 0.3 * n2.fbm(x * 8 + 2, y * 8, z * 8, 4);
            double M = 0, mr = 0, mg = 0, mb = 0, ws = 1e-9;
            for (Blob b : maria) {
                double d = b.d(wx, wy, wz) * 0.85 + mEdge;
                if (d > 1.8) continue;
                double m = b.k * (1 - ss(0.4, 1.45, d));
                if (m <= 0) continue;
                M = Math.max(M, m) + 0.25 * Math.min(M, m);
                double wgt = m * m + 1e-6;
                mr += wgt * b.tint[0]; mg += wgt * b.tint[1]; mb += wgt * b.tint[2]; ws += wgt;
            }
            M = Math.min(1, M) * (0.85 + 0.3 * ss(-0.3, 0.3, n4.fbm(x * 9 + 3, y * 9, z * 9, 3)));
            double m = ss(0.12, 0.85, M);
            if (m > 0) {
                double flow = 1 + 0.08 * n4.fbm(x * 7, y * 7, z * 7, 4) + 0.04 * hf2;
                // lighter wrinkle-ridge rims and darker pyroclastic patches inside the maria
                double ridge = Math.pow(n4.ridge(x * 14, y * 14, z * 14, 2), 8);
                double tr = mr / ws, tg = mg / ws, tb = mb / ws, ta = (tr + tg + tb) / 3;
                o.mix((ta + 0.55 * (tr - ta)) * flow, (ta + 0.55 * (tg - ta)) * flow, (ta + 0.55 * (tb - ta)) * flow, m);
                o.mul(1 + 0.05 * ridge * m);
            }
            // fringe: highlands next to the maria are slightly darker (mixing, thin basalt)
            o.mul(1 - 0.07 * ss(0.0, 0.6, M) * (1 - m) - 0.04 * ss(0.4, 1.1, M) * (1 - m));
            // relief: saturated cratering on the highlands, sparse on the maria
            double[] fr = {0};
            double damp = 1 - 0.8 * m;
            double h = craters(x, y, z, 5, 1601, 0.45 * damp, 0.19, null) + craters(x, y, z, 11, 1602, 0.5 * damp + 0.03, 0.18, fr)
                    + craters(x, y, z, 24, 1603, 0.5 * damp + 0.06, 0.16, fr) + craters(x, y, z, 52, 1604, 0.5 * damp + 0.1, 0.15, fr)
                    + craters(x, y, z, 110, 1605, 0.45 * damp + 0.15, 0.13, null);
            h += 0.004 * f - 0.007 * m - 0.02 * (1 - ss(20, 45, spaD));
            o.mul(1 + 0.12 * Math.min(1, fr[0]) * (1 - m * 0.4));
            o.mul(1 - 0.06 * ss(0.0, 0.6, n3.fbm(x * 40, y * 40, z * 40, 2)) * (1 - m));
            // named craters
            for (int i = 0; i < ns.length; i++) {
                double[] c = named[i];
                if (ns[i].dot(x, y, z) < 0.9) continue;
                double dd = ns[i].dist(x, y, z), d = dd / c[2];
                if (d > 2.6) continue;
                h += Math.toRadians(c[2]) * craterProfile(d, c[2] > 1.0) * 0.35 * c[3];
                if (c[4] == 1) o.mix(0.27, 0.27, 0.265, (1 - ss(0.72, 0.95, d)) * 0.95);
                if (c[4] == 2) {
                    // fresh ejecta blanket (bright, fading outward) and a darker impact-melt collar for the big ones
                    o.mix(0.86, 0.85, 0.83, (1 - ss(0.75, 2.6, d)) * 0.75);
                    if (c[2] > 1) o.mul(1 - 0.12 * gauss(d, 1.3, 0.2));
                }
            }
            // ray systems: chains of secondary craters radiating from young impacts
            double ray = 0;
            for (int c = 0; c < nr; c++) {
                Spot s = ns[c];
                double dd = s.dist(x, y, z);
                if (dd > reach[c] || dd < named[c][2] * 1.4) continue;
                double th = Math.atan2(s.Y(x, y, z), s.X(x, y, z));
                double rr = 0;
                for (double[] r : rays[c]) {
                    if (dd > r[2]) continue;
                    double dth = Math.abs(Math.IEEEremainder(th - r[0], 2 * Math.PI));
                    double w = r[1] * (1 + 2.5 / (1 + dd * 0.4));          // rays narrow (in bearing) as they run out
                    if (dth > w * 2.5) continue;
                    double g = Math.exp(-(dth / w) * (dth / w)) * Math.pow(1 - dd / r[2], 0.8) * r[3];
                    rr = Math.max(rr, g);
                }
                // break each ray into clumps of secondaries
                double clump = ss(-0.2, 0.35, n4.fbm(x * 30 + c, y * 30, z * 30, 3));
                double near = ss(named[c][2] * 1.4, named[c][2] * 3, dd);
                ray = Math.max(ray, rr * clump * near * rayK[c] / 0.55);
            }
            o.mix(0.84, 0.83, 0.80, Math.min(1, ray) * 0.65);
            o.h = h;
        });
    }

    // =====================================================================================================
    // EARTH
    // =====================================================================================================
    static final double[][] LAND = {
            // North America
            {-168, 66, -162, 70, -156, 71.3, -141, 69.6, -128, 70, -115, 68.5, -95, 69, -85, 69.5, -82, 66, -88, 64, -93, 61, -94, 58.8, -90, 57,
                    -82, 55, -79, 52, -77, 56, -78, 60, -73, 62, -69, 60, -64, 60, -61, 56, -56, 52, -60, 50, -65, 49, -64, 47, -61, 45.5, -66, 44,
                    -70, 43.5, -70.5, 41.8, -74, 40.5, -76, 38, -75.5, 35.5, -78, 33.8, -81, 31.5, -80.5, 28, -80, 25.3, -81.5, 25.5, -82.7, 28,
                    -84, 30, -88, 30.3, -90, 29.2, -94, 29.6, -97.3, 27.5, -97.5, 24, -97.6, 21, -96, 19, -94.5, 18.2, -91, 18.8, -90.5, 21,
                    -87, 21.5, -87.5, 18, -88.5, 16, -84, 15.8, -83.3, 12, -83.8, 10.8, -82, 9, -79.5, 9.5, -77.5, 8.5, -77.3, 8.0,
                    -79.8, 7.5, -83, 8.2, -85.7, 10, -87.5, 13, -91.5, 14, -94.5, 16, -97, 15.8, -101, 17.2, -105.5, 20, -105.6, 22.5,
                    -109.5, 25.5, -112, 29, -114.7, 31.5, -112.7, 27.5, -109.9, 23, -112, 24.5, -114.2, 28, -116.5, 31.5, -117.3, 33,
                    -120.5, 34.5, -122.5, 37.5, -124, 40.5, -124.3, 43, -124, 46.5, -124.7, 48.4, -123, 49, -127, 50.5, -130, 54, -133, 57,
                    -137, 58.5, -141, 60, -146, 60.7, -151, 59.5, -154, 57.5, -158, 56.8, -162, 55.5, -157.5, 58.5, -162, 58.8, -164.8, 60.5,
                    -165.2, 62.5, -164.5, 63.2, -161, 64.5, -166, 64.6},
            // Arctic islands
            {-80, 73.5, -72, 71.5, -67, 69.5, -62, 67, -64.5, 65, -68, 63, -65, 62, -72, 62.5, -78, 64.5, -74, 65.5, -77, 68.5, -84, 70, -89, 72.5},
            {-118, 73, -104, 73.5, -101, 70, -110, 68.5, -118, 69.5},
            {-92, 76.5, -78, 76.5, -72, 79, -62, 82, -70, 83, -88, 81.5, -95, 79},
            {-125, 71.5, -116, 72, -117, 74.3, -124, 74.2},
            {-96, 74.5, -80, 74.3, -81, 76.4, -92, 77},
            {-112, 75, -100, 75.5, -105, 77.5, -116, 77},
            // Greenland
            {-73, 78, -67, 76, -58, 75.5, -55, 73, -53, 70, -51, 68, -52.5, 65, -50, 62, -48, 61, -44, 59.8, -42.5, 60.8, -41, 63, -38, 65.5,
                    -32, 68, -25, 69.5, -22, 71, -21.5, 73.5, -18.5, 76, -19, 79, -15, 81.5, -22, 82.5, -32, 83.5, -45, 82.8, -58, 82, -63, 81, -67, 80},
            {-24, 65.5, -22, 66.4, -18.5, 66.2, -15, 66.5, -13.6, 65.2, -15, 64.3, -18.5, 63.4, -22.5, 63.8, -22, 64.5},
            // Caribbean
            {-85, 21.9, -82, 23.1, -80.3, 23.1, -77, 21.7, -74.2, 20.2, -77.7, 19.8, -77.3, 20.7, -79.5, 21.6, -81.8, 22.2},
            {-74.4, 18.4, -72.8, 19.9, -70, 19.7, -68.4, 18.6, -71, 18},
            // South America
            {-77.3, 8.6, -75.5, 10.5, -72, 12, -71.5, 10.8, -68.5, 10.5, -63, 10.7, -61, 10, -59, 8, -57, 6, -53.5, 5.5, -51.5, 4.5, -50, 1.5,
                    -48.5, -1, -44.5, -2.5, -40, -3, -37.2, -4.9, -35.2, -5.5, -35, -9, -37, -11, -38.9, -13.5, -39, -17.5, -40.5, -20.5,
                    -41.8, -22.8, -44.5, -23.3, -48, -25.5, -48.6, -28.5, -51, -31, -53.5, -34, -56.5, -34.8, -57.5, -36.5, -57.5, -38.2,
                    -62, -39, -62.3, -40.8, -65, -41, -64.5, -42.5, -65.5, -45, -67.5, -46.5, -65.8, -48, -69, -51.5, -68.5, -53, -67, -54.8,
                    -70, -55.2, -72.5, -53.8, -74.5, -52, -75.5, -48, -74, -46, -73.5, -42, -73.5, -37, -71.6, -33, -71.4, -30, -70.5, -25,
                    -70.2, -18.5, -75, -15.5, -76.5, -13, -79, -8, -81.2, -6, -80.3, -3.5, -80.5, -1, -80, 1, -78.8, 1.8, -77.5, 4, -77.4, 7},
            // Eurasia
            {-9, 43, -8, 43.7, -1.5, 43.4, -1.2, 46, -2.5, 47.3, -4.7, 48.4, -1.5, 48.7, 1.5, 50.1, 3, 51.2, 4.5, 52.5, 5, 53.4, 8.5, 53.6,
                    8.8, 55.5, 8.2, 57, 10.5, 57.7, 10.5, 56, 12.5, 55.5, 11, 54, 14, 54, 18, 54.8, 21, 55, 21, 56.8, 23.5, 57.5, 24, 59,
                    28, 59.6, 30, 60, 32, 62, 36, 64.5, 40, 64.5, 44, 66, 44, 68, 46, 68, 53, 68.5, 55, 68.3, 60, 69, 64, 69.3, 68, 68.5,
                    66, 70, 67, 71.8, 69, 73, 72, 72.8, 72.5, 71, 73.5, 68.5, 75, 72, 80, 72.5, 83, 71, 80.5, 73.5, 86, 74, 87, 75.2,
                    95, 76, 100, 76.5, 104, 77.7, 107, 77, 112, 76, 113.5, 73.5, 120, 73, 126, 73.5, 129, 71, 131, 70.8, 139, 71.5,
                    146, 72.3, 152, 70.8, 160, 69.8, 167, 69.6, 171, 70, 176, 69.8, 180, 69, 186, 67, 190, 66, 187.5, 64.5, 183, 64.5,
                    178, 64.6, 177, 62.5, 173, 61.6, 170, 60, 164, 59.8, 163, 58, 162, 56, 156, 51, 156.5, 57, 158, 58, 160, 61, 155, 60,
                    151, 59.2, 146, 59.3, 142, 59, 137, 54, 140, 53, 141, 48.5, 138, 46, 135, 43.5, 132, 43, 130, 42.5, 129.5, 40.8,
                    128, 39.2, 129.4, 37, 129.3, 35.3, 127, 34.7, 126.3, 34.5, 126.5, 37.8, 125, 38.2, 124.7, 39.8, 122, 40.8, 121.5, 39,
                    118, 39.2, 119, 37.3, 120.5, 37.5, 122.5, 37, 120, 35.5, 119.5, 34.5, 121, 32, 122, 30, 121.5, 28, 120, 26, 119, 25,
                    116.5, 22.9, 114, 22.3, 111, 21.4, 109.5, 21.5, 107.5, 21.5, 106, 20, 105.8, 18.5, 107, 16.5, 108.8, 15.2, 109.3, 12,
                    107, 10.5, 105, 8.6, 104.8, 10.2, 103, 11, 102, 12.2, 100.9, 13.4, 100, 12.5, 99.2, 10.2, 99.8, 9, 100.4, 7.2, 101, 6.8,
                    102.1, 6.2, 103.4, 4.3, 103.5, 2.5, 104.2, 1.4, 103.5, 1.3, 101.3, 2.8, 100.4, 4.5, 100.3, 6, 99.5, 7, 98.3, 8.2,
                    98.5, 10, 98.6, 12, 98, 14.2, 97.7, 16, 96.5, 16.7, 95.3, 15.8, 94.3, 16.2, 94.5, 18.5, 93.5, 19.8, 92.3, 20.7,
                    91.5, 22.5, 90, 22, 88.5, 21.6, 87, 21.5, 86.5, 20, 85, 19.3, 82.5, 17, 80.3, 15.5, 80, 13, 79.8, 10.5, 78.2, 8.9,
                    77.5, 8, 76.5, 8.9, 75.6, 11.5, 74.6, 14, 73.5, 16.5, 72.8, 19, 72.7, 21, 72.4, 22.2, 70.5, 21, 69, 22.3, 70, 22.8,
                    68.5, 23.5, 67.4, 24, 66.5, 25.4, 62, 25.2, 57.3, 25.8, 56.5, 27, 54.5, 26.7, 51.5, 27.9, 50, 30, 48.5, 29.9, 48, 29.5,
                    49.5, 26.8, 50.8, 24.8, 51.5, 24.2, 54, 24.2, 56.3, 26.3, 56.3, 24.8, 57, 23.8, 58.8, 23.5, 59.8, 22.4, 58.5, 20.5,
                    57.8, 19, 55, 17, 52.2, 15.7, 49, 14, 45, 12.8, 43.5, 12.7, 42.7, 15.5, 42.2, 17.7, 40.8, 19.7, 39, 21.6, 38.4, 24,
                    36.6, 26.2, 35, 28.1, 34.6, 28, 32.6, 29.9, 34, 31.3, 35, 32.8, 35.9, 34.6, 36, 36.6, 34.5, 36.8, 32.5, 36.1,
                    30.5, 36.4, 28.3, 36.8, 27.2, 37.5, 26.5, 39.5, 26.2, 40.2, 26, 40.8, 24, 40.8, 23.5, 40.2, 22.6, 39.5, 23.3, 38.2,
                    22.8, 36.5, 21.7, 36.8, 21.2, 37.9, 21, 38.8, 20.2, 39.5, 19.4, 40.5, 19.5, 41.8, 18.5, 42.5, 16, 43.5, 15, 44.5,
                    13.7, 45.1, 13.5, 45.7, 12.3, 45.3, 12.4, 44.3, 13.6, 43.5, 14.5, 42.2, 16, 41.9, 16.2, 41.3, 17.4, 40.6, 18.5, 40.1,
                    17, 40.4, 16.5, 39.6, 17.1, 38.9, 16, 37.9, 15.6, 38.3, 15.8, 39.5, 15, 40.2, 14, 40.8, 12.4, 41.7, 11.1, 42.4, 10.5, 43,
                    10.2, 43.9, 8.8, 44.4, 7.5, 43.8, 6, 43.1, 4.6, 43.4, 3.1, 43.1, 3.2, 42, 0.9, 41, 0, 39.8, -0.3, 38.4, -1.6, 37.2,
                    -2.2, 36.7, -4.4, 36.7, -5.6, 36, -6.3, 36.8, -7.4, 37.2, -8.9, 37, -8.8, 38.7, -9.5, 38.8, -8.9, 40.5, -8.7, 42, -9.3, 43},
            // Scandinavia & Finland
            {7, 58, 5.5, 59, 5, 61, 5.5, 62.5, 8.5, 63.5, 12, 65.5, 14, 67.5, 16, 69, 19, 70, 23, 70.8, 26, 71, 29, 70.8, 31, 70, 33, 69.5,
                    36, 69, 41, 67.7, 40, 66, 36, 64.5, 34.5, 64.5, 32, 62, 30, 60.3, 28, 60.5, 25, 60.2, 22.5, 60, 21.5, 61, 21.5, 63, 25, 65,
                    24.5, 65.8, 22, 65.6, 21, 64.5, 19, 63.5, 17.5, 62.3, 17.3, 60.6, 19, 59.8, 18, 59, 16.5, 57, 16, 56.2, 14.2, 55.4,
                    12.9, 55.4, 12.6, 56.5, 11.8, 58, 11.2, 59, 10.5, 59.5, 9.5, 59, 8, 58.1},
            // Britain, Ireland
            {-5.7, 50.1, -3, 50.6, 1.3, 51.1, 1.7, 52.6, 0.2, 53.4, -0.5, 54.5, -1.6, 55.6, -2.1, 57, -1.8, 57.6, -3.3, 58.6, -5, 58.6,
                    -5.6, 57.5, -6.2, 56.5, -5.5, 55.4, -4.8, 54.8, -3.4, 54.9, -3.1, 53.9, -3, 53.3, -4.6, 53.2, -4.2, 52.3, -5.3, 51.8, -3.5, 51.4},
            {-10, 51.6, -6.3, 52.2, -6, 53.5, -5.6, 54.5, -7, 55.3, -8.4, 55, -10, 54.2, -9.8, 53.3, -10.4, 52.1},
            {12.4, 38, 15.6, 38.3, 15.1, 36.7}, {8.4, 39, 9.6, 39.1, 9.7, 41, 8.2, 41}, {8.6, 41.4, 9.5, 41.4, 9.4, 43, 8.6, 42.5},
            {23.5, 35.3, 26.3, 35.2, 26, 35.0, 24, 34.9}, {32.3, 34.6, 34.6, 35.6, 33.9, 35.1},
            {52, 71.5, 55, 73.5, 60, 76, 68, 77, 66, 75.5, 58, 73, 55, 70.5}, {11, 78.5, 16, 76.5, 22, 77.5, 27, 79.5, 20, 80.5, 11, 79.8},
            {95, 79, 105, 78, 107, 80, 98, 81.2}, {137, 75, 146, 75.5, 142, 76.3},
            // Japan, Korea-adjacent islands, Taiwan, Hainan, Sri Lanka, Sakhalin
            {130.9, 34, 132.5, 35.4, 135.5, 35.6, 136.8, 37.2, 139, 38.1, 140, 40, 140, 41.4, 141.5, 41.2, 142, 39.5, 141, 38, 141, 36.5,
                    140.8, 35.7, 140, 35, 139, 34.8, 137, 34.5, 135.5, 33.6, 134.8, 34.5, 132.5, 34, 131, 34},
            {129.7, 33.5, 131, 33.8, 131.7, 32, 130.6, 31, 129.8, 32.5}, {132.5, 33, 134.7, 33.8, 134.5, 34.2, 133, 34.2},
            {140, 41.5, 141.7, 42.6, 143.3, 42, 145.5, 43.3, 144.5, 44, 141.8, 45.5, 141.5, 43.3, 140, 42.5},
            {142, 46, 143.5, 46.5, 143, 49.5, 144.5, 49, 142.8, 54.3, 142, 53.5, 141.8, 48},
            {120.1, 23, 121, 21.9, 122, 25, 121.5, 25.3}, {108.6, 19.2, 110, 18.4, 111, 19.7, 110.2, 20.1},
            {79.8, 6.2, 80, 9.8, 81, 8.5, 81.9, 7, 81, 6},
            // SE Asia islands
            {120, 18.5, 122.3, 18.5, 122, 16, 122.5, 14, 124, 13, 121.5, 13.7, 120.6, 14.5, 120, 16},
            {122, 7, 126.5, 7, 126.2, 9.5, 125, 9, 123.5, 8.5}, {122, 11, 124.5, 12.5, 125.5, 11, 123.5, 9.5, 122, 10},
            {109, 1.5, 110, -1, 110.2, -2.8, 113, -3.2, 116, -4, 116.5, -2, 117.6, 1, 119, 1, 118, 4.8, 119.3, 5.4, 117.5, 7, 116, 6, 115, 5,
                    113, 3.2, 111, 1.7, 109.6, 2},
            {95.2, 5.6, 97.5, 5.2, 100.4, 2.2, 104, -1, 106, -3, 105.8, -5.8, 104.5, -5.6, 102, -3.8, 100.3, -0.8, 98.6, 1.7, 96, 4},
            {105.2, -6.8, 106.5, -6, 108.5, -6.3, 111, -6.4, 112.8, -6.9, 114.5, -7.7, 114.4, -8.7, 111, -8.2, 108, -7.8, 105.4, -6.9},
            {116, -8.3, 119, -8.2, 119, -8.9, 116, -8.9}, {119.5, -8.6, 123, -8.3, 124.5, -8.6, 121, -8.9},
            {124, -9.3, 127.2, -8.4, 125, -10.2, 123.5, -10.3},
            {119.4, -5.5, 120.5, -5.6, 120.4, -2.7, 121.3, -4.8, 123.2, -5.3, 122, -3, 121.6, -1, 123.5, -1, 125.2, 1.6, 124, 0.7, 120.2, 0.8,
                    119.8, 0, 118.8, -3},
            {127.5, 1.5, 128.5, 2.2, 128, 0, 128.8, -0.5, 127.8, -0.8},
            {131, -1.3, 134, -0.9, 135, -3.3, 138, -1.6, 141, -2.6, 145, -4.3, 146.5, -6.5, 147.8, -6.3, 148, -8, 150.5, -10.3, 147, -10.3,
                    144, -7.8, 141, -9.2, 139.1, -8.1, 138, -8.4, 137.6, -5.6, 134.3, -4.1, 133.3, -4, 132, -2.8},
            // Africa
            {-17.1, 21, -16.3, 23.5, -14.8, 25.5, -13, 27.5, -10, 29.5, -9.7, 31, -8.5, 33.3, -6.8, 34.2, -5.9, 35.8, -2, 35.1, 0, 35.8, 3, 36.8,
                    8.6, 36.9, 10.2, 37.3, 11, 36.8, 10.3, 35.5, 11, 35.2, 10, 34.2, 11.2, 33.2, 13.2, 32.9, 15.3, 32.2, 17.5, 31, 19, 30.3,
                    20, 30.9, 20, 32.3, 22, 32.9, 25, 32, 29, 30.9, 31, 31.6, 32.3, 31.2, 32.6, 29.9, 33.6, 27.5, 35, 24.2, 36.9, 22,
                    37.4, 18.5, 38.6, 17.5, 39.6, 15.5, 41.5, 13.5, 43.3, 12.4, 43.5, 11.6, 45, 10.4, 48, 11.2, 51.2, 11.9, 51.1, 10.5,
                    50.5, 9, 48.8, 5.5, 46, 1.8, 43.5, -0.5, 42, -1, 40.2, -2.7, 39.2, -4.7, 38.8, -6.5, 39.5, -8, 40.2, -10.5, 40.5, -14.5,
                    39.5, -16.6, 37.5, -17.8, 35.5, -21, 35.4, -24, 33, -25.6, 32.8, -28, 31.3, -29.5, 30, -31.2, 27.5, -33.3, 25.5, -34,
                    22, -34.2, 20, -34.8, 18.5, -34.2, 18.3, -32.6, 17.2, -30, 15.2, -27, 14.5, -22.8, 13.4, -20.5, 11.8, -17.2, 12.4, -13.5,
                    13.7, -11, 13.2, -8.8, 12.3, -6, 11.8, -4.6, 9.3, -1, 9.5, 1, 9.8, 3, 9.4, 3.9, 8.5, 4.5, 6.8, 4.4, 5.5, 4.9, 4.5, 6.3,
                    2.5, 6.3, 1, 5.9, -2, 4.8, -4, 5.2, -7.5, 4.4, -9.4, 5.5, -11.5, 6.9, -13.2, 8.7, -15, 10.9, -16.7, 12.4, -17.2, 14.7,
                    -16.4, 16.5, -16.1, 18.5, -16.5, 19.8},
            {49.3, -12, 50.4, -15.5, 49.5, -17.5, 48.5, -20.5, 47.4, -24.8, 45.2, -25.5, 43.7, -23.5, 43.4, -21.4, 44.4, -19.5, 44, -17,
                    46.5, -15.7, 48, -13.8},
            // Australia, Tasmania, New Zealand
            {113.5, -22, 114, -26, 115, -30, 115.6, -33.5, 115, -34.3, 118, -35, 121.5, -33.9, 124, -33, 126, -32.3, 129, -31.6, 131.5, -31.5,
                    134, -32.8, 135.7, -34.8, 137.5, -33.5, 138, -35.6, 139.5, -36.5, 140.5, -38, 143.5, -38.8, 146.3, -39, 148, -37.8,
                    150, -37.4, 150.2, -35.5, 151.3, -33.5, 152.5, -32.2, 153.1, -30.5, 153.5, -28, 153, -25.5, 151, -23.5, 149.5, -22.3,
                    148.5, -20.2, 146.3, -19, 145.4, -16.5, 145.3, -14.8, 143.6, -14, 143, -11, 142.5, -10.7, 141.6, -13, 141.5, -15.5,
                    140.8, -17.4, 139.3, -17.4, 137.5, -16, 135.8, -15, 136.7, -12.2, 135, -12.1, 132.6, -11.5, 131.2, -12.2, 129.5, -14.8,
                    128.2, -14.8, 126.2, -14, 125, -15.5, 123.5, -17, 122.2, -18, 121, -19.6, 118.8, -20.3, 116.7, -20.6, 114.6, -21.8},
            {144.6, -40.7, 148.3, -40.9, 148, -43.2, 146.8, -43.6, 145.2, -42.2},
            {172.7, -34.4, 174.5, -36, 175.8, -36.8, 178.5, -37.7, 177.8, -39, 176.9, -39.6, 175.3, -41.6, 174.6, -41.2, 174.6, -39.8,
                    173.8, -39.2, 174.6, -37.3},
            {172.6, -40.5, 174.3, -41.5, 173.5, -42.8, 172.8, -43.9, 171.2, -44.5, 170.6, -45.9, 168.6, -46.6, 166.5, -46, 167, -45,
                    168.3, -44, 170.6, -42.9, 172, -41.2},
            // Antarctica
            {-180, -78, -160, -78.5, -150, -77, -140, -75, -120, -74, -100, -73.5, -80, -73, -75, -71, -68, -67, -63, -64.5, -57, -63.3,
                    -58, -64.5, -62, -66.5, -64, -69, -61, -72, -60, -75, -50, -77.8, -40, -78, -35, -77, -28, -76, -20, -73, -12, -71.5,
                    0, -70, 15, -70, 30, -69.5, 40, -68.5, 50, -67, 60, -67.5, 70, -68, 72, -70, 78, -68.5, 90, -66.5, 100, -66, 110, -66,
                    120, -66.8, 135, -66, 145, -67.5, 160, -70.5, 165, -72, 170, -74, 165, -77.5, 170, -78, 180, -78, 180, -90, -180, -90}};

    static final double[][] WATER = {
            {27.5, 42, 28.5, 43.5, 29.6, 45.2, 30.7, 46.5, 32, 46.2, 33.5, 45.9, 32.5, 45.4, 33.6, 44.4, 35.5, 45, 36.5, 45.2, 37.5, 44.7,
                    38.5, 44.3, 40, 43.5, 41.6, 42, 41, 41, 38, 40.9, 35.5, 41.7, 33, 42, 31, 41.2, 29, 41.2, 28, 41.6},
            {49.5, 46.5, 51.5, 47, 53, 46.7, 53.2, 45.3, 51, 44.5, 51.3, 43, 52.7, 41.8, 53, 40, 53.9, 37.3, 51, 36.7, 49, 37.5, 49, 38.5,
                    49.5, 40.2, 48.5, 41.8, 47.5, 43, 47.2, 44.5, 48, 46},
            {-87, 41.5, -86.5, 44, -85.5, 45.8, -87.5, 45.8, -86.2, 43.5, -87.6, 42.2},                       // Lake Michigan
            {-92, 46.7, -89, 48, -85, 47, -84.7, 46.4, -88, 46.9}, {-83.5, 46, -80, 45.5, -82.5, 43.2, -84, 44.5}, // Superior, Huron
            {32, -1, 34, -1, 34, -2.5, 33, -3, 31.8, -2}};                                                   // Victoria

    /** Earth land mask in lon/lat space, rasterised once. Values 0..1. */
    private static float[] landMask(int W, int H, boolean blur) {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(Color.BLACK); g.fillRect(0, 0, W, H);
        for (int pass = 0; pass < 2; pass++) {
            g.setColor(pass == 0 ? Color.WHITE : Color.BLACK);
            for (double[] poly : pass == 0 ? LAND : WATER) {
                for (int off = -360; off <= 360; off += 360) {
                    Path2D.Double p = new Path2D.Double();
                    for (int i = 0; i < poly.length; i += 2) {
                        double px = (poly[i] + off + 180) / 360.0 * W, py = (90 - poly[i + 1]) / 180.0 * H;
                        if (i == 0) p.moveTo(px, py); else p.lineTo(px, py);
                    }
                    p.closePath();
                    g.fill(p);
                }
            }
        }
        g.dispose();
        byte[] d = ((DataBufferByte) img.getRaster().getDataBuffer()).getData();
        float[] m = new float[W * H];
        for (int i = 0; i < m.length; i++) m[i] = (d[i] & 255) / 255f;
        if (blur) for (int k = 0; k < 2; k++) m = boxBlur(m, W, H, 2);
        return m;
    }

    private static float[] boxBlur(float[] s, int w, int h, int r) {
        float[] t = new float[w * h], d = new float[w * h];
        for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) {
            float a = 0;
            for (int k = -r; k <= r; k++) a += s[j * w + ((i + k + w) % w)];
            t[j * w + i] = a / (2 * r + 1);
        }
        for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) {
            float a = 0;
            for (int k = -r; k <= r; k++) a += t[Math.max(0, Math.min(h - 1, j + k)) * w + i];
            d[j * w + i] = a / (2 * r + 1);
        }
        return d;
    }

    private static double sampleMask(float[] m, int W, int H, double lon, double lat) {
        double fx = (lon + 180) / 360.0 * W - 0.5, fy = (90 - lat) / 180.0 * H - 0.5;
        int x0 = (int) Math.floor(fx), y0 = (int) Math.floor(fy);
        double tx = fx - x0, ty = fy - y0;
        int x1 = x0 + 1, y1 = y0 + 1;
        x0 = ((x0 % W) + W) % W; x1 = ((x1 % W) + W) % W;
        y0 = Math.max(0, Math.min(H - 1, y0)); y1 = Math.max(0, Math.min(H - 1, y1));
        return lerp(lerp(m[y0 * W + x0], m[y0 * W + x1], tx), lerp(m[y1 * W + x0], m[y1 * W + x1], tx), ty);
    }

    static Tex earth() {
        final int MW = 2048, MH = 1024;
        float[] mask = landMask(MW, MH, true);
        float[] shelf = mask;
        for (int k = 0; k < 3; k++) shelf = boxBlur(shelf, MW, MH, 6);
        final float[] shelfF = shelf;
        Noise n = new Noise(171), n2 = new Noise(172), n3 = new Noise(173), n4 = new Noise(174), n5 = new Noise(175);
        // aridity blobs {lon, lat, a, b, w}
        double[][] arid = {{47, 22, 10, 7, 1}, {57, 30, 13, 7, .6},
                {85, 40, 10, 4, .9}, {105, 42, 12, 4, .8}, {65, 45, 15, 5, .45}, {128, -25, 14, 7, 1}, {135, -28, 10, 6, .9},
                {18, -24, 7, 7, .7}, {-70, -24, 2.5, 8, .9}, {-68, -45, 4, 6, .6}, {-113, 35, 7, 6, .7}, {-104, 40, 6, 7, .35},
                {-105, 28, 5, 5, .6}, {45, 8, 6, 5, .6}};
        double[][] lush = {{-62, -5, 16, 10, 1}, {20, 0, 11, 6, 1}, {103, 12, 10, 9, .8}, {115, -2, 15, 6, 1}, {-85, 12, 7, 6, .7},
                {80, 22, 8, 8, .4}, {-82, 37, 9, 7, .55}, {10, 50, 14, 6, .45}, {112, 28, 8, 6, .6}, {145, -6, 6, 4, .9}, {-48, -20, 8, 8, .5},
                {-5, 7, 8, 3, .6}, {148, -30, 3, 6, .4}};
        // population {lon, lat, a, b, w}
        double[][] pop = {{10, 49, 14, 7, 1}, {-2, 53, 3, 3, 1}, {12, 43, 3, 4, .8}, {37, 55, 10, 4, .6}, {33, 39, 7, 3, .6}, {31.2, 27, 1, 5, .9},
                {31, 30.8, 2, 1.2, 1}, {45, 32, 8, 5, .5}, {50, 26, 5, 3, .6}, {78, 23, 9, 9, .9}, {90, 24, 3, 2, 1}, {115, 32, 8, 9, 1},
                {116, 39, 4, 3, 1}, {127.5, 36.5, 1.5, 2, 1}, {137, 36, 4, 3, 1}, {105, 15, 6, 6, .5}, {110, -7, 4, 1, .9}, {121, 14, 1.5, 2, .6},
                {-80, 38, 8, 6, 1}, {-88, 41, 6, 4, .8}, {-97, 31, 4, 3, .7}, {-81.5, 28, 1.5, 2.5, .8}, {-119, 35, 3, 4, .9}, {-122, 47, 1.5, 1.5, .6},
                {-100, 20, 4, 3, .8}, {-46, -22, 5, 4, .9}, {-38, -8, 2, 5, .6}, {-59, -34.5, 2, 2, .8}, {-72, 7, 4, 4, .5}, {6, 7, 4, 3, .6},
                {28, -26, 3, 3, .7}, {149, -34, 3, 3, .7}, {116, -32, 1, 1, .5}, {37.6, 55.7, 2, 1.5, 1}, {75, 55, 15, 1.5, .35},
                {-75, 44, 4, 2, .7}, {-90, 15, 3, 2, .4}, {3, 37, 6, 2, .5}, {-7, 33, 3, 2, .5}, {67, 25, 3, 2, .6}, {72, 33, 3, 3, .7}};
        Random rnd = new Random(176);
        // extratropical cyclones along both storm tracks: {lon, lat, radius, front length, age}; the southern track is
        // busier (the Southern Ocean is almost never clear)
        int nN = 9, nS = 11;
        double[][] cy = new double[nN + nS][];
        for (int i = 0; i < cy.length; i++) {
            boolean north = i < nN;
            int k = north ? i : i - nN, cnt = north ? nN : nS;
            double lon = -180 + (k + 0.15 + 0.7 * rnd.nextDouble()) * 360.0 / cnt;
            double lat = (north ? 1 : -1) * (43 + rnd.nextDouble() * 17);
            cy[i] = new double[]{lon, lat, 5.5 + rnd.nextDouble() * 4.5, 13 + rnd.nextDouble() * 14, rnd.nextDouble(),
                    0.6 + 0.7 * rnd.nextDouble(), 0.1 + 0.4 * rnd.nextDouble()};
        }
        Vortex[] swirl = new Vortex[cy.length];
        for (int i = 0; i < cy.length; i++)
            swirl[i] = new Vortex(cy[i][0], cy[i][1], cy[i][2] * 1.3, cy[i][2], Math.signum(cy[i][1]) * (0.9 + 0.9 * cy[i][4]));
        // tropical cyclones {lon, lat, radius}: a West Pacific typhoon, an Atlantic hurricane, a south Indian Ocean cyclone
        double[][] tc = {{134, 19, 6.5}, {-63, 22, 5.4}, {66, -15, 4.8}};
        // marine stratocumulus decks off the subtropical west coasts {lon, lat, a, b}
        double[][] sc = {{-126, 26, 13, 6}, {-120, 31, 7, 4}, {-84, -16, 7, 11}, {-92, -22, 10, 5}, {4, -17, 7, 9}, {-2, -22, 9, 4}, {-24, 24, 8, 4}, {104, -27, 9, 4}};
        return build(HERO, HERO / 2, false, EARTH, (lon, lat, x, y, z, o) -> {
            // coastline: sample the polygon mask through a small noise warp, then sharpen
            double wl = 1.3 * n.fbm(x * 9, y * 9, z * 9, 4), wt = 1.3 * n.fbm(x * 9 + 31, y * 9, z * 9, 4);
            double mraw = sampleMask(mask, MW, MH, lon + wl / Math.max(0.2, Math.cos(Math.toRadians(lat))), lat + wt);
            double land = ss(0.42, 0.58, mraw + 0.12 * n2.fbm(x * 30, y * 30, z * 30, 3));
            double sh = sampleMask(shelfF, MW, MH, lon, lat);
            // ---- ocean
            double on = n3.fbm(x * 5, y * 5, z * 5, 4);
            double or = 0.015 + 0.01 * on, og = 0.08 + 0.02 * on, ob = 0.25 + 0.03 * on;
            double shallow = ss(0.05, 0.5, sh) * (1 - land);
            or = lerp(or, 0.05, shallow * 0.6); og = lerp(og, 0.22, shallow * 0.6); ob = lerp(ob, 0.40, shallow * 0.6);
            // ---- land
            double A = 0, Lh = 0, P = 0;
            for (double[] d : arid) A = Math.max(A, d[4] * (1 - ss(0.3, 1.3, ell(lon, lat, d[0], d[1], d[2], d[3]) + 0.45 * n4.fbm(x * 5, y * 5, z * 5, 5))));
            // Sahara: a latitude band (Sahel grades south into savanna, Maghreb coast stays greener)
            double sw = 5 * n4.fbm(x * 4 + 3, y * 4, z * 4, 4);
            double north = 30 + 4.5 * ss(-2, 9, lon);
            double sahara = ss(-19, -13, lon) * (1 - ss(37, 44, lon + sw)) * ss(13.5, 19, lat + sw) * (1 - ss(north - 2, north + 1.5, lat + sw * 0.5));
            A = Math.max(A, sahara);
            double sahel = ss(-19, -13, lon) * (1 - ss(38, 45, lon)) * ss(8, 14, lat + sw) * (1 - sahara) * (1 - ss(30, 34, lat));
            for (double[] d : lush) Lh = Math.max(Lh, d[4] * (1 - ss(0.6, 1.2, ell(lon, lat, d[0], d[1], d[2], d[3]) + 0.25 * n4.fbm(x * 6 + 7, y * 6, z * 6, 3))));
            double boreal = ss(47, 53, lat) * ss(68, 62, lat);
            double ln = n4.fbm(x * 14, y * 14, z * 14, 4);
            double lr = 0.24 + 0.03 * ln, lg = 0.30 + 0.03 * ln, lb = 0.14;                 // temperate olive-green
            double t = Lh;                                                                   // tropical forest
            lr = lerp(lr, 0.12, t); lg = lerp(lg, 0.27, t); lb = lerp(lb, 0.08, t);
            lr = lerp(lr, 0.13, boreal * 0.8); lg = lerp(lg, 0.21, boreal * 0.8); lb = lerp(lb, 0.12, boreal * 0.8);
            double semi = ss(0.15, 0.5, A);
            lr = lerp(lr, 0.55, semi * 0.6); lg = lerp(lg, 0.48, semi * 0.6); lb = lerp(lb, 0.32, semi * 0.6);
            lr = lerp(lr, 0.50, sahel * 0.75); lg = lerp(lg, 0.46, sahel * 0.75); lb = lerp(lb, 0.27, sahel * 0.75);
            double desert = ss(0.35, 0.9, A) * (0.85 + 0.15 * ss(-0.2, 0.2, n5.fbm(x * 20, y * 20, z * 20, 3)));
            double red = ss(0.3, 0.7, 1 - ell(lon, lat, 130, -24, 16, 9)) + 0.4 * ss(0.3, 0.8, 1 - ell(lon, lat, 47, 22, 10, 7));
            double dr = 0.84 + 0.05 * ln, dg = 0.70 - 0.08 * red + 0.04 * ln, db = 0.48 - 0.12 * red;
            // varied desert: ochre/red regs, dark rocky massifs, pale dune seas
            double och = ss(-0.05, 0.3, n3.fbm(x * 3.5 + 11, y * 3.5, z * 3.5, 4));
            dr = lerp(dr, 0.78, och * 0.7); dg = lerp(dg, 0.52, och * 0.7); db = lerp(db, 0.32, och * 0.7);
            double rock = ss(0.12, 0.32, n5.fbm(x * 6 + 5, y * 6, z * 6, 4));
            dr = lerp(dr, 0.53, rock * 0.7); dg = lerp(dg, 0.40, rock * 0.7); db = lerp(db, 0.29, rock * 0.7);
            double erg = ss(-0.1, -0.3, n5.fbm(x * 5 + 2, y * 5, z * 5, 3)) * (0.8 + 0.2 * Math.sin((x * 0.6 + z) * 300));
            dr = lerp(dr, 0.93, erg * 0.6); dg = lerp(dg, 0.82, erg * 0.6); db = lerp(db, 0.60, erg * 0.6);
            dr *= 0.93 + 0.1 * n2.fbm(x * 40, y * 40, z * 40, 2); dg *= 0.93 + 0.1 * n2.fbm(x * 40, y * 40, z * 40, 2);
            lr = lerp(lr, dr, desert); lg = lerp(lg, dg, desert); lb = lerp(lb, db, desert);
            double tundra = ss(62, 70, lat);
            lr = lerp(lr, 0.42, tundra * 0.7); lg = lerp(lg, 0.40, tundra * 0.7); lb = lerp(lb, 0.32, tundra * 0.7);
            // mountains: Himalaya / Tibet / Andes / Rockies, with snow
            double mt = Math.max(1 - ss(0.6, 1.1, ell(lon, lat, 88, 33, 14, 5)), Math.max(0.8 * (1 - ss(0.6, 1.1, ell(lon, lat, -112, 44, 5, 10))),
                    Math.max(0.6 * (1 - ss(0.6, 1.1, ell(lon, lat, 10, 46.3, 4, 1.2))), 0.9 * (1 - ss(0.5, 1.1, ell(lon, lat, -69 - 3 * Math.sin(Math.toRadians(lat * 3)), lat < -50 ? -100 : -20, 2.2, 32))))));
            double rg = n5.ridge(x * 9, y * 9, z * 9, 3);
            lr = lerp(lr, 0.45, mt * 0.5); lg = lerp(lg, 0.40, mt * 0.5); lb = lerp(lb, 0.34, mt * 0.5);
            double snow = mt * ss(0.5, 0.75, rg) * ss(0.2, 0.5, mt) * 0.6;
            lr = lerp(lr, 0.9, snow); lg = lerp(lg, 0.9, snow); lb = lerp(lb, 0.92, snow);
            // ice sheets: Greenland, Antarctica, high Arctic
            double ice = Math.max(ss(-58, -63, lat), (1 - ss(0.7, 1.0, ell(lon, lat, -41, 74, 13, 9.5))) * ss(60, 63, lat));
            ice = Math.max(ice, ss(77, 80, lat) * 0.85);
            double iv = 0.9 + 0.05 * ln;
            lr = lerp(lr, iv * 0.95, ice); lg = lerp(lg, iv * 0.97, ice); lb = lerp(lb, iv, ice);
            o.set(lerp(or, lr, land), lerp(og, lg, land), lerp(ob, lb, land));
            // sea ice
            double seaIce = (ss(72, 80, lat + 4 * n3.fbm(x * 8, y * 8, z * 8, 3)) + ss(-64, -70, lat + 3 * n3.fbm(x * 8 + 3, y * 8, z * 8, 3))) * (1 - land);
            o.mix(0.86, 0.9, 0.94, Math.min(1, seaIce) * 0.85);
            o.ocean = (1 - land) * (1 - Math.min(1, seaIce));
            // ---- clouds: synoptic weather built from its parts (storm-track cyclones with comma heads, dry slots
            // and trailing cold fronts, cellular cumulus behind them, the ITCZ's convective clusters, tropical
            // cyclones, subtropical stratocumulus decks and trade cumulus, jet-stream cirrus), each with soft
            // fractal edges. cloud = opacity, ctop = optical thickness (brightness, shadow and relief in the shader)
            double al = Math.abs(lat);
            double ocean = 1 - land;
            // the background cloud field is advected round every low: sample it through the cyclones' swirl
            double[] p = {x, y, z};
            for (Vortex v : swirl) v.warp(p);
            double tq = n2.fbm(x * 2, y * 2, z * 2, 3);
            double qx = p[0] + 0.05 * tq, qy = p[1], qz = p[2] - 0.05 * tq;
            // fractal texture shared by every cloud type: breaks each edge into lumps and wisps
            double fr = n5.fbm(qx * 14, qy * 16, qz * 14, 5);
            double frHi = n3.fbm(x * 48, y * 52, z * 48, 3);
            double lump = 0.62 + 0.55 * fr + 0.18 * frHi;
            double clear = 1, thick = 0, wsum = 1e-6;
            // background synoptic cloudiness, climatology-weighted and stretched east-west by the westerlies
            double bgN = n5.fbm(qx * 3.2, qy * 6.0, qz * 3.2, 6);
            double clim = 0.42 + 0.22 * gauss(al, 55, 11) + 0.06 * gauss(lat, 6, 6) - 0.24 * gauss(al, 23, 8) - 0.12 * ss(72, 90, al)
                    - 0.14 * desert * land + 0.15 * gauss(lat, -55, 8);
            double bg = ss(0.2, 0.8, clim + 0.8 * bgN) * lump;
            double cOp = ss(0.12, 0.9, bg) * 0.9;
            clear *= 1 - cOp; thick += cOp * 0.45; wsum += cOp;
            // storm-track cyclones (rotation flips with the hemisphere: work in (east, poleward) coordinates)
            for (int ci = 0; ci < cy.length; ci++) {
                double[] c = cy[ci];
                double cl0 = Math.cos(Math.toRadians(c[1]));
                double X = wrap180(lon - c[0]) * cl0, Y = (lat - c[1]) * Math.signum(c[1]);
                double R = c[2], L = c[3];
                if (X < -L * 1.1 - 10 || X > R * 3.4 || Y > R * 3 || Y < -L - 6) continue;
                double r = Math.hypot(X, Y) / R, th = Math.atan2(Y, X);
                double v = 0, tk = 0;
                // comma head: one main spiral band wrapping round the poleward / west side of the low, a dry slot behind
                if (r < 3.2) {
                    double arm = 0.5 + 0.5 * Math.cos(th - 2.4 * Math.log(r + 0.08) - 0.6 + 0.8 * tq);
                    double headSide = 0.5 + 0.5 * Math.cos(th - 2.0);
                    double env = Math.exp(-r * r * 0.45) * (0.3 + 0.7 * Math.pow(arm, 1.4)) * (0.4 + 0.6 * headSide);
                    double dthS = Math.atan2(Math.sin(th + 1.9), Math.cos(th + 1.9));
                    double slot = Math.exp(-dthS * dthS / 0.35) * Math.exp(-(r - 0.95) * (r - 0.95) / 0.35);
                    env *= 1 - 0.9 * slot;
                    env *= 0.35 + 0.65 * ss(0.0, 0.2 + 0.2 * c[4], r);   // older lows wind up around a clearer eye
                    v = Math.max(v, env * 1.9);
                    tk = Math.max(tk, env * 1.1);
                }
                // cold front: starts east of the low, bows out, then trails equatorward and west; broken in places
                double u = -Y / L;
                if (u > -0.1 && u < 1.2) {
                    double xc = R * 0.6 + L * (c[6] * u - c[5] * u * u) + 2.2 * tq;
                    double wd = 2.0 + 2.2 * (1 - Math.min(1, Math.max(0, u)));
                    double d = (X - xc) / wd;
                    double f = d < 0 ? Math.exp(-d * d * 2.0) : Math.exp(-d * d * 0.5);
                    f *= ss(-0.08, 0.12, u) * (1 - ss(0.55, 1.15, u));
                    f *= 0.6 + 0.4 * ss(-0.35, 0.25, n4.n(u * 5.5 + ci * 7.1, d * 0.4, ci * 3.3));
                    v = Math.max(v, f * 1.7);
                    tk = Math.max(tk, f * 0.8);
                    // behind the front: cold air over warm sea breaks into open cellular cumulus
                    double behind = ss(2, 6, xc - X) * (1 - ss(10, 24, xc - X)) * ss(0.0, 0.25, u) * (1 - ss(0.8, 1.2, u)) * ocean;
                    if (behind > 0.01) {
                        double[] wv = new double[3];
                        worley(x * 120, y * 120, z * 120, 31, wv);
                        double cell = 1 - ss(0.04, 0.2, wv[1] - wv[0]);
                        v = Math.max(v, behind * (0.3 + 0.4 * cell) * (0.7 + 0.5 * fr));
                        tk = Math.max(tk, behind * 0.25);
                    }
                }
                // warm front: a broad shield east of and slightly equatorward of the low
                if (X > 0) {
                    double yc = -0.25 * X - 0.25 * R + 1.5 * tq;
                    double wf = Math.exp(-Math.pow((Y - yc) / (R * 0.6), 2)) * ss(0.2 * R, R, X) * (1 - ss(1.6 * R, 3.0 * R, X));
                    v = Math.max(v, wf * 1.1);
                    tk = Math.max(tk, wf * 0.6);
                }
                if (v > 0.002) {
                    double a = ss(0.12, 0.95, v * lump) * 0.97;
                    clear *= 1 - a; thick += a * tk; wsum += a;
                }
            }
            // ITCZ: a wavy line of convective clusters with spreading anvils, plus afternoon convection over tropical land
            double latC = 6 + 3.5 * Math.sin(Math.toRadians(lon) * 2 + 0.5) + 2.5 * n4.fbm(x * 2 + 4, y * 2, z * 2, 2) - 8 * land * gauss(lon, 25, 25);
            double cluster = ss(0.0, 0.4, n.fbm(qx * 6 + 2, qy * 7, qz * 6, 4) + 0.06);
            double itcz = gauss(lat, latC, 4.0) * cluster;
            double anvil = gauss(lat, latC, 6.5) * ss(0.0, 0.5, cluster + 0.15 * fr) * 0.45;
            double popcorn = land * gauss(lat, 0, 14) * ss(0.3, 0.6, n3.fbm(x * 60, y * 60, z * 60, 3) + 0.25 * Lh);
            double conv = Math.max(Math.max(itcz * 1.3, anvil), popcorn * 0.7);
            if (conv > 0.002) {
                double a = ss(0.08, 0.85, conv * lump) * 0.98;
                clear *= 1 - a; thick += a * (0.5 + 0.5 * cluster); wsum += a;
            }
            // trade cumulus: fields of small puffs over the subtropical oceans
            double trade = gauss(al, 17, 9) * ocean * ss(0.3, 0.62, n3.fbm(x * 70, y * 70, z * 70, 2) + 0.35 * fr);
            if (trade > 0.002) {
                double a = trade * 0.55;
                clear *= 1 - a; thick += a * 0.3; wsum += a;
            }
            // tropical cyclones: a dense central overcast with an eye and spiral rain bands
            for (double[] c : tc) {
                double X = wrap180(lon - c[0]) * Math.cos(Math.toRadians(c[1])), Y = (lat - c[1]) * Math.signum(c[1]);
                double r = Math.hypot(X, Y) / c[2];
                if (r > 3.5) continue;
                double th = Math.atan2(Y, X);
                double bands = 0.5 + 0.5 * Math.cos(2 * (th - 2.8 * Math.log(r + 0.05)) + 0.8 * tq);
                double v = 1.5 * (1 - ss(0.35, 0.95, r + 0.25 * fr + 0.1 * frHi)) * (0.85 + 0.25 * fr)
                        + 1.3 * Math.pow(bands, 1.2) * Math.exp(-r * 0.55) * ss(0.3, 0.7, r) * (0.7 + 0.5 * fr);
                v *= 0.35 + 0.65 * ss(0.025, 0.075, r);                   // the eye (a partly clear, shadowed pit)
                double a = ss(0.1, 0.85, v * lump) * 0.98;
                clear *= 1 - a; thick += a * (0.95 - 0.4 * ss(0.6, 2.5, r)); wsum += a;
            }
            // stratocumulus decks: closed cells over cool upwelling water hugging the coast, opening up offshore
            for (double[] d : sc) {
                double e = ell(lon, lat, d[0], d[1], d[2], d[3]) + 0.5 * tq + 0.35 * fr + 0.7 * n4.fbm(x * 5 + d[0], y * 5, z * 5, 3);
                if (e > 1.6) continue;
                double cell = 0.8 + 0.2 * ss(-0.2, 0.3, n3.fbm(x * 45 + d[0], y * 45, z * 45, 3));
                double a = (1 - ss(0.25, 1.35, e)) * cell * ocean * 0.8;
                clear *= 1 - a; thick += a * 0.28; wsum += a;
            }
            // jet-stream cirrus: thin, fibrous, stretched along the flow
            double jet = gauss(al, 38, 9) + 0.5 * gauss(lat, latC + 4, 5);
            double cir = ss(0.1, 0.5, n4.fbm(qx * 6 + 1.5 * tq, qy * 17, qz * 6 - 1.5 * tq, 5) + 0.15 * fr) * jet;
            if (cir > 0.002) {
                double a = Math.min(0.35, cir * 0.4);
                clear *= 1 - a; thick += a * 0.1; wsum += a;
            }
            o.cloud = Math.min(1, 1 - clear);
            o.ctop = Math.min(1, thick / wsum);
            // ---- city lights
            double pd = 0;
            for (double[] d : pop) pd = Math.max(pd, d[4] * (1 - ss(0.4, 1.2, ell(lon, lat, d[0], d[1], d[2], d[3]))));
            pd *= land * (1 - ice);
            if (pd > 0) {
                double sp = n4.fbm(x * 90, y * 90, z * 90, 2) + 0.5 * n3.fbm(x * 35, y * 35, z * 35, 2);
                double li = pd * (ss(0.12, 0.42, sp) + 0.25 * pd * ss(-0.1, 0.25, sp));
                li = Math.min(1, li * 1.3);
                o.nr = li * 1.0; o.ng = li * 0.76; o.nb = li * 0.42;
            }
        });
    }
}
