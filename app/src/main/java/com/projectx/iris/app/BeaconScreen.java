package com.projectx.iris.app;

import android.location.Location;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.projectx.iris.core.map.Geo;
import com.projectx.iris.core.proto.Position;
import com.projectx.iris.core.proto.Text;
import com.projectx.iris.core.proto.Waypoint;
import com.projectx.iris.core.store.Book;

import java.util.List;

final class BeaconScreen implements Screen {
    static final int[] PERIODS = {30, 60, 120, 300, 600, 1200, 1800, 3600};
    private final Ui ui;
    private final Settings set = App.get.settings;
    private final ScrollView root;
    private final LinearLayout list;
    private TextView fix, next;
    private int ticks;

    BeaconScreen(Ui ui) {
        this.ui = ui;
        root = new ScrollView(ui.a);
        list = ui.col();
        list.setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(28));
        root.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        fill();
    }

    private void fill() {
        list.removeAllViews();
        LinearLayout g = ui.group(list, "My beacon");
        ui.toggle(g, "Send my position", "Goes on while the screen is locked", set.beacon(), v -> {
            if (v && !Locator.allowed(ui.a)) { ui.a.askPermissions(); fill(); return; }
            set.beacon(v); apply(); fill();
        });
        if (set.beacon()) {
            next = ui.bold("", 15); next.setTextColor(Ui.accent);
            ui.item(g, Fmt.every(set.beaconSec()), "Tap to change", next, () -> {
                String[] n = new String[PERIODS.length];
                int sel = -1;
                for (int i = 0; i < n.length; i++) { n[i] = Fmt.every(PERIODS[i]); if (PERIODS[i] == set.beaconSec()) sel = i; }
                ui.choose("Send my position", n, null, sel, i -> { set.beaconSec(PERIODS[i]); apply(); fill(); });
            });
            ui.toggle(g, "Save air time when not moving", "Sends a quarter as often while you stay in one place", set.smart(), v -> { set.smart(v); });
        } else next = null;
        ui.value(g, "Attached message", "Others see it next to your position", set.status().isEmpty() ? "None" : set.status(), () ->
            ui.prompt("Attached message", "Sent with every beacon until you change it. Short is better, up to 60 bytes.", set.status(), "At the trailhead", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 60,
                v -> Text.pack(v).length > 61 ? "Too long" : null, v -> { set.status(v); fill(); }));
        fix = ui.small("");
        fix.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(4));
        g.addView(fix, Ui.fill());
        TextView b = ui.button("Send position now", Ui.PRIMARY, () -> {
            RadioService r = RadioService.get();
            if (r == null) { ui.a.startRadio(); return; }
            ui.toast(r.sendBeacon(true) ? "Position queued" : "No position yet. Wait for a GPS fix.");
        });
        LinearLayout.LayoutParams p = Ui.fill();
        p.setMargins(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(12));
        g.addView(b, p);

        List<Book.Contact> cs = App.get.book.contacts();
        g = ui.group(list, cs.isEmpty() ? "Contacts" : "Contacts (" + cs.size() + ")");
        if (cs.isEmpty()) ui.item(g, "Nobody heard yet", "Stations appear here as soon as a beacon or message comes in.", null, null);
        for (Book.Contact c : cs) contact(g, c);

        g = ui.group(list, "My waypoints");
        List<Waypoint> ws = App.get.book.myWaypoints();
        if (ws.isEmpty()) ui.item(g, "Share a place", "A camp, a hazard, a meeting point. Others see it on their map.", null, null);
        for (int i = 0; i < ws.size(); i++) {
            final int k = i;
            Waypoint w = ws.get(i);
            ui.item(g, w.name, Fmt.coords(w.lat, w.lon) + (Waypoint.LIFE_H[w.life] == 0 ? "" : ", expires after " + life(w.life)), new Icon(ui.a, "flag", Ui.accent, 22), () -> edit(k, null));
        }
        LinearLayout r = ui.row();
        r.setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(10));
        if (ws.size() < Waypoint.MAX_COUNT) r.addView(ui.button("Add", Ui.PLAIN, () -> edit(-1, null)), Ui.grow());
        r.addView(ui.button("Send now", Ui.PLAIN, () -> {
            RadioService s = RadioService.get();
            if (s == null) { ui.a.startRadio(); return; }
            ui.toast(!s.sendWaypoints() ? "Too much text. Shorten the names." : App.get.book.myWaypoints().isEmpty() ? "Withdrawing your waypoints from the other phones" : "Waypoints queued");
        }), ui.left(Ui.grow(), 10));
        g.addView(r, Ui.fill());
        ui.value(g, "Repeat automatically", null, Fmt.every(set.waypointSec()), () -> {
            final int[] v = {0, 300, 600, 1800, 3600};
            String[] n = new String[v.length]; int sel = 0;
            for (int i = 0; i < v.length; i++) { n[i] = Fmt.every(v[i]); if (v[i] == set.waypointSec()) sel = i; }
            ui.choose("Send waypoints", n, null, sel, i -> { set.waypointSec(v[i]); apply(); fill(); });
        });
        tickNow();
    }

    private static String life(int i) { int h = Waypoint.LIFE_H[i]; return h == 0 ? "Never" : h == 1 ? "1 hour" : h < 48 ? h + " hours" : h / 24 + " days"; }

    private void contact(LinearLayout g, final Book.Contact c) {
        boolean stale = c.pos != null && ContactSheet.stale(c);
        LinearLayout l = ui.row();
        l.setPadding(ui.dp(14), ui.dp(10), ui.dp(16), ui.dp(10));
        l.setMinimumHeight(ui.dp(56));
        TextView dot = ui.bold(c.call.isEmpty() ? "?" : c.call.substring(0, 1), 15);
        dot.setTextColor(0xffffffff); dot.setGravity(Gravity.CENTER);
        dot.setBackground(ui.shape(stale ? Ui.muted : Palette.color(c.call), 18));
        l.addView(dot, Ui.lp(ui.dp(36), ui.dp(36)));
        LinearLayout m = ui.col();
        m.addView(ui.bold(c.call, 16), Ui.fill());
        if (!c.status.isEmpty()) { TextView t = ui.text(c.status, 14, Ui.text); t.setMaxLines(2); m.addView(t, ui.top(Ui.fill(), 2)); }
        String s = "Heard " + Fmt.ago(System.currentTimeMillis() - c.heard);
        if (!c.via.isEmpty()) s += ", via " + c.via;
        if (stale) s += ", position is stale";
        m.addView(ui.small(s), ui.top(Ui.fill(), 2));
        l.addView(m, ui.left(Ui.grow(), 12));
        LinearLayout e = ui.col();
        e.setGravity(Gravity.RIGHT);
        TextView w = ui.bold(ContactSheet.where(c.pos), 14); w.setGravity(Gravity.RIGHT);
        e.addView(w, Ui.wrap());
        e.addView(new Bars(ui, c.snr), ui.top(Ui.wrap(), 6));
        l.addView(e, ui.left(Ui.wrap(), 8));
        l.setBackground(ui.press(0, 10));
        l.setOnClickListener(v -> ContactSheet.open(ui, c));
        g.addView(l, Ui.fill());
    }

    /** Adds (index -1) or changes one of the user's waypoints. at = {lat, lon} from the map, or null. */
    void edit(final int index, double[] at) {
        final List<Waypoint> l = App.get.book.myWaypoints();
        if (index < 0 && l.size() >= Waypoint.MAX_COUNT) { ui.toast("Up to " + Waypoint.MAX_COUNT + " waypoints fit into one transmission. Remove one first."); return; }
        final Waypoint old = index < 0 ? null : l.get(index);
        RadioService r = RadioService.get();
        final Location me = r == null ? null : r.location();
        String pos = old != null ? Fmt.coords(old.lat, old.lon) : at != null ? Fmt.coords(at[0], at[1]) : me != null ? Fmt.coords(me.getLatitude(), me.getLongitude()) : "";
        final int[] life = {old == null ? 5 : old.life};
        final Ui.Sheet s = ui.new Sheet(old == null ? "New waypoint" : "Waypoint");
        s.body.addView(ui.small("Name"), Ui.fill());
        final EditText name = ui.field(old == null ? "" : old.name, "Camp", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, Waypoint.MAX_NAME);
        s.body.addView(name, ui.top(Ui.fill(), 6));
        s.body.addView(ui.small(old == null && at == null && me != null ? "Coordinates (where you are now)" : "Coordinates (latitude, longitude)"), ui.top(Ui.fill(), 12));
        final EditText co = ui.field(pos, "41.88203, -87.63140", InputType.TYPE_CLASS_TEXT, 40);
        s.body.addView(co, ui.top(Ui.fill(), 6));
        final TextView exp = ui.button("Expires: " + life(life[0]), Ui.PLAIN, () -> {});
        exp.setOnClickListener(v -> { life[0] = (life[0] + 1) % Waypoint.LIFE_H.length; exp.setText("Expires: " + life(life[0])); });
        s.body.addView(exp, ui.top(Ui.fill(), 12));
        final TextView err = ui.text("", 14, Ui.tx);
        s.body.addView(err, ui.top(Ui.fill(), 6));
        TextView save = ui.button("Save", Ui.PRIMARY, () -> {
            double[] c = parse(co.getText().toString());
            String n = name.getText().toString().trim();
            if (n.isEmpty()) { err.setText("Give it a name"); return; }
            if (c == null) { err.setText("Coordinates look like 41.88203, -87.63140"); return; }
            Waypoint w = new Waypoint(Text.cut(n, Waypoint.MAX_NAME), c[0], c[1], life[0]);
            if (index < 0) l.add(w); else l.set(index, w);
            App.get.book.setMyWaypoints(l);
            s.dismiss();
            App.get.changed(App.CONTACTS);
        });
        if (old == null) s.buttons(ui.button("Cancel", Ui.PLAIN, s::dismiss), save);
        else s.buttons(ui.button("Delete", Ui.DANGER, () -> { l.remove(index); App.get.book.setMyWaypoints(l); s.dismiss(); App.get.changed(App.CONTACTS); }), save);
        s.show();
        if (old == null) ui.keyboard(name);
    }

    /** Accepts "lat, lon", "lat lon" and N/S/E/W letters. */
    static double[] parse(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("([-+]?\\d+(?:\\.\\d+)?)\\s*\u00b0?\\s*([NSns]?)[\\s,;]+([-+]?\\d+(?:\\.\\d+)?)\\s*\u00b0?\\s*([EWew]?)").matcher(s.trim());
        if (!m.matches()) return null;
        double a = Double.parseDouble(m.group(1)), b = Double.parseDouble(m.group(3));
        if (m.group(2).equalsIgnoreCase("S")) a = -a;
        if (m.group(4).equalsIgnoreCase("W")) b = -b;
        return Math.abs(a) > 90 || Math.abs(b) > 180 ? null : new double[]{a, b};
    }

    private void apply() { RadioService r = RadioService.get(); if (r != null) r.beaconSettingsChanged(); }

    private void tickNow() {
        RadioService r = RadioService.get();
        if (next != null) { int s = r == null ? -1 : r.beaconIn(); next.setText(s < 0 ? "Radio is off" : s > 90 ? "in " + Math.round(s / 60f) + " min" : "in " + s + " s"); }
        Position p = r == null ? null : r.position();
        String t;
        if (r == null) t = "Start the radio to see your position.";
        else if (!Locator.allowed(ui.a)) t = "Iris may not use your location. Allow it under Settings, Reliability.";
        else if (!r.gpsEnabled()) t = "Location is switched off in the phone's settings.";
        else if (p == null) t = "Waiting for a GPS fix\u2026";
        else t = Fmt.coords(p.lat, p.lon) + (p.accuracy == p.accuracy ? ", within " + Geo.distanceText(p.accuracy, set.imperial()) : "") + (p.ageMin > 1 ? ", " + p.ageMin + " min old" : "");
        if (!t.contentEquals(fix.getText())) fix.setText(t);
    }

    @Override public View view() { return root; }
    @Override public void refresh(int what) { if ((what & (App.CONTACTS | App.SETTINGS)) != 0) fill(); }
    @Override public void tick() { if (++ticks % 10 == 0) tickNow(); if (ticks % 300 == 0) fill(); }
    @Override public boolean back() { return false; }
}
