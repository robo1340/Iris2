package com.projectx.iris.core.phy;

import com.projectx.iris.core.dsp.Fft;

import java.util.Arrays;

/**
 * Measures which tones two radios let through. One side plays two slow sweeps, the other one finds them in what it hears
 * and follows them, so that signal, noise and distortion are known separately for every frequency.
 *
 * <p>Works at 16 kHz, twice the rate of the modem, so that the limits of the radio show and not those of Iris.
 */
public final class ChirpTest {
    public static final int FS = 16000, FROM = 150, TO = 5000, SWEEP = 5 * FS;
    public static final int STEP = 25, FIRST = 200, POINTS = (4900 - FIRST) / STEP + 1;
    /** The band that the modem uses today, and its width. */
    public static final int BAND_LOW = 500, BAND_WIDTH = 1975;
    private static final int WIN = FS / 10;
    private static final double RATE = (TO - FROM) / 5.0;

    private ChirpTest() {}

    private static double phase(double t) { return 2 * Math.PI * (FROM * t + RATE * t * t / 2); }

    /** Two sweeps right after each other, peaks at +-1. */
    public static float[] signal() {
        float[] x = new float[2 * SWEEP];
        for (int i = 0; i < SWEEP; i++) {
            float v = (float) Math.sin(phase(i / (double) FS)) * Math.min(1, Math.min(i, SWEEP - 1 - i) / 160f);
            x[i] = v; x[SWEEP + i] = v;
        }
        return x;
    }

    /** Powers, summed over everything that was measured. */
    public static final class Result {
        public final double[] signal = new double[POINTS], noise = new double[POINTS], harmonics = new double[POINTS];
        public int chirps;
        /** Where the sweeps ended in the samples that were searched. */
        public int end;

        public void add(Result r) {
            for (int i = 0; i < POINTS; i++) { signal[i] += r.signal[i]; noise[i] += r.noise[i]; harmonics[i] += r.harmonics[i]; }
            chirps += r.chirps;
        }

        public static int hz(int i) { return FIRST + i * STEP; }
        private static double db(double p) { return 10 * Math.log10(Math.max(p, 1e-14)); }
        private double smooth(double[] p, int i) { double s = 0; int n = 0; for (int k = Math.max(0, i - 1); k <= Math.min(POINTS - 1, i + 1); k++) { s += p[k]; n++; } return s / n; }

        /** Middle of the values between 500 and 2500 Hz; everything is shown relative to it. */
        public double reference() {
            int a = (500 - FIRST) / STEP, b = (2500 - FIRST) / STEP;
            double[] v = Arrays.copyOfRange(signal, a, b + 1);
            Arrays.sort(v);
            return db(v[v.length / 2]);
        }
        public double signalDb(int i) { return db(smooth(signal, i)) - reference(); }
        public double noiseDb(int i) { return db(smooth(noise, i)) - reference(); }
        /** Level of the received tone in relation to full scale. */
        public double level() { return reference() - db(chirps * 0.5); }

        /** Lowest and highest frequency around the middle of the voice band that are at most so many dB down. */
        public int[] edges(double down) {
            int m = (1000 - FIRST) / STEP;
            for (int i = m; i <= (2000 - FIRST) / STEP; i++) if (signalDb(i) > signalDb(m)) m = i;
            int a = m, b = m;
            while (a > 0 && signalDb(a - 1) >= -down) a--;
            while (b < POINTS - 1 && signalDb(b + 1) >= -down) b++;
            return new int[]{hz(a), hz(b)};
        }

        /** Share of the received tone that has turned into overtones, 300 to 1200 Hz, in percent. */
        public double distortion() {
            double h = 0, s = 0;
            for (int i = (300 - FIRST) / STEP; i <= (1200 - FIRST) / STEP; i++) { h += harmonics[i]; s += signal[i]; }
            return 100 * Math.sqrt(h / Math.max(s, 1e-14));
        }

        private double capacity(int low, double scale) {
            double c = 0; int n = 0;
            for (int f = low; f <= low + BAND_WIDTH; f += STEP, n++) {
                int i = (f - FIRST) / STEP;
                c += Math.log(1 + scale * smooth(signal, i) / Math.max(smooth(noise, i), 1e-14));
            }
            return c / n;
        }

        /**
         * How many dB another place for a band of the same width would be better (or worse), for a link that is weak:
         * the signal is scaled down until today's band has 5 dB on average.
         */
        public double gain(int low) {
            double lo = 1e-12, hi = 1e3, want = Math.log(1 + Math.pow(10, 0.5));
            for (int i = 0; i < 80; i++) { double m = Math.sqrt(lo * hi); if (capacity(BAND_LOW, m) < want) lo = m; else hi = m; }
            return 10 * Math.log10((Math.exp(capacity(low, lo)) - 1) / (Math.exp(capacity(BAND_LOW, lo)) - 1));
        }

        /** Lower end of the best place for a band as wide as today's. */
        public int best() {
            int b = BAND_LOW;
            double g = 0;
            for (int f = FIRST; f + BAND_WIDTH <= hz(POINTS - 1); f += STEP) { double v = gain(f); if (v > g + 0.01) { g = v; b = f; } }
            return b;
        }
    }

