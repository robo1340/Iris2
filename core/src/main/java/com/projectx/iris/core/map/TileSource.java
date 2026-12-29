package com.projectx.iris.core.map;

/** A tile server. {z} {x} {y} are replaced in the address; {-y} is the bottom-up (TMS) row. */
public final class TileSource {
    public final String id, name, kind, url, attribution;
    public final int maxZoom;
    /** Whether the operator lets people download whole areas ahead of time. */
    public final boolean offlineAllowed;

    public TileSource(String id, String name, String kind, String url, int maxZoom, boolean offlineAllowed, String attribution) {
        this.id = id; this.name = name; this.kind = kind; this.url = url;
        this.maxZoom = maxZoom; this.offlineAllowed = offlineAllowed; this.attribution = attribution;
    }

    private static final String USGS = "https://basemap.nationalmap.gov/arcgis/rest/services/%s/MapServer/tile/{z}/{y}/{x}";

    public static final TileSource NONE = new TileSource("none", "No background map", "Grid only", "", 22, false, "");

    /**
     * Built-in servers. OpenStreetMap forbids downloading areas in advance (operations.osmfoundation.org/policies/tiles),
     * so that is only offered for the public domain USGS maps and for the user's own server.
     */
    public static final TileSource[] BUILT_IN = {
        NONE,
        new TileSource("osm", "OpenStreetMap", "Streets, worldwide", "https://tile.openstreetmap.org/{z}/{x}/{y}.png", 19, false, "\u00a9 OpenStreetMap contributors"),
        new TileSource("usgs_topo", "USGS Topo", "Topographic, USA", String.format(USGS, "USGSTopo"), 16, true, "USGS The National Map"),
        new TileSource("usgs_img", "USGS Imagery", "Satellite and aerial, USA", String.format(USGS, "USGSImageryOnly"), 16, true, "USGS The National Map: Orthoimagery"),
        new TileSource("usgs_mix", "USGS Imagery + Topo", "Satellite with roads and contours, USA", String.format(USGS, "USGSImageryTopo"), 16, true, "USGS The National Map"),
        new TileSource("usgs_relief", "USGS Shaded Relief", "Terrain, USA", String.format(USGS, "USGSShadedReliefOnly"), 16, true, "USGS The National Map"),
        new TileSource("otm", "OpenTopoMap", "Terrain and trails, worldwide", "https://tile.opentopomap.org/{z}/{x}/{y}.png", 17, false, "\u00a9 OpenStreetMap contributors, SRTM | OpenTopoMap (CC-BY-SA)"),
        new TileSource("s2", "Sentinel-2 cloudless", "Satellite, worldwide", "https://tiles.maps.eox.at/wmts/1.0.0/s2cloudless-2024_3857/default/g/{z}/{y}/{x}.jpg", 14, false, "Sentinel-2 cloudless by EOX (contains modified Copernicus Sentinel data 2024)"),
    };

    /** The user's own server, for example tileserver-gl or mbtileserver. */
    public static TileSource custom(String url, int maxZoom) {
        return new TileSource("own_" + Integer.toHexString(url.hashCode()), "My tile server", "tileserver-gl, mbtileserver, ...", url, maxZoom, true, "");
    }

    /** null when the address is usable, otherwise what is wrong with it. */
    public static String problem(String url) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return "The address must start with http:// or https://";
        if (!url.contains("{z}") || !url.contains("{x}") || !(url.contains("{y}") || url.contains("{-y}"))) return "The address must contain {z}, {x} and {y}";
        return null;
    }

    public String address(int z, int x, int y) {
        return url.replace("{z}", "" + z).replace("{x}", "" + x).replace("{y}", "" + y).replace("{-y}", "" + ((1 << z) - 1 - y));
    }
}
