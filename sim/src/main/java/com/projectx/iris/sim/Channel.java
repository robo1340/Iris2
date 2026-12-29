package com.projectx.iris.sim;

import java.util.Random;

/**
 * Phone audio -> radio microphone input -> FM -> fading + noise -> discriminator -> speaker audio -> phone audio.
 * The RF part really is simulated as FM at 48 kHz, so threshold effect, clicks and noise bursts in fades come out
 * by themselves instead of being assumed.
 */
public final class Channel {
    public double cnrDb = 20;      // mean carrier to noise ratio in the IF bandwidth
    public double doppler = 2;     // Hz, 0 = no fading
    public double ricianK = 0;     // linear line-of-sight to scatter ratio
    public double deviation = 2500, ifHalfBw = 5500;
    public double drive = 1.0;     // microphone level: 1 = peaks just reach full deviation at 1 kHz
    public double ppm = 0;
    public double voxMs = 250;     // start of the transmission lost to VOX and squelch
    public double rxGain = 0.3;    // speaker level into the phone, hard clip at 1
    static final int UP = 6;
    static final double FA = 48000;

    static float[] lowpass(int taps, double fc, double fs) {
        float[] h = new float[taps];
        double s = 0;
        for (int i = 0; i < taps; i++) {
            double t = i - (taps - 1) / 2.0, x = 2 * fc / fs * t;
            double v = (x == 0 ? 1 : Math.sin(Math.PI * x) / (Math.PI * x)) * (0.54 - 0.46 * Math.cos(2 * Math.PI * i / (taps - 1)));
            h[i] = (float) v; s += v;
        }
        for (int i = 0; i < taps; i++) h[i] /= s;
        return h;
    }
    private static final float[] INTERP = lowpass(97, 3700, FA);

    /** Butterworth biquads, direct form. */
    static void biquad(double[] x, double f, double q, boolean high) {
        double w = 2 * Math.PI * f / FA, al = Math.sin(w) / (2 * q), c = Math.cos(w), a0 = 1 + al;
        double b0 = (high ? 1 + c : 1 - c) / 2 / a0, b1 = (high ? -(1 + c) : 1 - c) / a0, a1 = -2 * c / a0, a2 = (1 - al) / a0;
        double x1 = 0, x2 = 0, y1 = 0, y2 = 0;
        for (int i = 0; i < x.length; i++) {
            double y = b0 * x[i] + b1 * x1 + b0 * x2 - a1 * y1 - a2 * y2;
            x2 = x1; x1 = x[i]; y2 = y1; y1 = y; x[i] = y;
        }
    }

    private long rng = 88172645463325252L;
    private double spare = Double.NaN;
    /** Fast polar gaussian generator. */
    private double gauss() {
        if (spare == spare) { double g = spare; spare = Double.NaN; return g; }
        double u, v, q;
        do {
            rng ^= rng << 13; rng ^= rng >>> 7; rng ^= rng << 17;
            u = (int) rng / 2147483648.0; v = (int) (rng >> 32) / 2147483648.0;
            q = u * u + v * v;
        } while (q >= 1 || q == 0);
        q = Math.sqrt(-2 * Math.log(q) / q);
        spare = v * q;
        return u * q;
    }

    /** in: audio at 8 kHz with |x| <= 1. Returns 8 kHz audio with preMs of open-squelch noise before it. */
    public float[] run(float[] in, int preMs, int postMs, Random r) {
        rng = r.nextLong() | 1; spare = Double.NaN;
        int n8 = in.length + 8 * (preMs + postMs), n = n8 * UP, on = 8 * preMs * UP, off = on + in.length * UP;
        double[] a = new double[n];
        for (int i = 0; i < in.length; i++) {
            float v = in[i] * UP;
            int o = on + i * UP - 48;
            for (int j = 0; j < 97; j++) if (o + j >= 0 && o + j < n) a[o + j] += v * INTERP[j];
        }
        // transmitter: high pass, pre-emphasis (0 dB at 1 kHz), limiter, splatter filter
        biquad(a, 300, 0.707, true);
        double pe = Math.exp(-2 * Math.PI * 300 / FA), g1k = Math.hypot(1 - pe * Math.cos(2 * Math.PI / 48), pe * Math.sin(2 * Math.PI / 48));
        double prev = 0;
        for (int i = 0; i < n; i++) {
            double v = (a[i] - pe * prev) / g1k * drive;
            prev = a[i];
            a[i] = Math.max(-1, Math.min(1, v));
        }
        biquad(a, 3000, 0.54, false); biquad(a, 3000, 1.31, false);
        // FM, fading, noise
        double[] ph = new double[16], fd = new double[16], ph2 = new double[16];
        for (int k = 0; k < 16; k++) {
            ph[k] = 2 * Math.PI * r.nextDouble(); ph2[k] = 2 * Math.PI * r.nextDouble();
            fd[k] = 2 * Math.PI * doppler * Math.cos(2 * Math.PI * (k + r.nextDouble()) / 16) / FA;
        }
        double nb = 2 * ifHalfBw / FA, sn = Math.sqrt(0.5 * Math.pow(10, -cnrDb / 10) / nb);
        double los = Math.sqrt(ricianK / (1 + ricianK)), sc = Math.sqrt(1 / (1 + ricianK) / 16);
        int voxOn = on + (int) (voxMs * 48);
        float[] zr = new float[n], zi = new float[n];
        double p = 0, fr = 1, fi = 0;
        for (int i = 0; i < n; i++) {
            if (doppler > 0 && i % 24 == 0) {
                fr = los; fi = 0;
                for (int k = 0; k < 16; k++) { double t = fd[k] * i + ph[k]; fr += sc * Math.cos(t); fi += sc * Math.sin(t); }
            }
            p += 2 * Math.PI * deviation * a[i] / FA;
            double c = Math.cos(p), s = Math.sin(p);
            boolean tx = i >= voxOn && i < off;
            zr[i] = (float) ((tx ? c * fr - s * fi : 0) + sn * gauss());
            zi[i] = (float) ((tx ? c * fi + s * fr : 0) + sn * gauss());
        }
        float[] h = lowpass(61, ifHalfBw, FA);
        double[] d = new double[n];
        double qr = 1e-9, qi = 0;
        for (int i = 60; i < n; i++) {
            float yr = 0, yi = 0;
            for (int j = 0; j < 61; j++) { yr += h[j] * zr[i - j]; yi += h[j] * zi[i - j]; }
            d[i] = Math.atan2(yi * qr - yr * qi, yr * qr + yi * qi) * FA / (2 * Math.PI * deviation);
            qr = yr; qi = yi;
        }
        // receiver audio: de-emphasis, 300-3000 Hz band pass, volume, clipping in the phone
        double y = 0;
        for (int i = 0; i < n; i++) { y = pe * y + d[i] * g1k; d[i] = y; }
        biquad(d, 300, 0.707, true); biquad(d, 3000, 0.54, false); biquad(d, 3000, 1.31, false);
        float[] out = new float[(int) (n8 / (1 + ppm * 1e-6)) - 2];
        double frac = r.nextDouble();
        for (int i = 0; i < out.length; i++) {
            double t = (i + frac) * UP * (1 + ppm * 1e-6);
            int j = (int) t;
            double v = d[j] + (t - j) * (d[j + 1] - d[j]);
            out[i] = (float) Math.max(-1, Math.min(1, v * rxGain));
        }
        return out;
    }
}
