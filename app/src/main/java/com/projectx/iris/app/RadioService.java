package com.projectx.iris.app;

import android.Manifest;
import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.os.BatteryManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;

import com.projectx.iris.core.map.Geo;
import com.projectx.iris.core.phy.Mode;
import com.projectx.iris.core.phy.Receiver;
import com.projectx.iris.core.phy.Transmitter;
import com.projectx.iris.core.proto.Header;
import com.projectx.iris.core.proto.Mesh;
import com.projectx.iris.core.proto.Position;
import com.projectx.iris.core.proto.Waypoint;
import com.projectx.iris.core.store.Book;

import java.util.List;
import java.util.Random;

/**
 * Listens, answers, relays and beacons, whether or not the screen is on.
 *
 * <p>What keeps it alive with the screen locked: a foreground service that declares the microphone and location types
 * (without them Android 9 to 11+ silently delivers zeros), a partial wake lock (without it the CPU sleeps between
 * samples), an alarm that works in Doze as a watchdog, and one thread that is paced by the sound card instead of by
 * timers.
 */
public final class RadioService extends Service implements Mesh.Listener, Receiver.Listener {
    public static final int OFF = 0, LISTENING = 1, RECEIVING = 2, DECODED = 3, SENDING = 4, FAILED = 5;

    private static volatile RadioService self;

    /** The running service or null. */
    public static RadioService get() { return self; }