    private static float[][] spectrum; // of one sweep, conjugated
    private static Fft fft;

    /** Looks for the two sweeps in the last n samples of x. Returns null when they are not (completely) in there. */
    public static synchronized Result analyze(float[] x, int n) {
        if (n < 2 * SWEEP + FS / 10) return null;
        int size = Integer.highestOneBit(n - 1) << 1; // enough, because only places are looked at from which a whole sweep still fits in
        if (fft == null || fft.n != size) {
            fft = new Fft(size);
            float[] re = new float[size], im = new float[size];
            System.arraycopy(signal(), 0, re, 0, SWEEP);
            fft.forward(re, im);
            for (int i = 0; i < size; i++) im[i] = -im[i];
            spectrum = new float[][]{re, im};
        }
        // The analytic correlation, so that a phase shift in the radio does no harm.
        float[] re = Arrays.copyOf(Arrays.copyOf(x, n), size), im = new float[size];
        double e = 0;
        fft.forward(re, im);
        for (int i = 0; i < size; i++) {
            float a = re[i], b = im[i], c = spectrum[0][i], d = spectrum[1][i];
            float k = i > 0 && i < size / 2 ? 2 : 0;
            re[i] = (a * c - b * d) * k; im[i] = (a * d + b * c) * k;
        }
        fft.inverse(re, im);
        int at = -1;
        double best = 0;
        for (int i = 0; i + 2 * SWEEP <= n; i++) {
            double a = Math.hypot(re[i], im[i]) , b = Math.hypot(re[i + SWEEP], im[i + SWEEP]);
            double v = Math.min(a, b);
            if (v > best) { best = v; at = i; }
        }
        if (at < 0) return null;
        for (int i = at; i < at + 2 * SWEEP; i++) e += x[i] * (double) x[i];
        double match = best / size / Math.sqrt(e / 2 * SWEEP / 2); // 1 = nothing but the sweep
        if (match < 0.12) return null;
        Result r = new Result();
        for (int i = 0; i < POINTS; i++) {
            int f = Result.hz(i);
            r.signal[i] = power(x, at, f, 1) + power(x, at + SWEEP, f, 1);
            for (int o = 2; o <= 3; o++) // a click or a burst of noise hits only one of the two sweeps
                if (o * f < FS / 2 - 500) r.harmonics[i] += 2 * Math.min(power(x, at, f, o), power(x, at + SWEEP, f, o));
        }
        noise(x, at, r);
        r.chirps = 2;
        r.end = at + 2 * SWEEP;
        return r;
    }

    private static final float[] HANN = new float[WIN];
    private static double hannSum;
    static { for (int i = 0; i < WIN; i++) { HANN[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * (i + 0.5) / WIN)); hannSum += HANN[i]; } }

    /** Power of the sweep (order 1) or of an overtone while the sweep passes f. */
    private static double power(float[] x, int start, int f, int order) {
        int c = (int) ((f - FROM) / RATE * FS) - WIN / 2;
        double a = 0, b = 0;
        for (int i = 0; i < WIN; i++) {
            int k = start + c + i;
            if (k < 0 || k >= x.length) continue;
            double p = order * phase((c + i) / (double) FS), v = x[k] * HANN[i];
            a += v * Math.cos(p); b += v * Math.sin(p);
        }
        double amp = 2 * Math.sqrt(a * a + b * b) / hannSum;
        return amp * amp / 2;
    }

    /** The noise at a frequency is what is there while the sweep and its overtones are somewhere else. */
    private static void noise(float[] x, int start, Result r) {
        int hop = WIN / 2, slots = 2 * SWEEP / hop - 1;
        Fft t = new Fft(2048);
        float[] re = new float[2048], im = new float[2048];
        double[][] p = new double[POINTS][slots];
        int[] n = new int[POINTS];
        for (int s = 0; s < slots; s++) {
            int o = s * hop;
            if (o < SWEEP && o + WIN > SWEEP) continue; // from one sweep to the next
            Arrays.fill(re, 0); Arrays.fill(im, 0);
            for (int i = 0; i < WIN && start + o + i < x.length; i++) re[i] = x[start + o + i] * HANN[i];
            t.forward(re, im);
            double now = FROM + RATE * ((o % SWEEP) + WIN / 2) / FS;
            for (int i = 0; i < POINTS; i++) {
                int f = Result.hz(i);
                boolean free = true;
                for (int m = 1; m <= 6; m++) if (Math.abs(f - m * now) < 150 + 60 * m) free = false;
                if (!free) continue;
                int b = Math.round(f * 2048f / FS);
                double amp = 2 * Math.sqrt(re[b] * re[b] + im[b] * im[b]) / hannSum;
                p[i][n[i]++] = amp * amp / 2;
            }
        }
        for (int i = 0; i < POINTS; i++) {
            Arrays.sort(p[i], 0, n[i]);
            double v = n[i] == 0 ? 0 : p[i][n[i] / 2] / Math.log(2); // from the median to the mean; clicks do not spoil it
            r.noise[i] = 2 * v; // two sweeps were summed as well
            r.signal[i] = Math.max(0, r.signal[i] - r.noise[i]);
            r.harmonics[i] = Math.max(0, r.harmonics[i] - 2 * r.noise[i]);
        }
    }
}
