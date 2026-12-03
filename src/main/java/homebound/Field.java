package homebound;

/**
 * The play field: the whole screen. Its logical coordinates keep the 16:9 frame (1280x720, {@link Art#W} x
 * {@link Art#H}) at the centre; a wider monitor adds field to the left and right, a taller one above and below, so
 * the field always matches the screen (see {@link ViewExtent}). Asteroids and aliens enter and wrap at the real
 * screen edges, and the ship can fly anywhere on screen. In the headless self-test the field is exactly 1280x720.
 */
public final class Field {
    public static double x0() { return Art.W / 2.0 * (1 - ViewExtent.x); }

    public static double x1() { return Art.W / 2.0 * (1 + ViewExtent.x); }

    public static double y0() { return Art.H / 2.0 * (1 - ViewExtent.y); }

    public static double y1() { return Art.H / 2.0 * (1 + ViewExtent.y); }

    public static double w() { return Art.W * (double) ViewExtent.x; }

    public static double h() { return Art.H * (double) ViewExtent.y; }

    /** Field area relative to the 16:9 frame (1 on 16:9, about 1.34 on 21:9, 2 on 32:9). */
    public static double area() { return ViewExtent.x * (double) ViewExtent.y; }

    /**
     * Field diagonal relative to the 16:9 frame (at least 1): ranges and lifetimes scale by it, so shots, seekers and
     * shards still reach across the screen on wide or tall monitors.
     */
    public static double reach() { return Math.max(1, Math.hypot(w(), h()) / Math.hypot(Art.W, Art.H)); }

    private Field() { }
}
