package com.projectx.iris.sim;

import com.projectx.iris.core.fec.*;
import com.projectx.iris.core.phy.*;
import java.util.*;

/**
 * Compares error correction schemes at identical air time. Every scheme sees exactly the same radio noise: one known
 * bit pattern is sent, and its LLRs are re-signed for each scheme's codeword.
 */
public final class FecCompare {
    static final String[] NAMES = {"RS only", "RS8+conv(WiMAX)", "conv only", "turbo(LTE)", "turbo+RS4", "turbo+RS8", "turbo+RS16", "turbo no-ilv", "turbo hard"};
    static Random r;
    static final String ONLY = System.getProperty("only");

    static byte[] bits(byte[] d, int pad) {
        byte[] b = new byte[Math.max(pad, d.length * 8)];
        for (int i = 0; i < d.length * 8; i++) b[i] = (byte) (d[i / 8] >> (7 - i % 8) & 1);
        return b;
    }
    static byte[] bytes(byte[] b, int n) { byte[] d = new byte[n]; for (int i = 0; i < 8 * n; i++) d[i / 8] |= b[i] << (7 - i % 8); return d; }

    /** @param z LLRs of an all-zero codeword */
    static boolean trial(int scheme, float[] z, final byte[] msg) {
        int e = z.length;
        float[] d = scheme == 7 ? z : Codec.deinterleave(z);
        if (scheme == 0) {
            int nb = e / 8, blocks = (nb + 254) / 255;
            boolean ok = true;
            for (int b = 0; b < blocks; b++) {
                int k = msg.length * (b + 1) / blocks - msg.length * b / blocks, n = nb * (b + 1) / blocks - nb * b / blocks, errs = 0;
                // hard decisions, whole bytes kept together as RS likes it: interleave by byte only
                for (int i = 0; i < n; i++) {
                    int byteIdx = (int) (((long) (i * blocks + b) * Codec.stride(nb)) % nb);
                    boolean bad = false;
                    for (int q = 0; q < 8; q++) bad |= z[8 * byteIdx + q] < 0;
                    if (bad) errs++;
                }
                ok &= errs <= (n - k) / 2;
            }
            return ok;
        }
        int rs = scheme == 1 || scheme == 5 ? 8 : scheme == 4 ? 4 : scheme == 6 ? 16 : 0;
        byte[] cw = msg;
        int blocks = (msg.length + rs + 254) / 255;
        if (rs > 0) { // long messages use several RS blocks
            byte[] all = new byte[msg.length + rs * blocks];
            int p = 0;
            for (int b = 0; b < blocks; b++) {
                byte[] c = new ReedSolomon(rs).encode(Arrays.copyOfRange(msg, msg.length * b / blocks, msg.length * (b + 1) / blocks));
                System.arraycopy(c, 0, all, p, c.length); p += c.length;
            }
            cw = all;
        }
        byte[] out;
        if (scheme == 1 || scheme == 2) {
            byte[] c = Conv.encode(bits(cw, 0), e);
            float[] l = new float[e];
            for (int i = 0; i < e; i++) l[i] = c[i] == 0 ? d[i] : -d[i];
            out = bytes(Conv.decode(l, cw.length * 8), cw.length);
        } else {
            final Turbo t = Turbo.get(Turbo.blockSize(cw.length * 8));
            final byte[] b = bits(cw, t.k);
            byte[] c = t.encode(b, e, 0);
            float[] l = new float[e], soft = new float[t.softLength()];
            for (int i = 0; i < e; i++) { float v = scheme == 8 ? Math.signum(d[i]) * 2 : d[i]; l[i] = c[i] == 0 ? v : -v; }
            t.accumulate(l, e, 0, soft);
            for (int i = cw.length * 8; i < t.k; i++) soft[i] = 1e3f;
            byte[] o = new byte[t.k];
            t.decode(soft, o, 10, new Turbo.Check() { public boolean ok(byte[] x) { return Arrays.equals(x, b); } });
            out = bytes(o, cw.length);
        }
        if (rs > 0) {
            int p = 0;
            for (int b = 0; b < blocks; b++) {
                int k = msg.length * (b + 1) / blocks - msg.length * b / blocks;
                byte[] c = Arrays.copyOfRange(out, p, p + k + rs);
                p += k + rs;
                if (new ReedSolomon(rs).decode(c) < 0) return false;
                for (int i = 0; i < k; i++) if (c[i] != msg[msg.length * b / blocks + i]) return false;
            }
            return true;
        }
        return Arrays.equals(out, msg);
    }

    /** args: trials bytes dataSymbols bitsPerSymbol doppler cnr... */
    public static void main(String[] a) {
        int trials = Integer.parseInt(a[0]), len = Integer.parseInt(a[1]) + 3, ns = Integer.parseInt(a[2]), bps = Integer.parseInt(a[3]);
        double fd = Double.parseDouble(a[4]);
        for (int q = 5; q < a.length; q++) {
            r = new Random(7);
            Waveform w = new Waveform();
            int[] fail = new int[NAMES.length];
            for (int t = 0; t < trials; t++) {
                byte[] h = new byte[Waveform.HEADER_SYMS * 128], c = new byte[ns * 64 * bps], msg = new byte[len];
                for (int i = 0; i < c.length; i++) c[i] = (byte) r.nextInt(2);
                r.nextBytes(msg);
                Channel ch = new Channel();
                ch.cnrDb = Double.parseDouble(a[q]); ch.doppler = fd; ch.voxMs = 0; ch.ppm = (r.nextDouble() - .5) * 160;
                float[] tx = w.modulate(h, c, bps, 100, false);
                float[] rx = ch.run(tx, 0, 50, r);
                // genie sync: isolate the FEC question
                int[] at = LinkSim.find(new Sync(w), rx, false);
                int s0 = Math.abs(at[0] - 812) < 12 ? at[0] : 812;
                float[] z = new Demod(w, rx, s0).payload(ns, bps, false);
                for (int i = 0; i < z.length; i++) if (c[i] == 1) z[i] = -z[i];
                for (int s = 0; s < NAMES.length; s++) if (ONLY == null || ONLY.contains("" + s)) if (!trial(s, z, msg)) fail[s]++;
            }
            StringBuilder sb = new StringBuilder(String.format("%s %s %s %s %s", a[1], a[2], a[3], a[4], a[q]));
            for (int f : fail) sb.append(String.format(" %.4f", f / (double) trials));
            System.out.println(sb);
        }
    }
}
