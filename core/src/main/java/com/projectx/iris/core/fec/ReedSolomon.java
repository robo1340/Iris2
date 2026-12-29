package com.projectx.iris.core.fec;

/** Systematic (shortened) Reed-Solomon code over GF(256), polynomial 0x11d, first root alpha^0. */
public final class ReedSolomon {
    private static final int[] EXP = new int[512], LOG = new int[256];
    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {
            EXP[i] = x; LOG[x] = i;
            x <<= 1;
            if (x > 255) x ^= 0x11d;
        }
        for (int i = 255; i < 512; i++) EXP[i] = EXP[i - 255];
    }

    private final int parity;
    private final int[] gen; // gen[0] is the x^parity coefficient (1)

    public ReedSolomon(int parity) {
        this.parity = parity;
        int[] g = {1};
        for (int i = 0; i < parity; i++) {
            int[] n = new int[g.length + 1];
            for (int j = 0; j < g.length; j++) {
                n[j] ^= g[j];
                n[j + 1] ^= mul(g[j], EXP[i]);
            }
            g = n;
        }
        gen = g;
    }

    private static int mul(int a, int b) { return a == 0 || b == 0 ? 0 : EXP[LOG[a] + LOG[b]]; }
    private static int inv(int a) { return EXP[255 - LOG[a]]; }

    /** Returns data followed by the parity bytes. data.length + parity must be at most 255. */
    public byte[] encode(byte[] data) {
        if (data.length + parity > 255) throw new IllegalArgumentException("RS block too long");
        byte[] out = java.util.Arrays.copyOf(data, data.length + parity);
        int[] reg = new int[parity];
        for (byte d : data) {
            int fb = (d & 255) ^ reg[0];
            for (int j = 0; j < parity - 1; j++) reg[j] = reg[j + 1] ^ mul(fb, gen[j + 1]);
            reg[parity - 1] = mul(fb, gen[parity]);
        }
        for (int j = 0; j < parity; j++) out[data.length + j] = (byte) reg[j];
        return out;
    }

    /** Corrects the block in place. Returns the number of corrected bytes, or -1 when it cannot be corrected. */
    public int decode(byte[] block) {
        int n = block.length;
        int[] syn = new int[parity];
        boolean clean = true;
        for (int i = 0; i < parity; i++) {
            int s = 0;
            for (byte b : block) s = mul(s, EXP[i]) ^ (b & 255);
            syn[i] = s;
            clean &= s == 0;
        }
        if (clean) return 0;
        // Berlekamp-Massey; lambda[i] is the x^i coefficient
        int[] lambda = new int[parity + 1], prev = new int[parity + 1];
        lambda[0] = prev[0] = 1;
        int l = 0, m = 1, b = 1;
        for (int r = 0; r < parity; r++) {
            int d = syn[r];
            for (int i = 1; i <= l; i++) d ^= mul(lambda[i], syn[r - i]);
            if (d == 0) { m++; continue; }
            int[] t = lambda.clone();
            int c = mul(d, inv(b));
            for (int i = 0; i + m <= parity; i++) lambda[i + m] ^= mul(c, prev[i]);
            if (2 * l <= r) { l = r + 1 - l; prev = t; b = d; m = 1; } else m++;
        }
        if (l * 2 > parity) return -1;
        int[] omega = new int[parity];
        for (int i = 0; i < parity; i++)
            for (int j = 0; j <= i && j <= l; j++) omega[i] ^= mul(lambda[j], syn[i - j]);
        int found = 0;
        int[] pos = new int[l], val = new int[l];
        for (int p = 0; p < n; p++) {
            int e = (255 - p) % 255; // alpha^-p
            int v = 0;
            for (int i = 0; i <= l; i++) if (lambda[i] != 0) v ^= EXP[(LOG[lambda[i]] + e * i) % 255];
            if (v != 0) continue;
            if (found == l) return -1;
            int num = 0, den = 0;
            for (int i = 0; i < parity; i++) if (omega[i] != 0) num ^= EXP[(LOG[omega[i]] + e * i) % 255];
            for (int i = 1; i <= l; i += 2) if (lambda[i] != 0) den ^= EXP[(LOG[lambda[i]] + e * (i - 1)) % 255];
            if (den == 0) return -1;
            pos[found] = n - 1 - p;
            val[found++] = mul(EXP[p % 255], mul(num, inv(den)));
        }
        if (found != l) return -1;
        for (int i = 0; i < l; i++) block[pos[i]] ^= (byte) val[i];
        return l;
    }
}
