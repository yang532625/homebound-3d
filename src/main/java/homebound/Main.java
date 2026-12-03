package homebound;

import javax.swing.SwingUtilities;

/** Entry point. "--selftest" and "--snapshot DIR" run headless developer tools. */
public final class Main {
    /** Shared start-up work for any front end: audio, the 3D sprite bake and texture warm-up, all in the background. */
    public static void startBackgroundWork() {
        Sfx.init();
        Assets.start();
        new Thread(() -> { Background.warmUp(); Fx.warmUp(); }, "warmup").start();
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && (args[0].equals("--version") || args[0].equals("-v"))) {
            System.out.println(Provenance.banner());
            return;
        }
        if (args.length > 0 && (args[0].equals("--selftest") || args[0].equals("--snapshot") || args[0].equals("--artsheet"))) {
            System.setProperty("java.awt.headless", "true");
            if (args[0].equals("--artsheet")) { ArtLab.contactSheet(args.length > 1 ? args[1] : "artsheet"); return; }
            Sfx.disable();
            Save.disable();
            if (args[0].equals("--selftest")) DevTools.selfTest();
            else DevTools.snapshots(args.length > 1 ? args[1] : "snapshots");
            return;
        }
        // The default pipeline runs at full speed; "--opengl" is available for slow machines.
        if (args.length > 0 && args[0].equals("--opengl")) System.setProperty("sun.java2d.opengl", "true");
        // keep Windows' high-resolution timer active so the loop paces smoothly
        Thread hiRes = new Thread(() -> {
            try { Thread.sleep(Long.MAX_VALUE); } catch (InterruptedException ignored) { }
        }, "hires-timer");
        hiRes.setDaemon(true);
        hiRes.start();
        Sfx.init();
        Assets.start(); // 3D sprite bakes on background threads (ship first: it is on the title screen)
        new Thread(() -> { Background.warmUp(); Fx.warmUp(); }, "warmup").start();
        SwingUtilities.invokeLater(GameWindow::new);
    }
}
