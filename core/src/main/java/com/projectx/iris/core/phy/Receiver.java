package com.projectx.iris.core.phy;

import com.projectx.iris.core.fec.Turbo;
import com.projectx.iris.core.proto.Header;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns a continuous 8 kHz audio stream into frames. Call {@link #feed} from one thread only.
 */
public final class Receiver {
    /** How well a frame came in. */
    public static final class Info {
        public float snrDb, ppm, levelDb;
        /** Fraction of channel bits that were wrong before error correction. */
        public float rawBer;
        public int iterations;
        /** Number of transmissions whose soft bits were added up. */
        public int combined = 1;
        public boolean viaTrailer;
        public int airMs;
    }

    public interface Listener {
        /** Start of a frame detected. */
        void onSync();
        /** payload is null when the header was readable but the payload was not. */
        void onFrame(Header h, byte[] payload, Info info);
        /** A frame start was clearly there, but not even the header could be read. */
        void onHeaderLost();
    }

    static final float THRESHOLD = 0.24f, SURE = 0.5f;
    private static final int KEEP = Waveform.FS * 16;

    private static final class Cand { int start, kind; float value; Header h; Demod d; }
    private static final class Soft { float[] buf; int n; long at; }

    private final Waveform w = new Waveform();
    private final Sync sync = new Sync(w);
    private final Listener out;
    private float[] x = new float[KEEP * 2];
    private int n, scanned;       // samples in x, first sample not yet searched
    private long clock;           // samples seen since start
    private final float[][] corr = new float[3][Sync.STEP];
    private Cand peak;
    private final List<Cand> open = new java.util.concurrent.CopyOnWriteArrayList<Cand>(); // the screen looks at it, too
    private final List<long[]> done = new ArrayList<long[]>(); // absolute frame starts already dealt with
    private final LinkedHashMap<String, Soft> soft = new LinkedHashMap<String, Soft>();
    private float level = -90, floor = -60;
    private int loud;
    private long lostAt;

    public Receiver(Listener l) { out = l; }

    /** Loudness of the incoming audio in dB full scale, over the last 32 ms. */
    public float levelDb() { return level; }

    /** True while a frame is coming in or the channel carries something clearly louder than its background. */
    public boolean busy() { return receiving() || loud >= 3; }

    /** Weak candidates are mostly noise; they only count once their header has been read. */
    public boolean receiving() {
        for (Cand c : open) if (c.h != null || c.value > 0.35f) return true;
        return false;
    }

    /** Forget everything that is buffered (after our own transmission). */
    public void reset() { n = scanned = 0; peak = null; open.clear(); done.clear(); loud = 0; lostAt = 0; }

    public void feed(float[] in, int off, int len) {
        while (len > 0) {
            int c = Math.min(len, 256);
            double e = 0;
            for (int i = 0; i < c; i++) e += in[off + i] * in[off + i];
            level(10 * (float) Math.log10(e / c + 1e-9), c / 8000f);
            if (n + c > x.length) {
                int cut = n - KEEP;
                System.arraycopy(x, cut, x, 0, KEEP);
                n -= cut; scanned -= cut;
                if (peak != null) peak.start -= cut;
                for (Cand k : open) { k.start -= cut; if (k.d != null) k.d = null; }
            }
            System.arraycopy(in, off, x, n, c);
            n += c; clock += c; off += c; len -= c;
            while (n - scanned >= Sync.BLOCK) search();
            process();
        }
    }

    private void level(float db, float dt) {
        level = db;
        if (db < floor) floor = Math.max(db, -70); else floor = Math.min(db, floor + 3 * dt);
        loud = db > floor + 10 && db > -55 ? Math.min(loud + 1, 6) : Math.max(loud - 1, 0);
    }

    private void search() {
        sync.correlate(x, scanned, corr);
        for (int i = 0; i < Sync.STEP; i++) {
            int k = corr[0][i] > corr[1][i] ? 0 : 1;
            if (corr[2][i] > corr[k][i]) k = 2;
            float v = corr[k][i];
            int at = scanned + i;
            if (v > THRESHOLD && (peak == null || v > peak.value)) {
                peak = new Cand();
                peak.start = at; peak.kind = k; peak.value = v;
            }
            if (peak != null && at - peak.start > Waveform.SYM) { accept(peak); peak = null; }
        }
        scanned += Sync.STEP;
    }

    private void accept(Cand c) {
        if (c.kind == 1) c.start -= Waveform.SYM * (2 + Waveform.HEADER_SYMS);
        if (c.kind != 2) {
            long abs = clock - n + c.start;
            for (long[] d : done) if (Math.abs(d[0] - abs) < 40) return;
            for (Cand o : open) if (o.kind != 2 && Math.abs(o.start - c.start) < 40) { o.value = Math.max(o.value, c.value); return; }
        }
        open.add(c);
        if (c.value > 0.35f) out.onSync();
    }

    private void process() {
        // Report a lost header only after a while: the second sync or the trailer often still saves the frame.
        if (lostAt > 0 && open.isEmpty() && clock - lostAt > 3 * Waveform.FS) { lostAt = 0; out.onHeaderLost(); }
        for (int q = 0; q < open.size(); q++) {
            Cand c = open.get(q);
            if (c.kind == 2) {
                if (n < c.start + Waveform.SYM * Waveform.TRAILER) continue;
                open.remove(q--);
                byte[] h = Codec.decodeHeader(new Demod(w, x, c.start).trailerHeader());
                Header hd = h == null ? null : Header.unpack(h);
                if (hd == null) continue;
                c.start -= Waveform.SYM * (Waveform.FIRST_DATA + Waveform.withRefs(hd.mode.dataSyms(hd.len)));
                long abs = clock - n + c.start;
                boolean known = false;
                for (long[] d : done) known |= Math.abs(d[0] - abs) < 40;
                if (known || c.start + Waveform.SYM * 2 < 0) continue;
                c.h = hd;
                finish(c, true);
                continue;
            }
            if (c.h == null) {
                if (n < c.start + Waveform.SYM * Waveform.FIRST_DATA) continue;
                byte[] h = Codec.decodeHeader(new Demod(w, x, c.start).header());
                c.h = h == null ? null : Header.unpack(h);
                if (c.h == null) {
                    open.remove(q--);
                    if (h == null && c.value > SURE) lostAt = clock;
                    continue;
                }
            }
            if (n < c.start + Waveform.SYM * (Waveform.FIRST_DATA + Waveform.withRefs(c.h.mode.dataSyms(c.h.len)))) continue;
            open.remove(q--);
            finish(c, false);
        }
    }

    private void finish(Cand c, boolean trailer) {
        Header h = c.h;
        lostAt = 0;
        done.add(new long[]{clock - n + c.start});
        if (done.size() > 20) done.remove(0);
        int ds = h.mode.dataSyms(h.len);
        Demod d = new Demod(w, x, c.start);
        float[] llr = d.payload(ds, h.mode.bps, trailer);
        Info i = new Info();
        i.snrDb = d.snrDb; i.ppm = d.ppm; i.levelDb = level; i.viaTrailer = trailer; i.airMs = h.mode.airMs(h.len);
        if (h.len == 0) { out.onFrame(h, new byte[0], i); return; }
        for (Iterator<Map.Entry<String, Soft>> it = soft.entrySet().iterator(); it.hasNext(); )
            if (clock - it.next().getValue().at > 300L * Waveform.FS || soft.size() > 8) it.remove();
        String key = h.payloadKey();
        Soft s = soft.get(key);
        if (s == null) {
            s = new Soft();
            s.buf = new float[Turbo.get(h.mode.blockSize(h.len)).softLength()];
        }
        Codec.Decoded r = Codec.decodePayload(llr, h.len, h.mode, h.rv, s.buf);
        s.n++; s.at = clock;
        i.combined = s.n;
        i.iterations = r.iterations;
        if (r.payload != null) { soft.remove(key); i.rawBer = r.bitErrors / (float) r.bits; }
        else soft.put(key, s);
        out.onFrame(h, r.payload, i);
    }
}
