package io.github.watdafawx.shapewright.editor.brush;

import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.Mix;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SculptTest {

    private static BrushSettings settings(BrushTool tool, BrushSettings.Mode mode) {
        return new BrushSettings(tool, 6, 100, 50, 0, 50, 64, 1, Mix.NONE, true, true, null, Mask.NONE, null, mode);
    }

    @Test
    void modeClampsToValidTools() {
        assertEquals(BrushSettings.Mode.SCULPT, settings(BrushTool.RAISE, BrushSettings.Mode.SCULPT).mode());
        assertEquals(BrushSettings.Mode.SCULPT, settings(BrushTool.LOWER, BrushSettings.Mode.SCULPT).mode());
        assertTrue(settings(BrushTool.RAISE, BrushSettings.Mode.SCULPT).is3D());
        assertEquals(BrushSettings.Mode.GROUND, settings(BrushTool.RAISE, BrushSettings.Mode.MELT).mode());
        assertEquals(BrushSettings.Mode.ROUGHEN, settings(BrushTool.SMOOTH, BrushSettings.Mode.ROUGHEN).mode());
        assertEquals(BrushSettings.Mode.MELT, settings(BrushTool.SMOOTH, BrushSettings.Mode.MELT).mode());
        assertEquals(BrushSettings.Mode.GROUND, settings(BrushTool.SMOOTH, BrushSettings.Mode.SCULPT).mode());
        assertEquals(BrushSettings.Mode.GROUND, settings(BrushTool.FLATTEN, BrushSettings.Mode.SCULPT).mode());
        assertFalse(settings(BrushTool.PAINT, BrushSettings.Mode.ROUGHEN).is3D());
    }

    @Test
    void edtMatchesBruteForceIn3D() {
        int dim = 13;
        byte[] flags = new byte[dim * dim * dim];
        // A vertical wall, an overhang ceiling, and a lone seed
        for (int y = 2; y <= 9; y++) {
            for (int z = 3; z <= 10; z++) flags[Sculpt.index(dim, 2, y, z)] = 1;
        }
        for (int x = 2; x <= 8; x++) {
            for (int z = 4; z <= 8; z++) flags[Sculpt.index(dim, x, 9, z)] = 1;
        }
        flags[Sculpt.index(dim, 10, 3, 11)] = 1;

        int[] distSq = new int[flags.length];
        int[] nearest = new int[flags.length];
        Sculpt.edt3d(flags, 1, distSq, nearest, dim);

        for (int y = 0; y < dim; y++) {
            for (int z = 0; z < dim; z++) {
                for (int x = 0; x < dim; x++) {
                    int best = Sculpt.INF;
                    for (int sy = 0; sy < dim; sy++) {
                        for (int sz = 0; sz < dim; sz++) {
                            for (int sx = 0; sx < dim; sx++) {
                                if (flags[Sculpt.index(dim, sx, sy, sz)] == 0) continue;
                                int d = (x - sx) * (x - sx) + (y - sy) * (y - sy) + (z - sz) * (z - sz);
                                if (d < best) best = d;
                            }
                        }
                    }
                    int i = Sculpt.index(dim, x, y, z);
                    assertEquals(best, distSq[i], "distSq at " + x + "," + y + "," + z);
                    int packed = nearest[i];
                    assertTrue(packed >= 0);
                    int sx = Sculpt.localX(packed), sy = Sculpt.localY(packed), sz = Sculpt.localZ(packed);
                    assertEquals(1, flags[Sculpt.index(dim, sx, sy, sz)], "nearest is not a seed");
                    assertEquals(best, (x - sx) * (x - sx) + (y - sy) * (y - sy) + (z - sz) * (z - sz));
                }
            }
        }
    }

    @Test
    void edtHandlesEmptyGrid() {
        int dim = 7;
        byte[] flags = new byte[dim * dim * dim];
        int[] distSq = new int[flags.length];
        int[] nearest = new int[flags.length];
        Sculpt.edt3d(flags, 1, distSq, nearest, dim);
        for (int i = 0; i < flags.length; i++) {
            assertEquals(Sculpt.INF, distSq[i]);
            assertEquals(-1, nearest[i]);
        }
    }

    @Test
    void falloffsStayInsideTheSphere() {
        assertEquals(1f, Sculpt.raiseFalloff(0, 6));
        assertEquals(1f, Sculpt.raiseFalloff(1, 6));
        assertTrue(Sculpt.raiseFalloff(3, 6) > 0 && Sculpt.raiseFalloff(3, 6) < 1);
        assertEquals(0f, Sculpt.raiseFalloff(7, 6));
        assertEquals(1f, Sculpt.raiseFalloff(1, 1), "radius 1 still reaches the adjacent surface");
        assertEquals(0f, Sculpt.raiseFalloff(2, 1));

        assertEquals(1f, Sculpt.lowerFalloff(0, 6));
        assertTrue(Sculpt.lowerFalloff(3, 6) > 0 && Sculpt.lowerFalloff(3, 6) < 1);
        assertEquals(0f, Sculpt.lowerFalloff(7, 6));

        assertEquals(1f, Sculpt.smoothFalloff(6.4, 6, 0));
        assertTrue(Sculpt.smoothFalloff(5, 6, 100) < 1);
        assertEquals(0f, Sculpt.smoothFalloff(7, 6, 100));
    }

    @Test
    void roughenNoiseVariesWithSeedAndCoversBothSigns() {
        int pos = 0, neg = 0, differs = 0;
        for (int y = 0; y < 12; y++) {
            for (int z = 0; z < 12; z++) {
                double a = Sculpt.roughenNoise(0, y, z, 42L);
                double aAgain = Sculpt.roughenNoise(0, y, z, 42L);
                double b = Sculpt.roughenNoise(0, y, z, 999L);
                assertEquals(a, aAgain, "same seed must be deterministic");
                assertTrue(a >= -1.0 && a <= 1.0);
                if (a > 0.35) pos++;
                if (a < -0.35) neg++;
                if (Math.abs(a - b) > 0.1) differs++;
            }
        }
        assertTrue(pos > 10 && neg > 10, "expected both bumps and dents: pos=" + pos + ", neg=" + neg);
        assertTrue(differs > 50, "different seeds should produce different patterns");
    }

    @Test
    void removeFloatingDropsDisconnectedAndSingleBlocks() {
        int dim = 9;
        byte[] orig = new byte[dim * dim * dim];
        byte[] next = new byte[dim * dim * dim];
        byte[] editable = new byte[dim * dim * dim];
        // A solid wall at x = 1..2
        for (int y = 1; y <= 7; y++) {
            for (int z = 1; z <= 7; z++) {
                for (int x = 1; x <= 2; x++) {
                    int i = Sculpt.index(dim, x, y, z);
                    orig[i] = 1;
                    next[i] = 1;
                    editable[i] = 1;
                }
            }
        }
        // Attached new bump at (3, 4, 4) and (4, 4, 4) -> must stay
        int attach1 = Sculpt.index(dim, 3, 4, 4), attach2 = Sculpt.index(dim, 4, 4, 4);
        next[attach1] = 1;
        next[attach2] = 1;
        editable[attach1] = 1;
        editable[attach2] = 1;
        // Disconnected new 2-block blob at (6, 4, 4) and (6, 5, 4) -> must be dropped
        int floatAdd1 = Sculpt.index(dim, 6, 4, 4), floatAdd2 = Sculpt.index(dim, 6, 5, 4);
        next[floatAdd1] = 1;
        next[floatAdd2] = 1;
        editable[floatAdd1] = 1;
        editable[floatAdd2] = 1;
        // Isolated single original editable block at (6, 2, 2) -> must be dropped
        int loneEditable = Sculpt.index(dim, 6, 2, 2);
        orig[loneEditable] = 1;
        next[loneEditable] = 1;
        editable[loneEditable] = 1;
        // Isolated single original UNEDITABLE block at (6, 6, 6) -> must stay untouched
        int loneProtected = Sculpt.index(dim, 6, 6, 6);
        orig[loneProtected] = 1;
        next[loneProtected] = 1;

        Sculpt.removeFloating(orig, next, editable, dim);

        assertEquals(1, next[attach1], "attached bump kept");
        assertEquals(1, next[attach2], "chained attached bump kept");
        assertEquals(0, next[floatAdd1], "disconnected added blob removed");
        assertEquals(0, next[floatAdd2], "disconnected added blob removed");
        assertEquals(0, next[loneEditable], "floating single editable block removed");
        assertEquals(1, next[loneProtected], "uneditable block left alone");
    }

    @Test
    void meltProtrusionOrdersShapesFromFlatToSpike() {
        int dim = 9;
        byte[] grid = new byte[dim * dim * dim];
        // Solid floor y <= 2
        for (int x = 0; x < dim; x++) {
            for (int z = 0; z < dim; z++) {
                for (int y = 0; y <= 2; y++) grid[Sculpt.index(dim, x, y, z)] = 1;
            }
        }
        assertEquals(0.0, Sculpt.meltProtrusion(grid, dim, 4, 2, 4), "flat floor must not melt");

        // 45-degree slope: fill y <= x
        byte[] slope = new byte[dim * dim * dim];
        for (int x = 0; x < dim; x++) {
            for (int z = 0; z < dim; z++) {
                for (int y = 0; y <= x; y++) slope[Sculpt.index(dim, x, y, z)] = 1;
            }
        }
        assertEquals(0.0, Sculpt.meltProtrusion(slope, dim, 4, 4, 4), "45-degree slope must not melt");

        // A 3x3x3 cube on top of the floor at x=3..5, y=3..5, z=3..5
        for (int x = 3; x <= 5; x++) {
            for (int y = 3; y <= 5; y++) {
                for (int z = 3; z <= 5; z++) grid[Sculpt.index(dim, x, y, z)] = 1;
            }
        }
        double edge = Sculpt.meltProtrusion(grid, dim, 4, 5, 3);
        double corner = Sculpt.meltProtrusion(grid, dim, 3, 5, 3);
        assertEquals(0.0, Sculpt.meltProtrusion(grid, dim, 4, 5, 4), "flat cube top center stays");
        assertTrue(edge > 0.1, "90-degree edge melts: " + edge);
        assertTrue(corner > edge, "corner melts faster than edge: " + corner + " vs " + edge);

        // Single bump on flat floor and a spire tip
        grid[Sculpt.index(dim, 1, 3, 1)] = 1;
        double bump = Sculpt.meltProtrusion(grid, dim, 1, 3, 1);
        grid[Sculpt.index(dim, 7, 3, 7)] = 1;
        grid[Sculpt.index(dim, 7, 4, 7)] = 1;
        double spire = Sculpt.meltProtrusion(grid, dim, 7, 4, 7);
        assertTrue(bump > corner, "1-block bump melts faster than corner");
        assertTrue(spire > bump, "spire tip melts faster than bump");

        // Floating single block
        grid[Sculpt.index(dim, 4, 7, 4)] = 1;
        assertEquals(1.0, Sculpt.meltProtrusion(grid, dim, 4, 7, 4), "floating block has max protrusion");
    }
}
