package com.projectx.iris.app;

final class Log {
    private Log() {}
    static void i(String s) { android.util.Log.i("Iris", s); }
    static void e(String s, Throwable t) { android.util.Log.e("Iris", s, t); }
}
