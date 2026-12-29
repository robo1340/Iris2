package com.projectx.iris.sim;

import com.projectx.iris.core.fec.*;
import com.projectx.iris.core.map.*;
import com.projectx.iris.core.phy.*;
import com.projectx.iris.core.proto.*;
import com.projectx.iris.core.store.Book;
import java.util.*;

/** Self-checking tests; exits with status 1 on the first failure. No test framework needed. */
public final class SelfTest {
    static int n;
    static void check(boolean b, String what) {
        n++;
        System.out.println((b ? "ok    " : "FAIL  ") + what);
        if (!b) System.exit(1);
    }

    public static void main(String[] a) throws Exception {
        final Random r = new Random(5);
        // --- codes
        boolean perm = true;
        for (int k = 40; ; k = Turbo.blockSize(k + 1)) {
            boolean[] s = new boolean[k];
            for (int x : Turbo.get(k).interleaver()) { perm &= !s[x]; s[x] = true; }
            if (k == Turbo.MAX_K) break;
        }
        check(perm, "all 156 turbo interleavers are permutations");
        boolean rs = true;
        for (int q = 0; q < 3000; q++) {
            int np = 2 + 2 * r.nextInt(16); byte[] d = new byte[1 + r.nextInt(255 - np)]; r.nextBytes(d);
            ReedSolomon c = new ReedSolomon(np); byte[] g = c.encode(d), e = g.clone();
            for (int i = 0; i < np / 2; i++) e[r.nextInt(e.length)] ^= r.nextInt(256);
            rs &= c.decode(e) >= 0 && Arrays.equals(e, g);
        }
        check(rs, "Reed-Solomon corrects up to half its parity");
        // --- formats
        boolean hd = true;
        for (int q = 0; q < 2000; q++) {
            Header h = new Header();
            h.type = r.nextInt(5); h.mode = Mode.of(r.nextInt(4)); h.rv = r.nextInt(4); h.hopsLeft = r.nextInt(8); h.hops = r.nextInt(8);
            h.ackRequested = r.nextBoolean(); h.len = r.nextInt(512); h.src = "AB-12"; h.dst = q % 2 == 0 ? "" : "ZZZZZ9"; h.link = "K"; h.seq = r.nextInt(16384); h.aux = r.nextInt(64);
            Header g = Header.unpack(h.pack());
            hd &= Arrays.equals(h.pack(), g.pack()) && g.src.equals(h.src) && g.dst.equals(h.dst) && g.link.equals("K") && g.len == h.len && g.seq == h.seq && g.mode == h.mode;
        }
        check(hd, "header round trip");
        check(Header.cleanCall(" kd9 abc7!").equals("KD9ABC"), "callsign clean-up");
        double worst = 0;
        for (int q = 0; q < 2000; q++) {
            Position p = new Position(r.nextDouble() * 180 - 90, r.nextDouble() * 360 - 180);
            p.altitude = r.nextInt(9000) - 400; p.speed = r.nextInt(100); p.heading = r.nextInt(60) * 6; p.battery = 50; p.ageMin = 5;
            Position g = Position.unpack(p.pack());
            worst = Math.max(worst, Math.max(Math.abs(p.lat - g.lat), Math.abs((p.lon - g.lon + 540) % 360 - 180)));
            hd &= p.altitude == g.altitude && p.speed == g.speed && p.heading == g.heading && g.battery == 50 && g.ageMin == 5;
        }
        check(hd && worst < 4e-6, "position round trip, worst error " + worst + " deg");
        Position un = Position.unpack(new Position(41.9, -87.6).pack());
        check(un.altitude != un.altitude && un.speed != un.speed && un.battery == -1 && un.accuracy != un.accuracy, "unknown position fields stay unknown");
        String[] ts = {"", "ok", "I'm running late, be there in 20 minutes", "Straßenschäden \uD83D\uDE97 → 北", new String(new char[250]).replace('\0', 'x')};
        for (String t : ts) check(Text.unpack(Text.pack(t), 0).equals(t), "text '" + (t.length() > 40 ? t.substring(0, 10) + "..." : t) + "' " + t.getBytes("UTF-8").length + " -> " + Text.pack(t).length + " bytes");
        check(Text.cut("ab\uD83D\uDE97", 5).equals("ab"), "cut does not split an emoji");
        List<Waypoint> wl = new ArrayList<Waypoint>();
        wl.add(new Waypoint("Camp", 41.123456, -87.654321, 3)); wl.add(new Waypoint("Über-Quelle", -12.5, 179.99999, 0));
        List<Waypoint> wg = Waypoint.unpack(Waypoint.pack(wl));
        check(wg.size() == 2 && wg.get(1).name.equals("Über-Quelle") && wg.get(0).life == 3 && Math.abs(wg.get(0).lat - 41.123456) < 1e-5, "waypoint round trip");
        byte[] junk = new byte[40]; for (int q = 0; q < 5000; q++) { r.nextBytes(junk); Waypoint.unpack(junk); Text.unpack(junk, 0); Position.unpack(junk); Header.unpack(junk); }
        check(true, "random bytes never crash the parsers");

        // --- receiver
        final int[] c = new int[4];
        final List<byte[]> got = new ArrayList<byte[]>();
        Receiver.Listener l = new Receiver.Listener() {
            public void onSync() { c[0]++; }
            public void onFrame(Header h, byte[] p, Receiver.Info i) { c[1]++; if (p == null) c[2]++; else got.add(p); }
            public void onHeaderLost() { c[3]++; }
        };
        Receiver rx = new Receiver(l);
        float[] noise = new float[80000];
        long t0 = System.nanoTime();
        int min = 30;
        for (int q = 0; q < min * 6; q++) { for (int i = 0; i < noise.length; i++) noise[i] = 0.2f * (float) r.nextGaussian(); if (q == 0) t0 = System.nanoTime(); rx.feed(noise, 0, noise.length); }
        check(c[1] == 0 && c[3] == 0, min + " minutes of open-squelch noise: " + c[0] + " false syncs, 0 false frames");
        t0 = System.nanoTime(); rx.feed(noise, 0, noise.length);
        System.out.printf("      receiver load on this machine: %.2f%% of one core%n", (System.nanoTime() - t0) / 1e9 / 10 * 100);
        Transmitter tx = new Transmitter();
        for (Mode m : Mode.values()) for (int len : new int[]{0, 1, 12, 60, 300}) {
            Header h = new Header(); h.mode = m; h.len = len; h.src = h.link = "TEST"; h.seq = len;
            byte[] p = new byte[len]; r.nextBytes(p);
            float[] x = tx.build(h, p, 300);
            float pk = 0; for (float v : x) pk = Math.max(pk, Math.abs(v));
            Channel ch = new Channel(); ch.cnrDb = 20; ch.doppler = 0; ch.ppm = 90;
            got.clear(); rx.reset();
            float[] y = ch.run(x, 200, 600, r);
            for (int o = 0; o < y.length; o += 777) rx.feed(y, o, Math.min(777, y.length - o));
            if (!(got.size() == 1 && Arrays.equals(got.get(0), p) && pk <= 1.0001f)) check(false, m + " " + len + " bytes: frames " + got.size());
        }
        check(true, "all modes and lengths decode through the streaming receiver");
        // trailer: cut the head of a slow frame away
        Header h = new Header(); h.mode = Mode.SLOW; h.len = 50; h.src = h.link = "TEST"; h.seq = 77;
        byte[] p = new byte[50]; r.nextBytes(p);
        float[] x = tx.build(h, p, 300);
        for (int i = 0; i < 2400 + Waveform.SYM * 12; i++) x[i] = 0.3f * (float) r.nextGaussian();
        got.clear(); rx.reset(); rx.feed(new float[4000], 0, 4000); rx.feed(x, 0, x.length); rx.feed(new float[16000], 0, 16000);
        check(got.size() == 1 && Arrays.equals(got.get(0), p), "slow frame whose whole header was lost is rescued by the trailer");

        // --- mesh
        MeshSim s = new MeshSim(3, 15, 1);
        s.cnr[0][2] = s.cnr[2][0] = -99;
        s.nodes.get(0).mesh.sendText("hello C", "NODEC", true, s.now);
        s.nodes.get(0).mesh.sendPosition(new Position(41.8, -87.6), "at the truck", s.now);
        s.run(45000);
        check(s.nodes.get(2).count("text NODEA: hello C") == 1, "C hears A's message once, through B");
        check(s.nodes.get(0).count("acked by NODEC") == 1, "A gets C's acknowledgement through B");
        check(s.nodes.get(2).has("at the truck") && s.nodes.get(1).has("at the truck"), "beacon with status text reaches both");
        s = new MeshSim(2, -99, 1); s.nodes.get(0).mesh.sendText("nobody there", "NODEB", true, s.now); s.run(200000);
        check(s.nodes.get(0).has("retry, left -1") && s.nodes.get(0).mesh.stats.txFrames == 4, "gives up after 4 tries when nobody answers");
        s = new MeshSim(5, 20, 2);
        for (MeshSim.Node q : s.nodes) q.mesh.hops = 3;
        s.nodes.get(0).mesh.sendText("to everyone", "", false, s.now); s.run(60000);
        int tot = 0, heard = 0; for (MeshSim.Node q : s.nodes) { tot += q.mesh.stats.txFrames; heard += q.count("to everyone"); }
        check(heard == 4 && tot <= 5, "5 stations, 3 hops: heard once by each, " + tot + " transmissions, no broadcast storm");
        maps();
        book();
        System.out.println(n + " checks passed");
    }

