package homebound;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;

/**
 * A small software 3D renderer used only to bake the gameplay sprites (ship, aliens, boss, asteroids).
 *
 * <p>Pipeline for one frame: procedural triangle mesh -> rotation into view space (orthographic, top-down,
 * +x right, +y down, +z toward the viewer) -> z-buffered "visibility buffer" (triangle id + barycentrics per
 * supersample) -> shadow map along the Sun direction -> horizon-based ambient occlusion from the depth buffer
 * -> per-pixel physically based shading (metal/roughness, anisotropic GGX, Fresnel, procedural environment,
 * clear-coat and thin-film iridescence) -> ACES tone map -> box-filtered downsample to a premultiplied ARGB
 * sprite plus an optional emissive overlay layer.
 *
 * <p>The Sun is the same key light as the planets: (-0.55, -0.45, 0.7), fixed in world space, so a model baked
 * at many in-plane angles keeps its highlights glued to the world light while it turns.
 */
final class R3 {
    private R3() { }

    static final double LX, LY, LZ;
    static {
        double l = Math.sqrt(0.55 * 0.55 + 0.45 * 0.45 + 0.7 * 0.7);
        LX = -0.55 / l; LY = -0.45 / l; LZ = 0.7 / l;
    }

    // ================================================================================================ mesh
    /** Indexed triangle mesh. Vertex layout: position, normal, tangent (object space), u, v. */
    static final class Mesh {
        static final int S = 11;
        float[] v = new float[S * 512];
        int nv;
        int[] t = new int[3 * 512];
        int[] m = new int[512];
        int nt;
        double bound; // bounding radius about the origin

        int vert(double px, double py, double pz, double nx, double ny, double nz,
                 double tx, double ty, double tz, double u, double w) {
            if ((nv + 1) * S > v.length) v = java.util.Arrays.copyOf(v, v.length * 2);
            double nl = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (nl < 1e-12) { nx = 0; ny = 0; nz = 1; nl = 1; }
            nx /= nl; ny /= nl; nz /= nl;
            // make the tangent orthogonal to the normal
            double d = tx * nx + ty * ny + tz * nz;
            tx -= d * nx; ty -= d * ny; tz -= d * nz;
            double tl = Math.sqrt(tx * tx + ty * ty + tz * tz);
            if (tl < 1e-9) { // pick any perpendicular
                if (Math.abs(nx) < 0.9) { tx = 0; ty = -nz; tz = ny; } else { tx = -nz; ty = 0; tz = nx; }
                tl = Math.sqrt(tx * tx + ty * ty + tz * tz);
            }
            int o = nv * S;
            v[o] = (float) px; v[o + 1] = (float) py; v[o + 2] = (float) pz;
            v[o + 3] = (float) nx; v[o + 4] = (float) ny; v[o + 5] = (float) nz;
            v[o + 6] = (float) (tx / tl); v[o + 7] = (float) (ty / tl); v[o + 8] = (float) (tz / tl);
            v[o + 9] = (float) u; v[o + 10] = (float) w;
            bound = Math.max(bound, Math.sqrt(px * px + py * py + pz * pz));
            return nv++;
        }

        void tri(int a, int b, int c, int mat) {
            if (nt * 3 + 3 > t.length) t = java.util.Arrays.copyOf(t, t.length * 2);
            if (nt + 1 > m.length) m = java.util.Arrays.copyOf(m, m.length * 2);
            t[nt * 3] = a; t[nt * 3 + 1] = b; t[nt * 3 + 2] = c; m[nt] = mat;
            nt++;
        }

        void quad(int a, int b, int c, int d, int mat) { tri(a, b, c, mat); tri(a, c, d, mat); }

        /**
         * Surface of revolution. Axis from origin o along unit a; phi = 0 points along unit r0 (perpendicular to a).
         * Profile: positions ts[i] along the axis and radii rs[i]. Phi from p0 to p1 with seg segments.
         * Normals come from the profile slope; tangent runs along the axis; u = t, v = phi.
         */
        void lathe(double[] o, double[] a, double[] r0, double[] ts, double[] rs, int seg, double p0, double p1, int mat) {
            lathe(o, a, r0, ts, rs, seg, p0, p1, mat, 1, 1);
        }

        void lathe(double[] o, double[] a, double[] r0, double[] ts, double[] rs, int seg, double p0, double p1, int mat,
                   double sy, double sz) {
            double[] w = cross(a, r0);
            int n = ts.length;
            int base = nv;
            for (int i = 0; i < n; i++) {
                int ip = Math.max(0, i - 1), in = Math.min(n - 1, i + 1);
                double dr = (rs[in] - rs[ip]), dt = (ts[in] - ts[ip]);
                double slope = Math.abs(dt) < 1e-9 ? 0 : dr / dt;
                boolean cap = Math.abs(dt) < 1e-9;
                for (int j = 0; j <= seg; j++) {
                    double ph = p0 + (p1 - p0) * j / seg;
                    double c = Math.cos(ph), s = Math.sin(ph);
                    double rx = r0[0] * c * sz + w[0] * s * sy, ry = r0[1] * c * sz + w[1] * s * sy, rz = r0[2] * c * sz + w[2] * s * sy;
                    double px = o[0] + a[0] * ts[i] + rx * rs[i];
                    double py = o[1] + a[1] * ts[i] + ry * rs[i];
                    double pz = o[2] + a[2] * ts[i] + rz * rs[i];
                    double nrx = r0[0] * c / sz + w[0] * s / sy, nry = r0[1] * c / sz + w[1] * s / sy, nrz = r0[2] * c / sz + w[2] * s / sy;
                    double nx, ny, nz;
                    if (cap) {
                        double sg = in > i ? -1 : 1; // flat disk facing the open side
                        if (rs[in] > rs[ip]) sg = -1; else sg = 1;
                        nx = a[0] * sg; ny = a[1] * sg; nz = a[2] * sg;
                    } else {
                        nx = nrx - a[0] * slope; ny = nry - a[1] * slope; nz = nrz - a[2] * slope;
                    }
                    if (rs[i] < 1e-6 && !cap) { // tip: point along the axis
                        double sg = (i == 0) ? -1 : 1;
                        nx = a[0] * sg; ny = a[1] * sg; nz = a[2] * sg;
                    }
                    vert(px, py, pz, nx, ny, nz, a[0], a[1], a[2], ts[i], ph);
                }
            }
            for (int i = 0; i < n - 1; i++) {
                for (int j = 0; j < seg; j++) {
                    int k0 = base + i * (seg + 1) + j, k1 = k0 + 1, k2 = k0 + seg + 1, k3 = k2 + 1;
                    quad(k0, k1, k3, k2, mat);
                }
            }
        }

