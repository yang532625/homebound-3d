package homebound;

import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.font.TextLayout;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.List;

/** Screen flow (title, intro, play, cards, results) and all menu rendering. */
public final class Game {
    public enum State { TITLE, HELP, CODEX, STORY, INTRO, PLAY, PAUSE, CARDS, LEVEL_CLEAR, GAMEOVER, VICTORY }

    static final class Button {
        final String label;
        final double x, y, w, h;
        final Runnable action;
        final Color accent;
        /** Optional caption shown at the right of the focused item. */
        String sub;
        double hover, charge, kick;

        Button sub(String s) { sub = s; return this; }

        Button(String label, double x, double y, double w, double h, Color accent, Runnable action) {
            this.label = label; this.x = x; this.y = y; this.w = w; this.h = h; this.accent = accent; this.action = action;
        }

        boolean contains(double px, double py) { return px >= x && px <= x + w && py >= y && py <= y + h; }
    }

    /** Title-screen pilot: the ship hovers in place and fires where you point. */
    private final class TitlePilot implements Controls {
        double homeX = Art.W * 0.7, homeY = Art.H * 0.56;
        @Override public double moveX() { return Art.clamp((homeX - attract.ship.x) / 40, -1, 1); }
        @Override public double moveY() { return Art.clamp((homeY - attract.ship.y) / 40, -1, 1); }
        @Override public double aimX() { return lockOn >= 0 ? buttons.get(lockOn).x + buttons.get(lockOn).w * 0.55 : input.aimX(); }
        @Override public double aimY() { return lockOn >= 0 ? buttons.get(lockOn).y + buttons.get(lockOn).h / 2 : input.aimY(); }
        @Override public boolean fire() { return state == State.TITLE && !fadingOut && (input.mouseDown || lockOn >= 0); }
        @Override public boolean dash() { return false; }
    }

    public final Input input;
    public Bot bot;
    public State state = State.TITLE;
    public World world;

    /** The world on screen right now: the attract-mode world on the title, help and codex screens, else the game world. */
    public World visibleWorld() {
        return state == State.TITLE || state == State.HELP || state == State.CODEX ? attract : world;
    }
    private World attract;
    private final TitlePilot titlePilot = new TitlePilot();
    private final Hud hud = new Hud();
    private final Random rnd = new Random();
    private double t, stateT;

    private int levelIndex;
    private boolean endless;
    private EnumMap<Upgrade, Integer> loadout = new EnumMap<>(Upgrade.class);
    private int loadoutPower = 1;
    private long loadoutScore;
    private double loadoutHp = 100, healed;
    private State pausedFrom = State.PLAY;
    private double pausedT;
    /** Set from the AWT thread when the window loses focus; handled on the game thread. */
    public volatile boolean focusLostPause;
    private int totalRocks, totalEnemies, totalMaxCombo;
    private double totalTime;

    private List<Upgrade> offer = new ArrayList<>();
    private int cardSel = -1, cardChosen = -1;
    private double chosenT;
    private final double[] cardHover = new double[3];
    private Runnable afterCards;

    private final List<Button> buttons = new ArrayList<>();
    private int focus;

    private double fade = 1;
    private boolean fadingOut;
    private Runnable fadeAction;
    public boolean quitRequested, fullscreenToggle;
    private boolean newRecord;
    private long finalScore;
    private double fireworkT;
    private boolean titleFired;
    /** Title button the ship has locked onto after a click (-1 = none). */
    private int lockOn = -1;

    public Game(Input input) {
        this.input = input;
        toTitle();
    }

    private Controls pilot() { return bot != null ? bot : input; }

    private void setState(State s) {
        lockOn = -1;
        if (s != state) UIFx.epoch++;
        state = s;
        stateT = 0;
        buttons.clear();
        focus = 0;
        selSnap = true;
    }

    public double time() { return t; }

    public double stateTime() { return stateT; }

    // ------------------------------------------------------------------ flow
    public void toTitle() {
        Ship s = new Ship(Art.W * 0.7, Art.H * 0.56);
        s.god = true;
        attract = new World(Levels.CAMPAIGN[0], s, 0, true);
        for (int i = 0; i < 6; i++) attract.spawnRock(Art.RNG.nextDouble() < 0.6 ? 3 : 2, Art.RNG.nextInt(4), 1, 0.8);
        showTitleMenu();
    }

    private void showTitleMenu() {
        setState(State.TITLE);
        double x = 96, y = 352, w = 384, h = 44, gap = 52;
        buttons.add(new Button("CAMPAIGN", x, y, w, h, Art.CYAN, () -> fadeTo(this::startCampaign)).sub("4 LEGS  \u00b7  STORY"));
        buttons.add(new Button("GRAND TOUR", x, y + gap, w, h, Art.PINK, () -> fadeTo(this::startEndless)).sub("ENDLESS"));
        buttons.add(new Button("ASTRO-LOG", x, y + gap * 2, w, h, Art.GOLD, this::openCodex).sub("16 REAL WORLDS"));
        buttons.add(new Button("CONTROLS", x, y + gap * 3, w, h, Art.GREEN, () -> setState(State.HELP)).sub("KEYS  \u00b7  TIPS"));
        buttons.add(new Button("QUIT", x, y + gap * 4, w, h, Art.MUTED, () -> quitRequested = true));
    }

    public void startCampaign() {
        endless = false;
        totalRocks = totalEnemies = totalMaxCombo = 0;
        totalTime = 0;
        startLevel(0, new Ship(Art.W / 2.0, Art.H * 0.68), 0);
    }

    public void startEndless() {
        endless = true;
        totalRocks = totalEnemies = totalMaxCombo = 0;
        totalTime = 0;
        startLevel(0, new Ship(Art.W / 2.0, Art.H * 0.68), 0);
    }

    public void startLevel(int idx, Ship ship, long score) {
        levelIndex = idx;
        Levels.Level L = endless ? Levels.ENDLESS : Levels.CAMPAIGN[idx];
        ship.resetForSector(Art.W / 2.0, Art.H * 0.68);
        world = new World(L, ship, score, false);
        loadout = new EnumMap<>(ship.levels);
        loadoutPower = ship.weapon.power;
        loadoutScore = score;
        loadoutHp = ship.hp;
        setState(State.INTRO);
        if (!endless && !retrying && bot == null) {
            Story.Line[] pre = Story.LEG_START[idx];
            if (idx == 0) {
                Story.Line[] all = new Story.Line[Story.OPENING.length + pre.length];
                System.arraycopy(Story.OPENING, 0, all, 0, Story.OPENING.length);
                System.arraycopy(pre, 0, all, Story.OPENING.length, pre.length);
                pre = all;
            }
            story(pre, () -> setState(State.INTRO));
        }
        retrying = false;
        Sfx.play("wave", 0.5, 0.3);
    }

    private boolean retrying;

    private void retry() {
        retrying = true;
        if (endless) {
            startEndless();
        } else {
            Ship s = Ship.fromLoadout(loadout, loadoutPower, loadoutHp, Art.W / 2.0, Art.H * 0.68);
            startLevel(levelIndex, s, loadoutScore);
        }
    }

    private void accumulate() {
        totalRocks += world.stats.rocks;
        totalEnemies += world.stats.enemies;
        totalMaxCombo = Math.max(totalMaxCombo, world.stats.maxCombo);
        totalTime += world.stats.time;
    }

    private void handleEvent() {
        World.Event e = world.event;
        if (e == World.Event.NONE) return;
        world.event = World.Event.NONE;
        switch (e) {
            case WAVE_CLEARED -> openCards(() -> {
                int next = world.wave + 1;
                setState(State.PLAY);
                world.startWave(next);
                if (!endless && world.level.isBossWave(next) && bot == null) story(Story.BOSS, () -> setState(State.PLAY));
            });
            case LEVEL_CLEARED -> {
                accumulate();
                boolean last = !endless && levelIndex == Levels.CAMPAIGN.length - 1;
                if (bot != null) { if (last) victory(); else levelClear(); }
                else if (last) { world.bg.setBody("earth", false); story(Story.FINALE, this::victory); }
                else if (!endless) story(Story.LEG_END[levelIndex], this::levelClear);
                else levelClear();
            }
            case PLAYER_DEAD -> gameOver();
            default -> { }
        }
    }

    void levelClear() {
        double before = world.ship.hp;
        world.ship.heal(30);
        healed = world.ship.hp - before;
        setState(State.LEVEL_CLEAR);
        buttons.add(new Button("CONTINUE", Art.W / 2.0 - 150, 560, 300, 52, Art.CYAN,
                () -> openCards(() -> fadeTo(() -> startLevel(levelIndex + 1, world.ship, world.score)))));
        Sfx.play("power", 0.6, 0.2);
    }

    void gameOver() {
        finalScore = world.score;
        newRecord = Save.best(endless ? "endless" : "campaign", finalScore);
        if (endless) Save.best("endlessWave", world.wave + 1);
        setState(State.GAMEOVER);
        buttons.add(new Button(endless ? "TRY AGAIN" : "RETRY LEG", Art.W / 2.0 - 320, 560, 300, 52, Art.CYAN, () -> fadeTo(this::retry)));
        buttons.add(new Button("MAIN MENU", Art.W / 2.0 + 20, 560, 300, 52, Art.MUTED, () -> fadeTo(this::toTitle)));
    }

    void victory() {
        world.bg.setBody("earth", false);
        world.rocks.clear();
        world.ebullets.clear();
        finalScore = world.score;
        newRecord = Save.best("campaign", finalScore);
        Save.best("cleared", 1);
        setState(State.VICTORY);
        buttons.add(new Button("GRAND TOUR", Art.W / 2.0 - 320, 600, 300, 52, Art.PINK, () -> fadeTo(this::startEndless)));
        buttons.add(new Button("MAIN MENU", Art.W / 2.0 + 20, 600, 300, 52, Art.MUTED, () -> fadeTo(this::toTitle)));
        Sfx.play("wave", 0.8, 0.2);
    }

    /** Centre of the pause menu column. */
    private static final double PAUSE_X = 850;

    void pause() {
        pausedFrom = state == State.INTRO || state == State.CARDS ? state : State.PLAY;
        pausedT = stateT;
        setState(State.PAUSE);
        input.releaseAll();
        double x = PAUSE_X - 150; // right column: the left side shows the world's data card
        buttons.add(new Button("RESUME", x, 306, 330, 44, Art.CYAN, this::resume).sub("ESC"));
        // from the upgrade cards the leg may already be complete, so only resume / menu make sense there
        if (pausedFrom != State.CARDS)
            buttons.add(new Button(endless ? "RESTART" : "RESTART LEG", x, 358, 330, 44, Art.ORANGE, () -> fadeTo(this::retry))
                    .sub(endless ? "FROM WAVE 1" : "KEEPS LEG-START LOADOUT"));
        buttons.add(new Button("MAIN MENU", x, pausedFrom != State.CARDS ? 410 : 358, 330, 44, Art.MUTED, () -> fadeTo(this::toTitle)));
    }

    private void resume() {
        double pt = pausedT;
        setState(pausedFrom);
        stateT = pt;
    }

    // ------------------------------------------------------------------ story (comms panel)
    private Story.Line[] storyLines;
    private int storyIdx;
    private double storyChars;
    private Runnable storyAfter;
    private double skipArm;

    /** Plays dialogue over the live (paused) world, then runs 'after'. */
    public void story(Story.Line[] lines, Runnable after) {
        storyLines = lines;
        storyIdx = 0;
        storyChars = 0;
        storyLineT = 0;
        skipArm = 0;
        storyAfter = after;
        input.releaseAll();
        setState(State.STORY);
    }

    // read-only views for the cinematic camera (homebound.gl.CineDirector)
    /** The dialogue on screen, or null outside the STORY state. */
    public Story.Line[] storyLines() { return state == State.STORY ? storyLines : null; }

    public int storyIndex() { return storyIdx; }

    /** Seconds since the current line appeared. */
    public double storyLineTime() { return storyLineT; }

    private double storyLineT;

    /** Dev hook (unattended cutscene captures): finish typing and advance to the next line, like a click. */
    public void storyNext() {
        if (state != State.STORY || storyLines == null) return;
        storyChars = 0;
        storyLineT = 0;
        storyIdx++;
        if (storyIdx >= storyLines.length) skipStory();
    }

    /** Dev hook (cutscene captures): jump straight to the boss reveal ("boss"), the boss wave without it, or the finale. */
    public void devStory(String which) {
        int last = world.level.waveCount() - 1;
        switch (which) {
            case "boss" -> { setState(State.PLAY); world.startWave(last); story(Story.BOSS, () -> setState(State.PLAY)); }
            case "bossWave" -> { setState(State.PLAY); world.startWave(last); }
            case "finale" -> { setState(State.PLAY); world.startWave(last); world.foes.clear(); world.boss = null; world.bg.setBody("earth", false); story(Story.FINALE, this::victory); }
            default -> { }
        }
    }

    /** Test hook / ESC: jump past the dialogue. */
    public void skipStory() {
        if (state != State.STORY) return;
        Runnable a = storyAfter;
        storyAfter = null;
        if (a != null) a.run();
    }

