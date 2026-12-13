package io.github.watdafawx.shapewright.drones.gametest;

import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.brush.BrushSettings;
import io.github.watdafawx.shapewright.editor.brush.BrushTool;
import io.github.watdafawx.shapewright.editor.brush.Stroke;
import io.github.watdafawx.shapewright.editor.server.EditorServer;
import io.github.watdafawx.shapewright.network.EditorStrokeC2SPacket;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.Mix;
import io.github.watdafawx.shapewright.editor.Noise;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The editor's brushes, server side: a small meadow with a hill, a tree and a plank block, brushed and then
 * undone. Strokes are kept to the meadow with "inside selection", so the tests leave each other alone.
 */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class BrushGameTests {

    /** Height of the meadow's grass, and its size along x and z. */
    private static final int GROUND = 2, SIZE = 7;
    private static final BlockPos TREE = new BlockPos(5, GROUND + 1, 1), PLANKS = new BlockPos(1, GROUND + 1, 5);
    private static final AtomicInteger STROKES = new AtomicInteger(1000);

    private static ServerPlayer creator(GameTestHelper helper, String name) {
        ServerPlayer player = MeGameTests.player(helper, name);
        player.setGameMode(GameType.CREATIVE);
        UndoManager.clearPlayer(player.getUUID());
        return player;
    }

    private static void meadow(GameTestHelper helper) {
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                helper.setBlock(new BlockPos(x, GROUND - 1, z), Blocks.DIRT);
                helper.setBlock(new BlockPos(x, GROUND, z), Blocks.GRASS_BLOCK);
            }
        }
    }

    /** A hill in the middle, a tree with a flower beside it, and something built. */
    private static void furnish(GameTestHelper helper) {
        meadow(helper);
        for (int x = 2; x <= 4; x++) {
            for (int z = 2; z <= 4; z++) {
                helper.setBlock(new BlockPos(x, GROUND, z), Blocks.DIRT);
                helper.setBlock(new BlockPos(x, GROUND + 1, z), Blocks.DIRT);
                helper.setBlock(new BlockPos(x, GROUND + 2, z), Blocks.GRASS_BLOCK);
            }
        }
        helper.setBlock(TREE, Blocks.OAK_LOG);
        helper.setBlock(TREE.above(), Blocks.OAK_LOG);
        helper.setBlock(TREE.above(2), Blocks.OAK_LEAVES);
        helper.setBlock(new BlockPos(5, GROUND + 1, 3), Blocks.DANDELION);
        helper.setBlock(PLANKS, Blocks.OAK_PLANKS);
    }

    private static Map<BlockPos, String> snapshot(GameTestHelper helper) {
        Map<BlockPos, String> out = new LinkedHashMap<>();
        for (int x = 0; x < SIZE; x++) {
            for (int y = 1; y < 8; y++) {
                for (int z = 0; z < SIZE; z++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    out.put(pos, helper.getBlockState(pos).getBlock().toString());
                }
            }
        }
        return out;
    }

    private static void same(GameTestHelper helper, Map<BlockPos, String> expected, String step) {
        snapshot(helper).forEach((pos, seen) -> helper.assertTrue(seen.equals(expected.get(pos)),
                step + " at " + pos + ": " + seen + " instead of " + expected.get(pos)));
    }

    private static BrushSettings settings(GameTestHelper helper, BrushTool tool, int radius, int strength,
                                          List<Integer> paint) {
        BlockBox within = new BlockBox(helper.absolutePos(new BlockPos(0, 0, 0)),
                helper.absolutePos(new BlockPos(SIZE - 1, 7, SIZE - 1)));
        return new BrushSettings(tool, radius, 100, 0, 0, strength, helper.absolutePos(new BlockPos(0, GROUND, 0)).getY(),
                1, new Mix(paint, paint.stream().map(id -> 1).toList(), Noise.PATCHES, 3), true, true, within, Mask.NONE);
    }

    /** One whole stroke of dabs at a column of the meadow. */
    private static void stroke(GameTestHelper helper, ServerPlayer player, BrushSettings settings, int x, int z, int dabs) {
        BlockPos at = helper.absolutePos(new BlockPos(x, 0, z));
        long[] columns = new long[dabs];
        java.util.Arrays.fill(columns, Stroke.column(at.getX(), at.getZ()));
        EditorServer.handleStroke(new EditorStrokeC2SPacket(STROKES.incrementAndGet(), settings, columns, true), player);
        BuildQueue.finish(player.getUUID());
    }

    private static void check(GameTestHelper helper, int x, int y, int z, Block block, String step) {
        BlockPos pos = new BlockPos(x, y, z);
        helper.assertTrue(helper.getBlockState(pos).is(block),
                step + ": " + helper.getBlockState(pos).getBlock() + " at " + pos + ", not " + block);
    }

    @GameTest(template = "empty8", skyAccess = true)
    public static void brushFlattenLevelsTheMeadow(GameTestHelper helper) {
        ServerPlayer player = creator(helper, "FlattenTester");
        furnish(helper);
        Map<BlockPos, String> before = snapshot(helper);
        stroke(helper, player, settings(helper, BrushTool.FLATTEN, 8, 50, List.of()), 3, 3, 3);
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                if (x == PLANKS.getX() && z == PLANKS.getZ()) continue;
                check(helper, x, GROUND, z, Blocks.GRASS_BLOCK, "flatten");
                for (int y = GROUND + 1; y < 8; y++) check(helper, x, y, z, Blocks.AIR, "flatten");
            }
        }
        check(helper, PLANKS.getX(), PLANKS.getY(), PLANKS.getZ(), Blocks.OAK_PLANKS, "something built stays");
        Map<BlockPos, String> flat = snapshot(helper);
        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
        same(helper, before, "undo");
        PacketHandler.handleRedo(player, 1);
        BuildQueue.finish(player.getUUID());
        same(helper, flat, "redo");
        helper.succeed();
    }

    @GameTest(template = "empty8", skyAccess = true)
    public static void brushFlattenMakesARamp(GameTestHelper helper) {
        ServerPlayer player = creator(helper, "SlopeTester");
        meadow(helper);
        Map<BlockPos, String> before = snapshot(helper);
        BrushSettings level = settings(helper, BrushTool.FLATTEN, 8, 50, List.of());
        BlockPos high = helper.absolutePos(new BlockPos(0, GROUND + 3, 3));
        BlockPos low = helper.absolutePos(new BlockPos(3, GROUND, 3));
        BrushSettings ramp = new BrushSettings(level.tool(), level.radius(), 100, 0, 0, 50, low.getY(), 1, level.mix(),
                true, true, level.within(), Mask.NONE, new BrushSettings.Slope(high.getX(), high.getY(), high.getZ(),
                low.getX(), low.getY(), low.getZ()));
        stroke(helper, player, ramp, 3, 3, 1);
        for (int x = 0; x < SIZE; x++) {
            int top = GROUND + Math.max(0, 3 - x);
            check(helper, x, top, 3, Blocks.GRASS_BLOCK, "ramp");
            check(helper, x, top + 1, 3, Blocks.AIR, "over the ramp");
        }
        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
        same(helper, before, "undo");
        helper.succeed();
    }

    @GameTest(template = "empty8", skyAccess = true)
    public static void brushRaiseLowerAndPaint(GameTestHelper helper) {
        ServerPlayer player = creator(helper, "RaiseTester");
        meadow(helper);
        Map<BlockPos, String> before = snapshot(helper);

        stroke(helper, player, settings(helper, BrushTool.RAISE, 1, 100, List.of()), 3, 3, 2);
        check(helper, 3, GROUND + 2, 3, Blocks.GRASS_BLOCK, "raise");
        check(helper, 3, GROUND + 1, 3, Blocks.DIRT, "raise");
        check(helper, 3, GROUND, 3, Blocks.DIRT, "raise turns the covered grass to dirt");
        check(helper, 0, GROUND + 1, 0, Blocks.AIR, "outside the brush");

        stroke(helper, player, settings(helper, BrushTool.LOWER, 1, 100, List.of()), 3, 3, 3);
        check(helper, 3, GROUND - 1, 3, Blocks.GRASS_BLOCK, "lower");
        check(helper, 3, GROUND, 3, Blocks.AIR, "lower");

        List<Integer> cobble = List.of(Block.getId(Blocks.COBBLESTONE.defaultBlockState()));
        stroke(helper, player, settings(helper, BrushTool.PAINT, 1, 50, cobble), 1, 1, 4);
        check(helper, 1, GROUND, 1, Blocks.COBBLESTONE, "paint");
        check(helper, 1, GROUND - 1, 1, Blocks.DIRT, "paint goes one deep");

        PacketHandler.handleUndo(player, 3);
        BuildQueue.finish(player.getUUID());
        same(helper, before, "three undos");
        helper.succeed();
    }
}