    /** Returns false when Android does not allow it (started from the background) or the microphone is not permitted. */
    public static boolean start(Context c) {
        App.get.settings.running(true);
        if (self != null) return true;
        if (!Locator.granted(c, Manifest.permission.RECORD_AUDIO)) return false;
        try {
            Intent i = new Intent(c, RadioService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
            return true;
        } catch (RuntimeException e) { // ForegroundServiceStartNotAllowedException since Android 12
            Log.e("cannot start service", e);
            return false;
        }
    }

    public static void stop(Context c) {
        App.get.settings.running(false);
        App.get.settings.voiceRepeat(false); // must not come back by surprise at the next start
        c.stopService(new Intent(c, RadioService.class));
        WakeReceiver.cancel(c);
    }

    private App app;
    private Settings set;
    private PowerManager.WakeLock wake;
    private Mesh mesh;
    private Locator gps;
    private OsmAnd osmand;
    private volatile Radio radio;
    private volatile long lastLoop;
    private volatile boolean uiVisible;
    private final Random rnd = new Random();

    /** What the status light shows; momentary states fall back by themselves. */
    private volatile int state = LISTENING;
    private volatile long stateUntil;
    private volatile String problem = "";
    private static final String OUTPUT = "Sound output failed.";
    private volatile long txStart, txLength;

    // beacon timing, elapsedRealtime
    private long nextBeacon, nextWaypoints, lastBeacon, lastHousekeeping;
    private Position lastBeaconPos;
    private String note = "";

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        app = App.get;
        set = app.settings;
        if (!foreground()) return;
        self = this;
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "iris:radio");
        wake.setReferenceCounted(false);
        wake.acquire();
        mesh = new Mesh(this, rnd, app.stats);
        gps = new Locator(this);
        osmand = new OsmAnd(this);
        applySettings();
        nextBeacon = SystemClock.elapsedRealtime() + 15000;
        app.voice.letGo();
        app.voice.sendNow = false;
        app.voice.state = Voice.IDLE;
        launch();
        WakeReceiver.schedule(this);
        Notify.cancel(this, Notify.ID_PROBLEM);
        app.changed(App.STATE);
    }

    /** Enters the foreground with exactly the service types that are permitted right now. */
    private boolean foreground() {
        Notification n = Notify.service(this, "Waiting for the first signal");
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                int t = 0;
                if (Build.VERSION.SDK_INT >= 30 && Locator.granted(this, Manifest.permission.RECORD_AUDIO)) t |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
                if (Locator.allowed(this)) t |= ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
                if (t != 0) startForeground(Notify.ID_SERVICE, n, t); else startForeground(Notify.ID_SERVICE, n);
            } else startForeground(Notify.ID_SERVICE, n);
            return true;
        } catch (RuntimeException e) { // SecurityException on Android 14+ when restarted without a visible activity
            Log.e("startForeground", e);
            Notify.problem(this, "Iris has stopped listening", "Android ended the radio service and only lets it restart while Iris is on the screen. Tap to resume.");
            stopSelf();
            return false;
        }
    }

    /** Called when a permission was granted while the service was already running. */
    public void permissionsChanged() { foreground(); applySettings(); }

    @Override public int onStartCommand(Intent i, int f, int id) { return self == null ? START_NOT_STICKY : START_STICKY; }

    /** The app was swiped away: the service goes on, but some phones kill the process. The alarm brings it back or tells the user. */
    @Override public void onTaskRemoved(Intent i) { if (self != null) WakeReceiver.schedule(this); }

    @Override public void onDestroy() {
        if (self == this) {
            self = null;
            Radio r = radio;
            radio = null;
            if (r != null) r.interrupt();
            app.voice.letGo();
            app.voice.sendNow = false;
            app.sounder.send = app.sounder.listening = false;
            gps.rate(0);
            osmand.close();
            app.book.save();
            wake.release();
        }
        app.changed(App.STATE | App.MESSAGES);
        super.onDestroy();
    }

    private void launch() {
        lastLoop = SystemClock.elapsedRealtime();
        radio = new Radio();
        radio.start();
    }

    /** From the watchdog alarm: replaces the radio thread when it hangs, for example in a broken audio driver. */
    void checkHealth() {
        if (SystemClock.elapsedRealtime() - lastLoop > 90000) {
            Log.i("radio thread hangs, starting a new one");
            Radio r = radio;
            if (r != null) r.interrupt();
            launch();
        }
        if (!wake.isHeld()) wake.acquire();
    }

    /** Copies the settings into the running system. */
    public void applySettings() {
        mesh.myCall = set.call(); mesh.mode = set.mode(); mesh.hops = set.hops(); mesh.forwarding = set.forwarding();
        mesh.leadMs = set.lead(); mesh.turnaroundMs = set.turnaround(); mesh.tries = set.tries();
        gpsRate();
        osmand.mode(set.osmand());
    }

    public void uiVisible(boolean v) { uiVisible = v; gpsRate(); }

    private void gpsRate() {
        int s = 0;
        if (set.beacon()) s = Math.max(5, Math.min(60, set.beaconSec() / 4));
        else if (set.ackPosition()) s = 60;
        if (uiVisible) s = s == 0 ? 5 : Math.min(s, 5);
        final int v = s;
        app.main.post(() -> gps.rate(v));
    }

    // ------------------------------------------------------------------------------------------- for the screens

    public int state() {
        if (!problem.isEmpty()) return FAILED;
        if (state != SENDING && stateUntil < SystemClock.elapsedRealtime()) {
            Radio r = radio;
            return r != null && r.rx.receiving() ? RECEIVING : LISTENING;
        }
        return state;
    }

    /** Why the state is FAILED. */
    public String problem() { return problem; }
    /** Progress of the running transmission, 0..1. */
    public float txProgress() { long l = txLength; return l == 0 ? 0 : Math.min(1f, (SystemClock.elapsedRealtime() - txStart) / (float) l); }
    public int queued() { return mesh.queued(); }
    /** Loudness of the received audio, dB below full scale. */
    public float level() { Radio r = radio; return r == null ? -90 : r.rx.levelDb(); }
    public float peak() { Radio r = radio; return r == null ? 0 : r.audio.peak; }
    public float clipping() { Radio r = radio; return r == null ? 0 : r.audio.clipping; }
    public String input() { Radio r = radio; return r == null ? "" : r.audio.description; }
    String speakerLeak() { Radio r = radio; return r == null ? "" : r.audio.monitor.leak(); }
    /** Why the radio cannot be heard through the speaker, or "". */
    public String speakerProblem() { Radio r = radio; return r == null ? "" : r.audio.monitor.status; }
    public boolean cable() { Radio r = radio; return r != null && r.audio.cableConnected(); }
    /** Seconds until the voice message goes out again. */
    long repeatIn() { return Math.max(0, repeatAt(System.currentTimeMillis()) - System.currentTimeMillis() + 999) / 1000; }

    private long repeatAt(long now) { return lastVoice(now) + set.voiceMinutes() * 60000L; }

    private long lastVoice(long now) {
        long last = set.voiceLast();
        if (last > now) set.voiceLast(last = now); // the clock was set back
        return last;
    }

    /** Android holds the volume down until the user confirms its warning. */
    boolean volumeLimited() { Radio r = radio; return r != null && r.audio.limited; }

    public Location location() { return gps.last(); }
    public Position position() { return gps.position(); }
    public boolean gpsEnabled() { return gps.enabled(); }
    public String osmandState() { return osmand.state(); }
    void centerOsmAnd(double lat, double lon) { osmand.center(lat, lon); }
    public void refreshOsmAnd() { osmand.refresh(); }
    /** Seconds until the next automatic beacon, or -1. */
    public int beaconIn() { return set.beacon() ? (int) Math.max(0, (nextBeacon - SystemClock.elapsedRealtime()) / 1000) : -1; }

    public boolean sendText(String text, String to, boolean ack) {
        long now = System.currentTimeMillis();
        Book.Message m = new Book.Message();
        m.time = m.stateTime = now; m.from = set.call(); m.to = to; m.text = text; m.ack = ack && !to.isEmpty();
        synchronized (mesh) { // the frame must not be sent before the message is in the book
            m.seq = mesh.sendText(text, to, m.ack, now);
            m.state = Book.QUEUED;
            if (m.seq < 0) return false;
            app.book.add(m);
        }
        app.changed(App.MESSAGES);
        return true;
    }

    public void ping(String to) { mesh.sendPing(to, System.currentTimeMillis()); note = "Checking the link to " + to; }

    public void cancel(int seq) { mesh.cancel(seq); app.book.state(seq, Book.FAILED, -1, Float.NaN, "", System.currentTimeMillis()); app.changed(App.MESSAGES); }

    /** Queues a position beacon. Returns false when there is no fix yet. */
    public boolean sendBeacon(boolean byHand) {
        Position p = gps.position();
        if (p == null || !byHand && p.ageMin > 24 * 60) return false;
        p.battery = battery();
        lastBeacon = SystemClock.elapsedRealtime();
        lastBeaconPos = p;
        return mesh.sendPosition(p, set.status(), System.currentTimeMillis());
    }

    public boolean sendWaypoints() { return mesh.sendWaypoints(app.book.myWaypoints(), System.currentTimeMillis()); }

    /** Restarts the beacon clock after the period was changed. */
    public void beaconSettingsChanged() { applySettings(); nextBeacon = SystemClock.elapsedRealtime() + 5000; nextWaypoints = 0; }

    private int battery() {
        try { return ((BatteryManager) getSystemService(BATTERY_SERVICE)).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY); }
        catch (RuntimeException e) { return -1; }
    }

    // ------------------------------------------------------------------------------------------- radio thread

    private final class Radio extends Thread {
        final Audio audio = new Audio(RadioService.this);
        final Receiver rx = new Receiver(RadioService.this);
        final Transmitter tx = new Transmitter();
        private int source = -1;
        private long muteReported, reopened;
        private int heard;
        private final Voice voice = app.voice;
        private final Sounder sounder = app.sounder;
        private long lastBusy, waitingSince;
        private int played = -1; // position in the message while the user listens to it

        Radio() { super("radio"); audio.monitor.cap = set.speakerCap(); }

        @Override public void run() {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
            int fails = 0;
            boolean cable = false;
            long cableCheck = 0;
            while (radio == this && !isInterrupted()) {
                try {
                    long t = SystemClock.elapsedRealtime();
                    lastLoop = t;
                    int want = set.input();
                    boolean replug = false;
                    if (t - cableCheck > 3000) { cableCheck = t; boolean c = audio.cableConnected(); replug = c != cable; cable = c; }
                    if (source != want || replug) { // also after the cable was plugged in or pulled out
                        boolean ok = audio.open(want);
                        source = ok ? want : -1;
                        rx.reset();
                        if (!ok) { trouble("The microphone cannot be opened. Another app may be using it."); sleep(3000); }
                    }
                    int n = audio.read();
                    if (n < 0) { // sending and beacons must go on even without an input
                        if (++fails > 25) { source = -1; fails = 0; }
                        sleep(40);
                    } else {
                        fails = 0;
                        if (audio.muted()) muted(); else if (audio.zeroMs == 0 && !problem.isEmpty() && !problem.startsWith(OUTPUT)) trouble("");
                        rx.feed(audio.samples(), 0, n);
                        if (sounder.listening) sounder.feed(audio.raw(), audio.rawCount(), audio.rate());
                        if (voice.listen || played >= 0) listen();
                        else {
                            int hear = sounder.listening ? Monitor.OFF : set.speaker();
                            if (hear != heard) { heard = hear; audio.monitor.retry(); }
                            audio.listen(hear, set.speakerGain() / 100f, rx.receiving());
                        }
                    }
                    volume(t, cable);
                    if (audio.monitor.cap != set.speakerCap()) set.speakerCap(audio.monitor.cap);
                    timers(t);
                    Mesh.Tx m = mesh.poll(System.currentTimeMillis(), rx.busy());
                    if (m != null) send(m); else voice(t);
                } catch (InterruptedException e) {
                    break;
                } catch (RuntimeException e) { // never let one bad frame end the service
                    Log.e("radio loop", e);
                    rx.reset();
                }
            }
            audio.close();
        }

        private boolean seen, asked;
        private long volumeCheck;

        /**
         * Android warns about loud headphones as soon as the volume goes up, and keeps it low until someone taps OK. That
         * must not happen in the middle of a transmission, so the volume is tried out while the user looks at Iris anyway.
         */
        private void volume(long t, boolean cable) {
            if (!uiVisible || !cable) { seen = false; return; }
            if (!set.autoVolume() || t - volumeCheck < 1000) return;
            volumeCheck = t;
            boolean was = audio.limited;
            if (!seen) { // Iris was opened or the cable was plugged in
                seen = true;
                audio.tryVolume();
                asked = audio.limited;
                if (asked) note = "Tap OK on Android's volume warning. The radio needs the full volume.";
            } else if (asked && audio.limited) audio.confirmed();
            if (was && !audio.limited) { note = "Full volume is allowed again."; Notify.cancel(RadioService.this, Notify.ID_VOLUME); }
            if (was != audio.limited) app.changed(App.SETTINGS);
        }

        /** After a transmission: the limit came back while nobody was looking. */
        private void volumeNotice(boolean before) {
            if (before || !audio.limited) return;
            app.changed(App.SETTINGS);
            if (uiVisible) seen = false; // ask right after this transmission
            else Notify.volume(RadioService.this);
        }

        private void send(Mesh.Tx m) {
            // The speaker has to be completely off, or some phones would send our signal there instead of into the cable.
            if (audio.monitor.stop()) SystemClock.sleep(150);
            float[] x = tx.build(m.h, m.payload, set.lead());
            txStart = SystemClock.elapsedRealtime();
            txLength = x.length / 8 + 100;
            state = SENDING;
            app.changed(App.STATE);
            boolean low = audio.limited, ok = audio.play(x, set.txLevel() / 100f, set.autoVolume());
            volumeNotice(low);
            state = LISTENING;
            stateUntil = 0;
            rx.reset(); // whatever is buffered is our own voice
            mesh.sent(m, System.currentTimeMillis());
            if (!ok) trouble(OUTPUT + " Check the cable."); else if (problem.startsWith(OUTPUT)) trouble("");
            app.changed(App.STATE);
        }

        /** Everything that the buttons of the voice page and the repeat clock ask for. */
        private void voice(long t) {
            if (rx.busy()) lastBusy = t;
            if (voice.talk && !voice.spent) {
                if (rx.receiving() && voice.state != Voice.WAITING) voice.state(Voice.WAITING);
                if (voice.state == Voice.WAITING && rx.receiving() && t - voice.since < 8000) return;
                if (!audio.cableConnected()) { voice.problem = "Plug in the radio cable."; voice.spent = true; voice.state(Voice.IDLE); return; }
                begin(Voice.TALK_MS + set.lead());
                boolean low = audio.limited;
                voice.problem = audio.talk(voice, set.lead(), set.txLevel() / 100f, set.autoVolume(), () -> {
                    txStart = SystemClock.elapsedRealtime();
                    txLength = Voice.TALK_MS;
                    buzz(0, 40);
                });
                volumeNotice(low);
                if (!voice.problem.isEmpty()) voice.spent = true; // no endless new attempts while the button is held
                over();
                source = -1;
                return;
            }
            if (voice.state == Voice.WAITING) voice.state(Voice.IDLE);
            if (sounder.send) { chirp(); return; }
            if (voice.record) {
                if (rx.receiving()) return;
                audio.monitor.stop();
                String bad = audio.record(voice);
                voice.record = false;
                voice.recordProblem = bad;
                if (bad.isEmpty()) set.voiceName("Recorded message");
                voice.state(Voice.IDLE);
                rx.reset();
                source = -1;
                app.changed(App.SETTINGS);
                return;
            }
            repeat(t);
        }

        /** The sweeps of the channel test. */
        private void chirp() {
            if (rx.receiving()) return;
            if (!audio.cableConnected()) { sounder.send = false; sounder.problem = "Plug in the radio cable."; return; }
            float[] x = sounder.signal(set.lead());
            begin(x.length / 16 + 100);
            sounder.sending = true;
            boolean low = audio.limited, ok = audio.play(x, 16000, set.txLevel() / 100f, set.autoVolume(), sounder);
            volumeNotice(low);
            sounder.problem = !ok ? OUTPUT : sounder.send ? "Sent." : "Stopped.";
            sounder.sending = sounder.send = false;
            over();
        }

        private void repeat(long t) {
            long now = System.currentTimeMillis();
            boolean once = voice.sendNow;
            if (!once && (!set.voiceRepeat() || now < repeatAt(now))) { waitingSince = 0; return; }
            float[] clip = voice.clip();
            if (clip == null) { set.voiceRepeat(false); voice.sendNow = false; return; }
            if (once && !audio.cableConnected()) { voice.sendNow = false; voice.recordProblem = "Plug in the radio cable."; voice.state(Voice.IDLE); return; }
            if (!audio.cableConnected()) { voice.waiting = "Waiting for the radio cable"; return; }
            if (waitingSince == 0) waitingSince = t;
            // Same manners as for data: wait for a pause, but not forever, because an open squelch never pauses.
            if (rx.receiving() || !once && t - waitingSince < 30000 && (t - lastBusy < 1500 || mesh.queued() > 0)) { voice.waiting = "Waiting for a clear channel"; return; }
            voice.waiting = "";
            waitingSince = 0;
            set.voiceLast(now);
            float[] tone = Voice.tone(set.lead()), x = new float[tone.length + clip.length];
            System.arraycopy(tone, 0, x, 0, tone.length);
            System.arraycopy(clip, 0, x, tone.length, clip.length);
            begin(x.length / 8 + 100);
            voice.once = once;
            voice.state(Voice.REPEATING);
            boolean low = audio.limited, ok = audio.play(x, set.txLevel() / 100f, set.autoVolume(), voice);
            volumeNotice(low);
            if (once) voice.sendNow = false;
            over();
            if (!ok) trouble(OUTPUT + " Check the cable."); else if (problem.startsWith(OUTPUT)) trouble("");
        }

        private void begin(int ms) {
            voice.listen = false;
            played = -1;
            audio.monitor.guard = true;
            if (audio.monitor.stop()) SystemClock.sleep(150);
            txStart = SystemClock.elapsedRealtime();
            txLength = ms;
            state = SENDING;
            app.changed(App.STATE);
        }

        private void over() {
            state = LISTENING;
            stateUntil = 0;
            rx.reset();
            mesh.hold(System.currentTimeMillis() + set.turnaround() + 2000); // whoever answers goes first
            voice.state(Voice.IDLE);
        }

        /** The message on this phone's speaker, in step with the blocks that come from the input. */
        private void listen() {
            float[] clip = voice.clip();
            if (played < 0) { audio.monitor.retry(); audio.monitor.guard = false; played = 0; }
            if (!voice.listen || clip == null || played >= clip.length + 8000) { // one more second for what is still in the buffers
                voice.listen = false;
                played = -1;
                audio.monitor.guard = true;
                audio.monitor.retry();
                return;
            }
            short[] b = new short[320];
            for (int i = 0; i < b.length && played + i < clip.length; i++) b[i] = (short) (clip[played + i] * 32767);
            played += b.length;
            audio.monitor.block(b, b.length, 8000, Monitor.ALL, set.speakerGain() / 100f, true, false, 1);
        }

        private void muted() {
            trouble("Android has muted the microphone. Open Iris to resume.");
            long t = SystemClock.elapsedRealtime();
            if (muteReported == 0 || t - muteReported > 1800000) {
                muteReported = t;
                Notify.problem(RadioService.this, "Iris cannot hear the radio", "Android has muted the microphone, or another app is recording. Tap to open Iris.");
            }
            if (t - reopened > 20000) { reopened = t; source = -1; } // open it again, that helps when another app has let go of it
        }
    }

    private void trouble(String s) {
        if (s.equals(problem)) return;
        problem = s;
        if (s.isEmpty()) Notify.cancel(this, Notify.ID_PROBLEM);
        app.changed(App.STATE);
    }

    /** Beacons and housekeeping, driven by the audio clock about 25 times per second. */
    private void timers(long t) {
        if (set.beacon() && t >= nextBeacon) {
            int period = Math.max(20, set.beaconSec()) * 1000;
            nextBeacon = t + period + (long) ((rnd.nextDouble() - 0.5) * 0.2 * period); // random part keeps stations from colliding forever
            Position p = gps.position();
            boolean still = p != null && lastBeaconPos != null && Geo.distance(p.lat, p.lon, lastBeaconPos.lat, lastBeaconPos.lon) < 40;
            if (p == null) nextBeacon = t + 5000; // no fix yet, look again soon
            else if (!(set.smart() && still && t - lastBeacon < 4L * period - 1000)) sendBeacon(false);
        }
        if (set.waypointSec() > 0) {
            if (nextWaypoints == 0) nextWaypoints = t + 20000;
            else if (t >= nextWaypoints) {
                nextWaypoints = t + (long) (set.waypointSec() * 1000L * (0.9 + 0.2 * rnd.nextDouble()));
                if (!app.book.myWaypoints().isEmpty()) sendWaypoints();
            }
        }
        if (t - lastHousekeeping > 15000) {
            lastHousekeeping = t;
            mesh.ackPosition = set.ackPosition() ? gps.position() : null;
            if (app.book.expire(System.currentTimeMillis(), set.dropHours() * 3600000L)) app.changed(App.CONTACTS);
            app.book.save();
            osmand.refresh();
            Notify.post(this, Notify.ID_SERVICE, Notify.service(this, summary()));
        }
    }

    private String summary() {
        if (!problem.isEmpty()) return problem;
        if (set.voiceRepeat()) return "Repeating the voice message every " + VoiceScreen.minutes(set.voiceMinutes());
        List<Book.Contact> l = app.book.contacts();
        if (l.isEmpty()) return "Nobody heard yet";
        return l.size() + (l.size() == 1 ? " contact" : " contacts") + ", last " + l.get(0).call + " " + Fmt.ago(System.currentTimeMillis() - l.get(0).heard);
    }

    private void flash(int s, int ms) { if (state != SENDING) { state = s; stateUntil = SystemClock.elapsedRealtime() + ms; } app.changed(App.STATE); }

    @SuppressWarnings("deprecation")
    private void buzz(long... pattern) {
        if (!set.vibrate()) return;
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(pattern, -1)); else v.vibrate(pattern, -1);
        } catch (RuntimeException e) { Log.e("vibrate", e); }
    }

    // ------------------------------------------------------------------------------------------- from the receiver

    @Override public void onSync() { flash(RECEIVING, 700); }
    @Override public void onHeaderLost() { mesh.onHeaderLost(System.currentTimeMillis()); app.changed(App.STATE); }
    @Override public void onFrame(Header h, byte[] payload, Receiver.Info i) {
        if (h.src.equals(set.call()) && h.link.equals(set.call())) return;
        long now = System.currentTimeMillis();
        if (payload != null) flash(DECODED, 1500);
        if (!h.src.equals(set.call())) app.book.heard(h.src, h.link, h.hops - h.hopsLeft, i, now);
        mesh.onFrame(h, payload, i, now);
        app.changed(App.CONTACTS | App.STATE);
    }

    // ------------------------------------------------------------------------------------------- from the mesh

    @Override public void onText(Header h, String text, Receiver.Info i, long now) {
        Book.Message m = new Book.Message();
        m.time = m.stateTime = now; m.from = h.src; m.to = h.dst; m.text = text; m.seq = h.seq; m.state = Book.RECEIVED;
        m.snr = i.snrDb; m.via = h.link.equals(h.src) ? "" : h.link;
        app.book.add(m);
        if (!uiVisible) Notify.message(this, h.dst.equals(set.call()) ? h.src + " to you" : h.src, text);
        if (h.dst.equals(set.call())) buzz(0, 400, 150, 400); else buzz(0, 400);
        app.changed(App.MESSAGES);
    }

    @Override public void onPosition(Header h, Position p, String status, Receiver.Info i, long now) {
        Book.Contact c = app.book.contact(h.src);
        if (c == null) return;
        boolean first = c.pos == null, news = !status.isEmpty() && !status.equals(c.status);
        app.book.position(c, p, status, h.type == Header.POSITION, now);
        if (news && !uiVisible) Notify.message(this, h.src + " (beacon)", status);
        if (first || news) buzz(0, 250); else if (set.beaconAlerts()) buzz(0, 120);
        osmand.refresh();
        app.changed(App.CONTACTS);
    }

    @Override public void onWaypoints(Header h, List<Waypoint> w, Receiver.Info i, long now) {
        Book.Contact c = app.book.contact(h.src);
        if (c == null) return;
        app.book.waypoints(c, w, now);
        if (set.beaconAlerts()) buzz(0, 120);
        osmand.refresh();
        app.changed(App.CONTACTS);
    }

    @Override public void onAck(int seq, String by, int snr, Position p, Receiver.Info i, long now) {
        if (app.book.state(seq, Book.DELIVERED, -1, snr, "", now) == null) note = by + " answered and heard you at " + snr + " dB";
        Book.Contact c = app.book.contact(by);
        if (p != null && c != null) { app.book.position(c, p, "", false, now); osmand.refresh(); }
        buzz(0, 80, 80, 80, 80, 80);
        app.changed(App.MESSAGES | App.CONTACTS);
    }

    @Override public void onRelayed(int seq, String by) { app.book.state(seq, Book.RELAYED, -1, Float.NaN, by, System.currentTimeMillis()); app.changed(App.MESSAGES); }

    @Override public void onRetry(int seq, int left) {
        Book.Message m = app.book.state(seq, left < 0 ? Book.FAILED : Book.QUEUED, left, Float.NaN, "", System.currentTimeMillis());
        if (m == null && left < 0) note = "No answer to the link check";
        app.changed(App.MESSAGES);
    }

    @Override public void onSent(Header h) {
        if (h.src.equals(set.call()) && h.type == Header.TEXT) app.book.state(h.seq, Book.SENT, -1, Float.NaN, "", System.currentTimeMillis());
        app.changed(App.MESSAGES);
    }

    /** Short text for a pop-up, returned once. */
    public String takeNote() { String s = note; note = ""; return s; }

    public Mode mode() { return set.mode(); }
}
