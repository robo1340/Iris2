package com.projectx.iris.app;

import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.projectx.iris.core.phy.ChirpTest;

import java.util.Locale;

/** The channel test: which tones do two radios let through, and is the signal of Iris at the right place? */
final class ChirpPage {
    private final Ui ui;
    private final Sounder s = App.get.sounder;
    private final TextView send, sendState, listen, listenState, words, share;
    private final Plot plot;
    private int shown = -1;

    ChirpPage(final Ui ui, LinearLayout list) {
        this.ui = ui;
        TextView t = ui.text("For experts. One phone sends a slow sweep from 150 to 5000 Hz, the other one shows how much of every tone arrives. "
            + "It occupies the channel for 11 seconds each time. No setting of Iris is changed.", 14, Ui.muted);
        t.setPadding(ui.dp(6), 0, ui.dp(6), 0);
        list.addView(t, ui.top(Ui.fill(), 6));

        LinearLayout g = ui.group(list, "This phone sends");
        final int[] db = {0, -6, -12, -20, -30, -40};
        final TextView level = ui.bold(name(s.level), 15);
        level.setTextColor(Ui.accent);
        ui.item(g, "Strength", "Strong tones are clipped by many radios, which flattens the curve. Too weak ones may not hold the VOX.", level, () -> {
            String[] n = new String[db.length];
            int sel = 0;
            for (int i = 0; i < db.length; i++) { n[i] = name(db[i]); if (db[i] == s.level) sel = i; }
            ui.choose("Strength of the sweep", n, new String[]{"As strong as the peaks of a data packet. High tones will look weaker than they are.", null, "Good to begin with", null, "Shows the true response when stronger ones are clipped", "Only if the VOX holds"}, sel, i -> { s.level = db[i]; level.setText(name(db[i])); });
        });
        LinearLayout c = box(g);
        send = ui.button("Send a chirp", Ui.PLAIN, () -> {
            if (RadioService.get() == null) { ui.toast("Start the radio first."); return; }
            s.problem = "";
            s.send = !s.send;
            tick();
        });
        c.addView(send, Ui.fill());
        sendState = ui.small("");
        c.addView(sendState, ui.top(Ui.fill(), 8));

        g = ui.group(list, "This phone listens");
        c = box(g);
        listen = ui.button("Listen for chirps", Ui.PLAIN, () -> {
            if (RadioService.get() == null) { ui.toast("Start the radio first."); return; }
            s.listen(!s.listening);
            tick();
        });
        c.addView(listen, Ui.fill());
        listenState = ui.small("");
        c.addView(listenState, ui.top(Ui.fill(), 8));
        plot = new Plot();
        c.addView(plot, ui.top(Ui.fill(), 10));
        c.addView(ui.small("Green: the received tone. Grey: noise. Shaded: the band Iris uses. The distance between green and grey is what counts."), ui.top(Ui.fill(), 4));
        words = ui.body("");
        c.addView(words, ui.top(Ui.fill(), 12));
        share = ui.button("Share the numbers", Ui.PLAIN, this::share);
        c.addView(share, ui.top(Ui.fill(), 12));
        t = ui.small("Keep both phones still. Where the signal is weak, the result tells most about range, because noise and fading are real there. Several chirps are averaged.");
        t.setPadding(ui.dp(6), 0, ui.dp(6), 0);
        list.addView(t, ui.top(Ui.fill(), 14));
        tick();
    }

