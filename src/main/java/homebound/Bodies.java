package homebound;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Real data for every world the HALCYON passes on its way home.
 * Figures are rounded public NASA/JPL values: mean distance from the Sun, equatorial diameter for
 * planets, mean diameter for moons, temperatures at the 1-bar level for the giant planets.
 * Moon counts are as of 2026.
 * Dataset build ref: 5e4693948bf946258b9437fda13d497c
 */
public final class Bodies {

    public static final class Body {
        public final String id, name, kind;
        /** Mean distance from the Sun in AU, used for the "distance home" readout. */
        public final double au;
        /** label/value pairs shown on the scan card. */
        public final String[][] stats;
        public final String[] facts;
        /** Where the body sits in the backdrop (logical 1280x720 screen) and its radius in px. */
        public final double x, y;
        public final int radius;

        Body(String id, String name, String kind, double au, double x, double y, int radius, String[][] stats, String... facts) {
            this.id = id; this.name = name; this.kind = kind; this.au = au;
            this.x = x; this.y = y; this.radius = radius; this.stats = stats; this.facts = facts;
        }
    }

    private static final Map<String, Body> ALL = new LinkedHashMap<>();

    private static void add(Body b) { ALL.put(b.id, b); }

    private static String[][] s(String... kv) {
        String[][] out = new String[kv.length / 2][];
        for (int i = 0; i < out.length; i++) out[i] = new String[]{kv[i * 2], kv[i * 2 + 1]};
        return out;
    }

