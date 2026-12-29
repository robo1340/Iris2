package com.projectx.iris.app;

import android.Manifest;
import android.annotation.TargetApi;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.projectx.iris.core.proto.Header;

import java.util.ArrayList;
import java.util.List;

/** The only activity: status strip on top, one of five tabs, tab bar at the bottom. */
public final class MainActivity extends Activity implements App.Watcher {
    private static final String[] NAMES = {"Chat", "Beacons", "Map", "Voice", "Settings"}, ICONS = {"chat", "beacon", "map", "mic", "settings"};
    private Ui ui;
    private FrameLayout root, content;
    private StatusBar status;
    private final TextView[] names = new TextView[5];
    private final Icon[] icons = new Icon[5];
    private final View[] marks = new View[5];
    private Screen[] screens;
    ChatScreen chat;
    BeaconScreen beacons;
    MapScreen map;
    private VoiceScreen voice;
    private SettingsScreen settings;
    static final int PICK_AUDIO = 2;
    private final List<Ui.Sheet> sheets = new ArrayList<Ui.Sheet>();
    private int tab;
    private static int lastTab;
    private static boolean asked; // since the app was started
    private boolean visible, unread;
    private int messages;
    private Object back33;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.theme(this, App.get.settings.theme());
        ui = new Ui(this);
        root = new FrameLayout(this);
        root.setBackgroundColor(Ui.bg);
        LinearLayout col = ui.col();
        status = new StatusBar(ui);
        status.setBackgroundColor(Ui.surface);
        status.setOnClickListener(v -> { if (RadioService.get() == null) startRadio(); else { settings.stats(); tab(4); } });
        col.addView(status, Ui.fill());
        content = new FrameLayout(this);
        col.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        col.addView(tabs(), Ui.fill());
        root.addView(col, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        chat = new ChatScreen(ui); beacons = new BeaconScreen(ui); map = new MapScreen(ui); voice = new VoiceScreen(ui); settings = new SettingsScreen(ui);
        screens = new Screen[]{chat, beacons, map, voice, settings};
        for (Screen s : screens) content.addView(s.view(), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        window();
        if (Build.VERSION.SDK_INT >= 33) back33 = new Back33(this);
        messages = App.get.book.messages().size();
        tab(lastTab);
        handle(getIntent());
        if (!App.get.settings.welcomed()) welcome();
        else if (App.get.settings.askChannel() && (!asked || b == null && RadioService.get() == null)) askChannel(null);
    }

    private View tabs() {
        LinearLayout r = ui.row();
        r.setBackgroundColor(Ui.surface);
        for (int i = 0; i < 5; i++) {
            final int k = i;
            LinearLayout t = ui.col();
            t.setGravity(Gravity.CENTER_HORIZONTAL);
            t.setPadding(0, ui.dp(8), 0, ui.dp(8));
            FrameLayout f = new FrameLayout(this);
            icons[i] = new Icon(this, ICONS[i], Ui.muted, 26);
            f.addView(icons[i], new FrameLayout.LayoutParams(ui.dp(40), ui.dp(28), Gravity.CENTER));
            marks[i] = new View(this);
            marks[i].setBackground(ui.shape(Ui.accent, 5));
            marks[i].setVisibility(View.GONE);
            f.addView(marks[i], new FrameLayout.LayoutParams(ui.dp(10), ui.dp(10), Gravity.RIGHT | Gravity.TOP));
            t.addView(f, Ui.lp(ui.dp(44), ui.dp(28)));
            names[i] = ui.text(NAMES[i], 12, Ui.muted);
            t.addView(names[i], ui.top(Ui.wrap(), 3));
            t.setBackground(ui.press(0, 0));
            t.setContentDescription(NAMES[i]);
            t.setOnClickListener(v -> { if (tab == k) screens[k].back(); tab(k); });
            r.addView(t, Ui.grow());
        }
        return r;
    }

    void tab(int k) {
        if (tab == 3 && k != 3) App.get.voice.letGo();
        if (tab == 4 && k != 4) App.get.sounder.send = App.get.sounder.listening = false;
        tab = lastTab = k;
        for (int i = 0; i < 5; i++) {
            screens[i].view().setVisibility(i == k ? View.VISIBLE : View.GONE);
            icons[i].color(i == k ? Ui.accent : Ui.muted);
            names[i].setTextColor(i == k ? Ui.accent : Ui.muted);
        }
        if (k == 0) { unread = false; marks[0].setVisibility(View.GONE); Notify.cancel(this, Notify.ID_MESSAGE); }
        screens[k].refresh(~0);
        if (k != 0) ui.hideKeyboard(root);
        backState();
    }

    // ------------------------------------------------------------------------------------------- window

    @SuppressWarnings("deprecation")
    private void window() {
        if (Build.VERSION.SDK_INT >= 30) edge();
        else {
            getWindow().setStatusBarColor(Build.VERSION.SDK_INT >= 23 || Ui.dark ? Ui.surface : 0xff000000);
            getWindow().setNavigationBarColor(Build.VERSION.SDK_INT >= 27 || Ui.dark ? Ui.surface : 0xff000000);
            int f = 0;
            if (!Ui.dark && Build.VERSION.SDK_INT >= 23) f |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (!Ui.dark && Build.VERSION.SDK_INT >= 27) f |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            root.setSystemUiVisibility(f);
        }
    }

    /** Android 15 draws every app behind the system bars, so do the same from Android 11 on and keep clear of them. */
    @TargetApi(30)
    @SuppressWarnings("deprecation")
    private void edge() {
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(0);
        getWindow().setNavigationBarColor(0);
        root.setBackgroundColor(Ui.surface);
        content.setBackgroundColor(Ui.bg);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });
        WindowInsetsController c = root.getWindowInsetsController();
        if (c == null) c = getWindow().getInsetsController();
        int m = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        if (c != null) c.setSystemBarsAppearance(Ui.dark ? 0 : m, m);
    }

    void showSheet(Ui.Sheet s) {
        sheets.add(s);
        root.addView(s.scrim, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        backState();
    }

    void hideSheet(Ui.Sheet s) {
        if (!sheets.remove(s)) return;
        ui.hideKeyboard(root);
        root.removeView(s.scrim);
        backState();
        if (s.closed != null) s.closed.run();
    }

    private void backState() { if (Build.VERSION.SDK_INT >= 33 && back33 != null) ((Back33) back33).enable(!sheets.isEmpty() || tab != 0); }

    /** One step back; returns false when the app should be left. */
    boolean goBack() {
        if (!sheets.isEmpty()) { hideSheet(sheets.get(sheets.size() - 1)); return true; }
        if (screens[tab].back()) return true;
        if (tab != 0) { tab(0); return true; }
        return false;
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() { if (!goBack()) super.onBackPressed(); }

    // ------------------------------------------------------------------------------------------- life cycle

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            status.tick();
            screens[tab].tick();
            RadioService r = RadioService.get();
            String n = r == null ? "" : r.takeNote();
            if (!n.isEmpty()) ui.toast(n);
            App.get.main.postDelayed(this, 100);
        }
    };

    @Override protected void onResume() {
        super.onResume();
        visible = true;
        App.get.watch(this);
        if (App.get.settings.running() && RadioService.get() == null) RadioService.start(this);
        RadioService r = RadioService.get();
        if (r != null) r.uiVisible(true);
        App.get.main.post(ticker);
        settings.resumed();
        onChange(App.MESSAGES | App.CONTACTS | App.STATE);
    }

    @Override protected void onPause() {
        super.onPause();
        visible = false;
        App.get.unwatch(this);
        App.get.main.removeCallbacks(ticker);
        RadioService r = RadioService.get();
        if (r != null) r.uiVisible(false);
        App.get.voice.letGo();
        map.pause();
        final App a = App.get;
        new Thread(a.book::save).start();
    }

    @Override protected void onActivityResult(int code, int result, Intent i) {
        if (code == PICK_AUDIO && result == RESULT_OK && i != null && i.getData() != null) voice.picked(i.getData());
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); handle(i); }

    private void handle(Intent i) { if (i != null && "open.chat".equals(i.getAction())) tab(0); }

    @Override public void onChange(int what) {
        if ((what & App.STATE) != 0) { RadioService r = RadioService.get(); if (r != null && visible) r.uiVisible(true); }
        int n = App.get.book.messages().size();
        if (n > messages && tab != 0) { unread = true; marks[0].setVisibility(View.VISIBLE); }
        messages = n;
        screens[tab].refresh(what);
    }

    // ------------------------------------------------------------------------------------------- permissions, first start

    void startRadio() {
        if (!Locator.granted(this, Manifest.permission.RECORD_AUDIO)) { App.get.settings.running(true); askPermissions(); return; }
        if (!RadioService.start(this)) ui.toast("Android did not start the radio service. Try again.");
    }

    void askPermissions() {
        if (Build.VERSION.SDK_INT < 23) return;
        List<String> l = new ArrayList<String>();
        if (!Locator.granted(this, Manifest.permission.RECORD_AUDIO)) l.add(Manifest.permission.RECORD_AUDIO);
        if (!Locator.allowed(this)) { l.add(Manifest.permission.ACCESS_FINE_LOCATION); l.add(Manifest.permission.ACCESS_COARSE_LOCATION); }
        if (Build.VERSION.SDK_INT >= 33 && !Locator.granted(this, "android.permission.POST_NOTIFICATIONS")) l.add("android.permission.POST_NOTIFICATIONS");
        if (!l.isEmpty()) requestPermissions(l.toArray(new String[0]), 1);
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] res) {
        boolean denied = false;
        for (int i = 0; i < p.length && i < res.length; i++)
            if (res[i] != 0 && Build.VERSION.SDK_INT >= 23 && !shouldShowRequestPermissionRationale(p[i])) denied = true;
        RadioService r = RadioService.get();
        if (r != null) r.permissionsChanged();
        else if (App.get.settings.running()) RadioService.start(this);
        if (denied) ui.toast("Android will not ask again. Allow it in the phone's settings under Apps, Iris, Permissions.");
        App.get.changed(App.SETTINGS | App.STATE);
    }

    void askBattery() {
        if (Build.VERSION.SDK_INT < 23) return;
        try { startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))); }
        catch (RuntimeException e) {
            try { startActivity(new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); } catch (RuntimeException f) { ui.toast("Look for Iris in the phone's battery settings."); }
        }
    }

    /** Data only: silent. Data and voice: the phone's speaker plays what the radio receives. Closing it changes nothing. */
    private void askChannel(final Runnable then) {
        asked = true;
        final boolean[] remember = {false};
        final Ui.Sheet s = ui.new Sheet("What is this channel used for?");
        s.body.addView(ui.bold("Data only", 16), Ui.fill());
        s.body.addView(ui.text("Only Iris uses the channel. The phone stays silent.", 15, Ui.muted), ui.top(Ui.fill(), 4));
        s.body.addView(ui.bold("Data and voice", 16), ui.top(Ui.fill(), 14));
        s.body.addView(ui.text("People also talk on it. You hear everything the radio receives through the phone's speaker. If it is too quiet, turn the volume up once without the cable.", 15, Ui.muted), ui.top(Ui.fill(), 4));
        s.body.addView(ui.checkbox("Remember my choice", remember), ui.top(Ui.fill(), 14));
        s.buttons(ui.button("Data only", Ui.PLAIN, () -> channel(s, Monitor.OFF, remember[0])), ui.button("Data and voice", Ui.PLAIN, () -> channel(s, Monitor.ALL, remember[0])));
        s.closed = then;
        s.show();
    }

    private void channel(Ui.Sheet s, int speaker, boolean remember) {
        App.get.settings.speaker(speaker);
        if (remember) App.get.settings.askChannel(false);
        s.dismiss();
        App.get.changed(App.SETTINGS);
    }

    private void welcome() {
        final Ui.Sheet s = ui.new Sheet("Welcome to Iris");
        s.scrim.setOnClickListener(null);
        s.body.addView(ui.text("Texts and positions over any voice radio, no network needed. Three steps:", 15, Ui.muted), Ui.fill());
        s.body.addView(ui.bold("1. Choose a callsign", 16), ui.top(Ui.fill(), 18));
        final EditText call = ui.field(App.get.settings.call(), "Callsign", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, 6);
        s.body.addView(call, ui.top(Ui.fill(), 8));
        s.body.addView(ui.small("Different for every station, up to 6 letters and digits."), ui.top(Ui.fill(), 6));
        s.body.addView(ui.bold("2. Set up the radio", 16), ui.top(Ui.fill(), 18));
        s.body.addView(ui.text("Same frequency on all radios. VOX on, at a sensitive setting. Squelch low, but not open. Plug the cable into the phone and turn the radio's volume to the middle.", 15, Ui.muted), ui.top(Ui.fill(), 6));
        s.body.addView(ui.bold("3. Allow microphone, location and background use", 16), ui.top(Ui.fill(), 18));
        s.body.addView(ui.text("Android asks for these next. The microphone is how Iris hears the radio.", 15, Ui.muted), ui.top(Ui.fill(), 6));
        s.buttons(ui.button("Start", Ui.PRIMARY, () -> {
            String c = Header.cleanCall(call.getText().toString());
            if (!c.isEmpty()) App.get.settings.call(c);
            App.get.settings.welcomed(true);
            App.get.settings.running(true);
            s.dismiss();
            App.get.changed(App.SETTINGS);
            askChannel(() -> {
                if (Build.VERSION.SDK_INT >= 23) askPermissions();
                if (Locator.granted(this, Manifest.permission.RECORD_AUDIO)) startRadio();
            });
        }));
        s.show();
    }
}
