package com.projectx.iris.core.proto;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/** Text on air: first byte tells raw UTF-8 (0) or deflate with a shared dictionary (1), whichever is shorter. */
public final class Text {
    private Text() {}

    /** Common phrases, most useful last. Changing this breaks compatibility between versions. */
    private static final byte[] DICT = (" January February March April Monday Tuesday Wednesday Thursday Friday Saturday Sunday "
        + "emergency medical hospital injured accident weather storm lightning rain snow wind temperature "
        + "vehicle truck battery power generator water food supplies camp shelter bridge road blocked closed river trail "
        + "parking north south east west left right mile miles minutes hours tonight tomorrow morning afternoon evening "
        + "repeater channel frequency signal radio check copy that roger over standby stand by negative affirmative "
        + "message received please confirm location position waypoint coordinates returning heading back to base "
        + "how are you doing where is everyone I will be there in we are at the when do you want to meet let me know "
        + "can you hear me need help on my way almost there running late be right back sounds good thanks thank you "
        + "OK okay yes no I'm I'll don't can't what's it's you're that's and the for with this have from will about "
        + "going to going ing tion the ").getBytes(StandardCharsets.UTF_8);

    public static byte[] pack(String s) {
        byte[] raw = s.getBytes(StandardCharsets.UTF_8);
        if (raw.length == 0) return raw;
        Deflater d = new Deflater(9, true);
        d.setDictionary(DICT);
        d.setInput(raw);
        d.finish();
        byte[] buf = new byte[raw.length + 64];
        int n = d.deflate(buf);
        boolean done = d.finished();
        d.end();
        if (done && n < raw.length) {
            byte[] o = new byte[n + 1];
            o[0] = 1;
            System.arraycopy(buf, 0, o, 1, n);
            return o;
        }
        byte[] o = new byte[raw.length + 1];
        System.arraycopy(raw, 0, o, 1, raw.length);
        return o;
    }

    public static String unpack(byte[] b, int off) {
        if (off >= b.length) return "";
        if (b[off] != 1) return new String(b, off + 1, b.length - off - 1, StandardCharsets.UTF_8);
        Inflater i = new Inflater(true);
        try {
            i.setDictionary(DICT);
            i.setInput(Arrays.copyOf(Arrays.copyOfRange(b, off + 1, b.length), b.length - off)); // one extra byte, see Inflater docs
            byte[] o = new byte[4096];
            int n = i.inflate(o);
            return new String(o, 0, n, StandardCharsets.UTF_8);
        } catch (DataFormatException e) {
            return "";
        } finally {
            i.end();
        }
    }

    /** Cuts a string so that its UTF-8 form fits, never in the middle of a character. */
    public static String cut(String s, int bytes) {
        while (s.getBytes(StandardCharsets.UTF_8).length > bytes)
            s = s.substring(0, s.offsetByCodePoints(s.length(), -1));
        return s;
    }
}
