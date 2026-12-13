package io.github.watdafawx.shapewright.drones.gametest;

import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.Mix;
import io.github.watdafawx.shapewright.editor.Symmetry;
import io.github.watdafawx.shapewright.editor.brush.BrushSettings;
import io.github.watdafawx.shapewright.editor.brush.BrushTool;
import io.github.watdafawx.shapewright.editor.server.EditorServer;
import io.github.watdafawx.shapewright.network.EditorStrokeC2SPacket;
import io.github.watdafawx.shapewright.network.EditorSymmetryC2SPacket;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * 3D brushes (Sculpt Raise/Lower, Roughen, Melt) server side: walls, overhangs/ceilings, guards,
 * symmetry, claim checks, bounded large-radius ticking, and single-step undo.
 */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class SculptGameTests {

    private static final int SIZE = 8;
    private static final AtomicInteger STROKES = new AtomicInteger(5000);

    private static ServerPlayer creator(GameTestHelper helper, String name) {
        ServerPlayer player = MeGameTests.player(helper, name);
        player.setGameMode(GameType.CREATIVE);
        UndoManager.clearPlayer(player.getUUID());
        EditorServer.handleSymmetry(new EditorSymmetryC2SPacket(Symmetry.NONE), player);
        return player;
    }

    private static void clearPlot(GameTestHelper helper) {
        for (BlockPos pos : BlockPos.betweenClosed(0, 1, 0, SIZE - 1, 7, SIZE - 1)) {
            helper.setBlock(pos, Blocks.AIR);
        }
    }

    private static void fill(GameTestHelper helper, int x0, int y0, int z0, int x1, int y1, int z1, Block block) {
        for (BlockPos pos : BlockPos.betweenClosed(x0, y0, z0, x1, y1, z1)) helper.setBlock(pos, block);
    }

    private static BlockBox box(GameTestHelper helper, int x0, int y0, int z0, int x1, int y1, int z1) {
        return new BlockBox(helper.absolutePos(new BlockPos(x0, y0, z0)), helper.absolutePos(new BlockPos(x1, y1, z1)));
    }

    private static Map<BlockPos, String> snapshot(GameTestHelper helper) {
        Map<BlockPos, String> out = new LinkedHashMap<>();
        for (BlockPos pos : BlockPos.betweenClosed(0, 1, 0, SIZE - 1, 7, SIZE - 1)) {
            out.put(pos.immutable(), helper.getBlockState(pos).getBlock().toString());
        }
        return out;
    }

    private static void same(GameTestHelper helper, Map<BlockPos, String> expected, String step) {
        snapshot(helper).forEach((pos, seen) -> helper.assertTrue(seen.equals(expected.get(pos)),
                step + " at " + pos + ": " + seen + " instead of " + expected.get(pos)));
    }

    private static BrushSettings settings(GameTestHelper helper, BrushTool tool, BrushSettings.Mode mode,
                                          int radius, int strength, boolean naturalOnly, Mask mask, BlockBox within) {
        return new BrushSettings(tool, radius, 100, 0, 0, strength, 0, 1, Mix.NONE, naturalOnly, true,
                within, mask, null, mode);
    }

    private static void stroke(GameTestHelper helper, ServerPlayer player, BrushSettings settings,
                               int x, int y, int z, int dabs) {
        BlockPos at = helper.absolutePos(new BlockPos(x, y, z));
        long[] packed = new long[dabs];
        Arrays.fill(packed, at.asLong());
        EditorServer.handleStroke(new EditorStrokeC2SPacket(STROKES.incrementAndGet(), settings, packed, true), player);
        BuildQueue.finish(player.getUUID());
    }

    private static void undo(ServerPlayer player) {
        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
    }

    private static int count(GameTestHelper helper, int x0, int y0, int z0, int x1, int y1, int z1, Block block) {
        int n = 0;
        for (BlockPos pos : BlockPos.betweenClosed(x0, y0, z0, x1, y1, z1)) {
            if (helper.getBlockState(pos).is(block)) n++;
        }
        return n;
    }

    /** 3D Raise pulls a vertical wall out along +X and an overhang ceiling down along -Y, undone in one step. */
    @GameTest(template = "empty8")
    public static void sculptRaisePullsWallAndCeiling(GameTestHelper helper) {
        clearPlot(helper);
        fill(helper, 0, 2, 1, 1, 6, 6, Blocks.STONE);
        fill(helper, 0, 6, 1, 6, 7, 6, Blocks.STONE);
        ServerPlayer player = creator(helper, "SculptRaiseTester");
        BlockBox within = box(helper, 0, 1, 0, 7, 7, 7);
        Map<BlockPos, String> before = snapshot(helper);

        // Pull vertical wall face outward along +X
        BrushSettings raise = settings(helper, BrushTool.RAISE, BrushSettings.Mode.SCULPT, 3, 100, true, Mask.NONE, within);
        stroke(helper, player, raise, 1, 4, 3, 3);
        helper.assertBlockPresent(Blocks.STONE, new BlockPos(2, 4, 3));
        helper.assertBlockPresent(Blocks.STONE, new BlockPos(3, 4, 3));
        helper.assertBlockPresent(Blocks.AIR, new BlockPos(6, 4, 3));
        Map<BlockPos, String> raisedWall = snapshot(helper);
        undo(player);
        same(helper, before, "undo wall raise");
        PacketHandler.handleRedo(player, 1);
        BuildQueue.finish(player.getUUID());
        same(helper, raisedWall, "redo wall raise");
        undo(player);
        same(helper, before, "undo wall raise again");

        // Pull ceiling underside downward along -Y
        stroke(helper, player, raise, 4, 6, 3, 3);
        helper.assertBlockPresent(Blocks.STONE, new BlockPos(4, 5, 3));
        helper.assertBlockPresent(Blocks.STONE, new BlockPos(4, 4, 3));
        undo(player);
        same(helper, before, "undo ceiling raise");
        helper.succeed();
    }

    /** 3D Lower carves into a vertical wall and up into a ceiling, undone in one step. */
    @GameTest(template = "empty8")
    public static void sculptLowerCarvesWallAndCeiling(GameTestHelper helper) {
        clearPlot(helper);
        fill(helper, 1, 2, 1, 5, 6, 6, Blocks.STONE);
        ServerPlayer player = creator(helper, "SculptLowerTester");
        BlockBox within = box(helper, 0, 1, 0, 7, 7, 7);
        Map<BlockPos, String> before = snapshot(helper);

        BrushSettings lower = settings(helper, BrushTool.LOWER, BrushSettings.Mode.SCULPT, 3, 100, true, Mask.NONE, within);
        stroke(helper, player, lower, 5, 4, 3, 3);
        helper.assertBlockPresent(Blocks.AIR, new BlockPos(5, 4, 3));
        helper.assertBlockPresent(Blocks.AIR, new BlockPos(4, 4, 3));
        helper.assertBlockPresent(Blocks.STONE, new BlockPos(1, 4, 3));
        undo(player);
        same(helper, before, "undo wall carve");

        // Overhang ceiling at y = 4..7, air below at y = 1..3
        clearPlot(helper);
        fill(helper, 1, 4, 1, 6, 7, 6, Blocks.STONE);
        Map<BlockPos, String> ceilingBefore = snapshot(helper);
        stroke(helper, player, lower, 3, 4, 3, 2);
        helper.assertBlockPresent(Blocks.AIR, new BlockPos(3, 4, 3));
        helper.assertBlockPresent(Blocks.STONE, new BlockPos(3, 7, 3));
        undo(player);
        same(helper, ceilingBefore, "undo ceiling carve");
        helper.succeed();
    }

    /** Roughen makes a flat wall irregular (both bumps and dents) with zero floating single blocks. */
    @GameTest(template = "empty8")
    public static void sculptRoughenIrregularNoFloaters(GameTestHelper helper) {
        clearPlot(helper);
        fill(helper, 0, 1, 0, 2, 7, 7, Blocks.STONE);
        ServerPlayer player = creator(helper, "SculptRoughenTester");
        BlockBox within = box(helper, 0, 1, 0, 7, 7, 7);
        Map<BlockPos, String> before = snapshot(helper);

        BrushSettings roughen = settings(helper, BrushTool.SMOOTH, BrushSettings.Mode.ROUGHEN, 3, 100, true, Mask.NONE, within);
        // The noise follows the stroke's number and the plot's place in the world, and a patch this small can
        // come out all bumps or all dents: try a few strokes, none of which may leave a block floating
        boolean added = false, carved = false;
        for (int attempt = 0; attempt < 8 && !(added && carved); attempt++) {
            stroke(helper, player, roughen, 2, 4, 3, 1);
            added |= count(helper, 3, 1, 0, 6, 7, 7, Blocks.STONE) > 0;
            carved |= count(helper, 2, 1, 0, 2, 7, 7, Blocks.AIR) > 0;

            // Every solid block inside the plot must have at least one face-connected solid neighbour
            for (BlockPos pos : BlockPos.betweenClosed(1, 2, 1, 6, 6, 6)) {
                if (!helper.getBlockState(pos).is(Blocks.STONE)) continue;
                boolean attached = false;
                for (Direction dir : Direction.values()) {
                    if (helper.getBlockState(pos.relative(dir)).is(Blocks.STONE)) {
                        attached = true;
                        break;
                    }
                }
                helper.assertTrue(attached, "floating single stone block at " + pos);
            }

            undo(player);
            same(helper, before, "undo roughen");
        }
        helper.assertTrue(added, "roughen never added a block in front of the wall");
        helper.assertTrue(carved, "roughen never carved a dent into the wall");
        helper.succeed();
    }

    /** Melt wears away a spike sticking out of a flat wall while leaving the flat wall untouched. */
    @GameTest(template = "empty8")
    public static void sculptMeltWearsSpikeKeepsFlatWall(GameTestHelper helper) {
        clearPlot(helper);
        fill(helper, 0, 1, 0, 1, 7, 7, Blocks.STONE);
        helper.setBlock(new BlockPos(2, 4, 3), Blocks.STONE);
        helper.setBlock(new BlockPos(3, 4, 3), Blocks.STONE);
        ServerPlayer player = creator(helper, "SculptMeltTester");
        BlockBox within = box(helper, 0, 1, 0, 7, 7, 7);
        Map<BlockPos, String> before = snapshot(helper);

        BrushSettings melt = settings(helper, BrushTool.SMOOTH, BrushSettings.Mode.MELT, 3, 100, true, Mask.NONE, within);
        // Three separate dabs in one stroke peel the spike progressively from tip to base
        BlockPos center = helper.absolutePos(new BlockPos(2, 4, 3));
        int strokeId = STROKES.incrementAndGet();
        for (int i = 0; i < 3; i++) {
            EditorServer.handleStroke(new EditorStrokeC2SPacket(strokeId, melt, new long[]{center.asLong()}, i == 2), player);
            BuildQueue.finish(player.getUUID());
        }

        helper.assertBlockPresent(Blocks.AIR, new BlockPos(3, 4, 3));
        helper.assertBlockPresent(Blocks.AIR, new BlockPos(2, 4, 3));
        // Flat wall face behind the spike stays solid
        helper.assertTrue(count(helper, 1, 2, 1, 1, 6, 6, Blocks.STONE) == 30,
                "flat wall was eroded: " + count(helper, 1, 2, 1, 1, 6, 6, Blocks.STONE));

        undo(player);
        same(helper, before, "undo melt");
        helper.succeed();
    }

    /** Natural ground only, mask, selection bounds, claim refusal, and symmetry all apply to 3D brushes. */
    @GameTest(template = "empty8")
    public static void sculptRespectsGuardsClaimsAndSymmetry(GameTestHelper helper) {
        clearPlot(helper);
        // Wall of stone (z=1..3) and dirt (z=4..5) and oak planks (z=6) at x=1..2
        fill(helper, 1, 2, 1, 2, 5, 3, Blocks.STONE);
        fill(helper, 1, 2, 4, 2, 5, 5, Blocks.DIRT);
        fill(helper, 1, 2, 6, 2, 5, 6, Blocks.OAK_PLANKS);
        ServerPlayer player = creator(helper, "SculptGuardsTester");
        BlockBox full = box(helper, 0, 1, 0, 7, 7, 7);
        Map<BlockPos, String> before = snapshot(helper);

        // 1. naturalOnly + claim check on Lower
        BlockPos claimed = helper.absolutePos(new BlockPos(2, 3, 2));
        Consumer<BlockEvent.BreakEvent> claim = event -> {
            if (event.getPos().equals(claimed)) event.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.BreakEvent.class, claim);
        try {
            BrushSettings lower = settings(helper, BrushTool.LOWER, BrushSettings.Mode.SCULPT, 4, 100, true, Mask.NONE, full);
            stroke(helper, player, lower, 2, 3, 4, 2);
        } finally {
            NeoForge.EVENT_BUS.unregister(claim);
        }
        helper.assertBlockPresent(Blocks.STONE, new BlockPos(2, 3, 2)); // claim kept it
        helper.assertBlockPresent(Blocks.AIR, new BlockPos(2, 3, 3));   // natural carved
        helper.assertBlockPresent(Blocks.OAK_PLANKS, new BlockPos(2, 3, 6)); // built left alone
        undo(player);
        same(helper, before, "undo guards/claim");

        // 2. Block mask (only STONE) + tight selection box (within y=3..4) on Raise
        // Dab at (2,3,4) on the dirt: (3,3,3) in front of stone and (3,3,5) in front of dirt are equidistant
        Mask stoneOnly = new Mask(List.of(Block.getId(Blocks.STONE.defaultBlockState())), false, Mask.NO_MIN, Mask.NO_MAX, 0, 90, false);
        BlockBox tight = box(helper, 0, 3, 0, 7, 4, 7);
        BrushSettings maskedRaise = settings(helper, BrushTool.RAISE, BrushSettings.Mode.SCULPT, 3, 100, true, stoneOnly, tight);
        stroke(helper, player, maskedRaise, 2, 3, 4, 2);
        helper.assertBlockPresent(Blocks.STONE, new BlockPos(3, 3, 3)); // stone pulled out inside within
        helper.assertBlockPresent(Blocks.AIR, new BlockPos(3, 3, 4));   // dirt at seam shadows air in front of it
        helper.assertBlockPresent(Blocks.AIR, new BlockPos(3, 3, 5));   // dirt masked out
        helper.assertBlockPresent(Blocks.AIR, new BlockPos(3, 5, 3));   // above within stayed air
        undo(player);
        same(helper, before, "undo mask/within");

        // 3. Symmetry mirrors 3D Raise across the middle of the plot, undone in one step
        clearPlot(helper);
        fill(helper, 0, 2, 2, 1, 5, 5, Blocks.STONE);
        Map<BlockPos, String> symBefore = snapshot(helper);
        BlockPos mid = helper.absolutePos(new BlockPos(4, 0, 4));
        BlockPos other = helper.absolutePos(new BlockPos(3, 0, 3));
        EditorServer.handleSymmetry(new EditorSymmetryC2SPacket(new Symmetry(Symmetry.Mode.EAST_WEST,
                mid.getX() + other.getX() + 1, mid.getZ() + other.getZ() + 1)), player);
        BrushSettings symRaise = settings(helper, BrushTool.RAISE, BrushSettings.Mode.SCULPT, 2, 100, true, Mask.NONE, full);
        stroke(helper, player, symRaise, 1, 3, 3, 2);
        helper.assertBlockPresent(Blocks.STONE, new BlockPos(2, 3, 3));
        helper.assertBlockPresent(Blocks.STONE, new BlockPos(5, 3, 3));
        undo(player);
        same(helper, symBefore, "undo symmetry");
        EditorServer.handleSymmetry(new EditorSymmetryC2SPacket(Symmetry.NONE), player);
        helper.succeed();
    }

    /** A max-radius (48) 3D brush spreads across real ticks within the per-tick budget without hanging. */
    @GameTest(template = "empty8", timeoutTicks = 200)
    public static void sculptMaxRadiusSpreadsAcrossTicks(GameTestHelper helper) {
        clearPlot(helper);
        fill(helper, 0, 2, 1, 1, 5, 6, Blocks.STONE);
        ServerPlayer player = creator(helper, "SculptBigRadiusTester");
        BlockBox within = box(helper, 0, 1, 0, 7, 7, 7);
        Map<BlockPos, String> before = snapshot(helper);
        BrushSettings maxRaise = settings(helper, BrushTool.RAISE, BrushSettings.Mode.SCULPT,
                BrushSettings.MAX_RADIUS, 100, true, Mask.NONE, within);
        int savedBudget = ServerConfig.INSTANCE.editorBlocksPerTick;
        ServerConfig.INSTANCE.editorBlocksPerTick = 8192;
        BlockPos at = helper.absolutePos(new BlockPos(1, 3, 3));
        EditorServer.handleStroke(new EditorStrokeC2SPacket(STROKES.incrementAndGet(), maxRaise,
                new long[]{at.asLong()}, true), player);

        int[] ticks = {0};
        helper.onEachTick(() -> {
            ticks[0]++;
            if (!BuildQueue.isBuilding(player.getUUID())) {
                ServerConfig.INSTANCE.editorBlocksPerTick = savedBudget;
                helper.assertTrue(ticks[0] > 1, "radius 48 should span multiple ticks, finished in " + ticks[0]);
                helper.assertBlockPresent(Blocks.STONE, new BlockPos(2, 3, 3));
                undo(player);
                same(helper, before, "undo max radius");
                helper.succeed();
            }
        });
    }
}
