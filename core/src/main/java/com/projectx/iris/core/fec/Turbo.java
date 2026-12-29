package com.projectx.iris.core.fec;

import java.util.HashMap;

/**
 * The LTE turbo code: two 8-state recursive encoders (13,15 octal), QPP interleaver, trellis termination and
 * circular buffer rate matching with four redundancy versions. Decoder is iterative max-log-MAP with scaled
 * extrinsic values. LLR sign convention: positive means bit 0.
 */
public final class Turbo {
    /** K, f1, f2 */
    private static final int[] QPP = {
        40,3,10, 48,7,12, 56,19,42, 64,7,16, 72,7,18, 80,11,20, 88,5,22, 96,11,24, 104,7,26, 112,41,84, 120,103,90,
        128,15,32, 136,9,34, 144,17,108, 152,9,38, 160,21,120, 168,101,84, 176,21,44, 184,57,46, 192,23,48, 200,13,50,
        208,27,52, 216,11,36, 224,27,56, 232,85,58, 240,29,60, 248,33,62, 256,15,32, 264,17,198, 272,33,68, 280,103,210,
        288,19,36, 296,19,74, 304,37,76, 312,19,78, 320,21,120, 328,21,82, 336,115,84, 344,193,86, 352,21,44, 360,133,90,
        368,81,46, 376,45,94, 384,23,48, 392,243,98, 400,151,40, 408,155,102, 416,25,52, 424,51,106, 432,47,72, 440,91,110,
        448,29,168, 456,29,114, 464,247,58, 472,29,118, 480,89,180, 488,91,122, 496,157,62, 504,55,84, 512,31,64,
        528,17,66, 544,35,68, 560,227,420, 576,65,96, 592,19,74, 608,37,76, 624,41,234, 640,39,80, 656,185,82, 672,43,252,
        688,21,86, 704,155,44, 720,79,120, 736,139,92, 752,23,94, 768,217,48, 784,25,98, 800,17,80, 816,127,102, 832,25,52,
        848,239,106, 864,17,48, 880,137,110, 896,215,112, 912,29,114, 928,15,58, 944,147,118, 960,29,60, 976,59,122,
        992,65,124, 1008,55,84, 1024,31,64, 1056,17,66, 1088,171,204, 1120,67,140, 1152,35,72, 1184,19,74, 1216,39,76,
        1248,19,78, 1280,199,240, 1312,21,82, 1344,211,252, 1376,21,86, 1408,43,88, 1440,149,60, 1472,45,92, 1504,49,846,
        1536,71,48, 1568,13,28, 1600,17,80, 1632,25,102, 1664,183,104, 1696,55,954, 1728,127,96, 1760,27,110, 1792,29,112,
        1824,29,114, 1856,57,116, 1888,45,354, 1920,31,120, 1952,59,610, 1984,185,124, 2016,113,420, 2048,31,64,
        2112,17,66, 2176,171,136, 2240,209,420, 2304,253,216, 2368,367,444, 2432,265,456, 2496,181,468, 2560,39,80,
        2624,27,164, 2688,127,504, 2752,143,172, 2816,43,88, 2880,29,300, 2944,45,92, 3008,157,188, 3072,47,96,
        3136,13,28, 3200,111,240, 3264,443,204, 3328,51,104, 3392,51,212, 3456,451,192, 3520,257,220, 3584,57,336,
        3648,313,228, 3712,271,232, 3776,179,236, 3840,331,120, 3904,363,244, 3968,375,248, 4032,127,168, 4096,31,64};
    public static final int MAX_K = 4096;

    private static final int[] COL = {0,16,8,24,4,20,12,28,2,18,10,26,6,22,14,30,1,17,9,25,5,21,13,29,3,19,11,27,7,23,15,31};
    /** State = (r1<<2 | r2<<1 | r3); r1 is the most recent register. */
    private static final int[][] NEXT = new int[8][2];
    private static final int[][] PAR = new int[8][2];
    static {
        for (int s = 0; s < 8; s++) for (int u = 0; u < 2; u++) {
            int r1 = s >> 2 & 1, r2 = s >> 1 & 1, r3 = s & 1;
            int a = u ^ r2 ^ r3;            // g0 = 1 + D^2 + D^3
            PAR[s][u] = a ^ r1 ^ r3;        // g1 = 1 + D + D^3
            NEXT[s][u] = a << 2 | r1 << 1 | r2;
        }
    }

    private static final HashMap<Integer, Turbo> CACHE = new HashMap<Integer, Turbo>();

    public final int k;
    private final int[] pi;
    private final int[] circ;     // circular buffer position -> index in d[] (3 streams of K+4), dummies removed
    private final int[] rvStart;  // start inside circ for each redundancy version
    private final float[] alpha, la1, la2, sysP, ext, gs, gp;

