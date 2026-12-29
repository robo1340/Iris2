package com.projectx.iris.app;

/** Station colors: the same station has the same color in the lists, on the map and in OsmAnd. */
final class Palette {
    private Palette() {}
    private static final int[] C = {0xff3f8fd6, 0xffd6574a, 0xff3e9e63, 0xffb8783a, 0xffc05aa8, 0xff7a6fd0, 0xff2f9fa3, 0xffa08a1e, 0xff6d8a3a, 0xffcf6f8c};
    private static final String[] NAMES = {"blue", "red", "green", "brown", "pink", "purple", "lightblue", "yellow", "lightgreen", "pink"};
    private static final java.util.Map<String, Integer> USED = new java.util.HashMap<String, Integer>();

    /** The color follows from the callsign, unless another station already has that one and there is a free one. */
    private static synchronized int index(String call) {
        Integer i = USED.get(call);
        if (i != null) return i;
        int h = 7;
        for (int k = 0; k < call.length(); k++) h = h * 31 + call.charAt(k);
        h = ((h ^ h >>> 9) & 0x7fffffff) % C.length;
        for (int k = 0; k < C.length && USED.containsValue(h); k++) h = (h + 3) % C.length;
        USED.put(call, h);
        return h;
    }
    static int color(String call) { return C[index(call)]; }
    static String name(String call) { return NAMES[index(call)]; }
}
