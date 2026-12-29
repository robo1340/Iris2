package com.projectx.iris.core.fec;

public final class Crc {
    private Crc() {}

    /** CRC-16/CCITT over the first {@code len} bytes. */
    public static int crc16(byte[] d, int len) {
        int c = 0xffff;
        for (int i = 0; i < len; i++) {
            c ^= (d[i] & 255) << 8;
            for (int b = 0; b < 8; b++) c = (c & 0x8000) != 0 ? (c << 1) ^ 0x1021 : c << 1;
        }
        return c & 0xffff;
    }

    /** CRC-24A (the one LTE uses) over the first {@code len} bytes. */
    public static int crc24(byte[] d, int len) {
        int c = 0xb704ce;
        for (int i = 0; i < len; i++) {
            c ^= (d[i] & 255) << 16;
            for (int b = 0; b < 8; b++) c = (c & 0x800000) != 0 ? (c << 1) ^ 0x864cfb : c << 1;
        }
        return c & 0xffffff;
    }
}
