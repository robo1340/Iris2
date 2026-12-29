package net.osmand.aidlapi.maplayer;

import android.os.Bundle;
import net.osmand.aidlapi.AidlParams;

public class RemoveMapLayerParams extends AidlParams {
    private final String id;
    public RemoveMapLayerParams(String id) { this.id = id; }
    @Override protected void writeToBundle(Bundle b) { b.putString("id", id); }
}
