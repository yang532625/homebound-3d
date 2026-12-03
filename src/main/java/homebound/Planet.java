package homebound;

import java.awt.Graphics2D;
import java.util.Random;

/**
 * A lit, rotating solar-system body for backgrounds and icons. Textures are procedural and cached (shared between
 * instances); each instance owns a {@link Sphere} sized for its radius.
 */
public final class Planet {
    private final String id;
    private final int radius;
    private final Sphere.Look look;
    private final PlanetTex.Tex tex;
    private final double spin, cloudDrift;
    private double rot, cloud;
    private double lx = -0.55, ly = -0.45, lz = 0.7;
    private Sphere sphere;

    private Planet(String id, int radius, Sphere.Look look, double spin, double cloudDrift, double rot0) {
        this.id = id; this.radius = Math.max(2, radius); this.look = look;
        this.tex = PlanetTex.get(id);
        this.spin = spin; this.cloudDrift = cloudDrift;
        this.rot = Math.toRadians(rot0); this.cloud = this.rot;
    }

    /** id: neptune, triton, proteus, uranus, miranda, saturn, titan, enceladus, jupiter, io, europa, ganymede, ceres, mars, phobos, moon, earth */
    public static Planet create(String id, int radius) {
        Sphere.Look L = new Sphere.Look();
        double spin = 0.02, drift = 0, rot0 = 0;
        switch (id) {
            case "neptune":
                L.tilt = 28; L.tiltAz = 200; L.limb = 0.35; L.soft = 0.07; L.gamma = 0.9;
                L.rimColor = 0x8FB0F0; L.rimStrength = 0.55; L.rimPower = 2.4;
                L.haloColor = 0x6C8FE0; L.haloSize = 0.035; L.haloStrength = 0.35;
                L.rings = neptuneRings(); spin = 0.045; break;
            case "triton":
                L.tilt = 40; L.tiltAz = 180; L.bump = 2.0; L.soft = 0.03; L.gamma = 0.85;
                L.rimColor = 0xC8D0E0; L.rimStrength = 0.12; L.rimPower = 4; spin = 0.02; break;
            case "proteus":
                L.tilt = 5; L.bump = 2.5; L.soft = 0.02; L.gamma = 0.8;
                L.lumps = new double[]{0.07, 2, 0.3, 0.05, 3, 1.7, 0.03, 5, 0.4, 0.015, 7, 2.0}; spin = 0.006; break;
            case "uranus":
                L.tilt = 98; L.tiltAz = -60; L.limb = 0.45; L.soft = 0.07; L.gamma = 0.9;
                L.rimColor = 0xB8E2E6; L.rimStrength = 0.45; L.rimPower = 2.6;
                L.haloColor = 0x8CC8D2; L.haloSize = 0.03; L.haloStrength = 0.3;
                L.rings = uranusRings(); spin = -0.04; break;
            case "miranda":
                L.tilt = 98; L.tiltAz = 150; L.bump = 2.2; L.soft = 0.02; L.gamma = 0.85; spin = 0.012; rot0 = 0; break;
            case "saturn":
                L.tilt = 27; L.tiltAz = 20; L.limb = 0.3; L.soft = 0.06; L.gamma = 0.9;
                L.rimColor = 0xE8D8B0; L.rimStrength = 0.25; L.rimPower = 3;
                L.haloColor = 0xD8C49A; L.haloSize = 0.02; L.haloStrength = 0.18;
                L.rings = saturnRings(); spin = 0.05; break;
            case "titan":
                L.tilt = 27; L.tiltAz = 20; L.limb = 0.1; L.soft = 0.22; L.gamma = 0.8;
                L.rimColor = 0xE8A85A; L.rimStrength = 0.55; L.rimPower = 1.8;
                L.haloColor = 0xD89A55; L.haloSize = 0.07; L.haloStrength = 0.55; spin = 0.01; break;
            case "enceladus":
                L.tilt = 55; L.tiltAz = 175; L.bump = 2.0; L.soft = 0.02; L.gamma = 0.85; spin = 0.02; break;
            case "jupiter":
                L.tilt = 3; L.tiltAz = 10; L.limb = 0.4; L.soft = 0.06; L.gamma = 0.9;
                L.rimColor = 0xE6DACA; L.rimStrength = 0.22; L.rimPower = 3;
                L.haloColor = 0xD8C8B0; L.haloSize = 0.02; L.haloStrength = 0.16; spin = 0.06; break;
            case "io":
                L.tilt = 3; L.bump = 1.5; L.soft = 0.02; L.gamma = 0.85; spin = 0.02; break;
            case "europa":
                L.tilt = 3; L.bump = 1.2; L.soft = 0.02; L.gamma = 0.85; spin = 0.018; break;
            case "ganymede":
                L.tilt = 3; L.bump = 2.0; L.soft = 0.02; L.gamma = 0.85; spin = 0.016; break;
            case "ceres":
                L.tilt = 4; L.bump = 2.2; L.soft = 0.02; L.gamma = 0.8; spin = 0.025; break;
            case "mars":
                L.tilt = 25; L.tiltAz = 30; L.bump = 1.2; L.soft = 0.04; L.gamma = 0.9;
                L.rimColor = 0xE8B08A; L.rimStrength = 0.22; L.rimPower = 3.5;
                L.haloColor = 0xE09A78; L.haloSize = 0.018; L.haloStrength = 0.22; spin = 0.035; rot0 = 60; break;
            case "phobos":
                L.tilt = 3; L.bump = 2.6; L.soft = 0.02; L.gamma = 0.8;
                L.lumps = new double[]{0.12, 2, 0.0, 0.035, 3, 1.0, 0.03, 5, 2.2, 0.015, 7, 0.7}; spin = 0.006; break;
            case "moon":
                L.tilt = 1.5; L.bump = 1.0; L.soft = 0.015; L.gamma = 0.75; spin = 0.0; break;
            case "earth":
                L.tilt = 23.4; L.tiltAz = -40; L.earth = true; L.soft = 0.09; L.gamma = 0.9;
                L.rimColor = 0x7FB2FF; L.rimStrength = 0.75; L.rimPower = 2.6;
                L.haloColor = 0x5E92F0; L.haloSize = 0.03; L.haloStrength = 0.5;
                spin = 0.012; drift = 0.003; rot0 = -15; break;
            default:
                throw new IllegalArgumentException("unknown body " + id);
        }
        return new Planet(id, radius, L, spin, drift, rot0);
    }

