package com.projectx.iris.app;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;
import android.os.SystemClock;

import com.projectx.iris.core.dsp.Resampler;

/** Sound input and output for the modem, always 8 kHz float on this side. Used by the radio thread only. */
final class Audio {
    private static final int[] RATES = {48000, 16000, 44100, 8000};
    private final Context c;
    private final AudioManager am;
    private AudioRecord rec;
    private Resampler down;
    private short[] raw;
    private float[] in, out;
    private int rate;
    /** Peak of the last block, 0..1, and share of clipped samples (slowly decaying). */
    volatile float peak, clipping;
    /** Consecutive milliseconds of digital silence: exact zeros mean that Android has muted the microphone. */
    volatile int zeroMs;
    volatile String description = "";

    final Monitor monitor;

    Audio(Context c) { this.c = c; am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE); monitor = new Monitor(am); }

    /** Finds a working combination of source and sample rate. */
    boolean open(int choice) {
        close();
        int[] sources = choice == 1 ? new int[]{MediaRecorder.AudioSource.VOICE_RECOGNITION}
            : choice == 2 ? new int[]{MediaRecorder.AudioSource.MIC}
            : choice == 3 && Build.VERSION.SDK_INT >= 24 ? new int[]{MediaRecorder.AudioSource.UNPROCESSED, MediaRecorder.AudioSource.VOICE_RECOGNITION}
            // Android requires VOICE_RECOGNITION to come without noise reduction and automatic gain
            : new int[]{MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.DEFAULT};
        for (int s : sources) for (int r : RATES) {
            AudioRecord a = null;
            try {
                int min = AudioRecord.getMinBufferSize(r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                if (min <= 0) continue;
                // three seconds of buffer: decoding a long frame on an old phone must not lose samples
                a = new AudioRecord(s, r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, r * 2 * 3));
                if (a.getState() != AudioRecord.STATE_INITIALIZED) { a.release(); continue; }
                if (Build.VERSION.SDK_INT >= 23) { AudioDeviceInfo d = cable(false); if (d != null) a.setPreferredDevice(d); }
                plain(a.getAudioSessionId());
                a.startRecording();
                if (a.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) { a.release(); continue; }
                rec = a; rate = r;
                down = new Resampler(r, 8000);
                raw = new short[r / 25];
                in = new float[raw.length];
                out = new float[down.maxOut(raw.length) + 4];
                zeroMs = 0;
                description = (s == MediaRecorder.AudioSource.VOICE_RECOGNITION ? "voice recognition" : s == MediaRecorder.AudioSource.MIC ? "microphone" : "unprocessed") + ", " + r / 1000 + " kHz";
                Log.i("audio input: " + description);
                return true;
            } catch (RuntimeException e) {
                if (a != null) a.release();
                Log.e("audio input " + s + "/" + r, e);
            }
        }
        return false;
    }

    private static void plain(int session) {
        try { if (AutomaticGainControl.isAvailable()) { AutomaticGainControl e = AutomaticGainControl.create(session); if (e != null) e.setEnabled(false); } } catch (RuntimeException e) { Log.e("agc", e); }
        try { if (NoiseSuppressor.isAvailable()) { NoiseSuppressor e = NoiseSuppressor.create(session); if (e != null) e.setEnabled(false); } } catch (RuntimeException e) { Log.e("ns", e); }
        try { if (AcousticEchoCanceler.isAvailable()) { AcousticEchoCanceler e = AcousticEchoCanceler.create(session); if (e != null) e.setEnabled(false); } } catch (RuntimeException e) { Log.e("aec", e); }
    }

    void close() {
        monitor.retry();
        if (rec == null) return;
        try { rec.stop(); } catch (RuntimeException e) { /* was never started */ }
        rec.release();
        rec = null;
    }

    /** Blocks for about 40 ms. Returns the number of samples in {@link #samples()}, or -1 when the input has failed. */
    int read() {
        if (rec == null) return -1;
        int n = rec.read(raw, 0, raw.length);
        if (n <= 0) return -1;
        int pk = 0, clip = 0, nz = 0;
        for (int i = 0; i < n; i++) {
            int v = Math.abs((int) raw[i]);
            if (v > pk) pk = v;
            if (v > 32000) clip++;
            if (v != 0) nz++;
            in[i] = raw[i] / 32768f;
        }
        zeroMs = nz == 0 ? Math.min(zeroMs + 1000 * n / rate, 1 << 20) : 0;
        peak = pk / 32768f;
        clipping = Math.max(clipping * 0.97f, clip / (float) n);
        last = n;
        return down.process(in, n, out);
    }

    private int last, routeAge;
    private boolean cableInput;

    /** Hands the block that was just read to the speaker, if the user wants to hear it. */
    void listen(int mode, float gain, boolean receiving) {
        if (mode != Monitor.OFF && Build.VERSION.SDK_INT >= 23 && routeAge++ % 3 == 0) {
            AudioDeviceInfo d = rec.getRoutedDevice();
            cableInput = d != null && d.getType() != AudioDeviceInfo.TYPE_BUILTIN_MIC;
        }
        monitor.block(raw, last, rate, mode, gain, cableInput, receiving, peak);
    }

    float[] samples() { return out; }

    /** True when Android feeds us silence because we may not listen right now or another app has priority. */
    boolean muted() {
        if (zeroMs < 5000) return false;
        if (Build.VERSION.SDK_INT >= 29 && rec != null) {
            android.media.AudioRecordingConfiguration c = rec.getActiveRecordingConfiguration();
            if (c != null) return c.isClientSilenced();
        }
        return zeroMs > 20000; // older versions do not tell, but a real input always has some noise
    }

    /** The wired or USB headset connection a radio cable shows up as, or null. */
    AudioDeviceInfo cable(boolean output) {
        if (Build.VERSION.SDK_INT < 23) return null;
        for (AudioDeviceInfo d : am.getDevices(output ? AudioManager.GET_DEVICES_OUTPUTS : AudioManager.GET_DEVICES_INPUTS)) {
            int t = d.getType();
            if (t == AudioDeviceInfo.TYPE_WIRED_HEADSET || t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || t == AudioDeviceInfo.TYPE_USB_DEVICE
                || t == AudioDeviceInfo.TYPE_USB_HEADSET || t == AudioDeviceInfo.TYPE_LINE_ANALOG) return d;
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    boolean cableConnected() { return Build.VERSION.SDK_INT >= 23 ? cable(true) != null : am.isWiredHeadsetOn(); }

    /**
     * Plays a frame and returns when the last sample is out. The input keeps running and is thrown away meanwhile, so it
     * does not have to be reopened (which Android may refuse in the background).
     */
    boolean play(float[] x, float gain, boolean maxVolume) { return play(x, gain, maxVolume, null); }
    boolean play(float[] x, float gain, boolean maxVolume, Voice v) { return play(x, 8000, gain, maxVolume, v, null); }
    /** The sweeps of the channel test; ends early when s.send is cleared. */
    boolean play(float[] x, int from, float gain, boolean maxVolume, Sounder s) { return play(x, from, gain, maxVolume, null, s); }

    /** The block that was read last, as it came from the phone. */
    short[] raw() { return raw; }
    int rawCount() { return last; }
    int rate() { return rate; }

    /** With v given, this is a repeated voice message: it ends early when it is turned off or when the user wants to talk. */
    private boolean play(float[] x, int from, float gain, boolean maxVolume, final Voice v, final Sounder s) {
        int r = 48000;
        Resampler up = new Resampler(from, r);
        float[] src = new float[x.length + 160], part = new float[4096], big = new float[up.maxOut(4096) + 4];
        System.arraycopy(x, 0, src, 0, x.length);
        final short[] pcm = new short[(int) ((long) src.length * r / from) + 16];
        int n = 0;
        for (int o = 0; o < src.length; o += part.length) {
            int k = Math.min(part.length, src.length - o);
            System.arraycopy(src, o, part, 0, k);
            int m = up.process(part, k, big);
            for (int i = 0; i < m && n < pcm.length; i++) pcm[n++] = (short) Math.max(-32767, Math.min(32767, Math.round(big[i] * gain * 32000)));
        }
        final int total = n;
        grab(maxVolume);
        if (limited && maxVolume) for (int i = 0; i < n; i++) pcm[i] = (short) Math.max(-32767, Math.min(32767, Math.round(pcm[i] / gain))); // the little that can be done about it
        AudioTrack t = null;
        Thread writer = null;
        final boolean[] end = {false};
        try {
            t = toCable(r, r / 2);
            if (t == null) return false;
            final AudioTrack tr = t;
            final boolean[] ok = {true};
            Thread w = new Thread("play") {
                @Override public void run() {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
                    for (int o = 0; o < total && !end[0]; ) {
                        int k = tr.write(pcm, o, Math.min(4800, total - o));
                        if (k <= 0) { ok[0] = false; return; }
                        o += k;
                    }
                }
            };
            t.play();
            writer = w;
            w.start();
            long until = System.nanoTime() + (total * 1000L / r + 1500) * 1000000;
            while (System.nanoTime() < until && !(v != null && (v.talk || (v.once ? !v.sendNow : !App.get.settings.voiceRepeat()))) && !(s != null && !s.send) && (w.isAlive() || ok[0] && t.getPlaybackHeadPosition() < total)) {
                if (rec == null || rec.read(raw, 0, raw.length) <= 0) Thread.sleep(20);
            }
            return ok[0];
        } catch (RuntimeException e) {
            Log.e("audio output", e);
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            end[0] = true;
            if (t != null) {
                try { t.pause(); t.flush(); } catch (RuntimeException e) { /* never started */ }
                if (writer != null) try { writer.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                t.release();
            }
            letGo();
        }
    }

    private Object focus;
    private final AudioManager.OnAudioFocusChangeListener none = f -> { };
    private int volumeBefore = -1;

    private static AudioAttributes media() { return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(); }

    /** Exclusive focus: other apps pause, and their notification sounds do not go on the air. */
    @SuppressWarnings("deprecation")
    private void grab(boolean maxVolume) {
        if (Build.VERSION.SDK_INT >= 26) {
            AudioFocusRequest fr = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE).setAudioAttributes(media()).setOnAudioFocusChangeListener(none).build();
            focus = fr;
            am.requestAudioFocus(fr);
        } else am.requestAudioFocus(none, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE);
        int before = am.getStreamVolume(AudioManager.STREAM_MUSIC), max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        volumeBefore = maxVolume && before != max ? before : -1;
        if (volumeBefore < 0) return;
        if (!limited) {
            volume(max);
            limited = am.getStreamVolume(AudioManager.STREAM_MUSIC) < max;
        }
        // Another attempt would only show the warning again, in the middle of the transmission. This much is always allowed.
        if (limited && before < max * 6 / 10) volume(max * 6 / 10);
    }

    /** Android refuses the full volume because of its warning about loud headphones. */
    volatile boolean limited;
    private int volumeWanted;

    /** Goes to full volume for a moment, in silence, so that the warning appears now and not while sending. */
    void tryVolume() {
        int before = am.getStreamVolume(AudioManager.STREAM_MUSIC), max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        if (before == max) { limited = false; return; }
        monitor.stop();
        volume(max);
        limited = am.getStreamVolume(AudioManager.STREAM_MUSIC) < max;
        volumeWanted = before;
        if (!limited) volume(before); // otherwise it has not changed, and another call would make the OK button useless
    }

    /** When the user taps OK, Android sets the volume that was asked for. Then everything can go back to normal. */
    void confirmed() {
        if (am.getStreamVolume(AudioManager.STREAM_MUSIC) < am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)) return;
        limited = false;
        volume(volumeWanted);
    }

    @SuppressWarnings("deprecation")
    private void letGo() {
        // Android also turns the volume down by itself after many hours of loud sound.
        if (volumeBefore >= 0 && am.getStreamVolume(AudioManager.STREAM_MUSIC) < am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)) limited = true;
        if (volumeBefore >= 0) volume(volumeBefore);
        if (Build.VERSION.SDK_INT >= 26) am.abandonAudioFocusRequest((AudioFocusRequest) focus); else am.abandonAudioFocus(none);
    }

    /** An output that prefers the cable. */
    private AudioTrack toCable(int r, int bytes) {
        int buf = Math.max(AudioTrack.getMinBufferSize(r, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), bytes);
        AudioTrack t = new AudioTrack(media(), new AudioFormat.Builder().setSampleRate(r).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
            buf, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE);
        if (t.getState() != AudioTrack.STATE_INITIALIZED) { t.release(); return null; }
        if (Build.VERSION.SDK_INT >= 23) { AudioDeviceInfo d = cable(true); if (d != null) t.setPreferredDevice(d); }
        return t;
    }

    // ------------------------------------------------------------------------------------------- voice

    private int micRate;

    /**
     * The phone's own microphone although a cable is plugged in, which Android would normally prefer. Takes the place of
     * the radio input, because many phones can only listen to one of them at a time. Null when the phone does not do it.
     */
    private AudioRecord phoneMic() {
        close();
        AudioDeviceInfo mic = null;
        if (Build.VERSION.SDK_INT >= 23) for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_MIC && mic == null) mic = d;
        // Android records CAMCORDER from the phone's microphone even with a headset plugged in. That is the only way before version 6.
        int[] sources = Build.VERSION.SDK_INT >= 23 ? new int[]{MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.CAMCORDER} : new int[]{MediaRecorder.AudioSource.CAMCORDER};
        for (int s : sources) for (int r : RATES) {
            AudioRecord a = null;
            try {
                int min = AudioRecord.getMinBufferSize(r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                if (min <= 0) continue;
                a = new AudioRecord(s, r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, r * 2 * 3));
                if (a.getState() != AudioRecord.STATE_INITIALIZED) { a.release(); continue; }
                if (Build.VERSION.SDK_INT >= 23 && mic != null) a.setPreferredDevice(mic);
                a.startRecording();
                if (a.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) { a.release(); continue; }
                if (Build.VERSION.SDK_INT >= 23) {
                    short[] skip = new short[r / 50];
                    int type = 0;
                    for (int i = 0; i < 15 && type != AudioDeviceInfo.TYPE_BUILTIN_MIC; i++) {
                        if (a.read(skip, 0, skip.length) <= 0) break;
                        AudioDeviceInfo d = a.getRoutedDevice();
                        type = d == null ? 0 : d.getType();
                    }
                    if (type != AudioDeviceInfo.TYPE_BUILTIN_MIC) { Log.i("voice: source " + s + " records from device type " + type); a.release(); break; }
                }
                micRate = r;
                return a;
            } catch (RuntimeException e) {
                if (a != null) a.release();
                Log.e("phone microphone " + s + "/" + r, e);
            }
        }
        return null;
    }

    private static void end(AudioRecord m) { try { m.stop(); } catch (RuntimeException e) { Log.e("phone microphone", e); } m.release(); }

    private static final String NO_MIC = "This phone does not let Iris use its own microphone while the cable is in.";

    private static float peak(float[] x, int n) { float p = 0; for (int i = 0; i < n; i++) p = Math.max(p, Math.abs(x[i])); return p; }

    /** Records a message until v.record is cleared or the longest length is reached. The radio input is closed afterwards. */
    String record(Voice v) {
        AudioRecord m = phoneMic();
        if (m == null) return NO_MIC;
        try {
            v.state(Voice.RECORDING);
            Resampler d = new Resampler(micRate, 8000);
            short[] s = new short[micRate / 25];
            float[] f = new float[s.length], o = new float[d.maxOut(s.length) + 4], all = new float[Voice.CLIP_MS * 8];
            int n = 0;
            while (v.record && n < all.length) {
                int k = m.read(s, 0, s.length);
                if (k <= 0) return "The microphone has stopped.";
                for (int i = 0; i < k; i++) f[i] = s[i] / 32768f;
                int c = Math.min(d.process(f, k, o), all.length - n);
                System.arraycopy(o, 0, all, n, c);
                n += c;
                v.level = peak(o, c);
            }
            return v.save(all, n);
        } finally { end(m); }
    }

    /**
     * The opening tone, then from the phone's microphone to the cable while v.talk is set. What the microphone picks up
     * during the tone is thrown away: part of the tone leaks back into it on some phones, and would be sent again and
     * again. ready runs when the user can start to speak. The radio input is closed afterwards.
     */
    String talk(Voice v, int lead, float gain, boolean maxVolume, Runnable ready) {
        AudioRecord m = phoneMic();
        if (m == null) return NO_MIC;
        final int r = 48000;
        AudioTrack t = null;
        grab(maxVolume);
        if (limited && maxVolume) gain = 1;
        try {
            t = toCable(r, r / 2);
            if (t == null) return "The sound output cannot be opened.";
            v.state(Voice.OPENING);
            long start = System.nanoTime();
            Resampler down = new Resampler(micRate, 8000), up = new Resampler(8000, r);
            Voice.Shaper shaper = new Voice.Shaper();
            short[] s = new short[micRate / 25];
            float[] f = new float[s.length], o = new float[down.maxOut(s.length) + 4], tone = Voice.tone(lead), part = new float[320], big = new float[up.maxOut(400) + 4];
            short[] pcm = new short[big.length];
            long written = 0, heard = 0, stopAt = -1;
            t.play();
            for (int i = 0; i < tone.length; i += part.length) {
                int k = Math.min(part.length, tone.length - i);
                java.util.Arrays.fill(part, 0);
                System.arraycopy(tone, i, part, 0, k);
                written += put(t, up, part, part.length, big, pcm, gain);
            }
            long toneEnd = written;
            java.util.Arrays.fill(part, 0);
            for (int i = 0; i < 5; i++) written += put(t, up, part, part.length, big, pcm, gain); // 0.2 s in reserve against gaps
            long until = System.nanoTime() + (lead + 1500) * 1000000L;
            while (true) { // until the tone is out, and then until the microphone has caught up with the present
                long now = System.nanoTime();
                boolean out = (t.getPlaybackHeadPosition() & 0xffffffffL) >= toneEnd || now > until;
                if (out && (now - start) / 1000 * micRate / 1000000 - heard < s.length * 3 / 2) break;
                int k = m.read(s, 0, s.length);
                if (k <= 0) return "The microphone has stopped.";
                heard += k;
            }
            if (!v.talk) return "";
            v.state(Voice.TALKING);
            ready.run();
            long begin = (System.nanoTime() - start) / 1000;
            for (int i = 0; ; i++) {
                // Through the phone's speaker the microphone would hear itself. This also catches a cable that is pulled out.
                String bad = i % 5 == 0 ? astray(t) : null;
                if (bad != null) return bad;
                long now = (System.nanoTime() - start) / 1000;
                if (stopAt < 0 && (!v.talk || now - begin > Voice.TALK_MS * 1000L)) { stopAt = now * micRate / 1000000; if (v.talk) v.spent = true; }
                if (stopAt >= 0 && heard >= stopAt) break;
                int k = m.read(s, 0, s.length);
                if (k <= 0) return "The microphone has stopped.";
                heard += k;
                for (int q = 0; q < k; q++) f[q] = s[q] / 32768f;
                int c = down.process(f, k, o);
                shaper.process(o, c);
                v.level = peak(o, c);
                written += put(t, up, o, c, big, pcm, gain);
            }
            java.util.Arrays.fill(part, 0);
            written += put(t, up, part, part.length, big, pcm, gain);
            until = System.nanoTime() + 1500000000L;
            while (System.nanoTime() < until && (t.getPlaybackHeadPosition() & 0xffffffffL) < written) SystemClock.sleep(20);
            return "";
        } catch (RuntimeException e) {
            Log.e("voice", e);
            return "The sound output failed.";
        } finally {
            if (t != null) { try { t.pause(); t.flush(); } catch (RuntimeException e) { Log.e("voice", e); } t.release(); }
            letGo();
            end(m);
        }
    }

    private static int put(AudioTrack t, Resampler up, float[] x, int n, float[] big, short[] pcm, float gain) {
        int c = up.process(x, n, big);
        for (int i = 0; i < c; i++) pcm[i] = (short) Math.max(-32767, Math.min(32767, Math.round(big[i] * gain * 32000)));
        for (int o = 0; o < c; ) {
            int k = t.write(pcm, o, c - o);
            if (k <= 0) throw new IllegalStateException("write " + k);
            o += k;
        }
        return c;
    }

    /** Null while the sound goes to the cable. */
    private String astray(AudioTrack t) {
        if (Build.VERSION.SDK_INT < 23) return cableConnected() ? null : "Plug in the radio cable.";
        AudioDeviceInfo d = t.getRoutedDevice();
        int type = d == null ? 0 : d.getType();
        return type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE || cable(true) == null ? "Plug in the radio cable." : null;
    }

    private void volume(int v) {
        try { am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0); } catch (RuntimeException e) { Log.e("volume", e); } // forbidden in Do Not Disturb
    }
}
