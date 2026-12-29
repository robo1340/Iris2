package com.projectx.iris.sim;

import com.projectx.iris.core.fec.Turbo;
import java.util.*;

/** Looks for a turbo code error floor (the one thing an outer RS code could repair). args: K rate trials EbN0... */
public final class Floor {
    public static void main(String[] a) {
        int k = Integer.parseInt(a[0]), e = (int) (k / Double.parseDouble(a[1])), n = Integer.parseInt(a[2]);
        Random r = new Random(3);
        Turbo t = Turbo.get(k);
        for (int q = 3; q < a.length; q++) {
            double s = Math.sqrt(1 / (2.0 * k / e * Math.pow(10, Double.parseDouble(a[q]) / 10)));
            int bad = 0, few = 0;
            for (int i = 0; i < n; i++) {
                final byte[] b = new byte[k]; byte[] o = new byte[k];
                for (int j = 0; j < k; j++) b[j] = (byte) (r.nextInt() & 1);
                byte[] c = t.encode(b, e, 0);
                float[] l = new float[e], so = new float[t.softLength()];
                for (int j = 0; j < e; j++) l[j] = (float) (2 / s / s * (1 - 2 * c[j] + s * r.nextGaussian()));
                t.accumulate(l, e, 0, so);
                if (t.decode(so, o, 10, new Turbo.Check() { public boolean ok(byte[] x) { return Arrays.equals(x, b); } }) < 0) {
                    bad++;
                    Set<Integer> by = new HashSet<Integer>();
                    for (int j = 0; j < k; j++) if (o[j] != b[j]) by.add(j / 8);
                    if (by.size() <= 4) few++;
                }
            }
            System.out.printf("K=%d rate=%s Eb/N0=%s: block error rate %.2e (%d of %d), of which RS(8 parity) could fix %d%n", k, a[1], a[q], bad / (double) n, bad, n, few);
        }
    }
}
