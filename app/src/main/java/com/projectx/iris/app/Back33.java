package com.projectx.iris.app;

import android.annotation.TargetApi;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

/** Back gesture of Android 13 and later. In a class of its own, because older versions do not know these types. */
@TargetApi(33)
final class Back33 {
    private final OnBackInvokedCallback cb;
    private final MainActivity a;
    private boolean on;
    Back33(MainActivity a) { this.a = a; cb = a::goBack; }

    /** Only intercept the gesture while there is something to go back to, so the system can animate leaving the app. */
    void enable(boolean v) {
        if (v == on) return;
        on = v;
        if (v) a.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
        else a.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(cb);
    }
}
