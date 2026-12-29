package com.projectx.iris.app;

import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.Uri;
import android.os.SystemClock;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Talking over the radio with the phone's own microphone, and a message that repeats by itself. */
final class VoiceScreen implements Screen {
    private final Ui ui;
    private final Settings set = App.get.settings;
    private final Voice v = App.get.voice;
    private final ScrollView root;
    private final LinearLayout repeat;
    private final TalkButton button;
    private final TextView hint, sub;
    private TextView next, about, record, listen, send;
    private boolean loading, repeating;

    VoiceScreen(Ui ui) {
        this.ui = ui;
        root = new ScrollView(ui.a);
        LinearLayout list = ui.col();
        list.setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(28));
        root.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout w = ui.group(list, null);
        w.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        TextView t = ui.bold("Use voice sparingly", 15);
        t.setTextColor(Ui.accent);
        w.addView(t, Ui.fill());
        w.addView(ui.small("Voice takes up far more of the channel than data. Ten seconds of talking use the air time of about six short texts, and nobody else can send meanwhile."), ui.top(Ui.fill(), 4));

        button = new TalkButton();
        LinearLayout.LayoutParams p = Ui.lp(ui.dp(196), ui.dp(196));
        p.gravity = Gravity.CENTER_HORIZONTAL;
        list.addView(button, ui.top(p, 22));
        hint = ui.bold("", 18);
        hint.setGravity(Gravity.CENTER);
        list.addView(hint, ui.top(Ui.fill(), 12));
        sub = ui.small("");
        sub.setGravity(Gravity.CENTER);
        sub.setMinHeight(ui.dp(34));
        LinearLayout.LayoutParams q = Ui.fill();
        q.setMargins(ui.dp(16), ui.dp(4), ui.dp(16), 0);
        list.addView(sub, q);

