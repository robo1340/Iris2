package com.projectx.iris.app;

import android.content.Context;
import android.graphics.RectF;
import android.location.Location;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.projectx.iris.core.map.TileSource;
import com.projectx.iris.core.map.TileStore;
import com.projectx.iris.core.proto.Position;
import com.projectx.iris.core.proto.Waypoint;
import com.projectx.iris.core.store.Book;

import java.util.ArrayList;
import java.util.List;

final class MapScreen implements Screen, MapView.Listener {
    static final long MAX_TILES = 12000;
    private final Ui ui;
    private final Settings set = App.get.settings;
    private final FrameLayout root;
    private final MapView map;
    private final LinearLayout tools, card;
    private final TextView hint;
    private Book.Contact shown;
    private int ticks;

    MapScreen(Ui ui) {
        this.ui = ui;
        root = new FrameLayout(ui.a);
        map = new MapView(ui, this);
        map.source = set.source();
        root.addView(map, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        tools = ui.col();
        tool("layers", "Background map", this::pickSource);
        tool("download", "Save an area for offline use", this::startArea);
        tool("fit", "Show all stations", () -> { if (!map.fit()) ui.toast("No positions known yet."); });
        tool("target", "Go to my position", () -> {
            RadioService r = RadioService.get();
            Location l = r == null ? null : r.location();
            if (l == null) { ui.toast(r == null ? "Start the radio first." : "Waiting for a GPS fix."); return; }
            map.centre(l.getLatitude(), l.getLongitude(), Math.max(map.zoom(), 14)); map.follow = true;
        });
        tool("plus", "Zoom in", () -> map.zoomBy(1));
        tool("minus", "Zoom out", () -> map.zoomBy(-1));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.RIGHT | Gravity.TOP);
        p.setMargins(0, ui.dp(22), ui.dp(12), 0);
        root.addView(tools, p);
        hint = ui.text("", 13, Ui.text);
        hint.setBackground(ui.shape(Ui.surface & 0xffffff | 0xe8000000, 8));
        hint.setPadding(ui.dp(12), ui.dp(7), ui.dp(12), ui.dp(7));
        p = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.LEFT | Gravity.TOP);
        p.setMargins(ui.dp(52), ui.dp(22), ui.dp(76), 0);
        root.addView(hint, p);
        card = ui.col();
        card.setBackground(ui.shape(Ui.surface, 16));
        card.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14));
        card.setClickable(true);
        card.setVisibility(View.GONE);
        p = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        p.setMargins(ui.dp(10), 0, ui.dp(10), ui.dp(10));
        root.addView(card, p);
        updateHint();
    }

    private void tool(String icon, String what, final Runnable r) {
        Icon i = new Icon(ui.a, icon, Ui.text, 24);
        i.setBackground(ui.press(Ui.surface, 12));
        i.setContentDescription(what);
        i.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams p = Ui.lp(ui.dp(48), ui.dp(48));
        p.bottomMargin = ui.dp(8);
        tools.addView(i, p);
    }

    private void updateHint() {
        String t = map.offline() ? "Offline: showing saved tiles" : "";
        if (t.isEmpty() && map.area == null) {
            boolean any = false;
            for (Book.Contact c : App.get.book.contacts()) any |= c.pos != null;
            if (!any) t = "No beacons received yet";
        }
        hint.setText(t);
        hint.setVisibility(t.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void pickSource() {
        final List<TileSource> l = new ArrayList<TileSource>();
        for (TileSource s : TileSource.BUILT_IN) l.add(s);
        if (!set.ownUrl().isEmpty()) l.add(TileSource.custom(set.ownUrl(), 19));
        String[] n = new String[l.size() + 1], sub = new String[n.length];
        int sel = 0;
        for (int i = 0; i < l.size(); i++) {
            TileSource s = l.get(i);
            n[i] = s.name; sub[i] = s.kind + (s.offlineAllowed ? ". Areas can be saved." : "");
            if (s.id.equals(map.source.id)) sel = i;
        }
        n[l.size()] = set.ownUrl().isEmpty() ? "Add my own tile server\u2026" : "Change my tile server\u2026";
        sub[l.size()] = "tileserver-gl, mbtileserver or any XYZ address";
        ui.choose("Background map", n, sub, sel, i -> {
            if (i < l.size()) { use(l.get(i)); return; }
            ui.prompt("My tile server", "Use {z}, {x} and {y} where the tile numbers go.\ntileserver-gl: http://host:8080/styles/basic/{z}/{x}/{y}.png\nmbtileserver: http://host:8000/services/name/tiles/{z}/{x}/{y}.png",
                set.ownUrl().isEmpty() ? "http://" : set.ownUrl(), "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, 300,
                TileSource::problem, v -> { set.ownUrl(v); use(TileSource.custom(v, 19)); });
        });
    }

    private void use(TileSource s) { set.source(s); map.source = s; map.clearTiles(); App.get.changed(App.SETTINGS); }

    // ------------------------------------------------------------------------------------------- saving an area

    private int detail = 15;
    private TextView estimate, save;

    private void startArea() {
        if (Download.running() != null) { downloadCard(); return; }
        if (!map.source.offlineAllowed) {
            final Ui.Sheet s = ui.new Sheet("Save an area");
            s.body.addView(ui.text(map.source.url.isEmpty() ? "Choose which map to save:" : map.source.name + " does not permit downloading areas in advance. Tiles you look at are still kept. These maps can be saved:", 15, Ui.muted), Ui.fill());
            for (final TileSource t : TileSource.BUILT_IN) if (t.offlineAllowed) ui.item(s.body, t.name, t.kind, null, () -> { s.dismiss(); use(t); startArea(); }).setPadding(ui.dp(4), ui.dp(11), ui.dp(4), ui.dp(11));
            if (!set.ownUrl().isEmpty()) ui.item(s.body, "My tile server", set.ownUrl(), null, () -> { s.dismiss(); use(TileSource.custom(set.ownUrl(), 19)); startArea(); }).setPadding(ui.dp(4), ui.dp(11), ui.dp(4), ui.dp(11));
            s.show();
            return;
        }
        float w = map.getWidth(), h = map.getHeight();
        map.area = new RectF(w * 0.14f, h * 0.12f, w * 0.80f, h * 0.55f);
        detail = Math.min(map.source.maxZoom, Math.max(12, (int) Math.round(map.zoom()) + 2));
        map.selected = "";
        areaCard();
    }

    private TileStore.Area picked() {
        TileStore.Area a = map.selection();
        a.source = map.source.id;
        a.maxZoom = detail;
        // from an overview in which the area is about one tile large down to the chosen detail
        double span = Math.max(1e-6, Math.max((a.east - a.west + 360) % 360 / 360, com.projectx.iris.core.map.Geo.y(a.south) - com.projectx.iris.core.map.Geo.y(a.north)));
        a.minZoom = Math.max(0, Math.min(detail, (int) Math.floor(-Math.log(span) / Math.log(2)) - 1));
        return a;
    }

    private static String detailName(int z) { return z <= 10 ? "Region" : z <= 12 ? "Towns" : z <= 14 ? "Roads" : z <= 16 ? "Trails and buildings" : "Finest"; }

    private void areaCard() {
        card.removeAllViews();
        card.addView(ui.bold("Save an area for offline use", 17), Ui.fill());
        card.addView(ui.small("Drag the corners. Move the map with a finger outside the box, or zoom with two."), ui.top(Ui.fill(), 4));
        LinearLayout r = ui.row();
        final TextView name = ui.bold(detailName(detail) + " (" + detail + ")", 15);
        name.setGravity(Gravity.CENTER);
        r.addView(ui.button("\u2212", Ui.PLAIN, () -> { detail = Math.max(6, detail - 1); name.setText(detailName(detail) + " (" + detail + ")"); onAreaChanged(); }), Ui.wrap());
        r.addView(name, Ui.grow());
        r.addView(ui.button("+", Ui.PLAIN, () -> { detail = Math.min(map.source.maxZoom, detail + 1); name.setText(detailName(detail) + " (" + detail + ")"); onAreaChanged(); }), Ui.wrap());
        card.addView(r, ui.top(Ui.fill(), 10));
        estimate = ui.text("", 14, Ui.muted);
        estimate.setGravity(Gravity.CENTER);
        card.addView(estimate, ui.top(Ui.fill(), 8));
        LinearLayout b = ui.row();
        b.addView(ui.button("Cancel", Ui.PLAIN, this::endArea), Ui.grow());
        save = ui.button("Download", Ui.PRIMARY, this::download);
        b.addView(save, ui.left(Ui.grow(), 10));
        card.addView(b, ui.top(Ui.fill(), 10));
        card.setVisibility(View.VISIBLE);
        onAreaChanged();
        updateHint();
    }

    @Override public void onAreaChanged() {
        if (map.area == null || estimate == null) return;
        TileStore t = App.get.tiles;
        TileStore.Area a = picked();
        long n = a.count();
        boolean ok = n <= MAX_TILES && t != null;
        estimate.setTextColor(ok ? Ui.muted : Ui.tx);
        estimate.setText(ok ? "About " + Fmt.bytes(n * t.averageTile(a.source)) + " (" + n + " tiles)" : "Too large. Choose less detail or a smaller box.");
        save.setAlpha(ok ? 1 : 0.45f);
        map.invalidate();
    }

    private void download() {
        final TileStore.Area a = picked();
        if (a.count() > MAX_TILES || App.get.tiles == null) return;
        ui.prompt("Name this area", null, "Area " + (App.get.tiles.areas().size() + 1), "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 30,
            v -> v.isEmpty() ? "Enter a name" : null, v -> {
                a.name = v;
                final Runnable go = () -> { Download.start(ui.a, map.source, a); map.area = null; estimate = null; downloadCard(); };
                if (metered()) ui.confirm("Use mobile data?", "You are not on Wi-Fi. This downloads about " + Fmt.bytes(a.count() * App.get.tiles.averageTile(a.source)) + ".", "Download", go); else go.run();
            });
    }

    @SuppressWarnings("deprecation")
    private boolean metered() {
        try {
            ConnectivityManager m = (ConnectivityManager) ui.a.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo i = m.getActiveNetworkInfo();
            return i != null && m.isActiveNetworkMetered();
        } catch (RuntimeException e) { return false; }
    }

    private void endArea() { map.area = null; estimate = null; closeCard(); map.invalidate(); }

    private TextView progress;

    private void downloadCard() {
        closeCard();
        card.addView(ui.bold("Saving " + Download.name(), 17), Ui.fill());
        progress = ui.text(Download.text(), 14, Ui.muted);
        card.addView(progress, ui.top(Ui.fill(), 6));
        LinearLayout b = ui.row();
        b.addView(ui.button("Hide", Ui.PLAIN, this::closeCard), Ui.grow());
        b.addView(ui.button("Stop", Ui.DANGER, () -> { Download.cancel(); closeCard(); }), ui.left(Ui.grow(), 10));
        card.addView(b, ui.top(Ui.fill(), 12));
        card.setVisibility(View.VISIBLE);
        map.invalidate();
    }

    private void closeCard() { card.removeAllViews(); card.setVisibility(View.GONE); progress = null; shown = null; }

    // ------------------------------------------------------------------------------------------- selection

    @Override public void onContact(Book.Contact c) {
        closeCard();
        shown = c;
        LinearLayout r = ui.row();
        r.addView(ui.bold(c.call, 18), Ui.grow());
        r.addView(new Bars(ui, c.snr), Ui.wrap());
        card.addView(r, Ui.fill());
        if (!c.status.isEmpty()) card.addView(ui.text("\u201c" + c.status + "\u201d", 15, Ui.text), ui.top(Ui.fill(), 6));
        String w = ContactSheet.where(c.pos);
        card.addView(ui.small((w.isEmpty() ? "" : w + ", ") + "position from " + Fmt.clock(c.fixTime()) + (ContactSheet.stale(c) ? " (stale)" : "")
            + "\nReceived " + Fmt.ago(System.currentTimeMillis() - c.posTime) + ", signal " + Fmt.db(c.snr) + " (" + Fmt.signal(c.snr) + ")" + (c.via.isEmpty() ? "" : ", via " + c.via)), ui.top(Ui.fill(), 6));
        LinearLayout b = ui.row();
        b.addView(ui.button("Details", Ui.PLAIN, () -> ContactSheet.open(ui, c)), Ui.grow());
        b.addView(ui.button("Message", Ui.PRIMARY, () -> { ui.a.chat.writeTo(c.call); ui.a.tab(0); }), ui.left(Ui.grow(), 10));
        card.addView(b, ui.top(Ui.fill(), 12));
        card.setVisibility(View.VISIBLE);
    }

    @Override public void onWaypoint(String owner, Waypoint w) {
        closeCard();
        boolean mine = owner.equals(set.call());
        card.addView(ui.bold(w.name, 18), Ui.fill());
        String d = ContactSheet.where(new Position(w.lat, w.lon));
        Book.Contact c = App.get.book.contact(owner);
        card.addView(ui.small((mine ? "Your waypoint" : "Shared by " + owner + (c == null ? "" : " " + Fmt.ago(System.currentTimeMillis() - c.waypointTime))) + (d.isEmpty() ? "" : ", " + d) + "\n" + Fmt.coords(w.lat, w.lon)), ui.top(Ui.fill(), 6));
        if (mine) {
            final List<Waypoint> l = App.get.book.myWaypoints();
            int i = -1;
            for (int k = 0; k < l.size(); k++) if (l.get(k).name.equals(w.name)) i = k;
            final int at = i;
            if (at >= 0) card.addView(ui.button("Edit", Ui.PLAIN, () -> { closeCard(); ui.a.beacons.edit(at, null); }), ui.top(Ui.fill(), 12));
        }
        card.setVisibility(View.VISIBLE);
    }

    @Override public void onNothing() { if (progress == null) closeCard(); }
    @Override public void onLongPress(double lat, double lon) { ui.a.beacons.edit(-1, new double[]{lat, lon}); }

    /** Centers a station, from another tab. */
    void show(Book.Contact c) {
        if (c.pos == null) return;
        if (map.area != null) endArea();
        map.follow = false; map.selected = c.call;
        map.centre(c.pos.lat, c.pos.lon, Math.max(map.zoom(), 14));
        onContact(c);
    }

    void pause() { map.saveView(); }

    @Override public View view() { return root; }
    @Override public void refresh(int what) {
        if ((what & App.CONTACTS) != 0 && shown != null) { Book.Contact c = App.get.book.contact(shown.call); if (c != null && c.pos != null) onContact(c); else closeCard(); }
        if ((what & App.SETTINGS) != 0) map.source = set.source();
        if ((what & App.TILES) != 0 && progress != null) { if (Download.running() == null) { closeCard(); ui.toast(Download.text()); } else progress.setText(Download.text()); }
        updateHint();
        map.invalidate();
    }
    @Override public void tick() { if (++ticks % 10 == 0) { updateHint(); map.invalidate(); } }
    @Override public boolean back() {
        if (map.area != null) { endArea(); return true; }
        if (card.getVisibility() == View.VISIBLE) { closeCard(); map.selected = ""; map.invalidate(); return true; }
        return false;
    }
}
