package com.projectx.iris.app;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** The look of the app and small builders, so that screens read like an outline. */
final class Ui {
    // Colors. TX red, RX blue and OK green are the ones Iris has always used for its status light.
    static int bg, surface, raised, line, text, muted, accent, onAccent;
    static int tx, rx, ok;
    static boolean dark;

    static void theme(Context c, int choice) {
        dark = choice == 2 || choice == 0 && (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (dark) {
            bg = 0xff101415; surface = 0xff1a2021; raised = 0xff262e2f; line = 0xff333d3e; text = 0xffe9eeec; muted = 0xff9aa8a6;
            accent = 0xfff0ab3c; onAccent = 0xff221600; tx = 0xffef5b5b; rx = 0xff5aa7f0; ok = 0xff4fc184;
        } else {
            bg = 0xffeef1ef; surface = 0xffffffff; raised = 0xffe4e9e6; line = 0xffcfd7d3; text = 0xff14201e; muted = 0xff566663;
            accent = 0xff9a5b00; onAccent = 0xffffffff; tx = 0xffc93030; rx = 0xff1f6fc0; ok = 0xff1f8450;
        }
    }

    final MainActivity a;
    final float d;

    Ui(MainActivity a) { this.a = a; d = a.getResources().getDisplayMetrics().density; }

    int dp(float v) { return Math.round(v * d); }

    LinearLayout col() { LinearLayout l = new LinearLayout(a); l.setOrientation(LinearLayout.VERTICAL); return l; }
    LinearLayout row() { LinearLayout l = new LinearLayout(a); l.setGravity(Gravity.CENTER_VERTICAL); return l; }

    static LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }
    static LinearLayout.LayoutParams fill() { return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); }
    static LinearLayout.LayoutParams wrap() { return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT); }
    static LinearLayout.LayoutParams grow() { return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1); }
    LinearLayout.LayoutParams top(LinearLayout.LayoutParams p, float dp) { p.topMargin = dp(dp); return p; }
    LinearLayout.LayoutParams left(LinearLayout.LayoutParams p, float dp) { p.leftMargin = dp(dp); return p; }

    TextView text(CharSequence s, float size, int color) {
        TextView t = new TextView(a);
        t.setText(s); t.setTextSize(TypedValue.COMPLEX_UNIT_SP, size); t.setTextColor(color);
        t.setIncludeFontPadding(false);
        t.setLineSpacing(0, 1.15f);
        return t;
    }
    TextView body(CharSequence s) { return text(s, 15, text); }
    TextView small(CharSequence s) { return text(s, 13, muted); }
    TextView bold(CharSequence s, float size) { TextView t = text(s, size, text); t.setTypeface(Typeface.DEFAULT_BOLD); return t; }

    GradientDrawable shape(int color, float radius) { GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(radius)); return g; }

    Drawable press(int color, float radius) {
        return new RippleDrawable(ColorStateList.valueOf(dark ? 0x33ffffff : 0x22000000), shape(color, radius), shape(0xffffffff, radius));
    }

    static final int PRIMARY = 0, PLAIN = 1, DANGER = 2, GHOST = 3;

    TextView button(String s, int style, final Runnable r) {
        TextView t = text(s, 15, style == PRIMARY ? onAccent : style == DANGER ? tx : style == GHOST ? accent : text);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), dp(8), dp(16), dp(8));
        t.setMinimumHeight(dp(46));
        t.setBackground(press(style == PRIMARY ? accent : style == GHOST ? 0 : raised, 10));
        t.setOnClickListener(v -> r.run());
        return t;
    }

    /** A titled group of rows. Returns the inner column. */
    LinearLayout group(LinearLayout parent, String title) {
        if (title != null) {
            TextView t = text(title, 14, muted);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams p = fill();
            p.setMargins(dp(6), dp(22), dp(6), dp(8));
            parent.addView(t, p);
        }
        LinearLayout c = col();
        c.setBackground(shape(surface, 14));
        c.setPadding(0, dp(4), 0, dp(4));
        LinearLayout.LayoutParams p = fill();
        if (title == null) p.topMargin = dp(10);
        parent.addView(c, p);
        return c;
    }

    /** One line of a group: label, optional explanation, optional value or control on the right. */
    LinearLayout item(LinearLayout group, String label, String sub, View right, final Runnable r) {
        LinearLayout l = row();
        l.setPadding(dp(16), dp(11), dp(16), dp(11));
        l.setMinimumHeight(dp(52));
        LinearLayout c = col();
        c.addView(body(label), fill());
        if (sub != null && !sub.isEmpty()) c.addView(small(sub), top(fill(), 3));
        l.addView(c, grow());
        if (right != null) l.addView(right, left(wrap(), 12));
        if (r != null) { l.setBackground(press(0, 10)); l.setOnClickListener(v -> r.run()); }
        group.addView(l, fill());
        return l;
    }

    LinearLayout value(LinearLayout group, String label, String sub, String value, Runnable r) {
        TextView v = text(value, 15, r == null ? text : accent);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setGravity(Gravity.RIGHT);
        v.setMaxWidth(dp(170));
        return item(group, label, sub, v, r);
    }

    interface OnBool { void set(boolean v); }
    interface OnInt { void set(int v); }
    interface OnText { void set(String v); }

    LinearLayout toggle(LinearLayout group, String label, String sub, boolean on, final OnBool r) {
        final Toggle s = new Toggle(a, on);
        LinearLayout l = item(group, label, sub, s, () -> { s.set(!s.on); r.set(s.on); });
        l.setContentDescription(label + (on ? ", on" : ", off"));
        return l;
    }

    // ------------------------------------------------------------------------------------------------ sheets

    /** A panel that slides over the lower part of the screen. */
    final class Sheet {
        final FrameLayout scrim = new FrameLayout(a);
        final LinearLayout body = col();
        final ScrollView scroll = new ScrollView(a);
        /** Runs once when the sheet goes away, for whatever reason. */
        Runnable closed;

        Sheet(String title) {
            scrim.setBackgroundColor(0x99000000);
            scrim.setOnClickListener(v -> dismiss());
            LinearLayout box = col();
            GradientDrawable g = shape(surface, 0);
            float r = dp(20);
            g.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
            box.setBackground(g);
            box.setClickable(true); // touches must not fall through to the scrim
            box.setPadding(dp(20), dp(20), dp(20), dp(16));
            if (title != null) box.addView(bold(title, 19), fill());
            scroll.addView(body, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            p.topMargin = dp(title == null ? 0 : 12);
            box.addView(scroll, p);
            FrameLayout.LayoutParams f = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
            f.topMargin = dp(48);
            scrim.addView(box, f);
        }
        Sheet show() { a.showSheet(this); return this; }
        void dismiss() { a.hideSheet(this); }
        void buttons(TextView... b) {
            LinearLayout r = row();
            for (int i = 0; i < b.length; i++) { LinearLayout.LayoutParams p = grow(); if (i > 0) p.leftMargin = dp(10); r.addView(b[i], p); }
            body.addView(r, top(fill(), 16));
        }
    }

    void choose(String title, String[] options, String[] subs, int selected, final OnInt r) {
        final Sheet s = new Sheet(title);
        for (int i = 0; i < options.length; i++) {
            final int k = i;
            Icon c = i == selected ? new Icon(a, "check", accent, 22) : null;
            LinearLayout l = item(s.body, options[i], subs == null ? null : subs[i], c, () -> { s.dismiss(); r.set(k); });
            l.setPadding(dp(4), dp(11), dp(4), dp(11));
        }
        s.show();
    }

    /** A line with a check box. state[0] holds the answer. */
    LinearLayout checkbox(String label, final boolean[] state) {
        final LinearLayout l = row();
        final FrameLayout box = new FrameLayout(a);
        final Icon tick = new Icon(a, "check", onAccent, 18);
        box.addView(tick, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        final Runnable draw = () -> {
            GradientDrawable g = shape(state[0] ? accent : 0, 6);
            g.setStroke(dp(2), state[0] ? accent : muted);
            box.setBackground(g);
            tick.setVisibility(state[0] ? View.VISIBLE : View.INVISIBLE);
            l.setContentDescription(label + (state[0] ? ", checked" : ", not checked"));
        };
        draw.run();
        l.addView(box, lp(dp(24), dp(24)));
        l.addView(body(label), left(grow(), 12));
        l.setMinimumHeight(dp(48));
        l.setBackground(press(0, 10));
        l.setOnClickListener(v -> { state[0] = !state[0]; draw.run(); });
        return l;
    }

    void confirm(String title, String message, String action, final Runnable r) {
        final Sheet s = new Sheet(title);
        s.body.addView(text(message, 15, muted), fill());
        s.buttons(button("Cancel", PLAIN, s::dismiss), button(action, PRIMARY, () -> { s.dismiss(); r.run(); }));
        s.show();
    }

    EditText field(String value, String hint, int inputType, int max) {
        EditText e = new EditText(a);
        e.setText(value); e.setHint(hint);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        e.setTextColor(text); e.setHintTextColor(muted);
        e.setInputType(inputType);
        if (max > 0) e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        GradientDrawable g = shape(bg, 10);
        g.setStroke(dp(1), line);
        e.setBackground(g);
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        e.setSelection(e.getText().length());
        return e;
    }

    /** Checks a value: returns null when fine, otherwise what is wrong. */
    interface Check { String problem(String v); }

    void prompt(String title, String help, String value, String hint, int inputType, int max, final Check check, final OnText r) {
        final Sheet s = new Sheet(title);
        if (help != null) s.body.addView(text(help, 14, muted), fill());
        final EditText e = field(value, hint, inputType, max);
        s.body.addView(e, top(fill(), 12));
        final TextView err = text("", 14, tx);
        s.body.addView(err, top(fill(), 6));
        s.buttons(button("Cancel", PLAIN, s::dismiss), button("Save", PRIMARY, () -> {
            String v = e.getText().toString().trim(), p = check == null ? null : check.problem(v);
            if (p != null) { err.setText(p); return; }
            s.dismiss(); r.set(v);
        }));
        s.show();
        keyboard(e);
    }

    void keyboard(final EditText e) {
        e.requestFocus();
        e.postDelayed(() -> ((InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(e, 0), 150);
    }

    void hideKeyboard(View v) { ((InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(v.getWindowToken(), 0); }

    void toast(String s) { Toast.makeText(a, s, Toast.LENGTH_LONG).show(); }

    static void oneLine(TextView t) { t.setSingleLine(true); t.setEllipsize(TextUtils.TruncateAt.END); }

    /** TextWatcher without the parts nobody needs. */
    static void onChange(EditText e, final Runnable r) {
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { r.run(); }
        });
    }
}
