package homebound;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;

/**
 * Per-pixel lit, rotating sphere renderer with rings, atmosphere rim and halo.
 *
 * Everything that depends only on (radius, tilt, light) is precomputed once per pixel: texture latitude, base
 * longitude, Lambert/terminator shading, limb darkening, the atmosphere rim, ring shadows, specular and night-side
 * weights. A frame then only shifts the longitude by the rotation and looks up the texture.
 *
 * Output is one TYPE_INT_ARGB_PRE composite image: a static base (back rings, halo, front rings outside the disk)
 * plus the disk, which is re-rendered (amortised over a few calls) whenever the rotation changes.
 */
final class Sphere {

    /** Per-body appearance. */
    static final class Look {
        double tilt, tiltAz;          // axial tilt (deg) and the screen azimuth it leans toward (0 = toward viewer, 90 = right)
        double bump;                  // relief exaggeration (0 = flat texture)
        double soft = 0.03;           // terminator softness (in n.L units)
        double gamma = 1.0, ambient = 0.0;
        double limb = 0;              // limb darkening exponent on mu
        int rimColor; double rimStrength, rimPower = 3;    // in-disk atmosphere blend
        int haloColor; double haloSize, haloStrength;      // glow beyond the limb (size in radii)
        double[] lumps;               // irregular silhouette: {amp, freq, phase, ...}
        boolean earth;
        Rings rings;
    }

    /** Radial ring profile, in planet radii. */
    static final class Rings {
        final double inner, outer;
        final int n;
        final float[] r, g, b, a;
        double arcR0, arcR1; double[] arcs; // azimuth windows (deg pairs) where alpha is boosted
        double arcAlpha;
        double unlit = 0.12;               // brightness of the unlit face (artistic floor)
        private double[] cA, cR, cG, cB;   // prefix sums for footprint filtering

        void prefix() {
            if (cA != null) return;
            cA = new double[n + 1]; cR = new double[n + 1]; cG = new double[n + 1]; cB = new double[n + 1];
            for (int i = 0; i < n; i++) {
                cA[i + 1] = cA[i] + a[i]; cR[i + 1] = cR[i] + r[i] * a[i]; cG[i + 1] = cG[i] + g[i] * a[i]; cB[i + 1] = cB[i] + b[i] * a[i];
            }
        }
        private double cum(double[] c, double f) {
            if (f <= 0) return 0;
            if (f >= n) return c[n];
            int i = (int) f; double t = f - i;
            return c[i] + (c[i + 1] - c[i]) * t;
        }
        /** Average colour (out[0..2], un-premultiplied) and alpha (out[3]) over radii [r0, r1]. */
        void average(double r0, double r1, double[] out) {
            double scale = (n - 1) / (outer - inner);
            double f0 = (r0 - inner) * scale + 0.5, f1 = (r1 - inner) * scale + 0.5;
            if (f1 - f0 < 1) { double m = (f0 + f1) / 2; f0 = m - 0.5; f1 = m + 0.5; }
            double span = f1 - f0;
            double A = (cum(cA, f1) - cum(cA, f0));
            out[3] = A / span;
            if (A > 1e-9) {
                out[0] = (cum(cR, f1) - cum(cR, f0)) / A; out[1] = (cum(cG, f1) - cum(cG, f0)) / A; out[2] = (cum(cB, f1) - cum(cB, f0)) / A;
            } else { out[0] = out[1] = out[2] = 0; }
        }

        Rings(double inner, double outer, int n) {
            this.inner = inner; this.outer = outer; this.n = n;
            r = new float[n]; g = new float[n]; b = new float[n]; a = new float[n];
        }
        int bin(double rr) { return (int) Math.round((rr - inner) / (outer - inner) * (n - 1)); }
        double radius(int i) { return inner + (outer - inner) * i / (n - 1.0); }
        /** Composite a band over existing bins (alpha is max-combined, colour blended). */
        void band(double r0, double r1, int rgb, double alpha, double edge) {
            for (int i = 0; i < n; i++) {
                double rr = radius(i);
                double w = PlanetTex.ss(r0 - edge, r0 + edge, rr) * (1 - PlanetTex.ss(r1 - edge, r1 + edge, rr));
                if (w <= 0) continue;
                double al = alpha * w;
                float cr = ((rgb >> 16) & 255) / 255f, cg = ((rgb >> 8) & 255) / 255f, cb = (rgb & 255) / 255f;
                double t = a[i] <= 0 ? 1 : w;
                r[i] += (cr - r[i]) * t; g[i] += (cg - g[i]) * t; b[i] += (cb - b[i]) * t;
                a[i] = (float) Math.max(a[i] * (1 - w), al) ;
            }
        }
        void mulAlpha(double r0, double r1, double k) {
            for (int i = 0; i < n; i++) { double rr = radius(i); if (rr >= r0 && rr <= r1) a[i] *= k; }
        }
    }

