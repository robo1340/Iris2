package com.projectx.iris.core.dsp;

/** Small in-place radix-2 complex FFT with pre-computed tables. Not thread safe-critical: tables are read only. */
public final class Fft {
    public final int n;
    private final int[] rev;
    private final float[] cos, sin;

    public Fft(int n) {
        if (Integer.bitCount(n) != 1) throw new IllegalArgumentException("size must be a power of two");
        this.n = n;
        rev = new int[n];
        int bits = Integer.numberOfTrailingZeros(n);
        for (int i = 0; i < n; i++) rev[i] = bits == 0 ? 0 : Integer.reverse(i) >>> (32 - bits);
        cos = new float[n / 2 + 1];
        sin = new float[n / 2 + 1];
        for (int i = 0; i < n / 2; i++) {
            cos[i] = (float) Math.cos(2 * Math.PI * i / n);
            sin[i] = (float) Math.sin(2 * Math.PI * i / n);
        }
    }

    /** Forward transform, kernel exp(-j2pi kn/N), no scaling. */
    public void forward(float[] re, float[] im) { run(re, im, -1f); }

    /** Inverse transform, kernel exp(+j2pi kn/N), no scaling. */
    public void inverse(float[] re, float[] im) { run(re, im, 1f); }

    private void run(float[] re, float[] im, float sign) {
        for (int i = 0; i < n; i++) {
            int j = rev[i];
            if (j > i) {
                float t = re[i]; re[i] = re[j]; re[j] = t;
                t = im[i]; im[i] = im[j]; im[j] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            int half = len >> 1, step = n / len;
            for (int k = 0; k < half; k++) {
                float wr = cos[k * step], wi = sign * sin[k * step];
                for (int a = k; a < n; a += len) {
                    int b = a + half;
                    float xr = re[b] * wr - im[b] * wi, xi = re[b] * wi + im[b] * wr;
                    re[b] = re[a] - xr; im[b] = im[a] - xi;
                    re[a] += xr; im[a] += xi;
                }
            }
        }
    }
}
