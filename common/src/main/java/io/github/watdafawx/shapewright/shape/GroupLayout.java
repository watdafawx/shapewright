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
 * Labels: a cell keeps the index of the member part that put it there. Cells a group's modifier, mirror or repeat adds
 * take the label of the cell they come from where it is known (mirror, repeat), else the group's first member.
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

        // The group's modifier stack runs on the members' grid, with the main shape's settings
        if (!group.mods().isEmpty() && !grid.isEmpty()) {
            List<Cell> modded = ShapeMods.applyInBox(grid.keySet(), lo, hi, p, group.mods(), null);
            int first = members.get(0);
            Map<Cell, Integer> next = new HashMap<>(modded.size() * 2);
            for (Cell c : modded) {
                Integer label = grid.get(c);
                next.put(c, label != null ? label : first);
            }
            grid = next;
        }
        grid = ShapeMods.reflectPlanesLabeled(grid, group.mirror());
        if (group.x() != 0 || group.y() != 0 || group.z() != 0) {
            Map<Cell, Integer> moved = new HashMap<>(grid.size() * 2);
            for (Map.Entry<Cell, Integer> e : grid.entrySet()) {
                Cell c = e.getKey();
                moved.put(new Cell(c.x() + group.x(), c.y() + group.y(), c.z() + group.z()), e.getValue());
            }
            grid = moved;
        }
        return ShapeGenerator.repeatAroundLabeled(grid, group.repeat(), axis, pivot);
    }
}