        repeat = ui.col();
        list.addView(repeat, Ui.fill());
        fill();
    }

    private void fill() {
        repeat.removeAllViews();
        repeating = set.voiceRepeat();
        final int ms = v.clipMs();
        LinearLayout g = ui.group(repeat, "Repeat a message");
        ui.toggle(g, "Repeat over and over", "Starts right away and goes on with the screen off", set.voiceRepeat(), on -> {
            if (on && v.clipMs() == 0) ui.toast("Record a message or choose a file first.");
            else if (on && RadioService.get() == null) { ui.toast("Start the radio first."); ui.a.startRadio(); }
            else { v.waiting = ""; set.voiceRepeat(on); }
            fill();
        });
        next = ui.bold("", 15);
        next.setTextColor(Ui.accent);
        ui.item(g, "Every " + minutes(set.voiceMinutes()), "Tap to change, at most once a minute", next, this::pickInterval);
        about = ui.small("");
        LinearLayout m = ui.col();
        m.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(12));
        m.addView(ui.body(ms == 0 ? "No message yet" : set.voiceName() + ", " + seconds(ms)), Ui.fill());
        m.addView(about, ui.top(Ui.fill(), 3));
        LinearLayout r = ui.row();
        record = ui.button("Record", Ui.PLAIN, this::record);
        r.addView(record, Ui.grow());
        r.addView(ui.button("Choose file", Ui.PLAIN, this::choose), ui.left(Ui.grow(), 10));
        m.addView(r, ui.top(Ui.fill(), 12));
        if (ms > 0) {
            send = ui.button("Send now", Ui.PRIMARY, () -> {
                if (RadioService.get() == null) { ui.toast("Start the radio first."); ui.a.startRadio(); return; }
                v.recordProblem = "";
                v.sendNow = !v.sendNow;
                tick();
            });
            m.addView(send, ui.top(Ui.fill(), 10));
            r = ui.row();
            listen = ui.button("Listen", Ui.PLAIN, () -> {
                if (RadioService.get() == null) ui.toast("Start the radio first.");
                else { v.listen = !v.listen; tick(); }
            });
            r.addView(listen, Ui.grow());
            r.addView(ui.button("Delete", Ui.PLAIN, () -> { set.voiceRepeat(false); v.listen = false; v.delete(); fill(); }), ui.left(Ui.grow(), 10));
            m.addView(r, ui.top(Ui.fill(), 10));
        } else listen = send = null;
        g.addView(m, Ui.fill());
        tick();
    }

    private void pickInterval() {
        final int[] c = {1, 2, 3, 5, 10, 15, 30, 60};
        String[] n = new String[c.length + 1];
        int sel = c.length;
        for (int i = 0; i < c.length; i++) { n[i] = "Every " + minutes(c[i]); if (c[i] == set.voiceMinutes()) sel = i; }
        n[c.length] = "Another time";
        ui.choose("Repeat the message", n, null, sel, i -> {
            if (i < c.length) { set.voiceMinutes(c[i]); fill(); return; }
            ui.prompt("Repeat the message", "Minutes from one transmission to the next, from 1 to 1440.", "" + set.voiceMinutes(), "Minutes", InputType.TYPE_CLASS_NUMBER, 4,
                s -> { int x = number(s); return x < Voice.MIN_MINUTES ? "At least 1 minute, to keep the channel free" : x > 1440 ? "At most 1440 minutes, which is a day" : null; },
                s -> { set.voiceMinutes(number(s)); fill(); });
        });
    }

    private static int number(String s) { try { return Integer.parseInt(s); } catch (NumberFormatException e) { return 0; } }
    static String minutes(int m) { return m == 1 ? "minute" : m == 60 ? "hour" : m + " minutes"; }
    private static String seconds(int ms) { return Math.max(1, Math.round(ms / 1000f)) + " s"; }
    private static String clock(long s) { return s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60; }

    private void record() {
        if (v.record) { v.record = false; return; }
        if (RadioService.get() == null) { ui.toast("Start the radio first."); ui.a.startRadio(); return; }
        v.recordProblem = "";
        v.record = true;
    }

    private void choose() {
        try { ui.a.startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("audio/*").addCategory(Intent.CATEGORY_OPENABLE), MainActivity.PICK_AUDIO); }
        catch (RuntimeException e) { ui.toast("This phone has no app for choosing files."); }
    }

    /** A file was chosen. */
    void picked(final Uri u) {
        loading = true;
        v.recordProblem = "";
        tick();
        final App app = App.get;
        final String name = OpenName.of(ui.a, u);
        new Thread("audio file") {
            @Override public void run() {
                String bad;
                boolean cut = false;
                try {
                    float[] x = AudioFile.read(app, u, Voice.CLIP_MS);
                    cut = x.length >= Voice.CLIP_MS * 8;
                    bad = v.save(x, x.length);
                } catch (java.io.IOException e) { Log.e("audio file", e); bad = "This file cannot be played."; }
                if (bad.isEmpty()) set.voiceName(name);
                final String say = !bad.isEmpty() ? bad : cut ? "Only the first 20 seconds are used." : "";
                app.main.post(() -> { loading = false; if (!say.isEmpty()) ui.toast(say); app.changed(App.SETTINGS); });
            }
        }.start();
    }

    @Override public View view() { return root; }
    @Override public void refresh(int what) { if ((what & App.SETTINGS) != 0 || repeating != set.voiceRepeat()) fill(); else tick(); }
    @Override public boolean back() { return false; }

    @Override public void tick() {
        RadioService r = RadioService.get();
        int s = r == null ? Voice.IDLE : v.state;
        long sec = (SystemClock.elapsedRealtime() - v.since) / 1000;
        boolean talking = s == Voice.TALKING;
        if (s == Voice.IDLE && !v.talk && sec >= 8) v.problem = v.recordProblem = ""; // old news
        String h = talking ? "Talk now" : v.talk && !v.spent && r != null ? "Wait" : v.spent ? "Time is up. Let go." : "Hold to talk";
        text(hint, h);
        hint.setTextColor(talking ? Ui.tx : Ui.text);
        String b = talking ? clock(sec) + " of 1:00" : s == Voice.OPENING ? "The tone opens the channel" : v.talk && s == Voice.WAITING ? "A packet is coming in" : !v.problem.isEmpty() ? v.problem
            : r == null ? "The radio is off." : "Speak when the button turns red.";
        text(sub, b);
        sub.setTextColor(!talking && !v.problem.isEmpty() ? Ui.tx : Ui.muted);
        button.update(talking, Math.min(1f, (SystemClock.elapsedRealtime() - v.since) / (float) Voice.TALK_MS), v.level);
        long in = r == null || !set.voiceRepeat() ? -1 : r.repeatIn();
        text(next, !set.voiceRepeat() ? "Off" : s == Voice.REPEATING ? "Sending" : r == null ? "" : in > 0 ? "In " + clock(in) : "Now");
        boolean rec = s == Voice.RECORDING;
        text(record, rec ? "Stop, " + sec + " s" : v.record ? "Starting" : "Record");
        record.setTextColor(rec ? Ui.tx : Ui.text);
        if (send != null) text(send, !v.sendNow ? "Send now" : s == Voice.REPEATING && v.once ? "Stop sending" : "Waiting for the channel");
        if (listen != null) text(listen, v.listen ? "Stop" : "Listen");
        String l = r == null ? "" : r.speakerProblem();
        text(about, loading ? "Reading the file" : rec ? "Speak into the phone. Iris cannot receive while recording." : !v.recordProblem.isEmpty() ? v.recordProblem : v.listen && !l.isEmpty() ? l
            : set.voiceRepeat() && !v.waiting.isEmpty() ? v.waiting : "Up to 20 seconds. Longer files are cut. On amateur radio, say your callsign.");
    }

    private static void text(TextView t, String s) { if (t != null && !s.contentEquals(t.getText())) t.setText(s); }

    /** The big button: green while waiting, red once the voice goes out. Works while it is held; with a screen reader, one tap starts and the next one stops. */
    private final class TalkButton extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private boolean on;
        private float part, loud;

        TalkButton() { super(ui.a); setClickable(true); setContentDescription("Talk"); }

        void update(boolean talking, float progress, float level) {
            float l = Math.max(level, loud * 0.8f);
            if (talking == on && !on && loud < 0.01f) return;
            on = talking; part = progress; loud = on ? l : 0;
            invalidate();
        }

        private void press(boolean down) {
            if (down && RadioService.get() == null) { ui.a.startRadio(); ui.toast("Starting the radio. Try again in a moment."); return; }
            v.press(down);
            invalidate();
            tick();
        }

        @SuppressWarnings("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    float x = e.getX() - getWidth() / 2f, y = e.getY() - getHeight() / 2f;
                    if (Math.hypot(x, y) > getWidth() / 2f) return false;
                    getParent().requestDisallowInterceptTouchEvent(true); // the page must not scroll away under the finger
                    press(true);
                    return true;
                case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL:
                    press(false);
                    return true;
                default: return true;
            }
        }

        @Override public boolean performClick() { super.performClick(); press(!v.talk); return true; }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), m = w / 2, line = ui.dp(6), r = m - ui.dp(14);
            p.setStyle(Paint.Style.FILL);
            if (on) { p.setColor(Ui.tx & 0xffffff | 0x40000000); c.drawCircle(m, m, r + ui.dp(12) * Math.min(1, loud * 1.6f), p); }
            p.setColor(on ? 0xffc62828 : v.talk ? 0xff1b5e2a : 0xff2e8540); // darker while the tone plays
            c.drawCircle(m, m, r, p);
            if (on) {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(line); p.setStrokeCap(Paint.Cap.ROUND); p.setColor(0xffffffff);
                float q = m - r + line;
                box.set(q, q, w - q, w - q);
                c.drawArc(box, -90, 360 * (1 - part), false, p);
                p.setStyle(Paint.Style.FILL);
            }
            Icon.draw(c, "mic", m, m, ui.dp(76), 0xffffffff, p);
        }
    }
}
