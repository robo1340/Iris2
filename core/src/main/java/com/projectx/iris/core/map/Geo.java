package com.projectx.iris.core.map;

import java.util.Locale;

/** Web-mercator and great-circle helpers. World coordinates run from 0 to 1 in both axes, y pointing south. */
public final class Geo {
    private Geo() {}
    public static final double MAX_LAT = 85.0511;

    public static double x(double lon) { return (lon + 180) / 360; }
    public static double y(double lat) {
        double s = Math.sin(Math.toRadians(Math.max(-MAX_LAT, Math.min(MAX_LAT, lat))));
        return 0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI);
    }
    public static double lon(double x) { return x * 360 - 180; }
    public static double lat(double y) { return Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * y)))); }

    /** Ground metres covered by one world unit at a latitude. */
    public static double metresPerUnit(double lat) { return 40075016.686 * Math.cos(Math.toRadians(lat)); }

    public static double distance(double la1, double lo1, double la2, double lo2) {
        double a = Math.toRadians(la1), b = Math.toRadians(la2), dl = Math.toRadians(lo2 - lo1);
        double h = Math.pow(Math.sin((b - a) / 2), 2) + Math.cos(a) * Math.cos(b) * Math.pow(Math.sin(dl / 2), 2);
        return 2 * 6371008.8 * Math.asin(Math.min(1, Math.sqrt(h)));
    }

    public static double bearing(double la1, double lo1, double la2, double lo2) {
        double a = Math.toRadians(la1), b = Math.toRadians(la2), dl = Math.toRadians(lo2 - lo1);
        double t = Math.toDegrees(Math.atan2(Math.sin(dl) * Math.cos(b), Math.cos(a) * Math.sin(b) - Math.sin(a) * Math.cos(b) * Math.cos(dl)));
        return (t + 360) % 360;
    }

    public static String compass(double deg) {
        String[] n = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        return n[(int) Math.round((deg % 360 + 360) % 360 / 45) % 8];
    }

    public static String distanceText(double m, boolean imperial) {
        if (imperial) {
            double ft = m * 3.28084, mi = m / 1609.344;
            return ft < 1000 ? Math.round(ft) + " ft" : trim(String.format(Locale.US, mi < 10 ? "%.2f" : "%.0f", mi)) + " mi";
        }
        return m < 1000 ? Math.round(m) + " m" : trim(String.format(Locale.US, m < 10000 ? "%.2f" : "%.0f", m / 1000)) + " km";
    }

    private static String trim(String s) { return s.indexOf('.') < 0 ? s : s.replaceAll("0+$", "").replaceAll("\\.$", ""); }

    /** Largest 1-2-5 round length, in metres, that is not longer than max. */
    public static double niceLength(double max, boolean imperial) {
        if (imperial && max < 1609.344 && max >= 402.336) return max >= 804.672 ? 804.672 : 402.336; // half or quarter mile
        double u = imperial ? (max >= 1609.344 ? 1609.344 : 0.3048) : 1, v = max / u, p = Math.pow(10, Math.floor(Math.log10(v))), f = v / p;
        return (f >= 5 ? 5 : f >= 2 ? 2 : 1) * p * u;
    }
}
