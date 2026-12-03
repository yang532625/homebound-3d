package homebound;

import javax.sound.sampled.*;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/** Every sound and the music loop are synthesised at start-up: no audio files needed. */
public final class Sfx {
    private static final float RATE = 44100f;
    private static final AudioFormat FMT = new AudioFormat(RATE, 16, 1, true, false);
    private static final Map<String, Clip[]> POOL = new HashMap<>();
    private static final Map<String, Integer> NEXT = new HashMap<>();
    private static final Map<String, Long> LAST = new HashMap<>();
    private static Clip music;
    private static volatile boolean ready, enabled = true;
    private static volatile boolean muted;

    private Sfx() { }

    public static void init() {
        if (!enabled) return; // disabled (tests, dev runs): no clips, no music thread, nothing reaches the speakers
        Thread t = new Thread(() -> {
            try {
                load();
                ready = true;
            } catch (Throwable e) {
                enabled = false;
                System.err.println("Audio disabled: " + e);
            }
        }, "sfx-init");
        t.setDaemon(true);
        t.start();
    }

    public static void disable() { enabled = false; }

    public static boolean muted() { return muted; }

    public static void toggleMute() {
        muted = !muted;
        Clip m = music;
        if (m != null) {
            try {
                if (muted) m.stop(); else m.loop(Clip.LOOP_CONTINUOUSLY);
            } catch (Throwable ignored) { }
        }
    }

    public static void play(String name, double vol, double minGap) {
        if (!enabled || !ready || muted) return;
        Clip[] clips;
        synchronized (POOL) { clips = POOL.get(name); }
        if (clips == null) return;
        long now = System.nanoTime();
        synchronized (LAST) {
            Long last = LAST.get(name);
            if (last != null && (now - last) < minGap * 1e9) return;
            LAST.put(name, now);
        }
        int idx;
        synchronized (NEXT) {
            idx = NEXT.getOrDefault(name, 0);
            NEXT.put(name, (idx + 1) % clips.length);
        }
        Clip c = clips[idx];
        try {
            c.stop();
            c.setFramePosition(0);
            gain(c, vol);
            c.start();
        } catch (Throwable ignored) { }
    }

    private static void gain(Clip c, double vol) {
        try {
            FloatControl fc = (FloatControl) c.getControl(FloatControl.Type.MASTER_GAIN);
            float db = (float) (20 * Math.log10(Math.max(0.0001, vol)));
            fc.setValue(Math.max(fc.getMinimum(), Math.min(fc.getMaximum(), db)));
        } catch (Throwable ignored) { }
    }

    // ------------------------------------------------------------------ loading
    private static void load() throws Exception {
        put("shoot", sweep(0.08, 1500, 480, 1, 0.5, 0.08, 2), 6);
        put("hit", sweep(0.04, 2400, 900, 0, 0.45, 0.5, 1.5), 4);
        put("boom_small", boom(0.28, 0.6, 0.35, 170), 4);
        put("boom_mid", boom(0.5, 0.8, 0.22, 120), 4);
        put("boom_big", boom(0.95, 1.0, 0.14, 90), 3);
        put("boss_boom", boom(2.4, 1.0, 0.09, 55), 1);
        put("pickup", arp(new double[]{1320, 1760}, 0.04, 0.35), 4);
        put("power", arp(new double[]{523, 659, 784, 1046, 1318}, 0.06, 0.45), 2);
        put("repair", arp(new double[]{440, 554, 659, 880}, 0.07, 0.4), 2);
        put("hurt", sweep(0.32, 320, 70, 2, 0.75, 0.3, 1.2), 2);
        put("dash", whoosh(0.26), 3);
        put("shield", sweep(0.35, 380, 1500, 0, 0.45, 0.0, 1.0), 2);
        put("alarm", alarm(), 1);
        put("ui_hover", sweep(0.035, 1700, 2300, 0, 0.25, 0.0, 1.0), 3);
        put("ui_click", arp(new double[]{880, 1320}, 0.045, 0.4), 2);
        put("card", arp(new double[]{659, 880, 1175, 1568}, 0.05, 0.4), 2);
        put("wave", arp(new double[]{392, 523, 659, 784, 1046}, 0.08, 0.4), 1);
        put("missile", sweep(0.2, 260, 900, 2, 0.3, 0.45, 1.0), 3);
        put("eshoot", sweep(0.14, 760, 280, 0, 0.35, 0.05, 1.5), 4);
        put("charge", rise(0.55, 220, 1300, 0.3), 3);
        put("lancer", sweep(0.28, 1000, 180, 2, 0.4, 0.25, 1.0), 2);
        startMusic();
    }

