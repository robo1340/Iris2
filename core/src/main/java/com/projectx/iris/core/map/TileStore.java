package com.projectx.iris.core.map;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Tiles on disk: one file per tile. Tiles inside a saved area are kept until the area is deleted; everything else is a
 * cache that is trimmed, oldest first, when it outgrows its limit.
 */
public final class TileStore {
    /** An area the user downloaded for offline use. */
    public static final class Area {
        public String name, source;
        public double north, south, east, west;
        public int minZoom, maxZoom;
        public long time, bytes;
        public int tiles;

        public boolean contains(String src, int z, int x, int y) {
            if (!src.equals(source) || z < minZoom || z > maxZoom) return false;
            int[] r = range(z);
            return x >= r[0] && x <= r[2] && y >= r[1] && y <= r[3];
        }

        /** {x0, y0, x1, y1} inclusive. */
        public int[] range(int z) {
            int n = 1 << z;
            return new int[]{clamp(Geo.x(west) * n, n), clamp(Geo.y(north) * n, n), clamp(Geo.x(east) * n, n), clamp(Geo.y(south) * n, n)};
        }
        private static int clamp(double v, int n) { return Math.max(0, Math.min(n - 1, (int) Math.floor(v))); }

        public long count() {
            long c = 0;
            for (int z = minZoom; z <= maxZoom; z++) { int[] r = range(z); c += (r[2] - r[0] + 1L) * (r[3] - r[1] + 1L); }
            return c;
        }
    }

    public interface Progress { void update(int done, int total, int failed, long bytes); }

    private final File root;
    private final String agent;
    private final Map<String, long[]> use = new HashMap<String, long[]>(); // source -> {bytes, tiles}
    private final List<Area> areas = new ArrayList<Area>();
    public volatile long limitBytes = 200L << 20;
    /** When false, tiles are only stored as part of a saved area. */
    public volatile boolean keepBrowsed = true;
    private static final long REFRESH_MS = 30L * 86400000;

    public TileStore(File root, String userAgent) {
        this.root = root; agent = userAgent;
        root.mkdirs();
        loadAreas();
        File[] src = root.listFiles();
        if (src != null) for (File s : src) if (s.isDirectory()) use.put(s.getName(), walk(s));
    }

    private static long[] walk(File d) {
        long[] r = new long[2];
        File[] l = d.listFiles();
        if (l != null) for (File f : l) {
            if (f.isDirectory()) { long[] q = walk(f); r[0] += q[0]; r[1] += q[1]; }
            else { r[0] += f.length(); r[1]++; }
        }
        return r;
    }

    private File file(String src, int z, int x, int y) { return new File(root, src + "/" + z + "/" + x + "/" + y); }

    /** Reads a stored tile, or null. */
    public byte[] read(String src, int z, int x, int y) {
        File f = file(src, z, x, y);
        if (!f.exists()) return null;
        try {
            InputStream i = new FileInputStream(f);
            try { return all(i); } finally { i.close(); }
        } catch (IOException e) { return null; }
    }

    /** True when a stored tile is old enough to ask the server for a newer one. */
    public boolean outdated(String src, int z, int x, int y) {
        File f = file(src, z, x, y);
        return !f.exists() || System.currentTimeMillis() - f.lastModified() > REFRESH_MS;
    }

