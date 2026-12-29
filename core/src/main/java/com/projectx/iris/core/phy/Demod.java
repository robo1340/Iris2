package com.projectx.iris.core.phy;

import static com.projectx.iris.core.phy.Waveform.*;

/**
 * Demodulates one frame whose start is known. Usage: construct, {@link #header()}, then {@link #payload}.
 * The audio channel of an FM radio does not fade in amplitude; it gets noisy instead. So the channel response is
 * averaged over every pilot in the frame, while the noise level is estimated separately for every symbol.
 */
public final class Demod {
    private final Waveform w;
    private final float[] x;
    private final int start;
    private final float[] hr = new float[M], hi = new float[M];
    private double tau0, tauSlope; // timing offset in samples = tau0 + tauSlope * symbol
    private float n0 = 1, sig = 1;
    /** Signal to noise ratio averaged over the pilots, in dB. */
    public float snrDb;
    /** Audio clock difference between the two phones in parts per million. */
    public float ppm;

    /** @param start index in x of the first sample of pilot A (its cyclic prefix) */
    public Demod(Waveform w, float[] x, int start) { this.w = w; this.x = x; this.start = start; }

    private void spectrum(int s, float[] re, float[] im) {
        float[] a = new float[N], b = new float[N];
        int o = start + s * SYM + WIN;
        for (int i = 0; i < N; i++) { int p = o + i; a[i] = p >= 0 && p < x.length ? x[p] : 0; }
        w.fft.forward(a, b);
        System.arraycopy(a, K0, re, 0, M);
        System.arraycopy(b, K0, im, 0, M);
    }

    /** Channel estimation from the pilots at symbol indexes sy, with pilot types ty. */
    private void estimate(int[] sy, int[] ty) {
        int np = sy.length;
        float[][] pr = new float[np][M], pi = new float[np][M];
        double[] wt = new double[np];
        for (int p = 0; p < np; p++) {
            float[] a = new float[M], b = new float[M];
            spectrum(sy[p], a, b);
            float[] cr = w.zr[ty[p]], ci = w.zi[ty[p]];
            for (int k = 0; k < M; k++) {
                pr[p][k] = a[k] * cr[k] + b[k] * ci[k];
                pi[p][k] = b[k] * cr[k] - a[k] * ci[k];
            }
            wt[p] = quality(pr[p], pi[p]);
        }
        tau0 = 0; tauSlope = 0;
        double[] t = new double[np];
        for (int pass = 0; pass < 3; pass++) {
            float[] ar = new float[M], ai = new float[M];
            double ws = 0;
            for (int p = 0; p < np; p++) {
                ws += wt[p];
                for (int k = 0; k < M; k++) {
                    double ph = 2 * Math.PI * (K0 + k) * (tau0 + tauSlope * sy[p]) / N;
                    float c = (float) (wt[p] * Math.cos(ph)), s = (float) (wt[p] * Math.sin(ph));
                    ar[k] += pr[p][k] * c - pi[p][k] * s;
                    ai[k] += pr[p][k] * s + pi[p][k] * c;
                }
            }
            for (int k = 0; k < M; k++) { ar[k] /= ws; ai[k] /= ws; }
            smooth(ar, ai, hr, hi);
            if (pass == 2) break;
            // timing of every pilot relative to the average, then a weighted straight line
            double sw = 0, sx = 0, sy1 = 0, sxx = 0, sxy = 0;
            for (int p = 0; p < np; p++) {
                t[p] = delay(pr[p], pi[p], tau0 + tauSlope * sy[p], pass == 0 ? 2.0 : 0.6);
                double q = wt[p];
                sw += q; sx += q * sy[p]; sy1 += q * t[p]; sxx += q * sy[p] * sy[p]; sxy += q * sy[p] * t[p];
            }
            double den = sw * sxx - sx * sx;
            double slope = den > 1e-9 * sw * sw ? (sw * sxy - sx * sy1) / den : 0;
            double lim = 400e-6 * SYM; // sound cards are never worse than this
            slope = Math.max(-lim, Math.min(lim, slope));
            tauSlope = slope;
            tau0 = (sy1 - slope * sx) / sw;
        }
        double e = 0, s = 0, cnt = 0;
        for (int p = 0; p < np; p++) for (int k = 0; k < M; k++) {
            double ph = 2 * Math.PI * (K0 + k) * (tau0 + tauSlope * sy[p]) / N;
            double c = Math.cos(ph), q = Math.sin(ph);
            double dr = pr[p][k] * c - pi[p][k] * q - hr[k], di = pr[p][k] * q + pi[p][k] * c - hi[k];
            e += dr * dr + di * di; cnt++;
        }
        for (int k = 0; k < M; k++) s += hr[k] * hr[k] + hi[k] * hi[k];
        sig = (float) (s / M);
        n0 = (float) Math.max(e / cnt, 1e-4 * sig);
        snrDb = (float) (10 * Math.log10(sig / n0));
        ppm = (float) (tauSlope / SYM * 1e6);
    }

