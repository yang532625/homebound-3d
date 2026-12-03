package homebound.gl;

import com.jme3.app.SimpleApplication;
import com.jme3.input.KeyInput;
import com.jme3.input.MouseInput;
import com.jme3.input.RawInputListener;
import com.jme3.input.event.JoyAxisEvent;
import com.jme3.input.event.JoyButtonEvent;
import com.jme3.input.event.KeyInputEvent;
import com.jme3.input.event.MouseButtonEvent;
import com.jme3.input.event.MouseMotionEvent;
import com.jme3.input.event.TouchEvent;
import com.jme3.system.AppSettings;
import homebound.Art;
import homebound.Bot;
import homebound.Game;
import homebound.Input;
import homebound.Layers;

import java.awt.event.KeyEvent;
import java.util.HashMap;
import java.util.Map;

/**
 * HOMEBOUND 3D: the same game simulation (homebound.Game / World, fixed 120 Hz step) rendered on the GPU
 * with jMonkeyEngine. The Java2D pipeline is kept only for the layers not yet ported (see Layers).
 */
public final class Main3D extends SimpleApplication {
    static final double STEP = 1.0 / 120;

    private static String[] launchArgs = new String[0];
    /** dev: -Dhb.glFallbackTest=true asks for GL 4.5 even on macOS, to exercise the GL 3.2 retry path there. */
    private static final boolean GL_FALLBACK_TEST = Boolean.getBoolean("hb.glFallbackTest");

    /**
     * Window / taskbar icons (rendered by homebound.IconLab from the game's art), largest first: jME hands only the
     * first one to SDL, which scales it for the title bar and taskbar. Empty if they cannot be read.
     */
    private static Object[] windowIcons() {
        java.util.List<Object> out = new java.util.ArrayList<>();
        for (int n : new int[]{256, 128, 64, 48, 32, 16}) {
            try (java.io.InputStream in = Main3D.class.getResourceAsStream("/homebound/icon/icon_" + n + ".png")) {
                if (in != null) out.add(javax.imageio.ImageIO.read(in));
            } catch (Exception ignored) { }
        }
        return out.toArray();
    }

    /** 1600x900 when it fits comfortably; otherwise 16:9 at about 85% of the usable screen (laptops, 150% scaling). */
    private static int[] initialWindowSize() {
        int w = 1600, h = 900;
        String forced = System.getProperty("hb.window"); // dev: -Dhb.window=1720x720 tests other aspect ratios
        if (forced != null && forced.matches("\\d{1,5}x\\d{1,5}")) {
            String[] p = forced.split("x");
            return new int[]{Math.max(320, Integer.parseInt(p[0])), Math.max(200, Integer.parseInt(p[1]))};
        }
        if (MacLaunch.IS_MAC) return new int[]{w, h}; // no AWT on the macOS first thread
        try {
            java.awt.Rectangle b = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
            if (b.width < w + 80 || b.height < h + 80) {
                w = (int) (b.width * 0.85);
                h = w * 9 / 16;
                if (h > b.height * 0.85) { h = (int) (b.height * 0.85); w = h * 16 / 9; }
            }
        } catch (Throwable ignored) { }
        return new int[]{Math.max(960, w), Math.max(540, h)};
    }

