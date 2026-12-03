package homebound;

import javax.swing.*;
import java.awt.*;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.image.BufferStrategy;
import java.awt.image.BufferedImage;

/** Window, letterboxed scaling and the fixed-step game loop. */
public final class GameWindow {
    private static final double STEP = 1 / 120.0;
    private final JFrame frame;
    private final Canvas canvas;
    private final Input input = new Input();
    private final Game game;

    public GameWindow() {
        frame = new JFrame("HOMEBOUND");
        canvas = new Canvas();
        canvas.setPreferredSize(new Dimension(Art.W, Art.H));
        canvas.setBackground(Color.BLACK);
        canvas.setIgnoreRepaint(true);
        canvas.setFocusTraversalKeysEnabled(false);
        frame.add(canvas);
        frame.pack();
        // shrink to fit small / high-DPI laptop screens, keeping 16:9
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        Insets ins = frame.getInsets();
        int availW = screen.width - ins.left - ins.right - 20, availH = screen.height - ins.top - ins.bottom - 20;
        if (availW < Art.W || availH < Art.H) {
            double k = Math.min(availW / (double) Art.W, availH / (double) Art.H);
            canvas.setPreferredSize(new Dimension((int) (Art.W * k), (int) (Art.H * k)));
            frame.pack();
        }
        frame.setMinimumSize(new Dimension(640, 400));
        frame.setLocationRelativeTo(null);
        frame.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        frame.setIconImage(icon());
        // swap in the 3D ship as soon as its bake lands (never blocks window creation)
        Thread iconT = new Thread(() -> {
            for (int i = 0; i < 400 && (Assets.ship == null || !Assets.ship.complete()); i++) {
                try { Thread.sleep(25); } catch (InterruptedException e) { return; }
            }
            if (Assets.ship != null && Assets.ship.any()) {
                Image im = icon();
                SwingUtilities.invokeLater(() -> frame.setIconImage(im));
            }
        }, "icon");
        iconT.setDaemon(true);
        iconT.start();
        canvas.addKeyListener(input);
        canvas.addMouseListener(input);
        canvas.addMouseMotionListener(input);
        canvas.addFocusListener(new FocusAdapter() {
            @Override public void focusLost(FocusEvent e) {
                input.releaseAll();
                // F11 re-creates the window, which also drops focus: ignore that for a moment
                if (game != null && !reconfiguring && System.nanoTime() - lastToggle > 600_000_000L) game.focusLostPause = true;
            }
        });
        canvas.setCursor(Toolkit.getDefaultToolkit().createCustomCursor(
                new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB), new Point(0, 0), "none"));
        frame.setVisible(true);
        canvas.requestFocus();
        canvas.createBufferStrategy(2);
        game = new Game(input);
        if (Boolean.getBoolean("homebound.demo")) {
            game.bot = new Bot();
            game.startCampaign();
            game.world.ship.god = true;
        }
        Thread loop = new Thread(this::loop, "game-loop");
        loop.setDaemon(false);
        loop.start();
    }

    private static Image icon() {
        BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        Art.hints(g);
        g.setColor(Art.INK);
        g.fillRoundRect(0, 0, 64, 64, 16, 16);
        g.translate(32, 32);
        g.scale(0.8, 0.8);
        if (!Ship.drawHull(g, 0, 0, -Math.PI / 4, 0.6)) { // before the bake: a plain steel capsule
            g.rotate(-Math.PI / 4);
            g.setColor(Art.hex(0xb8c0cc));
            g.fillRoundRect(-26, -8, 54, 16, 16, 16);
        }
        g.dispose();
        return img;
    }

    private void loop() {
        long last = System.nanoTime();
        double acc = 0;
        boolean fpsLog = Boolean.getBoolean("homebound.fps") || Boolean.getBoolean("homebound.demo");
        long demoEnd = Long.getLong("homebound.demoSeconds", 0L) * 1_000_000_000L + System.nanoTime();
        long winStart = System.nanoTime(), worst = 0;
        int frames = 0, errors = 0;
        double workSum = 0;
        while (true) {
            long now = System.nanoTime();
            double frameTime = Math.min(0.1, (now - last) / 1e9);
            last = now;
            acc += frameTime;
            input.poll();
            boolean first = true;
            try {
                while (acc >= STEP) {
                    game.update(STEP);
                    if (first) { input.consume(); first = false; }
                    acc -= STEP;
                }
                render();
                errors = 0;
            } catch (Throwable t) {
                t.printStackTrace();
                acc = 0;
                // one bad frame is survivable; a repeating failure must not become a silent freeze
                if (++errors > 60) {
                    String msg = "HOMEBOUND hit an unexpected error and has to close: " + t;
                    try { SwingUtilities.invokeAndWait(() -> JOptionPane.showMessageDialog(frame, msg, "HOMEBOUND", JOptionPane.ERROR_MESSAGE)); }
                    catch (Exception ignored) { }
                    System.exit(1);
                }
            }
            if (game.bot != null) {
                if (game.state == Game.State.STORY && game.stateTime() > 2.5) game.skipStory();
                if (game.state == Game.State.CARDS && game.stateTime() > 0.5) game.chooseCard(0);
                if (game.state == Game.State.LEVEL_CLEAR && game.stateTime() > 0.5) game.pressButton(0);
                if (game.state == Game.State.VICTORY && game.stateTime() > 2) game.quitRequested = true;
            }
            if (fpsLog) {
                long work = System.nanoTime() - now;
                workSum += work / 1e6;
                worst = Math.max(worst, work);
                frames++;
                if (System.nanoTime() - winStart > 3_000_000_000L) {
                    double secs = (System.nanoTime() - winStart) / 1e9;
                    System.out.printf("fps %.1f | avg work %.2f ms | worst %.2f ms | state %s | entities %d | particles %d%n",
                            frames / secs, workSum / frames, worst / 1e6, game.state,
                            game.world == null ? 0 : game.world.rocks.size() + game.world.foes.size() + game.world.pbullets.size() + game.world.ebullets.size(),
                            game.world == null ? 0 : game.world.fx.count());
                    winStart = System.nanoTime(); frames = 0; workSum = 0; worst = 0;
                }
                if (Long.getLong("homebound.demoSeconds", 0L) > 0 && System.nanoTime() > demoEnd) System.exit(0);
            }
            if (game.quitRequested) System.exit(0);
            if (game.fullscreenToggle) {
                game.fullscreenToggle = false;
                reconfiguring = true;
                SwingUtilities.invokeLater(this::toggleFullscreen);
            }
            long spent = System.nanoTime() - now;
            long target = 7_000_000L;
            if (spent < target) {
                try { Thread.sleep((target - spent) / 1_000_000L, (int) ((target - spent) % 1_000_000L)); } catch (InterruptedException ignored) { }
            }
        }
    }

    /** F11: borderless fullscreen on the current monitor, and back. */
    private void toggleFullscreen() {
        try {
            GraphicsDevice dev = frame.getGraphicsConfiguration().getDevice();
            boolean goFull = !fullscreen;
            frame.dispose();
            frame.setUndecorated(goFull);
            if (goFull) {
                windowedBounds = frame.getBounds();
                frame.setBounds(dev.getDefaultConfiguration().getBounds());
            } else if (windowedBounds != null) {
                frame.setBounds(windowedBounds);
            }
            frame.setVisible(true);
            canvas.createBufferStrategy(2);
            canvas.requestFocus();
            fullscreen = goFull;
        } finally {
            lastToggle = System.nanoTime();
            reconfiguring = false;
        }
    }

    private volatile boolean reconfiguring;
    private volatile long lastToggle = System.nanoTime() - 1_000_000_000L;
    private boolean fullscreen;
    private Rectangle windowedBounds;

    private void render() {
        if (reconfiguring || !canvas.isDisplayable()) return;
        BufferStrategy bs = canvas.getBufferStrategy();
        if (bs == null) return;
        do {
            do {
                Graphics2D g = (Graphics2D) bs.getDrawGraphics();
                int cw = canvas.getWidth(), ch = canvas.getHeight();
                g.setColor(Color.BLACK);
                g.fillRect(0, 0, cw, ch);
                double s = Math.min(cw / (double) Art.W, ch / (double) Art.H);
                double ox = (cw - Art.W * s) / 2, oy = (ch - Art.H * s) / 2;
                input.scale = s;
                input.offX = ox;
                input.offY = oy;
                g.translate(ox, oy);
                g.scale(s, s);
                g.clipRect(0, 0, Art.W, Art.H);
                game.render(g);
                g.dispose();
            } while (bs.contentsRestored());
            bs.show();
        } while (bs.contentsLost());
        Toolkit.getDefaultToolkit().sync();
    }
}
