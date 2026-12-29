package com.projectx.iris.app;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;

import com.projectx.iris.core.proto.Position;

import java.util.List;

/** Keeps the best recent fix from whatever the phone offers. Does not need Google Play services. */
final class Locator implements LocationListener {
    private final Context c;
    private final LocationManager m;
    private volatile Location best;
    private int interval;

    Locator(Context c) { this.c = c; m = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE); }

    static boolean allowed(Context c) {
        return granted(c, Manifest.permission.ACCESS_FINE_LOCATION) || granted(c, Manifest.permission.ACCESS_COARSE_LOCATION);
    }

    static boolean granted(Context c, String p) { return c.checkPermission(p, android.os.Process.myPid(), android.os.Process.myUid()) == PackageManager.PERMISSION_GRANTED; }

    /** @param sec wanted interval, 0 = switch the receiver off */
    void rate(int sec) {
        if (sec == interval) return;
        interval = sec;
        try {
            m.removeUpdates(this);
            if (sec == 0 || !allowed(c)) { interval = 0; return; }
            List<String> all = m.getAllProviders();
            for (String p : new String[]{LocationManager.GPS_PROVIDER, "fused", LocationManager.NETWORK_PROVIDER}) {
                if (!all.contains(p)) continue;
                try {
                    Location l = m.getLastKnownLocation(p);
                    if (l != null) onLocationChanged(l);
                    m.requestLocationUpdates(p, sec * 1000L, 0, this, Looper.getMainLooper());
                } catch (RuntimeException e) { Log.e("location provider " + p, e); }
            }
        } catch (RuntimeException e) { interval = 0; Log.e("location", e); }
    }

    /** Location services are switched on in the system settings. */
    boolean enabled() {
        try { return m.isProviderEnabled(LocationManager.GPS_PROVIDER) || m.isProviderEnabled(LocationManager.NETWORK_PROVIDER); }
        catch (RuntimeException e) { return false; }
    }

    Location last() { return best; }

    static long ageMs(Location l) { return Math.max(0, (SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos()) / 1000000); }

    @Override public void onLocationChanged(Location l) {
        Location b = best;
        // a worse fix only replaces a better one once that has become old
        if (b == null || l.getAccuracy() <= b.getAccuracy() * 1.5f || ageMs(b) > 30000 + 2000L * interval) best = l;
    }
    // Old Android versions call these; without them the app would crash there.
    @Override public void onStatusChanged(String p, int s, Bundle b) {}
    @Override public void onProviderEnabled(String p) {}
    @Override public void onProviderDisabled(String p) {}

    Position position() {
        Location l = best;
        if (l == null) return null;
        Position p = new Position(l.getLatitude(), l.getLongitude());
        if (l.hasAltitude()) p.altitude = (float) l.getAltitude();
        if (l.hasSpeed()) p.speed = l.getSpeed();
        if (l.hasBearing() && l.getSpeed() > 0.7f) p.heading = l.getBearing();
        if (l.hasAccuracy()) p.accuracy = l.getAccuracy();
        p.ageMin = (int) (ageMs(l) / 60000);
        return p;
    }
}
