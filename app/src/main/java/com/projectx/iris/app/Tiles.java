package com.projectx.iris.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;

import com.projectx.iris.core.map.TileSource;
import com.projectx.iris.core.map.TileStore;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Decoded tiles in memory, loaded from storage first and from the server second. Main thread only, except the loaders. */
final class Tiles {
    private final LruCache<String, Bitmap> mem = new LruCache<String, Bitmap>((int) Math.min(64 << 20, Runtime.getRuntime().maxMemory() / 6)) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private final Set<String> busy = new HashSet<String>(), missing = new HashSet<String>();
    private final Runnable changed;
    private volatile long offlineUntil;
    private int loaded;
    /** Newest request first, so that the visible part of the map appears before what was scrolled past. */
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(3, 3, 10, TimeUnit.SECONDS, new LinkedBlockingDeque<Runnable>() {
        @Override public boolean offer(Runnable r) { return super.offerFirst(r); }
    });

    Tiles(Runnable changed) { this.changed = changed; pool.allowCoreThreadTimeOut(true); }

    /** The last attempts to reach the server have failed. */
    boolean offline() { return System.currentTimeMillis() < offlineUntil; }

    Bitmap peek(TileSource s, int z, int x, int y) { return mem.get(s.id + "/" + z + "/" + x + "/" + y); }

    /** Returns the tile or null; in that case it is on its way and {@link #changed} will run. */
    Bitmap get(final TileSource s, final int z, final int x, final int y) {
        final String k = s.id + "/" + z + "/" + x + "/" + y;
        Bitmap b = mem.get(k);
        final TileStore st = App.get.tiles;
        if (b != null || st == null || busy.contains(k) || missing.contains(k) && offline()) return b;
        if (busy.size() > 60) return null;
        busy.add(k);
        pool.execute(() -> {
            byte[] d = st.read(s.id, z, x, y);
            Bitmap m = decode(d);
            if (m != null) done(k, m, false);
            boolean gone = false;
            if ((m == null || st.outdated(s.id, z, x, y)) && !offline()) {
                try {
                    byte[] n = st.fetch(s, z, x, y, false);
                    if (n != null) { Bitmap q = decode(n); if (q != null) m = q; }
                    else gone = m == null;
                    if (++loaded % 200 == 0) st.trim();
                } catch (IOException | RuntimeException e) { offlineUntil = System.currentTimeMillis() + 15000; }
            }
            done(k, m, true);
            if (gone) App.get.main.post(() -> missing.add(k));
        });
        return null;
    }

    private static Bitmap decode(byte[] d) {
        if (d == null) return null;
        try { return BitmapFactory.decodeByteArray(d, 0, d.length); } catch (OutOfMemoryError e) { return null; }
    }

    private void done(final String k, final Bitmap b, final boolean last) {
        App.get.main.post(() -> {
            if (last) busy.remove(k);
            if (b != null) { mem.put(k, b); missing.remove(k); } else if (last) missing.add(k);
            changed.run();
        });
    }

    void clear() { mem.evictAll(); missing.clear(); offlineUntil = 0; }
}
