package io.github.watdafawx.shapewright.drones.gametest;

import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.EditRequest;
import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.Mix;
import io.github.watdafawx.shapewright.editor.Noise;
import io.github.watdafawx.shapewright.editor.path.PathSettings;
import io.github.watdafawx.shapewright.editor.server.EditorServer;
import io.github.watdafawx.shapewright.network.EditorPathC2SPacket;
import io.github.watdafawx.shapewright.network.PacketHandler;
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

/** Masks, mixes and paths, server side. An undo must give back exactly what was there. */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class MaskPathGameTests {

    private static ServerPlayer creator(GameTestHelper helper, String name) {
        ServerPlayer player = MeGameTests.player(helper, name);
        player.setGameMode(GameType.CREATIVE);
        UndoManager.clearPlayer(player.getUUID());
        return player;
    }

    private static BlockBox box(GameTestHelper helper, int x0, int y0, int z0, int x1, int y1, int z1) {
        return new BlockBox(helper.absolutePos(new BlockPos(x0, y0, z0)), helper.absolutePos(new BlockPos(x1, y1, z1)));
    }

    private static void fill(GameTestHelper helper, int x0, int y0, int z0, int x1, int y1, int z1, Block block) {
        for (BlockPos pos : BlockPos.betweenClosed(x0, y0, z0, x1, y1, z1)) helper.setBlock(pos, block);
    }

    private static Map<BlockPos, Block> snapshot(GameTestHelper helper) {
        Map<BlockPos, Block> out = new LinkedHashMap<>();
        for (BlockPos pos : BlockPos.betweenClosed(0, 1, 0, 7, 7, 7)) {
            out.put(pos.immutable(), helper.getBlockState(pos).getBlock());
        }
        return out;
    }

    private static void same(GameTestHelper helper, Map<BlockPos, Block> expected, String step) {
        expected.forEach((pos, block) -> helper.assertTrue(helper.getBlockState(pos).is(block),
                step + " at " + pos + ": " + helper.getBlockState(pos) + " instead of " + block));
    }

    private static int count(GameTestHelper helper, int x0, int y0, int z0, int x1, int y1, int z1, Block block) {
        int n = 0;
        for (BlockPos pos : BlockPos.betweenClosed(x0, y0, z0, x1, y1, z1)) {
            if (helper.getBlockState(pos).is(block)) n++;
        }
        return n;
    }

    private static void check(GameTestHelper helper, int got, int expected, String what) {
        helper.assertTrue(got == expected, what + ": " + got + ", not " + expected);
    }

    private static void edit(ServerPlayer player, EditRequest request) {
        EditorServer.handleEdit(request, player);
        BuildQueue.finish(player.getUUID());
    }

    private static void undo(ServerPlayer player) {
        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
    }

    private static Mask only(Block block) {
        return new Mask(List.of(Block.getId(block.defaultBlockState())), false, Mask.NO_MIN, Mask.NO_MAX, 0, 90, false);
    }

    @GameTest(template = "empty8")
    public static void editorMaskByBlockAndHeight(GameTestHelper helper) {
        fill(helper, 1, 2, 1, 4, 3, 1, Blocks.STONE);
        fill(helper, 1, 2, 2, 4, 3, 2, Blocks.DIRT);
        ServerPlayer player = creator(helper, "editor-mask");
        Map<BlockPos, Block> before = snapshot(helper);
        BlockBox box = box(helper, 1, 2, 1, 4, 3, 2);

        edit(player, EditRequest.delete(box).withMask(only(Blocks.STONE)));
        check(helper, count(helper, 1, 2, 1, 4, 3, 1, Blocks.STONE), 0, "stone left");
        check(helper, count(helper, 1, 2, 2, 4, 3, 2, Blocks.DIRT), 8, "dirt left");
        undo(player);
        same(helper, before, "undo");

        // All but stone, and only the upper layer
        int upper = helper.absolutePos(new BlockPos(0, 3, 0)).getY();
        edit(player, EditRequest.delete(box).withMask(new Mask(List.of(Block.getId(Blocks.STONE.defaultBlockState())),
                true, upper, upper, 0, 90, false)));
        check(helper, count(helper, 1, 2, 1, 4, 3, 1, Blocks.STONE), 8, "stone left");
        check(helper, count(helper, 1, 2, 2, 4, 2, 2, Blocks.DIRT), 4, "lower dirt left");
        check(helper, count(helper, 1, 3, 2, 4, 3, 2, Blocks.DIRT), 0, "upper dirt left");
        undo(player);
        same(helper, before, "undo except");
        helper.succeed();
    }

    /** Surface is read before anything goes: a delete must not eat its way in layer by layer. */
    @GameTest(template = "empty8")
    public static void editorMaskSurfaceTakesOneSkin(GameTestHelper helper) {
        fill(helper, 1, 2, 1, 5, 6, 5, Blocks.STONE);
        ServerPlayer player = creator(helper, "editor-skin");
        Map<BlockPos, Block> before = snapshot(helper);
        edit(player, EditRequest.delete(box(helper, 1, 2, 1, 5, 6, 5))
                .withMask(new Mask(List.of(), false, Mask.NO_MIN, Mask.NO_MAX, 0, 90, true)));
        // The 3 x 3 x 3 heart stays, and the bottom face: it rests on the test's floor
        check(helper, count(helper, 2, 3, 2, 4, 5, 4, Blocks.STONE), 27, "heart");
        check(helper, count(helper, 1, 6, 1, 5, 6, 5, Blocks.STONE), 0, "top");
        undo(player);
        same(helper, before, "undo");
        helper.succeed();
    }

    @GameTest(template = "empty8")
    public static void editorFillsAMix(GameTestHelper helper) {
        ServerPlayer player = creator(helper, "editor-mix");
        Mix mix = new Mix(List.of(Block.getId(Blocks.STONE.defaultBlockState()),
                Block.getId(Blocks.ANDESITE.defaultBlockState())), List.of(50, 50), Noise.SPECKLE, 1);
        edit(player, EditRequest.fill(box(helper, 0, 2, 0, 5, 4, 5), Blocks.DIRT.defaultBlockState(), false).withMix(mix));
        int stone = count(helper, 0, 2, 0, 5, 4, 5, Blocks.STONE), andesite = count(helper, 0, 2, 0, 5, 4, 5, Blocks.ANDESITE);
        check(helper, stone + andesite, 108, "filled");
        helper.assertTrue(stone > 25 && andesite > 25, "lopsided: " + stone + " stone, " + andesite + " andesite");
        undo(player);
        check(helper, count(helper, 0, 2, 0, 5, 4, 5, Blocks.AIR), 108, "undone");

        // A door has two halves: not something to scatter
        edit(player, EditRequest.fill(box(helper, 0, 2, 0, 5, 4, 5), Blocks.DIRT.defaultBlockState(), false)
                .withMix(new Mix(List.of(Block.getId(Blocks.OAK_DOOR.defaultBlockState())), List.of(1), Noise.PATCHES, 1)));
        check(helper, count(helper, 0, 2, 0, 5, 4, 5, Blocks.AIR), 108, "doors refused");
        helper.succeed();
    }

    private static void path(ServerPlayer player, GameTestHelper helper, PathSettings settings, Block block, Mask mask,
                             BlockPos... points) {
        List<BlockPos> absolute = java.util.Arrays.stream(points).map(helper::absolutePos).toList();
        Mix mix = block == null ? Mix.NONE
                : new Mix(List.of(Block.getId(block.defaultBlockState())), List.of(1), Noise.PATCHES, 3);
        EditorServer.handlePath(new EditorPathC2SPacket(absolute, settings, mix, mask), player);
        BuildQueue.finish(player.getUUID());
    }

    private static PathSettings road(int width, boolean level) {
        return new PathSettings(PathSettings.Mode.ROAD, width, level, 0, 0, 0, false, true, true);
    }

    /** A road from one end to the other, through a hump that it cuts and a dip that it fills. */
    @GameTest(template = "empty8", skyAccess = true)
    public static void editorRoadCutsAndFills(GameTestHelper helper) {
        fill(helper, 0, 1, 0, 7, 2, 7, Blocks.DIRT);
        fill(helper, 0, 3, 0, 7, 3, 7, Blocks.GRASS_BLOCK);
        fill(helper, 3, 3, 0, 3, 4, 7, Blocks.DIRT);
        fill(helper, 3, 5, 0, 3, 5, 7, Blocks.GRASS_BLOCK);
        fill(helper, 5, 3, 0, 5, 3, 7, Blocks.AIR);
        helper.setBlock(new BlockPos(1, 4, 3), Blocks.DANDELION);
        ServerPlayer player = creator(helper, "editor-road");
        Map<BlockPos, Block> before = snapshot(helper);

        path(player, helper, road(3, true), Blocks.GRAVEL, Mask.NONE, new BlockPos(1, 3, 3), new BlockPos(6, 3, 3));
        check(helper, count(helper, 1, 3, 2, 6, 3, 4, Blocks.GRAVEL), 18, "gravel");
        check(helper, count(helper, 3, 4, 2, 3, 5, 4, Blocks.AIR), 6, "hump cut");
        check(helper, count(helper, 1, 4, 3, 1, 4, 3, Blocks.AIR), 1, "flower gone");
        // Beside the road the hump and the dip stay as they were
        check(helper, count(helper, 3, 5, 6, 3, 5, 6, Blocks.GRASS_BLOCK), 1, "hump beside");
        check(helper, count(helper, 5, 3, 6, 5, 3, 6, Blocks.AIR), 1, "dip beside");
        undo(player);
        same(helper, before, "undo");

        // Following the ground it climbs the hump
        path(player, helper, road(1, false), Blocks.GRAVEL, Mask.NONE, new BlockPos(1, 3, 3), new BlockPos(6, 3, 3));
        helper.assertBlockPresent(Blocks.GRAVEL, new BlockPos(3, 5, 3));
        helper.assertBlockPresent(Blocks.GRAVEL, new BlockPos(5, 2, 3));
        helper.assertBlockPresent(Blocks.GRASS_BLOCK, new BlockPos(3, 5, 2));
        undo(player);
        same(helper, before, "undo following");

        // Masked to grass, the dirt under the dip is left alone
        path(player, helper, road(1, false), Blocks.GRAVEL, only(Blocks.GRASS_BLOCK), new BlockPos(1, 3, 3),
                new BlockPos(6, 3, 3));
        helper.assertBlockPresent(Blocks.DIRT, new BlockPos(5, 2, 3));
        helper.assertBlockPresent(Blocks.GRAVEL, new BlockPos(2, 3, 3));
        undo(player);
        same(helper, before, "undo masked");
        helper.succeed();
    }

    @GameTest(template = "empty8")
    public static void editorTubeRunsThroughTheAir(GameTestHelper helper) {
        helper.setBlock(new BlockPos(3, 4, 3), Blocks.STONE);
        ServerPlayer player = creator(helper, "editor-tube");
        Map<BlockPos, Block> before = snapshot(helper);
        PathSettings thin = new PathSettings(PathSettings.Mode.TUBE, 1, false, 0, 0, 0, false, true, true);

        path(player, helper, thin, Blocks.OAK_FENCE, Mask.NONE, new BlockPos(1, 4, 3), new BlockPos(6, 4, 3));
        check(helper, count(helper, 1, 4, 3, 6, 4, 3, Blocks.OAK_FENCE), 5, "fences");
        helper.assertBlockPresent(Blocks.STONE, new BlockPos(3, 4, 3));
        helper.assertTrue(helper.getBlockState(new BlockPos(5, 4, 3)).getValue(net.minecraft.world.level.block.FenceBlock.EAST),
                "not joined");
        undo(player);
        same(helper, before, "undo");

        // Sagging two blocks in the middle, going through what is there
        PathSettings cable = new PathSettings(PathSettings.Mode.TUBE, 1, false, 0, 0, 2, true, true, true);
        path(player, helper, cable, Blocks.OAK_PLANKS, Mask.NONE, new BlockPos(1, 5, 3), new BlockPos(6, 5, 3));
        helper.assertBlockPresent(Blocks.OAK_PLANKS, new BlockPos(1, 5, 3));
        helper.assertBlockPresent(Blocks.OAK_PLANKS, new BlockPos(3, 3, 3));
        undo(player);
        same(helper, before, "undo cable");

        // A tube needs something to be made of
        path(player, helper, thin, null, Mask.NONE, new BlockPos(1, 4, 3), new BlockPos(6, 4, 3));
        same(helper, before, "nothing to build with");
        helper.succeed();
    }
}
