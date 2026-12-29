package com.projectx.iris.sim;

import com.projectx.iris.core.phy.*;
import com.projectx.iris.core.proto.*;
import java.util.*;

/** Several complete stations (transmitter, FM channel, receiver, mesh logic) sharing one frequency. */
public final class MeshSim {
    public static final class Node implements Mesh.Listener, Receiver.Listener {
        public final Mesh mesh;
        public final Receiver rx = new Receiver(this);
        public final List<String> log = new ArrayList<String>();
        final Transmitter tx = new Transmitter();
        final MeshSim net; final int id;
        Mesh.Tx sending; long txEnd = -1;
        final TreeMap<Long, float[]> audio = new TreeMap<Long, float[]>(); // start time ms -> samples to hear
        Node(MeshSim n, int id, String call) { net = n; this.id = id; mesh = new Mesh(this, new Random(100 + id)); mesh.myCall = call; }
        void say(String s) { log.add(s); if (net.verbose) System.out.printf("%7.1fs %-6s %s%n", net.now / 1000.0, mesh.myCall, s); }
        public void onSync() {}
        public void onHeaderLost() { mesh.onHeaderLost(net.now); say("header lost"); }
        public void onFrame(Header h, byte[] p, Receiver.Info i) {
            if (net.verbose) say(String.format("   rx type %d %s->%s via %s rv%d %s snr %.0f dB combined %d", h.type, h.src, h.dst, h.link, h.rv, p == null ? "LOST" : "ok", i.snrDb, i.combined));
            mesh.onFrame(h, p, i, net.now);
        }
        public void onText(Header h, String t, Receiver.Info i, long now) { say("text " + h.src + ": " + t); }
        public void onPosition(Header h, Position p, String s, Receiver.Info i, long now) { say(String.format(Locale.US, "position %s %.5f %.5f %s", h.src, p.lat, p.lon, s)); }
        public void onWaypoints(Header h, List<Waypoint> w, Receiver.Info i, long now) { say("waypoints " + h.src + " " + w.size()); }
        public void onAck(int s, String by, int snr, Position p, Receiver.Info i, long now) { say("acked by " + by); }
        public void onRelayed(int s, String by) { say("relayed by " + by); }
        public void onRetry(int s, int left) { say("retry, left " + left); }
        public void onSent(Header h) { }
        public boolean has(String s) { for (String l : log) if (l.contains(s)) return true; return false; }
        public int count(String s) { int n = 0; for (String l : log) if (l.contains(s)) n++; return n; }
    }

    public final List<Node> nodes = new ArrayList<Node>();
    public final double[][] cnr;
    public double doppler = 2;
    public long now = 1000;
    public boolean verbose;
    final Random r;

    public MeshSim(int n, double all, long seed) {
        cnr = new double[n][n]; r = new Random(seed);
        for (int i = 0; i < n; i++) { nodes.add(new Node(this, i, "NODE" + (char) ('A' + i))); Arrays.fill(cnr[i], all); }
    }

    public void run(long ms) {
        for (long end = now + ms; now < end; now += 100) {
            for (Node a : nodes) {
                if (a.txEnd >= 0) { if (now >= a.txEnd) { a.mesh.sent(a.sending, now); a.txEnd = -1; a.rx.reset(); } continue; }
                a.sending = a.mesh.poll(now, a.rx.busy());
                if (a.sending == null) continue;
                float[] x = a.tx.build(a.sending.h, a.sending.payload, a.mesh.leadMs);
                a.txEnd = now + x.length / 8;
                for (Node b : nodes) if (b != a && cnr[a.id][b.id] > -20) {
                    Channel c = new Channel();
                    c.cnrDb = cnr[a.id][b.id]; c.doppler = doppler; c.ppm = (r.nextDouble() - .5) * 120;
                    b.audio.put(now * 16 + a.id, c.run(x, 0, 0, r));
                }
            }
            for (Node b : nodes) {
                float[] m = new float[800];
                for (Iterator<Map.Entry<Long, float[]>> it = b.audio.entrySet().iterator(); it.hasNext(); ) {
                    Map.Entry<Long, float[]> e = it.next();
                    int off = (int) (now - e.getKey() / 16) * 8;
                    float[] y = e.getValue();
                    if (off >= y.length) { it.remove(); continue; }
                    for (int i = 0; i < 800 && off + i < y.length; i++) m[i] += y[off + i];
                }
                for (int i = 0; i < 800; i++) m[i] += 0.0005f * (float) r.nextGaussian(); // squelch closed
                if (b.txEnd < 0) b.rx.feed(m, 0, 800);
            }
        }
    }

    public static void main(String[] a) {
        MeshSim s = new MeshSim(3, 15, 1);
        s.verbose = true;
        s.cnr[0][2] = s.cnr[2][0] = -99; // A and C only reach each other through B
        s.nodes.get(0).mesh.sendText("Hi C, can you hear me through B?", "NODEC", true, s.now);
        s.run(40000);
        System.out.println("--- weak direct link, retries are combined");
        s = new MeshSim(2, 3, 4); s.verbose = true;
        s.nodes.get(0).mesh.mode = Mode.FAST;
        s.nodes.get(0).mesh.sendText("This is a longer message over a link that is really too weak for the fast mode.", "NODEB", true, s.now);
        s.run(90000);
    }
}
