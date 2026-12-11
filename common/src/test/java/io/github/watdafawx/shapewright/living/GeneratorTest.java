package io.github.watdafawx.shapewright.living;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class GeneratorTest {

    static final ResourceLocation MAT = ResourceLocation.withDefaultNamespace("stone_bricks");

    static BlockPos p(int x, int y, int z) {
        return new BlockPos(x, y, z);
    }

    static List<Spec> everyStyle(List<BlockPos> points) {
        List<Spec> out = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            for (int s = 0; s < kind.styleCount(); s++) out.add(Spec.of(kind, points, MAT).withStyle(s));
        }
        return out;
    }

    static final List<BlockPos> CURVE = List.of(p(0, 64, 0), p(7, 65, 6), p(14, 64, 0), p(20, 66, 9));

    @Test
    void sameSpecSamePlan() {
        for (Spec spec : everyStyle(CURVE)) {
            spec = spec.withOpenings(spec.kind() == Kind.WALL
                    ? List.of(new Opening(Opening.Type.DOOR, 4), new Opening(Opening.Type.ROUND_WINDOW, 12)) : List.of());
            Plan a = Generator.generate(spec), b = Generator.generate(spec);
            assertEquals(new ArrayList<>(a.pieces().entrySet()), new ArrayList<>(b.pieces().entrySet()), spec.toString());
            assertEquals(new ArrayList<>(a.clear()), new ArrayList<>(b.clear()), spec.toString());
        }
    }

    @Test
    void clearNeverOverlapsPieces() {
        for (List<BlockPos> pts : List.of(CURVE, List.of(p(0, 64, 0), p(9, 70, 7)), List.of(p(3, 70, 3), p(-6, 64, 1)))) {
            for (Spec spec : everyStyle(pts)) {
                for (int w = spec.kind().minWidth; w <= spec.kind().maxWidth; w++) {
                    Plan plan = Generator.generate(spec.withWidth(w));
                    for (BlockPos c : plan.clear()) assertFalse(plan.pieces().containsKey(c), spec + " " + c);
                }
            }
        }
    }

    @Test
    void degenerateInputStillBuildsSomething() {
        List<List<BlockPos>> cases = List.of(
                List.of(p(0, 64, 0), p(1, 64, 0)),
                List.of(p(0, 64, 0), p(1, 72, 0)),
                List.of(p(0, 72, 0), p(0, 64, 1)),
                List.of(p(0, 64, 0), p(0, 70, 0)),
                List.of(p(0, 64, 0), p(5, 64, 5), p(0, 64, 0)));
        for (List<BlockPos> pts : cases) {
            for (Spec spec : everyStyle(pts)) {
                for (int h : new int[]{spec.kind().minHeight, spec.kind().maxHeight}) {
                    Plan plan = Generator.generate(spec.withHeight(h));
                    assertFalse(plan.pieces().isEmpty(), spec.withHeight(h).toString());
                }
            }
        }
        assertTrue(Generator.generate(Spec.of(Kind.WALL, List.of(p(0, 0, 0)), MAT)).pieces().isEmpty());
    }

    /** Every cell of a wall or railing's footprint can be reached from every other through shared faces. */
    @Test
    void wallAndFenceFootprintsAreWatertight() {
        List<List<BlockPos>> paths = List.of(CURVE, List.of(p(0, 64, 0), p(13, 64, 7)), List.of(p(0, 64, 0), p(4, 64, 11), p(-8, 64, 14)));
        for (List<BlockPos> pts : paths) {
            for (int s = 0; s < Kind.FENCE.styleCount(); s++) {
                assertConnected(Generator.generate(Spec.of(Kind.FENCE, pts, MAT).withStyle(s)), "fence " + s + " " + pts);
            }
            for (int s = 0; s < Kind.WALL.styleCount(); s++) {
                for (int w = 1; w <= 3; w++) {
                    Spec spec = Spec.of(Kind.WALL, pts, MAT).withStyle(s).withWidth(w).withHeight(5);
                    assertConnected(Generator.generate(spec), "wall " + s + " w" + w + " " + pts);
                }
            }
        }
    }

    /** The cells holding something in the wall's top course or the fence's rail are one 4-connected run. */
    private static void assertConnected(Plan plan, String what) {
        // Footprint of the uppermost rail/course: per column, the cells the build occupies at all
        Set<Long> cells = new HashSet<>();
        for (BlockPos pos : plan.pieces().keySet()) {
            Part part = plan.pieces().get(pos).part();
            if (part == Part.SLAB || part == Part.STAIRS || part == Part.LAMP) continue; // copings, footings, lamps
            cells.add(key(pos.getX(), pos.getZ()));
        }
        assertFalse(cells.isEmpty(), what);
        Set<Long> seen = new HashSet<>();
        ArrayDeque<Long> todo = new ArrayDeque<>();
        Long first = cells.iterator().next();
        todo.add(first);
        seen.add(first);
        while (!todo.isEmpty()) {
            long k = todo.poll();
            int x = (int) (k >> 32), z = (int) k;
            for (long n : new long[]{key(x + 1, z), key(x - 1, z), key(x, z + 1), key(x, z - 1)}) {
                if (cells.contains(n) && seen.add(n)) todo.add(n);
            }
        }
        assertEquals(cells.size(), seen.size(), what + ": footprint splits into pieces joined only at corners");
    }

    static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xffffffffL);
    }

    @Test
    void slopedWallHasNoVerticalGaps() {
        Plan plan = Generator.generate(Spec.of(Kind.FENCE, List.of(p(0, 64, 0), p(3, 72, 0)), MAT).withHeight(1));
        for (int x = 0; x < 3; x++) {
            int topHere = Integer.MIN_VALUE, bottomNext = Integer.MAX_VALUE;
            for (BlockPos pos : plan.pieces().keySet()) {
                if (pos.getX() == x) topHere = Math.max(topHere, pos.getY());
                if (pos.getX() == x + 1) bottomNext = Math.min(bottomNext, pos.getY());
            }
            assertTrue(topHere >= bottomNext, "column " + x + " reaches up to its uphill neighbour");
        }
    }

    @Test
    void bridgeDeckIsFlushWithTheBanks() {
        for (int s = 0; s < Kind.BRIDGE.styleCount(); s++) {
            if (Kind.BRIDGE.style(s).equals("rope")) continue; // sags by design
            Plan plan = Generator.generate(Spec.of(Kind.BRIDGE, List.of(p(0, 64, 0), p(20, 64, 0)), MAT).withStyle(s));
            for (int x = 0; x <= 20; x++) {
                assertEquals(Part.BASE, plan.pieces().get(p(x, 63, 0)).part(), "deck at y-1, x=" + x);
                for (int y = 64; y <= 66; y++) assertTrue(plan.clear().contains(p(x, y, 0)), "headroom x=" + x);
            }
        }
    }

    @Test
    void longestPathIsQuick() {
        List<BlockPos> pts = new ArrayList<>();
        for (int i = 0; i < 16; i++) pts.add(p(i * 10, 64 + i % 3, (i % 2) * 6));
        long t0 = System.nanoTime();
        for (Spec spec : everyStyle(pts)) Generator.generate(spec.withWidth(spec.kind().maxWidth).withHeight(spec.kind().maxHeight));
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertTrue(ms < 5000, "all styles at max size took " + ms + " ms");
    }
}