    private void updateStory(double dt) {
        if (storyLines == null) { skipStory(); return; }
        String text = storyLines[storyIdx].text;
        storyLineT += dt;
        storyChars = Math.min(text.length(), storyChars + dt * 52);
        if (((int) storyChars) % 3 == 0 && storyChars < text.length()) Sfx.play("ui_hover", 0.06, 0.05);
        if (stateT < 0.3 || fadingOut) return;
        skipArm = Math.max(0, skipArm - dt);
        if (input.anyPressed(KeyEvent.VK_ESCAPE)) {
            if (skipArm > 0) { Sfx.play("ui_click", 0.4, 0.05); skipArm = 0; skipStory(); return; }
            skipArm = 2.0; // first press arms the skip, so one stray ESC never throws away a scene
            Sfx.play("ui_hover", 0.4, 0.05);
        }
        if (input.clicked() || input.anyPressed(KeyEvent.VK_ENTER, KeyEvent.VK_SPACE)) {
            if (storyChars < text.length()) { storyChars = text.length(); return; }
            Sfx.play("ui_click", 0.35, 0.05);
            storyIdx++;
            storyChars = 0;
            storyLineT = 0;
            if (storyIdx >= storyLines.length) skipStory();
        }
    }

    // ------------------------------------------------------------------ astro-log (codex)
    private final List<Bodies.Body> codex = new ArrayList<>();
    private int codexSel;

    private void openCodex() {
        codex.clear();
        for (Bodies.Body b : Bodies.all()) codex.add(b);
        setState(State.CODEX);
        codexSel = 0;
    }

    private Rectangle2D codexRow(int i) {
        return new Rectangle2D.Double(CODEX_LIST_X, CODEX_LIST_Y + i * CODEX_ROW, CODEX_LIST_W, CODEX_ROW);
    }

    private void updateCodex(double dt) {
        attract.update(dt, titlePilot);
        if (stateT < 0.25) return;
        int n = codex.size();
        for (int i = 0; i < n; i++) {
            if (codexRow(i).contains(input.mouseX, input.mouseY) && (input.mouseMoved || input.clicked()) && codexSel != i) {
                codexSel = i;
                Sfx.play("ui_hover", 0.3, 0.03);
            }
        }
        if (input.anyPressed(KeyEvent.VK_DOWN, KeyEvent.VK_S)) { codexSel = (codexSel + 1) % n; Sfx.play("ui_hover", 0.3, 0.03); }
        if (input.anyPressed(KeyEvent.VK_UP, KeyEvent.VK_W)) { codexSel = (codexSel - 1 + n) % n; Sfx.play("ui_hover", 0.3, 0.03); }
        if (input.anyPressed(KeyEvent.VK_RIGHT, KeyEvent.VK_D)) { codexSel = Math.min(n - 1, codexSel + 8); Sfx.play("ui_hover", 0.3, 0.03); }
        if (input.anyPressed(KeyEvent.VK_LEFT, KeyEvent.VK_A)) { codexSel = Math.max(0, codexSel - 8); Sfx.play("ui_hover", 0.3, 0.03); }
        boolean back = input.anyPressed(KeyEvent.VK_ESCAPE, KeyEvent.VK_BACK_SPACE)
                || (input.clicked() && new Rectangle2D.Double(CODEX_LIST_X, 672, 220, 32).contains(input.mouseX, input.mouseY));
        if (back) { Sfx.play("ui_click", 0.4, 0.05); showTitleMenu(); focus = 2; }
    }

    public void openCards(Runnable after) {
        offer = Upgrade.offer(world.ship, rnd);
        if (offer.isEmpty()) { after.run(); return; }
        afterCards = after;
        setState(State.CARDS);
        cardSel = -1;
        cardChosen = -1;
        Arrays.fill(cardHover, 0);
        Sfx.play("card", 0.5, 0.2);
    }

    /** Test hook: pick a card directly. */
    public void chooseCard(int i) {
        if (state != State.CARDS || cardChosen >= 0 || i < 0 || i >= offer.size()) return;
        cardChosen = i;
        chosenT = 0;
        Sfx.play("ui_click", 0.5, 0.05);
    }

    /** Dev hook (UI captures): open a screen directly: pause, cards, levelclear, gameover, victory, help, story. */
    public void devScreen(String which) {
        switch (which) {
            case "help" -> { if (state == State.TITLE) setState(State.HELP); }
            case "pause" -> { if (world != null) pause(); }
            case "cards" -> { if (world != null) openCards(() -> setState(State.PLAY)); }
            case "levelclear" -> { if (world != null) { world.stats.rocks = 37; world.stats.enemies = 21; world.stats.maxCombo = 14; world.stats.time = 151; levelClear(); } }
            case "gameover" -> { if (world != null) gameOver(); }
            case "victory" -> { if (world != null) { totalRocks = 142; totalEnemies = 96; totalMaxCombo = 31; totalTime = 1104; victory(); } }
            case "story" -> { if (world != null) story(Story.LEG_START[Math.max(0, levelIndex)], () -> setState(State.PLAY)); }
            default -> System.out.println("hb.ui: unknown " + which);
        }
    }

    /** Test hook: press the focused / first button. */
    public void pressButton(int i) {
        if (i >= 0 && i < buttons.size()) buttons.get(i).action.run();
    }

    public void fadeTo(Runnable r) {
        if (fadingOut) return;
        fadingOut = true;
        fadeAction = r;
    }

    // ------------------------------------------------------------------ update
    public void update(double dt) {
        t += dt;
        stateT += dt;
        if (input.pressed(KeyEvent.VK_M)) Sfx.toggleMute();
        if (input.pressed(KeyEvent.VK_F11)) fullscreenToggle = true;
        if (focusLostPause) {
            focusLostPause = false;
            if (bot == null && (state == State.INTRO || (state == State.PLAY && world.phase != World.Phase.DEAD))) pause();
        }
        if (fadingOut) {
            fade += dt * 3.4;
            if (fade >= 1) {
                fade = 1;
                fadingOut = false;
                Runnable a = fadeAction;
                fadeAction = null;
                if (a != null) a.run();
            }
        } else if (fade > 0) {
            fade = Math.max(0, fade - dt * 2.2);
        }

        switch (state) {
            case TITLE -> {
                attract.update(dt, titlePilot);
                if (titlePilot.fire()) titleFired = true;
                shootableButtons(dt);
                updateButtons(dt);
            }
            case STORY -> {
                world.updateAmbient(dt);
                updateStory(dt);
            }
            case CODEX -> updateCodex(dt);
            case HELP -> {
                attract.update(dt, titlePilot);
                if (stateT > 0.25 && (input.clicked() || input.anyPressed(KeyEvent.VK_ESCAPE, KeyEvent.VK_ENTER))) {
                    Sfx.play("ui_click", 0.4, 0.05);
                    showTitleMenu();
                    focus = 2;
                }
            }
            case INTRO -> {
                if (input.anyPressed(KeyEvent.VK_ESCAPE, KeyEvent.VK_P)) { pause(); break; }
                if (bot != null) bot.think(world);
                world.update(dt, pilot());
                boolean skip = stateT > 0.6 && input.anyPressed(KeyEvent.VK_ENTER);
                if (stateT > 2.9 || skip) {
                    setState(State.PLAY);
                    world.startWave(0);
                }
            }
            case PLAY -> {
                if (input.anyPressed(KeyEvent.VK_ESCAPE, KeyEvent.VK_P) && world.phase != World.Phase.DEAD) { pause(); break; }
                if (bot != null) bot.think(world);
                world.update(dt * (world.phase == World.Phase.DEAD ? 0.4 : 1), pilot());
                handleEvent();
            }
            case PAUSE -> {
                if (input.anyPressed(KeyEvent.VK_ESCAPE, KeyEvent.VK_P)) { resume(); break; }
                updateButtons(dt);
            }
            case CARDS -> {
                if (cardChosen < 0 && input.anyPressed(KeyEvent.VK_ESCAPE, KeyEvent.VK_P)) { pause(); break; }
                world.updateAmbient(dt);
                updateCards(dt);
            }
            case VICTORY -> {
                world.updateAmbient(dt);
                fireworkT -= dt;
                if (fireworkT <= 0) {
                    fireworkT = Art.rand(0.25, 0.6);
                    // side thirds only, so bursts never sit on the headline
                    double fx = Art.RNG.nextBoolean() ? Art.rand(Field.x0() + 110, Field.x0() + 360) : Art.rand(Field.x1() - 360, Field.x1() - 110);
                    double fy = Art.rand(300, 540);
                    Color c = new Color[]{Art.GOLD, Art.PINK, Art.CYAN, Art.GREEN, Art.VIOLET}[Art.RNG.nextInt(5)];
                    world.fx.burst(Particles.SPARK, fx, fy, 46, 120, 360, 0.7, 1.4, 2, c, 1.6);
                    world.fx.add(Particles.GLOW, fx, fy, 0, 0, 0.5, 60, c, 0);
                    Sfx.play("boom_small", 0.25, 0.1);
                }
                updateButtons(dt);
            }
            default -> {
                world.updateAmbient(dt);
                updateButtons(dt);
            }
        }
    }

    private int hoveredButton() {
        for (int i = 0; i < buttons.size(); i++) if (buttons.get(i).contains(input.mouseX, input.mouseY)) return i;
        return -1;
    }

    private void updateButtons(double dt) {
        updateSelector(dt);
        for (int i = 0; i < buttons.size(); i++) {
            Button b = buttons.get(i);
            b.hover = Art.approach(b.hover, i == focus ? 1 : 0, dt * 6);
        }
        if (fadingOut || buttons.isEmpty() || stateT < 0.45) return;
        int hov = hoveredButton();
        if (input.mouseMoved && hov >= 0 && hov != focus) {
            focus = hov;
            Sfx.play("ui_hover", 0.3, 0.03);
        }
        int n = buttons.size();
        if (input.anyPressed(KeyEvent.VK_UP, KeyEvent.VK_W, KeyEvent.VK_LEFT, KeyEvent.VK_A)) {
            focus = (focus - 1 + n) % n;
            Sfx.play("ui_hover", 0.3, 0.03);
        }
        if (input.anyPressed(KeyEvent.VK_DOWN, KeyEvent.VK_S, KeyEvent.VK_RIGHT, KeyEvent.VK_D)) {
            focus = (focus + 1) % n;
            Sfx.play("ui_hover", 0.3, 0.03);
        }
        // Space is the fire key, so only Enter / click confirm
        if (input.anyPressed(KeyEvent.VK_ENTER)) activate(focus);
        else if (input.clicked() && hov >= 0 && state != State.TITLE) activate(hov); // on the title you shoot them
    }

    /**
     * Title menu: buttons are targets. Clicking a button locks the ship onto it and it shoots the
     * button until it is charged and activates. Only the button under the cursor or the locked
     * one can take charge, so stray fire at empty space never triggers anything.
     */
    private void shootableButtons(double dt) {
        int hov = hoveredButton();
        if (!fadingOut && stateT > 0.45 && input.clicked() && hov >= 0) { lockOn = hov; focus = hov; titleFired = true; }
        for (int i = 0; i < buttons.size(); i++) {
            Button b = buttons.get(i);
            b.kick = Math.max(0, b.kick - dt * 6);
            // a lock-on also charges over time, so a missed shot never strands the player
            if (i == lockOn) b.charge += dt * 1.1;
            else if (i != hov) b.charge = Math.max(0, b.charge - dt * 0.6);
        }
        if (!fadingOut && stateT > 0.45) {
            for (Bullet bl : attract.pbullets) {
                if (bl.dead) continue;
                for (int i = 0; i < buttons.size(); i++) {
                    Button b = buttons.get(i);
                    if (!b.contains(bl.x, bl.y)) continue;
                    if (i != hov && i != lockOn) { bl.dead = true; break; } // stray shots are absorbed, no charge
                    bl.dead = true;
                    b.charge += 0.36;
                    b.kick = 1;
                    focus = i;
                    attract.fx.burst(Particles.SPARK, bl.x, bl.y, 10, 80, 300, 0.15, 0.4, 1.6, b.accent, 2);
                    attract.fx.add(Particles.GLOW, bl.x, bl.y, 0, 0, 0.18, 26, b.accent, 0);
                    Sfx.play("hit", 0.35, 0.03);
                    break;
                }
            }
        }
        for (int i = 0; i < buttons.size(); i++) {
            Button b = buttons.get(i);
            if (b.charge >= 1 && !fadingOut) {
                attract.fx.burst(Particles.SPARK, b.x + b.w / 2, b.y + b.h / 2, 46, 120, 520, 0.3, 0.8, 2.2, b.accent, 3);
                attract.fx.ring(b.x + b.w / 2, b.y + b.h / 2, 180, 0.5, b.accent, 3);
                for (Button o : buttons) o.charge = 0;
                lockOn = -1;
                activate(i);
                break;
            }
        }
    }

    private void activate(int i) {
        if (i < 0 || i >= buttons.size()) return;
        Sfx.play("ui_click", 0.5, 0.05);
        buttons.get(i).action.run();
    }

