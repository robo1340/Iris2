package com.projectx.iris.core.proto;

import com.projectx.iris.core.phy.Mode;
import com.projectx.iris.core.phy.Receiver;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Everything between "the user pressed send" and "put this frame on the air": queueing by priority, acknowledgements,
 * retries, forwarding, duplicate suppression and polite channel access. It has no threads and no clock of its own;
 * callers pass the time, which makes it testable.
 */
public final class Mesh {
    public interface Listener {
        void onText(Header h, String text, Receiver.Info i, long now);
        void onPosition(Header h, Position p, String status, Receiver.Info i, long now);
        void onWaypoints(Header h, List<Waypoint> w, Receiver.Info i, long now);
        /** @param heardSnr how well the other side heard us, dB */
        void onAck(int seq, String by, int heardSnr, Position p, Receiver.Info i, long now);
        /** Another station repeated our message. */
        void onRelayed(int seq, String by);
        /** left = tries still to come, -1 = gave up. */
        void onRetry(int seq, int left);
        void onSent(Header h);
    }

    /** One frame ready for the transmitter. */
    public static final class Tx {
        public final Header h;
        public final byte[] payload;
        final int priority;
        long notBefore;
        int copies; // times we heard somebody else forward it
        Tx(Header h, byte[] payload, int priority, long notBefore) { this.h = h; this.payload = payload; this.priority = priority; this.notBefore = notBefore; }
    }

    private static final class Pending { Tx tx; int triesLeft; long retryAt; boolean queued; }

    public static final int P_ACK = 0, P_TEXT = 1, P_BEACON = 2, P_FORWARD = 3, MAX_QUEUE = 40;
    public static final int MAX_PAYLOAD = 300;

    // settings, written by the service
    public volatile String myCall = "NOCALL";
    public volatile boolean forwarding = true;
    public volatile int hops = 1;
    public volatile Mode mode = Mode.MEDIUM;
    public volatile int leadMs = 750;
    /** Transmissions of a message that wants an acknowledgement, first one included. */
    public volatile int tries = 4;
    /** Quiet time after any transmission. Must be longer than the VOX hang time of the radios. */
    public volatile int turnaroundMs = 2000;
    /** Position to add to acknowledgements, or null. */
    public volatile Position ackPosition;

    public final Stats stats;
    private final Listener out;
    private final Random rnd;
    private final List<Tx> queue = new ArrayList<Tx>();
    private final Map<Integer, Pending> pending = new LinkedHashMap<Integer, Pending>();
    private final LinkedHashMap<String, Long> seen = new LinkedHashMap<String, Long>();
    private long quietUntil, busySince;
    private int nextSeq;

    public Mesh(Listener l, Random r) { this(l, r, new Stats()); }

    public Mesh(Listener l, Random r, Stats s) { out = l; rnd = r; stats = s; nextSeq = r.nextInt(Header.MAX_SEQ + 1); }

    private Header header(int type, String dst, int len) {
        Header h = new Header();
        h.type = type; h.src = h.link = myCall; h.dst = dst; h.mode = mode; h.hops = h.hopsLeft = hops; h.len = len;
        h.seq = nextSeq = (nextSeq + 1) & Header.MAX_SEQ;
        return h;
    }

    /** Queues a text. Returns its sequence number, or -1 when it is too long or the queue is full. */
    public synchronized int sendText(String text, String dst, boolean ack, long now) {
        byte[] p = Text.pack(text);
        if (p.length > MAX_PAYLOAD || p.length == 0) return -1;
        Header h = header(Header.TEXT, dst, p.length);
        h.ackRequested = ack && !dst.isEmpty();
        return track(new Tx(h, p, P_TEXT, now));
    }

    /** Asks a station to answer, to check the link in both directions. */
    public synchronized int sendPing(String dst, long now) {
        Header h = header(Header.PING, dst, 0);
        h.ackRequested = true;
        return track(new Tx(h, new byte[0], P_TEXT, now));
    }

    private int track(Tx t) {
        if (!add(t)) return -1;
        if (t.h.ackRequested) {
            Pending p = new Pending();
            p.tx = t; p.triesLeft = Math.max(1, tries) - 1; p.retryAt = Long.MAX_VALUE; p.queued = true;
            pending.put(t.h.seq, p);
        }
        return t.h.seq;
    }

    public synchronized boolean sendPosition(Position p, String status, long now) {
        byte[] a = p.pack(), t = Text.pack(status);
        byte[] d = java.util.Arrays.copyOf(a, a.length + t.length);
        System.arraycopy(t, 0, d, a.length, t.length);
        if (d.length > MAX_PAYLOAD) return false;
        // a newer beacon replaces one that is still waiting for a free channel
        drop(Header.POSITION);
        return add(new Tx(header(Header.POSITION, "", d.length), d, P_BEACON, now));
    }

