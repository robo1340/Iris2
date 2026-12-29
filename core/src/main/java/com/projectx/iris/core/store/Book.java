package com.projectx.iris.core.store;

import com.projectx.iris.core.phy.Receiver;
import com.projectx.iris.core.proto.Position;
import com.projectx.iris.core.proto.Waypoint;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Messages, contacts and waypoints, with everything needed to decide what is stale. Thread safe, saved to one file. */
public final class Book {
    public static final int QUEUED = 0, SENT = 1, RELAYED = 2, DELIVERED = 3, FAILED = 4, RECEIVED = 5;
    public static final int MAX_MESSAGES = 1000, MAX_TRACK = 60;

    public static final class Message {
        public long time, stateTime;
        public String from = "", to = "", text = "", via = "";
        public boolean ack;
        public int seq, state, triesLeft = -1;
        /** Received: SNR here. Sent and acknowledged: SNR at the other end. */
        public float snr = Float.NaN;
        public boolean mine() { return state != RECEIVED; }
    }

    public static final class Contact {
        public String call = "";
        /** Last time anything was heard, and last time a position came. */
        public long heard, posTime;
        public Position pos;
        /** Text attached to the latest beacon. Cleared by a beacon without text. */
        public String status = "";
        public long statusTime;
        public String via = "";
        public float snr = Float.NaN, ber = Float.NaN, bestSnr = Float.NaN;
        public int frames, hopsUsed;
        public final List<double[]> track = new ArrayList<double[]>(); // lat, lon, time
        public List<Waypoint> waypoints = new ArrayList<Waypoint>();
        public long waypointTime;

        /** Moment the position was true, not when it arrived. */
        public long fixTime() { return posTime - (pos == null ? 0 : pos.ageMin * 60000L); }

        /** Waypoints whose lifetime, chosen by the sender, is not over yet. */
        public List<Waypoint> liveWaypoints(long now) {
            List<Waypoint> l = new ArrayList<Waypoint>();
            for (Waypoint w : waypoints) if (Waypoint.LIFE_H[w.life] == 0 || now - waypointTime < Waypoint.LIFE_H[w.life] * 3600000L) l.add(w);
            return l;
        }
    }

    private final File file;
    private final List<Message> messages = new ArrayList<Message>();
    private final Map<String, Contact> contacts = new LinkedHashMap<String, Contact>();
    private final List<Waypoint> mine = new ArrayList<Waypoint>();
    private boolean dirty;

    public Book(File f) { file = f; load(); }

    public synchronized List<Message> messages() { return new ArrayList<Message>(messages); }

    public synchronized List<Contact> contacts() {
        List<Contact> l = new ArrayList<Contact>(contacts.values());
        Collections.sort(l, new Comparator<Contact>() {
            @Override public int compare(Contact a, Contact b) { return a.heard < b.heard ? 1 : a.heard > b.heard ? -1 : 0; }
        });
        return l;
    }

    public synchronized Contact contact(String call) { return contacts.get(call); }

    public synchronized List<Waypoint> myWaypoints() { return new ArrayList<Waypoint>(mine); }

    public synchronized void setMyWaypoints(List<Waypoint> l) { mine.clear(); mine.addAll(l); dirty = true; }

    public synchronized void add(Message m) {
        messages.add(m);
        while (messages.size() > MAX_MESSAGES) messages.remove(0);
        dirty = true;
    }

    public synchronized void remove(Message m) { messages.remove(m); dirty = true; }

    public synchronized void clearMessages() { messages.clear(); dirty = true; }

    public synchronized void clearContacts() { contacts.clear(); dirty = true; }

    public synchronized void removeContact(String call) { contacts.remove(call); dirty = true; }

