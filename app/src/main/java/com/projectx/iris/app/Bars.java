package com.projectx.iris.app;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** Four signal bars. */
final class Bars extends View {
    private final Ui ui;
    private final float snr;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    Bars(Ui ui, float snr) { super(ui.a); this.ui = ui; this.snr = snr; setContentDescription("Signal " + Fmt.signal(snr)); }
    @Override protected void onMeasure(int w, int h) { setMeasuredDimension(ui.dp(25), ui.dp(16)); }
    @Override protected void onDraw(Canvas c) {
        int n = snr != snr ? 0 : snr >= 15 ? 4 : snr >= 7 ? 3 : snr >= 2 ? 2 : 1;
        for (int i = 0; i < 4; i++) {
            p.setColor(i < n ? n == 1 ? Ui.tx : Ui.ok : Ui.line);
            float x = i * ui.dp(6.5f), h = ui.dp(4 + i * 4);
            c.drawRoundRect(x, ui.dp(16) - h, x + ui.dp(4.5f), ui.dp(16), ui.dp(1), ui.dp(1), p);
        }
    }
}
