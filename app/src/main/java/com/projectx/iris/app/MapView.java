package com.projectx.iris.app;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.location.Location;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import com.projectx.iris.core.map.Geo;
import com.projectx.iris.core.map.TileSource;
import com.projectx.iris.core.map.TileStore;
import com.projectx.iris.core.proto.Waypoint;
import com.projectx.iris.core.store.Book;

import java.util.ArrayList;
import java.util.List;

/**
 * Stations relative to each other with range rings and a scale, optionally on top of map tiles. North is always up.
 */
final class MapView extends View {
    interface Listener {
        void onContact(Book.Contact c);
        void onWaypoint(String owner, Waypoint w);
        void onNothing();
        void onLongPress(double lat, double lon);
        void onAreaChanged();
    }

    private static final double MIN_ZOOM = 1, MAX_ZOOM = 23;
    private final Ui ui;
    private final Listener out;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), bmp = new Paint(Paint.FILTER_BITMAP_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Tiles tiles = new Tiles(this::invalidate);
    private double cx = 0.5, cy = 0.4, zoom = 3; // centre in world units; the world is 256 * 2^zoom pixels wide
    private boolean placed;
    /** Keeps the user's own position in the centre until the map is dragged. */
    boolean follow;
    TileSource source = TileSource.NONE;
    String selected = ""; // callsign, or callsign/waypoint

    /** Area selection in pixels, null when off. */
    RectF area;

    private static final class Hit { float x, y; Book.Contact c; String owner; Waypoint w; }
    private final List<Hit> hits = new ArrayList<Hit>();
    private final List<RectF> labels = new ArrayList<RectF>();

    MapView(Ui ui, Listener l) {
        super(ui.a);
        this.ui = ui; out = l;
        text.setTypeface(Typeface.DEFAULT_BOLD);
        double[] v = App.get.settings.view();
        if (v != null) { cx = v[0]; cy = v[1]; zoom = v[2]; placed = true; }
        setContentDescription("Map of stations");
    }

    void clearTiles() { tiles.clear(); invalidate(); }
    boolean offline() { return source.maxZoom > 0 && !source.url.isEmpty() && tiles.offline(); }
    void saveView() { if (placed) App.get.settings.view(cx, cy, zoom); }

    private double size() { return 256 * Math.pow(2, zoom); }
    private float px(double lon) { double dx = Geo.x(lon) - cx; if (dx > 0.5) dx -= 1; if (dx < -0.5) dx += 1; return (float) (getWidth() / 2.0 + dx * size()); }
    private float py(double lat) { return (float) (getHeight() / 2.0 + (Geo.y(lat) - cy) * size()); }
    double lonAt(float x) { return Geo.lon(wrap(cx + (x - getWidth() / 2.0) / size())); }
    double latAt(float y) { return Geo.lat(cy + (y - getHeight() / 2.0) / size()); }
    private static double wrap(double x) { return x - Math.floor(x); }
    double zoom() { return zoom; }

    void centre(double lat, double lon, double z) { cx = Geo.x(lon); cy = Geo.y(lat); zoom = z; placed = true; clamp(); invalidate(); }
    void zoomBy(double dz) { zoomAt(dz, getWidth() / 2f, getHeight() / 2f); }

    private void zoomAt(double dz, float x, float y) {
        double wx = cx + (x - getWidth() / 2.0) / size(), wy = cy + (y - getHeight() / 2.0) / size();
        zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom + dz));
        cx = wx - (x - getWidth() / 2.0) / size();
        cy = wy - (y - getHeight() / 2.0) / size();
        clamp();
        invalidate();
    }

    private void clamp() { cx = wrap(cx); cy = Math.max(0, Math.min(1, cy)); }

    private static Location me() { RadioService r = RadioService.get(); return r == null ? null : r.location(); }

    /** Shows every station and waypoint, and the user. Returns false when there is nothing to show. */
    boolean fit() {
        double x0 = 9, x1 = -9, y0 = 9, y1 = -9;
        List<double[]> l = new ArrayList<double[]>();
        long now = System.currentTimeMillis();
        for (Book.Contact c : App.get.book.contacts()) {
            if (c.pos != null) l.add(new double[]{c.pos.lat, c.pos.lon});
            for (Waypoint w : c.liveWaypoints(now)) l.add(new double[]{w.lat, w.lon});
        }
        for (Waypoint w : App.get.book.myWaypoints()) l.add(new double[]{w.lat, w.lon});
        Location m = me();
        if (m != null) l.add(new double[]{m.getLatitude(), m.getLongitude()});
        if (l.isEmpty()) return false;
        double ref = Geo.x(l.get(0)[1]); // measure around the first point, so a group across the date line stays together
        for (double[] q : l) {
            double x = Geo.x(q[1]) - ref; if (x > 0.5) x -= 1; if (x < -0.5) x += 1;
            double y = Geo.y(q[0]);
            x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y);
        }
        cx = wrap(ref + (x0 + x1) / 2); cy = (y0 + y1) / 2;
        double w = Math.max(1, getWidth() - ui.dp(190)), h = Math.max(1, getHeight() - ui.dp(200));
        double s = Math.min(w / Math.max(x1 - x0, 1e-9), h / Math.max(y1 - y0, 1e-9));
        zoom = Math.max(MIN_ZOOM, Math.min(l.size() == 1 ? 15.5 : 18, Math.log(s / 256) / Math.log(2)));
        cx = wrap(cx + ui.dp(26) / size()); // the buttons cover the right edge
        placed = true; follow = false;
        invalidate();
        return true;
    }

    // ------------------------------------------------------------------------------------------- drawing

    @Override protected void onDraw(Canvas c) {
        Location m = me();
        if (!placed && getWidth() > 0) { if (!fit()) { /* world view until something is known */ } }
        if (follow && m != null) { cx = Geo.x(m.getLongitude()); cy = Geo.y(m.getLatitude()); }
        c.drawColor(Ui.bg);
        boolean map = !source.url.isEmpty();
        if (map) drawTiles(c);
        hits.clear(); labels.clear();
        double lat = latAt(getHeight() / 2f), mpp = Geo.metresPerUnit(lat) / size();
        if (!map) drawGrid(c, m, mpp);
        drawStations(c, m);
        drawScale(c, mpp);
        if (area != null) drawArea(c);
    }

    private void drawTiles(Canvas c) {
        // on dense screens tiles are enlarged a little, otherwise their lettering would be unreadable
        int z = Math.max(0, Math.min(source.maxZoom, (int) Math.round(zoom - Math.log(ui.d) / Math.log(2) * 0.6)));
        int n = 1 << z;
        double s = size() / n, ox = getWidth() / 2.0 - cx * size(), oy = getHeight() / 2.0 - cy * size();
        int x0 = (int) Math.floor(-ox / s), x1 = (int) Math.floor((getWidth() - ox) / s), y0 = Math.max(0, (int) Math.floor(-oy / s)), y1 = Math.min(n - 1, (int) Math.floor((getHeight() - oy) / s));
        RectF d = new RectF(); Rect r = new Rect();
        for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) {
            int xx = (x % n + n) % n;
            d.set((float) (ox + x * s), (float) (oy + y * s), (float) (ox + (x + 1) * s) + 0.5f, (float) (oy + (y + 1) * s) + 0.5f);
            Bitmap b = tiles.get(source, z, xx, y);
            if (b != null) { c.drawBitmap(b, null, d, bmp); continue; }
            for (int up = 1; up <= 5 && z - up >= 0; up++) { // meanwhile a coarser tile, enlarged
                b = up == 1 ? tiles.get(source, z - 1, xx >> 1, y >> 1) : tiles.peek(source, z - up, xx >> up, y >> up);
                if (b == null) continue;
                int q = 1 << up, w = b.getWidth() / q, h = b.getHeight() / q;
                if (w == 0) break;
                r.set((xx % q) * w, (y % q) * h, (xx % q + 1) * w, (y % q + 1) * h);
                c.drawBitmap(b, r, d, bmp);
                break;
            }
        }
    }

    /** Range rings around the user, or around the centre of the view while there is no fix. */
    private void drawGrid(Canvas c, Location m, double mpp) {
        boolean imp = App.get.settings.imperial();
        float x = m == null ? getWidth() / 2f : px(m.getLongitude()), y = m == null ? getHeight() / 2f : py(m.getLatitude());
        if (m != null) mpp = Geo.metresPerUnit(m.getLatitude()) / size();
        double step = Geo.niceLength(Math.min(getWidth(), getHeight()) * 0.24 * mpp, imp), max = Math.hypot(Math.max(x, getWidth() - x), Math.max(y, getHeight() - y)) * mpp;
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(ui.dp(1)); p.setColor(Ui.line);
        c.drawLine(x, 0, x, getHeight(), p); c.drawLine(0, y, getWidth(), y, p);
        text.setTextSize(ui.dp(12)); text.setColor(Ui.muted);
        int i = Math.max(1, (int) (Math.max(0, Math.hypot(Math.max(0, Math.max(-x, x - getWidth())), Math.max(0, Math.max(-y, y - getHeight()))) * mpp) / step));
        for (int k = 0; i * step <= max && k < 14; i++, k++) {
            float r = (float) (i * step / mpp);
            c.drawCircle(x, y, r, p);
            String t = Geo.distanceText(i * step, imp);
            float ty = y - r;
            if (ty > ui.dp(10) && x > 0 && x < getWidth()) {
                float w = text.measureText(t);
                p.setStyle(Paint.Style.FILL); p.setColor(Ui.bg);
                c.drawRect(x - w / 2 - ui.dp(4), ty - ui.dp(8), x + w / 2 + ui.dp(4), ty + ui.dp(8), p);
                c.drawText(t, x - w / 2, ty + ui.dp(4), text);
                p.setStyle(Paint.Style.STROKE); p.setColor(Ui.line);
            }
        }
        p.setStyle(Paint.Style.FILL);
        text.setTextSize(ui.dp(15));
        c.drawText("N", ui.dp(18), ui.dp(38), text);
        Path a = new Path(); a.moveTo(ui.dp(23.5f), ui.dp(10)); a.lineTo(ui.dp(18.5f), ui.dp(21)); a.lineTo(ui.dp(28.5f), ui.dp(21)); a.close();
        p.setColor(Ui.muted); c.drawPath(a, p);
    }

    private void label(Canvas c, String t, float x, float y, int color, boolean strong) {
        text.setTextSize(ui.dp(strong ? 13 : 12));
        if (t.length() > 26) t = t.substring(0, 25) + "\u2026";
        float w = text.measureText(t) / 2 + ui.dp(6), h = ui.dp(9.5f);
        RectF r = new RectF(x - w, y - h, x + w, y + h);
        for (RectF q : labels) if (RectF.intersects(q, r)) return; // the newer station keeps its label
        labels.add(r);
        p.setStyle(Paint.Style.FILL); p.setColor(Ui.surface & 0xffffff | 0xe8000000);
        c.drawRoundRect(r, ui.dp(5), ui.dp(5), p);
        text.setColor(color);
        c.drawText(t, x - w + ui.dp(6), y + ui.dp(4.5f), text);
    }

    private void drawStations(Canvas c, Location m) {
        long now = System.currentTimeMillis();
        Settings s = App.get.settings;
        List<Book.Contact> l = App.get.book.contacts(); // most recent first
        float r = ui.dp(11);
        if (s.tracks()) for (Book.Contact k : l) if (k.track.size() > 1) {
            Path q = new Path();
            for (int i = 0; i < k.track.size(); i++) { double[] t = k.track.get(i); if (i == 0) q.moveTo(px(t[1]), py(t[0])); else q.lineTo(px(t[1]), py(t[0])); }
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(ui.dp(2.5f)); p.setColor(Palette.color(k.call) & 0xffffff | 0x90000000);
            c.drawPath(q, p);
        }
        if (m != null) {
            float x = px(m.getLongitude()), y = py(m.getLatitude());
            float acc = (float) (m.getAccuracy() / (Geo.metresPerUnit(m.getLatitude()) / size()));
            p.setStyle(Paint.Style.FILL); p.setColor(Ui.rx & 0xffffff | 0x26000000);
            if (acc > ui.dp(10)) c.drawCircle(x, y, acc, p);
            for (Book.Contact k : l) if (k.call.equals(selected) && k.pos != null) {
                float a = px(k.pos.lon), b = py(k.pos.lat);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(ui.dp(2)); p.setColor(Ui.accent); p.setPathEffect(new DashPathEffect(new float[]{ui.dp(7), ui.dp(5)}, 0));
                c.drawLine(x, y, a, b, p);
                p.setPathEffect(null);
                label(c, ContactSheet.where(k.pos), (x + a) / 2, (y + b) / 2, Ui.accent, true);
            }
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xffffffff); c.drawCircle(x, y, ui.dp(9), p);
            p.setColor(Ui.rx); c.drawCircle(x, y, ui.dp(6.5f), p);
            label(c, "You", x, y + ui.dp(20), Ui.text, false);
        }
        for (Waypoint w : App.get.book.myWaypoints()) waypoint(c, s.call(), w);
        for (Book.Contact k : l) for (Waypoint w : k.liveWaypoints(now)) waypoint(c, k.call, w);
        for (int i = l.size() - 1; i >= 0; i--) { // newest on top
            Book.Contact k = l.get(i);
            if (k.pos == null) continue;
            float x = px(k.pos.lon), y = py(k.pos.lat);
            boolean stale = ContactSheet.stale(k), sel = k.call.equals(selected);
            int col = stale ? Ui.muted : Palette.color(k.call);
            p.setStyle(Paint.Style.FILL);
            if (!stale && k.pos.heading == k.pos.heading && k.pos.speed > 0.7f) {
                c.save(); c.translate(x, y); c.rotate(k.pos.heading);
                Path q = new Path(); q.moveTo(0, -r * 2.1f); q.lineTo(-r * 0.75f, -r * 0.7f); q.lineTo(r * 0.75f, -r * 0.7f); q.close();
                p.setColor(col); c.drawPath(q, p); c.restore();
            }
            p.setColor(sel ? Ui.accent : 0xffffffff); c.drawCircle(x, y, r + ui.dp(sel ? 4 : 2), p);
            p.setColor(col); c.drawCircle(x, y, r, p);
            if (stale) { p.setColor(Ui.surface); c.drawCircle(x, y, r - ui.dp(3), p); }
            text.setTextSize(ui.dp(13)); text.setColor(stale ? Ui.muted : 0xffffffff);
            String t = k.call.isEmpty() ? "?" : k.call.substring(0, 1);
            c.drawText(t, x - text.measureText(t) / 2, y + ui.dp(4.5f), text);
            Hit h = new Hit(); h.x = x; h.y = y; h.c = k; hits.add(h);
        }
        for (Book.Contact k : l) { // labels last and newest first, so they win
            if (k.pos == null) continue;
            float x = px(k.pos.lon), y = py(k.pos.lat);
            boolean stale = ContactSheet.stale(k);
            label(c, k.call + (stale ? ", " + Fmt.ago(now - k.fixTime()) : ""), x, y + ui.dp(23), stale ? Ui.muted : Ui.text, true);
            if (!k.status.isEmpty() && !stale) label(c, k.status, x, y - ui.dp(25), Ui.text, false);
        }
    }

    private void waypoint(Canvas c, String owner, Waypoint w) {
        float x = px(w.lon), y = py(w.lat), r = ui.dp(10);
        boolean sel = selected.equals(owner + "/" + w.name);
        Path q = new Path(); q.moveTo(x, y - r - ui.dp(2)); q.lineTo(x + r + ui.dp(2), y); q.lineTo(x, y + r + ui.dp(2)); q.lineTo(x - r - ui.dp(2), y); q.close();
        p.setStyle(Paint.Style.FILL); p.setColor(sel ? Ui.accent : 0xffffffff); c.drawPath(q, p);
        q = new Path(); q.moveTo(x, y - r); q.lineTo(x + r, y); q.lineTo(x, y + r); q.lineTo(x - r, y); q.close();
        p.setColor(Palette.color(owner)); c.drawPath(q, p);
        label(c, w.name, x, y + ui.dp(22), Ui.text, false);
        Hit h = new Hit(); h.x = x; h.y = y; h.owner = owner; h.w = w; hits.add(h);
    }

    private void drawScale(Canvas c, double mpp) {
        boolean imp = App.get.settings.imperial();
        double len = Geo.niceLength(ui.dp(120) * mpp, imp);
        float w = (float) (len / mpp), x = ui.dp(16), y = getHeight() - ui.dp(16);
        String t = Geo.distanceText(len, imp);
        text.setTextSize(ui.dp(12));
        String at = source.attribution;
        p.setStyle(Paint.Style.FILL); p.setColor(Ui.surface & 0xffffff | 0xd8000000);
        c.drawRoundRect(x - ui.dp(8), y - ui.dp(22), x + Math.max(w, text.measureText(t)) + ui.dp(8), y + ui.dp(7), ui.dp(6), ui.dp(6), p);
        text.setColor(Ui.text);
        c.drawText(t, x, y - ui.dp(8), text);
        p.setColor(Ui.text);
        c.drawRect(x, y, x + w, y + ui.dp(2), p); c.drawRect(x, y - ui.dp(5), x + ui.dp(2), y, p); c.drawRect(x + w - ui.dp(2), y - ui.dp(5), x + w, y, p);
        if (!at.isEmpty()) {
            text.setTextSize(ui.dp(9)); text.setTypeface(Typeface.DEFAULT);
            float room = getWidth() - ui.dp(12);
            int n = text.breakText(at, true, room, null);
            at = at.substring(0, n);
            float aw = text.measureText(at);
            p.setColor(Ui.surface & 0xffffff | 0xc0000000);
            c.drawRect(getWidth() - aw - ui.dp(8), 0, getWidth(), ui.dp(14), p);
            text.setColor(Ui.muted);
            c.drawText(at, getWidth() - aw - ui.dp(4), ui.dp(10.5f), text);
            text.setTypeface(Typeface.DEFAULT_BOLD);
        }
    }

    private void drawArea(Canvas c) {
        RectF a = area;
        p.setStyle(Paint.Style.FILL); p.setColor(0x70000000);
        c.drawRect(0, 0, getWidth(), a.top, p); c.drawRect(0, a.bottom, getWidth(), getHeight(), p);
        c.drawRect(0, a.top, a.left, a.bottom, p); c.drawRect(a.right, a.top, getWidth(), a.bottom, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(ui.dp(2)); p.setColor(Ui.accent);
        c.drawRect(a, p);
        p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 4; i++) c.drawCircle((i & 1) == 0 ? a.left : a.right, i < 2 ? a.top : a.bottom, ui.dp(10), p);
    }

    /** The selected rectangle as a new, unnamed area. */
    TileStore.Area selection() {
        TileStore.Area t = new TileStore.Area();
        t.north = latAt(area.top); t.south = latAt(area.bottom); t.west = lonAt(area.left); t.east = lonAt(area.right);
        return t;
    }

    // ------------------------------------------------------------------------------------------- touch

    private float lx, ly, downX, downY, lastDist;
    private boolean moved, pinched;
    private long downAt, lastTap;
    private int corner = -1; // 0-3 a corner, 4 the whole area, -1 the map
    private final Runnable longPress = this::held;
    private void held() {
        if (moved || pinched || area != null) return;
        moved = true; // swallow the tap that follows
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        out.onLongPress(latAt(downY), lonAt(downX));
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int n = e.getPointerCount();
        float x = 0, y = 0;
        int up = e.getActionMasked() == MotionEvent.ACTION_POINTER_UP ? e.getActionIndex() : -1, k = 0;
        for (int i = 0; i < n; i++) if (i != up) { x += e.getX(i); y += e.getY(i); k++; }
        x /= k; y /= k;
        float dist = k < 2 ? 0 : (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x; downY = y; downAt = e.getEventTime(); moved = pinched = false;
                corner = -1;
                if (area != null) {
                    float best = ui.dp(36);
                    for (int i = 0; i < 4; i++) {
                        float q = (float) Math.hypot(x - ((i & 1) == 0 ? area.left : area.right), y - (i < 2 ? area.top : area.bottom));
                        if (q < best) { best = q; corner = i; }
                    }
                    if (corner < 0 && area.contains(x, y)) corner = 4;
                }
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_POINTER_UP:
                pinched = true; removeCallbacks(longPress);
                break;
            case MotionEvent.ACTION_MOVE:
                if (!moved && !pinched && Math.hypot(x - downX, y - downY) < ViewConfiguration.get(getContext()).getScaledTouchSlop()) return true;
                if (!moved) { moved = true; removeCallbacks(longPress); }
                if (corner >= 0 && k == 1) dragArea(x - lx, y - ly);
                else {
                    follow = false; placed = true;
                    cx -= (x - lx) / size(); cy -= (y - ly) / size();
                    clamp();
                    if (k > 1 && lastDist > 0 && dist > 0) zoomAt(Math.log(dist / lastDist) / Math.log(2), x, y);
                    if (area != null) out.onAreaChanged();
                }
                invalidate();
                break;
            case MotionEvent.ACTION_UP:
                removeCallbacks(longPress);
                if (!moved && !pinched) {
                    if (e.getEventTime() - lastTap < 300) { zoomAt(1, x, y); lastTap = 0; }
                    else { lastTap = e.getEventTime(); if (area == null) tap(x, y); }
                    performClick();
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPress);
                break;
            default:
        }
        lx = x; ly = y; lastDist = dist;
        return true;
    }

    @Override public boolean performClick() { return super.performClick(); }

    private void dragArea(float dx, float dy) {
        float min = ui.dp(60), w = getWidth(), h = getHeight(), m = ui.dp(12);
        if (corner == 4) {
            dx = Math.max(m - area.left, Math.min(w - m - area.right, dx)); dy = Math.max(m - area.top, Math.min(h - m - area.bottom, dy));
            area.offset(dx, dy);
        } else {
            if ((corner & 1) == 0) area.left = Math.max(m, Math.min(area.right - min, area.left + dx)); else area.right = Math.min(w - m, Math.max(area.left + min, area.right + dx));
            if (corner < 2) area.top = Math.max(m, Math.min(area.bottom - min, area.top + dy)); else area.bottom = Math.min(h - m, Math.max(area.top + min, area.bottom + dy));
        }
        out.onAreaChanged();
    }

    private void tap(float x, float y) {
        Hit best = null;
        double d = ui.dp(30);
        for (Hit h : hits) { double q = Math.hypot(h.x - x, h.y - y) - (h.c != null ? ui.dp(4) : 0); if (q < d) { d = q; best = h; } }
        if (best == null) { selected = ""; out.onNothing(); }
        else if (best.c != null) { selected = best.c.call; out.onContact(best.c); }
        else { selected = best.owner + "/" + best.w.name; out.onWaypoint(best.owner, best.w); }
        invalidate();
    }
}
