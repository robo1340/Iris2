package com.projectx.iris.app;

import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import android.os.SystemClock;

import java.util.ArrayDeque;

/**
 * Lets the user hear the radio through the phone's own speaker while the cable is plugged in.
 *
 * <p>Two things must never happen. Sound that went out through the cable instead would key the VOX: so the track first
 * plays silence, and real sound only follows once Android has confirmed the speaker. And on some phones the speaker
 * leaks back into the radio input, where it would be played again and again: so
 * <ul>
 * <li>packets are stored and played when they are complete, and the input does not count meanwhile;
 * <li>voice is played live, and an echo is never turned up. When the input has the rhythm of what was just played (and
 *     now and then in between) nothing more goes to the speaker until it has fallen silent. What then still comes in is
 *     real. What has stopped together with the speaker was its echo.
 * </ul>
 * Nothing is lost while waiting for the answer, it is only played a little later. The test does not depend on how
 * distorted the echo is. Phones that prove to be free of leaks are left alone. Used by the radio thread only.
 */
final class Monitor {
    static final int OFF = 0, PACKETS = 1, ALL = 2;
    private static final int BLOCK_MS = 40, LONGEST = 500; // blocks
    private static final int IDLE = 0, LIVE = 1, HOLD = 2, PACKET = 3, REPLAY = 4, DEAF = 5;

    private static final class Block { short[] x; float rms; boolean scaled; }

    private final AudioManager am;
    private final ArrayDeque<Block> queue = new ArrayDeque<Block>();
    private int state = IDLE;
    private AudioTrack track;
    private boolean confirmed;      // the track is known to play on the speaker
    private int offset;             // samples of the first queued block that are already written
    private long lastSound = -9999, written, startedAt, openUntil, retryAt, deafUntil, silentAt;
    private int rate;

    private float level, gain;      // average strength of the received sound, and the gain used last
    private float loud;             // strongest block lately
    private float recent;           // strongest block of the last half second or so
    private float tail;             // strongest block since the last real sound
    private int live, grace;        // blocks since the last test, blocks until the next suspicion counts
    private final EchoDetector echo = new EchoDetector();
    private int notReceiving;
    private boolean probing;        // this test was made because of the time, not because the sound got weaker
    private int testEvery = 150, clean, again, evidence;
    /** Off while the sound does not come from the radio input. */
    boolean guard = true;
    /** The highest gain that did not make this phone hear itself. */
    volatile float cap = 40;
    /** What the settings page says about it; "" when all is well. */
    volatile String status = "";

    Monitor(AudioManager am) { this.am = am; }

    /**
     * Takes one block of received audio, about 40 ms.
     * @param cable     the audio really comes from the cable; with the phone's own microphone this would howl
     * @param receiving an Iris frame is coming in
     */
    void block(short[] raw, int n, int rate, int mode, float loudness, boolean cable, boolean receiving, float peak) {
        String why = mode == OFF ? "" : Build.VERSION.SDK_INT < 23 ? "Needs Android 6 or newer" : !cable ? "Waiting for the radio cable"
            : am.getMode() != AudioManager.MODE_NORMAL ? "Paused during a call" : null;
        if (why != null) { stop(); status = why; return; }
        long now = SystemClock.elapsedRealtime();
        if (now < retryAt) return;
        this.rate = rate;
        Block b = new Block();
        b.x = java.util.Arrays.copyOf(raw, n);
        b.rms = rms(raw, n);
        try { step(b, mode, loudness, receiving, peak, now); } catch (RuntimeException e) { Log.e("speaker", e); fail(now); }
    }

