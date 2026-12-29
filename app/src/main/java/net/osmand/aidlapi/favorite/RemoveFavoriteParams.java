package net.osmand.aidlapi.favorite;

import android.os.Bundle;
import net.osmand.aidlapi.AidlParams;

public class RemoveFavoriteParams extends AidlParams {
    private final AFavorite favorite;
    public RemoveFavoriteParams(AFavorite favorite) { this.favorite = favorite; }
    @Override protected void writeToBundle(Bundle b) { b.putParcelable("favorite", favorite); }
}
