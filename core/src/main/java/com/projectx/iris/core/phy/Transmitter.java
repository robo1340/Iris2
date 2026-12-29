package com.projectx.iris.core.phy;

import com.projectx.iris.core.proto.Header;

public final class Transmitter {
    private final Waveform w = new Waveform();

    /** Audio for one frame, 8 kHz, peaks at +-1. */
    public float[] build(Header h, byte[] payload, int leadMs) {
        byte[] data = h.len == 0 ? null : Codec.encodePayload(payload, h.mode, h.rv);
        return w.modulate(Codec.encodeHeader(h.pack()), data, h.mode.bps, leadMs, h.mode.trailer());
    }
}