    /** Smallest legal block size that holds {@code bits}. */
    public static int blockSize(int bits) {
        for (int i = 0; i < QPP.length; i += 3) if (QPP[i] >= bits) return QPP[i];
        throw new IllegalArgumentException("block too long: " + bits);
    }

    /** Codec objects are cached. A codec instance must only be used by one thread at a time (see decode). */
    public static synchronized Turbo get(int k) {
        Turbo t = CACHE.get(k);
        if (t == null) CACHE.put(k, t = new Turbo(k));
        return t;
    }

    private Turbo(int k) {
        this.k = k;
        int f1 = 0, f2 = 0;
        for (int i = 0; i < QPP.length; i += 3) if (QPP[i] == k) { f1 = QPP[i + 1]; f2 = QPP[i + 2]; }
        if (f1 == 0) throw new IllegalArgumentException("illegal block size " + k);
        pi = new int[k];
        for (long i = 0; i < k; i++) pi[(int) i] = (int) ((f1 * i + f2 * i % k * i) % k);
        // sub-block interleaver + bit collection
        int d = k + 4, r = (d + 31) / 32, kp = 32 * r, nd = kp - d;
        int[] w = new int[3 * kp];
        for (int c = 0, p = 0; c < 32; c++) for (int row = 0; row < r; row++, p++) {
            int idx = row * 32 + COL[c] - nd;
            w[p] = idx >= 0 ? idx : -1;
            w[kp + 2 * p] = idx >= 0 ? d + idx : -1;
            int idx2 = (COL[p / r] + 32 * (p % r) + 1) % kp - nd;
            w[kp + 2 * p + 1] = idx2 >= 0 ? 2 * d + idx2 : -1;
        }
        int[] map = new int[3 * d];
        rvStart = new int[4];
        int n = 0;
        int[] k0 = new int[4];
        for (int rv = 0; rv < 4; rv++) k0[rv] = r * (2 * ((3 * kp + 8 * r - 1) / (8 * r)) * rv + 2);
        for (int i = 0; i < w.length; i++) {
            for (int rv = 0; rv < 4; rv++) if (i == k0[rv]) rvStart[rv] = n;
            if (w[i] >= 0) map[n++] = w[i];
        }
        circ = map;
        alpha = new float[8 * (k + 4)];
        la1 = new float[k]; la2 = new float[k]; sysP = new float[k]; ext = new float[k];
        gs = new float[k + 3]; gp = new float[k + 3];
    }

    public int[] interleaver() { return pi; }

    /** Encodes K bits (0/1) and returns {@code e} rate-matched bits for the given redundancy version. */
    public byte[] encode(byte[] bits, int e, int rv) {
        int d = k + 4;
        byte[] c = new byte[3 * d];
        int s1 = 0, s2 = 0;
        for (int i = 0; i < k; i++) {
            int u = bits[i], v = bits[pi[i]];
            c[i] = (byte) u;
            c[d + i] = (byte) PAR[s1][u];
            c[2 * d + i] = (byte) PAR[s2][v];
            s1 = NEXT[s1][u];
            s2 = NEXT[s2][v];
        }
        byte[] t = new byte[12];
        for (int i = 0; i < 3; i++) {
            int u = (s1 >> 1 ^ s1) & 1;
            t[2 * i] = (byte) u; t[2 * i + 1] = (byte) PAR[s1][u]; s1 = NEXT[s1][u];
        }
        for (int i = 0; i < 3; i++) {
            int u = (s2 >> 1 ^ s2) & 1;
            t[6 + 2 * i] = (byte) u; t[7 + 2 * i] = (byte) PAR[s2][u]; s2 = NEXT[s2][u];
        }
        for (int i = 0; i < 12; i++) c[(i % 3) * d + k + i / 3] = t[i];
        byte[] out = new byte[e];
        for (int i = 0, p = rvStart[rv & 3]; i < e; i++) {
            out[i] = c[circ[p]];
            if (++p == circ.length) p = 0;
        }
        return out;
    }

    /** Length of the soft buffer used by {@link #accumulate} and {@link #decode}. */
    public int softLength() { return 3 * (k + 4); }

    /** Adds received LLRs into a soft buffer. Calling it for several transmissions combines them (HARQ). */
    public void accumulate(float[] llr, int e, int rv, float[] soft) {
        for (int i = 0, p = rvStart[rv & 3]; i < e; i++) {
            soft[circ[p]] += llr[i];
            if (++p == circ.length) p = 0;
        }
    }

    public interface Check { boolean ok(byte[] bits); }

