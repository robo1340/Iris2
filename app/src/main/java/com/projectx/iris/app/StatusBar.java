package com.projectx.iris.app;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;

/**
 * The strip on top of every tab: what the radio is doing right now. The light keeps the colors of Iris 1 (red sending,
 * blue receiving, green decoded); the bar below is the input level, or the progress while sending.
 */
final class StatusBar extends View {
    private final Ui ui;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float level = -90, glow;
    private int state, queued;

    StatusBar(Ui ui) { super(ui.a); this.ui = ui; }

    void tick() {
        RadioService s = RadioService.get();
        int st = s == null ? RadioService.OFF : s.state();
        float l = s == null ? -90 : s.level();
        level = l > level ? l : level + (l - level) * 0.35f;
        queued = s == null ? 0 : s.queued();
        glow = st == RadioService.LISTENING || st == RadioService.OFF ? 0 : (float) (0.75 + 0.25 * Math.sin(System.nanoTime() / 1.3e8));
        if (st != state) { state = st; setContentDescription("Radio: " + label(s)); }
        invalidate();
    }

    private int color() {
        switch (state) {
            case RadioService.SENDING: return Ui.tx;
            case RadioService.RECEIVING: return Ui.rx;
            case RadioService.DECODED: return Ui.ok;
            case RadioService.FAILED: return Ui.accent;
            default: return Ui.muted;
        }
    }

    private String label(RadioService s) {
        switch (state) {
            case RadioService.SENDING: return "Transmitting";
            case RadioService.RECEIVING: return "Receiving";
            case RadioService.DECODED: return "Received";
            case RadioService.FAILED: return s == null ? "Problem" : s.problem();
            case RadioService.LISTENING: return App.get.voice.state == Voice.RECORDING ? "Recording, not listening" : queued > 0 ? "Waiting for a clear channel" : "Listening";
            default: return "Radio is off. Tap to start.";
        }
    }

    @Override protected void onMeasure(int w, int h) { setMeasuredDimension(getDefaultSize(0, w), ui.dp(56)); }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), m = ui.dp(16), cy = ui.dp(24);
        RadioService s = RadioService.get();
        int col = color();
        if (glow > 0) { p.setColor(col & 0xffffff | (int) (70 * glow) << 24); c.drawCircle(m + ui.dp(6), cy, ui.dp(13), p); }
        p.setColor(state == RadioService.LISTENING || state == RadioService.OFF ? Ui.line : col);
        c.drawCircle(m + ui.dp(6), cy, ui.dp(7), p);
        if (state == RadioService.LISTENING) { p.setColor(Ui.muted); c.drawCircle(m + ui.dp(6), cy, ui.dp(3), p); }
        String call = App.get.settings.call();
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextSize(ui.dp(16)); p.setColor(Ui.text);
        float cw = p.measureText(call);
        c.drawText(call, w - m - cw, cy + ui.dp(5.5f), p);
        p.setColor(state == RadioService.LISTENING || state == RadioService.OFF ? Ui.text : col);
        String t = label(s);
        float room = w - 2 * m - cw - ui.dp(34);
        int n = p.breakText(t, true, room, null);
        c.drawText(n < t.length() ? t.substring(0, Math.max(0, n - 1)) + "\u2026" : t, m + ui.dp(22), cy + ui.dp(5.5f), p);
        float y = ui.dp(47), x1 = w - m, h = ui.dp(4);
        p.setColor(Ui.line);
        c.drawRoundRect(m, y, x1, y + h, h / 2, h / 2, p);
        float f = state == RadioService.SENDING && s != null ? s.txProgress() : Math.max(0, Math.min(1, (level + 60) / 60));
        if (f > 0.01f) { p.setColor(state == RadioService.LISTENING ? Ui.muted : col); c.drawRoundRect(m, y, m + (x1 - m) * f, y + h, h / 2, h / 2, p); }
    }
}
