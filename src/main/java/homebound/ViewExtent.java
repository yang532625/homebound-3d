package homebound;

/**
 * How much more of space the window shows than the 16:9 play frame (1280x720 logical) it is built around.
 *
 * <p>The 3D view always fills the whole window, and so does the play field ({@link Field}). Menus sit in the largest
 * centred 16:9 rectangle; on a 21:9 or 32:9 monitor the view extends left and right of it (x > 1), on 16:10 or 4:3 it
 * extends above and below (y > 1). Screen-space layers (sky, stars, flares) cover logical x in [640 - 640x, 640 + 640x] and
 * y in [360 - 360y, 360 + 360y]. Set every frame by {@code homebound.gl.Stage#layout}.
 */
public final class ViewExtent {
    public static volatile float x = 1f, y = 1f;

    public static void set(float ex, float ey) {
        x = Math.max(1f, ex);
        y = Math.max(1f, ey);
    }

    /** Logical px the left/right HUD panels move outward from the 16:9 frame: out to the real screen edges. */
    public static double hudX() { return Art.W / 2.0 * (x - 1); }

    /** Logical px the top/bottom HUD panels move outward from the 16:9 frame. */
    public static double hudY() { return Art.H / 2.0 * (y - 1); }

    private ViewExtent() { }
}
