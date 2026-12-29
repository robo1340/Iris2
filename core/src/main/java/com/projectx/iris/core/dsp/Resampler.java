package com.projectx.iris.core.dsp;

/** Streaming sample rate converter (polyphase windowed sinc) for any pair of integer rates. */
public final class Resampler {
    private final int up, down, taps;
    private final float[][] h; // [phase][tap]
    private final float[] hist;
    private int fill;
    private long phase; // position of the next output inside the history, in 1/up input samples

    public Resampler(int inRate, int outRate) {
        int g = gcd(inRate, outRate);
        up = outRate / g; down = inRate / g;
        double cut = 0.46 * Math.min(1.0, outRate / (double) inRate); // relative to the input rate
        int half = (int) Math.ceil(8 / (2 * cut));
        taps = 2 * half;
        h = new float[up][taps];
        for (int p = 0; p < up; p++) {
            double sum = 0;
            for (int i = 0; i < taps; i++) {
                double t = i - half + 1 - p / (double) up, x = 2 * cut * t;
                double w = 0.5 + 0.5 * Math.cos(Math.PI * Math.max(-1, Math.min(1, t / half)));
                double v = (Math.abs(x) < 1e-9 ? 1 : Math.sin(Math.PI * x) / (Math.PI * x)) * w;
                h[p][i] = (float) v; sum += v;
            }
            for (int i = 0; i < taps; i++) h[p][i] /= sum;
        }
        hist = new float[taps + 8192];
        fill = half - 1; // zero history, so output is aligned with input
    }

    private static int gcd(int a, int b) { return b == 0 ? a : gcd(b, a % b); }

    /** Largest number of output samples that {@code n} input samples can produce. */
    public int maxOut(int n) { return (int) ((long) n * up / down) + 2; }

    /** Converts n samples (at most 8192 per call); returns how many were written to out. */
    public int process(float[] in, int n, float[] out) {
        System.arraycopy(in, 0, hist, fill, n);
        fill += n;
        int o = 0;
        while (true) {
            int i = (int) (phase / up), p = (int) (phase % up);
            if (i + taps > fill) break;
            float[] c = h[p];
            float s = 0;
            for (int k = 0; k < taps; k++) s += c[k] * hist[i + k];
            out[o++] = s;
            phase += down;
        }
        int drop = (int) Math.min(phase / up, fill);
        System.arraycopy(hist, drop, hist, 0, fill - drop);
        fill -= drop;
        phase -= (long) drop * up;
        return o;
    }
}
