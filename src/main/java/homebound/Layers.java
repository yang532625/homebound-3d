package homebound;

/**
 * Which world layers the Java2D pipeline still draws. The 3D front end (homebound.gl) switches a layer off
 * once it renders that layer on the GPU; the 2D build and the headless tools leave everything on.
 */
public final class Layers {
    public static volatile boolean background = true, bodies = true, entities = true, effects = true;

    private Layers() { }
}
