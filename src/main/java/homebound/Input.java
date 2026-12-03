package homebound;

import java.awt.event.*;

/** Keyboard + mouse state. Events arrive on the AWT thread and are latched for the game thread. */
public final class Input implements KeyListener, MouseListener, MouseMotionListener, Controls {
    private static final int N = 1024;
    private final boolean[] down = new boolean[N];
    private final boolean[] pendingPress = new boolean[N];
    private final boolean[] pressed = new boolean[N];
    private volatile boolean pendingClick, pendingRight;
    private boolean click, right;
    public volatile double mouseX = Art.W * 0.7, mouseY = Art.H * 0.4;
    public volatile boolean mouseDown, rightDown;
    public volatile double scale = 1, offX, offY;
    private double lastMx, lastMy;
    public boolean mouseMoved;

    /** Called by the loop before each update step. */
    public synchronized void poll() {
        for (int i = 0; i < N; i++) { pressed[i] = pendingPress[i]; pendingPress[i] = false; }
        click = pendingClick; pendingClick = false;
        right = pendingRight; pendingRight = false;
        mouseMoved = Math.abs(mouseX - lastMx) + Math.abs(mouseY - lastMy) > 0.5;
        lastMx = mouseX; lastMy = mouseY;
    }

    /** Clears one-shot flags after the first update step of a frame. */
    public synchronized void consume() {
        for (int i = 0; i < N; i++) pressed[i] = false;
        click = false;
        right = false;
        mouseMoved = false;
    }

    public boolean down(int code) { return code >= 0 && code < N && down[code]; }

    public boolean pressed(int code) { return code >= 0 && code < N && pressed[code]; }

    public boolean anyPressed(int... codes) {
        for (int c : codes) if (pressed(c)) return true;
        return false;
    }

    public boolean clicked() { return click; }

    // ------------------------------------------------------------------ Controls
    @Override
    public double moveX() {
        return (down(KeyEvent.VK_D) || down(KeyEvent.VK_RIGHT) ? 1 : 0) - (down(KeyEvent.VK_A) || down(KeyEvent.VK_LEFT) ? 1 : 0);
    }

    @Override
    public double moveY() {
        return (down(KeyEvent.VK_S) || down(KeyEvent.VK_DOWN) ? 1 : 0) - (down(KeyEvent.VK_W) || down(KeyEvent.VK_UP) ? 1 : 0);
    }

    @Override
    public double aimX() { return Double.isNaN(planeX) ? mouseX : planeX; }

    /** Mouse projected onto the play plane, when a 3D camera makes it differ from the screen position. */
    public volatile double planeX = Double.NaN, planeY = Double.NaN;

    /** Front-end hooks for non-AWT windows (the 3D build): AWT key codes, logical screen coordinates. */
    public synchronized void key(int code, boolean isDown) {
        if (code < 0 || code >= N) return;
        if (isDown && !down[code]) pendingPress[code] = true;
        down[code] = isDown;
    }

    public synchronized void mouseButton(int button, boolean isDown) {
        if (button == 0) { mouseDown = isDown; if (isDown) pendingClick = true; }
        if (button == 1) { rightDown = isDown; if (isDown) pendingRight = true; }
    }

    public void mouseAt(double x, double y) { mouseX = x; mouseY = y; }

    @Override
    public double aimY() { return Double.isNaN(planeY) ? mouseY : planeY; }

    @Override
    public boolean fire() { return mouseDown || down(KeyEvent.VK_SPACE); }

    @Override
    public boolean dash() { return pressed(KeyEvent.VK_SHIFT) || right; }

    // ------------------------------------------------------------------ AWT listeners
    @Override
    public synchronized void keyPressed(KeyEvent e) {
        int c = e.getKeyCode();
        if (c < 0 || c >= N) return;
        if (!down[c]) pendingPress[c] = true;
        down[c] = true;
    }

    @Override
    public synchronized void keyReleased(KeyEvent e) {
        int c = e.getKeyCode();
        if (c >= 0 && c < N) down[c] = false;
    }

    @Override
    public void keyTyped(KeyEvent e) { }

    private void move(MouseEvent e) {
        mouseX = (e.getX() - offX) / scale;
        mouseY = (e.getY() - offY) / scale;
    }

    @Override
    public void mousePressed(MouseEvent e) {
        move(e);
        e.getComponent().requestFocusInWindow();
        if (e.getButton() == MouseEvent.BUTTON1) { mouseDown = true; pendingClick = true; }
        if (e.getButton() == MouseEvent.BUTTON3) { rightDown = true; pendingRight = true; }
    }

    @Override
    public void mouseReleased(MouseEvent e) {
        if (e.getButton() == MouseEvent.BUTTON1) mouseDown = false;
        if (e.getButton() == MouseEvent.BUTTON3) rightDown = false;
    }

    @Override
    public void mouseClicked(MouseEvent e) { }

    @Override
    public void mouseEntered(MouseEvent e) { }

    @Override
    public void mouseExited(MouseEvent e) { }

    @Override
    public void mouseDragged(MouseEvent e) { move(e); }

    @Override
    public void mouseMoved(MouseEvent e) { move(e); }

    /** Releases everything (e.g. when the window loses focus). */
    public synchronized void releaseAll() {
        for (int i = 0; i < N; i++) down[i] = false;
        mouseDown = false;
        rightDown = false;
    }

    /** Test helper: simulate a key press for one step. */
    public synchronized void simulatePress(int code) { pendingPress[code] = true; }

    public synchronized void simulateClick(double x, double y) { mouseX = x; mouseY = y; pendingClick = true; }
}