    /** Advance its rotation at a pleasant, slow rate. */
    public void update(double dt) {
        rot += spin * dt;
        cloud += (spin + cloudDrift) * dt;
        if (rot > 1e4 || rot < -1e4) rot = Math.IEEEremainder(rot, 2 * Math.PI);
        if (cloud > 1e4 || cloud < -1e4) cloud = Math.IEEEremainder(cloud, 2 * Math.PI);
    }

    /** Back rings, sphere, front rings, atmosphere rim/glow, all centred at cx,cy. Respects the current composite and transform. */
    public synchronized void draw(Graphics2D g, double cx, double cy) {
        Sphere s = sphere();
        s.frame(rot, cloud);
        s.blit(g, (int) Math.round(cx - s.cx), (int) Math.round(cy - s.cy));
    }

    /** Light direction toward the Sun in screen space (+x right, +y down, +z toward the viewer). */
    public synchronized void setLight(double x, double y, double z) {
        double l = Math.sqrt(x * x + y * y + z * z);
        if (l < 1e-9) return;
        x /= l; y /= l; z /= l;
        if (Math.abs(x - lx) < 1e-6 && Math.abs(y - ly) < 1e-6 && Math.abs(z - lz) < 1e-6) return;
        lx = x; ly = y; lz = z;
        sphere = null;
    }

    public int radius() { return radius; }

    /** Outer ring radius in px (0 if none). */
    public double ringExtent() { return look.rings == null ? 0 : look.rings.outer * radius; }

    // ---------------------------------------------------------------------------------------- dev helpers
    String id() { return id; }
    void setRotation(double radians) { rot = radians; cloud = radians; }
    double rotation() { return rot; }
    // read-only, for the GPU universe (G3Universe)
    double cloudRotation() { return cloud; }
    Sphere.Look look() { return look; }
    /** Draw with the sphere fully rendered at the current rotation (no amortisation). */
    synchronized void drawNow(Graphics2D g, double cx, double cy) {
        Sphere s = sphere();
        s.renderNow(rot, cloud);
        g.drawImage(s.image(), (int) Math.round(cx - s.cx), (int) Math.round(cy - s.cy), null);
    }

    /**
     * Builds the per-pixel tables and renders the first frame now (call from a background thread), so the first draw
     * on the game thread is only a blit.
     */
    synchronized void prewarm() {
        Sphere s = sphere();
        s.frame(rot, cloud);
    }

