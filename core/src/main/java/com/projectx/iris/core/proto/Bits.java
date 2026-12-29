package com.projectx.iris.core.proto;

/** Big-endian bit packing helper. */
final class Bits {
    final byte[] d;
    int p;

    Bits(int bytes) { d = new byte[bytes]; }
    Bits(byte[] data) { d = data; }

    void put(long v, int n) { for (int i = n - 1; i >= 0; i--, p++) d[p >> 3] |= (v >> i & 1) << (7 - (p & 7)); }

    long get(int n) {
        long v = 0;
        for (int i = 0; i < n; i++, p++) v = v << 1 | (d[p >> 3] >> (7 - (p & 7)) & 1);
        return v;
    }
}
