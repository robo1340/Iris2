package net.osmand.aidlapi.map;

import android.os.Bundle;
import net.osmand.aidlapi.AidlParams;

public class ALatLon extends AidlParams {
    private final double lat, lon;
    public ALatLon(double lat, double lon) { this.lat = lat; this.lon = lon; }
    @Override protected void writeToBundle(Bundle b) { b.putDouble("latitude", lat); b.putDouble("longitude", lon); }
}
