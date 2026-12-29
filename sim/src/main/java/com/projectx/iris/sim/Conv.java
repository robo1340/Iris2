package com.projectx.iris.sim;

/** K=7 convolutional code (133,171,165) with soft Viterbi; with an outer RS code this is the classic WiMAX scheme. */
final class Conv {
    private static final int[] G = {0133, 0171, 0165};

    private static int out(int reg, int g) { return Integer.bitCount(reg & G[g]) & 1; }

    /** Position of transmitted bit i inside the mother codeword of length n (even puncturing or repetition). */
    private static int map(int i, int e, int n) { return (int) ((long) (i % n) * (e < n ? n : 1) / (e < n ? e : 1)); }

    /** Outputs ordered so that rate 1/2 or higher uses only the first two generators. */
    static byte[] encode(byte[] b, int e) {
        int t = b.length + 6, g = e <= 2 * t ? 2 : 3, n = t * g;
        byte[] c = new byte[n], o = new byte[e];
        for (int i = 0, r = 0; i < t; i++) {
            r = (r >> 1) | (i < b.length ? b[i] : 0) << 6;
            for (int k = 0; k < g; k++) c[i * g + k] = (byte) out(r, k);
        }
        for (int i = 0; i < e; i++) o[i] = c[map(i, e, n)];
        return o;
    }

    static byte[] decode(float[] llr, int bits) {
        int e = llr.length, t = bits + 6, g = e <= 2 * t ? 2 : 3, n = t * g;
        float[] l = new float[n], m = new float[64], nm = new float[64];
        for (int i = 0; i < e; i++) l[map(i, e, n)] += llr[i];
        java.util.Arrays.fill(m, -1e9f); m[0] = 0;
        byte[][] from = new byte[t][64];
        for (int i = 0; i < t; i++) {
            for (int s = 0; s < 64; s++) { // s = newest six bits, newest at bit 5
                int u = s >> 5; float best = -1e30f; int bp = 0;
                for (int old = 0; old < 2; old++) {
                    int p = (s << 1 & 63) | old, r = u << 6 | p;
                    float v = m[p];
                    for (int k = 0; k < g; k++) v += out(r, k) == 0 ? l[i * g + k] : -l[i * g + k];
                    if (v > best) { best = v; bp = old; }
                }
                nm[s] = i >= bits && u == 1 ? -1e9f : best;
                from[i][s] = (byte) bp;
            }
            float[] x = m; m = nm; nm = x;
        }
        byte[] d = new byte[bits];
        for (int i = t - 1, s = 0; i >= 0; i--) { if (i < bits) d[i] = (byte) (s >> 5); s = (s << 1 & 63) | from[i][s]; }
        return d;
    }
}
