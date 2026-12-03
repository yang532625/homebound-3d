package homebound.gl;

import com.jme3.math.FastMath;
import com.jme3.math.Vector2f;
import com.jme3.math.Vector3f;
import com.jme3.renderer.Camera;
import homebound.Art;
import homebound.Game;

/**
 * The 3D scene. Coordinates: the play plane is y = 0; logical screen point (x, y) of the 2D game maps to
 * world (x, 0, y), 1 unit = 1 logical pixel. The gameplay camera looks straight down at the plane centre, with
 * its field of view chosen so the 1280x720 plane exactly fills the letterboxed viewport; things above or below
 * the plane (ships banking, planets far below) get true perspective.
 * <p>
 * The camera itself is directed by {@link CineDirector}: exact framing in play (with subtle, plane-fitted life),
 * cutscene moves during the story, and eased blends between them. Aiming always ray-casts through the camera on
 * screen ({@link #mouseToPlane}), so it stays exact whatever the framing.
 */
final class Stage {
    static final float FOV_Y = 30f;
    static final float CAM_H = (Art.H / 2f) / FastMath.tan(FOV_Y * FastMath.DEG_TO_RAD / 2f);

    private final Main3D app;
    private final Camera cam;
    private CineDirector director;
    private final CinePose shown = new CinePose().gameplay();

    Stage(Main3D app) {
        this.app = app;
        this.cam = app.getCamera();
        app.getViewPort().setBackgroundColor(com.jme3.math.ColorRGBA.Black);
    }

    /**
     * The 3D view fills the whole window; the 16:9 play frame r sits centred in it. Wider or taller windows see more
     * of space around the frame (see {@link homebound.ViewExtent}), then the pose currently on screen is applied.
     */
    void layout(int winW, int winH, Overlay.Rect r) {
        cam.setViewPort(0f, 1f, 0f, 1f);
        homebound.ViewExtent.set(winW / Math.max(1f, r.w()), winH / Math.max(1f, r.h()));
        shown.apply(cam);
    }

    /** Window pixel (origin bottom-left, as jME reports it) to logical play-plane coordinates. */
    double[] mouseToPlane(float px, float py) {
        Vector3f o = cam.getWorldCoordinates(new Vector2f(px, py), 0f);
        Vector3f d = cam.getWorldCoordinates(new Vector2f(px, py), 1f).subtractLocal(o);
        if (Math.abs(d.y) < 1e-6f) return new double[]{Double.NaN, Double.NaN};
        float t = -o.y / d.y;
        return new double[]{o.x + d.x * t, o.z + d.z * t};
    }

    /** Simulation speed requested by the camera director (boss-kill slow motion); 1 in normal play. */
    float timeScale() { return director == null ? 1f : director.timeScale; }

    private homebound.G3Universe universe;
    private homebound.G3Actors actors;
    private homebound.G3CScene scene;
    private long cineNs, cineN;
    private static final boolean PROF = Boolean.getBoolean("hb.cine.prof");

    private static final boolean AIM = Boolean.getBoolean("hb.cine.aim");
    private float aimT;

    /** Dev check (-Dhb.cine.aim): plane points -> screen -> mouseToPlane round trip, and the plane corners on screen. */
    private void aimCheck() {
        float err = 0, worst = 1;
        for (float[] p : new float[][]{{0, 0}, {Art.W, 0}, {Art.W, Art.H}, {0, Art.H}, {640, 360}, {200, 600}, {1100, 100}}) {
            Vector3f sc = cam.getScreenCoordinates(new Vector3f(p[0], 0, p[1]));
            double[] back = mouseToPlane(sc.x, sc.y);
            err = (float) Math.max(err, Math.hypot(back[0] - p[0], back[1] - p[1]));
            float l = cam.getViewPortLeft() * cam.getWidth(), r = cam.getViewPortRight() * cam.getWidth();
            float b = cam.getViewPortBottom() * cam.getHeight(), t = cam.getViewPortTop() * cam.getHeight();
            worst = Math.min(worst, Math.min(Math.min(sc.x - l, r - sc.x) / (r - l), Math.min(sc.y - b, t - sc.y) / (t - b)));
        }
        System.out.printf("AIM roundtrip err %.4f px | min corner margin %.4f (>= 0 = plane fully on screen) | eye %s%n", err, worst, cam.getLocation());
    }

    void sync(Game game, float tpf) {
        if (universe == null) {
            universe = new homebound.G3Universe(app);
            actors = new homebound.G3Actors(app);
            scene = new homebound.G3CScene(app, universe, actors);
            director = new CineDirector(scene);
        }
        long t0 = System.nanoTime();
        director.update(game, tpf);
        shown.set(director.pose);
        shown.apply(cam);
        long t1 = System.nanoTime();
        homebound.World w = game.visibleWorld();
        universe.sync(w, tpf);
        actors.sync(w, tpf);
        long t2 = System.nanoTime();
        scene.after(w, director.weight, tpf);
        if (AIM && game.state == Game.State.PLAY && (aimT += tpf) > 0.5f) { aimT = 0; aimCheck(); }
        if (PROF) {
            cineNs += (t1 - t0) + (System.nanoTime() - t2);
            if (++cineN >= 300) { System.out.printf("CINE cpu %.3f ms/frame | weight %.2f%n", cineNs / 1e6 / cineN, director.weight); cineNs = 0; cineN = 0; }
        }
    }
}