        /**
         * Convex plate extruded from a 2D polygon in the plane z = 0 (local frame), top at zTop, bottom at zBot,
         * with a bevel of width bev around the top. The polygon lives in (x, y); points are transformed by
         * the given 3x3 basis (columns ex, ey, ez) and origin.
         */
        void plate(double[] xs, double[] ys, double zTop, double zBot, double bev, double[] org, double[] ex, double[] ey, double[] ez, int mat) {
            int n = xs.length;
            // signed area -> orientation
            double ar = 0;
            for (int i = 0; i < n; i++) { int j = (i + 1) % n; ar += xs[i] * ys[j] - xs[j] * ys[i]; }
            double sgn = ar > 0 ? 1 : -1;
            // inset polygon
            double[] ix = new double[n], iy = new double[n];
            double[] onx = new double[n], ony = new double[n]; // outward normals at the vertices (averaged)
            for (int i = 0; i < n; i++) {
                int ip = (i + n - 1) % n, in = (i + 1) % n;
                double e1x = xs[i] - xs[ip], e1y = ys[i] - ys[ip], e2x = xs[in] - xs[i], e2y = ys[in] - ys[i];
                double l1 = Math.hypot(e1x, e1y), l2 = Math.hypot(e2x, e2y);
                // outward normal of each edge
                double n1x = e1y / l1 * sgn, n1y = -e1x / l1 * sgn, n2x = e2y / l2 * sgn, n2y = -e2x / l2 * sgn;
                double mx = n1x + n2x, my = n1y + n2y, ml = Math.hypot(mx, my);
                mx /= ml; my /= ml;
                double cosh = mx * n1x + my * n1y;
                double k = bev / Math.max(0.35, cosh);
                ix[i] = xs[i] - mx * k; iy[i] = ys[i] - my * k;
                onx[i] = mx; ony[i] = my;
            }
            double cx = 0, cy = 0;
            for (int i = 0; i < n; i++) { cx += ix[i]; cy += iy[i]; }
            cx /= n; cy /= n;
            double zb = zTop - bev * 0.8;
            int c0 = put(org, ex, ey, ez, cx, cy, zTop, 0, 0, 1, cx, cy);
            int[] top = new int[n], rimT = new int[n], rimO = new int[n], sideT = new int[n], sideB = new int[n];
            for (int i = 0; i < n; i++) {
                top[i] = put(org, ex, ey, ez, ix[i], iy[i], zTop, 0, 0, 1, ix[i], iy[i]);
                double tn = 0.62;
                rimO[i] = put(org, ex, ey, ez, xs[i], ys[i], zb, onx[i] * tn, ony[i] * tn, 0.78, xs[i], ys[i]);
                sideT[i] = put(org, ex, ey, ez, xs[i], ys[i], zb, onx[i], ony[i], 0.12, xs[i], ys[i]);
                sideB[i] = put(org, ex, ey, ez, xs[i], ys[i], zBot, onx[i], ony[i], -0.2, xs[i], ys[i]);
            }
            for (int i = 0; i < n; i++) {
                int j = (i + 1) % n;
                tri(c0, top[i], top[j], mat);
                quad(top[i], rimO[i], rimO[j], top[j], mat);
                quad(sideT[i], sideB[i], sideB[j], sideT[j], mat);
            }
        }

        private int put(double[] org, double[] ex, double[] ey, double[] ez, double x, double y, double z,
                        double nx, double ny, double nz, double u, double w) {
            double px = org[0] + ex[0] * x + ey[0] * y + ez[0] * z;
            double py = org[1] + ex[1] * x + ey[1] * y + ez[1] * z;
            double pz = org[2] + ex[2] * x + ey[2] * y + ez[2] * z;
            double qx = ex[0] * nx + ey[0] * ny + ez[0] * nz;
            double qy = ex[1] * nx + ey[1] * ny + ez[1] * nz;
            double qz = ex[2] * nx + ey[2] * ny + ez[2] * nz;
            return vert(px, py, pz, qx, qy, qz, ex[0], ex[1], ex[2], u, w);
        }

        /**
         * Revolves a closed 2D profile (radius rs[i], height zs[i]) about the z axis through (cx, cy), between
         * angles a0..a1. Normals are perpendicular to the profile, pointing away from the profile's centroid.
         * u = profile parameter (0..1), v = angle. Tangent runs around the axis.
         */
        void revolve(double[] rs, double[] zs, int seg, double a0, double a1, double cx, double cy, int mat) {
            int n = rs.length;
            double mr = 0, mz = 0;
            for (int i = 0; i < n; i++) { mr += rs[i]; mz += zs[i]; }
            mr /= n; mz /= n;
            int base = nv;
            for (int i = 0; i < n; i++) {
                int ip = Math.max(0, i - 1), in = Math.min(n - 1, i + 1);
                double dr = rs[in] - rs[ip], dz = zs[in] - zs[ip];
                double pr = dz, pz = -dr;
                if (pr * (rs[i] - mr) + pz * (zs[i] - mz) < 0) { pr = -pr; pz = -pz; }
                for (int j = 0; j <= seg; j++) {
                    double a = a0 + (a1 - a0) * j / seg, c = Math.cos(a), s = Math.sin(a);
                    vert(cx + c * rs[i], cy + s * rs[i], zs[i], c * pr, s * pr, pz, -s, c, 0, (double) i / (n - 1), a);
                }
            }
            for (int i = 0; i < n - 1; i++) {
                for (int j = 0; j < seg; j++) {
                    int k0 = base + i * (seg + 1) + j, k1 = k0 + 1, k2 = k0 + seg + 1, k3 = k2 + 1;
                    quad(k0, k1, k3, k2, mat);
                }
            }
        }

        /** Deformed sphere (UV sphere) with radius function rad(dir) and ellipsoid scale. Normals from the mesh. */
        void blob(double cx, double cy, double cz, double sx, double sy, double sz, int rings, int seg,
                  java.util.function.ToDoubleFunction<double[]> rad, int mat) {
            int base = nv;
            double[] d = new double[3];
            double[][] p = new double[(rings + 1) * (seg + 1)][];
            for (int i = 0; i <= rings; i++) {
                double th = Math.PI * i / rings;
                for (int j = 0; j <= seg; j++) {
                    double ph = 2 * Math.PI * j / seg;
                    d[0] = Math.sin(th) * Math.cos(ph); d[1] = Math.sin(th) * Math.sin(ph); d[2] = Math.cos(th);
                    double r = rad.applyAsDouble(d);
                    p[i * (seg + 1) + j] = new double[]{cx + d[0] * r * sx, cy + d[1] * r * sy, cz + d[2] * r * sz, d[0], d[1], d[2]};
                }
            }
            // normals via central differences on the grid
            for (int i = 0; i <= rings; i++) {
                for (int j = 0; j <= seg; j++) {
                    double[] c = p[i * (seg + 1) + j];
                    double[] a = p[Math.max(0, i - 1) * (seg + 1) + j], b = p[Math.min(rings, i + 1) * (seg + 1) + j];
                    double[] l = p[i * (seg + 1) + (j + seg - 1) % seg], r = p[i * (seg + 1) + (j + 1) % seg];
                    double ux = b[0] - a[0], uy = b[1] - a[1], uz = b[2] - a[2];
                    double vx = r[0] - l[0], vy = r[1] - l[1], vz = r[2] - l[2];
                    double nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
                    double nl = Math.sqrt(nx * nx + ny * ny + nz * nz);
                    if (i == 0 || i == rings || nl < 1e-9) { nx = c[3]; ny = c[4]; nz = c[5]; }
                    else if (nx * c[3] + ny * c[4] + nz * c[5] < 0) { nx = -nx; ny = -ny; nz = -nz; }
                    vert(c[0], c[1], c[2], nx, ny, nz, vx, vy, vz, (double) j / seg, (double) i / rings);
                }
            }
            for (int i = 0; i < rings; i++) {
                for (int j = 0; j < seg; j++) {
                    int k0 = base + i * (seg + 1) + j, k1 = k0 + 1, k2 = k0 + seg + 1, k3 = k2 + 1;
                    quad(k0, k1, k3, k2, mat);
                }
            }
        }

