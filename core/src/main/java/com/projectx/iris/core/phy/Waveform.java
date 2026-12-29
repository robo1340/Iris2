package com.projectx.iris.core.phy;

import com.projectx.iris.core.dsp.Fft;

/**
 * Audio waveform numerology and modulation.
 *
 * <p>64 sub-carriers spaced 31.25 Hz between 500 and 2470 Hz, 32 ms symbols with a 4 ms cyclic prefix. Data is
 * DFT-spread before mapping (the scheme LTE phones use to transmit), which keeps the peaks low so that a cheap
 * radio's microphone limiter does not crush the signal.
 *
 * <pre>
 * lead-in | A B | header x8 | C D | data x8 | ref | data x8 | ref | ...  [ E F | header x8 ]
 * </pre>
 * The bracketed trailer is only sent in slow mode. It repeats the header, so a fade at the start of the frame does not
 * lose it: the receiver keeps the audio and works backwards from the trailer.
 */
public final class Waveform {
    public static final int FS = 8000, N = 256, CP = 32, SYM = N + CP, M = 64, K0 = 16;
    public static final int HEADER_SYMS = 8, FIRST_DATA = 2 + HEADER_SYMS + 2, REF_EVERY = 8, TRAILER = 2 + HEADER_SYMS;
    /** Start of the window inside the cyclic prefix, leaves room for early and late echoes / filter ringing. */
    static final int WIN = CP - 12;

    /** Tunables. The defaults are what the simulations selected; the simulator overrides them. */
    public boolean spread = true;
    public float tiltDbPerOct = 0f;
    public float clip = 1.5f;

    final Fft fft = new Fft(N), dft = new Fft(M);
    final float[][] zr = new float[7][M], zi = new float[7][M]; // A B C D REF E F
    final float[] tilt = new float[M];

    public Waveform() { init(); }

    public void init() {
        int[] roots = {25, 39, 11, 53, 31, 19, 45};
        for (int s = 0; s < 7; s++) for (int k = 0; k < M; k++) {
            double ph = -Math.PI * ((long) roots[s] * k * k % (2 * M)) / M;
            zr[s][k] = (float) Math.cos(ph);
            zi[s][k] = (float) Math.sin(ph);
        }
        double p = 0;
        for (int k = 0; k < M; k++) {
            tilt[k] = (float) Math.pow((K0 + k) * 31.25 / 1200, tiltDbPerOct / 6.0206);
            p += tilt[k] * tilt[k];
        }
        for (int k = 0; k < M; k++) tilt[k] /= (float) Math.sqrt(p / M);
    }

    /** Is the given payload-relative symbol a reference symbol? */
    static boolean isRef(int s) { return s % (REF_EVERY + 1) == REF_EVERY; }

    /** Symbols on air for a number of data symbols (adds the reference symbols). */
    public static int withRefs(int data) { return data == 0 ? 0 : data + (data - 1) / REF_EVERY; }

    /** Writes one symbol with cyclic prefix at offset o. re/im hold M carrier values. */
    void symbol(float[] re, float[] im, float[] out, int o) {
        float[] a = new float[N], b = new float[N];
        for (int k = 0; k < M; k++) {
            a[K0 + k] = re[k] * tilt[k]; b[K0 + k] = im[k] * tilt[k];
            a[N - K0 - k] = a[K0 + k]; b[N - K0 - k] = -b[K0 + k];
        }
        fft.inverse(a, b);
        for (int i = 0; i < SYM; i++) out[o + i] = a[(i + N - CP) % N];
    }

    void pilot(int which, float[] out, int o) { symbol(zr[which], zi[which], out, o); }

    /** Maps interleaved bits onto M constellation points (unit power) and spreads them. */
    void data(byte[] bits, int off, int bps, float[] re, float[] im) {
        for (int m = 0; m < M; m++) {
            int b = off + m * bps;
            re[m] = level(bits, b, bps); im[m] = level(bits, b + 1, bps);
        }
        if (spread) {
            dft.forward(re, im);
            for (int m = 0; m < M; m++) { re[m] /= 8; im[m] /= 8; }
        }
    }

    private static float level(byte[] bits, int b, int bps) {
        float s = bits[b] == 0 ? 1 : -1;
        if (bps == 2) return s * 0.70710678f;
        return s * (bits[b + 2] == 0 ? 0.31622777f : 0.9486833f); // 16-QAM, Gray
    }

    /**
     * Builds the complete transmission.
     * @param leadMs tone that keys VOX and opens the far squelch
     */
    public float[] modulate(byte[] headerBits, byte[] dataBits, int bps, int leadMs, boolean trailer) {
        int nd = dataBits == null ? 0 : dataBits.length / (M * bps);
        int air = withRefs(nd);
        int lead = FS * leadMs / 1000;
        float[] x = new float[lead + SYM * (FIRST_DATA + air + (trailer ? TRAILER : 0)) + FS / 50];
        int o = lead;
        pilot(0, x, o); o += SYM;
        pilot(1, x, o); o += SYM;
        float[] re = new float[M], im = new float[M];
        for (int s = 0; s < HEADER_SYMS; s++, o += SYM) { data(headerBits, s * M * 2, 2, re, im); symbol(re, im, x, o); }
        pilot(2, x, o); o += SYM;
        pilot(3, x, o); o += SYM;
        for (int s = 0, d = 0; s < air; s++, o += SYM) {
            if (isRef(s)) pilot(4, x, o);
            else { data(dataBits, d * M * bps, bps, re, im); symbol(re, im, x, o); d++; }
        }
        if (trailer) {
            pilot(5, x, o); o += SYM;
            pilot(6, x, o); o += SYM;
            for (int s = 0; s < HEADER_SYMS; s++, o += SYM) { data(headerBits, s * M * 2, 2, re, im); symbol(re, im, x, o); }
        }
        double p = 0;
        for (int i = lead; i < o; i++) p += x[i] * x[i];
        float rms = (float) Math.sqrt(p / (o - lead));
        // Lead-in: repeats of pilot A. It occupies the whole voice band, so tone decoders and AGC settle on it.
        // It is reversed in time so that it can never be mistaken for the real start of a frame.
        float[] pa = new float[SYM];
        pilot(0, pa, 0);
        for (int i = 0; i < lead; i++) x[i] = pa[CP + N - 1 - i % N] * Math.min(1f, i / 80f);
        float lim = clip * rms;
        for (int i = 0; i < x.length; i++) x[i] = Math.max(-lim, Math.min(lim, x[i])) / lim;
        return x;
    }

    /** Correlation template: pilots A+B (0), C+D (1) or E+F (2). */
    float[] template(int which) {
        float[] t = new float[2 * SYM];
        int p = which == 2 ? 5 : 2 * which;
        pilot(p, t, 0);
        pilot(p + 1, t, SYM);
        return t;
    }
}
