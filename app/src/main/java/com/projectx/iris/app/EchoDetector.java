package com.projectx.iris.app;

/**
 * Suspects that the input is only an echo of the phone's own speaker, from the rise and fall of the loudness: however
 * distorted an echo is, it keeps the rhythm of what was played. And it can only be an echo of what the speaker plays
 * at that moment, so only that is compared. This only raises the suspicion, {@link Monitor} tests it.
 */
final class EchoDetector {
    private static final int PER_BLOCK = 4, SPAN = 72, HISTORY = 420; // steps of 10 ms
    private final float[] in = new float[SPAN], out = new float[HISTORY];
    private final float[] all = new float[100]; // the last second of input
    private int hits;
    /**
     * The speaker leaks at most this much into the input, as a ratio. Found whenever the input is weaker than what was
     * played shortly before; an echo of that would have to be in it.
     */
    volatile float leak = 1;
    /** The limit does not go below this: an echo was found although the limit had ruled it out. */
    float least;
    private int follows; // blocks for which the input has followed the speaker, whatever its strength
    /** How well the last 0.7 seconds match what was played, 0..1, and whether they are too even to have a rhythm. */
    float match;
    boolean even;
    /** The input has followed the speaker for over a second. Speech only does that by chance, and not for so long. */
    boolean steady;

    void reset() { java.util.Arrays.fill(in, 0); java.util.Arrays.fill(out, 0); java.util.Arrays.fill(all, 0); hits = follows = 0; match = 0; even = false; }

    private static void push(float[] to, short[] x) {
        System.arraycopy(to, PER_BLOCK, to, 0, to.length - PER_BLOCK);
        for (int k = 0; k < PER_BLOCK; k++) {
            int a = k * x.length / PER_BLOCK, b = (k + 1) * x.length / PER_BLOCK;
            double s = 0;
            for (int i = a; i < b; i++) s += (double) x[i] * x[i];
            to[to.length - PER_BLOCK + k] = (float) Math.sqrt(Math.sqrt(s / Math.max(1, b - a)) / 32768); // the root evens out loud and soft
        }
    }

    private static float energy(float[] a, int o, int n) { float s = 0; for (int i = o; i < o + n; i++) s += a[i] * a[i] * a[i] * a[i]; return s; }

    private void limit(int now) {
        leak = Math.min(1, leak * 1.0002f); // the phone's volume may have changed
        int from = now - all.length, n = 25; // leaves 0.75 s for the way through the speaker and the input
        if (from < 0 || from + n > HISTORY) return;
        float played = energy(out, from, n);
        if (played < n * 0.0025f) return; // only something loud tells much
        leak = Math.min(leak, Math.max(Math.max(0.005f, least), (float) Math.sqrt(energy(all, 0, all.length) / played)));
    }

    void played(short[] x) { push(out, x); }

    /**
     * Takes the next input block.
     * @param waiting milliseconds of sound that Android has taken but not played yet
     * @return true when an echo is likely
     */
    boolean heard(short[] x, long waiting) {
        push(in, x);
        push(all, x);
        int now = HISTORY - (int) (waiting / 10);
        limit(now);
        match = 0; even = false; steady = false;
        double m = 0, v = 0, least = 1;
        for (float f : in) { m += f; least = Math.min(least, f); }
        m /= SPAN;
        for (float f : in) v += (f - m) * (f - m);
        if (m < 0.04) { hits = 0; follows = Math.max(0, follows - 1); return false; }
        float any = 0;
        if (v / SPAN < m * m * 0.01 && least > m * 0.5) { // a steady tone: suspicious if the speaker was playing all the time as well
            even = true;
            int n = 0;
            for (int i = Math.max(0, now - SPAN); i < now && i < HISTORY; i++) if (out[i] > 0.05f) n++;
            any = n > SPAN * 3 / 4 ? 1 : 0;
            match = any > 0 && energy(in, 0, SPAN) < 6 * leak * leak * energy(out, Math.max(0, Math.min(now, HISTORY) - SPAN), SPAN) ? 1 : 0;
        } else for (int late = -8; late <= 40; late++) { // the sound also needs some time through the speaker and the input
            int k = now - late - SPAN;
            if (k < 0 || k + SPAN > HISTORY) continue;
            double om = 0, ov = 0, c = 0;
            for (int i = 0; i < SPAN; i++) om += out[k + i];
            om /= SPAN;
            for (int i = 0; i < SPAN; i++) { double o = out[k + i] - om; ov += o * o; c += o * (in[i] - m); }
            if (ov <= 1e-4) continue;
            c /= Math.sqrt(ov * v);
            any = Math.max(any, (float) c);
            if (c > match && energy(in, 0, SPAN) < 6 * leak * leak * energy(out, k, SPAN)) match = (float) c;
        }
        hits = match > 0.9f ? hits + 1 : 0;
        follows = any > 0.85f ? follows + 1 : Math.max(0, follows - 4);
        steady = follows >= 25;
        return hits >= 3;
    }
}
