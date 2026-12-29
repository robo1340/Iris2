package com.projectx.iris.sim;

import com.projectx.iris.core.phy.*;
import java.util.*;

/** Packet error rate of the real modem code through {@link Channel}. */
public final class LinkSim {
    static final class R { int n, sync, hdr, ok; double snr; }

    /** Best correlation peak: {frame start, value * 1000}. With trailerPos >= 0 returns {trailer start, value}. */
    static int[] find(Sync s, float[] x, boolean trailer) {
        float[][] c = new float[3][Sync.STEP];
        float best = 0; int at = -1;
        for (int o = 0; o + Sync.BLOCK <= x.length; o += Sync.STEP) {
            s.correlate(x, o, c);
            for (int t = trailer ? 2 : 0; t < (trailer ? 3 : 2); t++) for (int i = 0; i < Sync.STEP; i++)
                if (c[t][i] > best) { best = c[t][i]; at = o + i - (t & 1) * Waveform.SYM * (2 + Waveform.HEADER_SYMS); }
        }
        return new int[]{at, (int) (best * 1000)};
    }

    static R run(Waveform w, Channel c, Mode m, int len, int trials, long seed) {
        Sync sy = new Sync(w);
        R res = new R();
        Random r = new Random(seed);
        for (int q = 0; q < trials; q++) {
            byte[] h = new byte[20], p = new byte[len];
            r.nextBytes(h); r.nextBytes(p);
            float[] tx = w.modulate(Codec.encodeHeader(h), Codec.encodePayload(p, m, 0), m.bps, 500, m.trailer());
            c.ppm = (r.nextDouble() - 0.5) * 160;
            float[] rx = c.run(tx, 100 + r.nextInt(50), 300, r);
            res.n++;
            int[] at = find(sy, rx, false);
            if (at[1] >= 200) res.sync++;
            Demod d = new Demod(w, rx, at[0]);
            byte[] hh = Codec.decodeHeader(d.header());
            if (hh == null && m.trailer()) {
                int[] e = find(sy, rx, true);
                hh = Codec.decodeHeader(new Demod(w, rx, e[0]).trailerHeader());
                d = new Demod(w, rx, e[0] - Waveform.SYM * (Waveform.FIRST_DATA + Waveform.withRefs(m.dataSyms(len))));
            }
            res.snr += d.snrDb;
            if (hh == null || !Arrays.equals(hh, h)) continue;
            res.hdr++;
            float[] soft = new float[com.projectx.iris.core.fec.Turbo.get(m.blockSize(len)).softLength()];
            Codec.Decoded dd = Codec.decodePayload(d.payload(m.dataSyms(len), m.bps, m.trailer()), len, m, 0, soft);
            if (dd.payload != null && Arrays.equals(dd.payload, p)) res.ok++;
        }
        return res;
    }

    /** args: trials mode bytes doppler drive rxGain cnr... ; prints detected / header ok / message ok percentages */
    public static void main(String[] a) {
        Waveform w = new Waveform();
        if (System.getProperty("clip") != null) w.clip = Float.parseFloat(System.getProperty("clip"));
        if (System.getProperty("tilt") != null) { w.tiltDbPerOct = Float.parseFloat(System.getProperty("tilt")); w.init(); }
        StringBuilder sb = new StringBuilder(String.join(" ", Arrays.copyOf(a, 6)) + " |");
        for (int i = 6; i < a.length; i++) {
            Channel c = new Channel();
            c.doppler = Double.parseDouble(a[3]); c.drive = Double.parseDouble(a[4]); c.rxGain = Double.parseDouble(a[5]);
            c.cnrDb = Double.parseDouble(a[i]);
            R r = run(w, c, Mode.valueOf(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[0]), 5);
            sb.append(String.format(" %s: %.1f/%.1f/%.1f", a[i], 100.0 * r.sync / r.n, 100.0 * r.hdr / r.n, 100.0 * r.ok / r.n));
        }
        System.out.println(sb);
    }
}