    /** No OpenGL 4.5 context (older integrated GPUs): relaunch once on OpenGL 3.2 instead of failing. */
    @Override
    public void handleError(String errMsg, Throwable t) {
        String m = (errMsg + " " + t).toLowerCase();
        boolean contextFail = m.contains("context") || m.contains("opengl") || m.contains("pixel format");
        if (contextFail && (!MacLaunch.IS_MAC || GL_FALLBACK_TEST) && System.getProperty("hb.gl") == null && game == null) {
            System.err.println("HOMEBOUND: OpenGL 4.5 unavailable, retrying with OpenGL 3.2 (" + errMsg + ")");
            if (MacLaunch.relaunch(java.util.List.of("-Dhb.gl=32"), launchArgs)) return;
        }
        super.handleError(errMsg, t);
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].startsWith("--")) { homebound.Main.main(args); return; } // headless dev tools
        if (MacLaunch.relaunchIfNeeded(args)) return;
        // macOS: the game uses AWT only for offscreen Java2D (UI text, baked textures); the window is GLFW/SDL.
        // Without headless AWT, the first background thread to touch AWT starts AppKit and waits for the first
        // thread, which is busy running the game: a deadlock when launched as an .app bundle.
        if (MacLaunch.IS_MAC) System.setProperty("java.awt.headless", "true");
        launchArgs = args;
        Main3D app = new Main3D();
        AppSettings s = new AppSettings(true);
        s.setTitle("HOMEBOUND");
        // jME applies only icons[0]; on macOS that would replace the bundle's .icns in the Dock, so leave it there
        if (!MacLaunch.IS_MAC) s.setIcons(windowIcons());
        int[] win = initialWindowSize();
        s.setResolution(win[0], win[1]);
        s.setResizable(true);
        // no MSAA on the window's back buffer: the 3D scene is drawn into the post chain's own single-sample buffers
        // (FXAA smooths it) and only the full-screen post quad and the pixel-aligned UI reach the window, so 4x samples
        // there bought nothing visible and cost ~160 MB+ of video memory at 3440x1440 (MSAA back buffers also read
        // back black for screenshots). -Dhb.samples=4 restores it for comparison.
        s.setSamples(Integer.getInteger("hb.samples", 0));
        s.setVSync(true);
        s.setGammaCorrection(true);
        // macOS tops out at GL 4.1 core; elsewhere GL 4.5, with an automatic retry on GL 3.2 for older GPUs (see handleError)
        s.setRenderer("32".equals(System.getProperty("hb.gl", MacLaunch.IS_MAC && !GL_FALLBACK_TEST ? "32" : "45")) ? AppSettings.LWJGL_OPENGL32 : AppSettings.LWJGL_OPENGL45);
        if (Boolean.getBoolean("hb.retina")) s.setDisplayScaleMode(AppSettings.DISPLAY_SCALE_NATIVE_PIXELS); // opt-in 2x on HiDPI (GPU cost)
        // dev/test runs (screenshots, demo bot, scripted scenes) are silent so they never disturb the machine's user
        if (System.getProperty("hb.shots") != null || System.getProperty("hb.scene") != null || System.getProperty("hb.cine") != null
                || Boolean.getBoolean("homebound.demo") || Boolean.getBoolean("hb.silent")) {
            s.setAudioRenderer(null);
            homebound.Sfx.disable();
            homebound.Save.disable(); // test runs must never touch the player's save file
        }
        // players start in borderless fullscreen on their monitor, whatever its shape (F11 returns to a window);
        // dev runs stay windowed unless -Dhb.fullscreen=true
        boolean devRun = System.getProperty("hb.shots") != null || System.getProperty("hb.scene") != null
                || System.getProperty("hb.cine") != null || System.getProperty("hb.ui") != null
                || System.getProperty("hb.window") != null || System.getProperty("hb.f11") != null
                || Boolean.getBoolean("homebound.demo");
        if (Boolean.parseBoolean(System.getProperty("hb.fullscreen", devRun ? "false" : "true"))) {
            s.setFullscreenMode(AppSettings.FULLSCREEN_MODE_BORDERLESS_WINDOW);
            s.setFullscreen(true);
        }
        app.windowedW = win[0];
        app.windowedH = win[1];
        app.setSettings(s);
        app.setShowSettings(false);
        app.setPauseOnLostFocus(false);
        app.start();
    }

    private final Input input = new Input();
    private Game game;
    private Overlay overlay;
    private Stage stage;
    private double acc;
    private boolean fpsLog;
    private long demoEnd, winStart;
    private int frames;
    private double workSum, worst;

    @Override
    public void simpleInitApp() {
        System.out.println("GPU: " + org.lwjgl.opengl.GL11.glGetString(org.lwjgl.opengl.GL11.GL_RENDERER));
        setDisplayFps(false);
        setDisplayStatView(false);
        flyCam.setEnabled(false);
        inputManager.clearMappings();
        inputManager.setCursorVisible(false);
        inputManager.addRawInputListener(new Raw());

        homebound.Main.startBackgroundWork();

        // the play field follows the window from the first frame: seed the extents before the title spawns its rocks
        Overlay.Rect r0 = Overlay.Rect.fit(settings.getWidth(), settings.getHeight());
        homebound.ViewExtent.set(settings.getWidth() / Math.max(1f, r0.w()), settings.getHeight() / Math.max(1f, r0.h()));
        game = new Game(input);
        stage = new Stage(this);
        overlay = new Overlay(guiNode, assetManager, renderer);
        // layers switch to the GPU as they are ported (see Stage)
        if ("none".equals(System.getProperty("hb.layers"))) { homebound.Layers.background = false; homebound.Layers.bodies = false; homebound.Layers.entities = false; homebound.Layers.effects = false; }

        fpsLog = Boolean.getBoolean("homebound.fps") || Boolean.getBoolean("homebound.demo");
        if (Boolean.getBoolean("homebound.demo")) {
            game.bot = new Bot();
            game.startCampaign();
            game.world.ship.god = true;
        }
        setupDevScene();
        if (GpuProf.ON) { gpuProf = new GpuProf(); gpuProf.install(this); }
        long secs = Long.getLong("homebound.demoSeconds", 0L);
        demoEnd = secs > 0 ? System.nanoTime() + secs * 1_000_000_000L : Long.MAX_VALUE;
        winStart = System.nanoTime();
    }

    @Override
    public void simpleUpdate(float tpf) {
        long t0 = System.nanoTime();
        int ww = cam.getWidth(), wh = cam.getHeight();
        Overlay.Rect r = Overlay.Rect.fit(ww, wh);
        stage.layout(ww, wh, r);
        // the play plane under the mouse, for aiming (identical to the screen point while the camera looks straight down)
        double[] p = stage.mouseToPlane(inputManager.getCursorPosition().x, inputManager.getCursorPosition().y);
        input.planeX = p[0];
        input.planeY = p[1];

        acc += Math.min(0.1, tpf) * stage.timeScale(); // < 1 only during the boss-kill slow motion
        input.poll();
        boolean first = true;
        while (acc >= STEP) {
            game.update(STEP);
            if (first) { input.consume(); first = false; }
            acc -= STEP;
        }
        if (game.bot != null) driveBot();
        if (game.fullscreenToggle) { game.fullscreenToggle = false; toggleFullscreen(); }
        enforceWindowedSize();
        devTick(tpf);
        stage.sync(game, tpf);
        // the Astro-Log shows only the backdrop, like the 2D game: hide the attract-mode rocks and aliens
        com.jme3.scene.Spatial actorsRoot = rootNode.getChild("actors");
        if (actorsRoot != null) actorsRoot.setCullHint(game.state == Game.State.CODEX ? com.jme3.scene.Spatial.CullHint.Always : com.jme3.scene.Spatial.CullHint.Inherit);
        overlay.paint(ww, wh, r, game::render, tpf);

        if (game.quitRequested || System.nanoTime() > demoEnd) stop();
        if (fpsLog) logFps(System.nanoTime() - t0);
        if (gpuProf != null) { gpuProf.update(System.nanoTime() - t0); gpuProf.label = game.state + (cine != null ? " cine=" + cine : ""); }
    }

    private GpuProf gpuProf;

    // ------------------------------------------------------------------ dev: scripted scenes + screenshots
    // -Dhb.scene=title|leg1|leg2|leg3|leg4|boss|boss2  (bot pilot, invulnerable; title = no bot)
    // -Dhb.shots=2,5,9 -Dhb.shotDir=DIR   saves DIR/shot<N>.png at those seconds, then quits after the last
    private Shot shooter;
    private String shotDir;
    private double[] shotTimes = {};
    private int shotIdx;
    private double clock;

    // -Dhb.cine=opening|leg2|leg3|leg4|boss|bossdeath|finale  plays that cutscene for real (no bot until it ends);
    // -Dhb.storyAuto=5 advances each dialogue line after 5 s; -Dhb.storyHold=true keeps bot runs from skipping stories
    private final String cine = System.getProperty("hb.cine");
    private final double storyAuto = Double.parseDouble(System.getProperty("hb.storyAuto", "0"));
    private final boolean storyHold = Boolean.getBoolean("hb.storyHold") || System.getProperty("hb.cine") != null;
    private boolean cineKill;
    private double killWait;
    private double skipAt = Double.parseDouble(System.getProperty("hb.cine.skipAt", "0"));

    private void setupCine() {
        homebound.Ship s = new homebound.Ship(0, 0);
        switch (cine) {
            case "opening" -> game.startCampaign();
            case "leg2", "leg3", "leg4" -> { s.weapon.power = 3; game.startLevel(cine.charAt(3) - '1', s, 0); }
            case "boss", "finale" -> {
                s.weapon.power = 5;
                game.startLevel(3, s, 0);
                game.skipStory();
                game.devStory(cine);
            }
            case "bossdeath" -> {
                game.bot = new Bot();
                s.weapon.power = 5;
                game.startLevel(3, s, 0);
                s.god = true;
                game.devStory("bossWave");
                cineKill = true;
            }
            default -> System.out.println("hb.cine: unknown " + cine);
        }
    }

    private void setupDevScene() {
        if (cine != null) setupCine();
        String scene = cine != null ? null : System.getProperty("hb.scene");
        if ("codex".equals(scene)) { codexAt = 3; scene = "title"; } // dev: open the Astro-Log 3 s after launch
        if (scene != null && !scene.equals("title")) {
            game.bot = new Bot();
            homebound.Ship s = new homebound.Ship(0, 0);
            s.weapon.power = scene.startsWith("boss") ? 5 : Math.min(5, 1 + (scene.length() > 3 ? scene.charAt(3) - '1' : 0));
            int leg = scene.startsWith("boss") ? 3 : Math.max(0, Math.min(3, scene.charAt(scene.length() - 1) - '1'));
            game.startLevel(leg, s, 12345);
            s.god = true;
            if (scene.startsWith("boss")) game.world.startWave(2);
            bossHalf = scene.equals("boss2");
        }
        String shots = System.getProperty("hb.shots");
        if (shots != null) {
            String[] parts = shots.split(",");
            shotTimes = new double[parts.length];
            for (int i = 0; i < parts.length; i++) shotTimes[i] = Double.parseDouble(parts[i].trim());
            String dir = System.getProperty("hb.shotDir", "shots");
            new java.io.File(dir).mkdirs();
            shotDir = dir;
            shooter = new Shot();
            guiViewPort.addProcessor(shooter);
        }
    }

    private boolean bossHalf;

    private final String uiScreen = System.getProperty("hb.ui");
    private double uiAt = Double.parseDouble(System.getProperty("hb.uiAt", "4"));
    private int f11Idx;
    private double codexAt = -1;

    private void devTick(float tpf) {
        clock += tpf;
        if (codexAt >= 0 && clock >= codexAt) { codexAt = -1; game.pressButton(2); }
        // -Dhb.ui=pause|cards|levelclear|gameover|victory|help|story -Dhb.uiAt=4: open that screen (UI captures)
        if (uiScreen != null && uiAt >= 0 && clock >= uiAt) { uiAt = -1; game.devScreen(uiScreen); }
        String f11 = System.getProperty("hb.f11"); // dev: -Dhb.f11=3,7 toggles fullscreen at those seconds
        if (f11 != null && (cam.getWidth() != lastW || cam.getHeight() != lastH)) {
            lastW = cam.getWidth(); lastH = cam.getHeight();
            System.out.println("WIN cam " + lastW + "x" + lastH + " | settings " + settings.getWidth() + "x" + settings.getHeight() + " full=" + settings.isFullscreen()
                    + " | window " + windowSize()[0] + "x" + windowSize()[1] + " at " + clock);
        }
        if (f11 != null) {
            String[] at = f11.split(",");
            if (f11Idx < at.length && clock >= Double.parseDouble(at[f11Idx].trim())) { f11Idx++; game.fullscreenToggle = true; }
        }
        if (cine != null && game.bot == null && game.world != null && (game.state == Game.State.INTRO || game.state == Game.State.PLAY)) {
            game.bot = new Bot();
            game.world.ship.god = true;
        }
        if (storyAuto > 0 && game.state == Game.State.STORY && game.storyLineTime() > storyAuto) game.storyNext();
        if (skipAt > 0 && game.state == Game.State.STORY && clock > skipAt) { skipAt = 0; game.skipStory(); } // -Dhb.cine.skipAt=s: the ESC x2 path
        if (cineKill && game.world != null && game.world.boss != null && !game.world.boss.entering() && (killWait += tpf) > 1.5) {
            cineKill = false;
            game.world.boss.hit(game.world, game.world.boss.hp + 1, game.world.boss.x, game.world.boss.y);
        }
        if (bossHalf && game.world != null && game.world.boss != null && clock > 4) { game.world.boss.hp = game.world.boss.maxHp * 0.45; bossHalf = false; }
        if (shooter != null && shotIdx < shotTimes.length && clock >= shotTimes[shotIdx]) {
            shooter.request(new java.io.File(shotDir, "shot" + (shotIdx + 1) + ".png"));
            shotIdx++;
        } else if (shooter != null && shotIdx >= shotTimes.length && clock >= shotTimes[shotTimes.length - 1] + 0.5) {
            stop();
        }
    }

    private int lastW, lastH;

    /** The OS window's size in screen points (SDL), or {-1, -1}. */
    private int[] windowSize() {
        if (!(context instanceof com.jme3.system.lwjgl.LwjglWindow lw) || lw.getWindowHandle() == 0) return new int[]{-1, -1};
        try (org.lwjgl.system.MemoryStack st = org.lwjgl.system.MemoryStack.stackPush()) {
            java.nio.IntBuffer w = st.mallocInt(1), h = st.mallocInt(1);
            org.lwjgl.sdl.SDLVideo.SDL_GetWindowSize(lw.getWindowHandle(), w, h);
            return new int[]{w.get(0), h.get(0)};
        }
    }

    /** F11: borderless fullscreen on the current monitor, and back to the previous window size. */
    private int windowedW = 1600, windowedH = 900;
    private long reconfigAt = Long.MIN_VALUE / 2;

    private void toggleFullscreen() {
        boolean goFull = !settings.isFullscreen();
        if (goFull) { windowedW = cam.getWidth(); windowedH = cam.getHeight(); }
        else settings.setResolution(windowedW, windowedH);
        settings.setFullscreenMode(AppSettings.FULLSCREEN_MODE_BORDERLESS_WINDOW);
        settings.setFullscreen(goFull);
        setSettings(settings);
        reconfigAt = System.nanoTime();
        restoreUntil = goFull ? 0 : reconfigAt + 2_000_000_000L;
        restart();
    }

    private long restoreUntil;

    /**
     * Back from fullscreen, macOS re-opens the rebuilt window at the screen's width (it restores the last frame of
     * the window, e.g. 1728x966 instead of 1600x900); for a moment after the switch, put the size back and re-centre.
     */
    private void enforceWindowedSize() {
        if (restoreUntil == 0) return;
        if (System.nanoTime() > restoreUntil || settings.isFullscreen()) { restoreUntil = 0; return; }
        if (!(context instanceof com.jme3.system.lwjgl.LwjglWindow lw) || lw.getWindowHandle() == 0) return;
        int[] ws = windowSize();
        if (ws[0] == windowedW && ws[1] == windowedH) return;
        org.lwjgl.sdl.SDLVideo.SDL_SetWindowSize(lw.getWindowHandle(), windowedW, windowedH);
        org.lwjgl.sdl.SDLVideo.SDL_SetWindowPosition(lw.getWindowHandle(), org.lwjgl.sdl.SDLVideo.SDL_WINDOWPOS_CENTERED, org.lwjgl.sdl.SDLVideo.SDL_WINDOWPOS_CENTERED);
    }

    /** Alt-tab or a click elsewhere: release held keys and pause, like the 2D window did. */
    @Override
    public void loseFocus() {
        super.loseFocus();
        input.releaseAll();
        // the F11 window rebuild briefly drops focus: that is not the player leaving
        boolean reconfiguring = System.nanoTime() - reconfigAt < 600_000_000L;
        if (game != null && game.bot == null && !reconfiguring) game.focusLostPause = true;
    }

    private void driveBot() {
        if (uiScreen != null && uiAt < 0) return; // a UI capture holds its screen
        if (game.state == Game.State.STORY && game.stateTime() > 2.5 && !storyHold) game.skipStory();
        if (game.state == Game.State.CARDS && game.stateTime() > 0.5) game.chooseCard(0);
        if (game.state == Game.State.LEVEL_CLEAR && game.stateTime() > 0.5) game.pressButton(0);
        if (game.state == Game.State.VICTORY && game.stateTime() > 2 && cine == null) game.quitRequested = true;
    }

    private void logFps(long work) {
        workSum += work / 1e6;
        worst = Math.max(worst, work / 1e6);
        frames++;
        if (System.nanoTime() - winStart > 3_000_000_000L) {
            double secs = (System.nanoTime() - winStart) / 1e9;
            System.out.printf("fps %.1f | cpu work %.2f ms | worst %.2f ms | state %s%n", frames / secs, workSum / frames, worst, game.state);
            winStart = System.nanoTime(); frames = 0; workSum = 0; worst = 0;
        }
    }

    // ------------------------------------------------------------------ input
    private static final Map<Integer, Integer> KEYS = new HashMap<>();
    static {
        int[][] m = {
                {KeyInput.KEY_W, KeyEvent.VK_W}, {KeyInput.KEY_A, KeyEvent.VK_A}, {KeyInput.KEY_S, KeyEvent.VK_S}, {KeyInput.KEY_D, KeyEvent.VK_D},
                {KeyInput.KEY_UP, KeyEvent.VK_UP}, {KeyInput.KEY_DOWN, KeyEvent.VK_DOWN}, {KeyInput.KEY_LEFT, KeyEvent.VK_LEFT}, {KeyInput.KEY_RIGHT, KeyEvent.VK_RIGHT},
                {KeyInput.KEY_SPACE, KeyEvent.VK_SPACE}, {KeyInput.KEY_LSHIFT, KeyEvent.VK_SHIFT}, {KeyInput.KEY_RSHIFT, KeyEvent.VK_SHIFT},
                {KeyInput.KEY_ESCAPE, KeyEvent.VK_ESCAPE}, {KeyInput.KEY_P, KeyEvent.VK_P}, {KeyInput.KEY_RETURN, KeyEvent.VK_ENTER},
                {KeyInput.KEY_NUMPADENTER, KeyEvent.VK_ENTER}, {KeyInput.KEY_M, KeyEvent.VK_M}, {KeyInput.KEY_F11, KeyEvent.VK_F11},
                {KeyInput.KEY_BACK, KeyEvent.VK_BACK_SPACE}, {KeyInput.KEY_1, KeyEvent.VK_1}, {KeyInput.KEY_2, KeyEvent.VK_2}, {KeyInput.KEY_3, KeyEvent.VK_3},
                {KeyInput.KEY_NUMPAD1, KeyEvent.VK_NUMPAD1}, {KeyInput.KEY_NUMPAD2, KeyEvent.VK_NUMPAD2}, {KeyInput.KEY_NUMPAD3, KeyEvent.VK_NUMPAD3},
        };
        for (int[] e : m) KEYS.put(e[0], e[1]);
    }

    private final class Raw implements RawInputListener {
        @Override public void beginInput() { }
        @Override public void endInput() { }
        @Override public void onJoyAxisEvent(JoyAxisEvent evt) { }
        @Override public void onJoyButtonEvent(JoyButtonEvent evt) { }
        @Override public void onTouchEvent(TouchEvent evt) { }

        @Override
        public void onMouseMotionEvent(MouseMotionEvent e) {
            Overlay.Rect r = Overlay.Rect.fit(cam.getWidth(), cam.getHeight());
            double x = (e.getX() - r.x()) / r.w() * Art.W;
            double y = (cam.getHeight() - e.getY() - r.y()) / r.h() * Art.H;
            input.mouseAt(x, y);
        }

        @Override
        public void onMouseButtonEvent(MouseButtonEvent e) {
            if (e.getButtonIndex() == MouseInput.BUTTON_LEFT) input.mouseButton(0, e.isPressed());
            if (e.getButtonIndex() == MouseInput.BUTTON_RIGHT) input.mouseButton(1, e.isPressed());
        }

        @Override
        public void onKeyEvent(KeyInputEvent e) {
            if (e.isRepeating()) return;
            Integer k = KEYS.get(e.getKeyCode());
            if (k != null) input.key(k, e.isPressed());
        }
    }
}
