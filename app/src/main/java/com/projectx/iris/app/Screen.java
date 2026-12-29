package com.projectx.iris.app;

import android.view.View;

/** One tab. */
interface Screen {
    View view();
    /** Data has changed; what is a combination of the App constants. */
    void refresh(int what);
    /** About ten times per second while the tab is visible. */
    void tick();
    /** Back key. Returns true when it was used. */
    boolean back();
}
