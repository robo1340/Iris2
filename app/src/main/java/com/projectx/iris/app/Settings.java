package com.projectx.iris.app;

import android.content.Context;
import android.content.SharedPreferences;

import com.projectx.iris.core.map.TileSource;
import com.projectx.iris.core.phy.Mode;

import java.util.Random;

/** All user settings, backed by SharedPreferences. */
public final class Settings {
    /** One-tap radio link settings. Everything that affects the link except the callsign. */
    public enum Preset {
        SLOW("Slow", "Longest range. Best for weak signals, hilly ground or moving on foot.", Mode.SLOW, 1000, 2500, 4, 2),
        MEDIUM("Medium", "Good range at twice the speed. Start here.", Mode.MEDIUM, 750, 2000, 4, 1),
        FAST("Fast", "Four times the speed of Slow, for good signals.", Mode.FAST, 500, 1500, 3, 1);

        public final String label, about;
        public final Mode mode;
        public final int lead, turnaround, tries, hops;

        Preset(String label, String about, Mode mode, int lead, int turnaround, int tries, int hops) {
            this.label = label; this.about = about; this.mode = mode; this.lead = lead;
            this.turnaround = turnaround; this.tries = tries; this.hops = hops;
        }
    }

    private final SharedPreferences p;

    Settings(Context c) {
        p = c.getSharedPreferences("iris", Context.MODE_PRIVATE);
        if (!p.contains("call")) {
            String[] w = {"APPLE", "BIRD", "BRAVE", "CEDAR", "CLOUD", "COMET", "CORAL", "EAGLE", "EMBER", "FALCN", "FERN", "FLINT", "FROST", "HAZEL",
                "HERON", "LEMON", "LUNAR", "MAPLE", "MISTY", "OCEAN", "OLIVE", "OTTER", "PEARL", "PINE", "QUAIL", "RIVER", "ROBIN", "SOLAR", "TIGER", "WILLO"};
            Random r = new Random();
            put("call", w[r.nextInt(w.length)] + (1 + r.nextInt(9)));
        }
    }

    private void put(String k, String v) { p.edit().putString(k, v).apply(); }
    private void put(String k, int v) { p.edit().putInt(k, v).apply(); }
    private void put(String k, boolean v) { p.edit().putBoolean(k, v).apply(); }

    public boolean welcomed() { return p.getBoolean("welcomed", false); }
    public void welcomed(boolean v) { put("welcomed", v); }
    /** The user wants the radio service to run. */
    public boolean running() { return p.getBoolean("running", false); }
    public void running(boolean v) { put("running", v); }

    public String call() { return p.getString("call", "NOCALL"); }
    public void call(String v) { put("call", v); }

    // ---- radio link
    public Mode mode() { return Mode.of(p.getInt("mode", Preset.MEDIUM.mode.ordinal())); }
    public void mode(Mode v) { put("mode", v.ordinal()); }
    public int lead() { return p.getInt("lead", Preset.MEDIUM.lead); }
    public void lead(int v) { put("lead", v); }
    public int turnaround() { return p.getInt("turnaround", Preset.MEDIUM.turnaround); }
    public void turnaround(int v) { put("turnaround", v); }
    public int tries() { return p.getInt("tries", Preset.MEDIUM.tries); }
    public void tries(int v) { put("tries", v); }
    public int hops() { return p.getInt("hops", Preset.MEDIUM.hops); }
    public void hops(int v) { put("hops", v); }

    public void apply(Preset s) {
        p.edit().putInt("mode", s.mode.ordinal()).putInt("lead", s.lead).putInt("turnaround", s.turnaround)
            .putInt("tries", s.tries).putInt("hops", s.hops).putBoolean("forward", true).apply();
    }

    /** The preset that matches the current settings, or null when they were changed by hand. */
    public Preset preset() {
        for (Preset s : Preset.values())
            if (mode() == s.mode && lead() == s.lead && turnaround() == s.turnaround && tries() == s.tries && hops() == s.hops && forwarding()) return s;
        return null;
    }

    public boolean forwarding() { return p.getBoolean("forward", true); }
    public void forwarding(boolean v) { put("forward", v); }

    // ---- audio
    /** Transmit audio level in percent. */
    public int txLevel() { return p.getInt("txLevel", 80); }
    public void txLevel(int v) { put("txLevel", v); }
    /** Raise the media volume to maximum while transmitting and restore it afterwards. */
    public boolean autoVolume() { return p.getBoolean("autoVolume", true); }
    public void autoVolume(boolean v) { put("autoVolume", v); }
    /** 0 automatic, 1 voice recognition, 2 microphone, 3 unprocessed */
    public int input() { return p.getInt("input", 0); }
    public void input(int v) { put("input", v); }

