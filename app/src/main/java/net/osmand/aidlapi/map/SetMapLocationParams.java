package net.osmand.aidlapi.map;

import android.os.Bundle;
import net.osmand.aidlapi.AidlParams;

public class SetMapLocationParams extends AidlParams {
    private final double lat, lon;
    private final int zoom;
    public SetMapLocationParams(double lat, double lon, int zoom) { this.lat = lat; this.lon = lon; this.zoom = zoom; }
    @Override protected void writeToBundle(Bundle b) {
        b.putDouble("latitude", lat); b.putDouble("longitude", lon); b.putInt("zoom", zoom); b.putFloat("rotation", 0); b.putBoolean("animated", false);
    }
}
