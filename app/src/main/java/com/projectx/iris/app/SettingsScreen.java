package com.projectx.iris.app;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.projectx.iris.core.map.TileStore;
import com.projectx.iris.core.phy.Mode;
import com.projectx.iris.core.proto.Header;
import com.projectx.iris.core.proto.Stats;

import java.util.Locale;

final class SettingsScreen implements Screen {
    private static final int MAIN = 0, RADIO = 1, STATS = 2, MAP = 3, RELIABLE = 4, CHIRP = 5;
    private final Ui ui;
    private final App app = App.get;
    private final Settings set = app.settings;
    private final ScrollView root;
    private final LinearLayout list;
    private int page = MAIN, ticks;
    private TextView levelText;
    private Meter meter;
    private ChirpPage chirp;

    SettingsScreen(Ui ui) {
        this.ui = ui;
        root = new ScrollView(ui.a);
        list = ui.col();
        list.setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(28));
        root.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        fill();
    }

    void open(int p) {
        if (p != CHIRP) app.sounder.send = app.sounder.listening = false;
        page = p; fill(); root.scrollTo(0, 0);
    }
    void stats() { open(STATS); }

    private void changed() { RadioService r = RadioService.get(); if (r != null) r.applySettings(); app.changed(App.SETTINGS); }

    private void fill() {
        list.removeAllViews();
        levelText = null; meter = null; chirp = null;
        if (page != MAIN) {
            LinearLayout h = ui.row();
            Icon b = new Icon(ui.a, "back", Ui.text, 26);
            b.setBackground(ui.press(0, 12));
            b.setContentDescription("Back");
            b.setOnClickListener(v -> open(MAIN));
            h.addView(b, Ui.lp(ui.dp(48), ui.dp(48)));
            h.addView(ui.bold(page == RADIO ? "Radio link details" : page == STATS ? "Statistics" : page == MAP ? "Maps and storage" : page == CHIRP ? "Channel test" : "Reliability", 20), Ui.grow());
            list.addView(h, ui.top(Ui.fill(), 8));
        }
        switch (page) {
            case RADIO: radio(); break;
            case STATS: statistics(); break;
            case MAP: maps(); break;
            case RELIABLE: reliability(); break;
            case CHIRP: chirp = new ChirpPage(ui, list); break;
            default: main();
        }
    }

    private void intro(String s) {
        TextView t = ui.text(s, 14, Ui.muted);
        t.setPadding(ui.dp(6), 0, ui.dp(6), 0);
        list.addView(t, ui.top(Ui.fill(), 6));
    }

    // ------------------------------------------------------------------------------------------- main page

    private void main() {
        LinearLayout g = ui.group(list, null);
        Settings.Preset p = set.preset();
        ui.value(g, "Radio link", p == null ? "Changed by hand under Radio link details" : p.about, (p == null ? "Custom" : p.label) + "  \u25be", this::pickPreset);
        ui.value(g, "My callsign", "Up to 6 letters and digits, different for every station", set.call(), () ->
            ui.prompt("My callsign", "Everyone needs a different one. On amateur radio frequencies use the callsign on your licence.", set.call(), "Callsign",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, 6, v -> Header.cleanCall(v).isEmpty() ? "Enter at least one letter" : null,
                v -> { set.call(Header.cleanCall(v)); changed(); }));
        int bad = problems();
        if (bad > 0) {
            LinearLayout w = ui.group(list, null);
            ui.value(w, bad == 1 ? "1 thing can stop Iris in the background" : bad + " things can stop Iris in the background", "Fix it so that beacons go out with the screen locked", "Fix", () -> open(RELIABLE));
        }

        g = ui.group(list, "Radio");
        boolean on = RadioService.get() != null;
        ui.toggle(g, "Radio service", on ? "Listening, also with the screen off" : "Off. Nothing is sent or received.", on, v -> { if (v) ui.a.startRadio(); else RadioService.stop(ui.a); });
        final String[] hear = {"Off", "Iris packets only", "Everything"};
        String trouble = on ? RadioService.get().speakerProblem() : "";
        ui.value(g, "Hear the radio", set.speaker() != Monitor.OFF && !trouble.isEmpty() ? trouble : "Through the phone's speaker, with the cable in", hear[set.speaker()], () ->
            ui.choose("Hear the radio through the phone", hear, new String[]{"The phone stays silent.",
                "Hear how clean or distorted each packet arrives, right after it is complete. Voice stays silent.", "Voice and packets, whatever the radio receives."}, set.speaker(), i -> {
                    set.speaker(i);
                    if (i == Monitor.PACKETS) set.askChannel(false); // the question at the start has no such answer and would undo it
                    app.changed(App.SETTINGS);
                    if (i != Monitor.OFF && !set.volumeHint()) volumeHint();
                }));
        ui.item(g, "Statistics", "Audio level, signal quality, counters", null, this::stats);
        ui.item(g, "Radio link details", "Speed, tones, retries, relaying", null, () -> open(RADIO));

        g = ui.group(list, "Messages");
        ui.toggle(g, "Vibrate", "Messages never ring: that sound would go out over the radio", set.vibrate(), v -> { set.vibrate(v); });
        ui.toggle(g, "Vibrate for every beacon", "Otherwise only for new stations and new texts", set.beaconAlerts(), v -> { set.beaconAlerts(v); });
        ui.toggle(g, "Add my position to confirmations", "Others learn where you are when they write to you", set.ackPosition(), v -> { set.ackPosition(v); changed(); });
        ui.item(g, "Delete all messages", null, null, () -> ui.confirm("Delete all messages?", "They are removed from this phone only.", "Delete", () -> { app.book.clearMessages(); app.changed(App.MESSAGES); }));

        g = ui.group(list, "Map and contacts");
        ui.item(g, "Maps and storage", app.tiles == null ? null : Fmt.bytes(app.tiles.bytes()) + " used", null, () -> open(MAP));
        ui.value(g, "Position becomes stale", "Shown hollow and grey after this time", minutes(set.staleMin()), () -> {
            final int[] v = {5, 10, 15, 30, 60, 180};
            pick("Position becomes stale after", v, set.staleMin(), SettingsScreen::minutes, x -> { set.staleMin(x); app.changed(App.SETTINGS | App.CONTACTS); });
        });
        ui.value(g, "Forget silent stations", null, set.dropHours() == 0 ? "Never" : hours(set.dropHours()), () -> {
            final int[] v = {1, 3, 12, 24, 72, 168, 0};
            pick("Forget stations not heard for", v, set.dropHours(), x -> x == 0 ? "Never" : hours(x), x -> { set.dropHours(x); fill(); });
        });
        ui.item(g, "Clear all contacts", "Also removes them from the map and OsmAnd", null, () -> ui.confirm("Clear all contacts?", "Stations come back when they are heard again.", "Clear", () -> {
            app.book.clearContacts(); app.changed(App.CONTACTS); RadioService r = RadioService.get(); if (r != null) r.refreshOsmAnd();
        }));
        RadioService r = RadioService.get();
        ui.value(g, "OsmAnd", r != null ? r.osmandState() : OsmAnd.installed(ui.a) == null ? "Not installed. Use the Map tab instead." : "Connects when the radio runs", new String[]{"Off", "Live layer", "Favorites"}[set.osmand()], () ->
            ui.choose("Show stations in OsmAnd", new String[]{"Off", "Live layer", "Favorites"},
                new String[]{"Only use the Map tab", "Recommended. Stale stations are marked and vanish by themselves.", "Like Iris 1. Stations are written to a favorites group."}, set.osmand(), i -> { set.osmand(i); changed(); }));
        ui.value(g, "Units", null, set.imperial() ? "Miles, feet" : "Kilometers", () -> { set.imperial(!set.imperial()); app.changed(App.SETTINGS | App.CONTACTS); });

        g = ui.group(list, "For experts");
        ui.item(g, "Channel test", "Measures which tones a radio lets through. Not needed for normal use.", null, () -> open(CHIRP));

        g = ui.group(list, "App");
        ui.item(g, "Reliability", bad == 0 ? "Everything is set up for background use" : "Needs attention", null, () -> open(RELIABLE));
        ui.value(g, "Appearance", null, new String[]{"Like the phone", "Light", "Dark"}[set.theme()], () ->
            ui.choose("Appearance", new String[]{"Like the phone", "Light", "Dark"}, null, set.theme(), i -> { set.theme(i); ui.a.recreate(); }));
        ui.item(g, "Iris " + BuildInfo.VERSION, "Text and positions over any voice radio. Not compatible with Iris 1 on the air.", null, null);
    }

    private void pickPreset() {
        final Settings.Preset[] v = Settings.Preset.values();
        String[] n = new String[v.length], s = new String[v.length];
        int sel = -1;
        for (int i = 0; i < v.length; i++) {
            n[i] = v[i].label;
            s[i] = v[i].about + " A short text takes " + Fmt.seconds(v[i].lead + v[i].mode.airMs(30)) + ".";
            if (v[i] == set.preset()) sel = i;
        }
        ui.choose("Radio link", n, s, sel, i -> { set.apply(v[i]); changed(); ui.toast("Stations with different presets still understand each other."); });
    }

    private interface Name { String of(int v); }

    private void pick(String title, final int[] v, int now, Name f, final Ui.OnInt r) {
        String[] n = new String[v.length];
        int sel = -1;
        for (int i = 0; i < v.length; i++) { n[i] = f.of(v[i]); if (v[i] == now) sel = i; }
        ui.choose(title, n, null, sel, i -> r.set(v[i]));
    }

    private static String loudness(int v) { return v < 100 ? "Quiet" : v == 100 ? "Normal" : v == 200 ? "Loud" : "Very loud"; }
    private static String minutes(int m) { return m < 60 ? m + " minutes" : m == 60 ? "1 hour" : m / 60 + " hours"; }
    private static String hours(int h) { return h == 1 ? "1 hour" : h < 48 ? h + " hours" : h / 24 + " days"; }
    private static String ms(int v) { return String.format(Locale.US, "%.2f s", v / 1000f); }

    // ------------------------------------------------------------------------------------------- radio link details

    private void radio() {
        intro("The presets on the previous page set all of this at once. Receiving always works with every speed.");
        LinearLayout g = ui.group(list, "Sending");
        ui.value(g, "Speed", "Slower gets through weaker signals", set.mode().label, () -> ui.choose("Speed", new String[]{"Slow", "Medium", "Fast", "Turbo"}, new String[]{
            "About 500 bit/s, header sent twice", "About 1000 bit/s", "About 2000 bit/s, 16-QAM", "About 3800 bit/s, 16-QAM, strong signals only"}, set.mode().ordinal(), i -> { set.mode(Mode.of(i)); changed(); }));
        ui.value(g, "Opening tone", "Keys the VOX and opens the squelch at the other end. Make it longer when the start of messages gets lost.", ms(set.lead()), () ->
            pick("Opening tone", new int[]{250, 400, 500, 750, 1000, 1500, 2000, 3000}, set.lead(), SettingsScreen::ms, v -> { set.lead(v); changed(); }));
        ui.value(g, "Pause between transmissions", "Must be longer than the VOX of the radios holds on", ms(set.turnaround()), () ->
            pick("Pause between transmissions", new int[]{500, 1000, 1500, 2000, 2500, 3000, 4000, 5000}, set.turnaround(), SettingsScreen::ms, v -> { set.turnaround(v); changed(); }));
        ui.value(g, "Tries until confirmed", "Repeats are combined at the receiver, so each one helps", "" + set.tries(), () ->
            pick("Send a message up to", new int[]{1, 2, 3, 4, 5, 6, 8}, set.tries(), v -> v == 1 ? "once" : v + " times", v -> { set.tries(v); changed(); }));
        g = ui.group(list, "Relaying");
        ui.value(g, "Relay my messages over", "Other stations pass them on this many times", set.hops() == 0 ? "No relays" : set.hops() == 1 ? "1 relay" : set.hops() + " relays", () ->
            pick("Relay my messages over", new int[]{0, 1, 2, 3, 4}, set.hops(), v -> v == 0 ? "No relays" : v == 1 ? "1 relay" : v + " relays", v -> { set.hops(v); changed(); }));
        ui.toggle(g, "Relay for others", "Pass on what other stations ask to have relayed", set.forwarding(), v -> { set.forwarding(v); changed(); });
        g = ui.group(list, "Sound");
        ui.value(g, "Transmit level", "Louder is better than too quiet. The signal survives a slightly overdriven radio.", set.txLevel() + "%", () ->
            pick("Transmit level", new int[]{20, 30, 40, 50, 60, 70, 80, 90, 100}, set.txLevel(), v -> v + "%", v -> { set.txLevel(v); changed(); }));
        ui.toggle(g, "Full volume while sending", RadioService.get() != null && RadioService.get().volumeLimited() ? "Limited by Android until you tap OK on its volume warning. Close and reopen Iris to see it again." : "Sets the media volume to maximum and restores it afterwards", set.autoVolume(), v -> { set.autoVolume(v); });
        final int[] gains = {50, 100, 200, 400};
        ui.value(g, "Speaker loudness", RadioService.get() == null || set.speaker() == Monitor.OFF ? "Raise it if Hear the radio is too quiet at full volume" : RadioService.get().speakerLeak(), loudness(set.speakerGain()), () ->
            pick("Speaker loudness", gains, set.speakerGain(), SettingsScreen::loudness, v -> { set.speakerGain(v); app.changed(App.SETTINGS); }));
        ui.toggle(g, "Ask about voice at every start", "Whether the channel is for data only or also for voice", set.askChannel(), v -> { set.askChannel(v); });
        ui.value(g, "Audio input", "Change it only when nothing is received", new String[]{"Automatic", "Voice recognition", "Microphone", "Unprocessed"}[set.input()], () ->
            ui.choose("Audio input", new String[]{"Automatic", "Voice recognition", "Microphone", "Unprocessed"}, null, set.input(), i -> { set.input(i); changed(); }));
        TextView b = ui.button("Send a test message to everyone", Ui.PLAIN, () -> { RadioService r = RadioService.get(); if (r != null) r.sendText("Test from " + set.call(), "", false); else ui.toast("Start the radio first."); });
        list.addView(b, ui.top(Ui.fill(), 16));
    }

    /** Once: Android has a volume of its own for the speaker, which cannot be reached with the cable in. */
    private void volumeHint() {
        set.volumeHint(true);
        final Ui.Sheet s = ui.new Sheet("If you hear nothing");
        s.body.addView(ui.text("Android has separate volumes for the speaker and for the cable. While the cable is in, the volume keys may only change the cable's.\n\n"
            + "Pull the cable out, play something, turn the volume up, and plug the cable in again. Once per phone is enough.", 15, Ui.text), Ui.fill());
        s.buttons(ui.button("OK", Ui.PRIMARY, () -> s.dismiss()));
        s.show();
    }

    // ------------------------------------------------------------------------------------------- statistics

    /** Level meter with the usable range marked. */
    private final class Meter extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        float db = -90;
        Meter() { super(ui.a); }
        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(getDefaultSize(0, w), ui.dp(22)); }
        @Override protected void onDraw(android.graphics.Canvas c) {
            float w = getWidth(), h = ui.dp(14), r = ui.dp(4);
            p.setColor(Ui.raised); c.drawRoundRect(0, 0, w, h, r, r, p);
            float f = Math.max(0, Math.min(1, (db + 60) / 60));
            p.setColor(db > -2 ? Ui.tx : db > -45 ? Ui.ok : Ui.muted);
            c.drawRoundRect(0, 0, w * f, h, r, r, p);
            p.setColor(Ui.text); // from -45 to -3 dB everything is fine
            c.drawRect(w * 0.25f, h + ui.dp(3), w * 0.95f, h + ui.dp(5), p);
        }
    }

    private LinearLayout tiles;

    private void tile(String value, String label) {
        LinearLayout t = ui.col();
        t.setBackground(ui.shape(Ui.surface, 14));
        t.setPadding(ui.dp(14), ui.dp(12), ui.dp(8), ui.dp(12));
        t.addView(ui.bold(value, 22), Ui.fill());
        t.addView(ui.small(label), ui.top(Ui.fill(), 3));
        LinearLayout.LayoutParams p = Ui.grow();
        if (tiles.getChildCount() > 0) p.leftMargin = ui.dp(8);
        tiles.addView(t, p);
    }

    private void statistics() {
        final Stats s = app.stats;
        long up = Math.max(1, System.currentTimeMillis() - s.startedAt);
        RadioService r = RadioService.get();
        LinearLayout g = ui.group(list, "Audio from the radio");
        LinearLayout c = ui.col();
        c.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(12));
        meter = new Meter();
        c.addView(meter, Ui.fill());
        levelText = ui.small("");
        c.addView(levelText, ui.top(Ui.fill(), 8));
        g.addView(c, Ui.fill());
        g = ui.group(list, "Signal of the last frames");
        c = ui.col();
        c.setPadding(ui.dp(14), ui.dp(8), ui.dp(8), ui.dp(8));
        c.addView(new Chart(ui), Ui.fill());
        c.addView(ui.small("Green: decoded, at its signal to noise ratio. Red: lost."), ui.top(Ui.fill(), 2));
        g.addView(c, Ui.fill());
        tiles = ui.row();
        list.addView(tiles, ui.top(Ui.fill(), 12));
        tile(s.successPercent() < 0 ? "\u2013" : s.successPercent() + "%", "decoded");
        tile(String.format(Locale.US, "%.1f%%", 100.0 * s.txAirMs / up), "time sending");
        tile(s.delivered + s.undelivered == 0 ? "\u2013" : s.delivered + "/" + (s.delivered + s.undelivered), "confirmed");
        g = ui.group(list, "Received");
        ui.value(g, "Frames decoded", s.rxText + " texts, " + s.rxPositions + " positions, " + s.rxWaypoints + " waypoint lists, " + s.rxAcks + " confirmations", "" + s.rxOk, null);
        ui.value(g, "Lost: header readable", "Someone was heard, but not what they sent", "" + s.rxPayloadLost, null);
        ui.value(g, "Lost: only the start heard", null, "" + s.rxHeaderLost, null);
        ui.value(g, "Saved by combining repeats", null, "" + s.rxCombined, null);
        ui.value(g, "Saved by the trailer", "Slow mode repeats its header at the end", "" + s.rxTrailer, null);
        ui.value(g, "Duplicates ignored", null, "" + s.rxDuplicates, null);
        ui.value(g, "Data", null, Fmt.bytes(s.rxBytes) + " in " + Fmt.duration(s.rxAirMs), null);
        ui.value(g, "Clock difference", "Between the two sound cards, last frame", Math.round(s.lastPpm) + " ppm", null);
        g = ui.group(list, "Sent");
        ui.value(g, "Frames", s.txAcks + " confirmations", "" + s.txFrames, null);
        ui.value(g, "Repeats", "Because no confirmation came", "" + s.txRetries, null);
        ui.value(g, "Relayed for others", null, "" + s.txForwarded, null);
        ui.value(g, "Data", null, Fmt.bytes(s.txBytes) + " in " + Fmt.duration(s.txAirMs), null);
        g = ui.group(list, "System");
        ui.value(g, "Counting since", null, Fmt.duration(up), null);
        ui.value(g, "Audio input", null, r == null ? "Radio is off" : r.input(), null);
        ui.value(g, "Cable", null, r != null && r.cable() ? "Connected" : "Not connected", null);
        list.addView(ui.button("Reset counters", Ui.PLAIN, () -> { s.clear(System.currentTimeMillis()); fill(); }), ui.top(Ui.fill(), 16));
        level();
    }

    /** Turns the volume adjustment by trial and error of the old manual into one sentence. */
    private void level() {
        if (levelText == null) return;
        RadioService r = RadioService.get();
        float pk = r == null ? 0 : r.peak(), db = (float) (20 * Math.log10(Math.max(1e-5, pk)));
        meter.db = Math.max(db, meter.db - 2);
        meter.invalidate();
        String t;
        if (r == null) t = "The radio service is off.";
        else if (r.state() == RadioService.SENDING) t = "Sending.";
        else if (r.clipping() > 0.02f) t = "Too loud. Turn the volume of the radio down.";
        else if (meter.db < -45) t = "Silence. That is normal while the squelch is closed. When someone transmits, the bar should reach the marked range.";
        else t = "Good level.";
        if (!t.contentEquals(levelText.getText())) levelText.setText(t);
    }

    // ------------------------------------------------------------------------------------------- maps

    private void maps() {
        final TileStore t = app.tiles;
        LinearLayout g = ui.group(list, "Storage");
        if (t == null) { ui.item(g, "Counting\u2026", null, null, null); return; }
        long areas = 0;
        for (TileStore.Area a : t.areas()) areas += a.bytes;
        ui.value(g, "Used by maps", t.tiles() + " tiles", Fmt.bytes(t.bytes()), null);
        ui.value(g, "Free on this phone", null, Fmt.bytes(ui.a.getFilesDir().getUsableSpace()), null);
        ui.toggle(g, "Keep tiles I look at", "So they are still there without a connection", set.cacheTiles(), v -> { set.cacheTiles(v); t.keepBrowsed = v; });
        ui.value(g, "Keep at most", "Saved areas do not count", set.cacheMb() + " MB", () ->
            pick("Keep at most", new int[]{50, 100, 200, 500, 1000, 2000}, set.cacheMb(), v -> v + " MB", v -> { set.cacheMb(v); t.limitBytes = (long) v << 20; new Thread(() -> { t.trim(); app.changed(App.TILES); }).start(); fill(); }));
        ui.item(g, "Clear browsed tiles", "Saved areas stay", null, () -> ui.confirm("Clear browsed tiles?", "Tiles outside of your saved areas are deleted. They load again when you are online.", "Clear", () ->
            new Thread(() -> { t.clearBrowsed(); app.changed(App.TILES); }).start()));
        ui.item(g, "Delete everything", "Browsed tiles and saved areas", null, () -> ui.confirm("Delete all maps?", "This frees " + Fmt.bytes(t.bytes()) + ". Saved areas have to be downloaded again.", "Delete", () ->
            new Thread(() -> { Download.cancel(); t.clearAll(); app.changed(App.TILES); }).start()));
        g = ui.group(list, "Saved areas");
        if (t.areas().isEmpty()) ui.item(g, "None yet", "Open the Map tab and tap the download button to save one.", null, null);
        for (final TileStore.Area a : t.areas())
            ui.value(g, a.name, a.tiles + " tiles, detail " + a.maxZoom + ", saved " + Fmt.clock(a.time), Fmt.bytes(a.bytes), () ->
                ui.confirm("Delete \u201c" + a.name + "\u201d?", "Frees up to " + Fmt.bytes(a.bytes) + ".", "Delete", () -> new Thread(() -> { t.deleteArea(a); app.changed(App.TILES); }).start()));
        g = ui.group(list, "Map");
        ui.toggle(g, "Show where stations have been", null, set.tracks(), v -> { set.tracks(v); });
        ui.value(g, "Background", "Choose it with the layers button on the Map tab", set.source().name, null);
    }

    // ------------------------------------------------------------------------------------------- reliability

    private boolean unrestricted() {
        return Build.VERSION.SDK_INT < 23 || ((PowerManager) ui.a.getSystemService(Context.POWER_SERVICE)).isIgnoringBatteryOptimizations(ui.a.getPackageName());
    }
    private boolean notifications() { return Build.VERSION.SDK_INT < 24 || Notify.manager(ui.a).areNotificationsEnabled(); }
    private boolean gpsWhenLocked() {
        PowerManager m = (PowerManager) ui.a.getSystemService(Context.POWER_SERVICE);
        if (!m.isPowerSaveMode()) return true;
        return Build.VERSION.SDK_INT >= 28 && (m.getLocationPowerSaveMode() == PowerManager.LOCATION_MODE_NO_CHANGE || m.getLocationPowerSaveMode() == PowerManager.LOCATION_MODE_FOREGROUND_ONLY);
    }

    private int problems() {
        int n = 0;
        if (!Locator.granted(ui.a, Manifest.permission.RECORD_AUDIO)) n++;
        if (!Locator.allowed(ui.a)) n++;
        if (!notifications()) n++;
        if (!unrestricted()) n++;
        if (!gpsWhenLocked()) n++;
        return n;
    }

    private void check(LinearLayout g, String what, String why, boolean ok, Runnable fix) {
        View v;
        if (ok) v = new Icon(ui.a, "check", Ui.ok, 24);
        else { TextView t = ui.bold("Fix", 15); t.setTextColor(Ui.accent); v = t; }
        ui.item(g, what, why, v, ok ? null : fix);
    }

    private void open(Intent i) { try { ui.a.startActivity(i); } catch (RuntimeException e) { ui.toast("This phone has no such page. Look in its settings under Apps, Iris."); } }
    private Intent appPage() { return new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ui.a.getPackageName())); }

    private void reliability() {
        intro("With all of this in place, Iris receives and sends beacons with the screen locked.");
        LinearLayout g = ui.group(list, null);
        check(g, "Microphone", "The radio is connected to the microphone input", Locator.granted(ui.a, Manifest.permission.RECORD_AUDIO), ui.a::askPermissions);
        check(g, "Location", "For your own beacons and distances", Locator.allowed(ui.a), ui.a::askPermissions);
        check(g, "Notifications", "Android shows here that Iris is running, and Iris tells you when it was stopped", notifications(), () -> {
            if (Build.VERSION.SDK_INT >= 33 && !Locator.granted(ui.a, "android.permission.POST_NOTIFICATIONS")) ui.a.askPermissions();
            else if (Build.VERSION.SDK_INT >= 26) open(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ui.a.getPackageName()));
            else open(appPage());
        });
        check(g, "Battery use not restricted", "Otherwise Android may put Iris to sleep after a while", unrestricted(), () -> ui.a.askBattery());
        check(g, "GPS with the screen off", "The power saving mode switches GPS off with the screen", gpsWhenLocked(), () -> open(new Intent(android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS)));
        String m = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.toLowerCase(Locale.US), t = null;
        if (m.contains("samsung")) t = "Samsung: Settings, Battery, Background usage limits, Never auto sleeping apps: add Iris.";
        else if (m.contains("xiaomi") || m.contains("redmi") || m.contains("poco")) t = "Xiaomi: in the app info of Iris, switch Autostart on and set Battery saver to No restrictions.";
        else if (m.contains("huawei") || m.contains("honor")) t = "Huawei and Honor: Settings, Battery, App launch: set Iris to Manage manually and allow all three.";
        else if (m.contains("oneplus") || m.contains("oppo") || m.contains("realme")) t = "OnePlus, Oppo and Realme: in the app info of Iris, Battery usage, allow background activity and auto launch.";
        else if (m.contains("vivo")) t = "Vivo: Settings, Battery, Background power consumption: allow Iris.";
        if (t != null) { g = ui.group(list, "This phone"); ui.item(g, "One more setting", t, null, () -> open(appPage())); }
        g = ui.group(list, "Good to know");
        ui.item(g, "After a restart of the phone", "Android does not let any app switch the microphone on by itself. Iris reminds you to open it once.", null, null);
        ui.item(g, "Other apps with the microphone", "A call or a voice assistant takes the microphone away from Iris. Iris gets it back afterwards.", null, null);
    }

    @Override public View view() { return root; }
    @Override public void refresh(int what) {
        if (page == STATS) { if ((what & App.STATE) != 0 && ticks > 20) { ticks = 0; int y = root.getScrollY(); fill(); root.scrollTo(0, y); } return; }
        if ((what & (App.SETTINGS | App.STATE | App.TILES)) != 0 && !((what & ~App.TILES) == 0 && page != MAP)) { int y = root.getScrollY(); fill(); root.scrollTo(0, y); }
    }
    @Override public void tick() { ticks++; level(); if (chirp != null) chirp.tick(); }
    @Override public boolean back() { if (page == MAIN) return false; open(MAIN); return true; }
    void resumed() { if (page != STATS) fill(); }
}