    /** Inverse noise power of a pilot, from how rough its (normally smooth) frequency response looks. */
    private static double quality(float[] r, float[] i) {
        double e = 0, s = 0;
        for (int k = 1; k < M - 1; k++) {
            double a = r[k] - 0.5 * (r[k - 1] + r[k + 1]), b = i[k] - 0.5 * (i[k - 1] + i[k + 1]);
            e += a * a + b * b;
            s += r[k] * r[k] + i[k] * i[k];
        }
        return s == 0 ? 1e-9 : 1 / (e / s + 0.02); // amplitude is constant, so relative noise is what counts
    }

    private double delay(float[] r, float[] i, double centre, double range) {
        double best = -1, bt = centre;
        for (double t = centre - range; t <= centre + range; t += 0.05) {
            double cs = Math.cos(2 * Math.PI * t / N), sn = Math.sin(2 * Math.PI * t / N);
            double c = Math.cos(2 * Math.PI * K0 * t / N), s = Math.sin(2 * Math.PI * K0 * t / N), m = 0;
            for (int k = 0; k < M; k++) {
                double a = r[k] * hr[k] + i[k] * hi[k], b = i[k] * hr[k] - r[k] * hi[k];
                m += a * c - b * s;
                double n = c * cs - s * sn; s = s * cs + c * sn; c = n;
            }
            if (m > best) { best = m; bt = t; }
        }
        return bt;
    }

    /** 5-tap smoothing across carriers after taking out the bulk delay. */
    private static void smooth(float[] r, float[] i, float[] or, float[] oi) {
        double a = 0, b = 0;
        for (int k = 1; k < M; k++) { a += r[k] * r[k - 1] + i[k] * i[k - 1]; b += i[k] * r[k - 1] - r[k] * i[k - 1]; }
        double ph = Math.atan2(b, a);
        float[] h = {0.12f, 0.24f, 0.28f, 0.24f, 0.12f};
        for (int k = 0; k < M; k++) {
            double sr = 0, si = 0, sw = 0;
            for (int j = -2; j <= 2; j++) {
                int q = k + j;
                if (q < 0 || q >= M) continue;
                double c = Math.cos(-ph * j), s = Math.sin(-ph * j);
                sr += h[j + 2] * (r[q] * c - i[q] * s);
                si += h[j + 2] * (r[q] * s + i[q] * c);
                sw += h[j + 2];
            }
            or[k] = (float) (sr / sw); oi[k] = (float) (si / sw);
        }
    }

    private void symbolLlr(int s, int bps, float[] out, int off) {
        float[] a = new float[M], b = new float[M];
        spectrum(s, a, b);
        double tau = tau0 + tauSlope * s, bias = 0;
        for (int k = 0; k < M; k++) {
            double ph = 2 * Math.PI * (K0 + k) * tau / N;
            float c = (float) Math.cos(ph), q = (float) Math.sin(ph);
            float yr = a[k] * c - b[k] * q, yi = a[k] * q + b[k] * c;
            float p = hr[k] * hr[k] + hi[k] * hi[k], g = 1 / (p + n0);
            a[k] = (yr * hr[k] + yi * hi[k]) * g;
            b[k] = (yi * hr[k] - yr * hi[k]) * g;
            bias += p * g;
        }
        float u = (float) (M / bias);
        if (w.spread) { w.dft.inverse(a, b); u /= 8; }
        else {
            for (int k = 0; k < M; k++) { float p = hr[k] * hr[k] + hi[k] * hi[k], g = (p + n0) / p * (1 / u); a[k] *= g; b[k] *= g; }
        }
        for (int k = 0; k < M; k++) { a[k] *= u; b[k] *= u; }
        double var = noise(a, b, bps);
        for (int m = 0; m < M; m++) {
            double v = var;
            if (!w.spread) v *= sig / Math.max(1e-9f, hr[m] * hr[m] + hi[m] * hi[m]);
            llr(a[m], b[m], v, bps, out, off + m * bps);
        }
    }

