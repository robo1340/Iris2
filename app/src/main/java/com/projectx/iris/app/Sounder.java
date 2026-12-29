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

    private static final int LENGTH = 1 << 18; // searched at once, 16 s
    private static final int KEEP = 30 * ChirpTest.FS; // a phone may need many seconds for the search, and the next chirp must not get lost
    private float[] ring;
    private float[] part, wide;
    private Resampler down;
    private int rate, filled, quiet;
    private long total;             // samples so far
    private long lastFeed;
    private volatile boolean busy, restart, look; // look: a transmission has ended
    private volatile long done;     // everything before this sample is dealt with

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
        if (ring == null) ring = new float[KEEP];
        if (down == null || restart || r != rate || now - lastFeed > 500) { // at the start, or after a transmission of our own
            restart = false;
            rate = r; down = new Resampler(r, ChirpTest.FS);
            part = new float[2048]; wide = new float[down.maxOut(part.length) + 4];
            filled = quiet = 0;
            look = false;
            done = total;
        }
        lastFeed = now;
        double e = 0;
        int got = 0;
        for (int o = 0; o < n; o += part.length) {
            int k = Math.min(part.length, n - o);
            for (int i = 0; i < k; i++) part[i] = raw[o + i] / 32768f;
            int m = down.process(part, k, wide);
            for (int i = 0; i < m; i++) { ring[(int) ((total + i) % KEEP)] = wide[i]; e += wide[i] * wide[i]; }
            got += m; total += m;
        }
        filled = Math.min(KEEP, filled + got);
        float rms = (float) Math.sqrt(e / Math.max(1, got));
        loud = Math.max(rms, loud * 0.97f);
        quiet = rms < loud * 0.3f || rms < 0.0005f ? quiet + 1 : 0;
        // Look when a transmission has ended. The top of each sweep does not get through either, so shorter pauses do not
        // count. Without an end (open squelch, or one chirp right after the other) look whenever enough has come together.
        if (quiet == 45) look = true;
        if (busy) return;
        final long begin = Math.max(done, total - filled);
        final int m = (int) Math.min(LENGTH, total - begin);
        if (!look && m < LENGTH) return;
        final boolean all = begin + m == total;
        if (m < 2 * ChirpTest.SWEEP + ChirpTest.FS / 2) { look = false; return; }
        final float[] x = new float[m];
        double sum = 0;
        for (int i = 0; i < m; i++) { x[i] = ring[(int) ((begin + i) % KEEP)]; if ((i & 15) == 0) sum += x[i] * x[i]; }
        final long next = m == LENGTH ? begin + m - 2 * ChirpTest.SWEEP : begin; // a chirp may have begun after that
        if (Math.sqrt(sum * 16 / m) < 0.0005) { done = next; if (all) look = false; return; } // nobody was sending
        busy = true;
        final int v = version;
        new Thread("chirp") {
            @Override public void run() {
                try {
                    ChirpTest.Result found = ChirpTest.analyze(x, x.length);
                    if (v != version && found != null || !listening) return; // started over meanwhile
                    if (found == null) { done = Math.max(done, next); if (all) look = false; return; }
                    done = begin + found.end; // the same chirp must not count twice
                    ChirpTest.Result old = result;
                    if (old != null) found.add(old);
                    result = found;
                    version++;
                } catch (RuntimeException e) { Log.e("chirp", e); } finally { busy = false; }
            }
        }.start();
    }
}
