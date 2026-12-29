package com.projectx.iris.app;

import android.content.Context;
import android.os.PowerManager;

import com.projectx.iris.core.map.TileSource;
import com.projectx.iris.core.map.TileStore;

/** The one area download that can run at a time. Goes on when the tab or the screen changes. */
final class Download {
    private Download() {}
    private static volatile Thread thread;
    private static volatile String name = "", text = "";

    static Thread running() { return thread; }
    static String name() { return name; }
    static String text() { return text; }

    static void start(Context c, final TileSource s, final TileStore.Area a) {
        if (thread != null) return;
        name = a.name;
        text = "Starting\u2026";
        final PowerManager.WakeLock w = ((PowerManager) c.getApplicationContext().getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "iris:download");
        w.acquire(3 * 3600000L);
        final long[] last = {0};
        Thread t = new Thread("download") {
            @Override public void run() {
                boolean ok = false;
                try {
                    ok = App.get.tiles.download(s, a, (done, total, failed, bytes) -> {
                        long n = System.currentTimeMillis();
                        if (n - last[0] < 400 && done < total) return;
                        last[0] = n;
                        text = done + " of " + total + " tiles, " + Fmt.bytes(bytes) + (failed > 0 ? ", " + failed + " failed" : "");
                        App.get.changed(App.TILES);
                    });
                } catch (RuntimeException e) { Log.e("download", e); }
                finally { if (w.isHeld()) w.release(); }
                text = ok ? "Saved \u201c" + a.name + "\u201d, " + Fmt.bytes(a.bytes) : "\u201c" + a.name + "\u201d is incomplete. Save the same area again to continue.";
                thread = null;
                App.get.changed(App.TILES);
            }
        };
        thread = t;
        t.start();
    }

    static void cancel() { Thread t = thread; if (t != null) t.interrupt(); }
}