    // ------------------------------------------------------------------------------------------ state
    final Look look;
    final PlanetTex.Map map;
    final int R;
    final int w, h;
    final double cx, cy;              // planet centre inside the image
    private final BufferedImage[] img = new BufferedImage[2];
    private final int[][] buf = new int[2][];
    private int[] base;
    private final double lx, ly, lz;
    private final double ax, ay, az, ex, ey, ez, fx, fy, fz;  // spin axis (north), east-at-lon0, front-at-lon0

    private int n;
    private int[] pIdx, pU, pV, pMul, pAdd, pCov, pOvl, pNdl, pLe, pLn, pSpec, pNight;
    private int[] lut;
    private boolean bumpOn;

    private int shown = 0;
    private boolean valid;
    private double shownRot, shownCloud;
    private boolean cycling;
    private int step, stripes;
    private double cyRot, cyCloud;

    Sphere(Look look, PlanetTex.Map map, int radius, double lx, double ly, double lz) {
        this.look = look; this.map = map; this.R = Math.max(2, radius);
        double ll = Math.sqrt(lx * lx + ly * ly + lz * lz);
        this.lx = lx / ll; this.ly = ly / ll; this.lz = lz / ll;
        // spin axis in view space (+x right, +y down, +z toward viewer)
        double t = Math.toRadians(look.tilt), a = Math.toRadians(look.tiltAz);
        double nx = Math.sin(t) * Math.sin(a), ny = -Math.cos(t), nz = Math.sin(t) * Math.cos(a);
        ax = nx; ay = ny; az = nz;
        // front = view direction projected onto the equatorial plane
        double qx = -nz * nx, qy = -nz * ny, qz = 1 - nz * nz;
        double ql = Math.sqrt(qx * qx + qy * qy + qz * qz);
        if (ql < 1e-4) { qx = 0; qy = 0; qz = 1; ql = 1; }
        fx = qx / ql; fy = qy / ql; fz = qz / ql;
        // east = front x north
        ex = fy * az - fz * ay; ey = fz * ax - fx * az; ez = fx * ay - fy * ax;

        double ext = R * (1 + look.haloSize * 3.2) + 2;
        double extX = ext, extY = ext;
        if (look.lumps != null) { extX = Math.max(extX, R * 1.4 + 2); extY = extX; }
        if (look.rings != null && Math.abs(az) > 0.01) {
            double ro = look.rings.outer * R;
            extX = Math.max(extX, ro * Math.sqrt(Math.max(0, 1 - ax * ax)) + 3);
            extY = Math.max(extY, ro * Math.sqrt(Math.max(0, 1 - ay * ay)) + 3);
        }
        w = 2 * (int) Math.ceil(extX); h = 2 * (int) Math.ceil(extY);
        cx = w / 2.0; cy = h / 2.0;
        for (int i = 0; i < 2; i++) {
            img[i] = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE);
            buf[i] = ((DataBufferInt) img[i].getRaster().getDataBuffer()).getData();
        }
        precompute();
        System.arraycopy(base, 0, buf[0], 0, base.length);
        System.arraycopy(base, 0, buf[1], 0, base.length);
        stripes = Math.max(1, (int) Math.ceil(n / (look.earth ? 24000.0 : 32000.0)));
        buildRuns();
    }

    BufferedImage image() { return img[shown]; }

    // ---- tiled blit: only runs of tiles that contain something (rings leave most of the box empty)
    private static final int TILE = 32;
    private int[] runs; // (y0, y1, x0, x1) quadruples in image pixels
    private boolean tiled;

    private void buildRuns() {
        int tw = (w + TILE - 1) / TILE, th = (h + TILE - 1) / TILE;
        boolean[] full = new boolean[tw * th];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) if (base[y * w + x] != 0) full[(y / TILE) * tw + x / TILE] = true;
        for (int i = 0; i < n; i++) { int p = pIdx[i]; full[((p / w) / TILE) * tw + (p % w) / TILE] = true; }
        java.util.ArrayList<int[]> list = new java.util.ArrayList<>();
        int used = 0;
        for (int ty = 0; ty < th; ty++) {
            int tx = 0;
            while (tx < tw) {
                if (!full[ty * tw + tx]) { tx++; continue; }
                int s = tx;
                while (tx < tw && full[ty * tw + tx]) tx++;
                list.add(new int[]{ty * TILE, Math.min(h, ty * TILE + TILE), s * TILE, Math.min(w, tx * TILE)});
                used += tx - s;
            }
        }
        tiled = used < tw * th * 0.97 && list.size() < 400;
        runs = new int[list.size() * 4];
        for (int i = 0; i < list.size(); i++) System.arraycopy(list.get(i), 0, runs, i * 4, 4);
    }

    /** Draw the current image with its top-left at (x, y). */
    void blit(java.awt.Graphics2D g, int x, int y) {
        BufferedImage im = img[shown];
        java.awt.geom.AffineTransform t = g.getTransform();
        boolean plain = (t.getType() & ~java.awt.geom.AffineTransform.TYPE_TRANSLATION) == 0;
        if (!tiled || !plain) { g.drawImage(im, x, y, null); return; }
        for (int i = 0; i < runs.length; i += 4) {
            int y0 = runs[i], y1 = runs[i + 1], x0 = runs[i + 2], x1 = runs[i + 3];
            g.drawImage(im, x + x0, y + y0, x + x1, y + y1, x0, y0, x1, y1, null);
        }
    }

    // ------------------------------------------------------------------------------------------ precompute
    private double outline(double phi) {
        double s = 1;
        double[] L = look.lumps;
        if (L != null) for (int i = 0; i + 2 < L.length; i += 3) s += L[i] * Math.cos(L[i + 1] * phi + L[i + 2]);
        return s;
    }

    private void precompute() {
        // shading LUT over n.L in [-2, 2]
        lut = new int[4097];
        double s = look.soft;
        for (int i = 0; i <= 4096; i++) {
            double x = (i - 2048) / 1024.0;
            double d = x >= s ? x : x <= -s ? 0 : (x + s) * (x + s) / (4 * s);
            d = Math.min(1, d);
            double f = look.ambient + (1 - look.ambient) * Math.pow(d, look.gamma);
            lut[i] = (int) Math.round(Math.min(1, f) * 256);
        }
        base = new int[w * h];
        // ---- disk pixel list
        int[] where = new int[w * h];
        java.util.Arrays.fill(where, -1);
        int cap = 0;
        double maxS = look.lumps != null ? 1.4 : 1.0;
        int y0 = Math.max(0, (int) (cy - R * maxS - 2)), y1 = Math.min(h - 1, (int) (cy + R * maxS + 2));
        int x0 = Math.max(0, (int) (cx - R * maxS - 2)), x1 = Math.min(w - 1, (int) (cx + R * maxS + 2));
        int[] tmpIdx = new int[(y1 - y0 + 1) * (x1 - x0 + 1)];
        double[] tmpCov = new double[tmpIdx.length], tmpNx = new double[tmpIdx.length], tmpNy = new double[tmpIdx.length];
        for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) {
            double dx = x + 0.5 - cx, dy = y + 0.5 - cy;
            double d = Math.sqrt(dx * dx + dy * dy);
            double sc = look.lumps != null ? outline(Math.atan2(dy, dx)) : 1;
            double rr = R * sc;
            double cov = Math.max(0, Math.min(1, rr - d + 0.5));
            if (cov <= 0) continue;
            double nx = dx / rr, ny = dy / rr;
            double q = Math.sqrt(nx * nx + ny * ny);
            if (q > 0.9995) { nx *= 0.9995 / q; ny *= 0.9995 / q; }
            tmpIdx[cap] = y * w + x; tmpCov[cap] = cov; tmpNx[cap] = nx; tmpNy[cap] = ny;
            where[y * w + x] = cap;
            cap++;
        }
        n = cap;
        pIdx = new int[n]; pU = new int[n]; pV = new int[n]; pMul = new int[n]; pAdd = new int[n]; pCov = new int[n];
        bumpOn = look.bump > 0 && map.grad != null;
        if (bumpOn) { pNdl = new int[n]; pLe = new int[n]; pLn = new int[n]; }
        if (look.earth) { pSpec = new int[n]; pNight = new int[n]; }
        int W = map.w, H = map.h;
        int rimR = (look.rimColor >> 16) & 255, rimG = (look.rimColor >> 8) & 255, rimB = look.rimColor & 255;
        // half-vector for ocean glint
        double hx = lx, hy = ly, hz = lz + 1, hl = Math.sqrt(hx * hx + hy * hy + hz * hz);
        hx /= hl; hy /= hl; hz /= hl;
        Rings rg = look.rings;
        if (rg != null) rg.prefix();
        for (int i = 0; i < n; i++) {
            double nx = tmpNx[i], ny = tmpNy[i], nz = Math.sqrt(Math.max(0, 1 - nx * nx - ny * ny));
            pIdx[i] = tmpIdx[i];
            pCov[i] = (int) Math.round(tmpCov[i] * 256);
            double bx = nx * ex + ny * ey + nz * ez, by = nx * ax + ny * ay + nz * az, bz = nx * fx + ny * fy + nz * fz;
            double lat = Math.asin(Math.max(-1, Math.min(1, by))), lon = Math.atan2(bx, bz);
            double u = (lon + Math.PI) / (2 * Math.PI) * W - 0.5;
            double v = (Math.PI / 2 - lat) / Math.PI * H - 0.5;
            int uf = (int) Math.round(u * 256);
            uf = ((uf % (W << 8)) + (W << 8)) % (W << 8);
            pU[i] = uf;
            pV[i] = (int) Math.round(Math.max(0, Math.min(H - 1, v)) * 256);
            double ndl = nx * lx + ny * ly + nz * lz;
            double limb = look.limb > 0 ? Math.pow(Math.max(0.02, nz), look.limb) : 1;
            double lit2 = PlanetTex.ss(-0.22, 0.4, ndl);
            double rimA = look.rimStrength * Math.pow(1 - nz, look.rimPower) * lit2;
            rimA = Math.min(0.95, rimA);
            // ring shadow on the globe
            double shadow = 1;
            if (rg != null && ndl > -0.1) {
                double an = ax * lx + ay * ly + az * lz;
                if (Math.abs(an) > 1e-4) {
                    double tt = -(ax * nx + ay * ny + az * nz) / an;
                    if (tt > 0) {
                        double qx = nx + tt * lx, qy = ny + tt * ly, qz = nz + tt * lz;
                        double rq = Math.sqrt(qx * qx + qy * qy + qz * qz);
                        if (rq >= rg.inner && rq <= rg.outer) {
                            double fpw = 2.0 / R / Math.max(0.15, Math.abs(an));
                            rg.average(rq - fpw / 2, rq + fpw / 2, ringTmp);
                            double op = ringTmp[3];
                            double opEff = 1 - Math.pow(1 - Math.min(0.999, op), 1 / Math.max(0.08, Math.abs(an)));
                            shadow = 1 - 0.9 * opEff;
                        }
                    }
                }
            }
            double keep = (1 - rimA) * limb * shadow;
            if (bumpOn) {
                pNdl[i] = (int) Math.round(2048 + ndl * 1024);
                // tangent frame: east = n x north_axis, north = east x n
                double tx = ny * az - nz * ay, ty = nz * ax - nx * az, tz = nx * ay - ny * ax;
                double tl = Math.sqrt(tx * tx + ty * ty + tz * tz);
                double le = 0, lnn = 0;
                if (tl > 1e-6) {
                    tx /= tl; ty /= tl; tz /= tl;
                    double ux = ty * nz - tz * ny, uy = tz * nx - tx * nz, uz = tx * ny - ty * nx;
                    le = tx * lx + ty * ly + tz * lz; lnn = ux * lx + uy * ly + uz * lz;
                }
                // bump term in LUT units: k * slope * l * 1024, slope stored *2048 -> (g * l * k / 2), >>12
                pLe[i] = (int) Math.round(-le * look.bump * 0.5 * 4096);
                pLn[i] = (int) Math.round(-lnn * look.bump * 0.5 * 4096);
                pMul[i] = (int) (keep * 256);
            } else {
                int li = (int) Math.round(2048 + ndl * 1024);
                pMul[i] = (int) (lut[Math.max(0, Math.min(4096, li))] * keep);
            }
            int ar = (int) (rimR * rimA), ag = (int) (rimG * rimA), ab = (int) (rimB * rimA);
            pAdd[i] = (ar << 16) | (ag << 8) | ab;
            if (look.earth) {
                double nh = Math.max(0, nx * hx + ny * hy + nz * hz);
                double fres = 0.6 + 0.4 * Math.pow(1 - nz, 3);
                double sp = (Math.pow(nh, 90) * 0.75 + Math.pow(nh, 14) * 0.10) * PlanetTex.ss(0.0, 0.2, ndl) * fres * shadow;
                pSpec[i] = (int) Math.round(Math.min(1, sp) * 255);
                pNight[i] = (int) Math.round(PlanetTex.ss(0.06, -0.14, ndl) * 256);
            }
        }
        // ---- rings + halo into the static base, front rings over the disk into pOvl
        if (rg != null && Math.abs(az) > 0.01) renderRings(where);
        renderHalo();
        if (rg != null && Math.abs(az) > 0.01) renderFrontRingsOutside(where);
    }

    private final double[] ringTmp = new double[4];

    private void renderRings(int[] where) {
        Rings rg = look.rings;
        rg.prefix();
        double ro = rg.outer * R;
        int bw = (int) Math.ceil(ro * Math.sqrt(Math.max(0, 1 - ax * ax))) + 2;
        int bh = (int) Math.ceil(ro * Math.sqrt(Math.max(0, 1 - ay * ay))) + 2;
        int x0 = Math.max(0, (int) (cx - bw)), x1 = Math.min(w - 1, (int) (cx + bw));
        int y0 = Math.max(0, (int) (cy - bh)), y1 = Math.min(h - 1, (int) (cy + bh));
        double an = ax * lx + ay * ly + az * lz;           // sun elevation over ring plane
        boolean litSide = (an > 0) == (az > 0);
        double muV = Math.abs(az);
        double sunK = Math.min(1, Math.abs(an) * 3.0);
        pOvl = new int[n];
        final int SS = 2;
        double[] acc = new double[8], smp = new double[4];
        double kx = -ax / az, ky = -ay / az;
        for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) {
            java.util.Arrays.fill(acc, 0);
            for (int sy = 0; sy < SS; sy++) for (int sx = 0; sx < SS; sx++) {
                double px = (x + (sx + 0.5) / SS - cx) / R, py = (y + (sy + 0.5) / SS - cy) / R;
                double pz = kx * px + ky * py;
                double rr = Math.sqrt(px * px + py * py + pz * pz);
                double drx = Math.abs(px + pz * kx) / rr, dry = Math.abs(py + pz * ky) / rr;
                double fp = (drx + dry) / (SS * R) * 1.2;
                if (rr + fp < rg.inner || rr - fp > rg.outer) continue;
                double d2 = px * px + py * py;
                boolean front = pz > 0;
                if (!front && d2 < 1) continue;
                rg.average(rr - fp / 2, rr + fp / 2, smp);
                double op = smp[3];
                if (rg.arcs != null && rr > rg.arcR0 - fp && rr < rg.arcR1 + fp) {
                    double azm = Math.toDegrees(Math.atan2(px * ex + py * ey + pz * ez, px * fx + py * fy + pz * fz));
                    double cover = Math.min(1, (Math.min(rr + fp / 2, rg.arcR1) - Math.max(rr - fp / 2, rg.arcR0)) / fp);
                    for (int k = 0; k + 1 < rg.arcs.length; k += 2) {
                        double c = (rg.arcs[k] + rg.arcs[k + 1]) / 2, hw = (rg.arcs[k + 1] - rg.arcs[k]) / 2;
                        double dd = Math.abs(PlanetTex.wrap180(azm - c));
                        op = Math.max(op, cover * rg.arcAlpha * (1 - PlanetTex.ss(hw * 0.6, hw, dd)));
                    }
                }
                if (op <= 0.0005) continue;
                double opEff = 1 - Math.pow(1 - Math.min(0.995, op), 1 / Math.max(0.05, muV));
                double br = litSide ? 0.55 + 0.45 * sunK : rg.unlit + 0.5 * (1 - op) * sunK;
                double bdl = px * lx + py * ly + pz * lz;
                if (bdl < 0) {
                    double perp = Math.sqrt(Math.max(0, rr * rr - bdl * bdl));
                    br *= 0.06 + 0.94 * PlanetTex.ss(0.985, 1.02, perp);
                }
                int o = front ? 4 : 0;
                acc[o] += smp[0] * br * opEff; acc[o + 1] += smp[1] * br * opEff; acc[o + 2] += smp[2] * br * opEff; acc[o + 3] += opEff;
            }
            double inv = 1.0 / (SS * SS);
            int idx = y * w + x;
            int wi = where[idx];
            if (wi < 0) { // not over the globe: one layer
                for (int k = 0; k < 4; k++) { acc[k] += acc[k + 4]; acc[k + 4] = 0; }
            }
            for (int o = 0; o < 8; o += 4) {   // nearly opaque -> opaque (cheaper to blit, invisible difference)
                double al = acc[o + 3] * inv;
                if (al > 0.95 && al < 1) { double k = 1 / al; acc[o] *= k; acc[o + 1] *= k; acc[o + 2] *= k; acc[o + 3] *= k; }
            }
            if (acc[3] > 0) base[idx] = over(premul(acc[0] * inv, acc[1] * inv, acc[2] * inv, acc[3] * inv), base[idx]);
            if (acc[7] > 0) {
                int fc = premul(acc[4] * inv, acc[5] * inv, acc[6] * inv, acc[7] * inv);
                if (wi >= 0) pOvl[wi] = fc; else frontStash(idx, fc);
            }
        }
    }

    private int[] stashIdx = new int[0], stashCol = new int[0];
    private int stashN;
    private void frontStash(int idx, int c) {
        if (stashN == stashIdx.length) {
            stashIdx = java.util.Arrays.copyOf(stashIdx, Math.max(1024, stashN * 2));
            stashCol = java.util.Arrays.copyOf(stashCol, stashIdx.length);
        }
        stashIdx[stashN] = idx; stashCol[stashN] = c; stashN++;
    }
    private void renderFrontRingsOutside(int[] where) {
        for (int i = 0; i < stashN; i++) base[stashIdx[i]] = over(stashCol[i], base[stashIdx[i]]);
        stashIdx = stashCol = null;
    }

    private void renderHalo() {
        if (look.haloStrength <= 0 || look.haloSize <= 0) return;
        double hs = look.haloSize * R;
        int hr = (look.haloColor >> 16) & 255, hg = (look.haloColor >> 8) & 255, hb = look.haloColor & 255;
        double ext = R + hs * 3.2;
        int x0 = Math.max(0, (int) (cx - ext)), x1 = Math.min(w - 1, (int) (cx + ext));
        int y0 = Math.max(0, (int) (cy - ext)), y1 = Math.min(h - 1, (int) (cy + ext));
        double l2 = Math.sqrt(lx * lx + ly * ly);
        for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) {
            double dx = x + 0.5 - cx, dy = y + 0.5 - cy;
            double d = Math.sqrt(dx * dx + dy * dy);
            if (d < R - 1.5 || d > ext) continue;
            double t = Math.max(0, d - R) / hs;
            double a = look.haloStrength * Math.exp(-t * 1.6) * (1 - PlanetTex.ss(2.4, 3.2, t));
            // limb normal ~ (dx, dy, 0)/d; lit by the light's screen-plane component, plus a little forward light
            double ndl = (dx * lx + dy * ly) / Math.max(1e-6, d) + 0.25 * lz;
            a *= PlanetTex.ss(-0.35, 0.45, ndl);
            if (a <= 0.002) continue;
            int c = premul(hr / 255.0 * a, hg / 255.0 * a, hb / 255.0 * a, a);
            int idx = y * w + x;
            base[idx] = over(c, base[idx]);
        }
    }

    private static int premul(double r, double g, double b, double a) {
        int ai = (int) Math.round(Math.min(1, a) * 255);
        int ri = Math.min(ai, (int) Math.round(r * 255)), gi = Math.min(ai, (int) Math.round(g * 255)), bi = Math.min(ai, (int) Math.round(b * 255));
        return (ai << 24) | (ri << 16) | (gi << 8) | bi;
    }

    /** premultiplied src over dst */
    private static int over(int s, int d) {
        int sa = s >>> 24;
        if (sa == 255 || d == 0) return s;
        if (sa == 0) return d;
        int k = (255 - sa) * 257 + 1;     // ~ /255 via >>16
        int a = sa + (((d >>> 24) * k) >>> 16);
        int r = ((s >> 16) & 255) + ((((d >> 16) & 255) * k) >>> 16);
        int g = ((s >> 8) & 255) + ((((d >> 8) & 255) * k) >>> 16);
        int b = (s & 255) + (((d & 255) * k) >>> 16);
        return (Math.min(255, a) << 24) | (Math.min(255, r) << 16) | (Math.min(255, g) << 8) | Math.min(255, b);
    }

    // ------------------------------------------------------------------------------------------ per-frame
    /** Advance the (amortised) render. Rotation in radians. */
    void frame(double rot, double cloud) {
        if (!valid) {
            render(buf[shown], rot, cloud, 0, n);
            shownRot = rot; shownCloud = cloud; valid = true;
            return;
        }
        if (!cycling) {
            if (rot == shownRot && cloud == shownCloud) return;
            if (stripes <= 1) {
                render(buf[shown], rot, cloud, 0, n);
                shownRot = rot; shownCloud = cloud;
                return;
            }
            cycling = true; step = 0; cyRot = rot; cyCloud = cloud;
        }
        int back = 1 - shown;
        int a = (int) ((long) n * step / stripes), b = (int) ((long) n * (step + 1) / stripes);
        render(buf[back], cyRot, cyCloud, a, b);
        step++;
        if (step >= stripes) {
            shown = back; shownRot = cyRot; shownCloud = cyCloud; cycling = false;
        }
    }

    /** Render synchronously at the given rotation (dev/preview use). */
    void renderNow(double rot, double cloud) {
        cycling = false;
        render(buf[shown], rot, cloud, 0, n);
        shownRot = rot; shownCloud = cloud; valid = true;
    }

    private static int bilerp(int c00, int c10, int c01, int c11, int fu, int fv) {
        int iu = 256 - fu;
        int rb0 = (((c00 & 0xFF00FF) * iu + (c10 & 0xFF00FF) * fu) >>> 8) & 0xFF00FF;
        int g0 = (((c00 & 0x00FF00) * iu + (c10 & 0x00FF00) * fu) >>> 8) & 0x00FF00;
        int rb1 = (((c01 & 0xFF00FF) * iu + (c11 & 0xFF00FF) * fu) >>> 8) & 0xFF00FF;
        int g1 = (((c01 & 0x00FF00) * iu + (c11 & 0x00FF00) * fu) >>> 8) & 0x00FF00;
        int iv = 256 - fv;
        int rb = ((rb0 * iv + rb1 * fv) >>> 8) & 0xFF00FF;
        int g = ((g0 * iv + g1 * fv) >>> 8) & 0x00FF00;
        return rb | g;
    }

    private void render(int[] dst, double rot, double cloud, int from, int to) {
        final PlanetTex.Map m = map;
        final int W = m.w, wm = W - 1, wb = m.wBits, uMask = (W << 8) - 1, hMax = m.h - 1;
        final int rotF = (int) (((long) Math.floor(rot / (2 * Math.PI) * W * 256)) & uMask);
        final int[] rgb = m.rgb;
        final long[] grad = m.grad;
        final boolean bump = bumpOn;
        final boolean earth = look.earth;
        final int cloudF = (int) (((long) Math.floor(cloud / (2 * Math.PI) * W * 256)) & uMask);
        final byte[] cl = m.cloud, oc = m.ocean;
        final int[] night = m.night;
        final int[] lt = lut;
        final int[] base = this.base;
        for (int i = from; i < to; i++) {
            int u = (pU[i] - rotF) & uMask;
            int v = pV[i];
            int ui = u >>> 8, fu = u & 255, vi = v >>> 8, fv = v & 255;
            int ui1 = (ui + 1) & wm;
            int r0 = vi << wb, r1 = (vi < hMax ? vi + 1 : vi) << wb;
            int c = bilerp(rgb[r0 + ui], rgb[r0 + ui1], rgb[r1 + ui], rgb[r1 + ui1], fu, fv);
            int s;
            if (bump) {
                long g00 = grad[r0 + ui], g10 = grad[r0 + ui1], g01 = grad[r1 + ui], g11 = grad[r1 + ui1];
                final long MK = 0x0000FFFF0000FFFFL;
                long ga = ((g00 * (256 - fu) + g10 * fu) >>> 8) & MK;
                long gb = ((g01 * (256 - fu) + g11 * fu) >>> 8) & MK;
                long gg = ((ga * (256 - fv) + gb * fv) >>> 8) & MK;
                int gx = (int) (gg >>> 32) - 32768, gy = (int) (gg & 0xFFFF) - 32768;
                int k = pNdl[i] + ((gx * pLe[i] + gy * pLn[i]) >> 12);
                k = k < 0 ? 0 : k > 4096 ? 4096 : k;
                s = (lt[k] * pMul[i]) >> 8;
            } else s = pMul[i];
            int out;
            if (earth) {
                int uc = (pU[i] - cloudF) & uMask;
                int ci = uc >>> 8, cf = uc & 255, ci1 = (ci + 1) & wm;
                int a0 = ((cl[r0 + ci] & 255) * (256 - cf) + (cl[r0 + ci1] & 255) * cf) >> 8;
                int a1 = ((cl[r1 + ci] & 255) * (256 - cf) + (cl[r1 + ci1] & 255) * cf) >> 8;
                int ca = (a0 * (256 - fv) + a1 * fv) >> 8;           // 0..255
                int cr = (c >> 16) & 255, cg = (c >> 8) & 255, cb = c & 255;
                cr += ((246 - cr) * ca) >> 8; cg += ((248 - cg) * ca) >> 8; cb += ((250 - cb) * ca) >> 8;
                cr = (cr * s) >> 8; cg = (cg * s) >> 8; cb = (cb * s) >> 8;
                int un = (u + 128) >>> 8 & wm;
                int ni = ((v + 128) >>> 8) << wb | un;
                if (ni >= rgb.length) ni = r0 + un;
                int sp = pSpec[i];
                if (sp != 0) {
                    int o = (oc[ni] & 255) * (255 - ca) >> 8;
                    int add = (sp * o) >> 8;
                    cr += add; cg += add; cb += (add * 230) >> 8;
                }
                int nf = pNight[i];
                if (nf != 0) {
                    int nl = night[ni];
                    int k = (nf * (256 - ((ca * 180) >> 8))) >> 8;
                    cr += (((nl >> 16) & 255) * k) >> 8; cg += (((nl >> 8) & 255) * k) >> 8; cb += ((nl & 255) * k) >> 8;
                }
                int add = pAdd[i];
                cr += (add >> 16) & 255; cg += (add >> 8) & 255; cb += add & 255;
                if (cr > 255) cr = 255;
                if (cg > 255) cg = 255;
                if (cb > 255) cb = 255;
                out = 0xFF000000 | (cr << 16) | (cg << 8) | cb;
            } else {
                int rb = (((c & 0xFF00FF) * s) >>> 8) & 0xFF00FF;
                int gg = (((c & 0x00FF00) * s) >>> 8) & 0x00FF00;
                out = 0xFF000000 | ((rb | gg) + pAdd[i]);
            }
            int cov = pCov[i];
            int idx = pIdx[i];
            if (cov < 256) {
                int bsx = base[idx];
                int ic = 256 - cov;
                int a = (255 * cov + (bsx >>> 24) * ic) >> 8;
                int r = (((out >> 16) & 255) * cov + ((bsx >> 16) & 255) * ic) >> 8;
                int g = (((out >> 8) & 255) * cov + ((bsx >> 8) & 255) * ic) >> 8;
                int b = ((out & 255) * cov + (bsx & 255) * ic) >> 8;
                out = (a << 24) | (r << 16) | (g << 8) | b;
            }
            if (pOvl != null) {
                int o = pOvl[i];
                if (o != 0) out = over(o, out);
            }
            dst[idx] = out;
        }
    }
}