    /** Downloads a tile and stores it if the settings say so. Returns null for "server has no such tile" or "unchanged". */
    public byte[] fetch(TileSource s, int z, int x, int y, boolean forArea) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(s.address(z, x, y)).openConnection();
        File f = file(s.id, z, x, y);
        try {
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", agent);
            if (f.exists()) c.setIfModifiedSince(f.lastModified());
            int code = c.getResponseCode();
            if (code == 304) { f.setLastModified(System.currentTimeMillis()); return null; }
            if (code == 404 || code == 204) return null;
            if (code != 200) throw new IOException("HTTP " + code);
            byte[] d = all(c.getInputStream());
            if (d.length == 0) return null;
            if (forArea || keepBrowsed) write(s.id, z, x, y, d);
            return d;
        } finally {
            c.disconnect();
        }
    }

    void write(String src, int z, int x, int y, byte[] d) throws IOException {
        File f = file(src, z, x, y), t = new File(f.getPath() + ".tmp" + Thread.currentThread().getId());
        f.getParentFile().mkdirs();
        FileOutputStream o = new FileOutputStream(t);
        try { o.write(d); } finally { o.close(); }
        synchronized (this) {
            long old = f.exists() ? f.length() : -1;
            if (!t.renameTo(f)) { f.delete(); if (!t.renameTo(f)) { t.delete(); throw new IOException("cannot store tile"); } }
            long[] u = use.get(src);
            if (u == null) use.put(src, u = new long[2]);
            u[0] += d.length - Math.max(0, old);
            if (old < 0) u[1]++;
        }
    }

    private static byte[] all(InputStream i) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream(32768);
        byte[] b = new byte[8192];
        for (int n; (n = i.read(b)) > 0; ) { o.write(b, 0, n); if (o.size() > 5 << 20) throw new IOException("tile too large"); }
        return o.toByteArray();
    }

    public synchronized long bytes() { long t = 0; for (long[] u : use.values()) t += u[0]; return t; }
    public synchronized long bytes(String src) { long[] u = use.get(src); return u == null ? 0 : u[0]; }
    public synchronized long tiles() { long t = 0; for (long[] u : use.values()) t += u[1]; return t; }

    /** Average size of a stored tile of this source; a typical value while too few are known. */
    public synchronized long averageTile(String src) {
        long[] u = use.get(src);
        return u == null || u[1] < 20 ? 20000 : u[0] / u[1];
    }

    private synchronized boolean pinned(String src, int z, int x, int y) {
        for (Area a : areas) if (a.contains(src, z, x, y)) return true;
        return false;
    }

    /** Deletes the oldest browsed tiles until the cache fits its limit. Slow; call from a background thread. */
    public void trim() { if (browsedBytes() > limitBytes) purge(limitBytes * 9 / 10, null); }

    /** Bytes used by tiles that belong to no saved area. */
    public long browsedBytes() {
        long s = 0;
        for (Object[] t : loose(null)) s += (Long) t[1];
        return s;
    }

    /** Deletes every browsed tile, saved areas stay. */
    public void clearBrowsed() { purge(0, null); }

    /** Deletes everything, saved areas included. */
    public void clearAll() {
        synchronized (this) { areas.clear(); saveAreas(); }
        purge(0, null);
    }

    private List<Object[]> loose(String only) {
        List<Object[]> l = new ArrayList<Object[]>();
        for (File s : list(root)) if (s.isDirectory() && (only == null || only.equals(s.getName())))
            for (File z : list(s)) for (File x : list(z)) for (File y : list(x)) {
                int a, b, c;
                try { a = Integer.parseInt(z.getName()); b = Integer.parseInt(x.getName()); c = Integer.parseInt(y.getName()); }
                catch (NumberFormatException e) { continue; } // a temporary file
                if (!pinned(s.getName(), a, b, c)) l.add(new Object[]{y, y.length(), y.lastModified(), s.getName()});
            }
        return l;
    }

    private static File[] list(File d) { File[] l = d.listFiles(); return l == null ? new File[0] : l; }

    private void purge(long target, String only) {
        List<Object[]> l = loose(only);
        long sum = 0;
        for (Object[] t : l) sum += (Long) t[1];
        Collections.sort(l, new Comparator<Object[]>() {
            @Override public int compare(Object[] a, Object[] b) { return ((Long) a[2]).compareTo((Long) b[2]); }
        });
        for (Object[] t : l) {
            if (sum <= target) break;
            File f = (File) t[0];
            synchronized (this) {
                if (!f.delete()) continue;
                long[] u = use.get((String) t[3]);
                if (u != null) { u[0] -= (Long) t[1]; u[1]--; }
            }
            sum -= (Long) t[1];
            f.getParentFile().delete(); // only succeeds when empty
        }
    }

    public synchronized List<Area> areas() { return new ArrayList<Area>(areas); }

    /** Forgets an area and deletes its tiles unless another area needs them. */
    public void deleteArea(Area a) {
        synchronized (this) { if (!areas.remove(a)) return; saveAreas(); }
        for (int z = a.minZoom; z <= a.maxZoom; z++) {
            int[] r = a.range(z);
            for (int x = r[0]; x <= r[2]; x++) for (int y = r[1]; y <= r[3]; y++) {
                if (pinned(a.source, z, x, y)) continue;
                File f = file(a.source, z, x, y);
                long n = f.length();
                synchronized (this) {
                    if (!f.delete()) continue;
                    long[] u = use.get(a.source);
                    if (u != null) { u[0] -= n; u[1]--; }
                }
                f.getParentFile().delete();
            }
        }
    }

    /**
     * Downloads an area, skipping tiles that are already there. Blocks until finished or the thread is interrupted.
     * Whatever was loaded is kept and registered, so an interrupted download can simply be started again.
     * @return true when every tile is present
     */
    public boolean download(final TileSource s, Area a, Progress p) {
        if (!s.offlineAllowed) throw new IllegalArgumentException("source does not permit downloading areas");
        int total = (int) a.count(), done = 0, failed = 0;
        long bytes = 0;
        a.source = s.id;
        a.time = System.currentTimeMillis();
        synchronized (this) { if (!areas.contains(a)) areas.add(a); }
        boolean stop = false;
        for (int z = a.minZoom; z <= a.maxZoom && !stop; z++) {
            int[] r = a.range(z);
            for (int x = r[0]; x <= r[2] && !stop; x++) for (int y = r[1]; y <= r[3]; y++) {
                if (Thread.currentThread().isInterrupted()) { stop = true; break; }
                File f = file(s.id, z, x, y);
                if (!f.exists()) {
                    boolean ok = false;
                    for (int t = 0; t < 3 && !ok; t++) {
                        try { fetch(s, z, x, y, true); ok = true; }
                        catch (IOException e) {
                            try { Thread.sleep(500 << t); } catch (InterruptedException q) { Thread.currentThread().interrupt(); break; }
                        }
                    }
                    if (!ok) failed++;
                }
                if (f.exists()) { bytes += f.length(); a.tiles = done + 1 - failed; }
                a.bytes = bytes;
                p.update(++done, total, failed, bytes);
                if (failed > 20 && failed > done / 2) { stop = true; break; } // no connection
            }
        }
        synchronized (this) {
            if (a.tiles == 0) areas.remove(a);
            saveAreas();
        }
        return !stop && failed == 0;
    }

    private void saveAreas() {
        try {
            File t = new File(root, "areas.tmp");
            Writer w = new OutputStreamWriter(new FileOutputStream(t), "UTF-8");
            try {
                for (Area a : areas) w.write(a.name.replaceAll("[\\t\\n]", " ") + "\t" + a.source + "\t" + a.north + "\t" + a.south + "\t" + a.east + "\t" + a.west
                    + "\t" + a.minZoom + "\t" + a.maxZoom + "\t" + a.time + "\t" + a.bytes + "\t" + a.tiles + "\n");
            } finally { w.close(); }
            File f = new File(root, "areas.txt");
            if (!t.renameTo(f)) { f.delete(); t.renameTo(f); }
        } catch (IOException e) { /* storage full: the list stays valid in memory */ }
    }

    private void loadAreas() {
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(new File(root, "areas.txt")), "UTF-8"));
            try {
                for (String l; (l = r.readLine()) != null; ) {
                    String[] f = l.split("\t");
                    if (f.length < 11) continue;
                    Area a = new Area();
                    a.name = f[0]; a.source = f[1];
                    a.north = Double.parseDouble(f[2]); a.south = Double.parseDouble(f[3]); a.east = Double.parseDouble(f[4]); a.west = Double.parseDouble(f[5]);
                    a.minZoom = Integer.parseInt(f[6]); a.maxZoom = Integer.parseInt(f[7]);
                    a.time = Long.parseLong(f[8]); a.bytes = Long.parseLong(f[9]); a.tiles = Integer.parseInt(f[10]);
                    areas.add(a);
                }
            } finally { r.close(); }
        } catch (IOException e) { /* first start */ }
    }
}
