package com.projectx.iris.core.proto;

/** A GPS fix, 12 bytes on air (the old JSON text needed about 65). */
public final class Position {
    public static final int BYTES = 12;
    public double lat, lon;
    /** NaN when unknown. */
    public float altitude = Float.NaN, speed = Float.NaN, heading = Float.NaN;
    /** Metres, NaN when unknown. */
    public float accuracy = Float.NaN;
    /** Age of the fix in minutes when it was sent. */
    public int ageMin;
    /** Battery percent of the sender, -1 unknown. */
    public int battery = -1;
    private static final int[] ACC = {5, 10, 25, 50, 100, 250, 1000};
    private static final int[] AGE = {0, 1, 2, 3, 5, 8, 12, 20, 30, 45, 60, 120, 240, 480, 960, 1440};

    public Position() {}
    public Position(double lat, double lon) { this.lat = lat; this.lon = lon; }

    public byte[] pack() {
        Bits b = new Bits(BYTES);
        b.put(Math.round((Math.max(-90, Math.min(90, lat)) + 90) / 180 * ((1 << 25) - 1)), 25);
        b.put(Math.round((lon + 540) % 360 / 360 * (1 << 26)) & (1 << 26) - 1, 26);
        b.put(altitude != altitude ? 0 : clamp(altitude + 1001, 1, 16383), 14);
        b.put(speed != speed ? 255 : clamp(speed * 2, 0, 254), 8);
        b.put(heading != heading ? 63 : clamp((heading % 360 + 360) % 360 / 360 * 60, 0, 60) % 60, 6);
        int a = 7;
        if (accuracy == accuracy) for (int i = 6; i >= 0; i--) if (accuracy <= ACC[i]) a = i;
        b.put(a, 3);
        int g = 15;
        for (int i = 15; i >= 0; i--) if (ageMin <= AGE[i]) g = i;
        b.put(g, 4);
        b.put(battery < 0 ? 15 : clamp(battery / 100f * 14, 0, 14), 4);
        b.put(0, 6);
        return b.d;
    }

    public static Position unpack(byte[] d) {
        Bits b = new Bits(d);
        Position p = new Position();
        p.lat = b.get(25) * 180.0 / ((1 << 25) - 1) - 90;
        p.lon = b.get(26) * 360.0 / (1 << 26) - 180;
        int v = (int) b.get(14); if (v > 0) p.altitude = v - 1001;
        v = (int) b.get(8); if (v < 255) p.speed = v / 2f;
        v = (int) b.get(6); if (v < 60) p.heading = v * 6;
        v = (int) b.get(3); if (v < 7) p.accuracy = ACC[v];
        p.ageMin = AGE[(int) b.get(4)];
        v = (int) b.get(4); if (v < 15) p.battery = Math.round(v * 100 / 14f);
        return p;
    }

    private static int clamp(float v, int lo, int hi) { return Math.max(lo, Math.min(hi, Math.round(v))); }
}
