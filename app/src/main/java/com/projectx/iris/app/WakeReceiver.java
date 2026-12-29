package com.projectx.iris.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

/** Alarm watchdog, notification buttons, and the moment after a reboot or an update. */
public final class WakeReceiver extends BroadcastReceiver {
    static final String CHECK = "com.projectx.iris.CHECK", STOP = "com.projectx.iris.STOP", BEACON = "com.projectx.iris.BEACON";
    private static final long EVERY = 10 * 60000;

    @Override public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        RadioService s = RadioService.get();
        if (STOP.equals(a)) { RadioService.stop(c); return; }
        if (BEACON.equals(a)) { if (s != null) s.sendBeacon(true); return; }
        if (!App.get.settings.running()) return;
        if (s != null) s.checkHealth();
        // Since Android 11 a service that is started from the background gets silence instead of sound, so do not even try.
        else if (android.os.Build.VERSION.SDK_INT >= 30 || !RadioService.start(c)) Notify.problem(c, "Iris is not running", "Android does not let Iris use the microphone until you open it. Tap to start listening again.");
        schedule(c);
    }

    private static PendingIntent intent(Context c) {
        return PendingIntent.getBroadcast(c, 0, new Intent(c, WakeReceiver.class).setAction(CHECK), Notify.immutable());
    }

    /** The alarm still fires in Doze, and it does not need the exact-alarm permission. */
    static void schedule(Context c) {
        AlarmManager m = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        long at = SystemClock.elapsedRealtime() + EVERY;
        if (android.os.Build.VERSION.SDK_INT >= 23) m.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, intent(c));
        else m.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, intent(c));
    }

    static void cancel(Context c) { ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).cancel(intent(c)); }
}
