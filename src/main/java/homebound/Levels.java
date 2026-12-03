package homebound;

import java.util.ArrayList;
import java.util.List;

/** Campaign sectors (4) and the procedural endless mode. */
public final class Levels {

    /** One spawn instruction: count things of a type, starting at time 'at', every 'interval' seconds. */
    public static final class Entry {
        public final String type;
        public final int count, size, kind;
        public final double at, interval;
        public int spawned;

        Entry(String type, int count, int size, int kind, double at, double interval) {
            this.type = type; this.count = count; this.size = size; this.kind = kind; this.at = at; this.interval = interval;
        }

        Entry copy() { return new Entry(type, count, size, kind, at, interval); }

        double timeOf(int i) { return at + i * interval; }
    }

    public static final class Level {
        public final String code, name, tagline;
        public final int palette;
        public final double hpMul, spdMul;
        private final List<Entry[]> waves = new ArrayList<>();
        private final List<String> bodies = new ArrayList<>();
        public final boolean endless;

        Level(String code, String name, String tagline, int palette, double hpMul, double spdMul, boolean endless) {
            this.code = code; this.name = name; this.tagline = tagline; this.palette = palette;
            this.hpMul = hpMul; this.spdMul = spdMul; this.endless = endless;
        }

        /** A wave happens at a real waypoint: the body shown behind it (see {@link Bodies}). */
        Level wave(String body, Entry... e) { bodies.add(body); waves.add(e); return this; }

        /** The world the ship is passing during wave idx. Endless mode tours them all. */
        public String bodyFor(int idx) {
            if (endless) return TOUR[Math.floorMod(idx, TOUR.length)];
            return bodies.get(Math.max(0, Math.min(bodies.size() - 1, idx)));
        }

        public int waveCount() { return endless ? Integer.MAX_VALUE : waves.size(); }

        public boolean isBossWave(int idx) {
            if (endless) return (idx + 1) % 5 == 0;
            for (Entry e : waves.get(idx)) if (e.type.equals("boss")) return true;
            return false;
        }

        public List<Entry> entries(int idx) {
            List<Entry> out = new ArrayList<>();
            if (endless) return endlessWave(idx + 1);
            for (Entry e : waves.get(idx)) out.add(e.copy());
            return out;
        }

        public double hpMulFor(int idx) { return endless ? hpMul * (1 + 0.11 * idx) : hpMul; }

        public double spdMulFor(int idx) { return endless ? Math.min(1.45, spdMul * (1 + 0.025 * idx)) : spdMul; }
    }

    static Entry rocks(int count, int size, int kind, double at, double interval) {
        return new Entry("rock", count, size, kind, at, interval);
    }

    static Entry foes(String type, int count, double at, double interval) {
        return new Entry(type, count, 0, 0, at, interval);
    }

    private static final int R = Asteroid.ROCK, I = Asteroid.ICE, C = Asteroid.CRYSTAL, M = Asteroid.MOLTEN;

