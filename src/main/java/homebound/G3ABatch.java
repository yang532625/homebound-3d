package homebound;

import com.jme3.bounding.BoundingBox;
import com.jme3.material.Material;
import com.jme3.math.Vector3f;
import com.jme3.renderer.queue.RenderQueue;
import com.jme3.scene.Geometry;
import com.jme3.scene.Mesh;
import com.jme3.scene.Spatial;
import com.jme3.scene.VertexBuffer;
import com.jme3.util.BufferUtils;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * One draw call of procedural billboards (G3AFx shader): a streamed quad buffer refilled every frame. Quads live
 * in the play plane (logical x, height, logical y); the shader keeps elevated quads on their plane point.
 * Shapes: see G3AFx.frag.
 */
final class G3ABatch {
    static final int GLOW = 0, DOT = 1, STREAK = 2, RING = 3, FIRE = 4, SMOKE = 5, FLASH = 6, ORB = 7, BEAM = 8,
            ARC = 9, PLUME = 10, BACKDROP = 11, TRACER = 12, HALO = 13, FIREBALL = 14, BILLOW = 15,
            CORE = 17, BACKING = 18, HAZE_PLUME = 19;
    static final int HAZE = 16;

    final Geometry geo;
    private final Mesh mesh = new Mesh();
    private final int cap;
    private final FloatBuffer pos, tc, col, prm;
    private final IntBuffer idx;
    private int n;
    float h; // height of the quads written next
    private final float[] lu = new float[4], lw = new float[4];

    G3ABatch(String name, int maxQuads, Material mat, float sortHeight) {
        cap = maxQuads;
        pos = BufferUtils.createFloatBuffer(cap * 4 * 3);
        tc = BufferUtils.createFloatBuffer(cap * 4 * 2);
        col = BufferUtils.createFloatBuffer(cap * 4 * 4);
        prm = BufferUtils.createFloatBuffer(cap * 4 * 4);
        idx = BufferUtils.createIntBuffer(cap * 6);
        mesh.setBuffer(VertexBuffer.Type.Position, 3, pos);
        mesh.setBuffer(VertexBuffer.Type.TexCoord, 2, tc);
        mesh.setBuffer(VertexBuffer.Type.Color, 4, col);
        mesh.setBuffer(VertexBuffer.Type.TexCoord2, 4, prm);
        mesh.setBuffer(VertexBuffer.Type.Index, 3, idx);
        for (VertexBuffer vb : mesh.getBufferList()) vb.setUsage(VertexBuffer.Usage.Stream);
        // the transparent bucket sorts by distance: a bound just under the camera draws last, far below draws first
        mesh.setBound(new BoundingBox(new Vector3f(640, sortHeight, 360), 1, 1, 1));
        geo = new Geometry(name, mesh);
        geo.setMaterial(mat);
        geo.setQueueBucket(RenderQueue.Bucket.Transparent);
        geo.setCullHint(Spatial.CullHint.Never);
        geo.setShadowMode(RenderQueue.ShadowMode.Off);
    }

    void begin() {
        n = 0;
        h = 0;
        pos.clear(); tc.clear(); col.clear(); prm.clear(); idx.clear();
    }

    int count() { return n; }

    boolean full() { return n >= cap; }

    private void v(float x, float y, float u, float w, float r, float g, float b, float a, float s, float p1, float p2, float p3) {
        pos.put(x).put(h).put(y);
        tc.put(u).put(w);
        col.put(r).put(g).put(b).put(a);
        prm.put(s).put(p1).put(p2).put(p3);
    }

    private void tri() {
        int b = n * 4;
        idx.put(b).put(b + 1).put(b + 2).put(b).put(b + 2).put(b + 3);
        n++;
    }