    private static void put(String name, short[] pcm, int voices) throws LineUnavailableException {
        byte[] data = bytes(pcm);
        Clip[] clips = new Clip[voices];
        for (int i = 0; i < voices; i++) {
            Clip c = clip(FMT);
            c.open(FMT, data, 0, data.length);
            clips[i] = c;
        }
        synchronized (POOL) { POOL.put(name, clips); }
    }

    /** Asks for a clip in our exact format first (most compatible), then the system default. */
    private static Clip clip(AudioFormat f) throws LineUnavailableException {
        try {
            return (Clip) AudioSystem.getLine(new DataLine.Info(Clip.class, f));
        } catch (IllegalArgumentException | LineUnavailableException e) {
            return AudioSystem.getClip();
        }
    }

    private static byte[] bytes(short[] pcm) {
        byte[] b = new byte[pcm.length * 2];
        for (int i = 0; i < pcm.length; i++) {
            b[i * 2] = (byte) (pcm[i] & 0xff);
            b[i * 2 + 1] = (byte) ((pcm[i] >> 8) & 0xff);
        }
        return b;
    }

    private static short s16(double v) { return (short) (Math.max(-1, Math.min(1, v)) * 32000); }

    private static double wave(int type, double ph) {
        double p = ph / (Math.PI * 2);
        p -= Math.floor(p);
        return switch (type) {
            case 1 -> p < 0.5 ? 0.6 : -0.6;
            case 2 -> 2 * p - 1;
            default -> Math.sin(ph);
        };
    }

    private static short[] sweep(double dur, double f0, double f1, int type, double vol, double noise, double decayPow) {
        short[] b = new short[(int) (dur * RATE)];
        Random r = new Random(11);
        double ph = 0;
        for (int i = 0; i < b.length; i++) {
            double t = i / RATE, p = t / dur;
            double f = f0 * Math.pow(f1 / f0, p);
            ph += 2 * Math.PI * f / RATE;
            double env = Math.pow(1 - p, decayPow) * Math.min(1, t * 500);
            double n = (r.nextDouble() * 2 - 1) * noise;
            b[i] = s16((wave(type, ph) * (1 - noise) + n) * env * vol);
        }
        return b;
    }

    private static short[] rise(double dur, double f0, double f1, double vol) {
        short[] b = new short[(int) (dur * RATE)];
        double ph = 0;
        for (int i = 0; i < b.length; i++) {
            double t = i / RATE, p = t / dur;
            ph += 2 * Math.PI * (f0 * Math.pow(f1 / f0, p)) / RATE;
            double env = Math.sin(Math.PI * p) * (0.5 + 0.5 * p);
            b[i] = s16((Math.sin(ph) + 0.3 * Math.sin(ph * 2.01)) * env * vol);
        }
        return b;
    }

    private static short[] boom(double dur, double vol, double lowpass, double thump) {
        short[] b = new short[(int) (dur * RATE)];
        Random r = new Random(7);
        double lp = 0, lp2 = 0, ph = 0;
        for (int i = 0; i < b.length; i++) {
            double t = i / RATE, p = t / dur;
            double n = r.nextDouble() * 2 - 1;
            double a = lowpass * (1 - p * 0.75);
            lp += (n - lp) * a;
            lp2 += (lp - lp2) * a;
            double f = thump * Math.pow(0.3, p);
            ph += 2 * Math.PI * f / RATE;
            double th = Math.sin(ph) * Math.pow(1 - p, 3);
            double env = Math.pow(1 - p, 2.0) * Math.min(1, t * 900);
            b[i] = s16((lp2 * 2.6 * env + th * 0.85) * vol);
        }
        return b;
    }

    private static short[] arp(double[] freqs, double note, double vol) {
        double dur = freqs.length * note + 0.18;
        short[] b = new short[(int) (dur * RATE)];
        for (int k = 0; k < freqs.length; k++) {
            int start = (int) (k * note * RATE);
            double ph = 0;
            for (int i = start; i < b.length; i++) {
                double t = (i - start) / RATE;
                double env = Math.exp(-t * 14) * Math.min(1, t * 600);
                if (env < 0.001) break;
                ph += 2 * Math.PI * freqs[k] / RATE;
                double v = (Math.sin(ph) + 0.25 * wave(2, ph * 2)) * env * vol * 0.7;
                b[i] = s16(b[i] / 32000.0 + v);
            }
        }
        return b;
    }

