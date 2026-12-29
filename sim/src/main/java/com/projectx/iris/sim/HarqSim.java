package com.projectx.iris.sim;

import com.projectx.iris.core.fec.Turbo;
import com.projectx.iris.core.phy.*;
import java.util.*;

/** Chance that a message has arrived after 1..4 transmissions, with and without soft combining. args: trials mode bytes doppler cnr... */
public final class HarqSim {
    public static void main(String[] a) {
        int n = Integer.parseInt(a[0]), len = Integer.parseInt(a[2]);
        Mode m = Mode.valueOf(a[1]);
        for (int q = 4; q < a.length; q++) {
            Random r = new Random(9);
            Waveform w = new Waveform();
            Sync sy = new Sync(w);
            int[] with = new int[4], without = new int[4];
            for (int t = 0; t < n; t++) {
                byte[] h = new byte[20], p = new byte[len];
                r.nextBytes(p);
                float[] soft = new float[Turbo.get(m.blockSize(len)).softLength()];
                boolean x = false, y = false;
                for (int k = 0; k < 4; k++) {
                    h[0] = (byte) k;
                    Channel c = new Channel();
                    c.cnrDb = Double.parseDouble(a[q]); c.doppler = Double.parseDouble(a[3]); c.ppm = (r.nextDouble() - .5) * 160;
                    float[] rx = c.run(w.modulate(Codec.encodeHeader(h), Codec.encodePayload(p, m, k), m.bps, 400, false), 0, 100, r);
                    Demod d = new Demod(w, rx, LinkSim.find(sy, rx, false)[0]);
                    if (Arrays.equals(Codec.decodeHeader(d.header()), h)) {
                        float[] l = d.payload(m.dataSyms(len), m.bps, false);
                        x |= x || Codec.decodePayload(l, len, m, k, soft).payload != null;
                        y |= y || Codec.decodePayload(l, len, m, k, new float[soft.length]).payload != null;
                    }
                    if (x) with[k]++;
                    if (y) without[k]++;
                }
            }
            StringBuilder s = new StringBuilder(m + " fd=" + a[3] + " cnr=" + a[q] + "  combined:");
            for (int v : with) s.append(String.format(" %.1f", 100.0 * v / n));
            s.append("  separate:");
            for (int v : without) s.append(String.format(" %.1f", 100.0 * v / n));
            System.out.println(s);
        }
    }
}