    private Rectangle2D cardRect(int i) {
        int n = offer.size();
        double w = 290, h = 340, gap = 36;
        double x0 = Art.W / 2.0 - (n * w + (n - 1) * gap) / 2;
        return new Rectangle2D.Double(x0 + i * (w + gap), 205, w, h);
    }

    private void updateCards(double dt) {
        for (int i = 0; i < cardHover.length; i++) cardHover[i] = Art.approach(cardHover[i], i == cardSel ? 1 : 0, dt * 7);
        if (cardChosen >= 0) {
            chosenT += dt;
            if (chosenT > 0.55) {
                Upgrade u = offer.get(cardChosen);
                world.ship.addUpgrade(u);
                cardChosen = -1;
                Runnable a = afterCards;
                afterCards = null;
                if (a != null) a.run();
            }
            return;
        }
        if (stateT < 0.4 || fadingOut) return;
        int hov = -1;
        for (int i = 0; i < offer.size(); i++) if (cardRect(i).contains(input.mouseX, input.mouseY)) hov = i;
        if (cardSel < 0) cardSel = hov >= 0 ? hov : offer.size() / 2; // a resting cursor counts; else the middle card
        if (input.mouseMoved && hov >= 0 && hov != cardSel) { cardSel = hov; Sfx.play("ui_hover", 0.3, 0.03); }
        int n = offer.size();
        if (input.anyPressed(KeyEvent.VK_LEFT, KeyEvent.VK_A)) { cardSel = cardSel < 0 ? 0 : (cardSel - 1 + n) % n; Sfx.play("ui_hover", 0.3, 0.03); }
        if (input.anyPressed(KeyEvent.VK_RIGHT, KeyEvent.VK_D)) { cardSel = cardSel < 0 ? 0 : (cardSel + 1) % n; Sfx.play("ui_hover", 0.3, 0.03); }
        for (int i = 0; i < n; i++) if (input.anyPressed(KeyEvent.VK_1 + i, KeyEvent.VK_NUMPAD1 + i)) { chooseCard(i); return; }
        if (input.anyPressed(KeyEvent.VK_ENTER) && cardSel >= 0) chooseCard(cardSel);
        else if (input.clicked() && hov >= 0) chooseCard(hov);
    }

    // ------------------------------------------------------------------ render
    public void render(Graphics2D g) {
        Art.hints(g);
        switch (state) {
            case TITLE, HELP -> {
                attract.render(g);
                // under the manual the title is not painted: the screen cross-fade carries it out
                if (state == State.TITLE) drawTitle(g);
                if (state == State.HELP) drawHelp(g);
            }
            case CODEX -> {
                if (Layers.background) attract.bg.draw(g, 0, 0);
                drawCodex(g);
            }
            case STORY -> {
                world.render(g);
                drawStory(g);
            }
            default -> {
                world.render(g);
                boolean introHud = state == State.INTRO || state == State.PAUSE;
                if (state != State.GAMEOVER && state != State.VICTORY && !introHud) {
                    // behind a modal screen the HUD recedes so the choice owns the frame
                    double ha = state == State.CARDS || state == State.LEVEL_CLEAR ? 1 - 0.7 * Art.clamp(stateT / 0.3, 0, 1) : 1;
                    Composite hc = g.getComposite();
                    Art.alpha(g, ha);
                    hud.draw(g, world, t);
                    g.setComposite(hc);
                }
                switch (state) {
                    case INTRO -> drawIntro(g);
                    case PAUSE -> drawPause(g);
                    case CARDS -> drawCards(g);
                    case LEVEL_CLEAR -> drawLevelClear(g);
                    case GAMEOVER -> drawGameOver(g);
                    case VICTORY -> drawVictory(g);
                    default -> { }
                }
            }
        }
        drawCursor(g);
        if (fade > 0 && UIFx.enabled) UIFx.fill(UIFx.OVER, 0, 0, Art.W, Art.H, Art.INK, Art.easeInOut(fade));
        else if (fade > 0) {
            Composite oc = g.getComposite();
            Art.alpha(g, Art.easeInOut(fade));
            g.setColor(Art.INK);
            g.fillRect(0, 0, Art.W, Art.H);
            g.setComposite(oc);
        }
    }

    private void dim(Graphics2D g, double a) {
        Composite oc = g.getComposite();
        Art.alpha(g, a);
        g.setColor(Art.INK);
        g.fillRect(0, 0, Art.W, Art.H);
        g.setComposite(oc);
    }

    private void drawCursor(Graphics2D g) {
        double x = input.mouseX, y = input.mouseY;
        if (UIFx.enabled) {
            if (state == State.PLAY || state == State.INTRO)
                UIFx.cursor(UIFx.CURSOR_RETICLE, x, y, t * 0.8, (11 + world.ship.weapon.recoilKick * 4) / 11, world.ship.weapon.color());
            else UIFx.cursor(UIFx.CURSOR_ARROW, x, y, 0, 1, null);
            return;
        }
        Stroke os = g.getStroke();
        if (state == State.PLAY || state == State.INTRO) {
            Color c = world.ship.weapon.color();
            double kick = world.ship.weapon.recoilKick * 4;
            double r = 11 + kick;
            AffineTransform at = g.getTransform();
            g.translate(x, y);
            g.rotate(t * 0.8);
            g.setColor(Art.alpha(Color.BLACK, 0.5));
            g.setStroke(new BasicStroke(3.5f));
            g.draw(new Arc2D.Double(-r, -r, r * 2, r * 2, 20, 50, Arc2D.OPEN));
            g.draw(new Arc2D.Double(-r, -r, r * 2, r * 2, 200, 50, Arc2D.OPEN));
            g.setColor(c);
            g.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(new Arc2D.Double(-r, -r, r * 2, r * 2, 20, 50, Arc2D.OPEN));
            g.draw(new Arc2D.Double(-r, -r, r * 2, r * 2, 200, 50, Arc2D.OPEN));
            g.setTransform(at);
            for (int i = 0; i < 4; i++) {
                double a = i * Math.PI / 2;
                g.draw(new Line2D.Double(x + Math.cos(a) * (r - 4), y + Math.sin(a) * (r - 4), x + Math.cos(a) * (r + 5), y + Math.sin(a) * (r + 5)));
            }
            g.fill(new Ellipse2D.Double(x - 1.6, y - 1.6, 3.2, 3.2));
        } else {
            Path2D p = new Path2D.Double();
            p.moveTo(x, y); p.lineTo(x + 13, y + 10); p.lineTo(x + 6, y + 11); p.lineTo(x + 2, y + 17); p.closePath();
            g.setColor(Art.alpha(Color.BLACK, 0.6));
            g.setStroke(new BasicStroke(2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(p);
            g.setColor(Color.WHITE);
            g.fill(p);
        }
        g.setStroke(os);
    }

    // ------------------------------------------------------------------ menu list (title, pause, results)
    /** The selection bar glides between items on a critically damped spring. */
    private double selX, selY, selW, selH, selR = 0.21, selG = 0.89, selB = 1;
    private boolean selSnap = true;

    private void updateSelector(double dt) {
        if (buttons.isEmpty()) return;
        Button f = buttons.get(Math.min(focus, buttons.size() - 1));
        if (selSnap) {
            selX = f.x; selY = f.y; selW = f.w; selH = f.h; selSnap = false;
            selR = f.accent.getRed() / 255.0; selG = f.accent.getGreen() / 255.0; selB = f.accent.getBlue() / 255.0;
        }
        double k = 1 - Math.exp(-dt * 18);
        selX += (f.x - selX) * k; selY += (f.y - selY) * k; selW += (f.w - selW) * k; selH += (f.h - selH) * k;
        double kc = 1 - Math.exp(-dt * 10);
        selR += (f.accent.getRed() / 255.0 - selR) * kc;
        selG += (f.accent.getGreen() / 255.0 - selG) * kc;
        selB += (f.accent.getBlue() / 255.0 - selB) * kc;
    }

    private Color selColor() { return new Color((float) Art.clamp(selR, 0, 1), (float) Art.clamp(selG, 0, 1), (float) Art.clamp(selB, 0, 1)); }

    /** The focus bar: an accent wash fading right, hairlines, a solid lead edge and corner ticks. */
    private void drawSelector(Graphics2D g, double a) {
        if (buttons.isEmpty() || a <= 0.01 || selSnap) return;
        Composite oc = g.getComposite();
        Art.alpha(g, a);
        Color c = selColor();
        double x = selX, y = selY, w = selW, h = selH;
        Art.glow(g, x + 6, y + h / 2, h * 0.9, c, 0.22);
        g.setPaint(new GradientPaint((float) x, 0, Art.alpha(Art.INK, 0.55), (float) (x + w), 0, Art.alpha(Art.INK, 0.0)));
        g.fill(new Rectangle2D.Double(x, y, w, h));
        g.setPaint(new GradientPaint((float) x, 0, Art.alpha(c, 0.26), (float) (x + w), 0, Art.alpha(c, 0.0)));
        g.fill(new Rectangle2D.Double(x, y, w, h));
        UIKit.hairline(g, x, y, w, c, 0.55);
        UIKit.hairline(g, x, y + h - 1, w * 0.8, c, 0.3);
        g.setColor(c);
        g.fill(new Rectangle2D.Double(x, y, 3, h));
        g.setColor(Art.alpha(Color.WHITE, 0.55));
        g.setStroke(new BasicStroke(1.2f));
        double tx = x + w, len = 7;
        g.draw(new Line2D.Double(tx - len, y, tx, y));
        g.draw(new Line2D.Double(tx, y, tx, y + len));
        g.draw(new Line2D.Double(tx, y + h - len, tx, y + h));
        g.draw(new Line2D.Double(tx - len, y + h, tx, y + h));
        g.setComposite(oc);
    }

    /** One menu entry: index, label, caption, charge meter (title buttons are shot to fire them). */
    private void drawItem(Graphics2D g, Button b, int idx, double appear) {
        if (appear <= 0.01) return;
        Composite oc = g.getComposite();
        Art.alpha(g, appear);
        double h = Art.easeOutCubic(b.hover);
        double x = b.x - b.kick * 6 + (1 - appear) * -24, cy = b.y + b.h / 2;
        // colour key: a short tick in the item's accent
        g.setColor(Art.alpha(b.accent, 0.55 * (1 - h)));
        g.fill(new Rectangle2D.Double(x, cy - 7, 2, 14));
        if (b.charge > 0.01) {
            double cw = b.w * Math.min(1, b.charge);
            g.setPaint(new GradientPaint((float) x, 0, Art.alpha(b.accent, 0.10), (float) (x + cw), 0, Art.alpha(b.accent, 0.42)));
            g.fill(new Rectangle2D.Double(x, b.y, cw, b.h));
            g.setColor(Color.WHITE);
            g.fill(new Rectangle2D.Double(x + cw - 1.5, b.y, 1.5, b.h));
            Art.glow(g, x + cw, cy, 22, b.accent, 0.5);
        }
        g.setFont(Art.font(Font.BOLD, 11f, 0.2f));
        g.setColor(Art.alpha(h > 0.5 ? b.accent : Art.MUTED, 0.5 + 0.45 * h));
        Art.text(g, String.format("%02d", idx + 1), x + 18, cy + 4.5, -1);
        g.setFont(Art.font(Font.BOLD, 18.5f, (float) (0.2 + 0.06 * h)));
        g.setColor(h > 0.02 ? Art.mix(Art.alpha(Art.PAPER, 0.66), Color.WHITE, h) : Art.alpha(Art.PAPER, 0.66));
        Art.text(g, b.label, x + 50 + h * 6, cy + 7, -1);
        String cap = idx == lockOn ? "TARGET LOCKED" : b.sub;
        if (cap != null && h > 0.02) {
            boolean lock = idx == lockOn;
            g.setFont(Art.font(Font.BOLD, 10f, 0.3f));
            g.setColor(Art.alpha(lock ? Color.WHITE : b.accent, h * (lock ? 0.6 + 0.4 * Math.sin(t * 14) : 0.9)));
            Art.text(g, cap, x + b.w - 20, cy + 4, 1);
        }
        g.setComposite(oc);
    }

    private void drawButtons(Graphics2D g) { drawMenu(g, 1); }

    private void drawMenu(Graphics2D g, double a) {
        drawSelector(g, a * Art.clamp(stateT / 0.3, 0, 1));
        for (int i = 0; i < buttons.size(); i++) drawItem(g, buttons.get(i), i, a * UIKit.in(stateT, 0.05 + i * 0.05, 0.4));
    }

    private void drawTitle(Graphics2D g) {
        Composite oc = g.getComposite();
        // depth: the column of type sits on a soft ink wash over the live scene
        UIKit.hgrad(g, 0, 0, 760, Art.H, Art.INK, 0.84, Art.INK, 0);
        UIKit.vgrad(g, 0, Art.H - 150, Art.W, 150, Art.INK, 0, Art.INK, 0.8);
        UIKit.vgrad(g, 0, 0, Art.W, 90, Art.INK, 0.45, Art.INK, 0);
        // a whisper of parallax: the type floats a few pixels against the scene as the mouse moves
        double px = -(input.mouseX - Art.W / 2.0) * 0.004, py = -(input.mouseY - Art.H / 2.0) * 0.004;
        double in = UIKit.in(t, 0.1, 1.0);
        AffineTransform at = g.getTransform();
        g.translate(px, py);
        Art.alpha(g, in);
        g.setColor(Art.alpha(Art.CYAN, 0.9));
        UIKit.ruledEyebrow(g, "NEPTUNE  →  EARTH     ·     A JAVA SPACE ODYSSEY", 96, 146, Art.CYAN, 0.9);
        g.setComposite(oc);
        drawLogo(g, 92, 240);
        Art.alpha(g, UIKit.in(t, 0.9, 0.8));
        g.setFont(Art.font(Font.PLAIN, 18f, 0.02f));
        g.setColor(Art.alpha(Art.PAPER, 0.78));
        Art.text(g, "Nobody was home on Neptune. Something followed us back.", 97, 300, -1);
        g.setComposite(oc);
        g.setTransform(at);
        if (state == State.TITLE) drawMenu(g, UIKit.in(t, 0.5, 0.6));

        // footer: records left, keys right
        double fa = UIKit.in(t, 1.0, 0.8);
        Art.alpha(g, fa);
        UIKit.hairline(g, 96, Art.H - 84, 560, Art.PAPER, 0.12);
        long bc = Save.get("campaign"), be = Save.get("endless"), bw = Save.get("endlessWave");
        footStat(g, "BEST CAMPAIGN", String.format("%08d", bc), Save.get("cleared") > 0 ? "CLEARED" : null, 96, Art.H - 50);
        footStat(g, "BEST GRAND TOUR", String.format("%08d", be), bw > 0 ? "WAVE " + bw : null, 316, Art.H - 50);
        double kx = Art.W - 40;
        g.setFont(UIKit.labelFont());
        g.setColor(Art.alpha(Art.MUTED, 0.85));
        String fs = "FULLSCREEN", mu = Sfx.muted() ? "SOUND OFF" : "MUTE";
        kx -= Art.width(g, fs);
        Art.text(g, fs, kx, Art.H - 36, -1);
        kx -= 10 + keyW(g, "F11");
        UIKit.keycap(g, "F11", kx, Art.H - 32, Art.CYAN);
        g.setFont(UIKit.labelFont());
        g.setColor(Art.alpha(Art.MUTED, 0.85));
        kx -= 28 + Art.width(g, mu);
        Art.text(g, mu, kx, Art.H - 36, -1);
        kx -= 10 + keyW(g, "M");
        UIKit.keycap(g, "M", kx, Art.H - 32, Art.CYAN);
        g.setComposite(oc);

        if (state == State.TITLE) {
            double a = 0.5 + 0.5 * Math.sin(t * 2.4);
            Art.alpha(g, UIKit.in(t, 1.6, 0.8) * ((titleFired ? 0.4 : 0.55) + (titleFired ? 0.12 : 0.3) * a));
            g.setFont(Art.font(Font.BOLD, 11.5f, 0.32f));
            g.setColor(Art.PAPER);
            Art.text(g, "AIM WITH THE MOUSE   ·   CLICK TO FIRE", Art.W * 0.7, Art.H * 0.56 + 72, 0);
            g.setColor(Art.mix(Art.MUTED, Art.PAPER, 0.5));
            Art.text(g, "CLICK A BUTTON AND YOUR SHIP SHOOTS IT   ·   OR PRESS ENTER", Art.W * 0.7, Art.H * 0.56 + 94, 0);
            g.setComposite(oc);
        }
    }

    private static double keyW(Graphics2D g, String k) {
        g.setFont(Art.font(Font.BOLD, 11.5f, 0.12f));
        return Math.max(26, Art.width(g, k) + 16);
    }

    private void footStat(Graphics2D g, String label, String value, String note, double x, double y) {
        g.setFont(Art.font(Font.BOLD, 10f, 0.32f));
        g.setColor(Art.alpha(Art.MUTED, 0.8));
        Art.text(g, label, x, y - 16, -1);
        if (value.matches("0+")) {
            g.setFont(Art.font(Font.BOLD, 12f, 0.3f));
            g.setColor(Art.alpha(Art.PAPER, 0.4));
            Art.text(g, "NO RUN YET", x, y + 3, -1);
            return;
        }
        g.setFont(Art.font(Font.BOLD, 17f, 0.12f));
        // leading zeros recede, the earned digits stand out
        int lead = 0;
        while (lead < value.length() - 1 && value.charAt(lead) == '0') lead++;
        g.setColor(Art.alpha(Art.PAPER, 0.3));
        Art.text(g, value.substring(0, lead), x, y + 4, -1);
        g.setColor(Art.PAPER);
        Art.text(g, value.substring(lead), x + Art.width(g, value.substring(0, lead)), y + 4, -1);
        if (note != null) {
            double vw = Art.width(g, value);
            g.setFont(Art.font(Font.BOLD, 10f, 0.3f));
            g.setColor(Art.GREEN);
            Art.text(g, note, x + vw + 12, y + 3, -1);
        }
    }

    private static final String LOGO = "HOMEBOUND";
    private static final double LOGO_SIZE = 94, LOGO_BASE = 100;

    /** Paints the wordmark with its baseline at (0, LOGO_BASE); mask = silhouette only. Returns its advance. */
    private static double paintLogo(Graphics2D g, boolean mask) {
        Font f = Art.font(Font.BOLD, (float) LOGO_SIZE, 0.07f);
        TextLayout tl = new TextLayout(LOGO, f, g.getFontRenderContext());
        Shape shape = tl.getOutline(AffineTransform.getTranslateInstance(0, LOGO_BASE));
        Rectangle2D bb = shape.getBounds2D();
        if (mask) { g.setColor(Color.WHITE); g.fill(shape); return bb.getMaxX(); }
        Art.glow(g, bb.getCenterX(), bb.getCenterY(), bb.getWidth() * 0.62, Art.VIOLET, 0.20);
        Art.glow(g, bb.getX() + bb.getWidth() * 0.25, bb.getCenterY(), bb.getWidth() * 0.32, Art.CYAN, 0.10);
        AffineTransform at = g.getTransform();
        // chromatic split, a hair either side
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.42f));
        g.translate(-2.5, 0);
        g.setColor(Art.hex(0xff2d6a));
        g.fill(shape);
        g.setTransform(at);
        g.translate(2.5, 0);
        g.setColor(Art.hex(0x2de2ff));
        g.fill(shape);
        g.setTransform(at);
        g.setComposite(AlphaComposite.SrcOver);
        g.setPaint(new LinearGradientPaint(new Point2D.Double(bb.getX(), bb.getY()), new Point2D.Double(bb.getMaxX(), bb.getMaxY()),
                new float[]{0f, 0.45f, 1f}, new Color[]{Art.hex(0xF2FDFF), Art.hex(0xA9C8FF), Art.hex(0xC59BFF)}));
        g.fill(shape);
        Shape clip = g.getClip();
        g.clip(shape);
        // glass: a light catch on the upper half, a deeper base and fine holographic scan lines
        g.setPaint(new GradientPaint(0, (float) bb.getY(), Art.alpha(Color.WHITE, 0.42), 0, (float) bb.getCenterY(), Art.alpha(Color.WHITE, 0)));
        g.fill(bb);
        g.setPaint(new GradientPaint(0, (float) bb.getCenterY(), Art.alpha(Art.hex(0x3a2a8a), 0), 0, (float) bb.getMaxY(), Art.alpha(Art.hex(0x3a2a8a), 0.35)));
        g.fill(bb);
        g.setColor(Art.alpha(Art.INK, 0.13));
        for (double y = bb.getY(); y < bb.getMaxY(); y += 3.5) g.fill(new Rectangle2D.Double(bb.getX(), y, bb.getWidth(), 1));
        g.setClip(clip);
        return bb.getMaxX();
    }

