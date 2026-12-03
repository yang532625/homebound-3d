package homebound.gl;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;

/**
 * macOS requires the OpenGL window on the process's first thread (-XstartOnFirstThread). When the game is started
 * with a plain "java -jar" or a double-click, relaunch the same JVM once with that flag so it just works.
 */
final class MacLaunch {
    static final boolean IS_MAC = System.getProperty("os.name", "").toLowerCase().contains("mac");
    private static final String MARK = "homebound.relaunched";

    static boolean relaunchIfNeeded(String[] args) {
        if (!IS_MAC || Boolean.getBoolean(MARK)) return false;
        // the java launcher marks a first-thread start in the environment (launcher flags are not in getInputArguments)
        if ("1".equals(System.getenv("JAVA_STARTED_ON_FIRST_THREAD_" + ProcessHandle.current().pid()))) return false;
        if (ManagementFactory.getRuntimeMXBean().getInputArguments().contains("-XstartOnFirstThread")) return false;
        try {
            String java = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
            String jar = new File(MacLaunch.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getPath();
            List<String> cmd = new ArrayList<>();
            cmd.add(java);
            cmd.add("-XstartOnFirstThread");
            cmd.add("-D" + MARK + "=true");
            cmd.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
            cmd.add("-cp");
            cmd.add(jar);
            cmd.add(Main3D.class.getName());
            cmd.addAll(List.of(args));
            Process p = new ProcessBuilder(cmd).inheritIO().start();
            System.exit(p.waitFor());
            return true;
        } catch (Exception e) {
            System.err.println("HOMEBOUND: could not relaunch with -XstartOnFirstThread (" + e + "); trying anyway");
            return false;
        }
    }

    /** Starts this game again in a fresh JVM with extra JVM options, waits for it, and exits with its status. */
    static boolean relaunch(List<String> extraJvm, String[] args) {
        try {
            String java = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
            String jar = new File(MacLaunch.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getPath();
            List<String> cmd = new ArrayList<>();
            cmd.add(java);
            cmd.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
            cmd.addAll(extraJvm);
            cmd.add("-cp");
            cmd.add(jar);
            cmd.add(Main3D.class.getName());
            cmd.addAll(List.of(args));
            Process p = new ProcessBuilder(cmd).inheritIO().start();
            System.exit(p.waitFor());
            return true;
        } catch (Exception e) {
            System.err.println("HOMEBOUND: relaunch failed: " + e);
            return false;
        }
    }

    private MacLaunch() { }
}