    private void step(Block b, int mode, float loudness, boolean receiving, float peak, long now) {
        notReceiving = receiving ? 0 : notReceiving + 1;
        switch (state) {
            case REPLAY: // the input does not count while a packet is played
                play(loudness, now);
                if (track != null && queue.isEmpty() && finished()) deaf(now, 500);
                return;
            case DEAF:
                // The receiver may have taken the echo for a packet; let it come to an end.
                if (now >= deafUntil && (notReceiving >= 2 || now > deafUntil + 4000)) { state = IDLE; queue.clear(); }
                return;
            case PACKET:
                measure(b.rms);
                add(b, LONGEST);
                if (notReceiving < 2) return;
                state = REPLAY;
                if (!start(now)) queue.clear();
                return;
            default:
        }
        if (receiving && guard) { // a packet: keep it with what was not played yet, and listen without the speaker
            release();
            state = PACKET;
            add(b, LONGEST);
            return;
        }
        boolean active = mode == ALL && peak > 0.008f && b.rms > level * 0.12f;
        if (state == LIVE) lastSound = now;
        switch (state) {
            case IDLE:
                // Receiving is only noticed some time after a packet began. The stored blocks let it be heard from its beginning.
                add(b, mode == PACKETS ? 16 : active ? 6 : 16);
                if (!active) return;
                while (queue.size() > 6) queue.remove();
                measure(b.rms);
                if (!start(now)) return;
                state = LIVE; live = 0; grace = 0; tail = 0;
                if (now - lastSound > 1500) again = 0;
                if (now - lastSound > 3000) loud = b.rms; else loud = Math.max(loud, b.rms); openUntil = now + 3000;
                return;
            case LIVE:
                add(b, LONGEST);
                live++; grace--;
                if (active) openUntil = now + 1500;
                loud = Math.max(b.rms, loud * 0.997f); // slowly, so that it does not follow a fading echo down
                boolean like = guard && echo.heard(b.x, waiting()), trusted = trusted();
                if (!guard || clean >= 2 || b.rms > loud * 0.5f || b.rms > echo.leak * 0.9f) measure(b.rms); // an echo must not be turned up
                tail = active ? 0 : Math.max(tail, b.rms);
                recent = Math.max(b.rms, recent * 0.93f);
                // An echo of less than half the strength dies away by itself, and testing it could cost a word.
                boolean suspect = grace < 0 && (!trusted && like && recent > loud * 0.5f || guard && echo.steady);
                play(loudness, now);
                if (track == null) { state = IDLE; return; }
                if (suspect || live > (trusted ? 1500 : testEvery)) { hold(!suspect); if (suspect && echo.steady) sure = true; return; }
                if (now > openUntil) {
                    // The end was still being played while this came in, so a leak would have been heard.
                    if (tail < 0.004f && tail < loud * 0.08f) clean++;
                    release();
                    state = IDLE;
                }
                return;
            case HOLD:
                add(b, LONGEST);
                if (!onSpeaker(now)) return;
                if (!finished()) { silentAt = now; held++; echo.heard(b.x, waiting()); run = echo.match < 0.7f && b.rms > loud * 0.15f ? run + 1 : 0; foreign = Math.max(foreign, run); if (b.rms > loud * 0.3f) steady++; return; }
                // The input lags behind as well, but some time after the end of the sound this can only be real.
                if (now - silentAt > 280 && b.rms > loud * 0.15f && b.rms > 0.003f) foreign = 99;
                if (now - silentAt >= 440) decide(now);
                return;
            default:
        }
    }

    private int held, steady, run, foreign; // blocks that came in while the rest was still being played; the strong ones, and the longest run that does not match it
    private boolean alike, even, sure; // sure: only what follows after the speaker has stopped counts

    private void hold(boolean probe) {
        held = steady = run = foreign = 0; sure = false; alike = echo.match > 0.7f; even = echo.even;
        state = HOLD; probing = probe; silentAt = SystemClock.elapsedRealtime();
        if (offset > 0) next(); // the part of the block that is out already
    }

    /** The speaker has been silent for a moment: was it the only thing to be heard? */
    private void decide(long now) {
        float last = 0, most = 0;
        int i = 0, size = queue.size();
        for (Block b : queue) {
            if (i++ >= size - 4) last = Math.max(last, b.rms);
            most = Math.max(most, b.rms);
        }
        if (last > Math.max(0.003f, loud * 0.15f)) { // someone is really talking
            if (probing) testEvery = Math.min(testEvery * 2, 750);
            again = 0;
            grace = 50;
            resume();
        } else if (!sure && again == 0 && (probing || foreign >= 3) || !sure && again == 1 && (foreign >= 99 || probing && (!alike || steady < held * 0.6f))) {
            again++; // most likely a last word: play it and look again soon, but not for ever
            grace = 25;
            resume();
            if (probing) live = Math.max(0, testEvery - 25);
        } else {
            again = 0;
            if ((sure || !even && most > loud * 0.6f) && ++evidence >= 2) { // almost as strong as the original: this would go on for ever
                evidence = 0;
                cap = Math.max(0.5f, Math.min(cap, gain * 0.7f));
                Log.i("speaker leaks into the input, gain limited to " + cap);
            }
            clean = 0;
            if (sure || most > loud * 0.5f) {
                echo.least = Math.max(echo.least, Math.min(1, 0.4f / Math.max(gain, 0.1f)));
                echo.leak = Math.max(echo.leak, echo.least);
            }
            testEvery = 150;
            release(); // the echo is over, so whatever comes next counts at once
            state = IDLE;
            while (queue.size() > 6) queue.remove();
        }
    }

    private void resume() {
        // Catch up by leaving out pauses.
        int extra = queue.size() - 8;
        for (java.util.Iterator<Block> i = queue.iterator(); i.hasNext() && extra > 0; ) if (i.next().rms < loud * 0.1f) { i.remove(); extra--; }
        short[] z = new short[rate / 25];
        for (int k = 0; k < 3; k++) written += Math.max(0, track.write(z, 0, z.length, AudioTrack.WRITE_NON_BLOCKING));
        state = LIVE; live = 0;
        echo.reset();
    }

    private void deaf(long now, int ms) { release(); queue.clear(); state = DEAF; deafUntil = now + ms; }

    private void add(Block b, int most) {
        queue.add(b);
        while (queue.size() > most) next();
    }

    private static float rms(short[] x, int n) {
        double sum = 0, sq = 0;
        for (int i = 0; i < n; i++) { sum += x[i]; sq += (double) x[i] * x[i]; }
        return (float) (Math.sqrt(Math.max(0, sq / n - sum / n * sum / n)) / 32768);
    }

