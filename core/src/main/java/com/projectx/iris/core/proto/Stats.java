package com.projectx.iris.core.proto;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Link counters since the service started. All methods are synchronized. */
public final class Stats {
    public static final class Sample {
        public long time;
        public float snrDb, ber;
        public boolean ok;
        public String from = "";
    }

    public int txFrames, txRetries, txForwarded, txAcks, rxOk, rxPayloadLost, rxHeaderLost, rxCombined, rxTrailer, rxDuplicates;
    public int rxText, rxPositions, rxWaypoints, rxAcks, delivered, undelivered;
    public long txAirMs, rxAirMs, txBytes, rxBytes, startedAt;
    public float lastPpm;
    private final ArrayDeque<Sample> hist = new ArrayDeque<Sample>();

    public synchronized void sample(Sample s) { hist.add(s); while (hist.size() > 60) hist.remove(); }

    public synchronized List<Sample> history() { return new ArrayList<Sample>(hist); }

    /** Share of detected frames that were decoded, in percent, or -1. */
    public int successPercent() {
        int t = rxOk + rxPayloadLost + rxHeaderLost;
        return t == 0 ? -1 : Math.round(100f * rxOk / t);
    }

    public synchronized void clear(long now) {
        txFrames = txRetries = txForwarded = txAcks = rxOk = rxPayloadLost = rxHeaderLost = rxCombined = rxTrailer = rxDuplicates = 0;
        rxText = rxPositions = rxWaypoints = rxAcks = delivered = undelivered = 0;
        txAirMs = rxAirMs = txBytes = rxBytes = 0;
        lastPpm = 0;
        startedAt = now;
        hist.clear();
    }
}