    /**
     * Max-log LLRs under a heavy-tailed (Student-t) noise model. Discriminator noise of an FM receiver comes as
     * clicks, and a gaussian model puts far too much trust in the samples that a click has hit.
     */
    private static void llr(float yr, float yi, double v, int bps, float[] out, int o) {
        int side = bps == 2 ? 2 : 4;
        double iv = 1 / (NU * v);
        double[][] best = new double[bps][2];
        for (double[] q : best) { q[0] = -1e30; q[1] = -1e30; }
        for (int i = 0; i < side; i++) for (int q = 0; q < side; q++) {
            double dr = yr - point(i, bps), di = yi - point(q, bps);
            double m = -(NU / 2 + 1) * Math.log1p((dr * dr + di * di) * iv);
            for (int b = 0; b < bps; b++) {
                int bit = (b & 1) == 0 ? i >> (b >> 1) & 1 : q >> (b >> 1) & 1;
                if (m > best[b][bit]) best[b][bit] = m;
            }
        }
        for (int b = 0; b < bps; b++) out[o + b] = (float) (best[b][0] - best[b][1]);
    }

    /** Amplitude for sign bit (bit 0) and, for 16-QAM, magnitude bit (bit 1). */
    private static double point(int i, int bps) {
        double s = (i & 1) == 0 ? 1 : -1;
        return bps == 2 ? s * 0.70710678 : s * ((i & 2) == 0 ? 0.31622777 : 0.9486833);
    }

    /** Degrees of freedom of the noise model; 1 (Cauchy) was best in simulation, 1000 would be gaussian. */
    private static final double NU = 1;

    /** Maximum likelihood noise power (per complex sample) of one symbol with known signal amplitude. */
    private static double noise(float[] a, float[] b, int bps) {
        double best = -1e30, bv = 1;
        for (int g = -28; g <= 12; g++) {
            double v = Math.pow(10, g * 0.1), iv = 1 / v, l = -M * Math.log(v);
            if (bps == 2) for (int m = 0; m < M; m++) l += like2(a[m], iv) + like2(b[m], iv);
            else for (int m = 0; m < M; m++) l += like4(a[m], iv) + like4(b[m], iv);
            if (l > best) { best = l; bv = v; }
        }
        return bv;
    }

    private static double like2(float y, double iv) {
        double d = Math.abs(y) - 0.70710678;
        return -d * d * iv + Math.log1p(Math.exp(-2.828427 * Math.abs(y) * iv));
    }

    private static double like4(float y, double iv) {
        double ay = Math.abs(y), d1 = ay - 0.31622777, d3 = ay - 0.9486833, m = Math.min(d1 * d1, d3 * d3);
        return -m * iv + Math.log(Math.exp((m - d1 * d1) * iv) + Math.exp((m - d3 * d3) * iv)
            + Math.exp((m - (ay + 0.31622777) * (ay + 0.31622777)) * iv) + Math.exp((m - (ay + 0.9486833) * (ay + 0.9486833)) * iv));
    }

    /** Header LLRs. Needs samples up to the end of pilot D. */
    public float[] header() {
        estimate(new int[]{0, 1, 2 + HEADER_SYMS, 3 + HEADER_SYMS}, new int[]{0, 1, 2, 3});
        float[] l = new float[HEADER_SYMS * M * 2];
        for (int s = 0; s < HEADER_SYMS; s++) symbolLlr(2 + s, 2, l, s * M * 2);
        return l;
    }

    /** Header LLRs from a trailer; this Demod must have been created with the start of pilot E. */
    public float[] trailerHeader() {
        estimate(new int[]{0, 1}, new int[]{5, 6});
        float[] l = new float[HEADER_SYMS * M * 2];
        for (int s = 0; s < HEADER_SYMS; s++) symbolLlr(2 + s, 2, l, s * M * 2);
        return l;
    }

    /** Payload LLRs for the given number of data symbols. */
    public float[] payload(int dataSyms, int bps, boolean trailer) {
        int air = withRefs(dataSyms), nr = air - dataSyms, r = 4;
        int[] sy = new int[4 + nr + (trailer ? 2 : 0)], ty = new int[sy.length];
        sy[1] = 1; sy[2] = 2 + HEADER_SYMS; sy[3] = 3 + HEADER_SYMS;
        ty[1] = 1; ty[2] = 2; ty[3] = 3;
        for (int s = 0; s < air; s++) if (isRef(s)) { sy[r] = FIRST_DATA + s; ty[r++] = 4; }
        if (trailer) for (int e = 0; e < 2; e++) { sy[r] = FIRST_DATA + air + e; ty[r++] = 5 + e; }
        estimate(sy, ty);
        float[] l = new float[dataSyms * M * bps];
        for (int s = 0, d = 0; s < air; s++) if (!isRef(s)) symbolLlr(FIRST_DATA + s, bps, l, M * bps * d++);
        return l;
    }
}
