package homebound;

/**
 * Registry of every baked 3D gameplay sprite. {@link #start()} queues the bakes in priority order (the player ship
 * first: it is on the title screen, then the title's asteroids, then aliens and the boss). Fields stay null until
 * their models are built; every draw call checks and falls back gracefully.
 */
final class Assets {
    private Assets() { }

    /** Frame counts. In-plane sets: frames per full turn (residual angle is applied in 2D at draw time). */
    static final int SHIP_FRAMES = 72, ROCK_FRAMES_L = 24, ROCK_FRAMES_M = 24, ROCK_FRAMES_S = 24;
    static final int[] ROCK_VARIANTS = {0, 3, 3, 2};

    static volatile Sprites.Set ship, drone, gunner, gunnerGun, lancer, bossRing, missile, orbiter;
    static final Sprites.Set[] boss = new Sprites.Set[3];
    /** [kind][size][variant]. */
    static final Sprites.Set[][][] rocks = new Sprites.Set[4][4][];
    static volatile long startNanos;
    private static boolean started;

    static synchronized void start() {
        if (started) return;
        started = true;
        startNanos = System.nanoTime();
        Thread t = new Thread(Assets::queueAll, "assets");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        queuer = t;
        t.start();
    }

    private static Thread queuer;

    /** Blocks until every asset is fully baked (headless developer tools only). */
    static void await() {
        start();
        try { queuer.join(); } catch (InterruptedException ignored) { }
        Sprites.awaitAll();
    }

    /** Tumble axis for a rock variant (tilted so surface features sweep across the disc). */
    static double[] rockAxis(int kind, int size, int variant) {
        java.util.Random r = new java.util.Random(kind * 97L + size * 13L + variant * 7L + 3);
        double ax = r.nextGaussian(), ay = r.nextGaussian(), az = r.nextGaussian() * 0.6;
        return R3.norm(new double[]{ax, ay, az});
    }

    private static void queueAll() {
        ship = Sprites.inPlane(Models.ship(), SHIP_FRAMES, Math.PI * 2);
        // the title screen shows big and medium rocks: first frames of everything, then the rest
        for (int size : new int[]{3, 2, 1}) {
            for (int kind = 0; kind < 4; kind++) {
                int nv = ROCK_VARIANTS[size];
                Sprites.Set[] sets = new Sprites.Set[nv];
                for (int v = 0; v < nv; v++) {
                    R3.Model md = Models.asteroid(kind, Asteroid.RADIUS[size], v);
                    int n = size == 3 ? ROCK_FRAMES_L : size == 2 ? ROCK_FRAMES_M : ROCK_FRAMES_S;
                    double[] ax = rockAxis(kind, size, v);
                    sets[v] = Sprites.sequence(md, n, i -> R3.rotAxis(ax[0], ax[1], ax[2], i * Math.PI * 2 / n), 4);
                }
                rocks[kind][size] = sets;
            }
        }
        AlienModels.queue();
    }

    /** Bytes held by all baked frames (for the memory report). */
    static long bytes() {
        long px = 0;
        java.util.List<Sprites.Set> all = new java.util.ArrayList<>();
        all.add(ship); all.add(drone); all.add(gunner); all.add(gunnerGun); all.add(lancer); all.add(bossRing); all.add(missile); all.add(orbiter);
        for (Sprites.Set s : boss) all.add(s);
        for (Sprites.Set[][] k : rocks) for (Sprites.Set[] z : k) if (z != null) for (Sprites.Set s : z) all.add(s);
        for (Sprites.Set s : all) {
            if (s == null) continue;
            for (java.awt.image.BufferedImage b : s.base) if (b != null) px += (long) b.getWidth() * b.getHeight();
            for (java.awt.image.BufferedImage b : s.emis) if (b != null) px += (long) b.getWidth() * b.getHeight();
        }
        return px * 4;
    }
}