    private synchronized Sphere sphere() {
        if (sphere == null) {
            double l = Math.sqrt(lx * lx + ly * ly + lz * lz);
            sphere = new Sphere(look, tex.forRadius(radius), radius, lx / l, ly / l, lz / l);
        }
        return sphere;
    }

    // ---------------------------------------------------------------------------------------- rings
    private static int rgb(double r, double g, double b) {
        return ((int) (r * 255) << 16) | ((int) (g * 255) << 8) | (int) (b * 255);
    }

    static Sphere.Rings saturnRings() {
        Sphere.Rings rg = new Sphere.Rings(1.11, 2.33, 3000);
        rg.band(1.11, 1.236, 0x6E665E, 0.03, 0.004);                 // D
        rg.band(1.239, 1.527, 0x8E8274, 0.14, 0.003);                // C ring, faint
        rg.band(1.527, 1.75, 0xCDB892, 0.78, 0.002);                 // inner B
        rg.band(1.75, 1.951, 0xE2D0AA, 0.93, 0.002);                 // outer B, brightest
        rg.band(1.951, 2.027, 0x6E665C, 0.07, 0.002);                // Cassini Division
        rg.band(2.027, 2.269, 0xC6B596, 0.62, 0.002);                // A ring
        rg.band(2.211, 2.219, 0x555048, 0.04, 0.0015);               // Encke gap
        rg.band(2.262, 2.265, 0x555048, 0.2, 0.0008);                // Keeler gap
        rg.band(2.322, 2.328, 0xB8AE9E, 0.35, 0.0015);               // F ring
        // fine ringlet structure
        Random r = new Random(7);
        double[] ph = new double[12];
        for (int i = 0; i < ph.length; i++) ph[i] = r.nextDouble() * 6.28;
        for (int i = 0; i < rg.n; i++) {
            double rr = rg.radius(i);
            double s = 0;
            for (int k = 0; k < 6; k++) s += Math.sin(rr * (60 + k * 47.0) + ph[k]) / (k + 1.5);
            double mod;
            if (rr < 1.527) mod = 1 + 0.6 * s + 0.4 * Math.sin(rr * 420 + ph[7]);       // C ring plateaus
            else if (rr < 1.951) mod = 1 + 0.18 * s;
            else mod = 1 + 0.12 * s;
            rg.a[i] = (float) Math.max(0, Math.min(0.995, rg.a[i] * mod));
            double cm = 1 + 0.05 * s;
            rg.r[i] *= cm; rg.g[i] *= cm; rg.b[i] *= cm;
        }
        return rg;
    }

    static Sphere.Rings uranusRings() {
        Sphere.Rings rg = new Sphere.Rings(1.60, 2.03, 4096);
        int c = 0x9A9C9E;
        double[][] rs = {{1.637, 0.0028, 0.35}, {1.652, 0.0028, 0.35}, {1.666, 0.0028, 0.35}, {1.750, 0.0035, 0.45}, {1.786, 0.0035, 0.45},
                {1.834, 0.0025, 0.3}, {1.863, 0.003, 0.4}, {1.900, 0.0035, 0.45}, {2.005, 0.0065, 0.75}};
        for (double[] q : rs) rg.band(q[0] - q[1] / 2, q[0] + q[1] / 2, c, q[2], 0.0008);
        rg.unlit = 0.55;
        return rg;
    }

    static Sphere.Rings neptuneRings() {
        Sphere.Rings rg = new Sphere.Rings(1.6, 2.6, 3000);
        int c = rgb(0.66, 0.63, 0.6);
        rg.band(1.64, 1.74, c, 0.012, 0.02);       // Galle (broad, faint)
        rg.band(2.145, 2.152, c, 0.10, 0.002);     // Le Verrier
        rg.band(2.15, 2.31, c, 0.006, 0.01);       // Lassell sheet
        rg.band(2.307, 2.313, c, 0.06, 0.002);     // Arago
        rg.band(2.536, 2.544, c, 0.09, 0.002);     // Adams
        rg.arcR0 = 2.534; rg.arcR1 = 2.546; rg.arcAlpha = 0.65;
        rg.arcs = new double[]{-62, -58, -50, -40, -37, -29, -26, -16}; // Courage, Liberte, Egalite, Fraternite
        return rg;
    }
}
