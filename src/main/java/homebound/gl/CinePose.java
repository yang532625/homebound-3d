package homebound.gl;

import com.jme3.math.FastMath;
import com.jme3.math.Quaternion;
import com.jme3.math.Vector3f;
import com.jme3.renderer.Camera;
import homebound.Art;

/** A camera pose (eye, look-at target, up hint, vertical FOV, roll) and the maths to blend and fit poses. */
final class CinePose {
    final Vector3f eye = new Vector3f(), target = new Vector3f(), up = new Vector3f(0, 0, -1);
    float fov = Stage.FOV_Y, roll;

    CinePose set(CinePose o) {
        eye.set(o.eye); target.set(o.target); up.set(o.up); fov = o.fov; roll = o.roll;
        return this;
    }

    CinePose set(Vector3f e, Vector3f t, Vector3f u, float f) {
        eye.set(e); target.set(t); up.set(u).normalizeLocal(); fov = f; roll = 0;
        return this;
    }

    /** The exact top-down gameplay framing. */
    CinePose gameplay() {
        eye.set(Art.W / 2f, Stage.CAM_H, Art.H / 2f);
        target.set(Art.W / 2f, 0, Art.H / 2f);
        up.set(0, 0, -1);
        fov = Stage.FOV_Y;
        roll = 0;
        return this;
    }

    Vector3f forward(Vector3f out) { return out.set(target).subtractLocal(eye).normalizeLocal(); }

    private static final Vector3f T1 = new Vector3f(), T2 = new Vector3f(), T3 = new Vector3f(), T4 = new Vector3f();
    private static final Quaternion Q = new Quaternion();

    void apply(Camera cam) {
        // the pose frames the 16:9 play frame; a wider or taller window widens the frustum around it (Hor+ / Vert+)
        cam.setFrustumPerspective(fov, Art.W / (float) Art.H, 10f, 200_000f);
        float ex = homebound.ViewExtent.x, ey = homebound.ViewExtent.y;
        if (ex != 1f || ey != 1f) {
            cam.setFrustum(cam.getFrustumNear(), cam.getFrustumFar(), cam.getFrustumLeft() * ex, cam.getFrustumRight() * ex,
                    cam.getFrustumTop() * ey, cam.getFrustumBottom() * ey);
        }
        cam.setLocation(eye);
        Vector3f f = forward(T1);
        Vector3f u = T2.set(up);
        // keep the up hint usable when it nearly coincides with the view direction
        if (Math.abs(f.dot(u)) > 0.995f) u.set(Math.abs(f.z) < 0.9f ? 0 : 1, 0, Math.abs(f.z) < 0.9f ? -1 : 0);
        if (roll != 0) { Q.fromAngleNormalAxis(roll * FastMath.DEG_TO_RAD, f); Q.multLocal(u); }
        cam.lookAtDirection(f, u);
    }

    /**
     * Orbit-style blend: the target moves on a straight line, the eye swings around it (direction slerped, distance
     * blended in log space), so a blend never passes through the subject.
     */
    static void blend(CinePose a, CinePose b, float t, CinePose out) {
        if (t <= 0) { out.set(a); return; }
        if (t >= 1) { out.set(b); return; }
        Vector3f tg = T1.set(a.target).interpolateLocal(b.target, t);
        Vector3f da = T2.set(a.eye).subtractLocal(a.target), db = T3.set(b.eye).subtractLocal(b.target);
        float la = Math.max(1e-3f, da.length()), lb = Math.max(1e-3f, db.length());
        da.divideLocal(la); db.divideLocal(lb);
        slerp(da, db, t, T4, a.up);
        float len = (float) Math.exp(Math.log(la) + (Math.log(lb) - Math.log(la)) * t);
        out.eye.set(T4).multLocal(len).addLocal(tg);
        out.target.set(tg);
        Vector3f u = T2.set(a.up);
        slerp(u, T3.set(b.up), t, out.up, out.eye.subtract(tg).normalizeLocal());
        out.fov = a.fov + (b.fov - a.fov) * t;
        out.roll = a.roll + (b.roll - a.roll) * t;
    }

