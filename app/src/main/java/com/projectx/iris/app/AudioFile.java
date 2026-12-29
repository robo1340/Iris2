package com.projectx.iris.app;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.SystemClock;

import com.projectx.iris.core.dsp.Resampler;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Reads the beginning of any audio file that the phone can play. */
final class AudioFile {
    private AudioFile() {}

    /** Mono, 8 kHz, at most maxMs long. */
    static float[] read(Context c, Uri u, int maxMs) throws IOException {
        MediaExtractor x = new MediaExtractor();
        MediaCodec k = null;
        try {
            x.setDataSource(c, u, null);
            MediaFormat f = null;
            for (int i = 0; i < x.getTrackCount() && f == null; i++) {
                MediaFormat t = x.getTrackFormat(i);
                String m = t.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) { f = t; x.selectTrack(i); }
            }
            if (f == null) throw new IOException("no audio track");
            k = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            k.configure(f, null, null, 0);
            k.start();
            return decode(x, k, f, maxMs);
        } catch (RuntimeException e) { // codecs throw all kinds of them for damaged files
            throw new IOException(e);
        } finally {
            if (k != null) k.release();
            x.release();
        }
    }

    private static float[] decode(MediaExtractor x, MediaCodec k, MediaFormat f, int maxMs) throws IOException {
        float[] out = new float[maxMs * 8];
        int n = 0, rate = 0, ch = 1;
        boolean flt = false, fed = false;
        Resampler rs = null;
        float[] in = new float[4096], part = null;
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long progress = SystemClock.elapsedRealtime();
        while (n < out.length) {
            if (!fed) {
                int i = k.dequeueInputBuffer(5000);
                if (i >= 0) {
                    int len = x.readSampleData(k.getInputBuffer(i), 0);
                    if (len < 0) { k.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true; }
                    else { k.queueInputBuffer(i, 0, len, x.getSampleTime(), 0); x.advance(); }
                }
            }
            int o = k.dequeueOutputBuffer(info, 5000);
            if (o < 0) {
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) rs = null;
                if (SystemClock.elapsedRealtime() - progress > 10000) throw new IOException("decoder hangs");
                continue;
            }
            progress = SystemClock.elapsedRealtime();
            if (rs == null) {
                f = k.getOutputFormat();
                rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = Math.max(1, f.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
                flt = f.containsKey("pcm-encoding") && f.getInteger("pcm-encoding") == 4; // AudioFormat.ENCODING_PCM_FLOAT
                rs = new Resampler(rate, 8000);
                part = new float[rs.maxOut(in.length) + 4];
            }
            ByteBuffer b = k.getOutputBuffer(o);
            b.position(info.offset); b.limit(info.offset + info.size);
            b.order(ByteOrder.nativeOrder());
            int frames = info.size / (ch * (flt ? 4 : 2));
            while (frames > 0 && n < out.length) {
                int m = Math.min(frames, in.length);
                for (int i = 0; i < m; i++) {
                    float s = 0;
                    for (int q = 0; q < ch; q++) s += flt ? b.getFloat() : b.getShort() / 32768f;
                    in[i] = s / ch;
                }
                int r = Math.min(rs.process(in, m, part), out.length - n);
                System.arraycopy(part, 0, out, n, r);
                n += r; frames -= m;
            }
            k.releaseOutputBuffer(o, false);
            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
        }
        return java.util.Arrays.copyOf(out, n);
    }
}