    /** Updates the newest own message with this sequence number; returns it or null. A delivered message never goes back. */
    public synchronized Message state(int seq, int state, int triesLeft, float snr, String via, long now) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            Message m = messages.get(i);
            if (!m.mine() || m.seq != seq) continue;
            if (now - m.time > 3600000) return null; // sequence numbers get reused eventually
            if (m.state == DELIVERED || m.state == RELAYED && state == SENT) return m;
            m.state = state; m.stateTime = now;
            if (triesLeft >= 0) m.triesLeft = triesLeft;
            if (snr == snr) m.snr = snr;
            if (!via.isEmpty()) m.via = via;
            dirty = true;
            return m;
        }
        return null;
    }

    /** Something was heard from (or on behalf of) a station. */
    public synchronized Contact heard(String call, String via, int hopsUsed, Receiver.Info i, long now) {
        Contact c = contacts.get(call);
        if (c == null) { c = new Contact(); c.call = call; contacts.put(call, c); }
        c.heard = now; c.via = via.equals(call) ? "" : via; c.hopsUsed = hopsUsed; c.frames++;
        c.snr = i.snrDb; c.ber = i.rawBer;
        if (c.via.isEmpty() && !(c.bestSnr >= c.snr)) c.bestSnr = c.snr;
        dirty = true;
        return c;
    }

    public synchronized void position(Contact c, Position p, String status, boolean replaceStatus, long now) {
        c.pos = p; c.posTime = now;
        if (replaceStatus) { if (!status.equals(c.status)) c.statusTime = now; c.status = status; }
        double[] last = c.track.isEmpty() ? null : c.track.get(c.track.size() - 1);
        if (last == null || com.projectx.iris.core.map.Geo.distance(last[0], last[1], p.lat, p.lon) > 15) c.track.add(new double[]{p.lat, p.lon, now});
        while (c.track.size() > MAX_TRACK) c.track.remove(0);
        dirty = true;
    }

    public synchronized void waypoints(Contact c, List<Waypoint> w, long now) { c.waypoints = w; c.waypointTime = now; dirty = true; }

    /** Drops contacts not heard for dropMs (0 = never) and waypoints past their lifetime. Returns true if something went. */
    public synchronized boolean expire(long now, long dropMs) {
        boolean ch = false;
        for (Iterator<Contact> it = contacts.values().iterator(); it.hasNext(); ) {
            Contact c = it.next();
            if (!c.waypoints.isEmpty()) {
                List<Waypoint> l = c.liveWaypoints(now);
                if (l.size() != c.waypoints.size()) { c.waypoints = l; ch = true; }
            }
            if (dropMs > 0 && now - c.heard > dropMs && c.waypoints.isEmpty()) { it.remove(); ch = true; }
        }
        dirty |= ch;
        return ch;
    }

    /** Writes the file if anything changed since the last call. */
    public synchronized void save() {
        if (!dirty) return;
        File t = new File(file.getPath() + ".tmp");
        try {
            DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(t)));
            try {
                o.writeInt(1);
                o.writeInt(messages.size());
                for (Message m : messages) {
                    o.writeLong(m.time); o.writeLong(m.stateTime); o.writeUTF(m.from); o.writeUTF(m.to); o.writeUTF(m.text); o.writeUTF(m.via);
                    o.writeBoolean(m.ack); o.writeInt(m.seq); o.writeInt(m.state); o.writeInt(m.triesLeft); o.writeFloat(m.snr);
                }
                write(o, mine);
                o.writeInt(contacts.size());
                for (Contact c : contacts.values()) {
                    o.writeUTF(c.call); o.writeLong(c.heard); o.writeLong(c.posTime); o.writeUTF(c.status); o.writeLong(c.statusTime); o.writeUTF(c.via);
                    o.writeFloat(c.snr); o.writeFloat(c.ber); o.writeFloat(c.bestSnr); o.writeInt(c.frames); o.writeInt(c.hopsUsed);
                    o.writeBoolean(c.pos != null);
                    if (c.pos != null) o.write(c.pos.pack());
                    o.writeInt(c.track.size());
                    for (double[] d : c.track) for (double v : d) o.writeDouble(v);
                    write(o, c.waypoints); o.writeLong(c.waypointTime);
                }
            } finally { o.close(); }
            if (!t.renameTo(file)) { file.delete(); t.renameTo(file); }
            dirty = false;
        } catch (IOException e) { t.delete(); /* storage full; try again next time */ }
    }

    private static void write(DataOutputStream o, List<Waypoint> l) throws IOException {
        o.writeInt(l.size());
        for (Waypoint w : l) { o.writeUTF(w.name); o.writeDouble(w.lat); o.writeDouble(w.lon); o.writeInt(w.life); }
    }

    private static List<Waypoint> read(DataInputStream i) throws IOException {
        List<Waypoint> l = new ArrayList<Waypoint>();
        for (int n = i.readInt(); n > 0; n--) l.add(new Waypoint(i.readUTF(), i.readDouble(), i.readDouble(), i.readInt()));
        return l;
    }

    private void load() {
        if (!file.exists()) return;
        try {
            DataInputStream i = new DataInputStream(new BufferedInputStream(new FileInputStream(file)));
            try {
                if (i.readInt() != 1) return;
                for (int n = i.readInt(); n > 0; n--) {
                    Message m = new Message();
                    m.time = i.readLong(); m.stateTime = i.readLong(); m.from = i.readUTF(); m.to = i.readUTF(); m.text = i.readUTF(); m.via = i.readUTF();
                    m.ack = i.readBoolean(); m.seq = i.readInt(); m.state = i.readInt(); m.triesLeft = i.readInt(); m.snr = i.readFloat();
                    if (m.state == QUEUED || m.ack && (m.state == SENT || m.state == RELAYED)) m.state = FAILED; // the queue does not survive a restart
                    messages.add(m);
                }
                mine.addAll(read(i));
                for (int n = i.readInt(); n > 0; n--) {
                    Contact c = new Contact();
                    c.call = i.readUTF(); c.heard = i.readLong(); c.posTime = i.readLong(); c.status = i.readUTF(); c.statusTime = i.readLong(); c.via = i.readUTF();
                    c.snr = i.readFloat(); c.ber = i.readFloat(); c.bestSnr = i.readFloat(); c.frames = i.readInt(); c.hopsUsed = i.readInt();
                    if (i.readBoolean()) { byte[] b = new byte[Position.BYTES]; i.readFully(b); c.pos = Position.unpack(b); }
                    for (int k = i.readInt(); k > 0; k--) c.track.add(new double[]{i.readDouble(), i.readDouble(), i.readDouble()});
                    c.waypoints = read(i); c.waypointTime = i.readLong();
                    contacts.put(c.call, c);
                }
            } finally { i.close(); }
        } catch (IOException e) { /* damaged file: keep what could be read */ }
    }
}