    private double logoW;

    /** The HOMEBOUND wordmark (cached), revealed by a scan wipe, with a periodic sheen. Returns its width. */
    private double drawLogo(Graphics2D g, double x, double y) {
        UICache.Layer L = UICache.get("logo", 720, 130, 70, lg -> logoW = paintLogo(lg, false));
        UICache.Layer M = UICache.get("logo-mask", 720, 130, 4, lg -> logoW = paintLogo(lg, true));
        double w = logoW > 0 ? logoW : 640;
        double ox = x, oy = y - LOGO_BASE;
        Composite oc = g.getComposite();
        float base = oc instanceof AlphaComposite ac ? ac.getAlpha() : 1f;
        // reveal: a scan line sweeps left to right and leaves the wordmark behind it
        double rv = Art.easeInOut(Art.clamp((t - 0.15) / 1.1, 0, 1));
        double edge = -70 + (w + 140) * rv;
        if (rv >= 1) UICache.drawGpu(g, L, ox, oy);
        else if (rv > 0) {
            UICache.drawSpan(g, L, ox, oy, -70, edge);
            g.setColor(Art.alpha(Color.WHITE, 0.7 * base * (1 - rv)));
            g.fill(new Rectangle2D.Double(ox + edge - 1, oy + 8, 2, LOGO_BASE + 6));
            Art.glow(g, ox + edge, oy + LOGO_BASE * 0.6, 60, Art.CYAN, 0.5 * (1 - rv));
        }
        // sheen: a soft band of light crosses the letters every few seconds
        double cyc = ((t - 1.4) % 6.0) / 1.6;
        if (t > 1.4 && cyc < 1) {
            double sx = -80 + (w + 160) * Art.easeInOut(cyc);
            int n = 9;
            double sw = 11;
            for (int i = 0; i < n; i++) {
                double d = (i - (n - 1) / 2.0) / ((n - 1) / 2.0);
                double a = (1 - d * d) * 0.6 * base;
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) a));
                double l0 = sx + (i - n / 2.0) * sw;
                UICache.drawSpan(g, M, ox, oy, l0, l0 + sw);
            }
            g.setComposite(oc);
        }
        // underline: a hairline with a slow orbiting light
        double ua = UIKit.in(t, 1.0, 0.8);
        if (ua > 0) {
            double ly = y + 24;
            UIKit.hairline(g, x + 4, ly, w, Art.PAPER, 0.2 * ua * base);
            double p = (t * 0.07) % 1.0;
            double dx = x + 4 + w * p;
            double da = Math.sin(p * Math.PI) * ua * base;
            Art.glow(g, dx, ly + 0.5, 16, Art.CYAN, 0.7 * da);
            g.setColor(Art.alpha(Color.WHITE, 0.9 * da));
            g.fill(new Rectangle2D.Double(dx - 6, ly, 12, 1));
        }
        g.setComposite(oc);
        return w;
    }

    // ------------------------------------------------------------------ help
    /** Draws a key legend such as "SHIFT / R-CLICK" or "W A S D" as caps; returns the width used. */
    private static double keys(Graphics2D g, String legend, double x, double baseline, Color accent) {
        double cx = x;
        String[] alts = legend.split("/");
        for (int i = 0; i < alts.length; i++) {
            String alt = alts[i].trim();
            String[] caps = alt.length() > 1 && alt.matches("([A-Z0-9] )+[A-Z0-9]") ? alt.split(" ") : new String[]{alt};
            for (String c : caps) cx += UIKit.keycap(g, c, cx, baseline, accent) + 4;
            if (i < alts.length - 1) {
                g.setFont(Art.font(Font.BOLD, 11f));
                g.setColor(Art.alpha(Art.MUTED, 0.7));
                Art.text(g, "/", cx + 5, baseline - 1, 0);
                cx += 14;
            }
        }
        return cx - x;
    }

    private static final double HELP_W = 920, HELP_H = 480;

    private static void paintHelp(Graphics2D g) {
        double pw = HELP_W, ph = HELP_H;
        UIKit.glass(g, 0, 0, pw, ph, Art.CYAN, 1);
        g.setColor(Art.CYAN);
        UIKit.ruledEyebrow(g, "FLIGHT MANUAL", 44, 52, Art.CYAN, 0.9);
        g.setFont(Art.font(Font.BOLD, 30f, 0.22f));
        Art.glowText(g, "CONTROLS", 43, 92, -1, Color.WHITE, Art.CYAN, 3);
        String[][] rows = {
                {"W A S D", "Fly. The ship drifts, so steer early."},
                {"MOUSE", "Aim anywhere"},
                {"CLICK / SPACE", "Fire (hold). Click a menu button to shoot it"},
                {"SHIFT / R-CLICK", "Dash with brief invulnerability"},
                {"ESC / P", "Pause (shows your loadout)"},
                {"ENTER", "Confirm, next line. ESC twice skips a scene"},
                {"M / F11", "Mute  /  fullscreen"}};
        double ry = 146;
        for (String[] r : rows) {
            keys(g, r[0], 44, ry, Art.CYAN);
            g.setFont(Art.font(Font.PLAIN, 14.5f));
            g.setColor(Art.alpha(Art.PAPER, 0.86));
            Art.text(g, r[1], 232, ry - 2, -1);
            g.setColor(Art.alpha(UIKit.LINE, 0.08));
            g.fill(new Rectangle2D.Double(44, ry + 12, 470, 1));
            ry += 42;
        }
        double tx = 580;
        g.setColor(Art.alpha(UIKit.LINE, 0.12));
        g.fill(new Rectangle2D.Double(tx - 30, 120, 1, 310));
        g.setFont(UIKit.eyebrowFont());
        g.setColor(Art.MUTED);
        Art.text(g, "FIELD NOTES", tx, 130, -1);
        String[] tips = {
                "Gold cores raise weapon power. 5 levels, 5 colours.",
                "Green crosses repair your hull.",
                "Kill fast to grow the score multiplier.",
                "After each wave, choose 1 of 3 upgrades.",
                "Every world you pass is real. Pause or open the Astro-Log to read its data."};
        Color[] tc = {Art.GOLD, Art.GREEN, Art.PINK, Art.CYAN, Art.RED};
        double ty = 166;
        for (int i = 0; i < tips.length; i++) {
            g.setColor(tc[i]);
            g.fill(new Rectangle2D.Double(tx, ty - 10, 3, 12));
            g.setFont(Art.font(Font.PLAIN, 14f));
            g.setColor(Art.alpha(Art.PAPER, 0.86));
            for (String line : Hud.wrap(g, tips[i], 290)) { Art.text(g, line, tx + 16, ty, -1); ty += 20; }
            ty += 16;
        }
    }

    private void drawHelp(Graphics2D g) {
        double in = UIKit.in(stateT, 0, 0.35);
        UIKit.dim(g, Art.INK, 0.8 * in);
        double px = (Art.W - HELP_W) / 2, py = (Art.H - HELP_H) / 2;
        Composite oc = g.getComposite();
        AffineTransform at = g.getTransform();
        Art.alpha(g, in);
        double s = 0.96 + 0.04 * in;
        g.translate(Art.W / 2.0, Art.H / 2.0 + (1 - in) * 14);
        g.scale(s, s);
        g.translate(-Art.W / 2.0, -Art.H / 2.0);
        UICache.blitGpu(g, "help", px, py, HELP_W, HELP_H, 6, Game::paintHelp);
        g.setTransform(at);
        Art.alpha(g, in * (0.5 + 0.3 * Math.sin(t * 3)));
        g.setFont(UIKit.labelFont());
        g.setColor(Art.PAPER);
        Art.text(g, "CLICK OR PRESS ESC TO RETURN", Art.W / 2.0, py + HELP_H - 26, 0);
        g.setComposite(oc);
    }

    // ------------------------------------------------------------------ leg intro
    private void drawIntro(Graphics2D g) {
        Levels.Level L = world.level;
        double a = Math.min(1, stateT / 0.3) * (stateT > 2.4 ? Math.max(0, 1 - (stateT - 2.4) / 0.5) : 1);
        Composite oc = g.getComposite();
        if (UIFx.enabled) {
            UIFx.vgrad(UIFx.UNDER, 0, Art.H * 0.2, Art.W, Art.H * 0.19, Art.INK, 0, Art.INK, 0.6 * a);
            UIFx.vgrad(UIFx.UNDER, 0, Art.H * 0.39, Art.W, Art.H * 0.19, Art.INK, 0.6 * a, Art.INK, 0);
        }
        Art.alpha(g, a);
        Color acc = world.bg.palette().accent;
        double lw = Art.W * 0.62 * Art.easeOutCubic(stateT / 0.8);
        UIKit.hairline2(g, Art.W / 2.0 - lw / 2, Art.H * 0.25, lw, acc, 0.9);
        UIKit.hairline2(g, Art.W / 2.0 - lw / 2, Art.H * 0.535, lw, acc, 0.9);
        g.setFont(Art.font(Font.BOLD, 12.5f, 0.8f));
        g.setColor(acc);
        Art.text(g, endless ? "GRAND TOUR  ·  ENDLESS" : L.code, Art.W / 2.0, Art.H * 0.31, 0);
        int chars = (int) Math.min(L.name.length(), stateT * 22);
        g.setFont(Art.font(Font.BOLD, 62f, 0.12f));
        String shown = L.name.substring(0, chars);
        Art.glowText(g, shown, Art.W / 2.0 - Art.width(g, L.name) / 2, Art.H * 0.425, -1, Color.WHITE, acc, 5);
        if (chars < L.name.length() && ((int) (t * 10)) % 2 == 0) {
            g.setColor(acc);
            g.fill(new Rectangle2D.Double(Art.W / 2.0 - Art.width(g, L.name) / 2 + Art.width(g, shown) + 4, Art.H * 0.425 - 44, 3, 46));
        }
        g.setFont(Art.font(Font.PLAIN, 17f, 0.06f));
        g.setColor(Art.alpha(Art.PAPER, 0.85 * Math.min(1, Math.max(0, (stateT - 0.6) / 0.4))));
        Art.text(g, L.tagline, Art.W / 2.0, Art.H * 0.50, 0);
        if (levelIndex == 0 || endless) {
            Art.alpha(g, a * UIKit.in(stateT, 0.9, 0.5));
            double kx = Art.W / 2.0 - 300, ky = Art.H * 0.84;
            String[][] k = {{"W A S D", "FLY"}, {"MOUSE", "AIM"}, {"CLICK", "FIRE"}, {"SHIFT", "DASH"}};
            for (String[] e : k) {
                kx += keys(g, e[0], kx, ky, acc) + 6;
                g.setFont(UIKit.labelFont());
                g.setColor(Art.alpha(Art.PAPER, 0.75));
                Art.text(g, e[1], kx, ky - 4, -1);
                kx += Art.width(g, e[1]) + 30;
            }
        }
        g.setComposite(oc);
    }

    // ------------------------------------------------------------------ pause
    private void drawPause(Graphics2D g) {
        double in = UIKit.in(stateT, 0, 0.3);
        UIKit.dim(g, Art.INK, 0.5 * in);
        UIKit.hgrad(g, 0, 0, 520, Art.H, Art.INK, 0.55 * in, Art.INK, 0);
        UIKit.hgrad(g, 640, 0, 640, Art.H, Art.INK, 0, Art.INK, 0.5 * in);
        Composite oc = g.getComposite();
        double x0 = PAUSE_X - 150;
        Art.alpha(g, in);
        g.setColor(Art.CYAN);
        UIKit.ruledEyebrow(g, endless ? "GRAND TOUR  ·  WAVE " + (world.wave + 1) : world.level.code + "  ·  " + world.level.name,
                x0, 210, Art.CYAN, 0.9);
        g.setFont(Art.font(Font.BOLD, 54f, 0.16f));
        Art.glowText(g, "PAUSED", x0 - 3, 268 + (1 - in) * 10, -1, Color.WHITE, Art.CYAN, 4);
        g.setComposite(oc);
        drawButtons(g);
        drawLoadout(g, x0, 500, UIKit.in(stateT, 0.15, 0.4));
        Art.alpha(g, UIKit.in(stateT, 0.25, 0.4));
        double kx = x0, ky = 676;
        String[][] k = {{"W A S D", "FLY"}, {"CLICK", "FIRE"}, {"SHIFT", "DASH"}, {"M", "MUTE"}};
        for (String[] e : k) {
            kx += keys(g, e[0], kx, ky, Art.CYAN) + 6;
            g.setFont(UIKit.labelFont());
            g.setColor(Art.alpha(Art.MUTED, 0.9));
            Art.text(g, e[1], kx, ky - 4, -1);
            kx += Art.width(g, e[1]) + 22;
        }
        g.setComposite(oc);
        Bodies.Body b = world.bg.body();
        double ca = UIKit.in(stateT, 0.05, 0.4);
        if (b != null) Hud.drawCard(g, b, 28 - (1 - ca) * 30, 692, ca, t, 3, true, 99, true);
    }

    /** Pause-screen legend of everything the ship carries. */
    private void drawLoadout(Graphics2D g, double x, double y, double a) {
        if (a <= 0.01) return;
        Composite oc = g.getComposite();
        Art.alpha(g, a);
        Ship s = world.ship;
        g.setFont(UIKit.eyebrowFont());
        g.setColor(Art.MUTED);
        Art.text(g, "LOADOUT", x, y, -1);
        UIKit.hairline(g, x, y + 10, 420, Art.PAPER, 0.15);
        g.setFont(Art.font(Font.BOLD, 14f, 0.12f));
        g.setColor(s.weapon.color());
        Art.text(g, s.weapon.name(), x, y + 36, -1);
        double cx = x + Art.width(g, s.weapon.name()) + 16;
        for (int i = 0; i < Weapon.MAX_POWER; i++) {
            g.setColor(i < s.weapon.power ? Weapon.COLORS[i] : Art.alpha(Color.WHITE, 0.12));
            g.fill(new Rectangle2D.Double(cx + i * 20, y + 28, 15, 5));
        }
        g.setFont(UIKit.labelFont());
        g.setColor(Art.alpha(Art.MUTED, 0.9));
        Art.text(g, "POWER " + s.weapon.power + "/" + Weapon.MAX_POWER, cx + Weapon.MAX_POWER * 20 + 8, y + 34, -1);
        List<Upgrade> owned = new ArrayList<>();
        for (Upgrade u : Upgrade.values()) if (u != Upgrade.POWER && s.level(u) > 0) owned.add(u);
        if (owned.isEmpty()) {
            g.setFont(Art.font(Font.PLAIN, 13.5f));
            g.setColor(Art.alpha(Art.PAPER, 0.5));
            Art.text(g, "No upgrades yet. Clear a wave to choose one.", x, y + 68, -1);
        }
        for (int i = 0; i < owned.size(); i++) {
            int row = i / 3, col = i % 3;
            double ix = x + col * 150, iy = y + 66 + row * 32;
            Upgrade u = owned.get(i);
            u.drawIcon(g, ix + 9, iy - 4, 10, t);
            g.setFont(Art.font(Font.BOLD, 12.5f, 0.06f));
            g.setColor(Art.PAPER);
            String label = u.title + (s.level(u) > 1 ? "  " + s.level(u) : "");
            Art.text(g, label, ix + 26, iy + 1, -1);
        }
        g.setComposite(oc);
    }

    private List<String> wrap(Graphics2D g, String s, double width) { return Hud.wrap(g, s, width); }

    // ------------------------------------------------------------------ upgrade cards
    private void drawCards(Graphics2D g) {
        double head = Art.easeOutCubic(Math.min(1, stateT / 0.4));
        double leave = cardChosen >= 0 ? Art.clamp((chosenT - 0.2) / 0.35, 0, 1) : 0;
        double vis = head * (1 - leave);
        UIKit.dim(g, Art.INK, 0.66 * vis);
        Composite oc = g.getComposite();
        Art.alpha(g, vis);
        g.setFont(UIKit.eyebrowFont());
        g.setColor(Art.CYAN);
        String context = world.isLastWave() ? "LEG COMPLETE" : "WAVE " + (world.wave + 1) + " CLEARED";
        Art.text(g, context, Art.W / 2.0, 118, 0);
        g.setFont(Art.font(Font.BOLD, 38f, (float) (0.26 - 0.1 * head)));
        Art.glowText(g, "CHOOSE AN UPGRADE", Art.W / 2.0, 166 - (1 - head) * 8, 0, Color.WHITE, Art.VIOLET, 4);
        g.setComposite(oc);
        for (int i = 0; i < offer.size(); i++) drawCard(g, i);
        Art.alpha(g, vis * UIKit.in(stateT, 0.5, 0.4));
        double kx = Art.W / 2.0 - 190, ky = 612;
        kx += keys(g, "CLICK", kx, ky, Art.VIOLET) + 8;
        kx += keys(g, "1", kx, ky, Art.VIOLET) + 2;
        kx += keys(g, "2", kx, ky, Art.VIOLET) + 2;
        kx += keys(g, "3", kx, ky, Art.VIOLET) + 8;
        g.setFont(UIKit.labelFont());
        g.setColor(Art.alpha(Art.MUTED, 0.9));
        Art.text(g, "OR", kx + 4, ky - 4, -1);
        kx += 30;
        kx += keys(g, "A / D", kx, ky, Art.VIOLET) + 6;
        g.setFont(UIKit.labelFont());
        g.setColor(Art.alpha(Art.MUTED, 0.9));
        Art.text(g, "+", kx + 2, ky - 4, -1);
        kx += 16;
        keys(g, "ENTER", kx, ky, Art.VIOLET);
        g.setComposite(oc);
    }

    private record CardFace(Upgrade u, int cur, int max, int idx) { }

    private static final double CARD_ICON_Y = 116;

    private void paintCardFace(Graphics2D g, CardFace f, double w, double h) {
        Upgrade u = f.u;
        Color acc = u.color();
        RoundRectangle2D card = new RoundRectangle2D.Double(0, 0, w, h, 14, 14);
        g.setPaint(new GradientPaint(0, 0, Art.alpha(Art.hex(0x131B3F), 0.96), 0, (float) h, Art.alpha(Art.hex(0x060815), 0.96)));
        g.fill(card);
        g.setPaint(new GradientPaint(0, 0, Art.alpha(acc, 0.14), 0, 190, Art.alpha(acc, 0)));
        g.fill(card);
        g.setPaint(new GradientPaint(0, 0, Art.alpha(Color.WHITE, 0), (float) (w / 2), 0, Art.alpha(Color.WHITE, 0.22), true));
        g.fill(new Rectangle2D.Double(14, 0, w - 28, 1));
        g.setColor(Art.alpha(acc, 0.32));
        g.setStroke(new BasicStroke(1.1f));
        g.draw(card);
        // category tag and hotkey
        g.setFont(Art.font(Font.BOLD, 9.5f, 0.34f));
        String cat = Upgrade.CATEGORY[u.cat];
        double tw = Art.width(g, cat) + 18;
        g.setColor(Art.alpha(acc, 0.16));
        g.fill(new RoundRectangle2D.Double(20, 20, tw, 20, 4, 4));
        g.setColor(acc);
        Art.text(g, cat, 29, 34, -1);
        UIKit.keycap(g, String.valueOf(f.idx + 1), w - 46, 37, acc);
        // icon well
        double cx = w / 2, icy = CARD_ICON_Y;
        g.setPaint(new RadialGradientPaint(new Point2D.Double(cx, icy), 50, new float[]{0f, 1f},
                new Color[]{Art.alpha(acc, 0.20), Art.alpha(acc, 0.02)}));
        g.fill(new Ellipse2D.Double(cx - 48, icy - 48, 96, 96));
        g.setColor(Art.alpha(acc, 0.35));
        g.setStroke(new BasicStroke(1.1f));
        g.draw(new Ellipse2D.Double(cx - 48, icy - 48, 96, 96));
        g.setColor(Art.alpha(acc, 0.18));
        for (int k = 0; k < 24; k++) {
            double a = k * Math.PI / 12;
            g.draw(new Line2D.Double(cx + Math.cos(a) * 58, icy + Math.sin(a) * 58, cx + Math.cos(a) * 62, icy + Math.sin(a) * 62));
        }
        // title and description
        g.setFont(Art.font(Font.BOLD, 22f, 0.04f));
        g.setColor(Color.WHITE);
        Art.text(g, u.title, cx, 210, 0);
        g.setFont(Art.font(Font.PLAIN, 14f));
        g.setColor(Art.alpha(Art.PAPER, 0.8));
        double ly = 240;
        for (String line : Hud.wrap(g, u.desc, w - 48)) { Art.text(g, line, cx, ly, 0); ly += 20; }
        // level track (the next pip pulses in the live layer)
        UIKit.hairline2(g, 24, h - 62, w - 48, acc, 0.3);
        double pw = 22, gap = 6, px0 = cx - (f.max * pw + (f.max - 1) * gap) / 2, py = h - 42;
        for (int k = 0; k < f.max; k++) {
            if (k == f.cur) continue;
            double px = px0 + k * (pw + gap);
            Color pc = u == Upgrade.POWER ? Weapon.COLORS[k] : acc;
            g.setColor(k < f.cur ? pc : Art.alpha(Color.WHITE, 0.12));
            g.fill(new RoundRectangle2D.Double(px, py, pw, 5, 3, 3));
        }
        g.setFont(Art.font(Font.BOLD, 10f, 0.3f));
        g.setColor(Art.MUTED);
        Art.text(g, f.cur == 0 ? "NEW" : "LV " + f.cur + "  →  " + (f.cur + 1), cx, py + 24, 0);
    }

    private void drawCard(Graphics2D g, int i) {
        Upgrade u = offer.get(i);
        Rectangle2D r = cardRect(i);
        double appear = (stateT - 0.08 - i * 0.08) / 0.5;
        if (appear <= 0) return;
        double e = Art.easeOutBack(appear);
        double hov = Art.easeOutCubic(cardHover[i]);
        double alpha = Art.clamp(appear * 1.6, 0, 1);
        double scale = 1, dropY = 0;
        if (cardChosen >= 0) {
            double c = Art.clamp(chosenT / 0.45, 0, 1);
            if (i == cardChosen) { scale = 1 + 0.06 * Math.sin(Math.min(1, c * 1.6) * Math.PI); dropY = -Art.easeInOut(c) * 26; alpha *= 1 - Art.clamp((chosenT - 0.25) / 0.3, 0, 1); }
            else { alpha *= 1 - c; dropY = c * 50; }
        }
        Color acc = u.color();
        int cur = u == Upgrade.POWER ? world.ship.weapon.power : world.ship.level(u);
        int max = u == Upgrade.POWER ? Weapon.MAX_POWER : u.max;
        double cx = r.getCenterX(), cy = r.getCenterY();
        double oy = (1 - e) * 80 - hov * 14 + dropY;
        if (hov > 0.02 && UIFx.enabled) UIFx.glow(cx, cy + oy, 260, acc, 0.16 * hov * alpha);
        AffineTransform at = g.getTransform();
        Composite oc = g.getComposite();
        g.translate(cx, cy + oy);
        g.scale(scale, scale);
        g.translate(-cx, -cy);
        Art.alpha(g, alpha);
        CardFace face = new CardFace(u, cur, max, i);
        UICache.blitGpu(g, face, r.getX(), r.getY(), r.getWidth(), r.getHeight(), 4, cg -> paintCardFace(cg, face, r.getWidth(), r.getHeight()));
        double icy = r.getY() + CARD_ICON_Y;
        g.setColor(Art.alpha(acc, 0.6));
        g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        double spin = t * 0.7 + i * 2;
        g.draw(new Arc2D.Double(cx - 54, icy - 54, 108, 108, Math.toDegrees(spin), 64, Arc2D.OPEN));
        g.draw(new Arc2D.Double(cx - 54, icy - 54, 108, 108, Math.toDegrees(spin) + 180, 28, Arc2D.OPEN));
        u.drawIcon(g, cx, icy, 32, t);
        if (cur < max) {
            double pw = 22, gap = 6, px0 = cx - (max * pw + (max - 1) * gap) / 2, py = r.getMaxY() - 42;
            Color pc = u == Upgrade.POWER ? Weapon.COLORS[cur] : acc;
            g.setColor(Art.alpha(pc, 0.45 + 0.45 * Math.sin(t * 6)));
            g.fill(new RoundRectangle2D.Double(px0 + cur * (pw + gap), py, pw, 5, 3, 3));
        }
        if (hov > 0.02) { // the selection is white, never the category colour
            Art.alpha(g, alpha * hov);
            g.setColor(Art.alpha(Color.WHITE, 0.35));
            g.setStroke(new BasicStroke(1.2f));
            g.draw(new RoundRectangle2D.Double(r.getX() - 6, r.getY() - 6, r.getWidth() + 12, r.getHeight() + 12, 18, 18));
            UIKit.brackets(g, r.getX() - 6, r.getY() - 6, r.getWidth() + 12, r.getHeight() + 12, 18, Color.WHITE, 2.2f);
            Path2D tri = new Path2D.Double();
            tri.moveTo(cx - 8, r.getY() - 22); tri.lineTo(cx + 8, r.getY() - 22); tri.lineTo(cx, r.getY() - 13); tri.closePath();
            g.setColor(Color.WHITE);
            g.fill(tri);
        }
        g.setTransform(at);
        g.setComposite(oc);
    }

    // ------------------------------------------------------------------ results
    private static String clock(double s) { return String.format("%d:%02d", (int) s / 60, (int) s % 60); }

    /** A centred row of stat blocks (label over value), counting in with a stagger. */
    private void statBlocks(Graphics2D g, String[] labels, String[] values, double cy, double t0, Color accent) {
        int n = labels.length;
        double bw = 170, x0 = Art.W / 2.0 - n * bw / 2;
        Composite oc = g.getComposite();
        float base = oc instanceof AlphaComposite ac ? ac.getAlpha() : 1f;
        for (int i = 0; i < n; i++) {
            double a = UIKit.in(stateT, t0 + i * 0.08, 0.45);
            if (a <= 0.01) continue;
            double x = x0 + i * bw;
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) (a * base)));
            if (i > 0) {
                g.setColor(Art.alpha(UIKit.LINE, 0.16));
                g.fill(new Rectangle2D.Double(x, cy - 30, 1, 46));
            }
            g.setFont(Art.font(Font.BOLD, 10f, 0.32f));
            g.setColor(Art.alpha(Art.MUTED, 0.9));
            Art.text(g, labels[i], x + bw / 2, cy - 14, 0);
            g.setFont(Art.font(Font.BOLD, 24f, 0.04f));
            g.setColor(Color.WHITE);
            Art.text(g, values[i], x + bw / 2, cy + 14 + (1 - a) * 8, 0);
        }
        g.setComposite(oc);
    }

    /** Big tabular score with receding leading zeros. */
    private void bigScore(Graphics2D g, long score, double cy, double size, Color glow) {
        String digits = String.format("%08d", score);
        int lead = 0;
        while (lead < digits.length() - 1 && digits.charAt(lead) == '0') lead++;
        g.setFont(Art.font(Font.BOLD, (float) size, 0.06f));
        double total = Art.width(g, digits), x = Art.W / 2.0 - total / 2;
        g.setColor(Art.alpha(Color.WHITE, 0.16));
        Art.text(g, digits.substring(0, lead), x, cy, -1);
        Art.glowText(g, digits.substring(lead), x + total, cy, 1, Color.WHITE, glow, 3);
    }

    private void drawLevelClear(Graphics2D g) {
        double in = UIKit.in(stateT, 0, 0.45);
        UIKit.dim(g, Art.INK, 0.6 * in);
        UIFx.radial(UIFx.UNDER, Art.W / 2.0, 330, 520, 260, Art.INK, 0.35 * in);
        Composite oc = g.getComposite();
        Art.alpha(g, in);
        g.setFont(UIKit.eyebrowFont());
        g.setColor(Art.CYAN);
        Art.text(g, world.level.code + "   ·   " + world.level.name, Art.W / 2.0, 168, 0);
        g.setFont(Art.font(Font.BOLD, 52f, (float) (0.3 - 0.16 * in)));
        Art.glowText(g, "LEG COMPLETE", Art.W / 2.0, 226, 0, Color.WHITE, Art.CYAN, 5);
        double lw = 520 * UIKit.in(stateT, 0.15, 0.6);
        UIKit.hairline2(g, Art.W / 2.0 - lw / 2, 254, lw, Art.CYAN, 0.7);
        g.setComposite(oc);
        World.Stats st = world.stats;
        double c = Art.clamp((stateT - 0.3) / 1.0, 0, 1);
        c = Art.easeOutCubic(c);
        statBlocks(g, new String[]{"ASTEROIDS", "HOSTILES", "BEST CHAIN", "TIME", "HULL REPAIRED"},
                new String[]{"" + (int) (st.rocks * c), "" + (int) (st.enemies * c), "" + (int) (st.maxCombo * c), clock(st.time * c),
                        healed >= 1 ? "+" + (int) Math.round(healed) : "FULL"}, 330, 0.25, Art.CYAN);
        Art.alpha(g, UIKit.in(stateT, 0.6, 0.5));
        g.setFont(UIKit.labelFont());
        g.setColor(Art.alpha(Art.MUTED, 0.9));
        Art.text(g, "SCORE", Art.W / 2.0, 420, 0);
        bigScore(g, (long) world.displayScore, 466, 40, Art.CYAN);
        g.setComposite(oc);
        drawMenu(g, UIKit.in(stateT, 0.8, 0.4));
    }

    private void drawGameOver(Graphics2D g) {
        double in = UIKit.in(stateT, 0, 0.6);
        UIKit.dim(g, Art.hex(0x14020a), 0.62 * in);
        if (UIFx.enabled) UIFx.vignette(Art.RED, 0.45 * in);
        Composite oc = g.getComposite();
        Art.alpha(g, in);
        g.setFont(UIKit.eyebrowFont());
        g.setColor(Art.RED);
        Art.text(g, world.level.code + "   ·   " + (endless ? "REACHED WAVE " + (world.wave + 1) : world.level.name), Art.W / 2.0, 186, 0);
        g.setFont(Art.font(Font.BOLD, 70f, (float) (0.42 - 0.26 * in)));
        Art.glowText(g, "HULL BREACHED", Art.W / 2.0, 266, 0, Color.WHITE, Art.RED, 7);
        double lw = 560 * UIKit.in(stateT, 0.2, 0.6);
        UIKit.hairline2(g, Art.W / 2.0 - lw / 2, 296, lw, Art.RED, 0.7);
        Art.alpha(g, UIKit.in(stateT, 0.3, 0.5));
        g.setFont(UIKit.labelFont());
        g.setColor(Art.alpha(Art.MUTED, 0.9));
        Art.text(g, "FINAL SCORE", Art.W / 2.0, 340, 0);
        bigScore(g, finalScore, 390, 46, Art.CYAN);
        if (newRecord) {
            g.setFont(Art.font(Font.BOLD, 13f, 0.5f));
            Art.glowText(g, "NEW RECORD", Art.W / 2.0, 422, 0, ((int) (t * 6)) % 2 == 0 ? Art.GOLD : Color.WHITE, Art.GOLD, 3);
        }
        g.setComposite(oc);
        World.Stats st = world.stats;
        Art.alpha(g, in);
        statBlocks(g, new String[]{"ROCKS", "HOSTILES", "BEST CHAIN", "TIME"},
                new String[]{"" + st.rocks, "" + st.enemies, "" + st.maxCombo, clock(st.time)}, newRecord ? 478 : 470, 0.45, Art.RED);
        Art.alpha(g, UIKit.in(stateT, 0.7, 0.5));
        g.setFont(Art.font(Font.PLAIN, 14.5f));
        g.setColor(Art.alpha(Art.PAPER, 0.7));
        String tip = endless ? "Each wave is tougher. Shields and drones buy you time."
                : "Retry keeps the upgrades and hull you had when this leg began.";
        Art.text(g, tip, Art.W / 2.0, 534, 0);
        g.setComposite(oc);
        drawMenu(g, UIKit.in(stateT, 0.8, 0.4));
    }

    private void drawVictory(Graphics2D g) {
        double in = UIKit.in(stateT, 0, 0.8);
        UIKit.dim(g, Art.INK, 0.42 * in);
        UIFx.radial(UIFx.UNDER, Art.W / 2.0, 300, 560, 240, Art.INK, 0.4 * in);
        Composite oc = g.getComposite();
        Art.alpha(g, in);
        g.setFont(UIKit.eyebrowFont());
        g.setColor(Art.GOLD);
        Art.text(g, "MISSION COMPLETE   ·   WELCOME HOME", Art.W / 2.0, 132, 0);
        // the title's wordmark returns, now home
        UICache.Layer L = UICache.get("logo", 720, 130, 70, lg -> logoW = paintLogo(lg, false));
        double lw = logoW > 0 ? logoW : 640;
        double rv = Art.easeInOut(Art.clamp((stateT - 0.2) / 1.0, 0, 1));
        UICache.drawSpan(g, L, Art.W / 2.0 - lw / 2, 236 - LOGO_BASE, -70, -70 + (lw + 140) * rv);
        double hw = 600 * UIKit.in(stateT, 0.6, 0.7);
        UIKit.hairline2(g, Art.W / 2.0 - hw / 2, 264, hw, Art.GOLD, 0.8);
        g.setComposite(oc);
        Art.alpha(g, in);
        statBlocks(g, new String[]{"ASTEROIDS", "HOSTILES", "BEST CHAIN", "TOTAL TIME"},
                new String[]{"" + totalRocks, "" + totalEnemies, "" + totalMaxCombo, clock(totalTime)}, 334, 0.7, Art.GOLD);
        Art.alpha(g, UIKit.in(stateT, 1.0, 0.5));
        g.setFont(UIKit.labelFont());
        g.setColor(Art.alpha(Art.MUTED, 0.9));
        Art.text(g, "FINAL SCORE", Art.W / 2.0, 420, 0);
        bigScore(g, finalScore, 472, 46, Art.GOLD);
        if (newRecord) {
            g.setFont(Art.font(Font.BOLD, 13f, 0.5f));
            Art.glowText(g, "NEW RECORD", Art.W / 2.0, 506, 0, Art.GOLD, Art.GOLD, 3);
        }
        g.setComposite(oc);
        drawMenu(g, UIKit.in(stateT, 1.2, 0.5));
    }

    // ------------------------------------------------------------------ story rendering
    private void drawPortrait(Graphics2D g, String who, double cx, double cy, double r) {
        Color c = Story.color(who);
        Art.glow(g, cx, cy, r * 1.6, c, 0.25);
        g.setColor(Art.hex(0x0b1030));
        g.fill(new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2));
        if (who.equals(Story.HOUSTON)) {
            // mission-control dish with radio waves
            g.setColor(Art.alpha(c, 0.9));
            g.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(new Arc2D.Double(cx - r * 0.55, cy - r * 0.25, r * 1.1, r * 0.9, 200, 140, Arc2D.OPEN));
            g.draw(new Line2D.Double(cx, cy + r * 0.2, cx, cy + r * 0.6));
            g.draw(new Line2D.Double(cx - r * 0.3, cy + r * 0.6, cx + r * 0.3, cy + r * 0.6));
            for (int i = 1; i <= 3; i++) {
                double rr = r * 0.18 * i + (t * 18) % (r * 0.18);
                g.setColor(Art.alpha(c, 0.7 - i * 0.18));
                g.draw(new Arc2D.Double(cx + r * 0.1 - rr, cy - r * 0.35 - rr, rr * 2, rr * 2, 20, 80, Arc2D.OPEN));
            }
        } else {
            // astronaut helmet: shell, gold-tinted visor with a sky reflection, suit collar
            g.setColor(Art.hex(0xdfe6f2));
            g.fill(new Ellipse2D.Double(cx - r * 0.78, cy - r * 0.82, r * 1.56, r * 1.6));
            g.setColor(Art.hex(0x9aa6bd));
            g.fill(new RoundRectangle2D.Double(cx - r * 0.85, cy + r * 0.5, r * 1.7, r * 0.6, 20, 20));
            Shape visor = new Ellipse2D.Double(cx - r * 0.58, cy - r * 0.55, r * 1.16, r * 0.98);
            Color v1 = who.equals(Story.LENA) ? Art.hex(0x1b6f8f) : Art.hex(0x8f5f12);
            g.setPaint(new GradientPaint((float) cx, (float) (cy - r * 0.55), Art.mix(v1, Color.WHITE, 0.25), (float) cx, (float) (cy + r * 0.45), Art.hex(0x05060c)));
            g.fill(visor);
            Shape clip = g.getClip();
            g.clip(visor);
            g.setColor(Art.alpha(Color.WHITE, 0.55));
            g.fill(new Ellipse2D.Double(cx - r * 0.42, cy - r * 0.45, r * 0.42, r * 0.22));
            g.setColor(Art.alpha(c, 0.35));
            g.fill(new Ellipse2D.Double(cx - r * 0.1, cy - r * 0.05, r * 0.9, r * 0.5));
            g.setClip(clip);
            g.setColor(c);
            g.fill(new Rectangle2D.Double(cx - r * 0.5, cy + r * 0.66, r * 0.28, r * 0.12));
        }
        g.setColor(Art.alpha(c, 0.8));
        g.setStroke(new BasicStroke(2f));
        g.draw(new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2));
    }

    private void drawStory(Graphics2D g) {
        if (storyLines == null || storyIdx >= storyLines.length) return;
        Story.Line ln = storyLines[storyIdx];
        boolean log = ln.speaker.equals(Story.LOG);
        double in = Art.easeOutCubic(Math.min(1, stateT / 0.35));
        // letterbox bars: cinematic framing
        if (UIFx.enabled) {
            UIFx.fill(UIFx.UNDER, 0, 0, Art.W, 54 * in, Art.INK, 1);
            UIFx.fill(UIFx.UNDER, 0, Art.H - 54 * in, Art.W, 54 * in, Art.INK, 1);
        } else {
            g.setColor(Art.INK);
            g.fill(new Rectangle2D.Double(0, 0, Art.W, 54 * in));
            g.fill(new Rectangle2D.Double(0, Art.H - 54 * in, Art.W, 54 * in));
        }
        Composite oc = g.getComposite();
        String shown = ln.text.substring(0, (int) storyChars);
        double la = Art.clamp(storyLineT / 0.25, 0, 1); // each new line eases in
        if (log) {
            // a soft band behind the log text: the cutscene behind it stays visible
            UIKit.dim(g, Art.INK, 0.16 * in);
            UIKit.vgrad(g, 0, 190, Art.W, 84, Art.INK, 0, Art.INK, 0.62 * in);
            UIKit.vgrad(g, 0, 274, Art.W, 112, Art.INK, 0.62 * in, Art.INK, 0.62 * in);
            UIKit.vgrad(g, 0, 386, Art.W, 84, Art.INK, 0.62 * in, Art.INK, 0);
            Art.alpha(g, in);
            g.setFont(UIKit.eyebrowFont());
            g.setColor(Art.CYAN);
            Art.text(g, Story.fullName(ln.speaker), Art.W / 2.0, 250, 0);
            UIKit.hairline2(g, Art.W / 2.0 - 110, 264, 220, Art.CYAN, 0.6);
            g.setFont(Art.font(Font.PLAIN, 26f, 0.01f));
            g.setColor(Color.WHITE);
            List<String> lines = Hud.wrap(g, ln.text, 860);
            double y = 312 + (1 - la) * 6;
            int left = shown.length();
            for (String l : lines) {
                String part = l.substring(0, Math.max(0, Math.min(l.length(), left)));
                left -= l.length() + 1;
                Art.text(g, part, Art.W / 2.0 - Art.width(g, l) / 2, y, -1);
                y += 38;
            }
            g.setComposite(oc);
        } else {
            double px = 150, pw = 980, ph = 150, py = Art.H - 54 - ph - 20 + (1 - in) * 30;
            Color c = Story.color(ln.speaker);
            Art.alpha(g, in);
            UICache.blitGpu(g, "comms" + c.getRGB(), px, py, pw, ph, 4, cg -> {
                UIKit.glass(cg, 0, 0, pw, ph, c, 1);
                cg.setColor(c);
                cg.fill(new Rectangle2D.Double(0, 22, 2, ph - 44));
                cg.setColor(Art.alpha(UIKit.LINE, 0.12));
                cg.fill(new Rectangle2D.Double(160, 22, 1, ph - 44));
            });
            drawPortrait(g, ln.speaker, px + 82, py + ph / 2, 50);
            g.setFont(Art.font(Font.BOLD, 11.5f, 0.38f));
            g.setColor(c);
            Art.text(g, Story.fullName(ln.speaker), px + 186, py + 38, -1);
            // a live "transmitting" meter beside the name while the line types out
            double nw = Art.width(g, Story.fullName(ln.speaker));
            boolean typing = storyChars < ln.text.length();
            for (int i = 0; i < 5; i++) {
                double hgt = typing ? 3 + 7 * Math.abs(Math.sin(t * 9 + i * 1.3)) : 2;
                g.setColor(Art.alpha(c, typing ? 0.85 : 0.35));
                g.fill(new Rectangle2D.Double(px + 186 + nw + 14 + i * 4, py + 34 - hgt, 2, hgt));
            }
            Art.alpha(g, in * (0.4 + 0.6 * la));
            g.setFont(Art.font(Font.PLAIN, 20f, 0.01f));
            g.setColor(Color.WHITE);
            List<String> lines = Hud.wrap(g, ln.text, pw - 230);
            double y = py + 74 + (1 - la) * 4;
            int left = shown.length();
            for (String l : lines) {
                String part = l.substring(0, Math.max(0, Math.min(l.length(), left)));
                left -= l.length() + 1;
                Art.text(g, part, px + 186, y, -1);
                y += 28;
            }
            g.setComposite(oc);
        }
        // continue prompt
        if (storyChars >= ln.text.length()) {
            double a = 0.55 + 0.4 * Math.sin(t * 5);
            Art.alpha(g, a);
            g.setFont(Art.font(Font.BOLD, 11f, 0.3f));
            g.setColor(Art.PAPER);
            Art.text(g, "CLICK / ENTER   ·   ESC ×2 SKIPS SCENE", Art.W - 160, Art.H - 22, 1);
            Path2D tri = new Path2D.Double();
            double tx = Art.W - 146 + Math.sin(t * 6) * 2, ty = Art.H - 26;
            tri.moveTo(tx, ty - 5); tri.lineTo(tx + 8, ty); tri.lineTo(tx, ty + 5); tri.closePath();
            g.fill(tri);
            g.setComposite(oc);
        }
        // progress through the scene: a row of ticks
        int n = storyLines.length;
        for (int i = 0; i < n; i++) {
            g.setColor(i < storyIdx ? Art.alpha(Art.PAPER, 0.6) : i == storyIdx ? Art.CYAN : Art.alpha(Art.PAPER, 0.16));
            g.fill(new Rectangle2D.Double(40 + i * 12, Art.H - 28, 8, 2));
        }
        g.setFont(Art.font(Font.BOLD, 10.5f, 0.3f));
        g.setColor(Art.alpha(Art.MUTED, 0.8));
        Art.text(g, (storyIdx + 1) + " / " + n, 40 + n * 12 + 10, Art.H - 23, -1);
        if (skipArm > 0) {
            g.setFont(Art.font(Font.BOLD, 12.5f, 0.3f));
            g.setColor(Art.GOLD);
            Art.text(g, "PRESS ESC AGAIN TO SKIP THIS SCENE", Art.W / 2.0, Art.H - 22, 0);
        }
    }

    /** Ringed planets get a smaller globe so their rings fit the same footprint. */
    static int iconRadius(String id, int r) {
        return switch (id) {
            case "saturn", "uranus" -> (int) Math.round(r * (r >= 90 ? 0.6 : r >= 28 ? 0.5 : 0.6));
            case "neptune" -> (int) Math.round(r * 0.7);
            default -> r;
        };
    }

    // ------------------------------------------------------------------ astro-log rendering
    /** UI-only state of the gallery: which exhibit is on the plinth, when it changed, the list's selection bar. */
    private int codexShown = -1, codexPrev = -1;
    private double codexChangeT, codexBarY = -1;
    private static final double CODEX_LIST_X = 48, CODEX_LIST_Y = 170, CODEX_ROW = 29, CODEX_LIST_W = 292;
    private static final double HERO_X = 612, HERO_Y = 360, HERO_R = 148, DATA_X = 880, DATA_W = 356;

    /** Draws a body's 2D globe at device resolution (crisp at any window size), centred at (x, y). */
    private static void crispThumb(Graphics2D g, String id, double r, double x, double y) {
        double s = UIText.baseScale();
        AffineTransform at = g.getTransform();
        g.translate(x, y);
        g.scale(1 / s, 1 / s);
        Background.drawThumb(g, id, iconRadius(id, (int) Math.round(r * s)), 0, 0);
        g.setTransform(at);
    }

    private static double paintCodexData(Graphics2D g, Bodies.Body b, boolean visited) {
        double x = 0, w = DATA_W;
        g.setColor(visited ? Art.GREEN : Art.alpha(Art.MUTED, 0.9));
        g.fill(new Ellipse2D.Double(x, -9, 6, 6));
        g.setFont(UIKit.eyebrowFont());
        Art.text(g, visited ? "VISITED  ·  SCAN ON FILE" : "ARCHIVE DATA  ·  NOT YET VISITED", x + 16, 0, -1);
        g.setFont(Art.font(Font.BOLD, 38f, 0.06f));
        g.setColor(Color.WHITE);
        Art.text(g, b.name, x - 2, 46, -1);
        g.setFont(Art.font(Font.BOLD, 10.5f, 0.32f));
        g.setColor(Art.GOLD);
        Art.text(g, b.kind, x, 72, -1);
        UIKit.hairline(g, x, 88, w, Art.PAPER, 0.18);
        double y = 114;
        for (String[] st : b.stats) {
            g.setFont(Art.font(Font.BOLD, 10f, 0.3f));
            g.setColor(Art.alpha(Art.MUTED, 0.9));
            Art.text(g, st[0], x, y, -1);
            g.setFont(Art.font(Font.BOLD, 14f, 0.02f));
            g.setColor(Art.PAPER);
            Art.text(g, st[1], x + w, y + 0.5, 1);
            g.setColor(Art.alpha(UIKit.LINE, 0.09));
            g.fill(new Rectangle2D.Double(x, y + 9, w, 1));
            y += 26;
        }
        y += 14;
        g.setFont(Art.font(Font.PLAIN, 14f));
        for (int i = 0; i < b.facts.length; i++) {
            g.setColor(Art.alpha(Art.GOLD, 0.9));
            g.fill(new Rectangle2D.Double(x, y - 10, 2, 12));
            g.setColor(Art.mix(Art.GOLD, Art.PAPER, 0.35));
            for (String ln : Hud.wrap(g, b.facts[i], w - 14)) { Art.text(g, ln, x + 14, y, -1); y += 19.5; }
            y += 9;
        }
        return y;
    }

    private void codexRowText(Graphics2D g, int i, boolean sel, boolean visited) {
        Bodies.Body b = codex.get(i);
        Rectangle2D r = codexRow(i);
        double cy = r.getCenterY();
        g.setFont(Art.font(Font.BOLD, 10f, 0.2f));
        g.setColor(sel ? Art.GOLD : Art.alpha(Art.MUTED, 0.55));
        Art.text(g, String.format("%02d", i + 1), r.getX() + 14, cy + 4, -1);
        g.setFont(Art.font(Font.BOLD, 13.5f, 0.14f));
        g.setColor(sel ? Color.WHITE : Art.alpha(Art.PAPER, 0.7));
        Art.text(g, b.name, r.getX() + 74 + (sel ? 4 : 0), cy + 5, -1);
        if (visited) {
            g.setColor(Art.GREEN);
            g.fill(new Ellipse2D.Double(r.getMaxX() - 18, cy - 3, 6, 6));
        }
    }

    private void drawCodex(Graphics2D g) {
        double in = UIKit.in(stateT, 0, 0.4);
        UIKit.dim(g, Art.INK, 0.8 * in);
        UIKit.hgrad(g, 0, 0, 420, Art.H, Art.INK, 0.5 * in, Art.INK, 0);
        if (codexSel != codexShown) {
            codexPrev = codexShown;
            codexShown = codexSel;
            codexChangeT = t;
        }
        double ct = t - codexChangeT;
        Composite oc = g.getComposite();
        Art.alpha(g, in);
        g.setColor(Art.GOLD);
        UIKit.ruledEyebrow(g, "REAL DATA FROM NASA / JPL   ·   EVERY WORLD ON THE WAY HOME", CODEX_LIST_X, 64, Art.GOLD, 0.9);
        g.setFont(Art.font(Font.BOLD, 42f, 0.2f));
        Art.glowText(g, "ASTRO-LOG", CODEX_LIST_X - 2, 116, -1, Color.WHITE, Art.GOLD, 4);
        int seen = 0;
        for (Bodies.Body b : codex) if (Save.get("seen." + b.id) > 0) seen++;
        g.setFont(UIKit.labelFont());
        g.setColor(Art.alpha(Art.MUTED, 0.9));
        String vis = seen + " / " + codex.size() + " WORLDS VISITED";
        Art.text(g, vis, CODEX_LIST_X, 148, -1);
        double vx = CODEX_LIST_X + Art.width(g, vis) + 14, vw = CODEX_LIST_X + CODEX_LIST_W - vx;
        g.setColor(Art.alpha(Color.WHITE, 0.1));
        g.fill(new Rectangle2D.Double(vx, 144, vw, 2));
        g.setColor(Art.GREEN);
        g.fill(new Rectangle2D.Double(vx, 144, vw * seen / Math.max(1, codex.size()), 2));
        g.setComposite(oc);

        // the index: one column, a gold selection bar that glides
        double targetY = CODEX_LIST_Y + codexSel * CODEX_ROW;
        codexBarY = codexBarY < 0 ? targetY : codexBarY + (targetY - codexBarY) * 0.3;
        Art.alpha(g, in);
        g.setPaint(new GradientPaint((float) CODEX_LIST_X, 0, Art.alpha(Art.GOLD, 0.22), (float) (CODEX_LIST_X + CODEX_LIST_W), 0, Art.alpha(Art.GOLD, 0)));
        g.fill(new Rectangle2D.Double(CODEX_LIST_X, codexBarY, CODEX_LIST_W, CODEX_ROW));
        g.setColor(Art.GOLD);
        g.fill(new Rectangle2D.Double(CODEX_LIST_X, codexBarY, 2, CODEX_ROW));
        g.setComposite(oc);
        boolean settled = stateT > 0.5;
        long visitedMask = 0;
        for (int i = 0; i < codex.size(); i++) if (Save.get("seen." + codex.get(i).id) > 0) visitedMask |= 1L << i;
        if (settled) {
            // the settled index is one cached layer per selection; only the globe thumbnails stay live
            int sel = codexSel;
            long vm = visitedMask;
            UICache.blitGpu(g, "codex-list:" + vm + ":" + sel, 0, 0, CODEX_LIST_X + CODEX_LIST_W, Art.H, 0, cg -> {
                for (int i = 0; i < codex.size(); i++) codexRowText(cg, i, i == sel, (vm >> i & 1) != 0);
            });
            for (int i = 0; i < codex.size(); i++) {
                Rectangle2D r = codexRow(i);
                Background.drawThumb(g, codex.get(i).id, iconRadius(codex.get(i).id, 9), r.getX() + 54, r.getCenterY());
            }
        }
        for (int i = 0; i < codex.size() && !settled; i++) {
            Bodies.Body b = codex.get(i);
            double ra = in * UIKit.in(stateT, 0.05 + i * 0.025, 0.35);
            if (ra <= 0.01) continue;
            Art.alpha(g, ra);
            boolean visited = Save.get("seen." + b.id) > 0;
            Rectangle2D r = codexRow(i);
            boolean sel = i == codexSel;
            double cy = r.getCenterY();
            g.setFont(Art.font(Font.BOLD, 10f, 0.2f));
            g.setColor(sel ? Art.GOLD : Art.alpha(Art.MUTED, 0.55));
            Art.text(g, String.format("%02d", i + 1), r.getX() + 14, cy + 4, -1);
            Background.drawThumb(g, b.id, iconRadius(b.id, 9), r.getX() + 54, cy);
            g.setFont(Art.font(Font.BOLD, 13.5f, 0.14f));
            g.setColor(sel ? Color.WHITE : Art.alpha(Art.PAPER, 0.7));
            Art.text(g, b.name, r.getX() + 74 + (sel ? 4 : 0), cy + 5, -1);
            if (visited) {
                g.setColor(Art.GREEN);
                g.fill(new Ellipse2D.Double(r.getMaxX() - 18, cy - 3, 6, 6));
            }
        }
        g.setComposite(oc);

        // the exhibit: the globe on its orbit ring, outgoing one sliding away
        double gin = UIKit.in(ct, 0, 0.5), gout = Art.clamp(ct / 0.3, 0, 1);
        if (codexPrev >= 0 && codexPrev < codex.size() && gout < 1) {
            Art.alpha(g, in * (1 - gout));
            crispThumb(g, codex.get(codexPrev).id, HERO_R, HERO_X - 40 * Art.easeOutCubic(gout), HERO_Y);
            g.setComposite(oc);
        }
        Bodies.Body b = codex.get(codexSel);
        boolean visited = Save.get("seen." + b.id) > 0;
        if (UIFx.enabled) UIFx.glow(HERO_X, HERO_Y, HERO_R * 2.1, Art.hex(0x6f8cff), 0.07 * in * gin);
        double orbit = HERO_R * 1.5;
        AffineTransform at = g.getTransform();
        Art.alpha(g, in * gin);
        g.translate(HERO_X, HERO_Y);
        g.rotate(Math.toRadians(-14));
        g.setColor(Art.alpha(Art.GOLD, 0.22));
        g.setStroke(new BasicStroke(1f));
        g.draw(new Ellipse2D.Double(-orbit, -orbit * 0.22, orbit * 2, orbit * 0.44));
        double oa = t * 0.35;
        double ox = Math.cos(oa) * orbit, oy = Math.sin(oa) * orbit * 0.22;
        boolean front = Math.sin(oa) > 0;
        g.setTransform(at);
        double[] dp = {ox, oy};
        AffineTransform.getRotateInstance(Math.toRadians(-14)).transform(dp, 0, dp, 0, 1);
        if (!front) { g.setColor(Art.alpha(Art.GOLD, 0.7)); g.fill(new Ellipse2D.Double(HERO_X + dp[0] - 2.5, HERO_Y + dp[1] - 2.5, 5, 5)); }
        double s = 0.94 + 0.06 * gin;
        g.translate(HERO_X + 40 * (1 - gin), HERO_Y);
        g.scale(s, s);
        crispThumb(g, b.id, HERO_R, 0, 0);
        g.setTransform(at);
        if (front) {
            Art.glow(g, HERO_X + dp[0], HERO_Y + dp[1], 10, Art.GOLD, 0.6);
            g.setColor(Art.GOLD);
            g.fill(new Ellipse2D.Double(HERO_X + dp[0] - 2.5, HERO_Y + dp[1] - 2.5, 5, 5));
        }
        g.setFont(UIKit.eyebrowFont());
        g.setColor(Art.alpha(Art.MUTED, 0.9));
        Art.text(g, String.format("EXHIBIT %02d  /  %02d", codexSel + 1, codex.size()), HERO_X, HERO_Y + HERO_R + 92, 0);
        g.setComposite(oc);

        // the label card: fades up per exhibit
        double da = in * UIKit.in(ct, 0.08, 0.45);
        Art.alpha(g, da);
        UICache.blitGpu(g, "codex:" + b.id + ":" + visited, DATA_X, 180 + (1 - da) * 12, DATA_W, 520, 30,
                cg -> paintCodexData(cg, b, visited));
        g.setComposite(oc);

        // footer keys
        Art.alpha(g, in);
        double kx = CODEX_LIST_X, ky = 694;
        kx += keys(g, "W / S", kx, ky, Art.GOLD) + 6;
        g.setFont(UIKit.labelFont());
        g.setColor(Art.alpha(Art.MUTED, 0.9));
        Art.text(g, "BROWSE", kx, ky - 4, -1);
        kx += Art.width(g, "BROWSE") + 24;
        kx += keys(g, "ESC", kx, ky, Art.GOLD) + 6;
        g.setFont(UIKit.labelFont());
        g.setColor(Art.alpha(Art.PAPER, 0.6 + 0.25 * Math.sin(t * 3)));
        Art.text(g, "BACK", kx, ky - 4, -1);
        g.setComposite(oc);
    }
}
