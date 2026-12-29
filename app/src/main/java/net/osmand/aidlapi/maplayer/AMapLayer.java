package net.osmand.aidlapi.maplayer;

import android.os.Bundle;
import java.util.ArrayList;
import net.osmand.aidlapi.AidlParams;
import net.osmand.aidlapi.maplayer.point.AMapPoint;

public class AMapLayer extends AidlParams {
    private final String id, name;
    private final ArrayList<AMapPoint> points;
    public AMapLayer(String id, String name, ArrayList<AMapPoint> points) { this.id = id; this.name = name; this.points = points; }
    @Override protected void writeToBundle(Bundle b) {
        b.putString("id", id); b.putString("name", name); b.putFloat("zOrder", 5.5f); b.putParcelableArrayList("points", points); b.putBoolean("imagePoints", false);
        b.putInt("circlePointMinZoom", 0); b.putInt("circlePointMaxZoom", 6); b.putInt("smallPointMinZoom", 7);
        b.putInt("smallPointMaxZoom", 13); b.putInt("bigPointMinZoom", 14); b.putInt("bigPointMaxZoom", 22);
    }
}