    static void maps() throws Exception {
        check(Math.abs(Geo.lat(Geo.y(41.88)) - 41.88) < 1e-9 && Math.abs(Geo.distance(41.88, -87.63, 42.88, -87.63) - 111195) < 200, "mercator and distance");
        check(Geo.compass(Geo.bearing(41, -87, 41, -86)).equals("E") && Geo.niceLength(730, false) == 500, "bearing and scale bar");
        // a little tile server; one tile is missing, one fails twice
        final int[] hits = new int[2];
        com.sun.net.httpserver.HttpServer srv = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        srv.createContext("/", new com.sun.net.httpserver.HttpHandler() {
            public void handle(com.sun.net.httpserver.HttpExchange e) throws java.io.IOException {
                String p = e.getRequestURI().getPath(); hits[0]++;
                if (!e.getRequestHeaders().getFirst("User-Agent").startsWith("Iris")) hits[1] += 1000;
                if (p.equals("/12/1050/1522.png") && hits[1]++ < 2) { e.sendResponseHeaders(500, -1); e.close(); return; }
                if (p.equals("/12/1051/1522.png")) { e.sendResponseHeaders(404, -1); e.close(); return; }
                byte[] b = new byte[1000]; e.sendResponseHeaders(200, b.length); e.getResponseBody().write(b); e.close();
            }
        });
        srv.start();
        java.io.File dir = java.nio.file.Files.createTempDirectory("tiles").toFile();
        TileStore st = new TileStore(dir, "Iris test");
        String url = "http://127.0.0.1:" + srv.getAddress().getPort() + "/{z}/{x}/{y}.png";
        check(TileSource.problem(url) == null && TileSource.problem("ftp://x") != null, "tile address check");
        TileSource src = TileSource.custom(url, 18);
        TileStore.Area ar = new TileStore.Area();
        ar.name = "Test\tarea"; ar.north = 41.95; ar.south = 41.85; ar.west = -87.75; ar.east = -87.55; ar.minZoom = 10; ar.maxZoom = 13;
        final int[] prog = new int[2];
        boolean ok = st.download(src, ar, new TileStore.Progress() { public void update(int d, int t, int f, long b) { prog[0] = d; prog[1] = t; } });
        check(ok && prog[0] == prog[1] && prog[1] == ar.count() && hits[1] < 1000, "area download of " + prog[1] + " tiles, retries a failing tile");
        int[] in = ar.range(12);
        st.fetch(src, 5, 3, 3, false);
        check(st.read(src.id, 5, 3, 3).length == 1000 && st.read(src.id, 12, in[0], in[1]) != null, "stored tiles can be read back");
        long before = st.bytes();
        TileStore st2 = new TileStore(dir, "Iris test");
        check(st2.bytes() == before && st2.areas().size() == 1 && st2.browsedBytes() == 1000, "sizes and areas survive a restart: " + before + " bytes");
        st2.clearBrowsed();
        check(st2.read(src.id, 5, 3, 3) == null && st2.read(src.id, 12, in[0], in[1]) != null && st2.bytes() == before - 1000, "clearing the cache keeps saved areas");
        st2.deleteArea(st2.areas().get(0));
        check(st2.bytes() == 0 && st2.tiles() == 0, "deleting an area frees its space");
        boolean refused = false;
        try { st2.download(TileSource.BUILT_IN[1], ar, null); } catch (IllegalArgumentException e) { refused = true; }
        check(refused, "area download from OpenStreetMap is refused");
        srv.stop(0);
    }