    /**
     * Phones differ a lot in how strongly they record the same cable, so the strength is followed and evened out. It
     * reacts slowly on purpose: the balance between signal, noise and clicks within a packet must stay as received.
     */
    private void measure(float r) {
        if (r < 0.003f) return; // hum, hiss and the clicks of a radio that saves its battery must not be turned up
        level += (r - level) * (level == 0 ? 1 : r > level ? 0.3f : r > level * 0.15f ? 0.03f : 0.002f);
    }

    /** Sets the final loudness of a block just before it is played, when the level of what follows is known already. */
    private void scale(Block k, float loudness) {
        float g = Math.min(guard && state != REPLAY && cap < 40 ? cap : 160, loudness * Math.min(80, 0.3f / Math.max(level, 0.001f))), from = gain == 0 ? g : gain;
        short[] b = k.x;
        for (int i = 0; i < b.length; i++) b[i] = (short) (Voice.soft(b[i] / 32768f * (from + (g - from) * i / b.length)) * 32767);
        gain = g;
        k.scaled = true;
    }

    private void next() { queue.remove(); offset = 0; }

    // ------------------------------------------------------------------------------------------- the track

    private boolean start(long now) {
        AudioDeviceInfo speaker = null;
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) speaker = d;
        AudioTrack t = null;
        try {
            int min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            t = new AudioTrack(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                new AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                Math.max(min, rate * 2 / 5), AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE);
            if (speaker == null || t.getState() != AudioTrack.STATE_INITIALIZED || !t.setPreferredDevice(speaker)) { t.release(); fail(now); return false; }
            t.play();
            track = t;
            echo.reset();
            confirmed = false; gain = 0; written = 0; startedAt = now; offset = 0;
            return true;
        } catch (RuntimeException e) {
            Log.e("speaker", e);
            if (t != null) t.release();
            fail(now);
            return false;
        }
    }

    /** False when the sound does not go to the speaker (any more); then the track is gone, or still being looked at. */
    private boolean onSpeaker(long now) {
        AudioDeviceInfo d = track.getRoutedDevice();
        boolean ok = d != null && d.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER;
        if (ok) { confirmed = true; status = ""; return true; }
        if (confirmed) stop(); // starts over with silence
        else if (now - startedAt > 1500) fail(now);
        return false;
    }

    private void play(float loudness, long now) {
        boolean ok = onSpeaker(now);
        if (track == null) return;
        if (!ok) { // a track only starts to run, and to have a route, once its buffer is full
            short[] z = new short[rate / 25];
            for (int k = 0, w; k < 20 && (w = track.write(z, 0, z.length, AudioTrack.WRITE_NON_BLOCKING)) > 0; k++) written += w;
            return;
        }
        // While voice may still turn out to be an echo, the newest blocks wait here.
        int keep = state == LIVE && !trusted() ? 4 : 0;
        while (queue.size() > keep) {
            Block b = queue.peek();
            if (!b.scaled) scale(b, loudness);
            int w = track.write(b.x, offset, b.x.length - offset, AudioTrack.WRITE_NON_BLOCKING);
            if (w < 0) throw new IllegalStateException("write " + w);
            written += w; offset += w;
            if (offset < b.x.length) break; // full
            echo.played(b.x);
            next();
        }
    }

    private long waiting() { return track == null || rate == 0 ? 0 : Math.max(0, written - offset - (track.getPlaybackHeadPosition() & 0xffffffffL)) * 1000 / rate; }

    /** No echo can keep itself alive: none was ever noticed, or it is too weak at the present gain. */
    private boolean trusted() { return !guard || clean >= 2 || echo.leak * Math.max(gain, 0.5f) < 0.35f; }

    /** For the settings page: what is known about the leak from the speaker into the input. */
    String leak() {
        String s = echo.leak >= 0.99f ? "Speaker leak not measured yet" : echo.least > 0 ? "Speaker leak about " + Math.round(echo.leak * 100) + "%" : "Speaker leak below " + Math.max(1, Math.round(echo.leak * 100)) + "%";
        return cap < 40 ? s + ", loudness limited" : s;
    }

    private boolean finished() { return (track.getPlaybackHeadPosition() & 0xffffffffL) >= written; }

    private void fail(long now) {
        stop();
        retryAt = now + 30000;
        status = "This phone does not play through its speaker while the cable is in";
    }

    private void release() {
        if (offset > 0) next();
        if (track == null) return;
        try { track.pause(); track.flush(); } catch (RuntimeException e) { Log.e("speaker", e); }
        track.release();
        track = null;
    }

    /** Silence at once. Returns true when something was playing. */
    boolean stop() {
        boolean was = track != null;
        release();
        queue.clear();
        state = IDLE;
        if (was) { state = DEAF; deafUntil = SystemClock.elapsedRealtime() + 300; }
        return was;
    }

    /** Try again right away, after the cable or the setting has changed. */
    void retry() { stop(); state = IDLE; retryAt = 0; level = 0; clean = 0; again = 0; evidence = 0; testEvery = 150; echo.least = 0; echo.leak = 1; }
}