    public synchronized boolean sendWaypoints(List<Waypoint> w, long now) {
        byte[] d = Waypoint.pack(w);
        if (d.length > MAX_PAYLOAD) return false;
        drop(Header.WAYPOINTS);
        // an empty list is legal, it withdraws all waypoints
        return add(new Tx(header(Header.WAYPOINTS, "", d.length), d, P_BEACON, now));
    }

    private void drop(int type) {
        for (Iterator<Tx> i = queue.iterator(); i.hasNext(); ) { Tx t = i.next(); if (t.h.type == type && t.h.src.equals(myCall)) i.remove(); }
    }

    private boolean add(Tx t) {
        if (queue.size() >= MAX_QUEUE) return false;
        queue.add(t);
        return true;
    }

    /** Stops trying to deliver a message. */
    public synchronized void cancel(int seq) {
        Pending p = pending.remove(seq);
        if (p != null) queue.remove(p.tx);
    }

    public synchronized int queued() { return queue.size(); }

    /**
     * Next frame to transmit now, or null.
     * @param busy channel is in use right now
     */
    public synchronized Tx poll(long now, boolean busy) {
        for (Iterator<Map.Entry<Integer, Pending>> i = pending.entrySet().iterator(); i.hasNext(); ) {
            Map.Entry<Integer, Pending> e = i.next();
            Pending p = e.getValue();
            if (p.queued || now < p.retryAt) continue;
            if (p.triesLeft <= 0) { i.remove(); stats.undelivered++; out.onRetry(e.getKey(), -1); continue; }
            Header h = p.tx.h.copy();
            h.rv = h.rv + 1 & 3;
            p.tx = new Tx(h, p.tx.payload, P_TEXT, now);
            p.triesLeft--;
            p.queued = true;
            stats.txRetries++;
            queue.add(p.tx);
            out.onRetry(e.getKey(), p.triesLeft);
        }
        if (busy) {
            if (busySince == 0) busySince = now;
            // Someone holding the channel for ages is noise or an open squelch; do not stay silent forever.
            if (now - busySince < 30000) {
                quietUntil = Math.max(quietUntil, now + 300 + rnd.nextInt(700));
                return null;
            }
        } else busySince = 0;
        if (now < quietUntil) return null;
        Tx best = null;
        for (Tx t : queue) if (t.notBefore <= now && (best == null || t.priority < best.priority)) best = t;
        if (best != null) queue.remove(best);
        return best;
    }

    /** Keeps the channel free until then, for example for an answer to a voice transmission. */
    public synchronized void hold(long until) { quietUntil = Math.max(quietUntil, until); busySince = 0; }

    /** The transmitter reports that a frame has left completely. */
    public synchronized void sent(Tx t, long now) {
        quietUntil = now + turnaroundMs + rnd.nextInt(800);
        busySince = 0;
        stats.txFrames++;
        stats.txAirMs += leadMs + t.h.mode.airMs(t.h.len);
        stats.txBytes += t.h.len;
        if (!t.h.src.equals(myCall)) stats.txForwarded++;
        if (t.h.type == Header.ACK) stats.txAcks++;
        remember(key(t.h), now);
        Pending p = t.h.src.equals(myCall) ? pending.get(t.h.seq) : null;
        if (p != null && p.tx == t) { p.queued = false; p.retryAt = now + ackTimeout(t.h) + rnd.nextInt(2000); }
        out.onSent(t.h);
    }

    /** Time for the message to travel all hops and for the answer to come back. */
    long ackTimeout(Header h) {
        int ack = leadMs + Mode.MEDIUM.airMs(ackPosition == null ? 0 : Position.BYTES) * (h.mode == Mode.SLOW ? 2 : 1);
        int msg = leadMs + h.mode.airMs(h.len);
        return (h.hops + 1L) * (turnaroundMs + 1500 + ack) + (long) h.hops * (turnaroundMs + 2500 + msg);
    }

    private static String key(Header h) { return h.type + "/" + h.src + "/" + h.dst + "/" + h.seq + "/" + h.rv; }

    private boolean remember(String k, long now) {
        boolean fresh = seen.put(k, now) == null;
        for (Iterator<Long> i = seen.values().iterator(); i.hasNext(); ) if (now - i.next() > 600000 || seen.size() > 500) i.remove(); else break;
        return fresh;
    }

