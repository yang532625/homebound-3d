package homebound;

import java.awt.Color;

/** The mission script: who says what, and when. */
public final class Story {

    public static final class Line {
        public final String speaker, text;
        Line(String speaker, String text) { this.speaker = speaker; this.text = text; }
    }

    public static final String LOG = "LOG", LENA = "LENA", KOFI = "KOFI", HOUSTON = "HOUSTON";

    public static String fullName(String speaker) {
        return switch (speaker) {
            case LENA -> "CMDR. LENA RUIZ  ·  PILOT";
            case KOFI -> "DR. KOFI MENSAH  ·  ASTROBIOLOGIST";
            case HOUSTON -> "HOUSTON  ·  MISSION CONTROL";
            default -> "MISSION LOG  ·  HALCYON";
        };
    }

    public static Color color(String speaker) {
        return switch (speaker) {
            case LENA -> Art.CYAN;
            case KOFI -> Art.GOLD;
            case HOUSTON -> Art.GREEN;
            default -> Art.PAPER;
        };
    }

    private static Line[] lines(String... sp) {
        Line[] out = new Line[sp.length / 2];
        for (int i = 0; i < out.length; i++) out[i] = new Line(sp[i * 2], sp[i * 2 + 1]);
        return out;
    }

    /** Opening cinematic, played over Neptune. */
    public static final Line[] OPENING = lines(
            LOG, "2058. NASA's deep-space antennas pick up a radio signal from Triton, Neptune's largest moon. It repeats every 11 minutes.",
            LOG, "Three years later the ship HALCYON reaches Neptune, 4.5 billion km from home, with a crew of two: Commander Lena Ruiz and astrobiologist Dr. Kofi Mensah.",
            LOG, "They search Triton's frozen plains for 41 days. No microbes, no ruins, nobody. Only nitrogen ice at -235 °C.",
            LOG, "On day 42 the signal stops, and Houston calls it: no life found. Come home.",
            KOFI, "Forty-one days at the edge of the solar system and I've got nothing to show but ice. I really thought someone was out here.",
            LENA, "Engines are warm, Kofi. Let's go home.",
            KOFI, "Lena... wait. Radar. Something is coming up out of Neptune's clouds. Dozens of contacts.",
            LENA, "Nobody was home, huh? Looks like they were just waiting for us to leave. Weapons online. We're going home the hard way.");

    /** Shown before each campaign leg (index 0..3). */
    public static final Line[][] LEG_START = {
            lines(LENA, "Neptune's winds hit 2,000 km/h down there. Up here it's just them and us.",
                  KOFI, "Those drones aren't made of anything I recognise. Shoot first, take samples later."),
            lines(LENA, "Uranus ahead, 1.6 billion km closer to home. Look at it: a whole planet tipped over on its side.",
                  KOFI, "And then Saturn. If they follow us into the ring plane, the ice will hide us. Or crush us."),
            lines(HOUSTON, "Halcyon, Houston. This message left Earth 43 minutes ago, so by now you're at Jupiter. Its radiation belts are hot today. Do not linger.",
                  LENA, "Copy, Houston. They'll hear that in 43 minutes. Fast pass at Jupiter, then straight through the asteroid belt.",
                  KOFI, "Fun fact: the real belt is mostly empty space. You could fly through it and never see a rock."),
            lines(HOUSTON, "Halcyon, Houston, about 13 minutes behind you. We have you on Mars approach. Two people, over 4 billion km, 3 years. We're proud of you.",
                  KOFI, "Houston... the contacts are still behind us. More of them every hour.",
                  LENA, "Then we finish it before it reaches home. Mars, then the Moon, then a hot shower."),
    };

    /** Shown after each leg is cleared (index 0..2; the last leg ends in the finale). */
    public static final Line[][] LEG_END = {
            lines(KOFI, "I scanned the wreckage. These things are not machines, and they're not animals either. They're both.",
                  LENA, "Next stop Uranus. Strap in, it's a long drive."),
            lines(KOFI, "Lena, we passed Enceladus. An ocean under the ice, the best place in the solar system to find life...",
                  LENA, "...and we found it chasing us instead. I know. Keep scanning."),
            lines(KOFI, "They were pushing asteroids into our path. They learn, Lena.",
                  LENA, "So do I. Mars is next."),
    };

    /** The boss reveals itself in orbit around the Moon. */
    public static final Line[] BOSS = lines(
            KOFI, "Something huge just came out from behind the Moon. It's broadcasting the Triton signal.",
            LENA, "It got here ahead of us. It was never chasing us, Kofi. It was following us home.",
            LENA, "Not today. Every weapon we have, right now!");

    /** After the boss falls. */
    public static final Line[] FINALE = lines(
            LOG, "The Hollow Crown breaks apart above the Moon's far side. Its signal goes silent.",
            HOUSTON, "Halcyon, Houston. We saw that. Welcome home, both of you.",
            HOUSTON, "We have to ask: did you find any life out there?",
            KOFI, "Houston... you might want to sit down for this one.",
            LOG, "The HALCYON enters Earth orbit after a 4.5-billion-km journey. No life was found on Triton. Life found them.");

    private Story() { }
}
