package io.github.watdafawx.shapewright.drones.gametest;

import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.Mix;
import io.github.watdafawx.shapewright.editor.Noise;
import io.github.watdafawx.shapewright.editor.StepMaterial;
import io.github.watdafawx.shapewright.editor.Symmetry;
import io.github.watdafawx.shapewright.editor.brush.BrushSettings;
import io.github.watdafawx.shapewright.editor.brush.BrushTool;
import io.github.watdafawx.shapewright.editor.brush.Stroke;
import io.github.watdafawx.shapewright.editor.path.PathSettings;
import io.github.watdafawx.shapewright.editor.server.EditorServer;
import io.github.watdafawx.shapewright.network.EditorPathC2SPacket;
import io.github.watdafawx.shapewright.network.EditorStrokeC2SPacket;
import io.github.watdafawx.shapewright.network.EditorSymmetryC2SPacket;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.StairsShape;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Server-side game tests for stair/slab finishing on Flatten slope ramps and Path roads:
 * registry resolution, slabs on gentle slopes, uphill and corner stairs on steeper/turning slopes,
 * single-step undo, symmetry, masks, and claim checks.
 */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class StepsGameTests {

    private static final int GROUND = 2;
    private static final AtomicInteger STROKES = new AtomicInteger(5000);

    private static ServerPlayer creator(GameTestHelper helper, String name) {
        ServerPlayer player = MeGameTests.player(helper, name);
        player.setGameMode(GameType.CREATIVE);
        UndoManager.clearPlayer(player.getUUID());
        EditorServer.handleSymmetry(new EditorSymmetryC2SPacket(Symmetry.NONE), player);
        return player;
    }

    private static void meadow(GameTestHelper helper) {
        for (int x = 0; x < 8; x++) {
            for (int z = 0; z < 8; z++) {
                helper.setBlock(new BlockPos(x, GROUND - 1, z), Blocks.DIRT);
                helper.setBlock(new BlockPos(x, GROUND, z), Blocks.GRASS_BLOCK);
                for (int y = GROUND + 1; y < 8; y++) helper.setBlock(new BlockPos(x, y, z), Blocks.AIR);
            }
        }
    }

    private static Map<BlockPos, String> snapshot(GameTestHelper helper) {
        Map<BlockPos, String> out = new LinkedHashMap<>();
        for (int x = 0; x < 8; x++) {
            for (int y = 1; y < 8; y++) {
                for (int z = 0; z < 8; z++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    out.put(pos, helper.getBlockState(pos).toString());
                }
            }
        }
        return out;
    }

    private static void same(GameTestHelper helper, Map<BlockPos, String> expected, String step) {
        snapshot(helper).forEach((pos, seen) -> helper.assertTrue(seen.equals(expected.get(pos)),
                step + " at " + pos + ": " + seen + " instead of " + expected.get(pos)));
    }

    private static void stroke(GameTestHelper helper, ServerPlayer player, BrushSettings settings, int x, int z) {
        BlockPos at = helper.absolutePos(new BlockPos(x, 0, z));
        EditorServer.handleStroke(new EditorStrokeC2SPacket(STROKES.incrementAndGet(), settings,
                new long[]{Stroke.column(at.getX(), at.getZ())}, true), player);
        BuildQueue.finish(player.getUUID());
    }

    private static void path(ServerPlayer player, GameTestHelper helper, PathSettings settings, Block block, Mask mask,
                             BlockPos... points) {
        List<BlockPos> absolute = java.util.Arrays.stream(points).map(helper::absolutePos).toList();
        Mix mix = block == null ? Mix.NONE
                : new Mix(List.of(Block.getId(block.defaultBlockState())), List.of(1), Noise.PATCHES, 3);
        EditorServer.handlePath(new EditorPathC2SPacket(absolute, settings, mix, mask), player);
        BuildQueue.finish(player.getUUID());
    }

    private static void undo(ServerPlayer player) {
        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
    }

    private static BrushSettings slopeSettings(GameTestHelper helper, BlockPos a, BlockPos b, Block material,
                                               Mask mask) {
        BlockPos absA = helper.absolutePos(a), absB = helper.absolutePos(b);
        BlockBox within = new BlockBox(helper.absolutePos(new BlockPos(0, 0, 0)),
                helper.absolutePos(new BlockPos(7, 7, 7)));
        return new BrushSettings(BrushTool.FLATTEN, 8, 100, 0, 0, 50, absA.getY(), 1, Mix.NONE, true, true, within,
                mask, new BrushSettings.Slope(absA.getX(), absA.getY(), absA.getZ(), absB.getX(), absB.getY(), absB.getZ()),
                BrushSettings.Mode.GROUND, true, BuiltInRegistries.BLOCK.getKey(material));
    }

    /** Registry name lookup finds full/slab/stairs across vanilla families and reports missing ones cleanly. */
    @GameTest(template = "empty8")
    public static void stepMaterialResolvesRegistryFamilies(GameTestHelper helper) {
        StepMaterial stoneBricks = StepMaterial.of(Blocks.STONE_BRICKS);
        helper.assertTrue(stoneBricks.full() == Blocks.STONE_BRICKS && stoneBricks.slab() == Blocks.STONE_BRICK_SLAB
                && stoneBricks.stairs() == Blocks.STONE_BRICK_STAIRS, "stone_bricks: " + stoneBricks);

        StepMaterial oak = StepMaterial.of(Blocks.OAK_PLANKS);
        helper.assertTrue(oak.slab() == Blocks.OAK_SLAB && oak.stairs() == Blocks.OAK_STAIRS, "oak: " + oak);

        StepMaterial quartz = StepMaterial.of(Blocks.QUARTZ_BLOCK);
        helper.assertTrue(quartz.slab() == Blocks.QUARTZ_SLAB && quartz.stairs() == Blocks.QUARTZ_STAIRS, "quartz: " + quartz);

        StepMaterial fromStair = StepMaterial.of(Blocks.STONE_BRICK_STAIRS);
        helper.assertTrue(fromStair.full() == Blocks.STONE_BRICKS && fromStair.slab() == Blocks.STONE_BRICK_SLAB
                && fromStair.stairs() == Blocks.STONE_BRICK_STAIRS, "from stairs: " + fromStair);

        StepMaterial smoothStone = StepMaterial.of(Blocks.SMOOTH_STONE);
        helper.assertTrue(smoothStone.hasSlab() && !smoothStone.hasStairs(), "smooth_stone: " + smoothStone);

        StepMaterial dirt = StepMaterial.of(Blocks.DIRT);
        helper.assertTrue(!dirt.hasAny(), "dirt should have no steps: " + dirt);

        StepMaterial gravel = StepMaterial.of(Blocks.GRAVEL);
        helper.assertTrue(!gravel.hasAny(), "gravel should have no steps: " + gravel);
        helper.succeed();
    }

    /** Flatten slope: gentle ramp uses slabs, steep ramp uses uphill stairs, one undo restores everything. */
    @GameTest(template = "empty8", skyAccess = true)
    public static void flattenSlopePlacesSlabsAndStairs(GameTestHelper helper) {
        ServerPlayer player = creator(helper, "steps-slope");
        meadow(helper);
        Map<BlockPos, String> before = snapshot(helper);

        // 1:2 gentle ramp from x=1 (y=2) to x=5 (y=4): slabs at x=2 (y=3) and x=4 (y=4), full at x=1,3,5
        BrushSettings gentle = slopeSettings(helper, new BlockPos(1, GROUND, 3), new BlockPos(5, GROUND + 2, 3),
                Blocks.STONE_BRICKS, Mask.NONE);
        stroke(helper, player, gentle, 3, 3);
        helper.assertBlockPresent(Blocks.STONE_BRICKS, new BlockPos(1, GROUND, 3));
        BlockState slab1 = helper.getBlockState(new BlockPos(2, GROUND + 1, 3));
        helper.assertTrue(slab1.is(Blocks.STONE_BRICK_SLAB) && slab1.getValue(SlabBlock.TYPE) == SlabType.BOTTOM,
                "expected bottom slab at x=2, got " + slab1);
        helper.assertBlockPresent(Blocks.STONE_BRICKS, new BlockPos(3, GROUND + 1, 3));
        BlockState slab2 = helper.getBlockState(new BlockPos(4, GROUND + 2, 3));
        helper.assertTrue(slab2.is(Blocks.STONE_BRICK_SLAB) && slab2.getValue(SlabBlock.TYPE) == SlabType.BOTTOM,
                "expected bottom slab at x=4, got " + slab2);
        helper.assertBlockPresent(Blocks.STONE_BRICKS, new BlockPos(5, GROUND + 2, 3));
        undo(player);
        same(helper, before, "undo gentle ramp");

        // 1:1 steep ramp from x=1 (y=2) to x=4 (y=5): bottom stairs facing uphill (+X relative -> absolute dir)
        BlockPos low = new BlockPos(1, GROUND, 3), high = new BlockPos(4, GROUND + 3, 3);
        Direction uphill = Direction.fromDelta(
                Integer.signum(helper.absolutePos(high).getX() - helper.absolutePos(low).getX()),
                0,
                Integer.signum(helper.absolutePos(high).getZ() - helper.absolutePos(low).getZ()));
        BrushSettings steep = slopeSettings(helper, low, high, Blocks.OAK_PLANKS, Mask.NONE);
        stroke(helper, player, steep, 3, 3);
        for (int i = 1; i <= 3; i++) {
            BlockState stair = helper.getBlockState(new BlockPos(1 + i, GROUND + i, 3));
            helper.assertTrue(stair.is(Blocks.OAK_STAIRS) && stair.getValue(StairBlock.HALF) == Half.BOTTOM
                    && stair.getValue(StairBlock.FACING) == uphill,
                    "expected uphill oak stair at step " + i + ", got " + stair + " (expected " + uphill + ")");
        }
        undo(player);
        same(helper, before, "undo steep ramp");
        helper.succeed();
    }

    /** Path road: turning climbing road places uphill + corner stairs; gentle road places slabs; level stays full. */
    @GameTest(template = "empty8", skyAccess = true)
    public static void pathRoadPlacesSlabsAndCornerStairs(GameTestHelper helper) {
        ServerPlayer player = creator(helper, "steps-road");
        meadow(helper);
        Map<BlockPos, String> before = snapshot(helper);

        PathSettings steppedRoad = new PathSettings(PathSettings.Mode.ROAD, 3, true, 0, 0, 0, false, true, true, true);

        // 1. Gentle climbing road (rise 2 over 4 blocks = 0.5) -> slabs on half-steps
        path(player, helper, steppedRoad, Blocks.STONE_BRICKS, Mask.NONE,
                new BlockPos(1, GROUND, 3), new BlockPos(5, GROUND + 2, 3));
        int slabs = 0;
        for (BlockPos pos : BlockPos.betweenClosed(1, GROUND, 2, 5, GROUND + 3, 4)) {
            if (helper.getBlockState(pos).is(Blocks.STONE_BRICK_SLAB)) slabs++;
        }
        helper.assertTrue(slabs >= 3, "expected slabs on gentle road, got " + slabs);
        undo(player);
        same(helper, before, "undo gentle road");

        // 2. Turning 1:1 climbing road -> stairs with corner shapes
        path(player, helper, steppedRoad, Blocks.STONE_BRICKS, Mask.NONE,
                new BlockPos(1, GROUND, 1), new BlockPos(4, GROUND + 3, 1), new BlockPos(4, GROUND + 5, 3));
        int stairs = 0, corners = 0;
        for (BlockPos pos : BlockPos.betweenClosed(0, GROUND, 0, 7, GROUND + 5, 7)) {
            BlockState state = helper.getBlockState(pos);
            if (state.is(Blocks.STONE_BRICK_STAIRS)) {
                stairs++;
                if (state.getValue(StairBlock.SHAPE) != StairsShape.STRAIGHT) corners++;
            }
        }
        helper.assertTrue(stairs >= 6, "expected stairs on turning climbing road, got " + stairs);
        helper.assertTrue(corners >= 1, "expected corner stairs on turning climbing road, got " + corners);
        undo(player);
        same(helper, before, "undo turning road");

        // 3. Level road stays full blocks (no slabs or stairs)
        path(player, helper, steppedRoad, Blocks.STONE_BRICKS, Mask.NONE,
                new BlockPos(1, GROUND, 3), new BlockPos(6, GROUND, 3));
        for (BlockPos pos : BlockPos.betweenClosed(1, GROUND, 2, 6, GROUND + 1, 4)) {
            BlockState state = helper.getBlockState(pos);
            helper.assertTrue(!state.is(Blocks.STONE_BRICK_SLAB) && !state.is(Blocks.STONE_BRICK_STAIRS),
                    "level road placed step block " + state + " at " + pos);
        }
        undo(player);
        same(helper, before, "undo level road");
        helper.succeed();
    }

    /** Symmetry mirrors stairs accurately; masks and claim refusals leave untouched blocks alone. */
    @GameTest(template = "empty8", skyAccess = true)
    public static void stepsRespectSymmetryMaskAndClaims(GameTestHelper helper) {
        ServerPlayer player = creator(helper, "steps-guards");
        meadow(helper);
        // Put dirt on one column so a grass-only mask skips it
        helper.setBlock(new BlockPos(2, GROUND, 3), Blocks.DIRT);
        Map<BlockPos, String> before = snapshot(helper);

        // Claim-protected position at (3, GROUND + 1, 3)
        BlockPos claimed = helper.absolutePos(new BlockPos(3, GROUND + 1, 3));
        Consumer<BlockEvent.EntityPlaceEvent> claim = event -> {
            if (event.getPos().equals(claimed)) event.setCanceled(true);
        };
        Mask grassOnly = new Mask(List.of(Block.getId(Blocks.GRASS_BLOCK.defaultBlockState())),
                false, Mask.NO_MIN, Mask.NO_MAX, 0, 90, false);

        NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.EntityPlaceEvent.class, claim);
        try {
            BrushSettings steep = slopeSettings(helper, new BlockPos(1, GROUND, 3), new BlockPos(4, GROUND + 3, 3),
                    Blocks.STONE_BRICKS, grassOnly);
            stroke(helper, player, steep, 3, 3);
        } finally {
            NeoForge.EVENT_BUS.unregister(claim);
        }
        // Masked dirt column stays dirt; claimed block stayed air
        helper.assertBlockPresent(Blocks.DIRT, new BlockPos(2, GROUND, 3));
        helper.assertBlockPresent(Blocks.AIR, new BlockPos(3, GROUND + 1, 3));
        undo(player);
        same(helper, before, "undo masked/claimed slope");

        // Symmetry mirrors stairs across the plot's middle
        meadow(helper);
        before = snapshot(helper);
        BlockPos middle = helper.absolutePos(new BlockPos(4, 0, 4));
        BlockPos other = helper.absolutePos(new BlockPos(3, 0, 3));
        EditorServer.handleSymmetry(new EditorSymmetryC2SPacket(new Symmetry(Symmetry.Mode.EAST_WEST,
                middle.getX() + other.getX() + 1, middle.getZ() + other.getZ() + 1)), player);
        PathSettings steppedRoad = new PathSettings(PathSettings.Mode.ROAD, 1, true, 0, 0, 0, false, true, true, true);
        path(player, helper, steppedRoad, Blocks.STONE_BRICKS, Mask.NONE,
                new BlockPos(0, GROUND, 3), new BlockPos(2, GROUND + 2, 3));
        BlockState left = helper.getBlockState(new BlockPos(1, GROUND + 1, 3));
        BlockState right = helper.getBlockState(new BlockPos(6, GROUND + 1, 3));
        helper.assertTrue(left.is(Blocks.STONE_BRICK_STAIRS), "worked side stair: " + left);
        helper.assertTrue(right.is(Blocks.STONE_BRICK_STAIRS), "mirrored side stair: " + right);
        helper.assertTrue(left.getValue(StairBlock.FACING) != right.getValue(StairBlock.FACING),
                "mirrored stair did not flip facing: " + left + " vs " + right);
        undo(player);
        same(helper, before, "undo symmetric stepped road");
        EditorServer.handleSymmetry(new EditorSymmetryC2SPacket(Symmetry.NONE), player);
        helper.succeed();
    }
}
