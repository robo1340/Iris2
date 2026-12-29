package com.projectx.iris.core.proto;

import com.projectx.iris.core.phy.Mode;

import java.util.Locale;

/** The 160 bit frame header. It is always sent with the strongest coding, whatever the payload mode is. */
public final class Header {
    public static final int TEXT = 0, POSITION = 1, WAYPOINTS = 2, ACK = 3, PING = 4;
    public static final int VERSION = 1, BYTES = 20, MAX_LEN = 511, MAX_SEQ = 16383;
    private static final String CHARS = " ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-/_";

    public int type;
    public Mode mode = Mode.MEDIUM;
    /** Transmission attempt, 0..3. Doubles as the turbo code redundancy version. */
    public int rv;
    public int hopsLeft, hops;
    public boolean ackRequested;
    public int len;
    /** Originator, final destination ("" = everyone) and the station that put this copy on the air. */
    public String src = "", dst = "", link = "";
    public int seq;
    /** Small extra field; acknowledgements carry the SNR at which the message was heard. */
    public int aux;

    public byte[] pack() {
        Bits b = new Bits(BYTES);
        b.put(VERSION, 2); b.put(type, 4); b.put(mode.ordinal(), 2);
        b.put(rv, 2); b.put(hopsLeft, 3); b.put(hops, 3);
        b.put(ackRequested ? 1 : 0, 1); b.put(0, 6); b.put(len, 9);
        call(b, src); call(b, dst); call(b, link);
        b.put(seq, 14); b.put(aux, 6);
        return b.d;
    }

    /** Returns null when the header comes from an incompatible version. */
    public static Header unpack(byte[] d) {
        Bits b = new Bits(d);
        if (b.get(2) != VERSION) return null;
        Header h = new Header();
        h.type = (int) b.get(4); h.mode = Mode.of((int) b.get(2));
        h.rv = (int) b.get(2); h.hopsLeft = (int) b.get(3); h.hops = (int) b.get(3);
        h.ackRequested = b.get(1) == 1; b.get(6); h.len = (int) b.get(9);
        h.src = call(b); h.dst = call(b); h.link = call(b);
        h.seq = (int) b.get(14); h.aux = (int) b.get(6);
        return h;
    }

    public Header copy() { return unpack(pack()); }

    /** Two frames with the same key carry the same payload, so their soft bits can be added together. */
    public String payloadKey() { return type + "/" + src + "/" + dst + "/" + seq + "/" + len; }

    public boolean isBroadcast() { return dst.isEmpty(); }

    private static void call(Bits b, String s) {
        for (int i = 0; i < 6; i++) b.put(i < s.length() ? Math.max(0, CHARS.indexOf(s.charAt(i))) : 0, 6);
    }

    private static String call(Bits b) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 6; i++) { int c = (int) b.get(6); s.append(c < CHARS.length() ? CHARS.charAt(c) : '?'); }
        return s.toString().trim();
    }

    /** Upper case, legal characters only, at most six. */
    public static String cleanCall(String s) {
        StringBuilder o = new StringBuilder();
        for (char c : s.toUpperCase(Locale.US).toCharArray())
            if (c != ' ' && CHARS.indexOf(c) >= 0 && o.length() < 6) o.append(c);
        return o.toString();
    }
}