    /** Spherical interpolation of unit vectors; 'axisHint' picks the turn plane when a and b are opposite. */
    static void slerp(Vector3f a, Vector3f b, float t, Vector3f out, Vector3f axisHint) {
        float d = Math.max(-1f, Math.min(1f, a.dot(b)));
        if (d > 0.9995f) { out.set(a).interpolateLocal(b, t).normalizeLocal(); return; }
        Vector3f perp;
        if (d < -0.9995f) {
            perp = axisHint.cross(a);
            if (perp.lengthSquared() < 1e-6f) perp = a.cross(Vector3f.UNIT_X);
            perp = perp.cross(a).normalizeLocal();
        } else {
            perp = b.subtract(a.mult(d)).normalizeLocal();
        }
        float ang = (float) Math.acos(d) * t;
        out.set(a).multLocal(FastMath.cos(ang)).addLocal(perp.multLocal(FastMath.sin(ang))).normalizeLocal();
    }

    /**
     * Moves the eye back along the view direction until all four corners of the 1280x720 play plane are inside the
     * frame (keeps gameplay fair under any small tilt / pan / roll). Returns the distance added.
     */
    float fitPlane() {
        Vector3f f = forward(T1);
        Vector3f u0 = T2.set(up);
        if (roll != 0) { Q.fromAngleNormalAxis(roll * FastMath.DEG_TO_RAD, f); Q.multLocal(u0); }
        Vector3f left = T3.set(u0).crossLocal(f).normalizeLocal();
        Vector3f u = T4.set(f).crossLocal(left).normalizeLocal();
        // the play field is the whole screen (homebound.Field), and the frustum is widened by the view extents
        float ty = FastMath.tan(fov * FastMath.DEG_TO_RAD / 2f) * homebound.ViewExtent.y;
        float tx = FastMath.tan(fov * FastMath.DEG_TO_RAD / 2f) * Art.W / Art.H * homebound.ViewExtent.x;
        float need = 0;
        float fx0 = (float) homebound.Field.x0(), fx1 = (float) homebound.Field.x1();
        float fy0 = (float) homebound.Field.y0(), fy1 = (float) homebound.Field.y1();
        float[][] corners = {{fx0, fy0}, {fx1, fy0}, {fx1, fy1}, {fx0, fy1}};
        for (float[] c : corners) {
            float px = c[0] - eye.x, py = -eye.y, pz = c[1] - eye.z;
            float zc = px * f.x + py * f.y + pz * f.z;
            float xc = Math.abs(px * left.x + py * left.y + pz * left.z);
            float yc = Math.abs(px * u.x + py * u.y + pz * u.z);
            need = Math.max(need, Math.max(xc / tx - zc, yc / ty - zc));
        }
        if (need > 0.01f) eye.addLocal(f.x * -need, f.y * -need, f.z * -need);
        return need;
    }

    /** Catmull-Rom through pts at u in [0, 1] (uniform parameter, end points clamped). */
    static Vector3f spline(Vector3f[] pts, float u, Vector3f out) {
        int n = pts.length;
        if (n == 1) return out.set(pts[0]);
        u = Math.max(0, Math.min(1, u));
        float s = u * (n - 1);
        int i = Math.min(n - 2, (int) s);
        float t = s - i;
        Vector3f p0 = pts[Math.max(0, i - 1)], p1 = pts[i], p2 = pts[i + 1], p3 = pts[Math.min(n - 1, i + 2)];
        float t2 = t * t, t3 = t2 * t;
        for (int k = 0; k < 3; k++) {
            float a = p0.get(k), b = p1.get(k), c = p2.get(k), d = p3.get(k);
            float v = 0.5f * ((2 * b) + (-a + c) * t + (2 * a - 5 * b + 4 * c - d) * t2 + (-a + 3 * b - 3 * c + d) * t3);
            out.set(k, v);
        }
        return out;
    }

    static float smoother(float x) {
        x = Math.max(0, Math.min(1, x));
        return x * x * x * (x * (x * 6 - 15) + 10);
    }
}