    private LinearLayout box(LinearLayout g) {
        LinearLayout c = ui.col();
        c.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(14));
        g.addView(c, Ui.fill());
        return c;
    }

    private static String name(int db) { return db == 0 ? "Full" : db + " dB"; }
    private static void text(TextView t, String s) { if (!s.contentEquals(t.getText())) t.setText(s); }

    void tick() {
        boolean on = RadioService.get() != null;
        text(send, s.send ? "Stop" : "Send a chirp");
        text(sendState, !on ? "The radio is off." : s.sending ? "Sending" : s.send ? "Waiting for the channel" : !s.problem.isEmpty() ? s.problem : "Start listening on the other phone first.");
        ChirpTest.Result r = s.result;
        text(listen, s.listening ? "Stop listening" : r == null ? "Listen for chirps" : "Start over");
        int n = r == null ? 0 : r.chirps / 2;
        String got = n == 0 ? "" : n == 1 ? "1 chirp received. " : n + " chirps received, averaged. ";
        text(listenState, got + (!on ? "The radio is off." : !s.listening ? n > 0 ? "" : "The phone's speaker stays off while listening." : s.loud > 0.003f ? "Something is coming in." : "Listening."));
        if (shown == s.version) return;
        shown = s.version;
        plot.show(r);
        text(words, r == null ? "" : words(r));
        share.setVisibility(r == null ? View.GONE : View.VISIBLE);
    }

    private static String words(ChirpTest.Result r) {
        int[] a = r.edges(3), b = r.edges(10);
        double d = r.distortion();
        int best = r.best();
        double gain = r.gain(best);
        String s = String.format(Locale.US, "Passes %d to %d Hz (3 dB down), %d to %d Hz (10 dB down).\n\n", a[0], a[1], b[0], b[1]);
        int low = ChirpTest.BAND_LOW, w = ChirpTest.BAND_WIDTH;
        s += gain < 1 ? String.format(Locale.US, "Iris is in a good place. No other one of the same width would gain more than %.1f dB.", Math.max(0.1, gain))
            : String.format(Locale.US, "%d to %d Hz would be %.1f dB better than the present %d to %d Hz.", best, best + w, gain, low, low + w);
        if (r.chirps < 6) s += "\n\nSend at least three chirps before you trust the comparison.";
        boolean clear = r.noiseDb((1000 - ChirpTest.FIRST) / ChirpTest.STEP) < -25; // otherwise it is noise and not overtones
        if (d > 10 && clear) s += String.format(Locale.US, "\n\nOvertones are at %.0f%%: the tone is clipped on the way, most often by the microphone input of the sending radio. This does not harm the messages of Iris, but it flattens the curve. To see the true response of the radio, start over with a weaker tone.", d);
        if (r.level() > -4) s += "\n\nThe received tone nearly overloads the input of this phone. Turn the volume of the radio down.";
        return s;
    }

    private void share() {
        ChirpTest.Result r = s.result;
        if (r == null) return;
        StringBuilder b = new StringBuilder();
        b.append("Iris ").append(BuildInfo.VERSION).append(" channel test, received on ").append(android.os.Build.MODEL).append(", ").append(r.chirps / 2).append(" chirps\n");
        b.append(words(r).replace("\n\n", "\n")).append('\n');
        b.append(String.format(Locale.US, "Received level %.1f dBFS, overtones %.1f%%\n\nHz,signal dB,noise dB\n", r.level(), r.distortion()));
        for (int i = 0; i < ChirpTest.POINTS; i++) b.append(String.format(Locale.US, "%d,%.1f,%.1f\n", ChirpTest.Result.hz(i), r.signalDb(i), r.noiseDb(i)));
        try { ui.a.startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, b.toString()), "Share the numbers")); }
        catch (RuntimeException e) { ui.toast("This phone has no app for sharing text."); }
    }

    private final class Plot extends View {
        private static final int TOP = 10, BOTTOM = -60, HZ = 5000;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float[] sig, noise;
        private int[] edge;

        Plot() { super(ui.a); setContentDescription("Received level over frequency"); }

        void show(ChirpTest.Result r) {
            if (r == null) { sig = null; invalidate(); return; }
            float[] a = new float[ChirpTest.POINTS], b = new float[ChirpTest.POINTS];
            for (int i = 0; i < a.length; i++) { a[i] = (float) r.signalDb(i); b[i] = (float) r.noiseDb(i); }
            noise = b; edge = r.edges(3); sig = a;
            invalidate();
        }

        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(getDefaultSize(0, w), ui.dp(220)); }

        private float x(float hz) { return ui.dp(30) + (getWidth() - ui.dp(34)) * hz / HZ; }
        private float y(float db) { float t = ui.dp(8), b = getHeight() - ui.dp(22); return t + (b - t) * (TOP - Math.max(BOTTOM, Math.min(TOP, db))) / (TOP - BOTTOM); }

        private void curve(Canvas c, float[] v, int color) {
            Path q = new Path();
            for (int i = 0; i < v.length; i++) { float a = x(ChirpTest.Result.hz(i)), b = y(v[i]); if (i == 0) q.moveTo(a, b); else q.lineTo(a, b); }
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(ui.dp(2)); p.setColor(color);
            c.drawPath(q, p);
            p.setStyle(Paint.Style.FILL);
        }

        @Override protected void onDraw(Canvas c) {
            float line = ui.dp(0.7f), bottom = y(BOTTOM);
            p.setColor(Ui.accent & 0xffffff | 0x26000000);
            c.drawRect(x(ChirpTest.BAND_LOW), y(TOP), x(ChirpTest.BAND_LOW + ChirpTest.BAND_WIDTH), bottom, p);
            p.setTextSize(ui.dp(11));
            for (int db = 0; db >= BOTTOM; db -= 20) {
                p.setColor(Ui.line); c.drawRect(x(0), y(db), x(HZ), y(db) + line, p);
                p.setColor(Ui.muted); c.drawText("" + db, 0, y(db) + ui.dp(4), p);
            }
            for (int f = 0; f <= HZ; f += 1000) {
                p.setColor(Ui.line); c.drawRect(x(f), y(TOP), x(f) + line, bottom, p);
                String s = f == 0 ? "dB" : f == HZ ? "Hz" : "" + f;
                p.setColor(Ui.muted); c.drawText(s, f == 0 ? 0 : x(f) - p.measureText(s) / (f == HZ ? 1 : 2), getHeight() - ui.dp(6), p);
            }
            if (sig == null) {
                p.setTextSize(ui.dp(14));
                String m = "No chirp received yet";
                c.drawText(m, (x(0) + x(HZ) - p.measureText(m)) / 2, y(-25), p);
                return;
            }
            p.setColor(Ui.accent); // the 3 dB points
            for (int e : edge) for (float a = y(TOP); a < bottom; a += ui.dp(8)) c.drawRect(x(e) - line, a, x(e) + line, Math.min(bottom, a + ui.dp(4)), p);
            curve(c, noise, Ui.muted);
            curve(c, sig, Ui.ok);
        }
    }
}
