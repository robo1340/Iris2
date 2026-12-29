package net.osmand.aidlapi.maplayer;

import android.os.Bundle;
import net.osmand.aidlapi.AidlParams;

public class UpdateMapLayerParams extends AidlParams {
    private final AMapLayer layer;
    public UpdateMapLayerParams(AMapLayer layer) { this.layer = layer; }
    @Override protected void writeToBundle(Bundle b) { b.putParcelable("layer", layer); }
}
