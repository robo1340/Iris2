package com.projectx.iris.core.proto;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** A named place that a user shares. A waypoint frame always holds the sender's complete current list. */
public final class Waypoint {
    /** Lifetimes a sender can choose, in hours; 0 = until replaced. */
    public static final int[] LIFE_H = {0, 1, 3, 6, 12, 24, 72, 168};
    public static final int MAX_NAME = 24, MAX_COUNT = 8;
    public String name;
    public double lat, lon;
    public int life; // index into LIFE_H

    public Waypoint(String name, double lat, double lon, int life) { this.name = name; this.lat = lat; this.lon = lon; this.life = life; }

    public static byte[] pack(List<Waypoint> l) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (int i = 0; i < l.size() && i < MAX_COUNT; i++) {
            Waypoint w = l.get(i);
            byte[] n = Text.cut(w.name, MAX_NAME).getBytes(StandardCharsets.UTF_8);
            Bits b = new Bits(8);
            b.put(Math.round((w.lat + 90) / 180 * ((1 << 25) - 1)), 25);
            b.put(Math.round((w.lon + 540) % 360 / 360 * (1 << 26)) & (1 << 26) - 1, 26);
            b.put(w.life, 3);
            b.put(n.length, 5);
            o.write(b.d, 0, 8);
            o.write(n, 0, n.length);
        }
        return o.toByteArray();
    }

    public static List<Waypoint> unpack(byte[] d) {
        List<Waypoint> l = new ArrayList<Waypoint>();
        for (int p = 0; p + 8 <= d.length; ) {
            Bits b = new Bits(Arrays.copyOfRange(d, p, p + 8));
            double la = b.get(25) * 180.0 / ((1 << 25) - 1) - 90, lo = b.get(26) * 360.0 / (1 << 26) - 180;
            int life = (int) b.get(3), n = (int) b.get(5);
            p += 8;
            if (p + n > d.length) break;
            l.add(new Waypoint(new String(d, p, n, StandardCharsets.UTF_8), la, lo, life));
            p += n;
        }
        return l;
    }
}
