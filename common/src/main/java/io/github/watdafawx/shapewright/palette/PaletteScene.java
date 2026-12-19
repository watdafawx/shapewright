package io.github.watdafawx.shapewright.palette;

import java.util.ArrayList;
import java.util.List;

/**
 * The miniature each palette card draws: a corner of a room (a floor, a back wall and a side wall) with every
 * {@link GenRole} where it would go in a real build. Pure layout; the screen turns each cell into a block model.
 * <ul>
 *   <li>Walls (y 1-4): foundation course at the bottom, trim cornice at the top and trim corner posts, the main block
 *   in between with the secondary speckled through it, an accent window on the back wall and lights at eye height.</li>
 *   <li>Floor (y 0): main and secondary in a checker, trim along the open edges and one light in the middle.</li>
 * </ul>
 */
public final class PaletteScene {

    public static final int WIDTH = 7, DEPTH = 5, HEIGHT = 5;

    /** One block of the miniature. */
    public record Cell(int x, int y, int z, GenRole role) {}

    private static final List<Cell> CELLS = build();

    private PaletteScene() {}

    /** Every block of the miniature (floor first, then the walls from the bottom up). */
    public static List<Cell> cells() {
        return CELLS;
    }

    private static List<Cell> build() {
        List<Cell> out = new ArrayList<>();
        // Floor
        for (int x = 0; x < WIDTH; x++) {
            for (int z = 0; z < DEPTH; z++) {
                GenRole role;
                if (x == 3 && z == 2) role = GenRole.LIGHTING;
                else if (x == WIDTH - 1 || z == DEPTH - 1) role = GenRole.TRIM;
                else role = (x + z) % 2 == 0 ? GenRole.MAIN : GenRole.SECONDARY;
                out.add(new Cell(x, 0, z, role));
            }
        }
        // Back wall (z = 0) and side wall (x = 0, from z = 1)
        for (int y = 1; y < HEIGHT; y++) {
            for (int x = 0; x < WIDTH; x++) out.add(new Cell(x, y, 0, wall(x, y, 0, x == 0 || x == WIDTH - 1, x == 1 || x == WIDTH - 2, x == 3)));
            for (int z = 1; z < DEPTH; z++) out.add(new Cell(0, y, z, wall(0, y, z, z == DEPTH - 1, z == 2, false)));
        }
        return List.copyOf(out);
    }

    /**
     * @param post   a corner post column
     * @param lamp   a column with a light at eye height
     * @param window a column with the accent window
     */
    private static GenRole wall(int x, int y, int z, boolean post, boolean lamp, boolean window) {
        if (y == 1) return GenRole.FOUNDATION;
        if (y == HEIGHT - 1) return GenRole.TRIM;
        if (post) return GenRole.TRIM;
        if (window) return GenRole.ACCENT;
        if (lamp && y == 3) return GenRole.LIGHTING;
        // Secondary speckled through the field, the same way every time
        return Math.floorMod(x * 7 + y * 13 + z * 3, 4) == 0 ? GenRole.SECONDARY : GenRole.MAIN;
    }
}
