package io.github.watdafawx.shapewright.editor;

import io.github.watdafawx.shapewright.editor.brush.BrushSettings;
import io.github.watdafawx.shapewright.editor.brush.BrushTool;
import io.github.watdafawx.shapewright.editor.path.PathPlan;
import io.github.watdafawx.shapewright.editor.path.PathSettings;
import io.github.watdafawx.shapewright.network.EditorPathC2SPacket;
import io.github.watdafawx.shapewright.network.EditorStrokeC2SPacket;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.properties.StairsShape;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SurfaceStepsTest {

    @Test
    void candidateStemsCoverVanillaAndModdedNames() {
        assertEquals(List.of("stone_bricks", "stone_brick"), StepMaterial.candidateStems("stone_bricks"));
        assertEquals(List.of("oak_planks", "oak", "oak_plank"), StepMaterial.candidateStems("oak_planks"));
        assertEquals(List.of("quartz_block", "quartz"), StepMaterial.candidateStems("quartz_block"));
        assertEquals(List.of("cut_limestone_bricks", "cut_limestone_brick"),
                StepMaterial.candidateStems("cut_limestone_bricks"));
        assertEquals(List.of("maple_planks", "maple", "maple_plank"), StepMaterial.candidateStems("maple_planks"));
        assertEquals(List.of("stone_brick"), StepMaterial.candidateStems("stone_brick_stairs"));
        assertEquals(List.of("oak"), StepMaterial.candidateStems("oak_slab"));
        assertEquals(List.of("dirt"), StepMaterial.candidateStems("dirt"));
        assertTrue(StepMaterial.fullBlockCandidates("stone_brick").contains("stone_bricks"));
        assertTrue(StepMaterial.fullBlockCandidates("oak").contains("oak_planks"));
        assertTrue(StepMaterial.fullBlockCandidates("quartz").contains("quartz_block"));
    }

    @Test
    void negativeHeightsQuantiseToExactBlockY() {
        assertEquals(-122, SurfaceSteps.halfBlock(-61.0));
        assertEquals(-61, SurfaceSteps.blockY(-122));
        assertEquals(-121, SurfaceSteps.halfBlock(-60.5));
        assertEquals(-60, SurfaceSteps.blockY(-121));
        assertEquals(-120, SurfaceSteps.halfBlock(-60.0));
        assertEquals(-60, SurfaceSteps.blockY(-120));
    }

    @Test
    void flatPlateauStaysFullBlocks() {
        SurfaceSteps.HeightField flat = (x, z) -> (x >= 0 && x <= 6 && z >= 0 && z <= 6) ? 60.0 : Double.NaN;
        for (int x = 0; x <= 6; x++) {
            for (int z = 0; z <= 6; z++) {
                SurfaceSteps.Step step = SurfaceSteps.step(flat, x, z, true, true);
                assertNotNull(step);
                assertEquals(SurfaceSteps.Kind.FULL, step.kind());
                assertEquals(60, step.y());
            }
        }
    }

    @Test
    void gentleSlopesUseSlabsAndFullBlocksWithNoOneBlockJumps() {
        // 1:2 ramp from (-61) at x=0 to (-57) at x=8
        BrushSettings.Slope slope = new BrushSettings.Slope(0, -61, 0, 8, -57, 0);
        SurfaceSteps.HeightField field = (x, z) -> (x >= 0 && x <= 8 && z >= -2 && z <= 2) ? slope.height(x, z) : Double.NaN;
        double prevTop = -60.0;
        for (int x = 0; x <= 8; x++) {
            SurfaceSteps.Step step = SurfaceSteps.step(field, x, 0, true, true);
            assertNotNull(step);
            if (x % 2 == 0) {
                assertEquals(SurfaceSteps.Kind.FULL, step.kind(), "x=" + x);
                assertEquals(-61 + x / 2, step.y(), "x=" + x);
            } else {
                assertEquals(SurfaceSteps.Kind.SLAB, step.kind(), "x=" + x);
                assertEquals(-61 + (x + 1) / 2, step.y(), "x=" + x);
            }
            double top = step.y() + (step.kind() == SurfaceSteps.Kind.SLAB ? 0.5 : 1.0);
            assertTrue(Math.abs(top - prevTop) <= 0.501, "step too tall at x=" + x);
            prevTop = top;
        }
    }

    @Test
    void steepOneToOneRampUsesUphillStairsInEveryCardinalDirection() {
        for (Direction dir : new Direction[]{Direction.EAST, Direction.WEST, Direction.SOUTH, Direction.NORTH}) {
            BrushSettings.Slope slope = new BrushSettings.Slope(0, 60, 0, dir.getStepX() * 5, 65, dir.getStepZ() * 5);
            SurfaceSteps.HeightField field = (x, z) -> Math.abs(x) <= 6 && Math.abs(z) <= 6 ? slope.height(x, z) : Double.NaN;
            // Start of ramp stays full; steps 1..5 are straight stairs facing dir; plateau beyond stays full.
            assertEquals(SurfaceSteps.Kind.FULL, SurfaceSteps.step(field, 0, 0, true, true).kind());
            for (int i = 1; i <= 5; i++) {
                SurfaceSteps.Step step = SurfaceSteps.step(field, dir.getStepX() * i, dir.getStepZ() * i, true, true);
                assertEquals(SurfaceSteps.Kind.STAIR, step.kind(), "dir=" + dir + " i=" + i);
                assertEquals(60 + i, step.y(), "dir=" + dir + " i=" + i);
                assertEquals(dir, step.facing(), "dir=" + dir + " i=" + i);
                assertEquals(StairsShape.STRAIGHT, step.shape(), "dir=" + dir + " i=" + i);
            }
            assertEquals(SurfaceSteps.Kind.FULL,
                    SurfaceSteps.step(field, dir.getStepX() * 6, dir.getStepZ() * 6, true, true).kind());
        }
    }

    @Test
    void intermediateThreeQuarterSlopeMixesStairsAndSlabsSmoothly() {
        // Slope = 0.75: x=0..4 rises 60 -> 63
        BrushSettings.Slope slope = new BrushSettings.Slope(0, 60, 0, 4, 63, 0);
        SurfaceSteps.HeightField field = (x, z) -> (x >= 0 && x <= 4 && z == 0) ? slope.height(x, z) : Double.NaN;
        SurfaceSteps.Step s0 = SurfaceSteps.step(field, 0, 0, true, true);
        SurfaceSteps.Step s1 = SurfaceSteps.step(field, 1, 0, true, true);
        SurfaceSteps.Step s2 = SurfaceSteps.step(field, 2, 0, true, true);
        SurfaceSteps.Step s3 = SurfaceSteps.step(field, 3, 0, true, true);
        SurfaceSteps.Step s4 = SurfaceSteps.step(field, 4, 0, true, true);
        assertEquals(SurfaceSteps.Kind.FULL, s0.kind());
        assertEquals(SurfaceSteps.Kind.STAIR, s1.kind());
        assertEquals(Direction.EAST, s1.facing());
        assertEquals(SurfaceSteps.Kind.STAIR, s2.kind());
        assertEquals(Direction.EAST, s2.facing());
        assertEquals(SurfaceSteps.Kind.SLAB, s3.kind());
        assertEquals(SurfaceSteps.Kind.FULL, s4.kind());
    }

    @Test
    void diagonalRampAndTurningRoadProduceCornerStairs() {
        // Steep diagonal ramp: both X and Z climb 1 per block
        SurfaceSteps.HeightField diagonal = (x, z) -> (x >= 0 && x <= 4 && z >= 0 && z <= 4) ? 60.0 + x + z : Double.NaN;
        SurfaceSteps.Step mid = SurfaceSteps.step(diagonal, 2, 2, true, true);
        assertNotNull(mid);
        assertEquals(SurfaceSteps.Kind.STAIR, mid.kind());
        assertNotEquals(StairsShape.STRAIGHT, mid.shape(), "diagonal stair should take a corner shape");

        // Curved climbing road turning 90 degrees from EAST to SOUTH
        List<BlockPos> points = List.of(new BlockPos(0, 60, 0), new BlockPos(6, 66, 0), new BlockPos(6, 72, 6));
        Map<Long, Double> heights = new HashMap<>();
        Map<Long, Double> dists = new HashMap<>();
        double half = 2.5;
        for (double[] at : PathPlan.curve(points, 0.25, 0)) {
            int cx = (int) Math.floor(at[0]), cz = (int) Math.floor(at[2]);
            for (int x = cx - 3; x <= cx + 3; x++) {
                for (int z = cz - 3; z <= cz + 3; z++) {
                    double far = Math.hypot(x + 0.5 - at[0], z + 0.5 - at[2]);
                    if (far > half) continue;
                    long key = BlockPos.asLong(x, 0, z);
                    if (!dists.containsKey(key) || far < dists.get(key)) {
                        dists.put(key, far);
                        heights.put(key, at[1] - 0.5);
                    }
                }
            }
        }
        SurfaceSteps.HeightField road = (x, z) -> heights.getOrDefault(BlockPos.asLong(x, 0, z), Double.NaN);
        int stairs = 0, corners = 0;
        for (long key : heights.keySet()) {
            SurfaceSteps.Step s = SurfaceSteps.step(road, BlockPos.getX(key), BlockPos.getZ(key), true, true);
            if (s != null && s.kind() == SurfaceSteps.Kind.STAIR) {
                stairs++;
                if (s.shape() != StairsShape.STRAIGHT) corners++;
            }
        }
        assertTrue(stairs > 10, "expected stairs along the climbing road, got " + stairs);
        assertTrue(corners > 0, "expected corner stairs where the climbing road turns");
    }

    @Test
    void partialAndMissingMaterialsDegradeCleanly() {
        BrushSettings.Slope steep = new BrushSettings.Slope(0, 60, 0, 4, 64, 0);
        SurfaceSteps.HeightField steepField = (x, z) -> (x >= 0 && x <= 4 && z == 0) ? steep.height(x, z) : Double.NaN;
        BrushSettings.Slope gentle = new BrushSettings.Slope(0, 60, 0, 4, 62, 0);
        SurfaceSteps.HeightField gentleField = (x, z) -> (x >= 0 && x <= 4 && z == 0) ? gentle.height(x, z) : Double.NaN;

        // Slab-only (e.g. smooth stone): slabs on gentle, no stairs on steep
        assertEquals(SurfaceSteps.Kind.SLAB, SurfaceSteps.step(gentleField, 1, 0, true, false).kind());
        assertEquals(SurfaceSteps.Kind.FULL, SurfaceSteps.step(steepField, 2, 0, true, false).kind());

        // Stairs-only: stairs on steep, no slabs on gentle
        assertEquals(SurfaceSteps.Kind.STAIR, SurfaceSteps.step(steepField, 2, 0, false, true).kind());
        assertNotEquals(SurfaceSteps.Kind.SLAB, SurfaceSteps.step(gentleField, 1, 0, false, true).kind());

        // Neither slab nor stairs: always full
        assertEquals(SurfaceSteps.Kind.FULL, SurfaceSteps.step(steepField, 2, 0, false, false).kind());
        assertEquals(SurfaceSteps.Kind.FULL, SurfaceSteps.step(gentleField, 1, 0, false, false).kind());
    }

    @Test
    void settingsPacketsRoundTripStepsFields() {
        BrushSettings.Slope slope = new BrushSettings.Slope(1, 60, 2, 9, 64, 2);
        ResourceLocation mat = ResourceLocation.parse("example:cut_limestone_bricks");
        BrushSettings brush = new BrushSettings(BrushTool.FLATTEN, 6, 100, 0, 0, 50, 60, 1, Mix.NONE,
                true, true, null, Mask.NONE, slope, BrushSettings.Mode.GROUND, true, mat);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            EditorStrokeC2SPacket.STREAM_CODEC.encode(buf, new EditorStrokeC2SPacket(7, brush, new long[]{123L}, true));
            BrushSettings decoded = EditorStrokeC2SPacket.STREAM_CODEC.decode(buf).settings();
            assertEquals(brush, decoded);
            assertTrue(decoded.steps());
            assertEquals(mat, decoded.stepMaterial());
        } finally {
            buf.release();
        }

        // Steps off by default and normalised off on non-road paths
        PathSettings road = new PathSettings(PathSettings.Mode.ROAD, 3, true, 2, 0, 0, false, true, true, true);
        PathSettings tube = new PathSettings(PathSettings.Mode.TUBE, 3, true, 2, 0, 0, false, true, true, true);
        assertTrue(road.steps());
        assertFalse(tube.steps());
        FriendlyByteBuf pathBuf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            EditorPathC2SPacket.STREAM_CODEC.encode(pathBuf,
                    new EditorPathC2SPacket(List.of(BlockPos.ZERO, new BlockPos(5, 3, 0)), road, Mix.NONE, Mask.NONE));
            PathSettings decoded = EditorPathC2SPacket.STREAM_CODEC.decode(pathBuf).settings();
            assertEquals(road, decoded);
            assertTrue(decoded.steps());
        } finally {
            pathBuf.release();
        }
    }
}
