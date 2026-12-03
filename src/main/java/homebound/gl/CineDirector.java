package homebound.gl;

import com.jme3.math.FastMath;
import com.jme3.math.Quaternion;
import com.jme3.math.Vector3f;
import homebound.Art;
import homebound.Bodies;
import homebound.Boss;
import homebound.G3CScene;
import homebound.Game;
import homebound.Story;
import homebound.World;

/**
 * The camera director. Every frame it picks the camera for the game's state:
 * <ul>
 *   <li><b>play</b>: the exact top-down framing, plus fair, subtle life (a lean toward the ship, a roll kick on big
 *       shakes, always re-fitted so the whole 1280x720 plane stays in view; aiming ray-casts through this camera);</li>
 *   <li><b>boss kill</b>: a slow-motion orbit around the dying crown, then the shockwave and back to play;</li>
 *   <li><b>story cutscenes</b> (opening, leg starts, boss reveal, finale): shot lists keyed to the dialogue line,
 *       each shot a Catmull-Rom move with an exponential ease (fast start, long settle, never a dead stop);</li>
 * </ul>
 * Shots change by cut (only inside a cutscene, often under a fade) or by an orbit-style blend; entering and leaving
 * play is always an eased blend that ends exactly on the gameplay pose.
 */
final class CineDirector {
    static final float CAM_H = Stage.CAM_H;
    private static final float DIST = CAM_H + 9000f, S = DIST / CAM_H;

    /** The pose on screen. */
    final CinePose pose = new CinePose().gameplay();
    private final CinePose from = new CinePose(), want = new CinePose(), play = new CinePose(), tmp = new CinePose();
    private float blendT = 1, blendDur = 1;

    /** 0 = gameplay look (screen-space sky and flare), 1 = cinematic look. */
    float weight;
    /** Simulation speed for the boss-kill slow motion (1 = normal). */
    float timeScale = 1;

    private Object sceneKey;
    private int shotIdx = -1;
    private float shotT, sceneT;
    private Shot shot;
    private final G3CScene sc;

    CineDirector(G3CScene sc) { this.sc = sc; }

    // ================================================================================================ shots
    /** One camera move: eye and target splines, FOV ramp, up hint, depth of field, exponential ease. */
    static final class Shot {
        Vector3f[] eye, tgt;
        final Vector3f up = new Vector3f(0, 1, 0);
        float fov0 = 30, fov1 = 30, tau = 3f, roll0, roll1;
        boolean cut;
        float blendIn = 1.6f;
        /** Depth of field: focus moves from point fa to fb over [r0, r1] seconds (blur 0 = off). */
        Vector3f fa, fb;
        float r0, r1, blur, range = 0.35f;
        /** Optional moving anchor (shot time -> world point): eye and target splines are then offsets from it. */
        java.util.function.Function<Float, Vector3f> anchor;
        /** Optional look-at override (shot time -> world point). */
        java.util.function.BiFunction<Float, Vector3f, Vector3f> look;

        Vector3f tgtAt(float t) { return CinePose.spline(tgt, u(t), new Vector3f()); }
        /** Cinematic Sun flare strength (1 = as in play). */
        float flare = 1.6f;

        Shot eye(Vector3f... p) { eye = p; return this; }
        Shot at(Vector3f... p) { tgt = p; return this; }
        Shot up(float x, float y, float z) { up.set(x, y, z).normalizeLocal(); return this; }
        Shot fov(float a, float b) { fov0 = a; fov1 = b; return this; }
        Shot roll(float a, float b) { roll0 = a; roll1 = b; return this; }
        Shot tau(float t) { tau = t; return this; }
        Shot cut() { cut = true; return this; }
        Shot blend(float s) { cut = false; blendIn = s; return this; }
        Shot dof(Vector3f a, Vector3f b, float t0, float t1, float blurK, float rangeK) { fa = a; fb = b; r0 = t0; r1 = t1; blur = blurK; range = rangeK; return this; }

        float u(float t) { return 1f - (float) Math.exp(-t / tau); }

        void pose(float t, CinePose out) {
            float u = u(t);
            CinePose.spline(eye, u, out.eye);
            CinePose.spline(tgt, u, out.target);
            if (anchor != null) { Vector3f a = anchor.apply(t); out.eye.addLocal(a); out.target.addLocal(a); }
            if (look != null) out.target.set(look.apply(t, out.eye));
            out.up.set(up);
            out.fov = fov0 + (fov1 - fov0) * u;
            out.roll = roll0 + (roll1 - roll0) * u;
        }
    }

    // ================================================================================================ per frame
    private final Vector3f v1 = new Vector3f(), v2 = new Vector3f(), v3 = new Vector3f();

