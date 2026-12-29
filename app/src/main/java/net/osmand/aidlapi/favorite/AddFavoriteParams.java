package net.osmand.aidlapi.favorite;

import android.os.Bundle;
import net.osmand.aidlapi.AidlParams;

public class AddFavoriteParams extends AidlParams {
    private final AFavorite favorite;
    public AddFavoriteParams(AFavorite favorite) { this.favorite = favorite; }
    @Override protected void writeToBundle(Bundle b) { b.putParcelable("favorite", favorite); }
}
