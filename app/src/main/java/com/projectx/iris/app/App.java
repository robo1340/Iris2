package com.projectx.iris.app;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import com.projectx.iris.core.map.TileStore;
import com.projectx.iris.core.proto.Stats;
import com.projectx.iris.core.store.Book;

import java.io.File;
import java.util.concurrent.CopyOnWriteArrayList;

/** Objects shared by the screen and the radio service (both live in the same process). */
public final class App extends Application {
    /** Something the screens may want to redraw. Always called on the main thread. */
    public interface Watcher { void onChange(int what); }
    public static final int MESSAGES = 1, CONTACTS = 2, SETTINGS = 4, STATE = 8, TILES = 16;

    public static App get;
    public Settings settings;
    public Book book;
    public TileStore tiles;
    Voice voice;
    final Sounder sounder = new Sounder();
    /** Counters survive a restart of the service, not of the app. */
    public final Stats stats = new Stats();
    private final CopyOnWriteArrayList<Watcher> watchers = new CopyOnWriteArrayList<Watcher>();
    public final Handler main = new Handler(Looper.getMainLooper());

    @Override public void onCreate() {
        super.onCreate();
        get = this;
        settings = new Settings(this);
        book = new Book(new File(getFilesDir(), "book.dat"));
        voice = new Voice(new File(getFilesDir(), "voice.pcm"));
        stats.startedAt = System.currentTimeMillis();
        Notify.channels(this);
        new Thread("tiles") {
            @Override public void run() { // counting files can take a while
                TileStore t = new TileStore(new File(getFilesDir(), "tiles"), "Iris/" + BuildInfo.VERSION + " (Android; +" + BuildInfo.CONTACT + ")");
                t.limitBytes = (long) settings.cacheMb() << 20;
                t.keepBrowsed = settings.cacheTiles();
                t.trim();
                tiles = t;
                changed(TILES);
            }
        }.start();
    }

    public void watch(Watcher w) { watchers.add(w); }
    public void unwatch(Watcher w) { watchers.remove(w); }

    public void changed(final int what) {
        main.post(new Runnable() {
            @Override public void run() { for (Watcher w : watchers) w.onChange(what); }
        });
    }
}
