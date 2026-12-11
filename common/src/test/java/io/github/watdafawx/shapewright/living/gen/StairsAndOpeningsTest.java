package io.github.watdafawx.shapewright.living.gen;

import io.github.watdafawx.shapewright.living.Generator;
import io.github.watdafawx.shapewright.living.Kind;
import io.github.watdafawx.shapewright.living.Opening;
import io.github.watdafawx.shapewright.living.Part;
import io.github.watdafawx.shapewright.living.Piece;
import io.github.watdafawx.shapewright.living.Plan;
import io.github.watdafawx.shapewright.living.Spec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class StairsAndOpeningsTest {

    static final ResourceLocation MAT = ResourceLocation.withDefaultNamespace("stone_bricks");

    static BlockPos p(int x, int y, int z) {
        return new BlockPos(x, y, z);
    }

    /** Walks the centre line step by step: never more than a stair's rise, stairs face the way up. */
    private static void assertWalkable(List<BlockPos> pts, boolean reachesTop) {
        int foot = Math.min(pts.getFirst().getY(), pts.getLast().getY());
        int top = Math.max(pts.getFirst().getY(), pts.getLast().getY());
        List<BlockPos> up = pts.getFirst().getY() <= pts.getLast().getY() ? pts : pts.reversed();
        List<Stairs.Step> steps = Stairs.steps(new Track(up, 3), top - foot);
        for (int s = 0; s < Kind.STAIRS.styleCount(); s++) {
            Plan plan = Generator.generate(Spec.of(Kind.STAIRS, pts, MAT).withStyle(s));
            int prev = 0;
            for (int k = 0; k < steps.size(); k++) {
                Stairs.Step st = steps.get(k);
                int half = st.half();
                assertTrue(half - prev >= 0 && half - prev <= 2, "rise per column " + (half - prev));
                int x = st.cell().x(), z = st.cell().z();
                Piece piece;
                if (half == 0) piece = plan.pieces().get(p(x, foot - 1, z));
                else if (half % 2 == 1) piece = plan.pieces().get(p(x, foot + (half - 1) / 2, z));
                else piece = plan.pieces().get(p(x, foot + half / 2 - 1, z));
                assertNotNull(piece, "tread at step " + k + " style " + s);
                if (half % 2 == 1) assertTrue(piece.part() == Part.SLAB || piece.part() == Part.RUNNER_SLAB);
                if (half - prev == 2) {
                    // A whole block up: must be a stair facing from the previous column
                    assertTrue(piece.part() == Part.STAIRS || piece.part() == Part.RUNNER_STAIRS, "stair at " + k);
                    assertFalse(piece.top());
                    if (k > 0) {
                        BlockPos a = new BlockPos(steps.get(k - 1).cell().x(), 0, steps.get(k - 1).cell().z());
                        Direction d = Track.snap(x - a.getX(), z - a.getZ());
                        assertEquals(d, piece.facing(), "faces uphill at " + k);
                    }
                }
                // Headroom over the tread
                int tread = half == 0 ? foot - 1 : half % 2 == 1 ? foot + (half - 1) / 2 : foot + half / 2 - 1;
                for (int y = tread + 1; y <= tread + 3; y++) {
                    assertTrue(plan.clear().contains(p(x, y, z)), "headroom at " + p(x, y, z) + " style " + s);
                }
                prev = half;
            }
            if (reachesTop) {
                Stairs.Step last = steps.getLast();
                assertEquals(2 * (top - foot), last.half());
                assertNotNull(plan.pieces().get(p(last.cell().x(), top - 1, last.cell().z())), "top step at topY-1");
                assertNull(plan.pieces().get(p(last.cell().x(), top, last.cell().z())), "nothing on the top step");
            }
        }
    }

    @Test
    void gentleStairsUseHalfSteps() {
        assertWalkable(List.of(p(0, 64, 0), p(16, 68, 0)), true);
    }

    @Test
    void steepStairsAreOneToOne() {
        assertWalkable(List.of(p(0, 64, 0), p(6, 70, 0)), true);
        assertWalkable(List.of(p(0, 64, 0), p(9, 70, 2)), true);
    }

    @Test
    void eitherEndCanBeHigher() {
        assertWalkable(List.of(p(10, 71, 4), p(0, 64, 0)), true);
        Plan a = Generator.generate(Spec.of(Kind.STAIRS, List.of(p(0, 64, 0), p(10, 70, 0)), MAT));
        Plan b = Generator.generate(Spec.of(Kind.STAIRS, List.of(p(10, 70, 0), p(0, 64, 0)), MAT));
        assertEquals(a.pieces(), b.pieces());
    }

    @Test
    void curvedAndTooShortStairs() {
        assertWalkable(List.of(p(0, 64, 0), p(6, 68, 5), p(1, 73, 10)), true);
        // Far too short for the rise: 1:1 as far as it goes, never more than one block per column
        assertWalkable(List.of(p(0, 64, 0), p(2, 75, 0)), false);
    }

    @Test
    void stairsCutHeadroomThroughAFloor() {
        Plan plan = Generator.generate(Spec.of(Kind.STAIRS, List.of(p(0, 64, 0), p(6, 70, 0)), MAT));
        // Just below the top, the headroom reaches the level above the landing
        assertTrue(plan.clear().contains(p(5, 70, 0)));
        assertTrue(plan.clear().contains(p(5, 71, 0)));
    }

    @Test
    void openingsCutThroughACurvedWall() {
        List<BlockPos> pts = List.of(p(0, 64, 0), p(8, 64, 7), p(16, 64, 0));
        for (int style = 0; style < Kind.WALL.styleCount(); style++) {
            for (Opening.Type type : Opening.Type.values()) {
                for (float at : new float[]{4.3f, 8f, 11.6f}) {
                    Spec spec = Spec.of(Kind.WALL, pts, MAT).withStyle(style).withHeight(6).withOpenings(List.of(new Opening(type, at)));
                    if (Kind.WALL.style(style).equals("colonnade")) continue; // moves openings into its bays; checked below
                    checkOpening(spec, type, at);
                }
            }
        }
        // Colonnade: an opening walls up its bay and still cuts through
        Spec col = Spec.of(Kind.WALL, pts, MAT).withStyle(3).withHeight(6).withOpenings(List.of(new Opening(Opening.Type.DOOR, 9)));
        Plan plan = Generator.generate(col);
        assertTrue(plan.pieces().values().stream().anyMatch(piece -> piece.part() == Part.DOOR));
    }

    private static void checkOpening(Spec spec, Opening.Type type, float at) {
        Plan plan = Generator.generate(spec);
        Track t = new Track(spec.points(), 3);
        List<Cell> centre = t.raster(0);
        int[] run = Openings.run(centre, at, type.width);
        int h = spec.height();
        Set<Long> runCells = new HashSet<>();
        for (int i = run[0]; i <= run[1]; i++) {
            Cell cell = centre.get(i);
            runCells.add(key(cell.x(), cell.z()));
            int base = cell.base();
            // The top course always survives
            assertNotNull(plan.pieces().get(p(cell.x(), base + h - 1, cell.z())), "top course over opening " + spec);
            // Nothing solid left in the opening's middle row
            Piece mid = plan.pieces().get(p(cell.x(), base + type.sill, cell.z()));
            assertTrue(mid == null || mid.part() == Part.PANE || mid.part() == Part.DOOR
                    || mid.part() == Part.STAIRS, type + " leaves " + mid + " in " + spec);
        }
        // Passable in plan view through the opening's bottom row (glass and doors count as see-through)
        if (type == Opening.Type.DOOR || type == Opening.Type.ARCHWAY || type == Opening.Type.WINDOW) {
            Cell mid = centre.get(run[2]);
            int y = mid.base() + type.sill;
            Direction left = t.across(mid, 1);
            BlockPos a = p(mid.x() + 2 * left.getStepX(), y, mid.z() + 2 * left.getStepZ());
            BlockPos b = p(mid.x() - 2 * left.getStepX(), y, mid.z() - 2 * left.getStepZ());
            assertTrue(reach(plan.pieces(), a, b, mid, runCells), type + " at " + at + " does not go through " + spec);
        }
    }

    /** Flood fill at one level, near the opening, through empty cells, panes and doors. */
    private static boolean reach(Map<BlockPos, Piece> pieces, BlockPos from, BlockPos to, Cell mid, Set<Long> run) {
        ArrayDeque<BlockPos> todo = new ArrayDeque<>();
        Set<BlockPos> seen = new HashSet<>();
        todo.add(from);
        seen.add(from);
        while (!todo.isEmpty()) {
            BlockPos q = todo.poll();
            if (q.equals(to)) return true;
            for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockPos n = q.relative(d);
                if (Math.abs(n.getX() - mid.x()) > 3 || Math.abs(n.getZ() - mid.z()) > 3 || !seen.add(n)) continue;
                Piece piece = pieces.get(n);
                boolean open = piece == null || piece.part() == Part.PANE || piece.part() == Part.DOOR
                        || (piece.part() == Part.SLAB && !run.contains(key(n.getX(), n.getZ())));
                if (open) todo.add(n);
            }
        }
        return false;
    }

    static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xffffffffL);
    }
}