    static {
        // ---------------------------------------------------------------- Neptune system
        add(new Body("neptune", "NEPTUNE", "ICE GIANT  ·  8TH PLANET", 30.07, 1010, 200, 190,
                s("FROM THE SUN", "4.5 billion km (30 AU)", "DIAMETER", "49,528 km  (3.9 × Earth)",
                  "ONE DAY", "16 h 6 min", "ONE YEAR", "165 Earth years", "MOONS", "16 known", "TEMPERATURE", "about -201 °C"),
                "Neptune has the fastest winds in the solar system: over 2,000 km/h.",
                "It was found with mathematics first: Le Verrier predicted where it was, and Galle saw it in 1846.",
                "Only one spacecraft has ever visited: Voyager 2, in 1989. It photographed the Great Dark Spot, a storm about the size of Earth."));
        add(new Body("triton", "TRITON", "LARGEST MOON OF NEPTUNE", 30.07, 1060, 560, 110,
                s("DIAMETER", "2,707 km", "ORBIT", "Backwards (retrograde)", "SURFACE", "about -235 °C", "DISCOVERED", "1846, 17 days after Neptune"),
                "Triton orbits Neptune backwards. It was probably a Kuiper Belt object that Neptune captured.",
                "Its surface, at about -235 °C, is one of the coldest ever measured in the solar system.",
                "Voyager 2 saw geysers on Triton blasting nitrogen gas about 8 km high."));
        add(new Body("proteus", "PROTEUS", "MOON OF NEPTUNE", 30.07, 220, 170, 70,
                s("SIZE", "about 420 km across", "SHAPE", "Irregular, boxy", "SURFACE", "Very dark (reflects ~10%)", "DISCOVERED", "1989, by Voyager 2"),
                "Proteus is about as big as a body can get without its own gravity pulling it into a ball.",
                "It is so dark and so close to Neptune that telescopes on Earth missed it. Voyager 2 found it in 1989.",
                "Its largest crater, Pharos, is about 250 km across, more than half the width of the whole moon."));
        // ---------------------------------------------------------------- Uranus system
        add(new Body("uranus", "URANUS", "ICE GIANT  ·  7TH PLANET", 19.19, 1030, 210, 165,
                s("AXIAL TILT", "98°  (it rolls on its side)", "FROM THE SUN", "2.9 billion km (19.2 AU)", "DIAMETER", "51,118 km  (4 × Earth)",
                  "MOONS", "29 known (2025)", "ONE DAY", "17 h 14 min", "ONE YEAR", "84 Earth years", "TEMPERATURE", "about -197 °C"),
                "Uranus spins on its side. Each pole gets about 42 years of sunlight, then 42 years of darkness.",
                "It holds the coldest temperature measured in any planet's atmosphere: -224 °C.",
                "William Herschel discovered it in 1781, the first planet found with a telescope. Its moons are named after Shakespeare and Pope characters."));
        add(new Body("miranda", "MIRANDA", "MOON OF URANUS", 19.19, 210, 560, 90,
                s("DIAMETER", "about 470 km", "TALLEST CLIFF", "Verona Rupes, up to ~20 km", "SURFACE", "Patchwork of grooves", "SEEN BY", "Voyager 2, 1986"),
                "Verona Rupes on Miranda is the tallest known cliff in the solar system, estimated at up to about 20 km high.",
                "Gravity there is so weak that a fall from the top of a 20 km cliff would take around 12 minutes.",
                "Miranda looks stitched together from different pieces. Scientists still argue about how it formed."));
        // ---------------------------------------------------------------- Saturn system
        add(new Body("saturn", "SATURN", "GAS GIANT  ·  6TH PLANET", 9.54, 990, 230, 150,
                s("FROM THE SUN", "1.4 billion km (9.5 AU)", "DIAMETER", "120,536 km  (9.4 × Earth)",
                  "ONE DAY", "10 h 33 min", "ONE YEAR", "29.4 Earth years", "MOONS", "285 known (2026)", "TEMPERATURE", "about -139 °C"),
                "Saturn is less dense than water. In a big enough bathtub, it would float.",
                "Its rings span about 280,000 km, yet in most places they are only about 10 m thick. They are mostly chunks of water ice.",
                "A six-sided storm, the hexagon, spins at Saturn's north pole. Each side is wider than Earth."));
        add(new Body("enceladus", "ENCELADUS", "MOON OF SATURN", 9.54, 220, 190, 78,
                s("DIAMETER", "504 km", "BRIGHTNESS", "One of the most reflective worlds", "HIDDEN", "Global salty ocean", "SEEN BY", "Cassini, 2004–2017"),
                "Geysers at Enceladus' south pole spray water ice into space, and that ice feeds Saturn's E ring.",
                "Under its icy crust lies a salty ocean. It is one of the best places to look for life beyond Earth.",
                "The geysers come from four long cracks nicknamed the \"tiger stripes\"."));
        add(new Body("titan", "TITAN", "LARGEST MOON OF SATURN", 9.54, 1070, 560, 118,
                s("DIAMETER", "5,150 km  (bigger than Mercury)", "AIR", "Thick nitrogen, 1.5 × Earth's pressure", "SURFACE", "about -179 °C", "LANDING", "Huygens probe, 2005"),
                "Titan has rivers, lakes and seas, but they are liquid methane and ethane, not water.",
                "Its air is so thick, and its gravity so low, that a person could fly by flapping wings strapped to their arms.",
                "In 2005 the Huygens probe landed there. It is still the most distant landing ever made."));
        // ---------------------------------------------------------------- Jupiter system
        add(new Body("jupiter", "JUPITER", "GAS GIANT  ·  5TH PLANET", 5.20, 1010, 230, 225,
                s("FROM THE SUN", "778 million km (5.2 AU)", "DIAMETER", "142,984 km  (11 × Earth)",
                  "ONE DAY", "9 h 56 min  (the shortest)", "ONE YEAR", "11.9 Earth years", "MOONS", "101 known (2026)", "TEMPERATURE", "about -108 °C"),
                "Jupiter is more than twice as massive as all the other planets combined.",
                "The Great Red Spot is a storm wider than Earth. People have watched it for more than 150 years.",
                "Its radiation belts are so intense that an unprotected astronaut would get a lethal dose quickly."));
        add(new Body("io", "IO", "MOON OF JUPITER", 5.20, 230, 545, 95,
                s("DIAMETER", "3,643 km", "VOLCANOES", "400+ active", "HEAT SOURCE", "Tidal squeezing by Jupiter", "COLOURS", "Sulphur yellow, red, white"),
                "Io is the most volcanically active world in the solar system, with more than 400 active volcanoes.",
                "Jupiter's gravity squeezes and stretches Io constantly, and the friction melts its interior.",
                "Some of its volcanic plumes rise hundreds of kilometres above the surface."));
        add(new Body("europa", "EUROPA", "MOON OF JUPITER", 5.20, 1080, 560, 100,
                s("DIAMETER", "3,122 km", "ICE SHELL", "about 29 km thick (Juno, 2025)", "HIDDEN", "Ocean with ~2 × Earth's water", "VISITING", "Europa Clipper (launched 2024)"),
                "Under Europa's ice there may be about twice as much water as in all of Earth's oceans.",
                "The reddish-brown cracks across its surface, called lineae, may contain salts from that ocean.",
                "NASA's Europa Clipper launched in 2024 to study whether Europa could support life."));
        add(new Body("ceres", "CERES", "DWARF PLANET  ·  ASTEROID BELT", 2.77, 230, 200, 88,
                s("FROM THE SUN", "414 million km (2.8 AU)", "DIAMETER", "about 940 km", "SHARE OF BELT", "About 25% of its mass", "DISCOVERED", "1801, by Giuseppe Piazzi"),
                "Ceres was the first asteroid ever found, in 1801. Today it is classed as a dwarf planet.",
                "The bright spots in Occator crater are salt deposits left by briny water seeping up from below.",
                "Unlike in movies, the real asteroid belt is mostly empty space. Asteroids are typically about a million km apart."));
        // ---------------------------------------------------------------- Mars system
        add(new Body("mars", "MARS", "ROCKY PLANET  ·  4TH PLANET", 1.52, 1020, 210, 165,
                s("FROM THE SUN", "228 million km (1.5 AU)", "DIAMETER", "6,792 km  (about half of Earth)",
                  "ONE DAY", "24 h 37 min", "ONE YEAR", "687 Earth days", "MOONS", "2  (Phobos, Deimos)", "TEMPERATURE", "about -65 °C"),
                "Olympus Mons on Mars is about 22 km high, roughly 2.5 times the height of Mount Everest.",
                "Valles Marineris is a canyon about 4,000 km long, as wide as the United States.",
                "Mars is red because its dust is rich in iron oxide, the same compound as rust."));
        add(new Body("phobos", "PHOBOS", "MOON OF MARS", 1.52, 240, 540, 62,
                s("SIZE", "about 27 × 22 × 18 km", "ORBIT", "~6,000 km above Mars", "BIGGEST CRATER", "Stickney, ~9 km", "FATE", "Falling slowly toward Mars"),
                "Phobos orbits closer to its planet than any other moon in the solar system, about 6,000 km above Mars.",
                "It drifts about 2 m closer to Mars every century. In around 50 million years it will crash or break into a ring.",
                "Phobos circles Mars three times a day, so it rises in the west and sets in the east."));
        // ---------------------------------------------------------------- home
        add(new Body("moon", "THE MOON", "EARTH'S ONLY NATURAL SATELLITE", 1.0, 1000, 230, 160,
                s("FROM EARTH", "384,400 km", "DIAMETER", "3,475 km", "LIGHT TO EARTH", "1.3 seconds", "TEMPERATURE", "+120 °C day, -170 °C night"),
                "Twelve astronauts walked on the Moon between 1969 and 1972, on the Apollo missions.",
                "The Moon always shows Earth the same face, because it spins exactly once per orbit.",
                "It drifts about 3.8 cm farther from Earth every year."));
        add(new Body("earth", "EARTH", "HOME  ·  3RD PLANET", 1.0, 640, 860, 300,
                s("FROM THE SUN", "150 million km (1 AU)", "DIAMETER", "12,756 km", "ONE DAY", "24 h", "ONE YEAR", "365.25 days",
                  "WATER", "About 71% of the surface", "LIFE", "The only place we know of"),
                "Sunlight takes about 8 minutes and 20 seconds to reach Earth.",
                "Earth is the only world we know where liquid water stays on the surface, and the only one with known life.",
                "Seen from Neptune, Earth would be a tiny dot, too close to the Sun's glare to see."));
    }

