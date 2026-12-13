package io.github.watdafawx.shapewright.drones.gametest;

import com.mojang.authlib.GameProfile;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.server.EditorServer;
import io.github.watdafawx.shapewright.network.EditorRegenC2SPacket;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** World gen run again over a selection, in the flat overworld and, for real terrain, in the Nether. */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class RegenGameTests {

    private static ServerPlayer creator(ServerLevel level, String name) {
        ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(UUID.nameUUIDFromBytes(name.getBytes()), name));
        player.setGameMode(GameType.CREATIVE);
        UndoManager.clearPlayer(player.getUUID());
        return player;
    }

    private static Map<BlockPos, BlockState> snapshot(ServerLevel level, BlockBox box) {
        Map<BlockPos, BlockState> out = new LinkedHashMap<>();
        for (BlockPos pos : BlockPos.betweenClosed(box.min(), box.max())) out.put(pos.immutable(), level.getBlockState(pos));
        return out;
    }

    private static int differing(ServerLevel level, Map<BlockPos, BlockState> from) {
        return (int) from.entrySet().stream().filter(e -> level.getBlockState(e.getKey()) != e.getValue()).count();
    }

    private static void regen(ServerPlayer player, BlockBox box, boolean newSeed, boolean gapsOnly) {
        EditorServer.handleRegen(new EditorRegenC2SPacket(box, 0, false, newSeed, gapsOnly, Mask.NONE), player);
        BuildQueue.finish(player.getUUID());
    }

    private static void undo(ServerPlayer player) {
        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
    }

    /** The dirt under the test's plot, below its surface so the test structure is not in it. */
    private static BlockBox under(GameTestHelper helper) {
        BlockPos at = helper.absolutePos(new BlockPos(1, 1, 1));
        return new BlockBox(new BlockPos(at.getX(), -63, at.getZ()), new BlockPos(at.getX() + 4, -62, at.getZ() + 4));
    }

    @GameTest(template = "empty8")
    public static void editorRegenPutsTheGroundBack(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = creator(level, "editor-regen");
        BlockBox box = under(helper);
        // The test framework lays its own stone under the plot: start from what world gen makes of it
        regen(player, box, false, false);
        helper.assertTrue(level.getBlockState(box.max()).is(Blocks.DIRT), "not the flat world's dirt");
        UndoManager.clearPlayer(player.getUUID());
        Map<BlockPos, BlockState> before = snapshot(level, box);
        BlockPos hole = box.min(), diamond = box.min().offset(2, 1, 2);
        level.setBlock(hole, Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(diamond, Blocks.DIAMOND_BLOCK.defaultBlockState(), 2);

        regen(player, box, false, true);
        helper.assertTrue(level.getBlockState(hole) == before.get(hole), "the gap was not filled");
        helper.assertTrue(level.getBlockState(diamond).is(Blocks.DIAMOND_BLOCK), "gaps only replaced a block");
        undo(player);
        helper.assertTrue(level.getBlockState(hole).isAir(), "undo did not reopen the hole");

        regen(player, box, false, false);
        helper.assertTrue(differing(level, before) == 0, differing(level, before) + " blocks differ: " + before.entrySet().stream()
                .filter(e -> level.getBlockState(e.getKey()) != e.getValue()).limit(3)
                .map(e -> e.getKey() + " was " + e.getValue() + " is " + level.getBlockState(e.getKey())).toList());
        undo(player);
        helper.assertTrue(level.getBlockState(diamond).is(Blocks.DIAMOND_BLOCK), "undo did not bring the diamond back");
        PacketHandler.handleRedo(player, 1);
        BuildQueue.finish(player.getUUID());
        helper.assertTrue(differing(level, before) == 0, "redo");
        helper.succeed();
    }

    /** Real terrain: the same seed gives back what was there, another seed something else. */
    @GameTest(template = "empty8", timeoutTicks = 1200)
    public static void editorRegenRunsRealWorldGen(GameTestHelper helper) {
        ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);
        ServerPlayer player = creator(nether, "editor-regen-nether");
        BlockBox box = new BlockBox(new BlockPos(4000, 20, 4000), new BlockPos(4015, 110, 4015));
        nether.getChunk(box.min());
        Map<BlockPos, BlockState> before = snapshot(nether, box);
        for (BlockPos pos : BlockPos.betweenClosed(box.min(), box.min().offset(7, 40, 7))) {
            nether.setBlock(pos, Blocks.GOLD_BLOCK.defaultBlockState(), 2);
        }
        int damaged = differing(nether, before);

        regen(player, box, false, false);
        // Decoration that spills over chunk borders depends on the order the neighbours came: a few may differ
        int left = differing(nether, before);
        helper.assertTrue(left < before.size() / 200, left + " of " + damaged + " damaged blocks still differ");

        Map<BlockPos, BlockState> restored = snapshot(nether, box);
        regen(player, box, true, false);
        int rolled = differing(nether, before);
        helper.assertTrue(rolled > before.size() / 20, "a new seed changed only " + rolled);
        undo(player);
        helper.assertTrue(differing(nether, restored) == 0, "undo of the new seed: " + differing(nether, restored) + " of "
                + rolled + " differ, " + restored.entrySet().stream().filter(e -> nether.getBlockState(e.getKey()) != e.getValue())
                .limit(3).map(e -> e.getKey() + " was " + e.getValue() + " is " + nether.getBlockState(e.getKey())).toList());
        helper.succeed();
    }

    /** More chunks than one batch: every one of them is put back, and undo takes all of it as one step. */
    @GameTest(template = "empty8", timeoutTicks = 2400)
    public static void editorRegenWorksThroughBatches(GameTestHelper helper) {
        ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);
        ServerPlayer player = creator(nether, "editor-regen-batches");
        BlockBox box = new BlockBox(new BlockPos(6000, 20, 6000), new BlockPos(6000 + 19 * 16 - 1, 40, 6015));
        for (int x = 6000; x <= box.max().getX(); x += 16) nether.getChunk(new BlockPos(x, 20, 6000));
        // The test world is kept between runs: start from what world gen makes of it
        regen(player, box, false, false);
        UndoManager.clearPlayer(player.getUUID());
        Map<BlockPos, BlockState> before = snapshot(nether, box);
        // Something to repair in every chunk
        for (int x = 6000; x <= box.max().getX(); x += 16) {
            for (BlockPos pos : BlockPos.betweenClosed(x + 2, 22, 6002, x + 5, 25, 6005)) {
                nether.setBlock(pos, Blocks.GOLD_BLOCK.defaultBlockState(), 2);
            }
        }
        Map<BlockPos, BlockState> damaged = snapshot(nether, box);

        regen(player, box, false, false);
        int left = differing(nether, before);
        helper.assertTrue(left < before.size() / 200, left + " blocks still differ " + before.entrySet().stream()
                .filter(e -> nether.getBlockState(e.getKey()) != e.getValue()).limit(3)
                .map(e -> e.getKey() + " was " + e.getValue() + " is " + nether.getBlockState(e.getKey())).toList());
        undo(player);
        helper.assertTrue(differing(nether, damaged) == 0, "one undo left " + differing(nether, damaged));
        helper.succeed();
    }
}