    /** Radio audio on the phone's speaker: Monitor.OFF, PACKETS or ALL. */
    public int speaker() { return p.getInt("speaker", Monitor.OFF); }
    public void speaker(int v) { put("speaker", v); }
    /** Percent, applied after the level has been evened out and before the phone's own volume. */
    public int speakerGain() { return p.getInt("speakerGain", 100); }
    public void speakerGain(int v) { put("speakerGain", v); }
    /** The highest gain at which this phone does not hear its own speaker through the cable. Found out by itself. */
    public float speakerCap() { return p.getInt("speakerLimit", 4000) / 100f; }
    public void speakerCap(float v) { put("speakerLimit", (int) (v * 100)); }
    /** The hint about the speaker's volume has been shown. */
    public boolean volumeHint() { return p.getBoolean("volumeHint", false); }
    public void volumeHint(boolean v) { put("volumeHint", v); }
    /** Ask at every start whether people also talk on the channel. */
    public boolean askChannel() { return p.getBoolean("askChannel", true); }
    public void askChannel(boolean v) { put("askChannel", v); }

    // ---- voice
    /** Send the voice message over and over. */
    public boolean voiceRepeat() { return p.getBoolean("voiceRepeat", false); }
    public void voiceRepeat(boolean v) { put("voiceRepeat", v); }
    public int voiceMinutes() { return Math.max(Voice.MIN_MINUTES, p.getInt("voiceMinutes", 10)); }
    public void voiceMinutes(int v) { put("voiceMinutes", v); }
    /** Wall clock time of the last repeat. Kept, so that turning it off and on again does not shorten the pause. */
    public long voiceLast() { return p.getLong("voiceLast", 0); }
    public void voiceLast(long v) { p.edit().putLong("voiceLast", v).apply(); }
    public String voiceName() { return p.getString("voiceName", "Recorded message"); }
    public void voiceName(String v) { put("voiceName", v); }

    // ---- chat
    /** "" = everyone */
    public String to() { return p.getString("to", ""); }
    public void to(String v) { put("to", v); }
    public boolean ack() { return p.getBoolean("ack", true); }
    public void ack(boolean v) { put("ack", v); }
    public boolean vibrate() { return p.getBoolean("vibrate", true); }
    public void vibrate(boolean v) { put("vibrate", v); }
    public boolean beaconAlerts() { return p.getBoolean("beaconAlerts", false); }
    public void beaconAlerts(boolean v) { put("beaconAlerts", v); }

    // ---- beacons
    public boolean beacon() { return p.getBoolean("beacon", false); }
    public void beacon(boolean v) { put("beacon", v); }
    public int beaconSec() { return p.getInt("beaconSec", 120); }
    public void beaconSec(int v) { put("beaconSec", v); }
    /** Send less often while standing still. */
    public boolean smart() { return p.getBoolean("smart", true); }
    public void smart(boolean v) { put("smart", v); }
    /** Text that goes out with every position beacon. */
    public String status() { return p.getString("status", ""); }
    public void status(String v) { put("status", v); }
    public boolean ackPosition() { return p.getBoolean("ackPosition", false); }
    public void ackPosition(boolean v) { put("ackPosition", v); }
    /** Seconds between waypoint broadcasts, 0 = only by hand. */
    public int waypointSec() { return p.getInt("waypointSec", 0); }
    public void waypointSec(int v) { put("waypointSec", v); }
    /** Minutes after which a position is drawn as stale. */
    public int staleMin() { return p.getInt("staleMin", 15); }
    public void staleMin(int v) { put("staleMin", v); }
    /** Hours after which a silent contact disappears, 0 = never. */
    public int dropHours() { return p.getInt("dropHours", 24); }
    public void dropHours(int v) { put("dropHours", v); }

    // ---- map
    public TileSource source() {
        String id = p.getString("source", "none");
        if (id.startsWith("own_") && !ownUrl().isEmpty()) return TileSource.custom(ownUrl(), 19);
        for (TileSource s : TileSource.BUILT_IN) if (s.id.equals(id)) return s;
        return TileSource.NONE;
    }
    public void source(TileSource s) { put("source", s.id); }
    public String ownUrl() { return p.getString("ownUrl", ""); }
    public void ownUrl(String v) { put("ownUrl", v); }
    public boolean cacheTiles() { return p.getBoolean("cacheTiles", true); }
    public void cacheTiles(boolean v) { put("cacheTiles", v); }
    public int cacheMb() { return p.getInt("cacheMb", 200); }
    public void cacheMb(int v) { put("cacheMb", v); }
    public boolean imperial() { return p.getBoolean("imperial", "US".equals(java.util.Locale.getDefault().getCountry())); }
    public void imperial(boolean v) { put("imperial", v); }
    public boolean tracks() { return p.getBoolean("tracks", true); }
    public void tracks(boolean v) { put("tracks", v); }
    /** Last map view: x, y (world units) and zoom. */
    public double[] view() {
        String[] s = p.getString("view", "").split(",");
        try { return new double[]{Double.parseDouble(s[0]), Double.parseDouble(s[1]), Double.parseDouble(s[2])}; }
        catch (RuntimeException e) { return null; }
    }
    public void view(double x, double y, double z) { put("view", x + "," + y + "," + z); }

    /** 0 off, 1 live layer, 2 favorites */
    public int osmand() { return p.getInt("osmand", 1); }
    public void osmand(int v) { put("osmand", v); }

    /** 0 follow the phone, 1 light, 2 dark */
    public int theme() { return p.getInt("theme", 0); }
    public void theme(int v) { put("theme", v); }
}