        /** Icosphere with per-vertex radius function; smooth normals from adjacent faces. */
        void icoBlob(int subdiv, java.util.function.ToDoubleFunction<double[]> rad, int mat) {
            java.util.List<double[]> vs = new java.util.ArrayList<>();
            java.util.List<int[]> fs = new java.util.ArrayList<>();
            double g = (1 + Math.sqrt(5)) / 2;
            double[][] iv = {{-1, g, 0}, {1, g, 0}, {-1, -g, 0}, {1, -g, 0}, {0, -1, g}, {0, 1, g}, {0, -1, -g}, {0, 1, -g},
                    {g, 0, -1}, {g, 0, 1}, {-g, 0, -1}, {-g, 0, 1}};
            for (double[] q : iv) vs.add(norm(q.clone()));
            int[][] f0 = {{0, 11, 5}, {0, 5, 1}, {0, 1, 7}, {0, 7, 10}, {0, 10, 11}, {1, 5, 9}, {5, 11, 4}, {11, 10, 2}, {10, 7, 6},
                    {7, 1, 8}, {3, 9, 4}, {3, 4, 2}, {3, 2, 6}, {3, 6, 8}, {3, 8, 9}, {4, 9, 5}, {2, 4, 11}, {6, 2, 10}, {8, 6, 7}, {9, 8, 1}};
            for (int[] f : f0) fs.add(f);
            for (int s = 0; s < subdiv; s++) {
                java.util.Map<Long, Integer> mid = new java.util.HashMap<>();
                java.util.List<int[]> nf = new java.util.ArrayList<>();
                for (int[] f : fs) {
                    int a = midpoint(vs, mid, f[0], f[1]), b = midpoint(vs, mid, f[1], f[2]), c = midpoint(vs, mid, f[2], f[0]);
                    nf.add(new int[]{f[0], a, c}); nf.add(new int[]{f[1], b, a}); nf.add(new int[]{f[2], c, b}); nf.add(new int[]{a, b, c});
                }
                fs = nf;
            }
            int n = vs.size();
            double[] px = new double[n], py = new double[n], pz = new double[n];
            for (int i = 0; i < n; i++) {
                double[] d = vs.get(i);
                double r = rad.applyAsDouble(d);
                px[i] = d[0] * r; py[i] = d[1] * r; pz[i] = d[2] * r;
            }
            double[] nx = new double[n], ny = new double[n], nz = new double[n];
            for (int[] f : fs) {
                int a = f[0], b = f[1], c = f[2];
                double ux = px[b] - px[a], uy = py[b] - py[a], uz = pz[b] - pz[a];
                double vx = px[c] - px[a], vy = py[c] - py[a], vz = pz[c] - pz[a];
                double fx = uy * vz - uz * vy, fy = uz * vx - ux * vz, fz = ux * vy - uy * vx;
                // orient outward
                if (fx * (px[a] + px[b] + px[c]) + fy * (py[a] + py[b] + py[c]) + fz * (pz[a] + pz[b] + pz[c]) < 0) { fx = -fx; fy = -fy; fz = -fz; }
                for (int k : f) { nx[k] += fx; ny[k] += fy; nz[k] += fz; }
            }
            int base = nv;
            for (int i = 0; i < n; i++) {
                double[] d = vs.get(i);
                // tangent: around the z axis
                vert(px[i], py[i], pz[i], nx[i], ny[i], nz[i], -d[1], d[0], 0.0001, d[0], d[1]);
            }
            for (int[] f : fs) tri(base + f[0], base + f[1], base + f[2], mat);
        }

        private static int midpoint(java.util.List<double[]> vs, java.util.Map<Long, Integer> mid, int a, int b) {
            long key = a < b ? ((long) a << 32) | b : ((long) b << 32) | a;
            Integer k = mid.get(key);
            if (k != null) return k;
            double[] p = vs.get(a), q = vs.get(b);
            vs.add(norm(new double[]{p[0] + q[0], p[1] + q[1], p[2] + q[2]}));
            mid.put(key, vs.size() - 1);
            return vs.size() - 1;
        }
    }

