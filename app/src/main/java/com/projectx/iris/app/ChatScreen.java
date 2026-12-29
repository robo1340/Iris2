package com.projectx.iris.app;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.projectx.iris.core.proto.Header;
import com.projectx.iris.core.proto.Mesh;
import com.projectx.iris.core.proto.Text;
import com.projectx.iris.core.store.Book;

import java.util.ArrayList;
import java.util.List;

final class ChatScreen implements Screen {
    private static final int SHOWN = 150;
    private final Ui ui;
    private final Settings set = App.get.settings;
    private final LinearLayout root, list;
    private final EndScroll scroll;
    private Book.Message newest;
    private final EditText input;
    private final TextView to, ack, info, send, fresh;

    ChatScreen(Ui ui) {
        this.ui = ui;
        root = ui.col();
        scroll = new EndScroll(ui.a);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        list = ui.col();
        list.setGravity(Gravity.BOTTOM);
        list.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12));
        scroll.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout f = new FrameLayout(ui.a);
        f.addView(scroll, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // Someone who is reading further up is not torn away from it.
        fresh = ui.button("New message", Ui.PRIMARY, () -> scroll.toEnd());
        fresh.setVisibility(View.GONE);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        p.bottomMargin = ui.dp(12);
        f.addView(fresh, p);
        scroll.moved = () -> { if (scroll.atEnd()) fresh.setVisibility(View.GONE); };
        root.addView(f, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout box = ui.col();
        box.setBackgroundColor(Ui.surface);
        box.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(10));
        LinearLayout r = ui.row();
        to = chip(); to.setOnClickListener(v -> pickDestination());
        ack = chip(); ack.setOnClickListener(v -> { set.ack(!set.ack()); header(); });
        info = ui.text("", 13, Ui.muted);
        info.setGravity(Gravity.RIGHT);
        r.addView(to, Ui.wrap());
        r.addView(ack, ui.left(Ui.wrap(), 8));
        r.addView(info, Ui.grow());
        box.addView(r, Ui.fill());
        LinearLayout q = ui.row();
        q.setGravity(Gravity.BOTTOM);
        input = ui.field("", "Message", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT, 600);
        input.setMaxLines(5);
        Ui.onChange(input, this::count);
        q.addView(input, Ui.grow());
        send = ui.button("Send", Ui.PRIMARY, this::send);
        q.addView(send, ui.left(Ui.wrap(), 8));
        box.addView(q, ui.top(Ui.fill(), 8));
        root.addView(box, Ui.fill());
        header();
        count();
        fill();
    }

    private TextView chip() {
        TextView t = ui.text("", 14, Ui.text);
        t.setPadding(ui.dp(12), ui.dp(9), ui.dp(12), ui.dp(9));
        return t;
    }

    private void header() {
        boolean all = set.to().isEmpty();
        to.setText("To: " + (all ? "Everyone" : set.to()) + "  \u25be");
        to.setBackground(ui.press(Ui.raised, 18));
        ack.setVisibility(all ? View.GONE : View.VISIBLE); // nobody in particular can confirm a message to everyone
        ack.setText(set.ack() ? "\u2713 Confirm receipt" : "No confirmation");
        ack.setTextColor(set.ack() ? Ui.accent : Ui.muted);
        ack.setBackground(ui.press(Ui.raised, 18));
    }

    private void count() {
        String s = input.getText().toString().trim();
        int n = Text.pack(s).length;
        boolean tooLong = n > Mesh.MAX_PAYLOAD;
        send.setAlpha(s.isEmpty() || tooLong ? 0.45f : 1);
        info.setTextColor(tooLong ? Ui.tx : Ui.muted);
        info.setText(s.isEmpty() ? "" : tooLong ? "Too long by " + (n - Mesh.MAX_PAYLOAD) + " bytes" : n + " bytes, " + Fmt.seconds(set.lead() + set.mode().airMs(n)) + " on air");
    }

    private void send() {
        String s = input.getText().toString().trim();
        if (s.isEmpty() || Text.pack(s).length > Mesh.MAX_PAYLOAD) return;
        RadioService r = RadioService.get();
        if (r == null) { ui.a.startRadio(); ui.toast("Starting the radio. Press Send again in a moment."); return; }
        if (!r.sendText(s, set.to(), set.ack())) { ui.toast("Too many messages are waiting to be sent."); return; }
        input.setText("");
        ui.hideKeyboard(root);
    }

    /** Opens the tab with this station as destination. */
    void writeTo(String call) { set.to(call); header(); ui.keyboard(input); }

    private void pickDestination() {
        final List<String> calls = new ArrayList<String>();
        List<String> names = new ArrayList<String>(), subs = new ArrayList<String>();
        calls.add(""); names.add("Everyone"); subs.add("All stations in range");
        for (Book.Contact c : App.get.book.contacts()) { calls.add(c.call); names.add(c.call); subs.add("Heard " + Fmt.ago(System.currentTimeMillis() - c.heard)); }
        if (!calls.contains(set.to())) { calls.add(set.to()); names.add(set.to()); subs.add("Not heard yet"); }
        calls.add(null); names.add("Another callsign\u2026"); subs.add("Type it in");
        ui.choose("Send to", names.toArray(new String[0]), subs.toArray(new String[0]), calls.indexOf(set.to()), i -> {
            if (calls.get(i) != null) { set.to(calls.get(i)); header(); return; }
            ui.prompt("Send to", "Up to six letters and digits.", "", "Callsign", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, 6,
                v -> Header.cleanCall(v).isEmpty() ? "Enter a callsign" : null, v -> { set.to(Header.cleanCall(v)); header(); });
        });
    }

    private void fill() {
        list.removeAllViews();
        List<Book.Message> l = App.get.book.messages();
        if (l.isEmpty()) {
            newest = null;
            LinearLayout e = ui.col();
            e.setGravity(Gravity.CENTER_HORIZONTAL);
            e.setPadding(ui.dp(24), ui.dp(24), ui.dp(24), ui.dp(60));
            TextView h = ui.bold("No messages yet", 18); h.setGravity(Gravity.CENTER);
            TextView t = ui.text("Everyone on your frequency who runs Iris sees what you send here. Pick a station above to have it confirm that your message arrived.", 15, Ui.muted);
            t.setGravity(Gravity.CENTER);
            e.addView(h, Ui.fill()); e.addView(t, ui.top(Ui.fill(), 8));
            list.addView(e, Ui.fill());
            return;
        }
        String last = "";
        long lastTime = 0;
        for (int i = Math.max(0, l.size() - SHOWN); i < l.size(); i++) {
            Book.Message m = l.get(i);
            boolean cont = m.from.equals(last) && m.time - lastTime < 180000;
            list.addView(bubble(m, cont), ui.top(Ui.fill(), cont ? 3 : 12));
            last = m.from; lastTime = m.time;
        }
        Book.Message m = l.get(l.size() - 1), old = newest;
        newest = m;
        if (m == old || old != null && m.time < old.time) return; // only a new state, or the last one was deleted
        if (old == null || m.mine() || scroll.atEnd()) scroll.toEnd(); else fresh.setVisibility(View.VISIBLE);
    }

    private View bubble(final Book.Message m, boolean cont) {
        boolean mine = m.mine(), toMe = !mine && m.to.equals(set.call());
        LinearLayout r = ui.row();
        r.setGravity(mine ? Gravity.RIGHT : Gravity.LEFT);
        LinearLayout b = ui.col();
        GradientDrawable g = ui.shape(mine ? Ui.raised : Ui.surface, 14);
        if (toMe) g.setStroke(ui.dp(2), Ui.accent);
        b.setBackground(g);
        b.setPadding(ui.dp(13), ui.dp(9), ui.dp(13), ui.dp(9));
        if (!mine && !cont || !m.to.isEmpty()) {
            TextView h = ui.bold(mine ? "To " + m.to : toMe ? m.from + " to you" : m.to.isEmpty() ? m.from : m.from + " to " + m.to, 13);
            h.setTextColor(mine ? Ui.muted : Palette.color(m.from));
            b.addView(h, Ui.wrap());
        }
        TextView t = ui.text(m.text, 16, Ui.text);
        t.setMaxWidth(ui.dp(280));
        b.addView(t, ui.top(Ui.wrap(), 2));
        TextView f = ui.text(footer(m), 12.5f, m.state == Book.FAILED ? Ui.tx : m.state == Book.DELIVERED ? Ui.ok : Ui.muted);
        f.setMaxWidth(ui.dp(280));
        b.addView(f, ui.top(Ui.wrap(), 4));
        b.setOnClickListener(v -> details(m));
        r.addView(b, Ui.wrap());
        return r;
    }

    private static String footer(Book.Message m) {
        String s = Fmt.clock(m.time);
        switch (m.state) {
            case Book.QUEUED: return s + ", " + (m.triesLeft >= 0 ? "no answer yet, sending again" : "waiting to send");
            case Book.SENT: return s + (m.ack ? ", sent, waiting for confirmation" : ", sent");
            case Book.RELAYED: return s + ", relayed by " + m.via;
            case Book.DELIVERED: return s + ", delivered";
            case Book.FAILED: return s + ", not confirmed";
            default: return s + (m.via.isEmpty() ? "" : ", via " + m.via);
        }
    }

    private void details(final Book.Message m) {
        final Ui.Sheet s = ui.new Sheet(m.mine() ? "Your message" : "From " + m.from);
        s.body.addView(ui.text(m.text, 16, Ui.text), Ui.fill());
        String d = footer(m);
        if (!m.mine()) d += "\nSignal " + Fmt.db(m.snr) + " (" + Fmt.signal(m.snr) + ")";
        else if (m.state == Book.DELIVERED) d += " " + Fmt.clock(m.stateTime) + "\nHeard at the other end with " + Fmt.db(m.snr) + " (" + Fmt.signal(m.snr) + ")";
        s.body.addView(ui.small(d), ui.top(Ui.fill(), 8));
        LinearLayout g = ui.group(s.body, null);
        ui.item(g, "Copy text", null, null, () -> {
            ((ClipboardManager) ui.a.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Iris message", m.text));
            s.dismiss(); ui.toast("Copied");
        });
        if (!m.mine()) ui.item(g, "Reply to " + m.from, null, null, () -> { s.dismiss(); writeTo(m.from); });
        if (m.mine() && m.state != Book.QUEUED) ui.item(g, "Send again", null, null, () -> {
            s.dismiss();
            RadioService r = RadioService.get();
            if (r == null || !r.sendText(m.text, m.to, m.ack)) ui.toast("The radio is off or too busy.");
        });
        if (m.mine() && (m.state == Book.QUEUED || m.ack && m.state != Book.DELIVERED && m.state != Book.FAILED))
            ui.item(g, "Stop trying", null, null, () -> { s.dismiss(); RadioService r = RadioService.get(); if (r != null) r.cancel(m.seq); });
        ui.item(g, "Delete from this phone", null, null, () -> { s.dismiss(); App.get.book.remove(m); fill(); });
        s.show();
    }

    @Override public View view() { return root; }
    @Override public void refresh(int what) { if ((what & App.MESSAGES) != 0) fill(); if ((what & App.SETTINGS) != 0) { header(); count(); } }
    @Override public void tick() {}
    @Override public boolean back() { return false; }
}
