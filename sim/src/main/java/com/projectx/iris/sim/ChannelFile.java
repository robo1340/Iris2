package com.projectx.iris.sim;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.Random;

/** Sends a 16-bit 8 kHz raw file through the channel many times: in out trials cnr doppler [drive]. */
public final class ChannelFile {
    public static void main(String[] a) throws IOException {
        ShortBuffer s = ByteBuffer.wrap(Files.readAllBytes(Paths.get(a[0]))).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        float[] x = new float[s.remaining()];
        float m = 1;
        for (int i = 0; i < x.length; i++) { x[i] = s.get(i); m = Math.max(m, Math.abs(x[i])); }
        for (int i = 0; i < x.length; i++) x[i] /= m;
        int trials = Integer.parseInt(a[2]);
        Random r = new Random(1);
        DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(a[1]), 1 << 20));
        for (int q = 0; q < trials; q++) {
            Channel c = new Channel();
            c.cnrDb = Double.parseDouble(a[3]); c.doppler = Double.parseDouble(a[4]);
            if (a.length > 5) c.drive = Double.parseDouble(a[5]);
            c.ppm = (r.nextDouble() - 0.5) * 160;
            float[] y = c.run(x, 100 + r.nextInt(50), 300, r);
            ByteBuffer b = ByteBuffer.allocate(4 + 2 * y.length).order(ByteOrder.LITTLE_ENDIAN);
            b.putInt(y.length);
            for (float v : y) b.putShort((short) (v * 32000));
            o.write(b.array());
        }
        o.close();
    }
}
