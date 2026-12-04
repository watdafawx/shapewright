package io.github.watdafawx.shapewright.webbridge;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Packs 16x16 tiles into an atlas, 32 per row, giving identical tiles one index. Pure Java. */
public final class TilePacker {

    public static final int TILE = 16;
    public static final int COLS = 32;

    private final List<int[]> tiles = new ArrayList<>();
    private final Map<Key, Integer> index = new HashMap<>();

    /** Wraps a pixel array so equal content compares equal. */
    private record Key(int[] px) {
        @Override public boolean equals(Object o) { return o instanceof Key k && Arrays.equals(px, k.px); }
        @Override public int hashCode() { return Arrays.hashCode(px); }
    }

    /** The index of this 16x16 tile (0xAARRGGBB, 256 pixels), adding it unless an identical one exists. */
    public int add(int[] tile) {
        if (tile.length != TILE * TILE) throw new IllegalArgumentException("tile must be 16x16");
        return index.computeIfAbsent(new Key(tile.clone()), k -> {
            tiles.add(k.px);
            return tiles.size() - 1;
        });
    }

    public int count() {
        return tiles.size();
    }

    public int width() {
        return COLS * TILE;
    }

    /** Rows needed (at least 1). */
    public int rows() {
        return Math.max(1, (tiles.size() + COLS - 1) / COLS);
    }

    public int height() {
        return rows() * TILE;
    }

    /** The atlas pixels, {@link #width()} x {@link #height()}; unused cells are transparent. */
    public int[] pixels() {
        int w = width(), h = height();
        int[] out = new int[w * h];
        for (int i = 0; i < tiles.size(); i++) {
            int[] t = tiles.get(i);
            int ox = (i % COLS) * TILE, oy = (i / COLS) * TILE;
            for (int y = 0; y < TILE; y++) System.arraycopy(t, y * TILE, out, (oy + y) * w + ox, TILE);
        }
        return out;
    }

    public byte[] png() {
        return Pixels.encodePng(pixels(), width(), height());
    }
}