    /** The way home: Neptune to Earth, past real worlds, in four legs. */
    public static final Level[] CAMPAIGN = {
            new Level("LEG 1", "NEPTUNE", "The last planet. 4.5 billion km from home.", 0, 1.0, 1.0, false)
                    .wave("neptune", rocks(3, 3, I, 0, 0.5), rocks(2, 2, I, 6, 1.2))
                    .wave("triton", rocks(2, 3, I, 0, 0.6), foes("drone", 3, 3, 1.0), rocks(2, 3, R, 8, 1.2))
                    .wave("proteus", rocks(3, 3, R, 0, 0.6), rocks(1, 3, C, 2, 0), foes("drone", 6, 4, 0.8), rocks(2, 3, I, 11, 1.5)),
            new Level("LEG 2", "URANUS & SATURN", "A planet on its side, then a planet with rings of ice.", 2, 1.25, 1.08, false)
                    .wave("uranus", rocks(3, 3, I, 0, 0.5), foes("drone", 4, 3, 0.8), foes("gunner", 1, 7, 0))
                    .wave("miranda", rocks(2, 3, R, 0, 0.5), rocks(2, 3, I, 0.5, 0.5), foes("gunner", 2, 3, 3), foes("drone", 6, 8, 0.6))
                    .wave("saturn", rocks(4, 3, I, 0, 0.6), rocks(1, 3, C, 3, 0), foes("gunner", 3, 2, 3.5), foes("drone", 8, 6, 0.5))
                    .wave("enceladus", rocks(3, 3, I, 0, 0.5), foes("gunner", 4, 1, 2.5), foes("drone", 10, 5, 0.45))
                    .wave("titan", rocks(3, 3, I, 0, 0.5), foes("lancer", 2, 4, 2), foes("drone", 6, 6, 0.6)),
            new Level("LEG 3", "JUPITER & THE BELT", "The king of the planets, and a million rocks.", 1, 1.6, 1.14, false)
                    .wave("jupiter", rocks(4, 3, M, 0, 0.5), foes("lancer", 2, 4, 2))
                    .wave("io", rocks(2, 3, M, 0, 0.5), rocks(2, 3, C, 1, 0.5), foes("lancer", 2, 3, 3), foes("gunner", 1, 6, 0), foes("drone", 6, 9, 0.5))
                    .wave("europa", rocks(3, 3, I, 0, 0.5), rocks(2, 3, C, 2, 1), foes("lancer", 4, 3, 2.2), foes("gunner", 3, 5, 2.5), foes("drone", 8, 9, 0.45))
                    .wave("ceres", rocks(6, 3, R, 0, 0.45), rocks(1, 3, C, 1, 0), foes("lancer", 5, 2, 1.6), foes("gunner", 4, 4, 2.2), foes("drone", 10, 6, 0.35)),
            new Level("LEG 4", "MARS & THE MOON", "Home is in sight. So is the thing that followed you.", 3, 2.0, 1.2, false)
                    .wave("mars", rocks(3, 3, R, 0, 0.5), rocks(2, 3, C, 1, 0.5), foes("drone", 8, 3, 0.4), foes("gunner", 4, 4, 1.8), foes("lancer", 4, 7, 1.8))
                    .wave("phobos", rocks(4, 3, R, 0, 0.5), foes("gunner", 5, 2, 1.8), foes("lancer", 5, 4, 1.6), foes("drone", 12, 7, 0.35))
                    .wave("moon", foes("boss", 1, 0, 0)),
    };

    /** Endless "Grand Tour": every wave visits another real world. */
    static final String[] TOUR = {"neptune", "triton", "proteus", "uranus", "miranda", "saturn", "enceladus", "titan",
            "jupiter", "io", "europa", "ceres", "mars", "phobos", "moon", "earth"};

    public static final Level ENDLESS = new Level("GRAND TOUR", "ENDLESS", "Every wave, another world. How far can you go?", 4, 1.0, 1.0, true);

    public static List<Entry> endlessWave(int n) {
        List<Entry> out = new ArrayList<>();
        java.util.Random r = new java.util.Random(n * 31L + 7);
        if (n % 5 == 0) {
            out.add(foes("boss", 1, 0, 0));
            out.add(foes("drone", Math.min(8, 2 + n / 5), 12, 1.0));
            return out;
        }
        int large = Math.min(7, 2 + n / 2);
        int[] kinds = {R, n >= 2 ? M : R, n >= 3 ? I : R, r.nextDouble() < 0.4 ? C : R};
        for (int i = 0; i < large; i++) out.add(rocks(1, 3, kinds[r.nextInt(kinds.length)], i * 0.7, 0));
        out.add(foes("drone", Math.min(10, 2 + n), 3, Math.max(0.35, 1.0 - n * 0.04)));
        if (n >= 2) out.add(foes("gunner", Math.min(4, n / 3 + 1), 6, 3));
        if (n >= 4) out.add(foes("lancer", Math.min(4, n / 4 + 1), 8, 2.5));
        if (n >= 6) out.add(rocks(Math.min(5, n / 3), 3, R, 14, 1.4));
        return out;
    }

    private Levels() { }
}
