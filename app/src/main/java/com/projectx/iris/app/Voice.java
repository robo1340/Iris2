package com.projectx.iris.app;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

/** Voice: what the buttons ask for, what the radio thread is doing about it, and the message that can be repeated. */
final class Voice {
    /** Longest message for repeating, longest single press of the button, shortest time between two repeats. */
    static final int CLIP_MS = 20000, TALK_MS = 60000, MIN_MINUTES = 1;
    static final int TONE_HZ = 600;
    static final int IDLE = 0, WAITING = 1, TALKING = 2, RECORDING = 3, REPEATING = 4, OPENING = 5;

    /** The button is held. After a time-out it has to be let go before it works again. */
    volatile boolean talk;
    volatile boolean spent;
    /** A message is being recorded for repeating. */
    volatile boolean record;
    /** Someone wants to listen to the message on this phone. */
    volatile boolean listen;

    /** The message should go out right now, whatever the clock says. Clearing it stops the transmission. */
    volatile boolean sendNow;
    /** The running transmission is one of those. */
    volatile boolean once;

    volatile int state;
    /** elapsedRealtime when the state began. */
    volatile long since;
    /** Loudness of the phone's microphone, 0..1. */
    volatile float level;
    /** Why the last attempt failed, or why a repeat has to wait. */
    volatile String problem = "", recordProblem = "", waiting = "";

    private final File file;
    private volatile float[] clip;

    Voice(File f) { file = f; }

    void state(int s) { state = s; since = android.os.SystemClock.elapsedRealtime(); level = 0; App.get.changed(App.STATE); }

    void press(boolean down) { if (!down) spent = false; else problem = ""; talk = down; }

    /** The screen goes away: nobody can be holding a button any more. */
    void letGo() { talk = false; spent = false; record = false; listen = false; }

    // ------------------------------------------------------------------------------------------- the message

    /** 8 kHz, or null. */
    synchronized float[] clip() {
        if (clip == null && file.length() > 0) {
            float[] x = new float[(int) Math.min(file.length() / 2, CLIP_MS * 8)];
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
                for (int i = 0; i < x.length; i++) x[i] = in.readShort() / 32768f;
                clip = x;
            } catch (IOException e) { Log.e("voice message", e); }
        }
        return clip;
    }

    int clipMs() { float[] x = clip(); return x == null ? 0 : x.length / 8; }

    /** Cuts the sound to the longest length allowed, brings it to a good level and keeps it. Returns what is wrong, or "". */
    synchronized String save(float[] x, int n) {
        n = Math.min(n, CLIP_MS * 8);
        if (n < 4000) return "That was too short.";
        float[] y = new float[n];
        System.arraycopy(x, 0, y, 0, n);
        if (!even(y)) return "There is no sound in it.";
        File t = new File(file.getPath() + ".new");
        try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(t)))) {
            for (float v : y) o.writeShort(Math.round(v * 32767));
        } catch (IOException e) { Log.e("voice message", e); return "The phone's storage is full."; }
        if (!t.renameTo(file)) return "The message could not be saved.";
        clip = y;
        return "";
    }

    synchronized void delete() { clip = null; if (!file.delete()) Log.i("no voice message to delete"); }

    // ------------------------------------------------------------------------------------------- loudness

    /** Rounds peaks off instead of cutting them. */
    static float soft(float v) {
        float a = Math.abs(v);
        return a <= 0.6f ? v : Math.signum(v) * (0.6f + 0.4f * (float) Math.tanh((a - 0.6f) / 0.4f));
    }

    /** One gain for the whole message, from its louder parts. */
    private static boolean even(float[] x) {
        new Shaper().rumble(x, x.length);
        float[] r = new float[x.length / 320];
        for (int b = 0; b < r.length; b++) r[b] = rms(x, b * 320, 320);
        java.util.Arrays.sort(r);
        float loud = r[(int) (r.length * 0.85f)];
        if (loud < 0.0008f) return false;
        float g = Math.min(40, 0.25f / loud);
        int fade = 160;
        for (int i = 0; i < x.length; i++) x[i] = soft(x[i] * g) * Math.min(1, Math.min(i, x.length - 1 - i) / (float) fade);
        return true;
    }

    private static float rms(float[] x, int o, int n) { double s = 0; for (int i = o; i < o + n; i++) s += x[i] * x[i]; return (float) Math.sqrt(s / Math.max(1, n)); }

    /** Live voice: takes out rumble, wind and any echo of the opening tone, and keeps a quiet or distant speaker loud enough for the radio's VOX. */
    static final class Shaper {
        private float x1, y1, level = 0.03f, gain;
        private final Notch a = new Notch(), b = new Notch();

        /** Removes the opening tone, which can come back late from another phone or radio in the same room. */
        private static final class Notch {
            private static final double W = 2 * Math.PI * TONE_HZ / 8000, AL = Math.sin(W) / 6, C = -2 * Math.cos(W);
            private double x1, x2, y1, y2;
            float next(float x) {
                double y = (x + C * x1 + x2 - C * y1 - (1 - AL) * y2) / (1 + AL);
                x2 = x1; x1 = x; y2 = y1; y1 = y;
                return (float) y;
            }
        }

        void rumble(float[] x, int n) { for (int i = 0; i < n; i++) { float y = x[i] - x1 + 0.9f * y1; x1 = x[i]; y1 = y; x[i] = y; } }

        void process(float[] x, int n) {
            rumble(x, n);
            for (int i = 0; i < n; i++) x[i] = b.next(a.next(x[i]));
            float r = rms(x, 0, n);
            if (r > 0.001f) level += (r - level) * (r > level ? 0.3f : r > level * 0.15f ? 0.03f : 0.005f);
            float g = Math.min(12, 0.25f / level), from = gain == 0 ? g : gain;
            for (int i = 0; i < n; i++) x[i] = soft(x[i] * (from + (g - from) * i / n));
            gain = g;
        }
    }

    /** Opens the squelch and the VOX, so that the first word is not cut off. */
    static float[] tone(int ms) {
        float[] x = new float[ms * 8];
        for (int i = 0; i < x.length; i++) x[i] = (float) (0.4 * Math.sin(2 * Math.PI * TONE_HZ * i / 8000)) * Math.min(1, Math.min(i, x.length - 1 - i) / 80f);
        return x;
    }
}
