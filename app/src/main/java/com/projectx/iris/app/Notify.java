package com.projectx.iris.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import com.projectx.iris.R;

/**
 * Notifications. None of them makes a sound: with a cable plugged in, every sound of the phone goes to the radio, keys
 * its VOX and ends up on the air.
 */
final class Notify {
    private Notify() {}
    static final String SERVICE = "service", MESSAGES = "messages", PROBLEMS = "problems";
    static final int ID_SERVICE = 1, ID_MESSAGE = 2, ID_PROBLEM = 3, ID_VOLUME = 4;

    static void channels(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager m = manager(c);
        NotificationChannel s = new NotificationChannel(SERVICE, "Radio service", NotificationManager.IMPORTANCE_LOW);
        s.setDescription("Shown while Iris listens in the background");
        s.setShowBadge(false);
        m.createNotificationChannel(s);
        NotificationChannel t = new NotificationChannel(MESSAGES, "Messages", NotificationManager.IMPORTANCE_HIGH);
        t.setSound(null, null);
        t.enableVibration(false); // Iris vibrates by itself, with a different pattern for every kind of event
        m.createNotificationChannel(t);
        NotificationChannel p = new NotificationChannel(PROBLEMS, "Problems", NotificationManager.IMPORTANCE_HIGH);
        p.setSound(null, null);
        m.createNotificationChannel(p);
    }

    static NotificationManager manager(Context c) { return (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE); }

    static int immutable() { return PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0); }

    static PendingIntent open(Context c, String tab) {
        Intent i = new Intent(c, MainActivity.class).setAction("open." + tab).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(c, 0, i, immutable());
    }

    @SuppressWarnings("deprecation")
    static Notification.Builder builder(Context c, String channel) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, channel) : new Notification.Builder(c);
        if (Build.VERSION.SDK_INT < 26) b.setPriority(channel.equals(SERVICE) ? Notification.PRIORITY_LOW : Notification.PRIORITY_HIGH);
        return b.setSmallIcon(R.drawable.ic_stat).setColor(0xffc77700);
    }

    @SuppressWarnings("deprecation")
    static Notification service(Context c, String text) {
        PendingIntent stop = PendingIntent.getBroadcast(c, 1, new Intent(c, WakeReceiver.class).setAction(WakeReceiver.STOP), immutable());
        PendingIntent beacon = PendingIntent.getBroadcast(c, 2, new Intent(c, WakeReceiver.class).setAction(WakeReceiver.BEACON), immutable());
        Notification.Builder b = builder(c, SERVICE).setContentTitle("Iris is listening").setContentText(text)
            .setContentIntent(open(c, "last")).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE).setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(0, "Send beacon", beacon).addAction(0, "Stop", stop);
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }

    static void message(Context c, String from, String text) {
        post(c, ID_MESSAGE, builder(c, MESSAGES).setContentTitle(from).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text))
            .setContentIntent(open(c, "chat")).setAutoCancel(true).setCategory(Notification.CATEGORY_MESSAGE).build());
    }

    static void problem(Context c, String title, String text) {
        post(c, ID_PROBLEM, builder(c, PROBLEMS).setContentTitle(title).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text))
            .setContentIntent(open(c, "last")).setAutoCancel(true).build());
    }

    static void volume(Context c) {
        String s = "Transmissions are weaker until you allow the full volume. Tap to open Iris, then tap OK on Android's warning.";
        post(c, ID_VOLUME, builder(c, PROBLEMS).setContentTitle("Android has limited the volume").setContentText(s).setStyle(new Notification.BigTextStyle().bigText(s))
            .setContentIntent(open(c, "last")).setAutoCancel(true).build());
    }

    static void post(Context c, int id, Notification n) {
        try { manager(c).notify(id, n); } catch (RuntimeException e) { Log.e("notification", e); }
    }

    static void cancel(Context c, int id) { manager(c).cancel(id); }
}
