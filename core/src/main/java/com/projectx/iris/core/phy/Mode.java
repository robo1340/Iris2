package com.projectx.iris.core.phy;

import com.projectx.iris.core.fec.Turbo;

/** Payload coding and modulation choices. The mode id travels in the header, receivers adapt automatically. */
public enum Mode {
    SLOW(2, 1f / 6, 20, 0, "Slow"),
    MEDIUM(2, 1f / 3, 12, 0, "Medium"),
    FAST(4, 1f / 3, 8, 0, "Fast"),
    TURBO(4, 0.6f, 6, 0, "Turbo");

    public final int bps, minSyms, rsParity;
    public final float rate;
    public final String label;

    Mode(int bps, float rate, int minSyms, int rsParity, String label) {
        this.bps = bps; this.rate = rate; this.minSyms = minSyms; this.rsParity = rsParity; this.label = label;
    }

    /** Bits entering the turbo encoder for a payload of len bytes: payload + CRC-24 + optional RS parity. */
    public int blockSize(int len) { return Turbo.blockSize(8 * (len + 3 + rsParity)); }

    /** Data symbols (without reference symbols). */
    public int dataSyms(int len) {
        if (len == 0) return 0;
        return Math.max(minSyms, (int) Math.ceil(8 * (len + 3 + rsParity) / (rate * Waveform.M * bps)));
    }

    /** Whole frame length in symbols, without lead-in. */
    public int frameSyms(int len) { return Waveform.FIRST_DATA + Waveform.withRefs(dataSyms(len)) + (trailer() ? Waveform.TRAILER : 0); }

    /** On-air time in milliseconds without lead-in. */
    public int airMs(int len) { return 36 * frameSyms(len) + 20; }

    public boolean trailer() { return this == SLOW; }

    public static Mode of(int id) { return values()[id & 3]; }
}
