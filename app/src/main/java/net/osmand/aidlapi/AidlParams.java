package net.osmand.aidlapi;

import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;

/**
 * Minimal re-implementation of the parts of OsmAnd's plug-in interface that Iris uses. Package, class and key names have
 * to be exactly these: OsmAnd recreates the objects by class name on its side. Every object travels as one Bundle.
 */
public abstract class AidlParams implements Parcelable {
    protected abstract void writeToBundle(Bundle b);
    @Override public final int describeContents() { return 0; }
    @Override public final void writeToParcel(Parcel out, int flags) {
        Bundle b = new Bundle();
        writeToBundle(b);
        out.writeBundle(b);
    }
}