    void update(Game g, float tpf) {
        World w = g.visibleWorld();
        timeScale = 1;
        Object key = null;
        Story.Line[] lines = g.storyLines();
        int line = g.storyIndex();
        if (g.state == Game.State.STORY && lines != null && w != null) key = lines;
        else if (g.state == Game.State.VICTORY && w != null) key = Story.FINALE; // the finale's last shot holds
        else if (w != null && (g.state == Game.State.PLAY) && deathCam(w)) key = DEATH;

        boolean sceneChanged = key != sceneKey;
        if (sceneChanged) {
            Object old = sceneKey;
            sceneKey = key;
            sceneT = 0;
            shotIdx = -1;
            shot = null;
            if (key == null) {
                if (pose.eye.distance(PLAY_T) > 6000) {
                    // skipped out of a far-away shot: cut to a near approach over the play area, then settle (no long
                    // swing through empty space)
                    pose.set(playEye(1.5f, 18, -20), PLAY_T, v(0, 0, -1), 32);
                    startBlend(1.1f);
                } else startBlend(old == DEATH ? 0.9f : 1.35f);
            }
            if (key == Story.FINALE && old == Story.FINALE) sceneT = 0;
        }
        sceneT += tpf;

        playPose(g, w, tpf, play);
        if (key == null) {
            want.set(play);
            sc.actorOffset(Vector3f.ZERO, null);
        } else if (key == DEATH) {
            deathPose(w, tpf, want);
        } else if ((key == Story.BOSS || key == Story.FINALE) && g.state == Game.State.STORY && w.bg.transitioning()) {
            // the jump to the Moon / Earth plays in the gameplay framing; the cutscene starts once it has settled
            want.set(play);
            shot = null;
            shotIdx = -1;
        } else {
            int idx = key == Story.FINALE && g.state == Game.State.VICTORY ? 99 : line;
            if (idx != shotIdx || shot == null) {
                Shot s = buildShot(g, w, lines, idx);
                shotIdx = idx;
                shotT = 0;
                if (s == null) s = holdShot();
                shot = s;
                if (s.cut) { blendT = blendDur = 1; } else startBlend(s.blendIn);
            }
            shotT += tpf;
            shot.pose(shotT, want);
            sc.flareBoost(shot.flare);
            props(g, w, lines, idx, tpf);
            if (shot.blur > 0) {
                float k = smooth(shot.r0, shot.r1, shotT);
                v1.set(shot.fa).interpolateLocal(shot.fb, k);
                if (shot.anchor != null) v1.addLocal(shot.anchor.apply(shotT));
                float d = Math.max(20f, v1.distance(want.eye));
                sc.dof(d, d * shot.range, shot.blur);
            }
        }

        if (blendT < blendDur) {
            blendT += tpf;
            CinePose.blend(from, want, CinePose.smoother(blendT / blendDur), pose);
        } else {
            pose.set(want);
        }
        weight = deviation(pose);
    }

    private void startBlend(float dur) {
        from.set(pose);
        blendT = 0;
        blendDur = Math.max(0.05f, dur);
    }

    private Shot holdShot() {
        Shot s = new Shot().eye(pose.eye.clone()).at(pose.target.clone()).blend(1f);
        s.up.set(pose.up);
        s.fov0 = s.fov1 = pose.fov;
        return s;
    }

