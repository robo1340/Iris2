package com.projectx.iris.app;

import java.text.DateFormat;
import java.util.Date;
import java.util.Locale;

/** Text formatting shared by screens and notifications. */
final class Fmt {
    private Fmt() {}

    static String ago(long ms) {
        long s = Math.max(0, ms / 1000);
        if (s < 10) return "just now";
        if (s < 90) return s + " s ago";
        if (s < 5400) return Math.round(s / 60.0) + " min ago";
        if (s < 129600) return Math.round(s / 3600.0) + " h ago";
        return Math.round(s / 86400.0) + " days ago";
    }

    static String clock(long t) {
        boolean today = System.currentTimeMillis() - t < 20 * 3600000L;
        return (today ? DateFormat.getTimeInstance(DateFormat.SHORT) : DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)).format(new Date(t));
    }

    static String bytes(long b) {
        if (b < 1000) return b + " B";
        if (b < 1000000) return Math.round(b / 1000.0) + " kB";
        return String.format(Locale.US, b < 1e10 ? "%.1f %s" : "%.0f %s", b < 1000000000 ? b / 1e6 : b / 1e9, b < 1000000000 ? "MB" : "GB");
    }

    static String seconds(int ms) { return String.format(Locale.US, "%.1f s", ms / 1000.0); }

    static String every(int sec) {
        if (sec == 0) return "Only by hand";
        if (sec < 60) return "Every " + sec + " seconds";
        if (sec == 60) return "Every minute";
        return sec < 3600 ? "Every " + sec / 60 + " minutes" : sec == 3600 ? "Every hour" : "Every " + sec / 3600 + " hours";
    }

    static String db(float v) { return v != v ? "\u2013" : Math.round(v) + " dB"; }

    static String signal(float snr) { return snr != snr ? "unknown" : snr >= 15 ? "strong" : snr >= 7 ? "good" : snr >= 2 ? "fair" : "weak"; }

    static String coords(double lat, double lon) { return String.format(Locale.US, "%.5f, %.5f", lat, lon); }

    static String duration(long ms) {
        long s = ms / 1000;
        return s < 60 ? s + " s" : s < 3600 ? s / 60 + " min " + s % 60 + " s" : s / 3600 + " h " + s % 3600 / 60 + " min";
    }
}
