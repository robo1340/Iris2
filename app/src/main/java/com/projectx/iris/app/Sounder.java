package com.projectx.iris.app;

import android.os.SystemClock;

import com.projectx.iris.core.dsp.Resampler;
import com.projectx.iris.core.phy.ChirpTest;

/** Sends the sweeps of the channel test, or waits for them. Used by the radio thread; the fields are read by the page. */
final class Sounder {
    /** The user wants a chirp to go out. Clearing it stops a running one. */
    volatile boolean send;
    volatile boolean sending;
    /** The input is searched for chirps, and the phone's speaker stays off. */
    volatile boolean listening;
    volatile int level = -12; // dB below the strongest tone of a data packet
    volatile String problem = "";
    volatile float loud;
    volatile ChirpTest.Result result;
    volatile int version;

    private static final int LENGTH = 182000; // 11.4 s; with one sweep more it just fits into 2^18
    private float[] ring;
    private float[] part, wide;
    private Resampler down;
    private int rate, at, filled, since, quiet;
    private long lastFeed;
    private volatile boolean busy, restart;

    void listen(boolean on) {
        if (on) { restart = true; result = null; problem = ""; version++; }
        listening = on;
    }

    float[] signal(int lead) {
        float[] s = ChirpTest.signal();
        int n = lead * ChirpTest.FS / 1000;
        float[] x = new float[n + s.length];
        for (int i = 0; i < n; i++) x[i] = (float) (0.4 * Math.sin(2 * Math.PI * Voice.TONE_HZ * i / ChirpTest.FS)) * Math.min(1, Math.min(i, n - 1 - i) / 160f);
        float g = (float) Math.pow(10, level / 20.0);
        for (int i = 0; i < s.length; i++) x[n + i] = s[i] * g;
        return x;
    }

    /** Every block that comes from the input while listening. */
    void feed(short[] raw, int n, int r) {
        long now = SystemClock.elapsedRealtime();
        if (ring == null) ring = new float[LENGTH];
        if (down == null || restart || r != rate || now - lastFeed > 500) { // at the start, or after a transmission of our own
            restart = false;
            rate = r; down = new Resampler(r, ChirpTest.FS);
            part = new float[2048]; wide = new float[down.maxOut(part.length) + 4];
            at = filled = since = quiet = 0;
        }
        lastFeed = now;
        double e = 0;
        int got = 0;
        for (int o = 0; o < n; o += part.length) {
            int k = Math.min(part.length, n - o);
            for (int i = 0; i < k; i++) part[i] = raw[o + i] / 32768f;
            int m = down.process(part, k, wide);
            for (int i = 0; i < m; i++) { ring[at] = wide[i]; if (++at == LENGTH) at = 0; e += wide[i] * wide[i]; }
            got += m;
        }
        filled = Math.min(LENGTH, filled + got);
        since += got;
        float rms = (float) Math.sqrt(e / Math.max(1, got));
        loud = Math.max(rms, loud * 0.97f);
        quiet = rms < loud * 0.3f || rms < 0.0005f ? quiet + 1 : 0;
        // The end of a transmission is the best moment to look; with an open squelch there is none, so look every second.
        if (busy || filled < 2 * ChirpTest.SWEEP + ChirpTest.FS / 2 || quiet != 5 && since < ChirpTest.FS) return;
        since = 0;
        final float[] x = new float[filled];
        int from = (at - filled + LENGTH) % LENGTH, a = Math.min(filled, LENGTH - from);
        System.arraycopy(ring, from, x, 0, a);
        System.arraycopy(ring, 0, x, a, filled - a);
        double sum = 0;
        for (int i = 0; i < x.length; i += 16) sum += x[i] * x[i];
        if (Math.sqrt(sum * 16 / x.length) < 0.0005) return; // nobody was sending
        busy = true;
        final int v = version;
        new Thread("chirp") {
            @Override public void run() {
                try {
                    ChirpTest.Result found = ChirpTest.analyze(x, x.length);
                    if (found != null && listening && v == version) {
                        ChirpTest.Result old = result;
                        if (old != null) found.add(old);
                        result = found;
                        version++;
                        restart = true; // starts over, so that the same chirp does not count twice
                    }
                } catch (RuntimeException e) { Log.e("chirp", e); } finally { busy = false; }
            }
        }.start();
    }
}