    public static Body get(String id) {
        Body b = ALL.get(id);
        if (b == null) throw new IllegalArgumentException("unknown body " + id);
        return b;
    }

    public static Iterable<Body> all() { return ALL.values(); }

    public static int count() { return ALL.size(); }

    /**
     * Typical distance to Earth in km, for the HUD. For worlds beyond Earth the average Earth distance
     * is close to their mean distance from the Sun (Earth swings to either side), so we use that.
     */
    public static double kmToEarth(Body b) {
        if (b.id.equals("moon")) return 384_400;
        if (b.id.equals("earth")) return 0;
        return b.au * 149.6e6;
    }

    public static String formatKm(double km) {
        if (km >= 1e9) return String.format("%.2f BILLION KM", km / 1e9);
        if (km >= 1e6) return String.format("%.0f MILLION KM", km / 1e6);
        if (km > 0) return String.format("%,.0f KM", km);
        return "HOME";
    }

    /** One-way light delay from that distance, e.g. "4 h 02 min" or "1.3 s". */
    public static String lightDelay(double km) {
        double sec = km / 299_792.458;
        if (sec < 60) return String.format("%.1f s", sec);
        int min = (int) Math.round(sec / 60);
        if (min < 60) return min + " min";
        return (min / 60) + " h " + String.format("%02d", min % 60) + " min";
    }

    private Bodies() { }
}