    /** Decodes into {@code out} (K bits). Returns iterations used, or -iterations if the check never passed. */
    public synchronized int decode(float[] soft, byte[] out, int maxIter, Check check) {
        int d = k + 4;
        float[] t = new float[12];
        for (int i = 0; i < 12; i++) t[i] = soft[(i % 3) * d + k + i / 3];
        for (int i = 0; i < k; i++) { sysP[i] = soft[pi[i]]; la1[i] = 0; }
        for (int it = 1; it <= maxIter; it++) {
            siso(soft, 0, soft, d, la1, t, 0);
            for (int i = 0; i < k; i++) la2[i] = 0.75f * ext[pi[i]];
            siso(sysP, 0, soft, 2 * d, la2, t, 6);
            for (int i = 0; i < k; i++) {
                int p = pi[i];
                out[p] = (byte) (ext[i] + la2[i] + sysP[i] < 0 ? 1 : 0);
                la1[p] = 0.75f * ext[i];
            }
            if (check.ok(out)) return it;
        }
        return -maxIter;
    }

    /** One max-log-MAP pass; extrinsic output goes to {@link #ext}. */
    private void siso(float[] sys, int so, float[] par, int po, float[] la, float[] tail, int to) {
        final float[] al = alpha, gs = this.gs, gp = this.gp;
        final int n = k + 3;
        for (int i = 0; i < k; i++) { gs[i] = 0.5f * (sys[so + i] + la[i]); gp[i] = 0.5f * par[po + i]; }
        for (int i = 0; i < 3; i++) { gs[k + i] = 0.5f * tail[to + 2 * i]; gp[k + i] = 0.5f * tail[to + 2 * i + 1]; }
        al[0] = 0;
        for (int s = 1; s < 8; s++) al[s] = -1e9f;
        // Unrolled trellis. For each state pair (2m, 2m+1) -> next states m and m+4.
        for (int i = 0, a = 0; i < k; i++, a += 8) {
            float p = gs[i] + gp[i], q = gs[i] - gp[i];
            float a0 = al[a], a1 = al[a+1], a2 = al[a+2], a3 = al[a+3], a4 = al[a+4], a5 = al[a+5], a6 = al[a+6], a7 = al[a+7];
            float n0 = max(a0 + p, a1 - p), n4 = max(a0 - p, a1 + p);
            float n1 = max(a2 - q, a3 + q), n5 = max(a2 + q, a3 - q);
            float n2 = max(a4 + q, a5 - q), n6 = max(a4 - q, a5 + q);
            float n3 = max(a6 - p, a7 + p), n7 = max(a6 + p, a7 - p);
            float m = n0;   // normalise so floats stay small on long blocks
            al[a+8] = 0; al[a+9] = n1 - m; al[a+10] = n2 - m; al[a+11] = n3 - m;
            al[a+12] = n4 - m; al[a+13] = n5 - m; al[a+14] = n6 - m; al[a+15] = n7 - m;
        }
        float[] b = new float[8], nb = new float[8];
        for (int s = 1; s < 8; s++) b[s] = -1e9f;
        for (int i = n - 1; i >= k; i--) {
            for (int s = 0; s < 8; s++) {
                int u = (s >> 1 ^ s) & 1;
                nb[s] = b[NEXT[s][u]] + (u == 0 ? gs[i] : -gs[i]) + (PAR[s][u] == 0 ? gp[i] : -gp[i]);
            }
            float[] x = b; b = nb; nb = x;
        }
        float b0 = b[0], b1 = b[1], b2 = b[2], b3 = b[3], b4 = b[4], b5 = b[5], b6 = b[6], b7 = b[7];
        for (int i = k - 1, a = 8 * (k - 1); i >= 0; i--, a -= 8) {
            float g = gp[i], s = gs[i];
            float a0 = al[a], a1 = al[a+1], a2 = al[a+2], a3 = al[a+3], a4 = al[a+4], a5 = al[a+5], a6 = al[a+6], a7 = al[a+7];
            float m0 = max(max(max(a0 + b0, a1 + b4), max(a6 + b7, a7 + b3)) + g, max(max(a2 + b5, a3 + b1), max(a4 + b2, a5 + b6)) - g);
            float m1 = max(max(max(a0 + b4, a1 + b0), max(a6 + b3, a7 + b7)) - g, max(max(a2 + b1, a3 + b5), max(a4 + b6, a5 + b2)) + g);
            ext[i] = m0 - m1;
            float p = s + g, q = s - g;
            float c0 = max(b0 + p, b4 - p), c1 = max(b4 + p, b0 - p);
            float c2 = max(b5 + q, b1 - q), c3 = max(b1 + q, b5 - q);
            float c4 = max(b2 + q, b6 - q), c5 = max(b6 + q, b2 - q);
            float c6 = max(b7 + p, b3 - p), c7 = max(b3 + p, b7 - p);
            b0 = 0; b1 = c1 - c0; b2 = c2 - c0; b3 = c3 - c0; b4 = c4 - c0; b5 = c5 - c0; b6 = c6 - c0; b7 = c7 - c0;
        }
    }

    private static float max(float a, float b) { return a > b ? a : b; }

    /** Trellis tables, used by the unit test to prove that the unrolled code matches the definition. */
    static int next(int s, int u) { return NEXT[s][u]; }
    static int parity(int s, int u) { return PAR[s][u]; }
}
