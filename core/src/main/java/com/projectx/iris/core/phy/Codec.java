package com.projectx.iris.core.phy;

import com.projectx.iris.core.fec.Crc;
import com.projectx.iris.core.fec.ReedSolomon;
import com.projectx.iris.core.fec.Turbo;

import java.util.Arrays;

/** Bits in, bits out: CRC, optional RS, whitening, turbo code, rate matching and channel interleaving. */
public final class Codec {
    private Codec() {}

    static void unpack(byte[] d, byte[] bits) {
        for (int i = 0; i < d.length * 8; i++) bits[i] = (byte) (d[i >> 3] >> (7 - (i & 7)) & 1);
    }

    static byte[] pack(byte[] bits, int bytes) {
        byte[] d = new byte[bytes];
        for (int i = 0; i < bytes * 8; i++) d[i >> 3] |= bits[i] << (7 - (i & 7));
        return d;
    }

    /** PN9 whitening, avoids long runs of identical symbols. */
    static void whiten(byte[] d, int len) {
        int r = 0x1ff;
        for (int i = 0; i < len; i++) for (int b = 0; b < 8; b++) {
            d[i] ^= (r & 1) << b;
            r = r >> 1 | ((r ^ r >> 5) & 1) << 8;
        }
    }

    /** Golden-ratio stride: neighbouring code bits land far apart in both time and frequency. */
    public static int stride(int n) {
        int s = (int) (n * 0.6180339887) | 1;
        while (gcd(s, n) != 1) s += 2;
        return s;
    }

    private static int gcd(int a, int b) { return b == 0 ? a : gcd(b, a % b); }

    static byte[] interleave(byte[] c) {
        byte[] o = new byte[c.length];
        int s = stride(c.length);
        for (int i = 0, p = 0; i < c.length; i++, p = (p + s) % c.length) o[p] = c[i];
        return o;
    }

    public static float[] deinterleave(float[] c) {
        float[] o = new float[c.length];
        int s = stride(c.length);
        for (int i = 0, p = 0; i < c.length; i++, p = (p + s) % c.length) o[i] = c[p];
        return o;
    }

    /** Header: 20 bytes + CRC-16 in a 176 bit turbo block spread over 1024 channel bits (rate about 1/6). */
    public static byte[] encodeHeader(byte[] h20) {
        byte[] d = Arrays.copyOf(h20, 22);
        int c = Crc.crc16(d, 20);
        d[20] = (byte) (c >> 8); d[21] = (byte) c;
        whiten(d, 22);
        byte[] bits = new byte[176];
        unpack(d, bits);
        return interleave(Turbo.get(176).encode(bits, Waveform.HEADER_SYMS * Waveform.M * 2, 0));
    }

    public static byte[] decodeHeader(float[] llr) {
        Turbo t = Turbo.get(176);
        float[] soft = new float[t.softLength()];
        t.accumulate(deinterleave(llr), llr.length, 0, soft);
        final byte[][] res = new byte[1][];
        t.decode(soft, new byte[176], 8, new Turbo.Check() {
            @Override public boolean ok(byte[] bits) {
                byte[] d = pack(bits, 22);
                whiten(d, 22);
                if (Crc.crc16(d, 20) != ((d[20] & 255) << 8 | d[21] & 255)) return false;
                res[0] = Arrays.copyOf(d, 20);
                return true;
            }
        });
        return res[0];
    }

    public static byte[] encodePayload(byte[] payload, Mode m, int rv) {
        int len = payload.length;
        byte[] d = Arrays.copyOf(payload, len + 3);
        int c = Crc.crc24(d, len);
        d[len] = (byte) (c >> 16); d[len + 1] = (byte) (c >> 8); d[len + 2] = (byte) c;
        whiten(d, d.length);
        if (m.rsParity > 0) d = new ReedSolomon(m.rsParity).encode(d);
        byte[] bits = new byte[m.blockSize(len)];
        unpack(d, bits);
        return interleave(Turbo.get(bits.length).encode(bits, m.dataSyms(len) * Waveform.M * m.bps, rv));
    }

    /** Result of a payload decode. */
    public static final class Decoded {
        public byte[] payload;
        public int iterations;
        /** Channel bits that were wrong before error correction, and the total. */
        public int bitErrors, bits;
    }

    /**
     * Adds llr to the soft buffer and tries to decode it.
     * @param soft buffer of Turbo.softLength(); pass the same one for a retransmission to combine them
     */
    public static Decoded decodePayload(float[] llr, final int len, final Mode m, int rv, float[] soft) {
        final Turbo t = Turbo.get(m.blockSize(len));
        float[] d = deinterleave(llr);
        t.accumulate(d, d.length, rv, soft);
        final Decoded r = new Decoded();
        byte[] bits = new byte[t.k];
        // known zero filler bits help the decoder
        for (int i = 8 * (len + 3 + m.rsParity); i < t.k; i++) soft[i] = 1e3f;
        r.iterations = t.decode(soft, bits, 10, new Turbo.Check() {
            @Override public boolean ok(byte[] b) { return (r.payload = check(pack(b, len + 3), len)) != null; }
        });
        if (r.payload == null && m.rsParity > 0) {
            byte[] block = pack(bits, len + 3 + m.rsParity);
            if (new ReedSolomon(m.rsParity).decode(block) >= 0) r.payload = check(Arrays.copyOf(block, len + 3), len);
        }
        if (r.payload != null) {
            byte[] ref = encodePayload(r.payload, m, rv);
            r.bits = ref.length;
            for (int i = 0; i < ref.length; i++) if ((llr[i] < 0) != (ref[i] == 1)) r.bitErrors++;
        }
        return r;
    }

    private static byte[] check(byte[] d, int len) {
        whiten(d, len + 3);
        int c = (d[len] & 255) << 16 | (d[len + 1] & 255) << 8 | d[len + 2] & 255;
        return Crc.crc24(d, len) == c ? Arrays.copyOf(d, len) : null;
    }
}
