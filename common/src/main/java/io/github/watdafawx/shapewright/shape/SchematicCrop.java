package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;

import java.util.HashMap;
import java.util.Map;

/**
 * Crops a schematic to a box. The box is kept as how many blocks are cut off each side of the shape (as it stands
 * after turning), so it does not depend on where the schematic sits. What is left is moved back to the schematic's
 * usual place (centered, on its base), so it builds and exports like a schematic of its own.
 */
public final class SchematicCrop {

    /** Blocks cut from the low and high side of x, y and z: index {@code axis * 2} low, {@code axis * 2 + 1} high. */
    public static final String[] KEYS = {"crop_x0", "crop_x1", "crop_y0", "crop_y1", "crop_z0", "crop_z1"};
    /** Most blocks that can be cut from one side. */
    public static final int MAX = 4096;

    private SchematicCrop() {}

    public static boolean isKey(String key) {
        for (String k : KEYS) if (k.equals(key)) return true;
        return false;
    }

    /** Key of one side: axis 0 x, 1 y, 2 z, and whether it is the high side. */
    public static String key(int axis, boolean high) {
        return KEYS[axis * 2 + (high ? 1 : 0)];
    }

    /** Blocks cut from one side. */
    public static int trim(ShapeParams p, int axis, boolean high) {
        return p.type() == ShapeType.SCHEMATIC ? p.getInt(key(axis, high)) : 0;
    }

    /** Whether any side is cut. */
    public static boolean active(ShapeParams p) {
        if (p.type() != ShapeType.SCHEMATIC) return false;
        for (String k : KEYS) if (p.getInt(k) != 0) return true;
        return false;
    }

    /** The same design with nothing cut. */
    public static ShapeParams cleared(ShapeParams p) {
        ShapeParams out = p;
        for (String k : KEYS) if (out.getInt(k) != 0) out = out.with(k, 0);
        return out;
    }

    /**
     * Keeps the cells inside the box and puts them back at the schematic's usual place: centered across x and z
     * (as a schematic is loaded), and with the same lowest layer as before. A side that is not cut keeps its place.
     * Returns {@code cells} itself when nothing is cut.
     */
    public static <T> Map<Cell, T> apply(Map<Cell, T> cells, ShapeParams p) {
        if (cells.isEmpty() || !active(p)) return cells;
        int[] lo = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] hi = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (Cell c : cells.keySet()) {
            int[] v = {c.x(), c.y(), c.z()};
            for (int a = 0; a < 3; a++) { lo[a] = Math.min(lo[a], v[a]); hi[a] = Math.max(hi[a], v[a]); }
        }
        int[] keepLo = new int[3], keepHi = new int[3];
        for (int a = 0; a < 3; a++) {
            keepLo[a] = lo[a] + trim(p, a, false);
            keepHi[a] = hi[a] - trim(p, a, true);
        }
        Map<Cell, T> kept = new HashMap<>();
        int[] min = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] max = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (Map.Entry<Cell, T> e : cells.entrySet()) {
            Cell c = e.getKey();
            int[] v = {c.x(), c.y(), c.z()};
            boolean inside = true;
            for (int a = 0; a < 3; a++) if (v[a] < keepLo[a] || v[a] > keepHi[a]) { inside = false; break; }
            if (!inside) continue;
            kept.put(c, e.getValue());
            for (int a = 0; a < 3; a++) { min[a] = Math.min(min[a], v[a]); max[a] = Math.max(max[a], v[a]); }
        }
        if (kept.isEmpty()) return kept;
        int[] shift = new int[3];
        for (int a = 0; a < 3; a++) {
            if (trim(p, a, false) == 0 && trim(p, a, true) == 0) continue;
            // Like a schematic on load: x and z centered (lowest block at -(size / 2)), y back on the old base
            shift[a] = a == 1 ? lo[1] - min[1] : -((max[a] - min[a] + 1) / 2) - min[a];
        }
        if (shift[0] == 0 && shift[1] == 0 && shift[2] == 0) return kept;
        Map<Cell, T> moved = new HashMap<>(kept.size() * 2);
        for (Map.Entry<Cell, T> e : kept.entrySet()) {
            Cell c = e.getKey();
            moved.put(new Cell(c.x() + shift[0], c.y() + shift[1], c.z() + shift[2]), e.getValue());
        }
        return moved;
    }
}
