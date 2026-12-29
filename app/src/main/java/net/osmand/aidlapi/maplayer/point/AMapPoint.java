package net.osmand.aidlapi.maplayer.point;

import android.os.Bundle;
import java.util.ArrayList;
import java.util.HashMap;
import net.osmand.aidlapi.AidlParams;
import net.osmand.aidlapi.map.ALatLon;

public class AMapPoint extends AidlParams {
    private final String id, shortName, fullName, typeName, layerId;
    private final int color;
    private final ALatLon location;
    private final ArrayList<String> details;
    private final HashMap<String, String> params;

    public AMapPoint(String id, String shortName, String fullName, String typeName, String layerId, int color, ALatLon location, ArrayList<String> details, HashMap<String, String> params) {
        this.id = id; this.shortName = shortName; this.fullName = fullName; this.typeName = typeName; this.layerId = layerId;
        this.color = color; this.location = location; this.details = details; this.params = params;
    }

    @Override protected void writeToBundle(Bundle b) {
        b.putString("id", id); b.putString("shortName", shortName); b.putString("fullName", fullName); b.putString("typeName", typeName);
        b.putInt("color", color); b.putParcelable("location", location); b.putStringArrayList("details", details);
        b.putSerializable("params", params); b.putString("layerId", layerId);
    }
}
