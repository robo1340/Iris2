package com.projectx.iris.app;

import android.content.Intent;
import android.location.Location;
import android.net.Uri;
import android.widget.LinearLayout;

import com.projectx.iris.core.map.Geo;
import com.projectx.iris.core.proto.Position;
import com.projectx.iris.core.proto.Waypoint;
import com.projectx.iris.core.store.Book;

/** Everything known about one station. Opened from the contact list and from the map. */
final class ContactSheet {
    private ContactSheet() {}

    /** "1.2 mi NE", or "" when either position is unknown. */
    static String where(Position p) {
        RadioService r = RadioService.get();
        Location me = r == null ? null : r.location();
        if (p == null || me == null) return "";
        return Geo.distanceText(Geo.distance(me.getLatitude(), me.getLongitude(), p.lat, p.lon), App.get.settings.imperial()) + " "
            + Geo.compass(Geo.bearing(me.getLatitude(), me.getLongitude(), p.lat, p.lon));
    }

    static boolean stale(Book.Contact c) { return System.currentTimeMillis() - c.fixTime() > App.get.settings.staleMin() * 60000L; }

    static void open(final Ui ui, final Book.Contact c) {
        long now = System.currentTimeMillis();
        boolean imp = App.get.settings.imperial();
        final Ui.Sheet s = ui.new Sheet(c.call);
        if (!c.status.isEmpty()) {
            s.body.addView(ui.text("\u201c" + c.status + "\u201d", 17, Ui.text), Ui.fill());
            s.body.addView(ui.small("Attached to its beacon since " + Fmt.clock(c.statusTime)), ui.top(Ui.fill(), 4));
        }
        LinearLayout g = ui.group(s.body, null);
        g.setBackground(ui.shape(Ui.bg, 14));
        ui.value(g, "Last heard", c.via.isEmpty() ? "Directly" : "Relayed by " + c.via, Fmt.ago(now - c.heard), null);
        final Position p = c.pos;
        if (p != null) {
            String w = where(p);
            if (!w.isEmpty()) ui.value(g, "Distance", null, w, null);
            ui.value(g, "Position from", stale(c) ? "Stale, the station may have moved" : null, Fmt.clock(c.fixTime()), null);
            ui.value(g, "Coordinates", null, Fmt.coords(p.lat, p.lon), null);
            StringBuilder q = new StringBuilder();
            if (p.accuracy == p.accuracy) q.append("Within ").append(Geo.distanceText(p.accuracy, imp));
            if (q.length() > 0) ui.value(g, "Accuracy", null, q.toString(), null);
            if (p.altitude == p.altitude) ui.value(g, "Altitude", null, imp ? Math.round(p.altitude * 3.28084f) + " ft" : Math.round(p.altitude) + " m", null);
            if (p.speed == p.speed && p.speed > 0.7f) ui.value(g, "Moving", null, (imp ? Math.round(p.speed * 2.23694f) + " mph" : Math.round(p.speed * 3.6f) + " km/h") + (p.heading == p.heading ? " " + Geo.compass(p.heading) : ""), null);
            if (p.battery >= 0) ui.value(g, "Its battery", null, p.battery + "%", null);
        }
        ui.value(g, "Signal", c.via.isEmpty() ? null : "Of the relay, not of " + c.call, Fmt.db(c.snr) + ", " + Fmt.signal(c.snr), null);
        if (c.ber == c.ber) ui.value(g, "Bits repaired", "By the error correction, last frame", String.format(java.util.Locale.US, "%.1f%%", c.ber * 100), null);
        ui.value(g, "Frames received", null, "" + c.frames, null);
        for (Waypoint w : c.liveWaypoints(now)) ui.value(g, w.name, "Waypoint", where(new Position(w.lat, w.lon)), null);

        s.buttons(ui.button("Message", Ui.PRIMARY, () -> { s.dismiss(); ui.a.chat.writeTo(c.call); ui.a.tab(0); }),
            ui.button("Check link", Ui.PLAIN, () -> { s.dismiss(); RadioService r = RadioService.get(); if (r != null) r.ping(c.call); ui.toast("Asking " + c.call + " to answer"); }));
        if (p != null) s.buttons(ui.button("Show on map", Ui.PLAIN, () -> { s.dismiss(); ui.a.map.show(c); ui.a.tab(2); }),
            ui.button(OsmAnd.installed(ui.a) != null ? "OsmAnd" : "Other map app", Ui.PLAIN, () -> {
                s.dismiss();
                if (OsmAnd.installed(ui.a) != null) OsmAnd.show(ui.a, p.lat, p.lon);
                else try { ui.a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + p.lat + "," + p.lon + "?q=" + p.lat + "," + p.lon + "(" + c.call + ")"))); }
                catch (RuntimeException e) { ui.toast("No map app is installed."); }
            }));
        s.buttons(ui.button("Remove contact", Ui.DANGER, () -> { s.dismiss(); App.get.book.removeContact(c.call); App.get.changed(App.CONTACTS); }));
        s.show();
    }
}
