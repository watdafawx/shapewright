package io.github.watdafawx.shapewright.webbridge;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The block catalog read from the game: one entry per block plus the 16x16 sprite tiles they point at.
 * Pure data; {@link #view} derives the JSON and the atlas PNG (off the game thread).
 */
public final class CatalogData {

    /** One block. {@code top/side/bottom} index {@link CatalogData#tiles}, -1 for none. */
    public record Entry(String id, String name, int color, boolean cube, boolean full, boolean tint, boolean solid,
                        boolean technical, int top, int side, int bottom,
                        Map<String, List<String>> props, String def) {

        boolean vanilla() {
            return id.startsWith("minecraft:");
        }
    }

    /** The response for one {@code all} flag: blocks JSON and the matching atlas. */
    public static final class View {
        public final int blockCount;
        public final int tileCount;
        public final byte[] blocksJson;
        private final TilePacker packer;
        private byte[] png;

        View(int blockCount, byte[] blocksJson, TilePacker packer) {
            this.blockCount = blockCount;
            this.tileCount = packer.count();
            this.blocksJson = blocksJson;
            this.packer = packer;
        }

        public int atlasWidth() { return packer.width(); }
        public int atlasHeight() { return packer.height(); }

        public synchronized byte[] atlasPng() {
            if (png == null) png = packer.png();
            return png;
        }
    }

    private final List<Entry> blocks; // sorted by id
    private final List<int[]> tiles;
    private final View[] views = new View[2];

    public CatalogData(List<Entry> blocks, List<int[]> tiles) {
        List<Entry> sorted = new ArrayList<>(blocks);
        sorted.sort((a, b) -> a.id().compareTo(b.id()));
        this.blocks = List.copyOf(sorted);
        this.tiles = List.copyOf(tiles);
    }

    public List<Entry> blocks() {
        return blocks;
    }

    /** Blocks (and atlas) for non-vanilla namespaces only, or everything with {@code all}. */
    public synchronized View view(boolean all) {
        int slot = all ? 1 : 0;
        if (views[slot] == null) views[slot] = build(all);
        return views[slot];
    }

    private View build(boolean all) {
        TilePacker packer = new TilePacker();
        Map<Integer, Integer> remap = new HashMap<>();
        JsonArray arr = new JsonArray();
        for (Entry e : blocks) {
            if (!all && e.vanilla()) continue;
            arr.add(toJson(e, tile(e.top(), packer, remap), tile(e.side(), packer, remap), tile(e.bottom(), packer, remap)));
        }
        JsonObject root = new JsonObject();
        root.addProperty("bridge", 1);
        root.add("blocks", arr);
        return new View(arr.size(), root.toString().getBytes(StandardCharsets.UTF_8), packer);
    }

    private int tile(int catalogIndex, TilePacker packer, Map<Integer, Integer> remap) {
        if (catalogIndex < 0 || catalogIndex >= tiles.size()) return -1;
        return remap.computeIfAbsent(catalogIndex, i -> packer.add(tiles.get(i)));
    }

    private static JsonObject toJson(Entry e, int top, int side, int bottom) {
        JsonObject o = new JsonObject();
        o.addProperty("id", e.id());
        o.addProperty("name", e.name());
        o.addProperty("color", Pixels.hex(e.color()));
        o.addProperty("cube", e.cube());
        o.addProperty("full", e.full());
        o.addProperty("tint", e.tint());
        o.addProperty("solid", e.solid());
        if (e.technical()) o.addProperty("technical", true);
        o.addProperty("top", top);
        o.addProperty("side", side);
        o.addProperty("bottom", bottom);
        JsonObject props = new JsonObject();
        for (var p : new LinkedHashMap<>(e.props()).entrySet()) {
            JsonArray values = new JsonArray();
            for (String v : p.getValue()) values.add(v);
            props.add(p.getKey(), values);
        }
        o.add("props", props);
        o.addProperty("default", e.def());
        return o;
    }
}
