package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Builds one {@link ShapeParams.Group} the way the web editor's layout() does (web/src/gen/index.ts): the member parts,
 * each placed as on its own (turn, offset, mirror, repeat), combine with each other by their own operations into one
 * grid; that grid gets the group's modifiers, its mirror, its offset and its repeat around the main shape's axis.
 * {@link ShapeGenerator} then combines the result into the build with the group's operation.
 * <p>
 * Labels: a cell keeps the index of the member part that put it there. When the group's modifiers, mirror or repeat
 * change the grid, each member's own cells go through the same steps and the result cells go back to that member
 * (later members win); cells no member's cells reach are labeled {@link ShapeGenerator#MAIN}.
 */
final class GroupLayout {

    private GroupLayout() {}

    /** The group's cells, labelled by member part index. Empty for a hidden group or one with no cells. */
    static Map<Cell, Integer> build(ShapeParams p, ShapeParams.Group group, Function<String, List<Cell>> schematics,
                                    int axis, double[] pivot) {
        Map<Cell, Integer> grid = new HashMap<>();
        if (group.hidden()) return grid;
        List<Integer> members = new ArrayList<>();
        for (int j = 0; j < p.parts().size(); j++) if (group.id().equals(p.parts().get(j).group())) members.add(j);
        if (members.isEmpty()) return grid;

        // The group's box: its UNITE / EXCLUDE members (the only ones that can add cells)
        int[] lo = null, hi = null;
        List<Set<Cell>> placed = new ArrayList<>();
        for (int j : members) {
            ShapeParams.Part part = p.parts().get(j);
            Set<Cell> cells = part.shape().hidden() ? null : ShapeGenerator.placedPart(part, schematics, axis, pivot);
            placed.add(cells);
            if (cells == null || cells.isEmpty()) continue;
            if (part.operation() != ShapeParams.Operation.UNITE && part.operation() != ShapeParams.Operation.EXCLUDE) continue;
            for (Cell c : cells) {
                if (lo == null) {
                    lo = new int[]{c.x(), c.y(), c.z()};
                    hi = new int[]{c.x(), c.y(), c.z()};
                }
                lo[0] = Math.min(lo[0], c.x()); hi[0] = Math.max(hi[0], c.x());
                lo[1] = Math.min(lo[1], c.y()); hi[1] = Math.max(hi[1], c.y());
                lo[2] = Math.min(lo[2], c.z()); hi[2] = Math.max(hi[2], c.z());
            }
        }
        if (lo == null) return grid;

        // Members combine with each other by their own operations, in order
        for (int n = 0; n < members.size(); n++) {
            Set<Cell> cells = placed.get(n);
            if (cells == null) continue;
            int label = members.get(n);
            switch (p.parts().get(label).operation()) {
                case UNITE -> { for (Cell c : cells) grid.put(c, label); }
                case SUBTRACT -> grid.keySet().removeAll(cells);
                case INTERSECT -> grid.keySet().retainAll(cells);
                case EXCLUDE -> {
                    for (Cell c : cells) if (grid.remove(c) == null) grid.put(c, label);
                }
            }
        }

        // The group's modifiers, mirror, offset and repeat, then each member's own cells through the same steps
        boolean modsListed = !group.mods().isEmpty();
        boolean mirrored = group.mirror() != null && !group.mirror().isEmpty();
        boolean repeated = group.repeat() > 1;
        boolean effective = group.mods().stream().anyMatch(ShapeMods.Modifier::on) || mirrored || repeated;
        Map<Cell, Integer> source = grid;
        if (effective) {
            // those steps drop which part a cell came from: the whole result starts as the main shape's cells
            grid = new HashMap<>();
            for (Cell c : transform(source.keySet(), lo, hi, p, group, axis, pivot)) grid.put(c, ShapeGenerator.MAIN);
        } else {
            grid = new HashMap<>(source.size() * 2);
            for (Map.Entry<Cell, Integer> e : source.entrySet()) {
                Cell c = e.getKey();
                grid.put(new Cell(c.x() + group.x(), c.y() + group.y(), c.z() + group.z()), e.getValue());
            }
        }
        // each member's cells take the same steps and the result cells go back to that member (later members win),
        // so parts keep their blocks (web layout(): LAYER_LIMIT voxels of the group's box)
        long volume = (long) (hi[0] - lo[0] + 1) * (hi[1] - lo[1] + 1) * (hi[2] - lo[2] + 1);
        if ((modsListed || mirrored || repeated) && volume <= LAYER_LIMIT) {
            for (int n = 0; n < members.size(); n++) {
                if (placed.get(n) == null) continue;
                int label = members.get(n);
                Set<Cell> layer = new java.util.HashSet<>();
                for (Map.Entry<Cell, Integer> e : source.entrySet()) if (e.getValue() == label) layer.add(e.getKey());
                if (layer.isEmpty()) continue;
                for (Cell c : transform(layer, lo, hi, p, group, axis, pivot)) if (grid.containsKey(c)) grid.put(c, label);
            }
        }
        return grid;
    }

    /** Largest group box (voxels) whose members get their blocks back after the group's modifiers, mirror and repeat. */
    private static final long LAYER_LIMIT = 4_000_000L;

    /** The cells through the group's modifiers (in the box lo..hi), mirror, offset and repeat. */
    private static Set<Cell> transform(Set<Cell> cells, int[] lo, int[] hi, ShapeParams p, ShapeParams.Group group,
                                       int axis, double[] pivot) {
        java.util.Collection<Cell> t = cells;
        if (!group.mods().isEmpty() && !cells.isEmpty()) t = ShapeMods.applyInBox(cells, lo, hi, p, group.mods(), null);
        Set<Cell> r = ShapeMods.reflectPlanes(t, group.mirror());
        if (group.x() != 0 || group.y() != 0 || group.z() != 0) {
            Set<Cell> moved = new java.util.HashSet<>(r.size() * 2);
            for (Cell c : r) moved.add(new Cell(c.x() + group.x(), c.y() + group.y(), c.z() + group.z()));
            r = moved;
        }
        return ShapeGenerator.repeatAround(r, group.repeat(), axis, pivot);
    }
}