    static void book() throws Exception {
        java.io.File f = java.io.File.createTempFile("book", ".dat"); f.delete();
        Book b = new Book(f);
        Receiver.Info i = new Receiver.Info(); i.snrDb = 12;
        long t = 1000000000000L;
        Book.Contact c = b.heard("KD9ABC", "RPT1", 1, i, t);
        b.position(c, new Position(41.9, -87.6), "lunch", true, t);
        b.position(c, new Position(41.91, -87.6), "", true, t + 60000);
        check(c.status.isEmpty() && c.track.size() == 2, "a beacon without text clears the old text");
        List<Waypoint> w = new ArrayList<Waypoint>(); w.add(new Waypoint("Short", 1, 1, 1)); w.add(new Waypoint("Long", 1, 1, 0));
        b.waypoints(c, w, t);
        check(b.expire(t + 2 * 3600000, 0) && c.waypoints.size() == 1, "waypoint past its lifetime disappears");
        Book.Message m = new Book.Message(); m.time = t; m.text = "hi"; m.seq = 5; m.state = Book.QUEUED; m.ack = true; b.add(m);
        b.state(5, Book.DELIVERED, -1, 9, "", t + 1); b.state(5, Book.FAILED, -1, Float.NaN, "", t + 2);
        check(m.state == Book.DELIVERED, "a delivered message stays delivered");
        b.save();
        Book g = new Book(f);
        check(g.messages().size() == 1 && g.contact("KD9ABC").pos != null && g.contact("KD9ABC").waypoints.size() == 1, "book survives a restart");
        w.clear(); g.waypoints(g.contact("KD9ABC"), w, t);
        check(g.expire(t + 25 * 3600000L, 24 * 3600000L) && g.contacts().isEmpty(), "contact not heard for a day is dropped");
    }
}
