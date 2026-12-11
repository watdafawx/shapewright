package io.github.watdafawx.shapewright.living.gen;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Upright columns standing on the path: a cell, its lowest block and its highest. Neighbouring columns on a
 * slope reach at least each other's lowest layer, so a stepped wall or railing has no see-through gaps.
 */
public final class Columns {

    public static final class Col {
        public final Cell cell;
        public final int base;
        public int top;

        Col(Cell cell, int base, int top) {
            this.cell = cell;
            this.base = base;
            this.top = top;
        }

        public int x() {
            return cell.x();
        }

        public int z() {
            return cell.z();
        }
    }

    private final Map<Long, Col> cols = new LinkedHashMap<>();

    /** @param height nominal blocks per column, at least 1 */
    public Columns(Collection<Cell> cells, int height, int lift) {
        for (Cell c : cells) {
            int base = c.base() + lift;
            cols.putIfAbsent(c.key(), new Col(c, base, base + height - 1));
        }
        joinSlopes();
    }

    private void joinSlopes() {
        Map<Long, Integer> raise = new LinkedHashMap<>();
        for (Col c : cols.values()) {
            int top = c.top;
            for (Col o : neighbours(c)) top = Math.max(top, o.base);
            raise.put(c.cell.key(), top);
        }
        for (Col c : cols.values()) c.top = raise.get(c.cell.key());
    }

    public Col get(int x, int z) {
        return cols.get(Cell.key(x, z));
    }

    public boolean has(int x, int z) {
        return cols.containsKey(Cell.key(x, z));
    }

    public Collection<Col> all() {
        return cols.values();
    }

    public List<Col> neighbours(Col c) {
        List<Col> out = new ArrayList<>(4);
        for (int[] d : SIDES) {
            Col o = cols.get(Cell.key(c.x() + d[0], c.z() + d[1]));
            if (o != null) out.add(o);
        }
        return out;
    }

    static final int[][] SIDES = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
}