    static double[] norm(double[] a) {
        double l = Math.sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]);
        a[0] /= l; a[1] /= l; a[2] /= l;
        return a;
    }

    static double[] cross(double[] a, double[] b) {
        return new double[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    static double[] v3(double x, double y, double z) { return new double[]{x, y, z}; }

    // ================================================================================================ materials
    /** Per-pixel surface record handed to materials (object space in, shading parameters out). */
    static final class Surf {
        double px, py, pz, nx, ny, nz, tx, ty, tz, u, v;
        double r, g, b, metal, rough, aniso, clear, clearRough, irid, sheen, cavity;
        double er, eg, eb;      // emission baked into the base sprite
        double xr, xg, xb;      // emission in the animated overlay layer
        double dt, db;          // height gradient along tangent / bitangent (bump)
        double transl;          // translucency (ice, plasma): adds wrapped diffuse and back glow
        double specTint;        // 0..1 tint the dielectric specular by the albedo

        void reset() {
            r = g = b = 0.5; metal = 0; rough = 0.5; aniso = 0; clear = 0; clearRough = 0.08; irid = 0; sheen = 0; cavity = 1;
            er = eg = eb = 0; xr = xg = xb = 0; dt = db = 0; transl = 0; specTint = 0;
        }
    }

    interface Material { void eval(Surf s); }

    // ================================================================================================ environment
    /** Lighting rig; one shared rig keeps every asset in the same world. */
    static final class Rig {
        double sun = 3.1;                         // irradiance of the Sun
        double sr = 1.0, sg = 0.95, sb = 0.88;    // Sun colour
        double exposure = 1.2;
        double ambient = 1.0;                     // scales the env fill
        double fillR = 0.09, fillG = 0.12, fillB = 0.22;  // cool nebula/planet-shine fill from the lower right
        double camR = 0.56, camG = 0.56, camB = 0.58;     // soft sky toward the camera (readability of metal)
        double sunGlow = 0.5;
        double ambDiffuse = 0.9;
        double spaceR = 0.006, spaceG = 0.008, spaceB = 0.016;
        volatile float[] tab; // prefiltered environment table (built lazily)
    }

    /** Shared rig: ship, props, asteroids. */
    static final Rig RIG = new Rig();
    /**
     * Alien rig: the same Sun, but a much dimmer camera-side sky so wet black chitin stays black instead of
     * mirroring a grey dome (keeps the aliens visually distinct from the player's steel).
     */
    static final Rig ALIEN = new Rig();
    static {
        ALIEN.camR = 0.16; ALIEN.camG = 0.13; ALIEN.camB = 0.2;
        ALIEN.fillR = 0.12; ALIEN.fillG = 0.06; ALIEN.fillB = 0.2;
    }

    // fill direction (opposite the Sun in the screen plane, slightly toward the viewer)
    private static final double FX, FY, FZ;
    static {
        double fx = 0.62, fy = 0.52, fz = 0.35, l = Math.sqrt(fx * fx + fy * fy + fz * fz);
        FX = fx / l; FY = fy / l; FZ = fz / l;
    }

    /** Analytic environment radiance in direction (x,y,z) prefiltered for roughness a (0..1). */
    static void envAnalytic(Rig rig, double x, double y, double z, double a, double[] out) {
        double a2 = a * a;
        double cz = Math.max(0, z);
        // camera-side sky: a broad dome plus a tighter "softbox" so curved metal shows a defined centre band
        double eb = 2.0 / (1 + 2.0 * a2 * 3), es2 = 26.0 / (1 + 26.0 * a2 * 3);
        double cam = Math.pow(cz, eb) * (eb + 1) / 3.0 * 0.45 + Math.pow(cz, es2) * (es2 + 1) / 27.0 * 0.9;
        double ef = 2.0 / (1 + 2.0 * a2 * 3);
        double fd = Math.max(0, x * FX + y * FY + z * FZ);
        double fill = Math.pow(fd, ef) * (ef + 1) / 3.0;
        double es = 6.0 / (1 + 6.0 * a2 * 3);
        double sd = Math.max(0, x * LX + y * LY + z * LZ);
        double sg = Math.pow(sd, es) * (es + 1) / 7.0;
        out[0] = rig.spaceR + rig.camR * cam + rig.fillR * fill + rig.sr * sg * rig.sunGlow;
        out[1] = rig.spaceG + rig.camG * cam + rig.fillG * fill + rig.sg * sg * rig.sunGlow;
        out[2] = rig.spaceB + rig.camB * cam + rig.fillB * fill + rig.sb * sg * rig.sunGlow;
    }

    private static final int ENV_N = 48, ENV_R = 9;
    private static float[] envTable(Rig rig) {
        float[] t = rig.tab;
        if (t != null) return t;
        synchronized (rig) {
            if (rig.tab != null) return rig.tab;
            t = new float[ENV_R * ENV_N * ENV_N * 3];
            double[] o = new double[3];
            for (int r = 0; r < ENV_R; r++) {
                double a = r / (ENV_R - 1.0);
                for (int j = 0; j < ENV_N; j++) for (int i = 0; i < ENV_N; i++) {
                    double u = (i + 0.5) / ENV_N * 2 - 1, w = (j + 0.5) / ENV_N * 2 - 1;
                    double x = u, y = w, z = 1 - Math.abs(u) - Math.abs(w);
                    if (z < 0) { double ox = x; x = (1 - Math.abs(y)) * Math.signum(ox); y = (1 - Math.abs(ox)) * Math.signum(y); }
                    double l = Math.sqrt(x * x + y * y + z * z);
                    envAnalytic(rig, x / l, y / l, z / l, a, o);
                    int k = ((r * ENV_N + j) * ENV_N + i) * 3;
                    t[k] = (float) o[0]; t[k + 1] = (float) o[1]; t[k + 2] = (float) o[2];
                }
            }
            rig.tab = t;
            return t;
        }
    }

    /** Table lookup of the prefiltered environment (octahedral map x roughness levels, bilinear in direction). */
    static void env(Rig rig, double x, double y, double z, double a, double[] out) {
        float[] t = envTable(rig);
        double l = Math.abs(x) + Math.abs(y) + Math.abs(z);
        if (l < 1e-9) { out[0] = out[1] = out[2] = 0; return; }
        x /= l; y /= l; z /= l;
        if (z < 0) { double ox = x; x = (1 - Math.abs(y)) * (ox >= 0 ? 1 : -1); y = (1 - Math.abs(ox)) * (y >= 0 ? 1 : -1); }
        double fu = (x + 1) * 0.5 * ENV_N - 0.5, fw = (y + 1) * 0.5 * ENV_N - 0.5;
        int i0 = (int) Math.floor(fu), j0 = (int) Math.floor(fw);
        double du = fu - i0, dw = fw - j0;
        int i1 = Math.min(ENV_N - 1, i0 + 1), j1 = Math.min(ENV_N - 1, j0 + 1);
        i0 = Math.max(0, i0); j0 = Math.max(0, j0);
        double fr = clamp(a, 0, 1) * (ENV_R - 1);
        int r0 = (int) fr; int r1 = Math.min(ENV_R - 1, r0 + 1); double dr = fr - r0;
        for (int c = 0; c < 3; c++) {
            double v0 = bil(t, r0, i0, i1, j0, j1, du, dw, c), v1 = bil(t, r1, i0, i1, j0, j1, du, dw, c);
            out[c] = v0 + (v1 - v0) * dr;
        }
    }

    private static double bil(float[] t, int r, int i0, int i1, int j0, int j1, double du, double dw, int c) {
        int b = r * ENV_N;
        double a = t[((b + j0) * ENV_N + i0) * 3 + c], bb = t[((b + j0) * ENV_N + i1) * 3 + c];
        double cc = t[((b + j1) * ENV_N + i0) * 3 + c], d = t[((b + j1) * ENV_N + i1) * 3 + c];
        return (a + (bb - a) * du) + ((cc + (d - cc) * du) - (a + (bb - a) * du)) * dw;
    }

    // ================================================================================================ frame render
    /** Everything needed to render a model. */
    static final class Model {
        Mesh mesh;
        Material[] mats;
        double ppu = 1;      // final pixels per model unit
        int size;            // final square canvas (pixels)
        int ss = 3;          // supersampling factor
        double outline = 0.4;   // dark readability halo strength
        int outlineRGB = 0x05060C;
        double aoStrength = 1.0, aoRadius = 2.5;   // model units
        boolean emissiveLayer;
        double shadowBias = 0.25;
        Rig rig = RIG;
        /**
         * Evaluate materials once per vertex (rotation invariant) and interpolate per pixel. Much faster for
         * densely tessellated bodies whose vertex spacing is already about one output pixel (asteroids).
         */
        boolean vertexShade;
        private volatile float[] vs;

        float[] vertexCache() {
            float[] c = vs;
            if (c != null) return c;
            synchronized (this) {
                if (vs != null) return vs;
                Mesh m = mesh;
                c = new float[m.nv * VK];
                int[] vmat = new int[m.nv];
                for (int t = 0; t < m.nt; t++) for (int k = 0; k < 3; k++) vmat[m.t[t * 3 + k]] = m.m[t];
                Surf s = new Surf();
                for (int i = 0; i < m.nv; i++) {
                    int o = i * Mesh.S;
                    s.reset();
                    s.px = m.v[o]; s.py = m.v[o + 1]; s.pz = m.v[o + 2];
                    s.nx = m.v[o + 3]; s.ny = m.v[o + 4]; s.nz = m.v[o + 5];
                    s.tx = m.v[o + 6]; s.ty = m.v[o + 7]; s.tz = m.v[o + 8];
                    s.u = m.v[o + 9]; s.v = m.v[o + 10];
                    mats[vmat[i]].eval(s);
                    double bx = s.ny * s.tz - s.nz * s.ty, by = s.nz * s.tx - s.nx * s.tz, bz = s.nx * s.ty - s.ny * s.tx;
                    double nx = s.nx - s.dt * s.tx - s.db * bx, ny = s.ny - s.dt * s.ty - s.db * by, nz = s.nz - s.dt * s.tz - s.db * bz;
                    double nl = Math.sqrt(nx * nx + ny * ny + nz * nz);
                    int k = i * VK;
                    c[k] = (float) s.r; c[k + 1] = (float) s.g; c[k + 2] = (float) s.b; c[k + 3] = (float) s.metal;
                    c[k + 4] = (float) s.rough; c[k + 5] = (float) s.aniso; c[k + 6] = (float) s.clear; c[k + 7] = (float) s.clearRough;
                    c[k + 8] = (float) s.irid; c[k + 9] = (float) s.sheen; c[k + 10] = (float) s.cavity; c[k + 11] = (float) s.er;
                    c[k + 12] = (float) s.eg; c[k + 13] = (float) s.eb; c[k + 14] = (float) s.xr; c[k + 15] = (float) s.xg;
                    c[k + 16] = (float) s.xb; c[k + 17] = (float) s.transl; c[k + 18] = (float) s.specTint;
                    c[k + 19] = (float) (nx / nl); c[k + 20] = (float) (ny / nl); c[k + 21] = (float) (nz / nl);
                }
                vs = c;
                return c;
            }
        }
    }

    static final int VK = 22;

    /** Output of one bake: base sprite and optional emissive overlay (both premultiplied ARGB). */
    static final class Out {
        BufferedImage base, emis;
    }

    /** Scratch buffers per thread. */
    private static final class Scratch {
        float[] zb, b1, b2, sm; int[] id; float[] vx, vy, vz, sx, sy, ao;
        float[] hr, hg, hb, ha, er, eg, eb, ea;
        void ensure(int n, int nsm, int nv) {
            if (zb == null || zb.length < n) {
                zb = new float[n]; b1 = new float[n]; b2 = new float[n]; id = new int[n]; ao = new float[n];
                hr = new float[n]; hg = new float[n]; hb = new float[n]; ha = new float[n];
                er = new float[n]; eg = new float[n]; eb = new float[n]; ea = new float[n];
            }
            if (sm == null || sm.length < nsm) sm = new float[nsm];
            if (vx == null || vx.length < nv) { vx = new float[nv]; vy = new float[nv]; vz = new float[nv]; sx = new float[nv]; sy = new float[nv]; }
        }
    }

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    /** Rotation matrix for an in-plane turn by angle a (Java2D convention: +a turns clockwise on screen). */
    static double[] rotZ(double a) {
        double c = Math.cos(a), s = Math.sin(a);
        return new double[]{c, -s, 0, s, c, 0, 0, 0, 1};
    }

    static double[] mul(double[] a, double[] b) {
        double[] r = new double[9];
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) {
            r[i * 3 + j] = a[i * 3] * b[j] + a[i * 3 + 1] * b[3 + j] + a[i * 3 + 2] * b[6 + j];
        }
        return r;
    }

    /** Rotation about an arbitrary unit axis. */
    static double[] rotAxis(double ax, double ay, double az, double ang) {
        double l = Math.sqrt(ax * ax + ay * ay + az * az);
        ax /= l; ay /= l; az /= l;
        double c = Math.cos(ang), s = Math.sin(ang), t = 1 - c;
        return new double[]{
                t * ax * ax + c, t * ax * ay - s * az, t * ax * az + s * ay,
                t * ax * ay + s * az, t * ay * ay + c, t * ay * az - s * ax,
                t * ax * az - s * ay, t * ay * az + s * ax, t * az * az + c};
    }

    static Out render(Model md, double[] rot) {
        Mesh m = md.mesh;
        int ss = md.ss, W = md.size * ss, n = W * W;
        double scale = md.ppu * ss, c0 = W / 2.0;
        int nsm = Math.max(64, (int) (W * 0.8));
        Scratch sc = SCRATCH.get();
        sc.ensure(n, nsm * nsm, m.nv);
        float[] zb = sc.zb, b1 = sc.b1, b2 = sc.b2, sm = sc.sm, ao = sc.ao;
        int[] id = sc.id;
        java.util.Arrays.fill(zb, 0, n, Float.NEGATIVE_INFINITY);
        java.util.Arrays.fill(id, 0, n, -1);

        // ---- transform vertices to view space (model units)
        float[] vx = sc.vx, vy = sc.vy, vz = sc.vz, sx = sc.sx, sy = sc.sy;
        float[] v = m.v;
        for (int i = 0; i < m.nv; i++) {
            int o = i * Mesh.S;
            double x = v[o], y = v[o + 1], z = v[o + 2];
            vx[i] = (float) (rot[0] * x + rot[1] * y + rot[2] * z);
            vy[i] = (float) (rot[3] * x + rot[4] * y + rot[5] * z);
            vz[i] = (float) (rot[6] * x + rot[7] * y + rot[8] * z);
            sx[i] = (float) (vx[i] * scale + c0);
            sy[i] = (float) (vy[i] * scale + c0);
        }
        rasterize(m, sx, sy, vz, W, W, zb, id, b1, b2);

        // ---- shadow map along the Sun
        double[] ax = norm(cross(v3(0, 0, 1), v3(LX, LY, LZ)));
        double[] ay = cross(v3(LX, LY, LZ), ax);
        double rb = m.bound * 1.05 + 1;
        double smScale = nsm / (2 * rb);
        java.util.Arrays.fill(sm, 0, nsm * nsm, Float.NEGATIVE_INFINITY);
        for (int i = 0; i < m.nv; i++) {
            double x = vx[i], y = vy[i], z = vz[i];
            sx[i] = (float) ((x * ax[0] + y * ax[1] + z * ax[2] + rb) * smScale);
            sy[i] = (float) ((x * ay[0] + y * ay[1] + z * ay[2] + rb) * smScale);
        }
        float[] dl = new float[m.nv];
        for (int i = 0; i < m.nv; i++) dl[i] = (float) (vx[i] * LX + vy[i] * LY + vz[i] * LZ);
        rasterDepth(m, sx, sy, dl, nsm, nsm, sm);

        // ---- ambient occlusion (horizon based, on the view depth buffer)
        int aoR = Math.max(2, (int) Math.round(md.aoRadius * scale));
        computeAO(zb, id, W, aoR, scale, md.aoStrength, ao);

        // ---- shading
        Surf s = new Surf();
        double[] env = new double[3];
        Rig rig = md.rig;
        float[] hr = sc.hr, hg = sc.hg, hb = sc.hb, ha = sc.ha, er = sc.er, eg = sc.eg, eb = sc.eb, ea = sc.ea;
        boolean wantE = md.emissiveLayer;
        float[] vc = md.vertexShade ? md.vertexCache() : null;
        for (int p = 0; p < n; p++) {
            int t = id[p];
            if (t < 0) { ha[p] = 0; ea[p] = 0; continue; }
            int ia = m.t[t * 3], ib = m.t[t * 3 + 1], ic = m.t[t * 3 + 2];
            float w1 = b1[p], w2 = b2[p], w0 = 1 - w1 - w2;
            int oa = ia * Mesh.S, ob = ib * Mesh.S, oc = ic * Mesh.S;
            s.reset();
            s.px = w0 * v[oa] + w1 * v[ob] + w2 * v[oc];
            s.py = w0 * v[oa + 1] + w1 * v[ob + 1] + w2 * v[oc + 1];
            s.pz = w0 * v[oa + 2] + w1 * v[ob + 2] + w2 * v[oc + 2];
            double nx = w0 * v[oa + 3] + w1 * v[ob + 3] + w2 * v[oc + 3];
            double ny = w0 * v[oa + 4] + w1 * v[ob + 4] + w2 * v[oc + 4];
            double nz = w0 * v[oa + 5] + w1 * v[ob + 5] + w2 * v[oc + 5];
            double nl = Math.sqrt(nx * nx + ny * ny + nz * nz);
            nx /= nl; ny /= nl; nz /= nl;
            double tx = w0 * v[oa + 6] + w1 * v[ob + 6] + w2 * v[oc + 6];
            double ty = w0 * v[oa + 7] + w1 * v[ob + 7] + w2 * v[oc + 7];
            double tz = w0 * v[oa + 8] + w1 * v[ob + 8] + w2 * v[oc + 8];
            double d = tx * nx + ty * ny + tz * nz;
            tx -= d * nx; ty -= d * ny; tz -= d * nz;
            double tl = Math.sqrt(tx * tx + ty * ty + tz * tz);
            if (tl < 1e-9) { tx = 1; ty = 0; tz = 0; tl = 1; }
            tx /= tl; ty /= tl; tz /= tl;
            s.nx = nx; s.ny = ny; s.nz = nz; s.tx = tx; s.ty = ty; s.tz = tz;
            if (vc != null) {
                int ka = ia * VK, kb = ib * VK, kc = ic * VK;
                s.r = w0 * vc[ka] + w1 * vc[kb] + w2 * vc[kc];
                s.g = w0 * vc[ka + 1] + w1 * vc[kb + 1] + w2 * vc[kc + 1];
                s.b = w0 * vc[ka + 2] + w1 * vc[kb + 2] + w2 * vc[kc + 2];
                s.metal = w0 * vc[ka + 3] + w1 * vc[kb + 3] + w2 * vc[kc + 3];
                s.rough = w0 * vc[ka + 4] + w1 * vc[kb + 4] + w2 * vc[kc + 4];
                s.aniso = w0 * vc[ka + 5] + w1 * vc[kb + 5] + w2 * vc[kc + 5];
                s.clear = w0 * vc[ka + 6] + w1 * vc[kb + 6] + w2 * vc[kc + 6];
                s.clearRough = w0 * vc[ka + 7] + w1 * vc[kb + 7] + w2 * vc[kc + 7];
                s.irid = w0 * vc[ka + 8] + w1 * vc[kb + 8] + w2 * vc[kc + 8];
                s.sheen = w0 * vc[ka + 9] + w1 * vc[kb + 9] + w2 * vc[kc + 9];
                s.cavity = w0 * vc[ka + 10] + w1 * vc[kb + 10] + w2 * vc[kc + 10];
                s.er = w0 * vc[ka + 11] + w1 * vc[kb + 11] + w2 * vc[kc + 11];
                s.eg = w0 * vc[ka + 12] + w1 * vc[kb + 12] + w2 * vc[kc + 12];
                s.eb = w0 * vc[ka + 13] + w1 * vc[kb + 13] + w2 * vc[kc + 13];
                s.xr = w0 * vc[ka + 14] + w1 * vc[kb + 14] + w2 * vc[kc + 14];
                s.xg = w0 * vc[ka + 15] + w1 * vc[kb + 15] + w2 * vc[kc + 15];
                s.xb = w0 * vc[ka + 16] + w1 * vc[kb + 16] + w2 * vc[kc + 16];
                s.transl = w0 * vc[ka + 17] + w1 * vc[kb + 17] + w2 * vc[kc + 17];
                s.specTint = w0 * vc[ka + 18] + w1 * vc[kb + 18] + w2 * vc[kc + 18];
                nx = w0 * vc[ka + 19] + w1 * vc[kb + 19] + w2 * vc[kc + 19];
                ny = w0 * vc[ka + 20] + w1 * vc[kb + 20] + w2 * vc[kc + 20];
                nz = w0 * vc[ka + 21] + w1 * vc[kb + 21] + w2 * vc[kc + 21];
                nl = Math.sqrt(nx * nx + ny * ny + nz * nz);
                nx /= nl; ny /= nl; nz /= nl;
            } else {
                s.u = w0 * v[oa + 9] + w1 * v[ob + 9] + w2 * v[oc + 9];
                s.v = w0 * v[oa + 10] + w1 * v[ob + 10] + w2 * v[oc + 10];
                md.mats[m.m[t]].eval(s);
            }

            // object -> view
            double Nx = rot[0] * nx + rot[1] * ny + rot[2] * nz, Ny = rot[3] * nx + rot[4] * ny + rot[5] * nz, Nz = rot[6] * nx + rot[7] * ny + rot[8] * nz;
            double Tx = rot[0] * tx + rot[1] * ty + rot[2] * tz, Ty = rot[3] * tx + rot[4] * ty + rot[5] * tz, Tz = rot[6] * tx + rot[7] * ty + rot[8] * tz;
            double Bx = Ny * Tz - Nz * Ty, By = Nz * Tx - Nx * Tz, Bz = Nx * Ty - Ny * Tx;
            if (s.dt != 0 || s.db != 0) {
                Nx -= s.dt * Tx + s.db * Bx; Ny -= s.dt * Ty + s.db * By; Nz -= s.dt * Tz + s.db * Bz;
                double l2 = Math.sqrt(Nx * Nx + Ny * Ny + Nz * Nz);
                Nx /= l2; Ny /= l2; Nz /= l2;
                d = Tx * Nx + Ty * Ny + Tz * Nz;
                Tx -= d * Nx; Ty -= d * Ny; Tz -= d * Nz;
                tl = Math.sqrt(Tx * Tx + Ty * Ty + Tz * Tz);
                if (tl > 1e-9) { Tx /= tl; Ty /= tl; Tz /= tl; }
                Bx = Ny * Tz - Nz * Ty; By = Nz * Tx - Nx * Tz; Bz = Nx * Ty - Ny * Tx;
            }
            // view position (model units)
            int px = p % W, py = p / W;
            double Px = (px + 0.5 - c0) / scale, Py = (py + 0.5 - c0) / scale, Pz = zb[p];
            // shadow (3x3 PCF)
            double gs = (Px * ax[0] + Py * ax[1] + Pz * ax[2] + rb) * smScale - 0.5;
            double gt = (Px * ay[0] + Py * ay[1] + Pz * ay[2] + rb) * smScale - 0.5;
            double dd = Px * LX + Py * LY + Pz * LZ;
            double NdLg = Nx * LX + Ny * LY + Nz * LZ;
            double bias = md.shadowBias * (1.0 + 2.5 * (1 - Math.max(0, NdLg)));
            int gi = (int) Math.round(gs), gj = (int) Math.round(gt);
            int lit = 0, tot = 0;
            for (int oy = -1; oy <= 1; oy++) {
                int jj = gj + oy;
                if (jj < 0 || jj >= nsm) continue;
                for (int ox = -1; ox <= 1; ox++) {
                    int ii = gi + ox;
                    if (ii < 0 || ii >= nsm) continue;
                    tot++;
                    if (dd >= sm[jj * nsm + ii] - bias) lit++;
                }
            }
            double shadow = tot == 0 ? 1 : (double) lit / tot;
            double occ = ao[p] * s.cavity;

            // --- BRDF
            double NdV = Math.max(1e-3, Nz);
            double NdL = Nx * LX + Ny * LY + Nz * LZ;
            double ar = s.r, ag = s.g, ab = s.b, metal = s.metal;
            double rough = clamp(s.rough, 0.03, 1);
            double f0r = 0.04 + (ar - 0.04) * metal, f0g = 0.04 + (ag - 0.04) * metal, f0b = 0.04 + (ab - 0.04) * metal;
            if (s.specTint > 0) { f0r *= lerp(1, ar * 2.5, s.specTint); f0g *= lerp(1, ag * 2.5, s.specTint); f0b *= lerp(1, ab * 2.5, s.specTint); }
            if (s.irid > 0) { // thin film: hue rotates with the viewing angle
                double ph = (1 - NdV) * 1.6 + 0.55 + 0.25 * noise(s.px * 0.12, s.py * 0.12, s.pz * 0.12);
                double ir = 0.5 + 0.5 * Math.cos(6.2832 * (ph)), ig = 0.5 + 0.5 * Math.cos(6.2832 * (ph + 0.33)), ibb = 0.5 + 0.5 * Math.cos(6.2832 * (ph + 0.67));
                double k = s.irid;
                f0r = lerp(f0r, f0r * 0.6 + ir * 0.11, k); f0g = lerp(f0g, f0g * 0.6 + ig * 0.11, k); f0b = lerp(f0b, f0b * 0.6 + ibb * 0.11, k);
            }
            double cr = 0, cg = 0, cb = 0;
            double sunR = rig.sun * rig.sr, sunG = rig.sun * rig.sg, sunB = rig.sun * rig.sb;
            double wrap = s.transl * 0.5;
            double NdLw = (NdL + wrap) / (1 + wrap);
            if (NdLw > 0 && shadow > 0) {
                double Hx = LX, Hy = LY, Hz = LZ + 1;
                double hl = Math.sqrt(Hx * Hx + Hy * Hy + Hz * Hz);
                Hx /= hl; Hy /= hl; Hz /= hl;
                double NdH = Math.max(0, Nx * Hx + Ny * Hy + Nz * Hz);
                double VdH = Math.max(0, Hz);
                double a = rough * rough;
                double at = Math.max(0.002, a * (1 - s.aniso)), ab2 = Math.max(0.002, a * (1 + s.aniso));
                double TdH = Tx * Hx + Ty * Hy + Tz * Hz, BdH = Bx * Hx + By * Hy + Bz * Hz;
                double q = (TdH * TdH) / (at * at) + (BdH * BdH) / (ab2 * ab2) + NdH * NdH;
                double D = 1.0 / (Math.PI * at * ab2 * q * q);
                double nl0 = Math.max(1e-3, NdL);
                double ga = Math.sqrt(at * ab2);
                double G = g1(NdV, ga) * g1(nl0, ga);
                double fw = Math.pow(1 - VdH, 5);
                double Fr = f0r + (1 - f0r) * fw, Fg = f0g + (1 - f0g) * fw, Fb = f0b + (1 - f0b) * fw;
                double spec = NdL > 0 ? D * G / (4 * NdV * nl0) * NdL : 0;
                spec = Math.min(spec, 60);
                double kd = (1 - metal);
                double diff = NdLw * kd;
                cr += (ar * diff * (1 - Fr * 0.5) + spec * Fr) * sunR * shadow;
                cg += (ag * diff * (1 - Fg * 0.5) + spec * Fg) * sunG * shadow;
                cb += (ab * diff * (1 - Fb * 0.5) + spec * Fb) * sunB * shadow;
                if (s.clear > 0 && NdL > 0) {
                    double ca = s.clearRough * s.clearRough;
                    double q2 = NdH * NdH * (ca * ca - 1) + 1;
                    double Dc = ca * ca / (Math.PI * q2 * q2);
                    double Gc = g1(NdV, ca) * g1(nl0, ca);
                    double Fc = 0.04 + 0.96 * fw;
                    double sc2 = Math.min(80, Dc * Gc / (4 * NdV * nl0) * NdL) * Fc * s.clear * shadow;
                    cr += sc2 * sunR; cg += sc2 * sunG; cb += sc2 * sunB;
                }
            }
            // ambient diffuse from the environment (irradiance approximated by a rough lookup around N)
            env(rig, Nx, Ny, Nz, 1.0, env);
            double kd = (1 - metal);
            double amb = rig.ambient * occ;
            double ad = rig.ambDiffuse; cr += ar * kd * env[0] * amb * ad; cg += ag * kd * env[1] * amb * ad; cb += ab * kd * env[2] * amb * ad;
            // specular environment
            double Rx = 2 * NdV * Nx, Ry = 2 * NdV * Ny, Rz = 2 * NdV * Nz - 1;
            if (s.aniso != 0) { // bend the reflection toward the long axis of the lobe
                double bend = s.aniso * rough * 0.6;
                double bd = Rx * Bx + Ry * By + Rz * Bz;
                Rx -= Bx * bd * bend; Ry -= By * bd * bend; Rz -= Bz * bd * bend;
            }
            env(rig, Rx, Ry, Rz, rough, env);
            double fr = Math.pow(1 - NdV, 5);
            double mr = Math.max(1 - rough, f0r), mg = Math.max(1 - rough, f0g), mb = Math.max(1 - rough, f0b);
            double Er = f0r + (mr - f0r) * fr, Eg = f0g + (mg - f0g) * fr, Eb = f0b + (mb - f0b) * fr;
            double so = rig.ambient * Math.min(1, occ * 1.15);
            cr += env[0] * Er * so; cg += env[1] * Eg * so; cb += env[2] * Eb * so;
            if (s.clear > 0) {
                env(rig, 2 * NdV * Nx, 2 * NdV * Ny, 2 * NdV * Nz - 1, s.clearRough, env);
                double Fc = (0.04 + 0.96 * fr) * s.clear * so;
                cr += env[0] * Fc; cg += env[1] * Fc; cb += env[2] * Fc;
            }
            if (s.transl > 0) { // light scattered through thin edges
                double back = Math.max(0, -NdL) * 0.25 + Math.pow(1 - NdV, 2) * 0.35;
                double k = s.transl * back * rig.sun * 0.35;
                cr += ar * k * rig.sr; cg += ag * k * rig.sg; cb += ab * k * rig.sb;
            }
            if (s.sheen > 0) { // dusty rim sheen
                double rim = Math.pow(1 - NdV, 3) * s.sheen * Math.max(0.15, NdLw);
                cr += rim * ar * rig.sun * 0.5; cg += rim * ag * rig.sun * 0.5; cb += rim * ab * rig.sun * 0.5;
            }
            cr += s.er; cg += s.eg; cb += s.eb;
            double ex = rig.exposure;
            hr[p] = (float) tone(cr * ex); hg[p] = (float) tone(cg * ex); hb[p] = (float) tone(cb * ex); ha[p] = 1;
            if (wantE) {
                double xr = s.xr * ex, xg = s.xg * ex, xb = s.xb * ex;
                double mx = Math.max(xr, Math.max(xg, xb));
                if (mx > 1e-4) {
                    // overlay colour = tonemapped (base + emission); alpha = how much the overlay replaces the base
                    double orr = tone(cr * ex + xr), org = tone(cg * ex + xg), orb = tone(cb * ex + xb);
                    double al = clamp(mx * 1.2, 0, 1);
                    er[p] = (float) orr; eg[p] = (float) org; eb[p] = (float) orb; ea[p] = (float) al;
                } else ea[p] = 0;
            }
        }

        Out out = new Out();
        out.base = downsample(hr, hg, hb, ha, W, ss, md.outline, md.outlineRGB);
        if (wantE) out.emis = downsampleOverlay(er, eg, eb, ea, ha, W, ss);
        return out;
    }

    private static double g1(double x, double a) {
        double a2 = a * a;
        return 2 * x / (x + Math.sqrt(a2 + (1 - a2) * x * x));
    }

    /** ACES filmic approximation (Narkowicz) followed by the sRGB transfer curve. Output 0..1. */
    private static final int TONE_N = 4096;
    private static final double TONE_MAX = 16;
    private static final float[] TONE = new float[TONE_N + 1];
    static {
        for (int i = 0; i <= TONE_N; i++) { double q = (double) i / TONE_N; TONE[i] = (float) toneExact(q * q * TONE_MAX); }
    }

    static double tone(double x) {
        if (x <= 0) return 0;
        if (x >= TONE_MAX) return 1;
        double f = Math.sqrt(x / TONE_MAX) * TONE_N;
        int i = (int) f;
        return TONE[i] + (TONE[i + 1] - TONE[i]) * (f - i);
    }

    static double toneExact(double x) {
        if (x <= 0) return 0;
        double y = (x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14);
        if (y >= 1) return 1;
        return y <= 0.0031308 ? 12.92 * y : 1.055 * Math.pow(y, 1 / 2.4) - 0.055;
    }

    static double clamp(double v, double lo, double hi) { return v < lo ? lo : v > hi ? hi : v; }

    static double lerp(double a, double b, double t) { return a + (b - a) * t; }

    static double smooth(double e0, double e1, double x) {
        double t = clamp((x - e0) / (e1 - e0), 0, 1);
        return t * t * (3 - 2 * t);
    }

    // ------------------------------------------------------------------------------------------------ raster
    private static void rasterize(Mesh m, float[] sx, float[] sy, float[] sz, int W, int H,
                                  float[] zb, int[] id, float[] b1, float[] b2) {
        int[] t = m.t;
        for (int k = 0; k < m.nt; k++) {
            int a = t[k * 3], b = t[k * 3 + 1], c = t[k * 3 + 2];
            float x0 = sx[a], y0 = sy[a], x1 = sx[b], y1 = sy[b], x2 = sx[c], y2 = sy[c];
            float area = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0);
            if (Math.abs(area) < 1e-8f) continue;
            int minX = Math.max(0, (int) Math.floor(Math.min(x0, Math.min(x1, x2)) - 0.5f));
            int maxX = Math.min(W - 1, (int) Math.ceil(Math.max(x0, Math.max(x1, x2)) - 0.5f));
            int minY = Math.max(0, (int) Math.floor(Math.min(y0, Math.min(y1, y2)) - 0.5f));
            int maxY = Math.min(H - 1, (int) Math.ceil(Math.max(y0, Math.max(y1, y2)) - 0.5f));
            if (minX > maxX || minY > maxY) continue;
            float inv = 1f / area;
            float z0 = sz[a], z1 = sz[b], z2 = sz[c];
            for (int py = minY; py <= maxY; py++) {
                float cy = py + 0.5f;
                for (int px = minX; px <= maxX; px++) {
                    float cx = px + 0.5f;
                    float w0 = ((x2 - x1) * (cy - y1) - (y2 - y1) * (cx - x1)) * inv;
                    if (w0 < -1e-5f) continue;
                    float w1 = ((x0 - x2) * (cy - y2) - (y0 - y2) * (cx - x2)) * inv;
                    if (w1 < -1e-5f) continue;
                    float w2 = 1 - w0 - w1;
                    if (w2 < -1e-5f) continue;
                    float z = w0 * z0 + w1 * z1 + w2 * z2;
                    int i = py * W + px;
                    if (z > zb[i]) { zb[i] = z; id[i] = k; b1[i] = w1; b2[i] = w2; }
                }
            }
        }
    }

    private static void rasterDepth(Mesh m, float[] sx, float[] sy, float[] sz, int W, int H, float[] zb) {
        int[] t = m.t;
        for (int k = 0; k < m.nt; k++) {
            int a = t[k * 3], b = t[k * 3 + 1], c = t[k * 3 + 2];
            float x0 = sx[a], y0 = sy[a], x1 = sx[b], y1 = sy[b], x2 = sx[c], y2 = sy[c];
            float area = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0);
            if (Math.abs(area) < 1e-8f) continue;
            int minX = Math.max(0, (int) Math.floor(Math.min(x0, Math.min(x1, x2)) - 0.5f));
            int maxX = Math.min(W - 1, (int) Math.ceil(Math.max(x0, Math.max(x1, x2)) - 0.5f));
            int minY = Math.max(0, (int) Math.floor(Math.min(y0, Math.min(y1, y2)) - 0.5f));
            int maxY = Math.min(H - 1, (int) Math.ceil(Math.max(y0, Math.max(y1, y2)) - 0.5f));
            float inv = 1f / area;
            float z0 = sz[a], z1 = sz[b], z2 = sz[c];
            for (int py = minY; py <= maxY; py++) {
                float cy = py + 0.5f;
                for (int px = minX; px <= maxX; px++) {
                    float cx = px + 0.5f;
                    float w0 = ((x2 - x1) * (cy - y1) - (y2 - y1) * (cx - x1)) * inv;
                    if (w0 < -1e-5f) continue;
                    float w1 = ((x0 - x2) * (cy - y2) - (y0 - y2) * (cx - x2)) * inv;
                    if (w1 < -1e-5f) continue;
                    float w2 = 1 - w0 - w1;
                    if (w2 < -1e-5f) continue;
                    float z = w0 * z0 + w1 * z1 + w2 * z2;
                    int i = py * W + px;
                    if (z > zb[i]) zb[i] = z;
                }
            }
        }
    }

    private static final double[] AO_DX = new double[8], AO_DY = new double[8];
    static {
        for (int i = 0; i < 8; i++) { AO_DX[i] = Math.cos(i * Math.PI / 4 + 0.2); AO_DY[i] = Math.sin(i * Math.PI / 4 + 0.2); }
    }

    /**
     * Horizon-based AO on the top-down height (depth) buffer: 8 directions x 3 distances, integer offsets
     * precomputed, horizon sine approximated by dz / (dz + d) (monotonic, no square root).
     */
    private static void computeAO(float[] zb, int[] id, int W, int rad, double scale, double strength, float[] ao) {
        int[] steps = {Math.max(1, rad / 4), Math.max(2, rad / 2), rad};
        int[] ox = new int[24], oy = new int[24];
        float[] inv = new float[24];
        for (int d = 0; d < 8; d++) for (int k = 0; k < 3; k++) {
            ox[d * 3 + k] = (int) Math.round(AO_DX[d] * steps[k]);
            oy[d * 3 + k] = (int) Math.round(AO_DY[d] * steps[k]);
            inv[d * 3 + k] = steps[k];
        }
        float sc = (float) scale, k = (float) (strength * 1.3 / 8);
        for (int py = 0; py < W; py++) {
            for (int px = 0; px < W; px++) {
                int p = py * W + px;
                if (id[p] < 0) { ao[p] = 1; continue; }
                float z = zb[p], occ = 0;
                for (int d = 0; d < 8; d++) {
                    float best = 0;
                    for (int j = d * 3; j < d * 3 + 3; j++) {
                        int qx = px + ox[j], qy = py + oy[j];
                        if (qx < 0 || qy < 0 || qx >= W || qy >= W) continue;
                        int q = qy * W + qx;
                        if (id[q] < 0) continue;
                        float dz = (zb[q] - z) * sc;
                        if (dz <= 0) continue;
                        float sn = dz / (dz + inv[j]);
                        if (sn > best) best = sn;
                    }
                    occ += best;
                }
                ao[p] = Math.max(0.15f, 1 - occ * k);
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ output
    private static BufferedImage downsample(float[] r, float[] g, float[] b, float[] a, int W, int ss, double outline, int orgb) {
        int w = W / ss;
        BufferedImage img = new BufferedImage(w, w, BufferedImage.TYPE_INT_ARGB_PRE);
        int[] px = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
        float[] al = new float[w * w];
        float[] cr = new float[w * w], cg = new float[w * w], cb = new float[w * w];
        float inv = 1f / (ss * ss);
        for (int y = 0; y < w; y++) {
            for (int x = 0; x < w; x++) {
                float sr = 0, sg = 0, sb = 0, sa = 0;
                for (int j = 0; j < ss; j++) {
                    int row = (y * ss + j) * W + x * ss;
                    for (int i = 0; i < ss; i++) {
                        int q = row + i;
                        float aa = a[q];
                        if (aa <= 0) continue;
                        sr += r[q] * aa; sg += g[q] * aa; sb += b[q] * aa; sa += aa;
                    }
                }
                int o = y * w + x;
                al[o] = sa * inv; cr[o] = sr * inv; cg[o] = sg * inv; cb[o] = sb * inv;
            }
        }
        float or = ((orgb >> 16) & 255) / 255f, og = ((orgb >> 8) & 255) / 255f, ob = (orgb & 255) / 255f;
        for (int y = 0; y < w; y++) {
            for (int x = 0; x < w; x++) {
                int o = y * w + x;
                float A = al[o], R = cr[o], G = cg[o], B = cb[o];
                if (outline > 0 && A < 0.999f) {
                    float m = 0;
                    for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                        int xx = x + dx, yy = y + dy;
                        if (xx < 0 || yy < 0 || xx >= w || yy >= w) continue;
                        float k = (dx != 0 && dy != 0) ? 0.7f : 1f;
                        m = Math.max(m, al[yy * w + xx] * k);
                    }
                    float h = (float) (m * outline) * (1 - A);
                    R += or * h; G += og * h; B += ob * h; A += h;
                }
                int ia = Math.round(Math.min(1, A) * 255);
                int ir = Math.round(Math.min(1, R) * 255), ig = Math.round(Math.min(1, G) * 255), ib = Math.round(Math.min(1, B) * 255);
                ir = Math.min(ir, ia); ig = Math.min(ig, ia); ib = Math.min(ib, ia);
                px[o] = (ia << 24) | (ir << 16) | (ig << 8) | ib;
            }
        }
        return img;
    }

    private static BufferedImage downsampleOverlay(float[] r, float[] g, float[] b, float[] a, float[] cov, int W, int ss) {
        int w = W / ss;
        BufferedImage img = new BufferedImage(w, w, BufferedImage.TYPE_INT_ARGB_PRE);
        int[] px = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
        float inv = 1f / (ss * ss);
        boolean any = false;
        for (int y = 0; y < w; y++) {
            for (int x = 0; x < w; x++) {
                float sr = 0, sg = 0, sb = 0, sa = 0;
                for (int j = 0; j < ss; j++) {
                    int row = (y * ss + j) * W + x * ss;
                    for (int i = 0; i < ss; i++) {
                        int q = row + i;
                        if (cov[q] <= 0) continue;
                        float aa = a[q];
                        if (aa <= 0) continue;
                        sr += r[q] * aa; sg += g[q] * aa; sb += b[q] * aa; sa += aa;
                    }
                }
                sr *= inv; sg *= inv; sb *= inv; sa *= inv;
                int ia = Math.round(Math.min(1, sa) * 255);
                if (ia > 0) any = true;
                int ir = Math.min(ia, Math.round(Math.min(1, sr) * 255)), ig = Math.min(ia, Math.round(Math.min(1, sg) * 255)), ib = Math.min(ia, Math.round(Math.min(1, sb) * 255));
                px[y * w + x] = (ia << 24) | (ir << 16) | (ig << 8) | ib;
            }
        }
        return any ? img : null;
    }

    // ================================================================================================ noise
    static double hash(int x, int y, int z) {
        int h = x * 374761393 + y * 668265263 + z * 1274126177;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / (double) 0x1000000;
    }

    static double hash2(int x, int y) { return hash(x, y, 9187); }

    /** Value noise in [0,1]. */
    static double noise(double x, double y, double z) {
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y), iz = (int) Math.floor(z);
        double fx = x - ix, fy = y - iy, fz = z - iz;
        fx = fx * fx * (3 - 2 * fx); fy = fy * fy * (3 - 2 * fy); fz = fz * fz * (3 - 2 * fz);
        double a = lerp(hash(ix, iy, iz), hash(ix + 1, iy, iz), fx);
        double b = lerp(hash(ix, iy + 1, iz), hash(ix + 1, iy + 1, iz), fx);
        double c = lerp(hash(ix, iy, iz + 1), hash(ix + 1, iy, iz + 1), fx);
        double d = lerp(hash(ix, iy + 1, iz + 1), hash(ix + 1, iy + 1, iz + 1), fx);
        return lerp(lerp(a, b, fy), lerp(c, d, fy), fz);
    }

    static double fbm(double x, double y, double z, int oct) {
        double s = 0, amp = 0.5, tot = 0;
        for (int i = 0; i < oct; i++) {
            s += noise(x, y, z) * amp;
            tot += amp;
            x = x * 2.03 + 17.1; y = y * 2.03 + 3.7; z = z * 2.03 + 11.3;
            amp *= 0.5;
        }
        return s / tot;
    }

    /** Ridged noise: 1 at the ridge lines, used for veins and cracks. */
    static double ridge(double x, double y, double z) {
        double n = noise(x, y, z) * 2 - 1;
        return 1 - Math.abs(n);
    }

    /** sRGB 0..255 component to linear. */
    static double lin(int c) {
        double v = c / 255.0;
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    /** Hex colour to linear rgb. */
    static double[] col(int rgb) {
        return new double[]{lin((rgb >> 16) & 255), lin((rgb >> 8) & 255), lin(rgb & 255)};
    }
}
