package io.github.watdafawx.shapewright.drones.gametest;

import io.github.watdafawx.shapewright.clipboard.Clip;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.EditRequest;
import io.github.watdafawx.shapewright.editor.MoveRequest;
import io.github.watdafawx.shapewright.editor.Voxels;
import io.github.watdafawx.shapewright.editor.server.EditorServer;
import io.github.watdafawx.shapewright.network.EditorCopyC2SPacket;
import io.github.watdafawx.shapewright.network.EditorPasteC2SPacket;
import io.github.watdafawx.shapewright.network.EditorMoveC2SPacket;
import io.github.watdafawx.shapewright.network.EditorSelectionC2SPacket;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The editor's selections of any shape, and moving them. As in {@link EditorGameTests}, a snapshot of the
 * area taken before is what an undo must give back exactly.
 */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class MoveGameTests {

    private static ServerPlayer creator(GameTestHelper helper, String name) {
        ServerPlayer player = MeGameTests.player(helper, name);
        player.setGameMode(GameType.CREATIVE);
        UndoManager.clearPlayer(player.getUUID());
        return player;
    }

    private static BlockBox box(GameTestHelper helper, int x0, int y0, int z0, int x1, int y1, int z1) {
        return new BlockBox(helper.absolutePos(new BlockPos(x0, y0, z0)), helper.absolutePos(new BlockPos(x1, y1, z1)));
    }

    /** A chest with diamonds, stairs facing east and a door, at x 1 to 3 of the row z = 1. */
    private static void furnish(GameTestHelper helper) {
        helper.setBlock(new BlockPos(1, 2, 1), Blocks.CHEST);
        ((ChestBlockEntity) helper.getBlockEntity(new BlockPos(1, 2, 1))).setItem(4, new ItemStack(Items.DIAMOND, 5));
        helper.setBlock(new BlockPos(2, 2, 1), Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST));
        BlockState door = Blocks.OAK_DOOR.defaultBlockState();
        helper.setBlock(new BlockPos(3, 2, 1), door.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
        helper.setBlock(new BlockPos(3, 3, 1), door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
    }

    private static Map<BlockPos, String> snapshot(GameTestHelper helper) {
        Map<BlockPos, String> out = new LinkedHashMap<>();
        for (int x = 0; x < 8; x++) {
            for (int y = 1; y < 6; y++) {
                for (int z = 0; z < 8; z++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    String seen = helper.getBlockState(pos).toString();
                    if (helper.getBlockState(pos).is(Blocks.CHEST)) {
                        seen += ((ChestBlockEntity) helper.getBlockEntity(pos)).getItem(4);
                    }
                    out.put(pos, seen);
                }
            }
        }
        return out;
    }

    private static void same(GameTestHelper helper, Map<BlockPos, String> expected, String step) {
        snapshot(helper).forEach((pos, seen) -> helper.assertTrue(seen.equals(expected.get(pos)),
                step + " at " + pos + ": " + seen + " instead of " + expected.get(pos)));
    }

    private static void at(GameTestHelper helper, int x, int y, int z, Block block) {
        helper.assertBlockPresent(block, new BlockPos(x, y, z));
    }

    private static void diamonds(GameTestHelper helper, int x, int y, int z) {
        at(helper, x, y, z, Blocks.CHEST);
        ItemStack held = ((ChestBlockEntity) helper.getBlockEntity(new BlockPos(x, y, z))).getItem(4);
        helper.assertTrue(held.is(Items.DIAMOND) && held.getCount() == 5, "chest at " + x + " holds " + held);
    }

    private static void noDrops(GameTestHelper helper) {
        BlockBox all = box(helper, 0, 1, 0, 7, 5, 7);
        int drops = helper.getLevel().getEntitiesOfClass(ItemEntity.class,
                new AABB(all.min()).minmax(new AABB(all.max()))).size();
        helper.assertTrue(drops == 0, drops + " items dropped");
    }

    private static void move(ServerPlayer player, MoveRequest request) {
        EditorServer.handleMove(new EditorMoveC2SPacket(request), player);
        BuildQueue.finish(player.getUUID());
    }

    /** Moved by (dx, dy, dz) without turning. */
    private static MoveRequest shift(BlockBox box, int dx, int dy, int dz, boolean copy) {
        return new MoveRequest(box, 0, Clip.Transform.NONE, box.min().offset(dx, dy, dz), copy, false);
    }

    private static void undo(ServerPlayer player) {
        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
    }

    private static void upload(ServerPlayer player, int id, Voxels voxels) {
        long[] cubes = voxels.cubeKeys();
        long[][] words = new long[cubes.length][];
        for (int i = 0; i < cubes.length; i++) words[i] = voxels.cubeWords(cubes[i]);
        EditorServer.handleSelection(new EditorSelectionC2SPacket(id, 0, 1, cubes, words), player);
    }

    /** Moving one block along lands on itself: every block must be read before any is put down. */
    @GameTest(template = "empty8")
    public static void editorMoveOverItself(GameTestHelper helper) {
        furnish(helper);
        ServerPlayer player = creator(helper, "editor-move");
        Map<BlockPos, String> before = snapshot(helper);
        // Only the door's lower half is selected: the upper one comes along
        move(player, shift(box(helper, 1, 2, 1, 3, 2, 1), 1, 0, 0, false));

        at(helper, 1, 2, 1, Blocks.AIR);
        diamonds(helper, 2, 2, 1);
        at(helper, 3, 2, 1, Blocks.OAK_STAIRS);
        at(helper, 4, 2, 1, Blocks.OAK_DOOR);
        at(helper, 4, 3, 1, Blocks.OAK_DOOR);
        at(helper, 3, 3, 1, Blocks.AIR);
        noDrops(helper);
        Map<BlockPos, String> moved = snapshot(helper);

        undo(player);
        same(helper, before, "undo");
        PacketHandler.handleRedo(player, 1);
        BuildQueue.finish(player.getUUID());
        same(helper, moved, "redo");
        helper.succeed();
    }

    @GameTest(template = "empty8")
    public static void editorTurnsAndMirrors(GameTestHelper helper) {
        furnish(helper);
        ServerPlayer player = creator(helper, "editor-turn");
        Map<BlockPos, String> before = snapshot(helper);
        BlockBox box = box(helper, 1, 2, 1, 2, 2, 1);

        // A quarter turn clockwise puts the row along z, the stairs facing south
        move(player, new MoveRequest(box, 0, Clip.Transform.NONE.turn(1), helper.absolutePos(new BlockPos(5, 2, 3)), false, false));
        diamonds(helper, 5, 2, 3);
        at(helper, 5, 2, 4, Blocks.OAK_STAIRS);
        helper.assertTrue(helper.getBlockState(new BlockPos(5, 2, 4)).getValue(StairBlock.FACING) == Direction.SOUTH,
                "not turned");
        at(helper, 1, 2, 1, Blocks.AIR);
        undo(player);
        same(helper, before, "undo turn");

        // Mirrored east to west the stairs come first and face the other way
        move(player, new MoveRequest(box, 0, Clip.Transform.NONE.flip(Direction.Axis.X), box.min(), false, false));
        at(helper, 1, 2, 1, Blocks.OAK_STAIRS);
        diamonds(helper, 2, 2, 1);
        helper.assertTrue(helper.getBlockState(new BlockPos(1, 2, 1)).getValue(StairBlock.FACING) == Direction.WEST,
                "not mirrored");
        undo(player);
        same(helper, before, "undo mirror");
        helper.succeed();
    }

    @GameTest(template = "empty8")
    public static void editorCopiesWithContents(GameTestHelper helper) {
        furnish(helper);
        ServerPlayer player = creator(helper, "editor-copy");
        Map<BlockPos, String> before = snapshot(helper);
        move(player, shift(box(helper, 1, 2, 1, 3, 3, 1), 0, 0, 3, true));

        for (int z : new int[]{1, 4}) {
            diamonds(helper, 1, 2, z);
            at(helper, 2, 2, z, Blocks.OAK_STAIRS);
            at(helper, 3, 2, z, Blocks.OAK_DOOR);
            at(helper, 3, 3, z, Blocks.OAK_DOOR);
        }
        noDrops(helper);
        undo(player);
        same(helper, before, "undo");
        helper.succeed();
    }

    /** Copies in a row, each a step on from the last, taken back in one go. */
    @GameTest(template = "empty8")
    public static void editorStacksCopies(GameTestHelper helper) {
        furnish(helper);
        ServerPlayer player = creator(helper, "editor-stack");
        Map<BlockPos, String> before = snapshot(helper);
        BlockBox box = box(helper, 1, 2, 1, 2, 2, 1);
        // Two along z at a time, three times
        move(player, new MoveRequest(box, 0, Clip.Transform.NONE, box.min().offset(0, 0, 2), false, false, 3));
        for (int z : new int[]{1, 3, 5, 7}) {
            diamonds(helper, 1, 2, z);
            at(helper, 2, 2, z, Blocks.OAK_STAIRS);
        }
        undo(player);
        same(helper, before, "undo");
        helper.succeed();
    }

    /** Draining takes water and lava, and dries what only holds water. */
    @GameTest(template = "empty8")
    public static void editorDrains(GameTestHelper helper) {
        ServerPlayer player = creator(helper, "editor-drain");
        for (int x = 0; x < 6; x++) {
            for (int z : new int[]{1, 5}) helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
        }
        helper.setBlock(new BlockPos(1, 2, 1), Blocks.WATER);
        // Away from the water, or the two make obsidian before anything drains them
        helper.setBlock(new BlockPos(1, 2, 5), Blocks.LAVA);
        helper.setBlock(new BlockPos(3, 2, 1), Blocks.OAK_SLAB.defaultBlockState()
                .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED, true));
        helper.setBlock(new BlockPos(4, 2, 1), Blocks.STONE);
        EditorServer.handleEdit(EditRequest.drain(box(helper, 1, 2, 1, 4, 2, 5)), player);
        BuildQueue.finish(player.getUUID());
        at(helper, 1, 2, 1, Blocks.AIR);
        at(helper, 1, 2, 5, Blocks.AIR);
        at(helper, 3, 2, 1, Blocks.OAK_SLAB);
        helper.assertTrue(helper.getBlockState(new BlockPos(3, 2, 1)).getFluidState().isEmpty(), "still waterlogged");
        at(helper, 4, 2, 1, Blocks.STONE);
        helper.succeed();
    }

    /** A selection that is not a box: only its blocks are filled, deleted or moved. */
    @GameTest(template = "empty8")
    public static void editorWorksOnAnyShape(GameTestHelper helper) {
        ServerPlayer player = creator(helper, "editor-shape");
        for (int x = 1; x <= 5; x++) helper.setBlock(new BlockPos(x, 2, 1), Blocks.STONE);
        Map<BlockPos, String> before = snapshot(helper);
        BlockPos first = helper.absolutePos(new BlockPos(1, 2, 1));
        Voxels ends = new Voxels();
        ends.add(first.getX(), first.getY(), first.getZ());
        ends.add(first.getX() + 4, first.getY(), first.getZ());

        upload(player, 7, ends);
        EditorServer.handleEdit(EditRequest.delete(ends.bounds()).withSelection(7), player);
        BuildQueue.finish(player.getUUID());
        at(helper, 1, 2, 1, Blocks.AIR);
        at(helper, 2, 2, 1, Blocks.STONE);
        at(helper, 4, 2, 1, Blocks.STONE);
        at(helper, 5, 2, 1, Blocks.AIR);
        undo(player);
        same(helper, before, "undo delete");

        upload(player, 8, ends);
        move(player, new MoveRequest(ends.bounds(), 8, Clip.Transform.NONE, ends.bounds().min().above(), false, false));
        for (int x = 1; x <= 5; x++) {
            boolean end = x == 1 || x == 5;
            at(helper, x, 2, 1, end ? Blocks.AIR : Blocks.STONE);
            at(helper, x, 3, 1, end ? Blocks.STONE : Blocks.AIR);
        }
        undo(player);
        same(helper, before, "undo move");

        // A selection that never arrived, or an old id, is refused and not taken for the box
        EditorServer.handleEdit(EditRequest.delete(ends.bounds()).withSelection(99), player);
        BuildQueue.finish(player.getUUID());
        same(helper, before, "unknown selection");
        helper.succeed();
    }

    private static void copy(ServerPlayer player, BlockBox box) {
        EditorServer.handleCopy(new EditorCopyC2SPacket(box, 0), player);
    }

    private static void paste(ServerPlayer player, BlockPos to, Clip.Transform turned, boolean air) {
        EditorServer.handlePaste(new EditorPasteC2SPacket(to, turned, air), player);
        BuildQueue.finish(player.getUUID());
    }

    /** What was copied is pasted as it was then, chest contents and all, however the original has changed. */
    @GameTest(template = "empty8")
    public static void editorPastesACopy(GameTestHelper helper) {
        furnish(helper);
        ServerPlayer player = creator(helper, "editor-paste");
        // Only the door's lower half is selected: the upper one comes along
        copy(player, box(helper, 1, 2, 1, 3, 2, 1));
        // Emptied first, or taking the chest away would spill it
        ((ChestBlockEntity) helper.getBlockEntity(new BlockPos(1, 2, 1))).clearContent();
        helper.setBlock(new BlockPos(1, 2, 1), Blocks.AIR);
        helper.setBlock(new BlockPos(2, 2, 4), Blocks.STONE);
        Map<BlockPos, String> before = snapshot(helper);

        paste(player, helper.absolutePos(new BlockPos(1, 2, 4)), Clip.Transform.NONE, false);
        diamonds(helper, 1, 2, 4);
        at(helper, 2, 2, 4, Blocks.OAK_STAIRS);
        at(helper, 3, 2, 4, Blocks.OAK_DOOR);
        at(helper, 3, 3, 4, Blocks.OAK_DOOR);
        noDrops(helper);
        Map<BlockPos, String> pasted = snapshot(helper);
        undo(player);
        same(helper, before, "undo paste");
        PacketHandler.handleRedo(player, 1);
        BuildQueue.finish(player.getUUID());
        same(helper, pasted, "redo paste");
        undo(player);

        // The copy's air (beside the door's upper half) clears only when asked for
        helper.setBlock(new BlockPos(1, 3, 4), Blocks.STONE);
        paste(player, helper.absolutePos(new BlockPos(1, 2, 4)), Clip.Transform.NONE, false);
        at(helper, 1, 3, 4, Blocks.STONE);
        undo(player);
        helper.setBlock(new BlockPos(1, 3, 4), Blocks.AIR);

        // Turned a quarter: the row runs along z, the stairs facing south
        paste(player, helper.absolutePos(new BlockPos(6, 2, 3)), Clip.Transform.NONE.turn(1), false);
        diamonds(helper, 6, 2, 3);
        at(helper, 6, 2, 4, Blocks.OAK_STAIRS);
        helper.assertTrue(helper.getBlockState(new BlockPos(6, 2, 4)).getValue(StairBlock.FACING) == Direction.SOUTH,
                "not turned");
        at(helper, 6, 3, 5, Blocks.OAK_DOOR);
        helper.succeed();
    }

    /** A claimed chest is copied empty, and a claimed place is not pasted over. */
    @GameTest(template = "empty8")
    public static void editorCopyLeavesClaimsAlone(GameTestHelper helper) {
        furnish(helper);
        helper.setBlock(new BlockPos(2, 2, 4), Blocks.STONE);
        ServerPlayer player = creator(helper, "editor-copy-claim");
        BlockPos chest = helper.absolutePos(new BlockPos(1, 2, 1)), stone = helper.absolutePos(new BlockPos(2, 2, 4));
        Consumer<BlockEvent.BreakEvent> claim = event -> {
            if (event.getPos().equals(chest) || event.getPos().equals(stone)) event.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.BreakEvent.class, claim);
        try {
            copy(player, box(helper, 1, 2, 1, 2, 2, 1));
            paste(player, helper.absolutePos(new BlockPos(1, 2, 4)), Clip.Transform.NONE, false);
        } finally {
            NeoForge.EVENT_BUS.unregister(claim);
        }
        at(helper, 1, 2, 4, Blocks.CHEST);
        helper.assertTrue(((ChestBlockEntity) helper.getBlockEntity(new BlockPos(1, 2, 4))).isEmpty(), "contents copied out");
        at(helper, 2, 2, 4, Blocks.STONE);
        helper.succeed();
    }

    /** A block a claim keeps is neither taken away nor copied out. */
    @GameTest(template = "empty8")
    public static void editorMoveLeavesClaimsAlone(GameTestHelper helper) {
        furnish(helper);
        ServerPlayer player = creator(helper, "editor-move-claim");
        BlockPos claimed = helper.absolutePos(new BlockPos(1, 2, 1));
        Consumer<BlockEvent.BreakEvent> claim = event -> {
            if (event.getPos().equals(claimed)) event.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.BreakEvent.class, claim);
        try {
            move(player, shift(box(helper, 1, 2, 1, 2, 2, 1), 0, 0, 3, false));
        } finally {
            NeoForge.EVENT_BUS.unregister(claim);
        }
        diamonds(helper, 1, 2, 1);
        at(helper, 1, 2, 4, Blocks.AIR);
        at(helper, 2, 2, 4, Blocks.OAK_STAIRS);
        at(helper, 2, 2, 1, Blocks.AIR);
        helper.succeed();
    }
}
