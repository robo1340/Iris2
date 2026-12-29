package net.osmand.aidlapi.maplayer;

import android.os.Bundle;
import net.osmand.aidlapi.AidlParams;

public class AddMapLayerParams extends AidlParams {
    private final AMapLayer layer;
    public AddMapLayerParams(AMapLayer layer) { this.layer = layer; }
    @Override protected void writeToBundle(Bundle b) { b.putParcelable("layer", layer); }
}
