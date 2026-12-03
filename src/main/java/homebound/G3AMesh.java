package homebound;

import com.jme3.bounding.BoundingBox;
import com.jme3.scene.Mesh;
import com.jme3.scene.VertexBuffer;
import com.jme3.util.BufferUtils;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * Converts the procedural {@link R3} models (the same geometry and the same per-pixel material functions the 2D
 * bakes used) into GPU meshes:
 * <ol>
 *   <li>longest-edge bisection until every edge is shorter than {@code maxEdge} model units, so the per-vertex
 *       material bake resolves detail at about one screen pixel;</li>
 *   <li>every vertex evaluates its R3 material (albedo, metal, roughness, anisotropy, clear coat, iridescence,
 *       sheen, cavity, translucency, base and animated emission, bump-perturbed normal);</li>
 *   <li>axes are mapped from R3 object space (+x forward, +y starboard, +z toward the camera) to jME local space
 *       (x, z, y), and the winding is fixed so front faces agree with the normals.</li>
 * </ol>
 * The fragment shader (G3AActor) then runs the same BRDF per pixel and adds per-pixel detail by class id.
 */
final class G3AMesh {
    private G3AMesh() { }

    /** Per-material shader class: 0 plain, 1 hull steel/tiles, 2 chitin, 3 brushed flap, 4 tiled flap, 5 rock. */
    static Mesh build(R3.Model md, double maxEdge, int[] clsOfMat) { return build(md, maxEdge, clsOfMat, 0); }

    /**
     * aoScale > 0 bakes a dent occlusion term into the cavity channel: positions are Laplacian-smoothed over the
     * mesh, and vertices lying below their smoothed surface (crater bowls, cracks) are darkened. aoScale is the
     * dent depth (model units) that reads as fully occluded.
     */
    static Mesh build(R3.Model md, double maxEdge, int[] clsOfMat, double aoScale) { return build(md, maxEdge, clsOfMat, aoScale, 0); }

