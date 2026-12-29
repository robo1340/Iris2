package com.projectx.iris.app;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

/** The name of a file that another app has handed over. */
final class OpenName {
    private OpenName() {}

    static String of(Context c, Uri u) {
        String s = null;
        try (Cursor q = c.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (q != null && q.moveToFirst()) s = q.getString(0);
        } catch (RuntimeException e) { Log.e("file name", e); }
        if (s == null || s.trim().isEmpty()) return "Audio file";
        return s.length() > 40 ? s.substring(0, 39) + "\u2026" : s;
    }
}
