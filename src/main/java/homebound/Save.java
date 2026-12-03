package homebound;

import java.io.*;
import java.nio.file.*;
import java.util.Properties;

/** Best scores, stored in the user's home folder. */
public final class Save {
    private static final Path FILE = Paths.get(System.getProperty("user.home"), ".homebound.properties");
    private static final Properties P = new Properties();
    private static boolean loaded, disabled;

    private Save() { }

    public static void disable() { disabled = true; loaded = true; }

    private static void load() {
        if (loaded) return;
        loaded = true;
        try (InputStream in = Files.newInputStream(FILE)) {
            P.load(in);
        } catch (IOException ignored) { }
    }

    public static long get(String key) {
        load();
        try { return Long.parseLong(P.getProperty(key, "0")); } catch (NumberFormatException e) { return 0; }
    }

    /** Stores value if it beats the current best. Returns true when it is a new record. */
    public static boolean best(String key, long value) {
        if (value <= get(key)) return false;
        P.setProperty(key, Long.toString(value));
        if (!disabled) {
            try (OutputStream out = Files.newOutputStream(FILE)) {
                P.store(out, "HOMEBOUND");
            } catch (IOException ignored) { }
        }
        return true;
    }
}
