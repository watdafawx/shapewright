package io.github.watdafawx.shapewright.drones.gametest;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.EditRequest;
import io.github.watdafawx.shapewright.editor.server.EditorServer;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The world editor, server side. The oracle is a snapshot of every state (and the chest) in and around the
 * edited box, taken before: an undo must give exactly that back.
 */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class EditorGameTests {

    private static final BlockPos CHEST = new BlockPos(2, 2, 2), STAIRS = new BlockPos(3, 2, 2), DOOR = new BlockPos(1, 3, 4);

    private static ServerPlayer creator(GameTestHelper helper, String name) {
        ServerPlayer player = MeGameTests.player(helper, name);
        player.setGameMode(GameType.CREATIVE);
        UndoManager.clearPlayer(player.getUUID());
        return player;
    }

    /** A box of the test area, from the relative positions of its corners. */
    private static BlockBox box(GameTestHelper helper, int x0, int y0, int z0, int x1, int y1, int z1) {
        return new BlockBox(helper.absolutePos(new BlockPos(x0, y0, z0)), helper.absolutePos(new BlockPos(x1, y1, z1)));
    }

    /** The edited box of most tests; it cuts the door in half. */
    private static BlockBox room(GameTestHelper helper) {
        return box(helper, 1, 2, 1, 4, 3, 4);
    }

    private static void furnish(GameTestHelper helper) {
        helper.setBlock(CHEST, Blocks.CHEST);
        ((ChestBlockEntity) helper.getBlockEntity(CHEST)).setItem(4, new ItemStack(Items.DIAMOND, 5));
        helper.setBlock(STAIRS, Blocks.OAK_STAIRS.defaultBlockState()
                .setValue(StairBlock.FACING, Direction.EAST).setValue(StairBlock.HALF, Half.TOP));
        BlockState door = Blocks.OAK_DOOR.defaultBlockState();
        helper.setBlock(DOOR, door.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
        helper.setBlock(DOOR.above(), door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        helper.setBlock(new BlockPos(2, 2, 3), Blocks.GRASS_BLOCK);
    }

    private static Map<BlockPos, String> snapshot(GameTestHelper helper) {
        Map<BlockPos, String> out = new LinkedHashMap<>();
        for (int x = 0; x < 6; x++) {
            for (int y = 1; y < 6; y++) {
                for (int z = 0; z < 6; z++) {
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

    private static void edit(ServerPlayer player, EditRequest request) {
        EditorServer.handleEdit(request, player);
        BuildQueue.finish(player.getUUID());
    }

    private static void all(GameTestHelper helper, BlockBox box, Block block, String step) {
        for (BlockPos pos : BlockPos.betweenClosed(box.min(), box.max())) {
            BlockState state = helper.getLevel().getBlockState(pos);
            helper.assertTrue(state.is(block), step + ": " + state + " at " + pos);
        }
    }

    private static int drops(GameTestHelper helper, BlockBox box) {
        return helper.getLevel().getEntitiesOfClass(ItemEntity.class,
                new AABB(box.min()).minmax(new AABB(box.max())).inflate(3)).size();
    }

    /** The editor's undo takes back editor edits only, and the building one never those. */
    @GameTest(template = "empty8")
    public static void editorHistoryIsItsOwn(GameTestHelper helper) {
        furnish(helper);
        ServerPlayer player = creator(helper, "editor-history");
        BlockBox box = room(helper);
        Map<BlockPos, String> before = snapshot(helper);
        edit(player, EditRequest.fill(box, Blocks.STONE.defaultBlockState(), false));
        Map<BlockPos, String> filled = snapshot(helper);

        // A build afterwards, which is then the newest thing of the two
        BlockPos built = new BlockPos(5, 2, 5);
        helper.setBlock(built, Blocks.GOLD_BLOCK);
        UndoManager.recordFreeOperation(player, helper.getLevel().dimension(), new java.util.HashMap<>(Map.of(
                helper.absolutePos(built), new UndoManager.BlockChange(Blocks.AIR.defaultBlockState(),
                        Blocks.GOLD_BLOCK.defaultBlockState()))));

        PacketHandler.handleUndo(player, 1, UndoManager.Scope.EDITOR);
        BuildQueue.finish(player.getUUID());
        helper.assertBlockPresent(Blocks.GOLD_BLOCK, built);
        helper.setBlock(built, Blocks.AIR);
        same(helper, before, "editor undo");

        helper.setBlock(built, Blocks.GOLD_BLOCK);
        PacketHandler.handleUndo(player, 5, UndoManager.Scope.EDITOR);
        helper.assertBlockPresent(Blocks.GOLD_BLOCK, built);
        helper.assertTrue(UndoManager.history(player, false, UndoManager.Scope.BUILD).size() == 1, "build history touched");

        PacketHandler.handleRedo(player, 1, UndoManager.Scope.EDITOR);
        BuildQueue.finish(player.getUUID());
        PacketHandler.handleUndo(player, 5, UndoManager.Scope.BUILD);
        BuildQueue.finish(player.getUUID());
        helper.assertBlockPresent(Blocks.AIR, built);
        same(helper, filled, "build undo left the fill");
        helper.assertTrue(UndoManager.history(player, false, UndoManager.Scope.EDITOR).size() == 1, "editor history touched");
        helper.succeed();
    }

    @GameTest(template = "empty8")
    public static void editorFillUndoRedo(GameTestHelper helper) {
        furnish(helper);
        ServerPlayer player = creator(helper, "editor-fill");
        BlockBox box = room(helper);
        Map<BlockPos, String> before = snapshot(helper);

        edit(player, EditRequest.fill(box, Blocks.STONE.defaultBlockState(), false));
        all(helper, box, Blocks.STONE, "fill");
        helper.assertBlockPresent(Blocks.AIR, DOOR.above());
        helper.assertTrue(drops(helper, box) == 0, "filling dropped items");
        Map<BlockPos, String> filled = snapshot(helper);

        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
        same(helper, before, "undo");

        PacketHandler.handleRedo(player, 1);
        BuildQueue.finish(player.getUUID());
        same(helper, filled, "redo");

        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
        same(helper, before, "second undo");
        helper.succeed();
    }

    @GameTest(template = "empty8")
    public static void editorDeleteKeepsContentsForUndo(GameTestHelper helper) {
        furnish(helper);
        ServerPlayer player = creator(helper, "editor-delete");
        BlockBox box = room(helper);
        Map<BlockPos, String> before = snapshot(helper);

        edit(player, EditRequest.delete(box));
        all(helper, box, Blocks.AIR, "delete");
        helper.assertBlockPresent(Blocks.AIR, DOOR.above());
        helper.assertTrue(drops(helper, box) == 0, "deleting dropped items");

        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
        same(helper, before, "undo");
        helper.succeed();
    }

    @GameTest(template = "empty8")
    public static void editorReplaceKeepsShape(GameTestHelper helper) {
        furnish(helper);
        ServerPlayer player = creator(helper, "editor-replace");
        Map<BlockPos, String> before = snapshot(helper);

        edit(player, EditRequest.replace(room(helper), BuiltInRegistries.BLOCK.getKey(Blocks.OAK_STAIRS),
                Blocks.STONE_STAIRS.defaultBlockState(), true));
        BlockState stairs = helper.getBlockState(STAIRS);
        helper.assertTrue(stairs.is(Blocks.STONE_STAIRS) && stairs.getValue(StairBlock.FACING) == Direction.EAST
                && stairs.getValue(StairBlock.HALF) == Half.TOP, "stairs lost their shape: " + stairs);
        Map<BlockPos, String> after = snapshot(helper);
        long changed = after.keySet().stream().filter(p -> !after.get(p).equals(before.get(p))).count();
        helper.assertTrue(changed == 1, "replace changed " + changed + " blocks");

        // A door for another door keeps both halves, the one outside the box too
        edit(player, EditRequest.replace(room(helper), BuiltInRegistries.BLOCK.getKey(Blocks.OAK_DOOR),
                Blocks.IRON_DOOR.defaultBlockState(), true));
        helper.assertBlockPresent(Blocks.IRON_DOOR, DOOR);
        helper.assertBlockPresent(Blocks.IRON_DOOR, DOOR.above());

        PacketHandler.handleUndo(player, 2);
        BuildQueue.finish(player.getUUID());
        same(helper, before, "undo");
        helper.succeed();
    }

    @GameTest(template = "empty8")
    public static void editorFencesJoin(GameTestHelper helper) {
        ServerPlayer player = creator(helper, "editor-fence");
        edit(player, EditRequest.fill(box(helper, 1, 2, 1, 4, 2, 1), Blocks.OAK_FENCE.defaultBlockState(), true));
        BlockState middle = helper.getBlockState(new BlockPos(2, 2, 1));
        helper.assertTrue(middle.getValue(FenceBlock.EAST) && middle.getValue(FenceBlock.WEST), "not joined: " + middle);
        helper.succeed();
    }

    @GameTest(template = "empty8")
    public static void editorRefuses(GameTestHelper helper) {
        furnish(helper);
        BlockBox box = room(helper);
        Map<BlockPos, String> before = snapshot(helper);
        EditRequest fill = EditRequest.fill(box, Blocks.STONE.defaultBlockState(), false);

        ServerPlayer survival = creator(helper, "editor-survival");
        survival.setGameMode(GameType.SURVIVAL);
        edit(survival, fill);
        same(helper, before, "survival non-operator");

        ServerPlayer player = creator(helper, "editor-limit");
        int limit = ServerConfig.INSTANCE.editorMaxBlocks;
        ServerConfig.INSTANCE.editorMaxBlocks = (int) box.volume() - 1;
        edit(player, fill);
        ServerConfig.INSTANCE.editorMaxBlocks = limit;
        same(helper, before, "over the limit");

        edit(player, EditRequest.fill(box, Blocks.OAK_DOOR.defaultBlockState(), false));
        same(helper, before, "doors");
        helper.succeed();
    }

    /** A claim mod cancelling the break or place event keeps those blocks as they are. */
    @GameTest(template = "empty8")
    public static void editorLeavesClaimsAlone(GameTestHelper helper) {
        furnish(helper);
        ServerPlayer player = creator(helper, "editor-claim");
        BlockPos claimed = helper.absolutePos(CHEST);
        Consumer<BlockEvent.BreakEvent> claim = event -> {
            if (event.getPos().equals(claimed)) event.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.BreakEvent.class, claim);
        try {
            edit(player, EditRequest.delete(room(helper)));
        } finally {
            NeoForge.EVENT_BUS.unregister(claim);
        }
        helper.assertBlockPresent(Blocks.CHEST, CHEST);
        helper.assertBlockPresent(Blocks.AIR, STAIRS);
        helper.succeed();
    }

    /** Spread over real ticks, then Stop: what was done is taken back. */
    @GameTest(template = "empty8", timeoutTicks = 200)
    public static void editorStopTakesItBack(GameTestHelper helper) {
        ServerPlayer player = creator(helper, "editor-stop");
        BlockBox box = box(helper, 0, 2, 0, 7, 6, 7);
        int perTick = ServerConfig.INSTANCE.editorBlocksPerTick;
        ServerConfig.INSTANCE.editorBlocksPerTick = 40;
        EditorServer.handleEdit(EditRequest.fill(box, Blocks.STONE.defaultBlockState(), false), player);
        helper.runAfterDelay(3, () -> {
            long stone = BlockPos.betweenClosedStream(box.min(), box.max())
                    .filter(p -> helper.getLevel().getBlockState(p).is(Blocks.STONE)).count();
            helper.assertTrue(stone > 0 && stone < box.volume(), "not spread over ticks: " + stone);
            // A second edit has to wait for the first
            EditorServer.handleEdit(EditRequest.fill(box, Blocks.DIRT.defaultBlockState(), false), player);
            EditorServer.handleStop(player);
            ServerConfig.INSTANCE.editorBlocksPerTick = perTick;
        });
        helper.runAfterDelay(10, () -> {
            all(helper, box, Blocks.AIR, "stopped");
            helper.assertTrue(!BuildQueue.isBuilding(player.getUUID()), "still queued");
            helper.succeed();
        });
    }

    private static String spread(java.util.List<Long> millis) {
        java.util.List<Long> sorted = millis.stream().sorted().toList();
        if (sorted.isEmpty()) return "no ticks";
        return "ticks " + sorted.size() + ", median " + sorted.get(sorted.size() / 2) + " ms, slowest three "
                + sorted.subList(Math.max(0, sorted.size() - 3), sorted.size()) + " ms";
    }

    /**
     * -PbigEdit: a million blocks filled and undone over real ticks; reports the slowest tick to
     * {@code swtest-bigedit.txt}.
     */
    @GameTest(template = "empty8", timeoutTicks = 4000)
    public static void editorMillionBlocks(GameTestHelper helper) {
        if (System.getProperty("swtest.bigEdit") == null) {
            helper.succeed();
            return;
        }
        ServerLevel level = helper.getLevel();
        ServerPlayer player = creator(helper, "editor-big");
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        BlockPos min = new BlockPos((origin.getX() >> 4 << 4) + 64, 100, (origin.getZ() >> 4 << 4) + 64);
        BlockBox box = new BlockBox(min, min.offset(99, 99, 99));
        for (int x = box.min().getX() >> 4; x <= box.max().getX() >> 4; x++) {
            for (int z = box.min().getZ() >> 4; z <= box.max().getZ() >> 4; z++) level.setChunkForced(x, z, true);
        }

        long[] start = new long[1];
        java.util.List<java.util.List<Long>> ticks = java.util.List.of(new java.util.ArrayList<>(), new java.util.ArrayList<>());
        int[] stage = {0};
        // Ticks in which this test itself walks the million blocks are not the editor's
        boolean[] checking = {false};
        Consumer<ServerTickEvent.Pre> pre = event -> {
            start[0] = System.nanoTime();
            checking[0] = false;
        };
        Consumer<ServerTickEvent.Post> post = event -> {
            if ((stage[0] == 1 || stage[0] == 2) && start[0] != 0 && !checking[0]) {
                ticks.get(stage[0] - 1).add((System.nanoTime() - start[0]) / 1_000_000);
            }
        };
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, false, ServerTickEvent.Pre.class, pre);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, false, ServerTickEvent.Post.class, post);
        long[] began = new long[1], took = new long[2];
        helper.onEachTick(() -> {
            boolean idle = !BuildQueue.isBuilding(player.getUUID());
            if (stage[0] == 0 && level.hasChunksAt(box.min(), box.max())) {
                began[0] = System.currentTimeMillis();
                EditorServer.handleEdit(EditRequest.fill(box, Blocks.STONE.defaultBlockState(), false), player);
                stage[0] = 1;
            } else if (stage[0] == 1 && idle) {
                took[0] = System.currentTimeMillis() - began[0];
                checking[0] = true;
                all(helper, box, Blocks.STONE, "big fill");
                began[0] = System.currentTimeMillis();
                PacketHandler.handleUndo(player, 1);
                stage[0] = 2;
            } else if (stage[0] == 2 && idle) {
                took[1] = System.currentTimeMillis() - began[0];
                checking[0] = true;
                all(helper, box, Blocks.AIR, "big undo");
                stage[0] = 3;
                NeoForge.EVENT_BUS.unregister(pre);
                NeoForge.EVENT_BUS.unregister(post);
                String report = "1,000,000 blocks: fill " + took[0] + " ms (" + spread(ticks.get(0)) + "), undo "
                        + took[1] + " ms (" + spread(ticks.get(1)) + ")";
                Constants.LOG.info("[swtest] {}", report);
                try {
                    java.nio.file.Files.writeString(java.nio.file.Path.of("swtest-bigedit.txt"), report);
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
                helper.succeed();
            }
        });
    }
}
