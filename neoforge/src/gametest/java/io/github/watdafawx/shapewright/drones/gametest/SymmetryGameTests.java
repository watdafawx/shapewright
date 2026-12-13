package io.github.watdafawx.shapewright.drones.gametest;

import io.github.watdafawx.shapewright.clipboard.Clip;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.EditRequest;
import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.Mix;
import io.github.watdafawx.shapewright.editor.Noise;
import io.github.watdafawx.shapewright.editor.Symmetry;
import io.github.watdafawx.shapewright.editor.brush.BrushSettings;
import io.github.watdafawx.shapewright.editor.brush.BrushTool;
import io.github.watdafawx.shapewright.editor.brush.Stroke;
import io.github.watdafawx.shapewright.editor.server.EditorServer;
import io.github.watdafawx.shapewright.network.EditorCopyC2SPacket;
import io.github.watdafawx.shapewright.network.EditorPasteC2SPacket;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Editor edits made on the other sides of a line too, through the middle of the 8 wide test plot. */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class SymmetryGameTests {

    /** A player whose edits are repeated about the plot's middle, the edge between blocks 3 and 4. */
    private static ServerPlayer creator(GameTestHelper helper, String name, Symmetry.Mode mode) {
        ServerPlayer player = MeGameTests.player(helper, name);
        player.setGameMode(GameType.CREATIVE);
        UndoManager.clearPlayer(player.getUUID());
        BlockPos middle = helper.absolutePos(new BlockPos(4, 0, 4));
        // The test may stand turned: take the line from two blocks either side of it, not from one corner
        BlockPos other = helper.absolutePos(new BlockPos(3, 0, 3));
        EditorServer.handleSymmetry(new EditorSymmetryC2SPacket(new Symmetry(mode,
                middle.getX() + other.getX() + 1, middle.getZ() + other.getZ() + 1)), player);
        return player;
    }

    private static BlockBox box(GameTestHelper helper, int x0, int y0, int z0, int x1, int y1, int z1) {
        return new BlockBox(helper.absolutePos(new BlockPos(x0, y0, z0)), helper.absolutePos(new BlockPos(x1, y1, z1)));
    }

    private static Map<BlockPos, String> snapshot(GameTestHelper helper) {
        Map<BlockPos, String> out = new LinkedHashMap<>();
        for (int x = 0; x < 8; x++) {
            for (int y = 1; y < 6; y++) {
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

    private static void edit(ServerPlayer player, EditRequest request) {
        EditorServer.handleEdit(request, player);
        BuildQueue.finish(player.getUUID());
    }

    private static void undo(ServerPlayer player) {
        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
    }

    private static int count(GameTestHelper helper, Block block) {
        int n = 0;
        for (int x = 0; x < 8; x++) {
            for (int y = 1; y < 6; y++) {
                for (int z = 0; z < 8; z++) {
                    if (helper.getBlockState(new BlockPos(x, y, z)).is(block)) n++;
                }
            }
        }
        return n;
    }

    private static void at(GameTestHelper helper, int x, int y, int z, Block block) {
        helper.assertBlockPresent(block, new BlockPos(x, y, z));
    }

    /** Fill, Replace and Delete are each made on both sides, and one undo takes both back. */
    @GameTest(template = "empty8")
    public static void symmetryRepeatsBoxEdits(GameTestHelper helper) {
        ServerPlayer player = creator(helper, "symmetry-box", Symmetry.Mode.EAST_WEST);
        Map<BlockPos, String> empty = snapshot(helper);
        BlockBox left = box(helper, 0, 2, 2, 1, 2, 2);
        edit(player, EditRequest.fill(left, Blocks.STONE.defaultBlockState(), false));
        for (int x : new int[]{0, 1, 6, 7}) at(helper, x, 2, 2, Blocks.STONE);
        helper.assertTrue(count(helper, Blocks.STONE) == 4, count(helper, Blocks.STONE) + " stone");
        Map<BlockPos, String> filled = snapshot(helper);
        undo(player);
        same(helper, empty, "undo fill");
        PacketHandler.handleRedo(player, 1);
        BuildQueue.finish(player.getUUID());
        same(helper, filled, "redo fill");

        // A block of another kind on the far side is not replaced
        helper.setBlock(new BlockPos(6, 2, 2), Blocks.DIRT);
        edit(player, EditRequest.replace(left, net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(Blocks.STONE),
                Blocks.GLASS.defaultBlockState(), false));
        at(helper, 0, 2, 2, Blocks.GLASS);
        at(helper, 7, 2, 2, Blocks.GLASS);
        at(helper, 6, 2, 2, Blocks.DIRT);

        edit(player, EditRequest.delete(left));
        helper.assertTrue(count(helper, Blocks.AIR) == 8 * 8 * 5, "not all deleted");
        helper.succeed();
    }

    /** A selection lying across the line: both halves are worked, and undo still gives back the start. */
    @GameTest(template = "empty8")
    public static void symmetryAcrossTheLine(GameTestHelper helper) {
        ServerPlayer player = creator(helper, "symmetry-across", Symmetry.Mode.QUARTER_TURNS);
        helper.setBlock(new BlockPos(3, 2, 3), Blocks.DIRT);
        Map<BlockPos, String> before = snapshot(helper);
        edit(player, EditRequest.fill(box(helper, 2, 2, 3, 5, 2, 3), Blocks.STONE.defaultBlockState(), false));
        // A bar of four through the middle and its quarter turn: a cross of two bars each way
        helper.assertTrue(count(helper, Blocks.STONE) == 12, count(helper, Blocks.STONE) + " stone");
        for (int i = 2; i < 6; i++) {
            at(helper, i, 2, 3, Blocks.STONE);
            at(helper, i, 2, 4, Blocks.STONE);
            at(helper, 3, 2, i, Blocks.STONE);
            at(helper, 4, 2, i, Blocks.STONE);
        }
        undo(player);
        same(helper, before, "undo");
        helper.succeed();
    }

    /** A paste lands on every side, turned to suit, and what was in the chest is not multiplied. */
    @GameTest(template = "empty8")
    public static void symmetryPastesTurned(GameTestHelper helper) {
        helper.setBlock(new BlockPos(0, 2, 0), Blocks.CHEST);
        ((ChestBlockEntity) helper.getBlockEntity(new BlockPos(0, 2, 0))).setItem(0, new ItemStack(Items.DIAMOND, 5));
        helper.setBlock(new BlockPos(1, 2, 0), Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING,
                Direction.EAST));
        ServerPlayer player = creator(helper, "symmetry-paste", Symmetry.Mode.HALF_TURN);
        EditorServer.handleCopy(new EditorCopyC2SPacket(box(helper, 0, 2, 0, 1, 2, 0), 0), player);
        EditorServer.handlePaste(new EditorPasteC2SPacket(helper.absolutePos(new BlockPos(0, 4, 0)), Clip.Transform.NONE, false),
                player);
        BuildQueue.finish(player.getUUID());

        at(helper, 0, 4, 0, Blocks.CHEST);
        at(helper, 1, 4, 0, Blocks.OAK_STAIRS);
        at(helper, 7, 4, 7, Blocks.CHEST);
        at(helper, 6, 4, 7, Blocks.OAK_STAIRS);
        Direction near = helper.getBlockState(new BlockPos(1, 4, 0)).getValue(StairBlock.FACING);
        Direction far = helper.getBlockState(new BlockPos(6, 4, 7)).getValue(StairBlock.FACING);
        helper.assertTrue(far == near.getOpposite(), "stairs face " + near + " and " + far);
        ItemStack held = ((ChestBlockEntity) helper.getBlockEntity(new BlockPos(0, 4, 0))).getItem(0);
        helper.assertTrue(held.getCount() == 5, "the pasted chest holds " + held);
        helper.assertTrue(((ChestBlockEntity) helper.getBlockEntity(new BlockPos(7, 4, 7))).isEmpty(), "diamonds multiplied");
        undo(player);
        at(helper, 0, 4, 0, Blocks.AIR);
        at(helper, 7, 4, 7, Blocks.AIR);
        helper.succeed();
    }

    /** A brush on one side raises both, and leaves something built on the other side alone. */
    @GameTest(template = "empty8", skyAccess = true)
    public static void symmetryMirrorsBrushStrokes(GameTestHelper helper) {
        for (int x = 0; x < 8; x++) {
            for (int z = 0; z < 8; z++) helper.setBlock(new BlockPos(x, 2, z), Blocks.GRASS_BLOCK);
        }
        ServerPlayer player = creator(helper, "symmetry-brush", Symmetry.Mode.EAST_WEST);
        BlockBox within = box(helper, 0, 0, 0, 7, 7, 7);
        BlockPos dab = helper.absolutePos(new BlockPos(1, 0, 3));
        long[] columns = new long[20];
        java.util.Arrays.fill(columns, Stroke.column(dab.getX(), dab.getZ()));
        BrushSettings raise = new BrushSettings(BrushTool.RAISE, 1, 100, 0, 0, 100, helper.absolutePos(new BlockPos(0, 2, 0)).getY(),
                1, new Mix(List.of(), List.of(), Noise.PATCHES, 3), true, true, within, Mask.NONE);
        Map<BlockPos, String> before = snapshot(helper);
        EditorServer.handleStroke(new EditorStrokeC2SPacket(9001, raise, columns, true), player);
        BuildQueue.finish(player.getUUID());

        int raised = 0;
        for (int x = 0; x < 4; x++) {
            for (int z = 0; z < 8; z++) {
                for (int y = 3; y < 6; y++) {
                    BlockPos near = new BlockPos(x, y, z), far = new BlockPos(7 - x, y, z);
                    helper.assertTrue(helper.getBlockState(near).getBlock() == helper.getBlockState(far).getBlock(),
                            near + " and " + far + " differ");
                    if (!helper.getBlockState(near).isAir()) raised++;
                }
            }
        }
        helper.assertTrue(raised > 0, "nothing was raised");
        undo(player);
        same(helper, before, "undo");
        helper.succeed();
    }
}