    /** blur > 0 supersamples every vertex's material over a small tangent-plane cross (anti-aliases fine patterns). */
    static Mesh build(R3.Model md, double maxEdge, int[] clsOfMat, double aoScale, double blur) {
        R3.Mesh src = md.mesh;
        Sub sub = new Sub(src, maxEdge);
        for (int t = 0; t < src.nt; t++) sub.split(src.t[t * 3], src.t[t * 3 + 1], src.t[t * 3 + 2], src.m[t], 0);
        int nv = sub.nv, nt = sub.nt;
        float[] v = sub.v;
        int[] vmat = new int[nv];
        for (int t = 0; t < nt; t++) for (int k = 0; k < 3; k++) vmat[sub.t[t * 3 + k]] = sub.m[t];

        FloatBuffer pos = BufferUtils.createFloatBuffer(nv * 3), nor = BufferUtils.createFloatBuffer(nv * 3),
                tan = BufferUtils.createFloatBuffer(nv * 4), col = BufferUtils.createFloatBuffer(nv * 4),
                tc1 = BufferUtils.createFloatBuffer(nv * 4), tc2 = BufferUtils.createFloatBuffer(nv * 4),
                tc3 = BufferUtils.createFloatBuffer(nv * 3), tc4 = BufferUtils.createFloatBuffer(nv * 3),
                tc5 = BufferUtils.createFloatBuffer(nv * 4);
        float[] ao = aoScale > 0 ? dentAO(sub, aoScale) : null;
        R3.Surf s = new R3.Surf();
        double[] acc = new double[21];
        for (int i = 0; i < nv; i++) {
            int o = i * S;
            int mat = vmat[i];
            java.util.Arrays.fill(acc, 0);
            int ns = blur > 0 ? 5 : 1;
            for (int k = 0; k < ns; k++) {
                double du = k == 1 ? blur : k == 2 ? -blur : 0, dv = k == 3 ? blur : k == 4 ? -blur : 0;
                s.reset();
                s.nx = v[o + 3]; s.ny = v[o + 4]; s.nz = v[o + 5];
                s.tx = v[o + 6]; s.ty = v[o + 7]; s.tz = v[o + 8];
                double bx = s.ny * s.tz - s.nz * s.ty, by = s.nz * s.tx - s.nx * s.tz, bz = s.nx * s.ty - s.ny * s.tx;
                s.px = v[o] + s.tx * du + bx * dv; s.py = v[o + 1] + s.ty * du + by * dv; s.pz = v[o + 2] + s.tz * du + bz * dv;
                s.u = v[o + 9]; s.v = v[o + 10];
                md.mats[mat].eval(s);
                double nx = s.nx - s.dt * s.tx - s.db * bx, ny = s.ny - s.dt * s.ty - s.db * by, nz = s.nz - s.dt * s.tz - s.db * bz;
                double nl = Math.sqrt(nx * nx + ny * ny + nz * nz);
                if (nl < 1e-9) { nx = s.nx; ny = s.ny; nz = s.nz; nl = 1; }
                acc[0] += s.r; acc[1] += s.g; acc[2] += s.b; acc[3] += s.metal; acc[4] += s.rough; acc[5] += s.aniso;
                acc[6] += s.clear; acc[7] += s.clearRough; acc[8] += s.irid; acc[9] += s.sheen; acc[10] += s.cavity; acc[11] += s.transl;
                acc[12] += s.er; acc[13] += s.eg; acc[14] += s.eb; acc[15] += s.xr; acc[16] += s.xg; acc[17] += s.xb;
                acc[18] += nx / nl; acc[19] += ny / nl; acc[20] += nz / nl;
            }
            for (int k = 0; k < 18; k++) acc[k] /= ns;
            s.r = acc[0]; s.g = acc[1]; s.b = acc[2]; s.metal = acc[3]; s.rough = acc[4]; s.aniso = acc[5];
            s.clear = acc[6]; s.clearRough = acc[7]; s.irid = acc[8]; s.sheen = acc[9]; s.cavity = acc[10]; s.transl = acc[11];
            s.er = acc[12]; s.eg = acc[13]; s.eb = acc[14]; s.xr = acc[15]; s.xg = acc[16]; s.xb = acc[17];
            double nx = acc[18], ny = acc[19], nz = acc[20];
            double nl = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (nl < 1e-9) { nx = v[o + 3]; ny = v[o + 4]; nz = v[o + 5]; nl = 1; }
            // R3 (x, y, z) -> jME (x, z, y)
            pos.put(v[o]).put(v[o + 2]).put(v[o + 1]);
            nor.put(v[o + 3]).put(v[o + 5]).put(v[o + 4]);
            tan.put(v[o + 6]).put(v[o + 8]).put(v[o + 7]).put(1f);
            col.put((float) s.r).put((float) s.g).put((float) s.b).put((float) s.metal);
            tc1.put((float) s.rough).put((float) s.aniso).put((float) s.clear).put((float) s.clearRough);
            double cav = s.cavity * (ao == null ? 1 : ao[i]);
            tc2.put((float) s.irid).put((float) s.sheen).put((float) cav).put((float) s.transl);
            tc3.put((float) s.er).put((float) s.eg).put((float) s.eb);
            tc4.put((float) s.xr).put((float) s.xg).put((float) s.xb);
            int cls = clsOfMat == null ? 0 : clsOfMat[Math.min(mat, clsOfMat.length - 1)];
            tc5.put((float) (nx / nl)).put((float) (nz / nl)).put((float) (ny / nl)).put(cls);
        }
        IntBuffer idx = BufferUtils.createIntBuffer(nt * 3);
        for (int t = 0; t < nt; t++) {
            int a = sub.t[t * 3], b = sub.t[t * 3 + 1], c = sub.t[t * 3 + 2];
            // face normal in jME space vs the vertex normals: keep CCW = front = the side the normals point to
            float ax = v[a * S], ay = v[a * S + 2], az = v[a * S + 1];
            float ux = v[b * S] - ax, uy = v[b * S + 2] - ay, uz = v[b * S + 1] - az;
            float wx = v[c * S] - ax, wy = v[c * S + 2] - ay, wz = v[c * S + 1] - az;
            float fx = uy * wz - uz * wy, fy = uz * wx - ux * wz, fz = ux * wy - uy * wx;
            float sx = v[a * S + 3] + v[b * S + 3] + v[c * S + 3];
            float sy = v[a * S + 5] + v[b * S + 5] + v[c * S + 5];
            float sz = v[a * S + 4] + v[b * S + 4] + v[c * S + 4];
            if (fx * sx + fy * sy + fz * sz < 0) idx.put(a).put(c).put(b); else idx.put(a).put(b).put(c);
        }
        Mesh m = new Mesh();
        m.setBuffer(VertexBuffer.Type.Position, 3, pos.flip());
        m.setBuffer(VertexBuffer.Type.Normal, 3, nor.flip());
        m.setBuffer(VertexBuffer.Type.Tangent, 4, tan.flip());
        m.setBuffer(VertexBuffer.Type.Color, 4, col.flip());
        m.setBuffer(VertexBuffer.Type.TexCoord, 4, tc1.flip());
        m.setBuffer(VertexBuffer.Type.TexCoord2, 4, tc2.flip());
        m.setBuffer(VertexBuffer.Type.TexCoord3, 3, tc3.flip());
        m.setBuffer(VertexBuffer.Type.TexCoord4, 3, tc4.flip());
        m.setBuffer(VertexBuffer.Type.TexCoord5, 4, tc5.flip());
        m.setBuffer(VertexBuffer.Type.Index, 3, idx.flip());
        m.updateBound();
        m.updateCounts();
        m.setStatic();
        return m;
    }