    /** Axis-aligned square of half-size hs centred at (x, y); local coords in px from the centre. */
    void quad(int shape, double x, double y, double hs, float r, float g, float b, float a, double p1, double p2, double p3) {
        if (n >= cap) return;
        float X = (float) x, Y = (float) y, H = (float) hs, P1 = (float) p1, P2 = (float) p2, P3 = (float) p3, S = shape;
        v(X - H, Y - H, -H, -H, r, g, b, a, S, P1, P2, P3);
        v(X + H, Y - H, H, -H, r, g, b, a, S, P1, P2, P3);
        v(X + H, Y + H, H, H, r, g, b, a, S, P1, P2, P3);
        v(X - H, Y + H, -H, H, r, g, b, a, S, P1, P2, P3);
        tri();
    }

    /** Square rotated by ang (local +x along ang). */
    void quadRot(int shape, double x, double y, double hs, double ang, float r, float g, float b, float a, double p1, double p2, double p3) {
        if (n >= cap) return;
        float c = (float) Math.cos(ang), s = (float) Math.sin(ang), H = (float) hs;
        float X = (float) x, Y = (float) y, P1 = (float) p1, P2 = (float) p2, P3 = (float) p3, S = shape;
        lu[0] = -H; lu[1] = H; lu[2] = H; lu[3] = -H;
        lw[0] = -H; lw[1] = -H; lw[2] = H; lw[3] = H;
        for (int k = 0; k < 4; k++) v(X + c * lu[k] - s * lw[k], Y + s * lu[k] + c * lw[k], lu[k], lw[k], r, g, b, a, S, P1, P2, P3);
        tri();
    }

    /**
     * Segment quad from (x0, y0) to (x1, y1) with half-width hw plus padding pad on every side; local x runs
     * from -pad at the start to len + pad at the end, local y across.
     */
    void seg(int shape, double x0, double y0, double x1, double y1, double hw, double pad,
             float r, float g, float b, float a, double p1, double p2, double p3) {
        if (n >= cap) return;
        double dx = x1 - x0, dy = y1 - y0, len = Math.hypot(dx, dy);
        if (len < 1e-4) { dx = 1; dy = 0; len = 0; } else { dx /= len; dy /= len; }
        float ux = (float) dx, uy = (float) dy, nx = -uy, ny = ux;
        float X = (float) x0, Y = (float) y0, L = (float) len, P = (float) pad, W = (float) (hw + pad);
        float P1 = (float) p1, P2 = (float) p2, P3 = (float) p3, S = shape;
        lu[0] = -P; lu[1] = L + P; lu[2] = L + P; lu[3] = -P;
        lw[0] = -W; lw[1] = -W; lw[2] = W; lw[3] = W;
        for (int k = 0; k < 4; k++) v(X + ux * lu[k] + nx * lw[k], Y + uy * lu[k] + ny * lw[k], lu[k], lw[k], r, g, b, a, S, P1, P2, P3);
        tri();
    }

    /** Arbitrary quad with explicit corners and local coordinates (counter-clockwise). */
    void corners(int shape, float[] xy, float[] uvs, float r, float g, float b, float a, double p1, double p2, double p3) {
        if (n >= cap) return;
        for (int k = 0; k < 4; k++) v(xy[k * 2], xy[k * 2 + 1], uvs[k * 2], uvs[k * 2 + 1], r, g, b, a, shape, (float) p1, (float) p2, (float) p3);
        tri();
    }

    void end() {
        pos.flip(); tc.flip(); col.flip(); prm.flip(); idx.flip();
        if (n == 0) { geo.setCullHint(Spatial.CullHint.Always); return; }
        geo.setCullHint(Spatial.CullHint.Never);
        mesh.getBuffer(VertexBuffer.Type.Position).updateData(pos);
        mesh.getBuffer(VertexBuffer.Type.TexCoord).updateData(tc);
        mesh.getBuffer(VertexBuffer.Type.Color).updateData(col);
        mesh.getBuffer(VertexBuffer.Type.TexCoord2).updateData(prm);
        mesh.getBuffer(VertexBuffer.Type.Index).updateData(idx);
        mesh.updateCounts();
    }
}
