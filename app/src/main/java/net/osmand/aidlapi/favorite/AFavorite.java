package net.osmand.aidlapi.favorite;

import android.os.Bundle;
import net.osmand.aidlapi.AidlParams;

public class AFavorite extends AidlParams {
    private final double lat, lon;
    private final String name, description, category, color;
    public AFavorite(double lat, double lon, String name, String description, String category, String color) {
        this.lat = lat; this.lon = lon; this.name = name; this.description = description; this.category = category; this.color = color;
    }
    @Override protected void writeToBundle(Bundle b) {
        b.putDouble("lat", lat); b.putDouble("lon", lon); b.putString("name", name); b.putString("description", description);
        b.putString("address", ""); b.putString("category", category); b.putString("color", color); b.putBoolean("visible", true);
    }
}
