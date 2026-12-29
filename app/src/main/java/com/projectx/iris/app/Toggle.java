package com.projectx.iris.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** On/off switch. */
final class Toggle extends View {
    boolean on;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    Toggle(Context c, boolean on) { super(c); this.on = on; d = c.getResources().getDisplayMetrics().density; }
    void set(boolean v) { on = v; invalidate(); }
    @Override protected void onMeasure(int w, int h) { setMeasuredDimension(Math.round(46 * d), Math.round(28 * d)); }
    @Override protected void onDraw(Canvas c) {
        p.setColor(on ? Ui.accent : Ui.line);
        c.drawRoundRect(0, 0, 46 * d, 28 * d, 14 * d, 14 * d, p);
        p.setColor(on ? Ui.onAccent : Ui.muted);
        c.drawCircle((on ? 32 : 14) * d, 14 * d, 10 * d, p);
    }
}