    /** A dynamic triangle soup in the G3AActor vertex format (3D debris chunks), rewritten every frame. */
    static final class Soup {
        final Mesh mesh = new Mesh();
        final int cap;
        final FloatBuffer pos, nor, tan, col, tc1, tc2, tc3, tc4, tc5;
        int n;

        Soup(int maxVerts) {
            cap = maxVerts;
            pos = BufferUtils.createFloatBuffer(cap * 3); nor = BufferUtils.createFloatBuffer(cap * 3);
            tan = BufferUtils.createFloatBuffer(cap * 4); col = BufferUtils.createFloatBuffer(cap * 4);
            tc1 = BufferUtils.createFloatBuffer(cap * 4); tc2 = BufferUtils.createFloatBuffer(cap * 4);
            tc3 = BufferUtils.createFloatBuffer(cap * 3); tc4 = BufferUtils.createFloatBuffer(cap * 3);
            tc5 = BufferUtils.createFloatBuffer(cap * 4);
            mesh.setBuffer(VertexBuffer.Type.Position, 3, pos);
            mesh.setBuffer(VertexBuffer.Type.Normal, 3, nor);
            mesh.setBuffer(VertexBuffer.Type.Tangent, 4, tan);
            mesh.setBuffer(VertexBuffer.Type.Color, 4, col);
            mesh.setBuffer(VertexBuffer.Type.TexCoord, 4, tc1);
            mesh.setBuffer(VertexBuffer.Type.TexCoord2, 4, tc2);
            mesh.setBuffer(VertexBuffer.Type.TexCoord3, 3, tc3);
            mesh.setBuffer(VertexBuffer.Type.TexCoord4, 3, tc4);
            mesh.setBuffer(VertexBuffer.Type.TexCoord5, 4, tc5);
            for (VertexBuffer vb : mesh.getBufferList()) vb.setUsage(VertexBuffer.Usage.Stream);
            mesh.setBound(new BoundingBox(new com.jme3.math.Vector3f(640, 0, 360), 2000, 600, 2000));
        }

        void begin() {
            n = 0;
            pos.clear(); nor.clear(); tan.clear(); col.clear(); tc1.clear(); tc2.clear(); tc3.clear(); tc4.clear(); tc5.clear();
        }

        boolean room(int k) { return n + k <= cap; }

        /** One flat-shaded vertex. */
        void vert(float x, float y, float z, float nx, float ny, float nz, float r, float g, float b, float metal,
                  float rough, float er, float eg, float eb) {
            pos.put(x).put(y).put(z);
            nor.put(nx).put(ny).put(nz);
            // any tangent perpendicular to n
            float tx = Math.abs(nx) < 0.9f ? 0 : -nz, ty = Math.abs(nx) < 0.9f ? -nz : 0, tz = Math.abs(nx) < 0.9f ? ny : nx;
            tan.put(tx).put(ty).put(tz).put(1f);
            col.put(r).put(g).put(b).put(metal);
            tc1.put(rough).put(0).put(0).put(0.1f);
            tc2.put(0).put(0.15f).put(1).put(0);
            tc3.put(er).put(eg).put(eb);
            tc4.put(0).put(0).put(0);
            tc5.put(nx).put(ny).put(nz).put(5);
            n++;
        }

        void end() {
            for (VertexBuffer vb : mesh.getBufferList()) {
                java.nio.Buffer b = vb.getData();
                b.flip();
                vb.updateData(b);
            }
            mesh.updateCounts();
        }
    }

