package com.projectx.iris.core.phy;

import com.projectx.iris.core.dsp.Fft;

/** Streaming normalised correlator that finds the start of frames in the audio stream. */
public final class Sync {
    public static final int BLOCK = 2048, OVERLAP = 2 * Waveform.SYM, STEP = BLOCK - OVERLAP;
    private final Fft fft = new Fft(BLOCK);
    private final float[][] tr = new float[3][BLOCK], ti = new float[3][BLOCK];
    private final float[] band = new float[BLOCK];

    public Sync(Waveform w) {
        for (int k = 0; k < BLOCK; k++) {
            double f = Math.min(k, BLOCK - k) * (double) Waveform.FS / BLOCK;
            band[k] = f >= 480 && f <= 2490 ? 1 : 0;
        }
        for (int s = 0; s < 3; s++) {
            float[] t = w.template(s);
            double e = 0;
            for (float v : t) e += v * v;
            for (int i = 0; i < t.length; i++) tr[s][i] = (float) (t[i] / Math.sqrt(e));
            fft.forward(tr[s], ti[s]);
        }
    }

    /**
     * Correlates x[off .. off+BLOCK) and writes STEP normalised magnitudes for each of the three templates;
     * out[s][i] belongs to a template starting at off+i.
     */
    public void correlate(float[] x, int off, float[][] out) {
        float[] a = new float[BLOCK], b = new float[BLOCK];
        System.arraycopy(x, off, a, 0, BLOCK);
        fft.forward(a, b);
        for (int k = 0; k < BLOCK; k++) { a[k] *= band[k] / BLOCK; b[k] *= band[k] / BLOCK; }
        float[] fr = a.clone(), fi = b.clone();
        fft.inverse(fr, fi);
        double[] e = new double[BLOCK + 1];
        for (int i = 0; i < BLOCK; i++) e[i + 1] = e[i] + fr[i] * fr[i];
        // the first two correlations are real, so one complex transform computes them together
        float[] cr = new float[BLOCK], ci = new float[BLOCK];
        for (int k = 0; k < BLOCK; k++) {
            float r0 = a[k] * tr[0][k] + b[k] * ti[0][k], i0 = b[k] * tr[0][k] - a[k] * ti[0][k];
            float r1 = a[k] * tr[1][k] + b[k] * ti[1][k], i1 = b[k] * tr[1][k] - a[k] * ti[1][k];
            cr[k] = r0 - i1; ci[k] = i0 + r1;
        }
        fft.inverse(cr, ci);
        float[] er = new float[BLOCK], ei = new float[BLOCK];
        for (int k = 0; k < BLOCK; k++) {
            er[k] = a[k] * tr[2][k] + b[k] * ti[2][k]; ei[k] = b[k] * tr[2][k] - a[k] * ti[2][k];
        }
        fft.inverse(er, ei);
        double floor = 1e-9 * OVERLAP;
        for (int i = 0; i < STEP; i++) {
            float g = (float) (1 / Math.sqrt(e[i + OVERLAP] - e[i] + floor));
            out[0][i] = Math.abs(cr[i]) * g;
            out[1][i] = Math.abs(ci[i]) * g;
            out[2][i] = Math.abs(er[i]) * g;
        }
    }
}