    /** How far the pose is from the gameplay look (drives the sky / flare cross-fade). */
    private float deviation(CinePose p) {
        Vector3f f = p.forward(v1);
        float ang = (float) Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, -f.y))));
        float d = p.eye.distance(v2.set(Art.W / 2f, CAM_H, Art.H / 2f));
        return Math.max(smooth(1.5f, 9f, ang), smooth(60f, 600f, d));
    }

    // ================================================================================================ play
    private float leanX, leanZ, kick;
    private int lastStateHash;

    /**
     * The gameplay camera: exact top-down framing, with a lean of a few pixels toward the ship (a hint of tilt for
     * parallax), a tiny roll kick and FOV breath on big shakes. fitPlane() then pulls back just enough that all four
     * plane corners stay in frame. Outside PLAY the pose is exact.
     */
    private void playPose(Game g, World w, float tpf, CinePose out) {
        out.gameplay();
        boolean live = g.state == Game.State.PLAY && w != null && !w.ship.dead;
        float tx = 0, tz = 0;
        if (live) {
            tx = (float) (w.ship.x - Art.W / 2.0) * 0.022f;
            tz = (float) (w.ship.y - Art.H / 2.0) * 0.022f;
        }
        float k = 1 - (float) Math.exp(-tpf / 0.9f);
        leanX += (tx - leanX) * k;
        leanZ += (tz - leanZ) * k;
        float sh = w == null || g.state != Game.State.PLAY ? 0 : (float) Math.hypot(w.shakeX(), w.shakeY());
        kick = Math.max(kick * (float) Math.exp(-tpf * 6), sh / 22f);
        if (Math.abs(leanX) + Math.abs(leanZ) + kick < 0.01f) return;
        out.eye.x += leanX;
        out.eye.z += leanZ;
        out.target.x += leanX * 0.55f;
        out.target.z += leanZ * 0.55f;
        if (w != null && g.state == Game.State.PLAY) out.roll = (float) (w.shakeX() * 0.011);
        out.fov += kick * 0.5f;
        out.fitPlane();
    }

    // ================================================================================================ boss kill
    private static final Object DEATH = new Object();
    private Boss dying;
    private float deathT;
    private final Vector3f deathC = new Vector3f();
    private float deathAz;

    /** True while the crown is dying in a clean arena (nothing else can hurt the player): the cinematic kill. */
    private boolean deathCam(World w) {
        Boss b = w.boss;
        if (b == null || !b.dying()) return false;
        if (dying != b) { dying = b; deathT = 0; deathAz = w.ship.x < b.x ? -1 : 1; }
        boolean clean = w.foes.size() == 1 && w.ebullets.isEmpty() && !w.ship.dead;
        return clean || sceneKey == DEATH;
    }

    private void deathPose(World w, float tpf, CinePose out) {
        deathT += tpf;
        Boss b = dying;
        float dt = (float) b.dyingT();
        // slow motion through the death throes, back to full speed for the final blast
        timeScale = 0.42f + 0.58f * smooth(2.2f, 2.6f, dt);
        if (shotIdx != -7) { shotIdx = -7; startBlend(0.55f); }
        deathC.set((float) b.x, 0, (float) b.y);
        // a close orbit: from above the ship's side, sweeping 40 degrees around the crown, low and tight
        float u = Math.min(1f, dt / 2.6f);
        float az = deathAz * (35f - 55f * u) * FastMath.DEG_TO_RAD;
        float el = (62f - 26f * u) * FastMath.DEG_TO_RAD;
        float dist = 520f - 120f * u;
        out.target.set(deathC).addLocal(0, 0, 25f);
        out.eye.set(FastMath.cos(el) * FastMath.sin(az), FastMath.sin(el), FastMath.cos(el) * FastMath.cos(az)).multLocal(dist).addLocal(out.target);
        out.up.set(0, 1, 0);
        out.fov = 34f;
        out.roll = 0;
        sc.dof(out.eye.distance(out.target), 260f, 1.2f);
    }

    // ================================================================================================ cutscenes
    private Shot buildShot(Game g, World w, Story.Line[] lines, int idx) {
        if (lines == null && sceneKey == Story.FINALE) return finale(w, idx);
        if (lines == null) return null;
        if (lines.length > Story.OPENING.length && lines[0] == Story.OPENING[0]) {
            if (idx < Story.OPENING.length) return opening(w, idx);
            return legStart(w, 0, idx - Story.OPENING.length, lines.length - Story.OPENING.length, true);
        }
        for (int k = 0; k < Story.LEG_START.length; k++) if (lines == Story.LEG_START[k]) return legStart(w, k, idx, lines.length, false);
        for (int k = 0; k < Story.LEG_END.length; k++) if (lines == Story.LEG_END[k]) return legEnd(w, idx);
        if (lines == Story.BOSS) return boss(w, idx);
        if (lines == Story.FINALE) return finale(w, idx);
        return null;
    }

    /** Settled world position of a waypoint body as the universe lays it out (see G3Universe.show). */
    private static Vector3f bodyPos(World w, String id) {
        Bodies.Body b = Bodies.get(id);
        double camX = w.ship.x - Art.W / 2.0, camY = w.ship.y - Art.H / 2.0;
        double sx = b.x - camX * 0.05, sy = b.y - camY * 0.05;
        return new Vector3f(640 + (float) (sx - 640) * S, CAM_H - DIST, 360 + (float) (sy - 360) * S);
    }

    private static float bodyR(String id) { return Bodies.get(id).radius * S; }

    private static Vector3f earthForMoon(World w) {
        double camX = w.ship.x - Art.W / 2.0, camY = w.ship.y - Art.H / 2.0;
        float d = DIST * 1.5f, s = d / CAM_H;
        return new Vector3f(640 + (float) (380 - camX * 0.03 - 640) * s, CAM_H - d, 360 + (float) (900 - camY * 0.03 - 360) * s);
    }

    private static Vector3f orbit(Vector3f c, float dist, float azDeg, float elDeg) {
        float az = azDeg * FastMath.DEG_TO_RAD, el = elDeg * FastMath.DEG_TO_RAD;
        return new Vector3f(FastMath.cos(el) * FastMath.sin(az), FastMath.sin(el), FastMath.cos(el) * FastMath.cos(az)).multLocal(dist).addLocal(c);
    }

    private static Vector3f v(float x, float y, float z) { return new Vector3f(x, y, z); }

    private static Vector3f lerp(Vector3f a, Vector3f b, float t) { return a.clone().interpolateLocal(b, t); }

    /** The view direction that puts world direction d at logical screen point (sx, sy) for this up hint and FOV. */
    static Vector3f aimDir(Vector3f d, float sx, float sy, Vector3f up, float fov) {
        d = d.normalize();
        float ty = FastMath.tan(fov * FastMath.DEG_TO_RAD / 2), tx = ty * Art.W / Art.H;
        float x = (sx - 640) / 640 * tx, y = (360 - sy) / 360 * ty, k = (float) Math.sqrt(1 + x * x + y * y);
        Vector3f f = d.clone();
        for (int i = 0; i < 8; i++) {
            Vector3f l = up.cross(f).normalizeLocal(), u = f.cross(l);
            f = d.mult(k).addLocal(l.mult(x)).subtractLocal(u.mult(y)).normalizeLocal();
        }
        return f;
    }

    /** A look-at target that puts world point p at logical screen point (sx, sy) seen from eye. */
    static Vector3f aim(Vector3f eye, Vector3f p, float sx, float sy, Vector3f up, float fov) {
        Vector3f d = p.subtract(eye);
        float dist = d.length();
        return eye.add(aimDir(d, sx, sy, up, fov).multLocal(dist));
    }

    private Vector3f ship(World w) { return new Vector3f((float) w.ship.x, 0, (float) w.ship.y); }

    /** A pose a little off the gameplay framing (same target, pulled back and tilted), for cranes that end in play. */
    private static Vector3f playEye(float back, float tiltDeg, float az) {
        Vector3f t = new Vector3f(Art.W / 2f, 0, Art.H / 2f);
        return orbit(t, CAM_H * back, az, 90f - tiltDeg);
    }

    private static final Vector3f PLAY_T = new Vector3f(Art.W / 2f, 0, Art.H / 2f);

    // ------------------------------------------------------------------------------------------------ opening
    // Triton (a borrowed body rig) floats off the play area. The HALCYON stands on its sunlit ice where Neptune sits
    // on the horizon, lifts off, and flies the departure path to its play spot; the camera shots ride that path.
    static final Vector3f TRITON = new Vector3f(-2300, -2700, 2300);
    static final float TRITON_R = 640;

    /** Departure frame on Triton: n = local up at the pad, h = horizontal direction toward Neptune. */
    private Vector3f padN = new Vector3f(0, 1, 0), padH = new Vector3f(1, 0, 0);

    private void padFrame(World w) {
        Vector3f N = bodyPos(w, "neptune"), S0 = ship(w);
        Vector3f dN = N.subtract(TRITON).normalizeLocal();
        Vector3f toS = S0.subtract(TRITON);
        Vector3f perp = toS.subtract(dN.mult(toS.dot(dN))).normalizeLocal();
        // Neptune ~9 degrees above the pad's horizon: its disk rests on the ice
        float el = 9f * FastMath.DEG_TO_RAD;
        padN = perp.mult(FastMath.cos(el)).addLocal(dN.mult(-FastMath.sin(el))).normalizeLocal();
        padH = dN.subtract(padN.mult(dN.dot(padN))).normalizeLocal();
    }

    private Vector3f pad() { return TRITON.add(padN.mult(TRITON_R + 6)); }

    /** The departure path at u (0 on the pad, 1 at the play spot): straight up, then an arc onto the play heading. */
    private Vector3f departAt(Vector3f S0, float u) {
        Vector3f P0 = pad();
        Vector3f[] pts = {P0, P0.add(padN.mult(160)), P0.add(padN.mult(900)).addLocal(padH.mult(-250)),
                lerp(P0, S0, 0.55f).addLocal(padN.mult(1400)), S0.add(0, 160, 900), S0.add(0, 10, 120), S0.clone()};
        return CinePose.spline(pts, u, new Vector3f());
    }

    /** How far along the departure the ship is, from the dialogue line and the time on it (shared by camera and props). */
    private static float departU(int idx, float t) {
        return switch (idx) {
            case 0, 1, 2 -> 0f;
            case 3 -> 0.06f * ease(t, 3.5f);
            case 4 -> 0.06f + 0.20f * ease(t, 6f);
            case 5 -> 0.26f + 0.40f * ease(t, 6f);
            case 6 -> 0.66f + 0.24f * ease(t, 5f);
            case 7 -> 0.90f + 0.10f * ease(t, 3f);
            default -> 1f;
        };
    }

    private static float ease(float t, float tau) { return 1f - (float) Math.exp(-t / tau); }

    private Shot opening(World w, int i) {
        padFrame(w);
        Vector3f N = bodyPos(w, "neptune"), S0 = ship(w);
        float R = bodyR("neptune");
        Vector3f P0 = pad();
        Vector3f side = padN.cross(padH).normalizeLocal();
        Vector3f sun = homebound.G3Universe.SUN_DIR;
        switch (i) {
            case 0: { // establishing: Neptune's half-lit globe looming lower left, Triton a small moon beyond; slow dolly
                Vector3f dN = N.subtract(TRITON).normalizeLocal(), up = Vector3f.UNIT_Y;
                Vector3f e0 = N.add(dN.mult(3300)).addLocal(side.mult(3150)), e1 = N.add(dN.mult(3200)).addLocal(side.mult(3250)).addLocal(padN.mult(60));
                return new Shot().cut().tau(10f).eye(e0, e1)
                        .at(aim(e0, TRITON, 1060, 150, up, 36), aim(e1, TRITON, 1010, 165, up, 34))
                        .up(0, 1, 0).fov(36, 34);
            }
            case 1: { // closing on Triton: the HALCYON small on the ice, Neptune over the horizon
                Vector3f e0 = P0.add(padH.mult(-950)).addLocal(padN.mult(170)).addLocal(side.mult(-330));
                Vector3f e1 = P0.add(padH.mult(-720)).addLocal(padN.mult(110)).addLocal(side.mult(-260));
                return new Shot().cut().tau(7f).eye(e0, e1)
                        .at(aim(e0, P0, 430, 470, padN, 28), aim(e1, P0, 400, 470, padN, 28))
                        .up(padN.x, padN.y, padN.z).fov(28, 28)
                        .dof(N, P0, 1.5f, 5f, 0.9f, 0.6f);
            }
            case 2: { // on the frozen plains, low, a slow lateral track past the ship
                Vector3f e0 = P0.add(padH.mult(-230)).addLocal(padN.mult(28)).addLocal(side.mult(-160));
                Vector3f e1 = P0.add(padH.mult(-205)).addLocal(padN.mult(32)).addLocal(side.mult(-40));
                return new Shot().cut().tau(8f).eye(e0, e1)
                        .at(aim(e0, P0, 230, 600, padN, 30), aim(e1, P0, 330, 600, padN, 30))
                        .up(padN.x, padN.y, padN.z).fov(30, 30)
                        .dof(P0, P0, 0, 1, 0.8f, 0.7f);
            }
            case 3: { // lift-off: from the ice, looking up the hull into the plume
                Shot s = new Shot().cut().tau(4f);
                s.anchor = t -> departAt(S0, departU(3, t));
                Vector3f a = padH.mult(-140).addLocal(padN.mult(14)).addLocal(side.mult(45)), b = padH.mult(-165).addLocal(padN.mult(8)).addLocal(side.mult(55));
                return s.eye(a, b).at(aim(a, padN.mult(30), 640, 380, padN, 38), aim(b, padN.mult(60), 640, 330, padN, 34))
                        .up(padN.x, padN.y, padN.z).fov(38, 34);
            }
            case 4: { // hero: low under the climbing hull, the Sun flaring past it
                Vector3f off = sun.mult(-150).addLocal(side.mult(28)).addLocal(padN.mult(-24));
                Vector3f f0 = aimDir(sun, 560, 250, padN, 32), f1 = aimDir(sun, 600, 240, padN, 28);
                Shot s = new Shot().cut().tau(7f);
                s.anchor = t -> departAt(S0, departU(4, t));
                s.flare = 4f;
                return s.eye(off, off.mult(1.2f)).at(off.add(f0.mult(150)), off.mult(1.2f).addLocal(f1.mult(150)))
                        .up(padN.x, padN.y, padN.z).fov(32, 28);
            }
            case 5: { // tracking with the ship as it climbs away, Neptune huge behind
                Shot s = new Shot().cut().tau(7f);
                s.anchor = t -> departAt(S0, departU(5, t));
                Vector3f A = departAt(S0, 0.42f), tN = N.subtract(A).normalizeLocal();
                Vector3f a = tN.mult(-240).addLocal(side.mult(-120)), b = tN.mult(-300).addLocal(side.mult(-130)).addLocal(padN.mult(30));
                Vector3f f = aimDir(N.subtract(A.add(a)), 880, 330, padN, 32);
                return s.eye(a, b).at(a.add(f.mult(300)), b.add(f.mult(300)))
                        .up(padN.x, padN.y, padN.z).fov(32, 30);
            }
            case 6: { // the reveal: Neptune's cloud tops, the swarm rising out of them
                Vector3f top = cloudPoint(N, R);
                Vector3f nrm = top.subtract(N).normalizeLocal();
                return new Shot().cut().tau(6f)
                        .eye(top.add(nrm.mult(1300)).addLocal(v(-700, 0, 900)), top.add(nrm.mult(900)).addLocal(v(-450, 0, 650)))
                        .at(top.add(nrm.mult(150)), top.add(nrm.mult(330)))
                        .up(nrm.x, nrm.y, nrm.z).fov(34, 28)
                        .dof(top.add(nrm.mult(1000)), top.add(nrm.mult(300)), 0.6f, 3.2f, 1.1f, 0.5f);
            }
            default: { // weapons online: over the HALCYON's shoulder, the swarm climbing out of the blue far below
                Shot s = new Shot().cut().tau(5f);
                s.anchor = t -> departAt(S0, departU(7, t));
                return s.eye(v(-120, 320, 160), v(-150, 380, 200))
                        .at(v(150, -600, -200), v(200, -700, -250))
                        .up(0, 0, -1).fov(40, 38);
            }
        }
    }

    /** A point on Neptune's cloud deck, on the sunlit side facing the play area. */
    private static Vector3f cloudPoint(Vector3f N, float R) {
        Vector3f n = v(-0.62f, 0.72f, 0.3f).normalizeLocal();
        return N.add(n.mult(R * 1.005f));
    }

    // ------------------------------------------------------------------------------------------------ leg starts
    private static final String[] LEG_BODY = {"neptune", "uranus", "jupiter", "mars"};

    private Shot legStart(World w, int leg, int i, int n, boolean afterOpening) {
        String id = LEG_BODY[Math.min(3, leg)];
        Vector3f B = bodyPos(w, id), S0 = ship(w);
        float R = bodyR(id);
        boolean last = i >= n - 1;
        if (afterOpening) {
            // the opening ends high over the play area, Neptune below: crane down onto the play plane
            Vector3f mid = lerp(PLAY_T, B, 0.22f);
            if (!last) {
                Vector3f a = S0.add(-560, 740, 330), b = S0.add(-470, 690, 290), up = v(0, 0, -1);
                return new Shot().blend(2.6f).tau(6f).eye(a, b)
                        .at(aim(a, S0, 760, 220, up, 34), aim(b, S0, 740, 230, up, 34))
                        .up(0, 0, -1).fov(34, 34);
            }
            return new Shot().blend(2.2f).tau(2.4f)
                    .eye(playEye(1.45f, 26, -30), playEye(1.0f, 0.4f, 0))
                    .at(lerp(PLAY_T, B, 0.06f), PLAY_T.clone())
                    .up(0, 0, -1).fov(32, 30);
        }
        switch (i) {
            case 0: { // establishing: a slow orbit high over the new world, held on the right third
                Vector3f a = orbit(B, R * 4.4f, 150, 36), b = orbit(B, R * 4.0f, 172, 42), up = Vector3f.UNIT_Y;
                return new Shot().cut().tau(8f).eye(a, b)
                        .at(aim(a, B, 850, 250, up, 32), aim(b, B, 820, 260, up, 30))
                        .fov(32, 30);
            }
            case 1:
                if (!last) // the crane: from the world up to the HALCYON
                {
                    // the eye rides down the line from the world through the ship: the HALCYON silhouetted on the disk
                    Vector3f d = S0.subtract(B).normalizeLocal(), sd = d.cross(v(0, 0, -1)).normalizeLocal(), up = v(0, 0, -1);
                    Vector3f a = S0.add(d.mult(1700)).addLocal(sd.mult(180)).addLocal(0, 0, 90);
                    Vector3f b = S0.add(d.mult(700)).addLocal(sd.mult(45)).addLocal(0, 0, 30);
                    return new Shot().blend(2.6f).tau(5f).eye(a, b)
                            .at(aim(a, S0, 520, 330, up, 34), aim(b, S0, 600, 300, up, 32))
                            .up(0, 0, -1).fov(34, 32);
                }
                // fall through
            default: // last line: settle onto the gameplay framing
                return new Shot().blend(2.4f).tau(2.4f)
                        .eye(playEye(1.7f, 32, -15), playEye(1.0f, 0.5f, 0))
                        .at(PLAY_T.add(0, 0, -60), PLAY_T.clone())
                        .up(0, 0, -1).fov(34, 30);
        }
    }

    // ------------------------------------------------------------------------------------------------ leg end
    private Shot legEnd(World w, int i) {
        Vector3f S0 = ship(w);
        return new Shot().blend(2.2f).tau(6f)
                .eye(orbit(S0, 900, -20, 62), orbit(S0, 700, -30, 54))
                .at(S0.add(0, 0, -60), S0.add(0, 0, -90))
                .up(0, 0, -1).fov(30, 30)
                .dof(S0, S0, 0, 1, 0.7f, 0.8f);
    }

    // ------------------------------------------------------------------------------------------------ boss reveal
    // Frame: tM = from the ship toward the Moon, upF = "up" in the shots (north, square to tM), sideF completes it.
    private Vector3f bTM, bUp, bSide, bEye0, bC0, bCr;

    private void bossFrame(World w) {
        Vector3f M = bodyPos(w, "moon"), S0 = ship(w);
        float R = bodyR("moon");
        bTM = M.subtract(S0).normalizeLocal();
        bUp = v(0, 0, -1).subtractLocal(bTM.mult(-bTM.z)).normalizeLocal();
        bSide = bTM.cross(bUp).normalizeLocal();
        bEye0 = S0.subtract(bTM.mult(300)).addLocal(bSide.mult(140)).addLocal(bUp.mult(40));
        Vector3f dm = M.subtract(bEye0).normalizeLocal();
        // hidden just behind the Moon's upper limb, then risen clear of it
        bC0 = M.add(dm.mult(R * 1.3f)).addLocal(bUp.mult(R * 0.45f));
        bCr = bC0.add(bUp.mult(R * 0.75f));
    }

    private Shot boss(World w, int i) {
        bossFrame(w);
        Vector3f M = bodyPos(w, "moon"), S0 = ship(w);
        switch (i) {
            case 0: { // over the HALCYON's shoulder: the Moon ahead, the crown rising from behind its limb; rack focus
                Vector3f e1 = bEye0.add(bTM.mult(40)).addLocal(bSide.mult(-15));
                return new Shot().blend(2.2f).tau(8f)
                        .eye(bEye0, e1)
                        .at(aim(bEye0, M, 880, 330, bUp, 30), aim(e1, M, 860, 320, bUp, 28))
                        .up(bUp.x, bUp.y, bUp.z).fov(30, 28)
                        .dof(S0, bCr, 1.0f, 4.5f, 1.3f, 0.45f);
            }
            case 1: { // low angle under the crown, the Moon behind its hollow ring; slow push-in, slow motion, rack focus
                Vector3f mc = M.subtract(bCr).normalizeLocal();
                Vector3f e0 = bCr.subtract(mc.mult(5200)).addLocal(1500, 0, 0), e1 = bCr.subtract(mc.mult(4400)).addLocal(1250, 0, 0);
                return new Shot().cut().tau(7f).eye(e0, e1)
                        .at(aim(e0, bCr, 600, 430, mc, 32), aim(e1, bCr, 600, 420, mc, 30))
                        .up(mc.x, mc.y, mc.z).fov(32, 30)
                        .dof(M, bCr, 0.4f, 3.0f, 1.2f, 0.3f);
            }
            default: { // the crown climbs for the play area; the camera swings back over the ship into play
                Vector3f up = v(0, 0, -1);
                Vector3f a = S0.add(-260, 520, 620);
                Shot s = new Shot().blend(1.2f).tau(2.2f)
                        .eye(a, playEye(1.3f, 14, 0), playEye(1.0f, 0.3f, 0))
                        .at(PLAY_T.clone(), PLAY_T.clone())
                        .up(0, 0, -1).fov(36, 30);
                // the camera watches the crown climb, handing over to the play framing as it arrives
                s.look = (t, eye) -> {
                    float k = CinePose.smoother(t / CLIMB);
                    Vector3f dc = crownAt(1f, k).subtractLocal(eye).normalizeLocal();
                    Vector3f dp = s.tgtAt(t).subtractLocal(eye);
                    float dist = dp.length();
                    dp.divideLocal(dist);
                    Vector3f d = new Vector3f();
                    CinePose.slerp(dc, dp, smooth(0.3f, 0.97f, k), d, Vector3f.UNIT_Y);
                    return d.multLocal(dist).addLocal(eye);
                };
                return s;
            }
        }
    }

    /** The crown prop: rising behind the Moon on line 0, hanging in slow motion on line 1, climbing to its spawn point. */
    private Vector3f crownAt(float u, float climb) {
        if (climb <= 0) return lerp(bC0, bCr, u);
        Vector3f C3 = v(640, 0, -170);
        Vector3f C2 = lerp(bCr, C3, 0.6f).addLocal(0, -1200, 0);
        return CinePose.spline(new Vector3f[]{bCr, C2, C3}, climb, new Vector3f());
    }

    // ------------------------------------------------------------------------------------------------ finale
    private Shot finale(World w, int i) {
        Vector3f E = bodyPos(w, "earth");
        float R = bodyR("earth");
        Vector3f L = homebound.G3Universe.SUN_DIR;
        Vector3f p = L.cross(Vector3f.UNIT_X).normalizeLocal();
        if (p.y < 0) p.negateLocal();
        Vector3f S0 = ship(w);
        switch (i) {
            case 0: // the crown's last light fades: hold over the play area, slow pull-back
                return new Shot().blend(2f).tau(6f)
                        .eye(playEye(1.0f, 0.5f, 0), playEye(1.25f, 14, 10))
                        .at(PLAY_T.clone(), PLAY_T.add(0, 0, -40))
                        .up(0, 0, -1).fov(30, 30);
            case 1: { // dawn: Earth's night side fills the frame, a thin lit crescent, the Sun still hidden behind the limb
                Vector3f e0 = earthOrbit(E, R, p, L, 3f, 78f), e1 = earthOrbit(E, R, p, L, 2.9f, 73f);
                Vector3f up = dawnUp(p, L);
                return new Shot().cut().tau(9f).eye(e0, e1)
                        .at(e0.add(aimDir(L, 800, 230, up, 40).multLocal(1000)), e1.add(aimDir(L, 790, 235, up, 40).multLocal(1000)))
                        .up(up.x, up.y, up.z).fov(40, 40);
            }
            case 2: { // the Sun breaks over the limb, the crescent widens
                Vector3f e0 = earthOrbit(E, R, p, L, 2.9f, 72.5f), e1 = earthOrbit(E, R, p, L, 2.8f, 66f);
                Vector3f up = dawnUp(p, L);
                Shot s = new Shot().blend(1.0f).tau(5f).eye(e0, e1)
                        .at(e0.add(aimDir(L, 790, 235, up, 40).multLocal(1000)), e1.add(aimDir(L, 760, 250, up, 36).multLocal(1000)))
                        .up(up.x, up.y, up.z).fov(40, 36);
                s.flare = 1.3f;
                return s;
            }
            case 3: { // the HALCYON against the day side
                Vector3f tE = E.subtract(S0).normalizeLocal();
                Vector3f up2 = v(0, 1, 0).subtractLocal(tE.mult(tE.y)).normalizeLocal(), sd2 = tE.cross(up2);
                Vector3f e0 = S0.subtract(tE.mult(280)).addLocal(sd2.mult(120)), e1 = S0.subtract(tE.mult(240)).addLocal(sd2.mult(95));
                return new Shot().cut().tau(7f).eye(e0, e1)
                        .at(aim(e0, E, 860, 330, up2, 30), aim(e1, E, 840, 335, up2, 29))
                        .up(up2.x, up2.y, up2.z).fov(30, 29)
                        .dof(S0, S0, 0, 1, 0.8f, 0.6f);
            }
            default: { // wide final shot: pulling away from the HALCYON as Earth fills the frame (holds under the victory screen)
                Vector3f tE = E.subtract(S0).normalizeLocal();
                Vector3f up2 = v(0, 1, 0).subtractLocal(tE.mult(tE.y)).normalizeLocal(), sd2 = tE.cross(up2);
                Vector3f a = S0.subtract(tE.mult(520)).addLocal(sd2.mult(225)).addLocal(up2.mult(40));
                Vector3f b = S0.subtract(tE.mult(1900)).addLocal(sd2.mult(820)).addLocal(up2.mult(260));
                return new Shot().blend(2.5f).tau(12f).eye(a, b)
                        .at(aim(a, E, 840, 340, up2, 30), aim(b, E, 760, 330, up2, 32))
                        .up(up2.x, up2.y, up2.z).fov(30, 32);
            }
        }
    }

    /** Frame "up" for the dawn shots: tilted so the Sun rises at the upper right of Earth's limb. */
    private static Vector3f dawnUp(Vector3f p, Vector3f L) {
        Vector3f q = L.cross(p).normalizeLocal();
        return p.mult(FastMath.cos(0.6f)).addLocal(q.mult(FastMath.sin(0.6f))).normalizeLocal();
    }

    /** A point at h Earth radii from its centre, theta degrees from the dawn line toward the night side. */
    private static Vector3f earthOrbit(Vector3f E, float R, Vector3f p, Vector3f L, float h, float thetaDeg) {
        float t = thetaDeg * FastMath.DEG_TO_RAD;
        return E.add(p.mult(FastMath.cos(t)).subtractLocal(L.mult(FastMath.sin(t))).multLocal(R * h));
    }

    // ================================================================================================ props
    private void props(Game g, World w, Story.Line[] lines, int idx, float tpf) {
        if (lines == null && sceneKey != Story.FINALE) { sc.actorOffset(Vector3f.ZERO, null); return; }
        boolean opening = lines != null && lines.length > Story.OPENING.length && lines[0] == Story.OPENING[0];
        if (opening) { openingProps(w, idx, tpf); return; }
        sc.actorOffset(Vector3f.ZERO, null);
        if (lines == Story.BOSS) bossProps(w, idx, tpf);
    }

    private final Quaternion qa = new Quaternion();

    private void openingProps(World w, int idx, float tpf) {
        Vector3f S0 = ship(w);
        // Triton, until the camera has left it far behind
        if (idx <= 7) sc.body("triton", TRITON, TRITON_R);
        // the HALCYON's departure (the same progress the camera shots ride)
        padFrame(w);
        float du = shotIdx == idx ? departU(idx, shotT) : departU(idx, 0);
        Vector3f p = departAt(S0, du);
        Vector3f ahead = departAt(S0, Math.min(1f, du + 0.01f)).subtractLocal(p);
        if (du < 0.001f) ahead.set(padN);
        // heading: along the climb, easing to due north (the play heading) at the end
        Quaternion rot = new Quaternion();
        if (du < 0.999f && ahead.lengthSquared() > 1e-6f) {
            ahead.normalizeLocal();
            Vector3f fwd = ahead.interpolateLocal(v(0, 0, -1), smooth(0.75f, 1f, du)).normalizeLocal();
            // the ship model points north (-z) in play: rotate -z onto fwd, keeping its belly toward Triton / below
            Vector3f zAxis = fwd.negate();
            Vector3f ref = du < 0.5f ? padH.negate() : Vector3f.UNIT_Y;
            Vector3f xAxis = ref.cross(zAxis);
            if (xAxis.lengthSquared() < 1e-4f) xAxis = Vector3f.UNIT_X.cross(zAxis);
            xAxis.normalizeLocal();
            Vector3f yAxis = zAxis.cross(xAxis).normalizeLocal();
            rot.fromAxes(xAxis, yAxis, zAxis);
        }
        // parked on the ice: ship slightly nose up, resting
        sc.actorOffset(p.subtract(rot.mult(S0)), rot);
        // the swarm: rising out of Neptune's clouds from line 6
        if (idx >= 6) {
            Vector3f N = bodyPos(w, "neptune");
            float R = bodyR("neptune");
            Vector3f top = cloudPoint(N, R);
            Vector3f nrm = top.subtract(N).normalizeLocal();
            java.util.Random r = new java.util.Random(7);
            int count = idx >= 8 ? 0 : 26;
            for (int i = 0; i < count; i++) {
                float delay = r.nextFloat() * 2.2f;
                float t = Math.max(0, sceneSwarm() - delay);
                float rise = (float) (1 - Math.exp(-t / 2.5f)) * (420 + r.nextFloat() * 700) + Math.max(0, sceneSwarm() - 6f) * (500 + r.nextFloat() * 300);
                Vector3f lat = v(r.nextFloat() * 2 - 1, 0, r.nextFloat() * 2 - 1).multLocal(900);
                lat.subtractLocal(nrm.mult(lat.dot(nrm)));
                Vector3f pos = top.add(lat).addLocal(nrm.mult(-60 + rise));
                float glow = Math.min(1f, t / 1.5f);
                sc.drone(i, pos, (float) Math.atan2(-nrm.z, nrm.x) + (r.nextFloat() - 0.5f) * 0.6f, 1.2f, 3.4f + Math.max(0, sceneSwarm() - 6f) * 0.8f, glow);
            }
        }
    }

    private float sceneSwarm() { return shotIdx >= 6 ? (shotIdx == 6 ? shotT : 6f + shotT) : 0; }

    private float crownSpin;
    /** Seconds the crown takes to climb from the Moon to its spawn point above the play area. */
    private static final float CLIMB = 3.2f;

    private void bossProps(World w, int idx, float tpf) {
        if (w.bg.transitioning() || shot == null) return;
        bossFrame(w);
        float u = 1, climb = 0;
        if (idx == 0) u = ease(shotT, 3.2f);
        else if (idx >= 2) climb = CinePose.smoother(shotT / CLIMB);
        Vector3f c = crownAt(u, climb);
        float scale = 12f + (1f - 12f) * (float) Math.pow(climb, 0.6);
        // the slow-motion beat: on line 1 the ring barely turns and the veins pulse slowly
        float rate = idx == 1 ? 0.12f : 0.9f;
        crownSpin += tpf * rate;
        float pulse = 0.9f + 0.6f * (float) Math.sin(crownSpin * 3.3f);
        float glow = idx == 0 ? smooth(0.55f, 0.95f, u) : 1f;
        sc.crown(c, scale, 0, 0, crownSpin, pulse * glow, glow);
    }

    static float smooth(float a, float b, float x) {
        float t = Math.max(0, Math.min(1, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }
}