    /** Per-vertex occlusion from the depth of each vertex below its Laplacian-smoothed surface. */
    private static float[] dentAO(Sub sub, double scale) {
        int nv = sub.nv, nt = sub.nt;
        float[] v = sub.v;
        // adjacency (CSR) from the triangle list
        int[] deg = new int[nv];
        for (int t = 0; t < nt * 3; t++) deg[sub.t[t]] += 2;
        int[] start = new int[nv + 1];
        for (int i = 0; i < nv; i++) start[i + 1] = start[i] + deg[i];
        int[] adj = new int[start[nv]], fill = new int[nv];
        for (int t = 0; t < nt; t++) {
            int a = sub.t[t * 3], b = sub.t[t * 3 + 1], c = sub.t[t * 3 + 2];
            adj[start[a] + fill[a]++] = b; adj[start[a] + fill[a]++] = c;
            adj[start[b] + fill[b]++] = a; adj[start[b] + fill[b]++] = c;
            adj[start[c] + fill[c]++] = a; adj[start[c] + fill[c]++] = b;
        }
        float[] p = new float[nv * 3], q = new float[nv * 3];
        for (int i = 0; i < nv; i++) { p[i * 3] = v[i * S]; p[i * 3 + 1] = v[i * S + 1]; p[i * 3 + 2] = v[i * S + 2]; }
        for (int it = 0; it < 40; it++) {
            for (int i = 0; i < nv; i++) {
                float sx = 0, sy = 0, sz = 0;
                int n = start[i + 1] - start[i];
                if (n == 0) { q[i * 3] = p[i * 3]; q[i * 3 + 1] = p[i * 3 + 1]; q[i * 3 + 2] = p[i * 3 + 2]; continue; }
                for (int k = start[i]; k < start[i + 1]; k++) { int j = adj[k]; sx += p[j * 3]; sy += p[j * 3 + 1]; sz += p[j * 3 + 2]; }
                q[i * 3] = p[i * 3] * 0.3f + sx / n * 0.7f; q[i * 3 + 1] = p[i * 3 + 1] * 0.3f + sy / n * 0.7f; q[i * 3 + 2] = p[i * 3 + 2] * 0.3f + sz / n * 0.7f;
            }
            float[] tmp = p; p = q; q = tmp;
        }
        float[] ao = new float[nv];
        for (int i = 0; i < nv; i++) {
            float dx = p[i * 3] - v[i * S], dy = p[i * 3 + 1] - v[i * S + 1], dz = p[i * 3 + 2] - v[i * S + 2];
            float d = dx * v[i * S + 3] + dy * v[i * S + 4] + dz * v[i * S + 5]; // > 0: the vertex sits in a dent
            double k = Math.max(0, d) / scale;
            double ridge = Math.max(0, -d) / scale;
            ao[i] = (float) Math.max(0.25, Math.min(1.12, 1 - 0.75 * Math.min(1, k) + 0.12 * Math.min(1, ridge)));
        }
        return ao;
    }

    // ------------------------------------------------------------------------------------------ subdivision
    private static final int S = R3.Mesh.S;

    private static final class Sub {
        float[] v;
        int nv;
        int[] t = new int[3 * 1024], m = new int[1024];
        int nt;
        final double max2;
        final Map<Long, Integer> mid = new HashMap<>();

        Sub(R3.Mesh src, double maxEdge) {
            v = java.util.Arrays.copyOf(src.v, Math.max(src.v.length, src.nv * S * 4));
            nv = src.nv;
            max2 = maxEdge * maxEdge;
        }

        private double len2(int a, int b) {
            double dx = v[a * S] - v[b * S], dy = v[a * S + 1] - v[b * S + 1], dz = v[a * S + 2] - v[b * S + 2];
            return dx * dx + dy * dy + dz * dz;
        }

        private int midpoint(int a, int b) {
            long key = a < b ? ((long) a << 32) | b : ((long) b << 32) | a;
            Integer k = mid.get(key);
            if (k != null) return k;
            if ((nv + 1) * S > v.length) v = java.util.Arrays.copyOf(v, v.length * 2);
            int o = nv * S, oa = a * S, ob = b * S;
            for (int i = 0; i < S; i++) v[o + i] = (v[oa + i] + v[ob + i]) * 0.5f;
            norm(o + 3);
            norm(o + 6);
            mid.put(key, nv);
            return nv++;
        }

        private void norm(int o) {
            float l = (float) Math.sqrt(v[o] * v[o] + v[o + 1] * v[o + 1] + v[o + 2] * v[o + 2]);
            if (l > 1e-9f) { v[o] /= l; v[o + 1] /= l; v[o + 2] /= l; }
        }

        void split(int a, int b, int c, int mat, int depth) {
            double lab = len2(a, b), lbc = len2(b, c), lca = len2(c, a);
            double mx = Math.max(lab, Math.max(lbc, lca));
            if (mx <= max2 || depth > 22) {
                if (nt * 3 + 3 > t.length) t = java.util.Arrays.copyOf(t, t.length * 2);
                if (nt + 1 > m.length) m = java.util.Arrays.copyOf(m, m.length * 2);
                t[nt * 3] = a; t[nt * 3 + 1] = b; t[nt * 3 + 2] = c; m[nt] = mat;
                nt++;
                return;
            }
            if (mx == lab) { int k = midpoint(a, b); split(a, k, c, mat, depth + 1); split(k, b, c, mat, depth + 1); }
            else if (mx == lbc) { int k = midpoint(b, c); split(a, b, k, mat, depth + 1); split(a, k, c, mat, depth + 1); }
            else { int k = midpoint(c, a); split(a, b, k, mat, depth + 1); split(k, b, c, mat, depth + 1); }
        }
    }
}