    public synchronized void onHeaderLost(long now) {
        stats.rxHeaderLost++;
        note("", null, false, now);
    }

    private void note(String from, Receiver.Info i, boolean ok, long now) {
        Stats.Sample s = new Stats.Sample();
        s.time = now; s.from = from; s.ok = ok;
        s.snrDb = i == null ? Float.NaN : i.snrDb; s.ber = i == null ? Float.NaN : i.rawBer;
        stats.sample(s);
    }

    /** A frame arrived. payload is null when only the header could be decoded. */
    public synchronized void onFrame(Header h, byte[] payload, Receiver.Info i, long now) {
        if (h.link.equals(myCall)) return; // our own audio, looped back
        quietUntil = Math.max(quietUntil, now + turnaroundMs / 2 + rnd.nextInt(600));
        note(h.link, i, payload != null, now);
        stats.rxAirMs += i.airMs;
        stats.lastPpm = i.ppm;
        if (payload == null) { stats.rxPayloadLost++; return; }
        stats.rxOk++;
        stats.rxBytes += payload.length;
        if (i.combined > 1) stats.rxCombined++;
        if (i.viaTrailer) stats.rxTrailer++;

        String k = key(h);
        if (h.src.equals(myCall)) {
            remember(k, now);
            Pending q = pending.get(h.seq);
            if (q != null && !q.queued) q.retryAt = Math.max(q.retryAt, now + ackTimeout(h)); // it is on its way, be patient
            if (q != null || h.type == Header.TEXT) out.onRelayed(h.seq, h.link);
            return;
        }
        boolean fresh = remember(k, now);
        if (!fresh) {
            stats.rxDuplicates++;
            for (Iterator<Tx> it = queue.iterator(); it.hasNext(); ) { // two others already repeated it: we need not
                Tx t = it.next();
                if (!t.h.src.equals(myCall) && key(t.h).equals(k) && ++t.copies >= 2) it.remove();
            }
            return;
        }
        boolean forMe = h.dst.equals(myCall);
        if (h.type == Header.ACK) for (Iterator<Tx> it = queue.iterator(); it.hasNext(); ) { // already delivered, no need to relay it
            Tx t = it.next();
            if (t.priority == P_FORWARD && t.h.src.equals(h.dst) && t.h.dst.equals(h.src) && t.h.seq == h.seq) it.remove();
        }
        if (h.ackRequested && forMe) ack(h, i, now);
        else if (h.hopsLeft > 0 && forwarding && !forMe) {
            Header f = h.copy();
            f.hopsLeft--;
            f.link = myCall;
            add(new Tx(f, payload, h.type == Header.ACK ? P_ACK : P_FORWARD, now + turnaroundMs + rnd.nextInt(2500)));
        }
        // a retry of something we already showed must be acknowledged again, but not shown again
        if (h.type != Header.ACK && !remember("shown/" + h.type + "/" + h.src + "/" + h.seq, now)) return;
        switch (h.type) {
            case Header.TEXT:
                stats.rxText++;
                out.onText(h, Text.unpack(payload, 0), i, now);
                break;
            case Header.POSITION:
                if (payload.length < Position.BYTES) return;
                stats.rxPositions++;
                out.onPosition(h, Position.unpack(payload), Text.unpack(payload, Position.BYTES), i, now);
                break;
            case Header.WAYPOINTS:
                stats.rxWaypoints++;
                out.onWaypoints(h, Waypoint.unpack(payload), i, now);
                break;
            case Header.ACK:
                Position p = payload.length >= Position.BYTES ? Position.unpack(payload) : null;
                if (forMe) {
                    Pending q = pending.remove(h.seq);
                    if (q != null) { queue.remove(q.tx); stats.delivered++; }
                    stats.rxAcks++;
                    if (remember("acked/" + h.src + "/" + h.seq, now)) out.onAck(h.seq, h.src, h.aux - 10, p, i, now);
                } else if (p != null) out.onPosition(h, p, "", i, now);
                break;
            default:
        }
    }

    private void ack(Header h, Receiver.Info i, long now) {
        Position p = ackPosition;
        byte[] d = p == null ? new byte[0] : p.pack();
        Header a = header(Header.ACK, h.src, d.length);
        a.seq = h.seq; a.rv = h.rv;
        a.hops = a.hopsLeft = h.hops;
        a.mode = h.mode == Mode.SLOW ? Mode.SLOW : Mode.MEDIUM;
        a.aux = Math.max(0, Math.min(63, Math.round(i.snrDb) + 10));
        add(new Tx(a, d, P_ACK, now + turnaroundMs));
    }
}
