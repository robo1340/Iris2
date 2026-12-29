package com.projectx.iris.app;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;

import com.projectx.iris.core.map.Geo;
import com.projectx.iris.core.proto.Waypoint;
import com.projectx.iris.core.store.Book;

import net.osmand.aidlapi.favorite.AFavorite;
import net.osmand.aidlapi.favorite.AddFavoriteParams;
import net.osmand.aidlapi.favorite.RemoveFavoriteParams;
import net.osmand.aidlapi.map.ALatLon;
import net.osmand.aidlapi.map.SetMapLocationParams;
import net.osmand.aidlapi.maplayer.AMapLayer;
import net.osmand.aidlapi.maplayer.AddMapLayerParams;
import net.osmand.aidlapi.maplayer.RemoveMapLayerParams;
import net.osmand.aidlapi.maplayer.UpdateMapLayerParams;
import net.osmand.aidlapi.maplayer.point.AMapPoint;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Shows contacts and waypoints in OsmAnd (free, plus or nightly). The live layer is redrawn as a whole, so stale
 * stations disappear by themselves; the favorites mode writes favorites as Iris 1 did and removes the ones it made.
 */
final class OsmAnd implements ServiceConnection {
    static final String[] PACKAGES = {"net.osmand.plus", "net.osmand", "net.osmand.dev"};
    // Transaction numbers of net.osmand.aidlapi.IOsmAndAidlInterface; the interface only ever grows at its end.
    private static final String TOKEN = "net.osmand.aidlapi.IOsmAndAidlInterface";
    private static final int ADD_LAYER = 10, REMOVE_LAYER = 11, UPDATE_LAYER = 12, SET_LOCATION = 17, REFRESH = 19, ADD_FAVORITE = 23, REMOVE_FAVORITE = 24;
    private static final String LAYER = "iris_stations", GROUP = "Iris";

    private final Context c;
    private final Handler h;
    private final HandlerThread thread = new HandlerThread("osmand");
    private volatile IBinder api;
    private volatile String pkg;
    private int mode;
    private boolean bound;
    private long lastTry;
    private String drawn = "";
    private final List<AFavorite> favorites = new ArrayList<AFavorite>();
    private final List<String> favoriteKeys = new ArrayList<String>();

    OsmAnd(Context c) { this.c = c; thread.start(); h = new Handler(thread.getLooper()); }

    static String installed(Context c) {
        for (String p : PACKAGES) try { c.getPackageManager().getPackageInfo(p, 0); return p; } catch (android.content.pm.PackageManager.NameNotFoundException e) { /* next */ }
        return null;
    }

    String state() {
        String p = installed(c);
        if (p == null) return "OsmAnd is not installed. Use the Map tab instead.";
        return mode == 0 ? "Off" : api != null ? "Connected to " + (p.endsWith("plus") ? "OsmAnd+" : "OsmAnd") : "Installed, not connected yet";
    }

    void mode(final int m) {
        h.post(() -> {
            if (m == mode) return;
            if (api != null) clear();
            mode = m; drawn = "";
            if (m == 0) unbind(); else drawNow();
        });
    }

    /** Draws the current contacts if anything has changed. */
    void refresh() { h.removeCallbacks(draw); h.post(draw); }

    void close() { h.post(() -> { if (api != null && mode == 1) clear(); unbind(); thread.quitSafely(); }); }