    private static short[] whoosh(double dur) {
        short[] b = new short[(int) (dur * RATE)];
        Random r = new Random(3);
        double lp = 0, hp = 0, prev = 0;
        for (int i = 0; i < b.length; i++) {
            double p = i / (double) b.length;
            double n = r.nextDouble() * 2 - 1;
            double a = 0.05 + 0.4 * Math.sin(Math.PI * p);
            lp += (n - lp) * a;
            hp = lp - prev;
            prev = lp;
            double env = Math.sin(Math.PI * p);
            b[i] = s16((lp * 0.8 + hp * 1.5) * env * 0.5);
        }
        return b;
    }

    private static short[] alarm() {
        double dur = 1.1;
        short[] b = new short[(int) (dur * RATE)];
        double ph = 0;
        for (int i = 0; i < b.length; i++) {
            double t = i / RATE;
            double f = ((int) (t / 0.14)) % 2 == 0 ? 660 : 880;
            ph += 2 * Math.PI * f / RATE;
            double env = Math.min(1, (dur - t) * 6) * Math.min(1, t * 200);
            b[i] = s16(wave(1, ph) * 0.45 * env);
        }
        return b;
    }

    // ------------------------------------------------------------------ music
    private static double mtof(int m) { return 440 * Math.pow(2, (m - 69) / 12.0); }

    private static void startMusic() throws Exception {
        float mr = 22050f;
        AudioFormat mf = new AudioFormat(mr, 16, 1, true, false);
        double bpm = 108, beat = 60 / bpm;
        int beats = 32;
        int len = (int) (beats * beat * mr);
        double[] mix = new double[len];
        double[] arpBus = new double[len];
        int[][] chords = {{57, 60, 64}, {53, 57, 60}, {48, 52, 55}, {55, 59, 62}}; // Am F C G
        Random r = new Random(9);
        double chordLen = 8 * beat;
        for (int i = 0; i < len; i++) {
            double t = i / mr;
            int ci = (int) (t / chordLen) % 4;
            int[] ch = chords[ci];
            double lt = t - Math.floor(t / chordLen) * chordLen;
            // pad
            double env = Math.min(1, lt / 1.4) * Math.min(1, (chordLen - lt) / 0.5);
            double pad = 0;
            for (int n : ch) {
                double f = mtof(n);
                pad += Math.sin(2 * Math.PI * f * t) + 0.35 * Math.sin(2 * Math.PI * f * 1.004 * t) + 0.12 * Math.sin(2 * Math.PI * f * 2 * t);
            }
            mix[i] += pad * env * 0.045;
            // bass on eighths
            double e8 = beat / 2;
            double lt8 = t - Math.floor(t / e8) * e8;
            double bf = mtof(ch[0] - 24);
            double bass = Math.tanh(2.5 * Math.sin(2 * Math.PI * bf * t)) * Math.exp(-lt8 * 7);
            mix[i] += bass * 0.16;
            // arpeggio on sixteenths
            double e16 = beat / 4;
            int step = (int) (t / e16);
            double lt16 = t - step * e16;
            int note = ch[step % 3] + 12 + ((step / 3) % 2 == 0 ? 0 : 12);
            arpBus[i] = Math.sin(2 * Math.PI * mtof(note) * lt16) * Math.exp(-lt16 * 18) * 0.07;
            // kick on 1 and 3
            double lb2 = t - Math.floor(t / (beat * 2)) * beat * 2;
            double kf = 50 + 90 * Math.exp(-lb2 * 30);
            mix[i] += Math.sin(2 * Math.PI * kf * lb2) * Math.exp(-lb2 * 9) * 0.35;
            // hats on off-beats
            double lb = t - Math.floor(t / beat) * beat;
            double off = lb - beat / 2;
            if (off >= 0) mix[i] += (r.nextDouble() * 2 - 1) * Math.exp(-off * 70) * 0.05;
        }
        int delay = (int) (beat * 0.75 * mr);
        for (int i = 0; i < len; i++) {
            double wet = arpBus[i] + 0.38 * arpBus[(i - delay + len) % len] + 0.15 * arpBus[(i - 2 * delay + 2 * len) % len];
            mix[i] += wet;
        }
        double peak = 0;
        for (double v : mix) peak = Math.max(peak, Math.abs(v));
        short[] pcm = new short[len];
        for (int i = 0; i < len; i++) pcm[i] = s16(mix[i] / peak * 0.7);
        byte[] data = bytes(pcm);
        Clip c = clip(mf);
        c.open(mf, data, 0, data.length);
        gain(c, 0.4);
        music = c;
        if (!muted) c.loop(Clip.LOOP_CONTINUOUSLY);
    }
}
