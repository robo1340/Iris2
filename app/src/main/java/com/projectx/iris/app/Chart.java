package com.projectx.iris.app;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import com.projectx.iris.core.proto.Stats;

import java.util.List;

/** Signal of the last 60 frames: a dot at its SNR for every decoded frame, a red mark on the baseline for a lost one. */
final class Chart extends View {
    private final Ui ui;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    Chart(Ui ui) { super(ui.a); this.ui = ui; setContentDescription("Signal of the last frames"); }
    @Override protected void onMeasure(int w, int h) { setMeasuredDimension(getDefaultSize(0, w), ui.dp(150)); }
    @Override protected void onDraw(Canvas c) {
        float l = ui.dp(34), r = getWidth() - ui.dp(8), t = ui.dp(10), b = getHeight() - ui.dp(16);
        p.setTextSize(ui.dp(11));
        for (int db = 0; db <= 30; db += 10) {
            float y = b - (b - t) * (db + 5) / 40f;
            p.setColor(Ui.line); c.drawRect(l, y, r, y + ui.dp(0.7f), p);
            p.setColor(Ui.muted); c.drawText(db + (db == 30 ? " dB" : ""), 0, y + ui.dp(4), p);
        }
        List<Stats.Sample> s = App.get.stats.history();
        if (s.isEmpty()) { p.setTextSize(ui.dp(14)); String m = "Nothing received yet"; c.drawText(m, (l + r - p.measureText(m)) / 2, (t + b) / 2, p); return; }
        for (int i = 0; i < s.size(); i++) {
            Stats.Sample q = s.get(i);
            float x = r - ui.dp(5) - (s.size() - 1 - i) * (r - l - ui.dp(10)) / 59f;
            if (q.ok) { p.setColor(Ui.ok); c.drawCircle(x, b - (b - t) * (Math.max(-5, Math.min(35, q.snrDb)) + 5) / 40f, ui.dp(3.2f), p); }
            else { p.setColor(Ui.tx); c.drawRect(x - ui.dp(1.5f), b - ui.dp(9), x + ui.dp(1.5f), b, p); }
        }
    }
}