    /** Centers OsmAnd's map and brings it to the front. */
    static void show(Context a, double lat, double lon) {
        String p = installed(a);
        RadioService s = RadioService.get();
        if (p != null && s != null) s.centerOsmAnd(lat, lon);
        Intent i = p == null ? null : a.getPackageManager().getLaunchIntentForPackage(p);
        if (i != null) a.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    void center(final double lat, final double lon) {
        h.post(() -> { if (api != null) call(SET_LOCATION, new SetMapLocationParams(lat, lon, 15)); });
    }

    private void bind() {
        long t = android.os.SystemClock.elapsedRealtime();
        if (bound || lastTry != 0 && t - lastTry < 60000) return;
        lastTry = t;
        pkg = installed(c);
        if (pkg == null) return;
        try {
            bound = c.bindService(new Intent("net.osmand.aidl.OsmandAidlServiceV2").setPackage(pkg), this, Context.BIND_AUTO_CREATE);
            if (!bound) c.unbindService(this);
        } catch (RuntimeException e) { bound = false; Log.e("OsmAnd", e); }
    }

    private void unbind() {
        if (bound) try { c.unbindService(this); } catch (RuntimeException e) { Log.e("OsmAnd", e); }
        bound = false; api = null;
    }

    @Override public void onServiceConnected(ComponentName n, IBinder b) { api = b; drawn = ""; refresh(); }
    @Override public void onServiceDisconnected(ComponentName n) { api = null; } // Android reconnects by itself when OsmAnd comes back

    /** Calls a method of the shape "boolean f(in Params p)". */
    private boolean call(int code, Parcelable p) {
        IBinder b = api;
        if (b == null) return false;
        Parcel in = Parcel.obtain(), out = Parcel.obtain();
        try {
            in.writeInterfaceToken(TOKEN);
            if (p != null) { in.writeInt(1); p.writeToParcel(in, 0); }
            if (!b.transact(code, in, out, 0)) return false;
            out.readException();
            return out.readInt() != 0;
        } catch (Exception e) {
            Log.e("OsmAnd call " + code, e);
            return false;
        } finally { in.recycle(); out.recycle(); }
    }

    private void clear() {
        if (mode == 1) call(REMOVE_LAYER, new RemoveMapLayerParams(LAYER));
        for (AFavorite f : favorites) call(REMOVE_FAVORITE, new RemoveFavoriteParams(f));
        favorites.clear(); favoriteKeys.clear();
        call(REFRESH, null);
    }

    private final Runnable draw = this::drawNow;

    private void drawNow() {
        if (mode == 0) return;
        if (api == null) { bind(); return; }
        Settings s = App.get.settings;
        long now = System.currentTimeMillis();
        StringBuilder key = new StringBuilder();
        ArrayList<AMapPoint> pts = new ArrayList<AMapPoint>();
        List<AFavorite> fav = new ArrayList<AFavorite>();
        List<String> fk = new ArrayList<String>();
        for (Book.Contact k : App.get.book.contacts()) {
            int color = Palette.color(k.call);
            if (k.pos != null) {
                long age = now - k.fixTime();
                boolean stale = age > s.staleMin() * 60000L;
                String at = Fmt.clock(k.fixTime());
                ArrayList<String> d = new ArrayList<String>();
                if (!k.status.isEmpty()) d.add("\u201c" + k.status + "\u201d");
                d.add("Position from " + at + (stale ? " (stale)" : ""));
                d.add("Signal " + Fmt.db(k.snr) + (k.via.isEmpty() ? "" : ", relayed by " + k.via));
                if (k.pos.speed == k.pos.speed && k.pos.speed > 0.7f) d.add("Moving " + (s.imperial() ? Math.round(k.pos.speed * 2.23694f) + " mph " : Math.round(k.pos.speed * 3.6f) + " km/h ") + Geo.compass(k.pos.heading));
                if (k.pos.battery >= 0) d.add("Battery " + k.pos.battery + "%");
                HashMap<String, String> p = new HashMap<String, String>();
                if (stale) p.put("point_stale_loc_param", "true");
                pts.add(new AMapPoint("c_" + k.call, k.call.substring(0, 1), k.call + "  " + at, k.status.isEmpty() ? (stale ? "Iris contact, stale" : "Iris contact") : k.status, LAYER,
                    stale ? 0xff8a8f8e : color, new ALatLon(k.pos.lat, k.pos.lon), d, p));
                fav.add(new AFavorite(k.pos.lat, k.pos.lon, k.call + " | " + at, k.status, GROUP, stale ? "brown" : Palette.name(k.call)));
                fk.add(k.call + k.posTime + stale + k.status);
                key.append(k.call).append(k.posTime).append(stale).append(k.status).append(k.via).append(Math.round(k.snr)).append(';');
            }
            for (Waypoint w : k.liveWaypoints(now)) {
                ArrayList<String> d = new ArrayList<String>();
                d.add("Shared by " + k.call + " at " + Fmt.clock(k.waypointTime));
                pts.add(new AMapPoint("w_" + k.call + "_" + w.name, "\u2691", w.name, "Waypoint of " + k.call, LAYER, color, new ALatLon(w.lat, w.lon), d, new HashMap<String, String>()));
                fav.add(new AFavorite(w.lat, w.lon, w.name + " (" + k.call + ")", "", GROUP, Palette.name(k.call)));
                fk.add(k.call + w.name + w.lat + w.lon);
                key.append(k.call).append(w.name).append(w.lat).append(w.lon).append(';');
            }
        }
        if (key.toString().equals(drawn) && !drawn.isEmpty()) return;
        if (key.length() == 0 && drawn.isEmpty()) return;
        boolean ok;
        if (mode == 1) {
            AMapLayer l = new AMapLayer(LAYER, "Iris stations", pts);
            ok = call(UPDATE_LAYER, new UpdateMapLayerParams(l)) || call(ADD_LAYER, new AddMapLayerParams(l));
        } else {
            ok = true;
            for (int i = favorites.size() - 1; i >= 0; i--) if (!fk.contains(favoriteKeys.get(i))) {
                call(REMOVE_FAVORITE, new RemoveFavoriteParams(favorites.remove(i)));
                favoriteKeys.remove(i);
            }
            for (int i = 0; i < fav.size(); i++) if (!favoriteKeys.contains(fk.get(i)) && call(ADD_FAVORITE, new AddFavoriteParams(fav.get(i)))) {
                favorites.add(fav.get(i)); favoriteKeys.add(fk.get(i));
            }
        }
        call(REFRESH, null);
        if (ok) drawn = key.toString();
    }
}
