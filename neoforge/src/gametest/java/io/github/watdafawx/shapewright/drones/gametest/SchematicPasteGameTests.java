package io.github.watdafawx.shapewright.drones.gametest;

import com.mojang.authlib.GameProfile;
import io.github.watdafawx.shapewright.clipboard.Clip;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.editor.server.EditorServer;
import io.github.watdafawx.shapewright.network.EditorPasteC2SPacket;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.shape.SchematicTransfer;
import io.github.watdafawx.shapewright.shape.SchematicUploads;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.CommandBlockEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Pasting a schematic a client sends: what it says is checked, and only blocks come of it. */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class SchematicPasteGameTests {

    /** Where the low corner of a paste goes. */
    private static final BlockPos AT = new BlockPos(2, 2, 2);

    /** A creative player, one the game lets place command blocks or not. */
    private static ServerPlayer builder(GameTestHelper helper, String name, boolean gameMaster) {
        ServerPlayer player = new FakePlayer(helper.getLevel(),
                new GameProfile(UUID.nameUUIDFromBytes(name.getBytes()), name)) {
            @Override
            public boolean canUseGameMasterBlocks() {
                return gameMaster;
            }
        };
        player.setGameMode(GameType.CREATIVE);
        UndoManager.clearPlayer(player.getUUID());
        return player;
    }

    /** Sends blocks as the client does. @return what the paste names them by */
    private static long send(ServerPlayer player, Map<Cell, String> blocks) {
        byte[] data = SchematicTransfer.encode(blocks);
        long hash = SchematicTransfer.hash(data);
        SchematicUploads.receive(player.getUUID(), SchematicUploads.PASTE, hash, 0, 1, data);
        return hash;
    }

    private static void paste(GameTestHelper helper, ServerPlayer player, long schematic, Clip.Transform turned, boolean air) {
        EditorServer.handlePaste(new EditorPasteC2SPacket(helper.absolutePos(AT), turned, air, schematic), player);
        BuildQueue.finish(player.getUUID());
    }

    private static void undo(ServerPlayer player) {
        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
    }

    /** A row east: gold, stairs facing east, a log lying along x; a chest on the gold. Offsets as the library's. */
    private static Map<Cell, String> row() {
        Map<Cell, String> blocks = new LinkedHashMap<>();
        blocks.put(new Cell(-1, 0, 0), "minecraft:gold_block");
        blocks.put(new Cell(0, 0, 0), "minecraft:oak_stairs[facing=east,half=bottom]");
        blocks.put(new Cell(1, 0, 0), "minecraft:oak_log[axis=x]");
        blocks.put(new Cell(-1, 1, 0), "minecraft:chest[facing=east]");
        return blocks;
    }

    @GameTest(template = "empty8")
    public static void editorPastesASchematicTurnedAsOneStep(GameTestHelper helper) {
        ServerPlayer player = builder(helper, "schematic-turn", false);
        helper.setBlock(AT.south(), Blocks.DIRT);
        helper.setBlock(AT.above().south(), Blocks.DIRT);

        paste(helper, player, send(player, row()), Clip.Transform.NONE.turn(1), false);
        helper.assertBlockPresent(Blocks.GOLD_BLOCK, AT);
        helper.assertBlockState(AT.south(), s -> s.is(Blocks.OAK_STAIRS) && s.getValue(StairBlock.FACING) == Direction.SOUTH,
                () -> "stairs did not turn south");
        helper.assertBlockState(AT.south(2), s -> s.is(Blocks.OAK_LOG) && s.getValue(RotatedPillarBlock.AXIS) == Direction.Axis.Z,
                () -> "log did not turn");
        helper.assertBlockPresent(Blocks.CHEST, AT.above());
        helper.assertTrue(((ChestBlockEntity) helper.getBlockEntity(AT.above())).isEmpty(), "chest is not empty");
        helper.assertBlockPresent(Blocks.DIRT, AT.above().south()); // air was not asked for

        undo(player);
        helper.assertBlockPresent(Blocks.AIR, AT);
        helper.assertBlockPresent(Blocks.DIRT, AT.south());
        helper.assertBlockPresent(Blocks.AIR, AT.south(2));
        helper.assertBlockPresent(Blocks.AIR, AT.above());

        // With air the rest of the schematic's box is cleared
        helper.setBlock(AT.above().east(), Blocks.DIRT);
        paste(helper, player, send(player, row()), Clip.Transform.NONE, true);
        helper.assertBlockPresent(Blocks.AIR, AT.above().east());
        undo(player);
        helper.assertBlockPresent(Blocks.DIRT, AT.above().east());
        helper.succeed();
    }

    @GameTest(template = "empty8")
    public static void editorRefusesWhatASchematicMayNotBring(GameTestHelper helper) {
        ServerPlayer player = builder(helper, "schematic-plain", false);
        ServerPlayer master = builder(helper, "schematic-master", true);
        Map<Cell, String> commands = Map.of(new Cell(0, 0, 0), "minecraft:command_block{Command:\"say hi\"}",
                new Cell(1, 0, 0), "minecraft:structure_block", new Cell(2, 0, 0), "minecraft:jigsaw",
                new Cell(3, 0, 0), "minecraft:stone");

        paste(helper, player, send(player, commands), Clip.Transform.NONE, false);
        helper.assertBlockPresent(Blocks.AIR, AT);
        helper.assertBlockPresent(Blocks.AIR, AT.east());
        helper.assertBlockPresent(Blocks.AIR, AT.east(2));
        helper.assertBlockPresent(Blocks.STONE, AT.east(3));
        helper.setBlock(AT.east(3), Blocks.AIR);

        // Who may place them gets them, but never with what a file or packet says is inside
        paste(helper, master, send(master, commands), Clip.Transform.NONE, false);
        helper.assertBlockPresent(Blocks.COMMAND_BLOCK, AT);
        helper.assertTrue(((CommandBlockEntity) helper.getBlockEntity(AT)).getCommandBlock().getCommand().isEmpty(),
                "the command came along");
        for (int i = 0; i < 4; i++) helper.setBlock(AT.east(i), Blocks.AIR);

        // A block this game does not have, or a property it cannot have, refuses the lot
        for (String bad : new String[]{"nomod:thing", "minecraft:oak_stairs[facing=up]"}) {
            paste(helper, player, send(player, Map.of(new Cell(0, 0, 0), "minecraft:stone", new Cell(1, 0, 0), bad)),
                    Clip.Transform.NONE, false);
            helper.assertBlockPresent(Blocks.AIR, AT);
        }

        // Not what was sent, or nothing sent at all
        long sent = send(player, row());
        paste(helper, player, sent + 1, Clip.Transform.NONE, false);
        helper.assertBlockPresent(Blocks.AIR, AT);
        paste(helper, player, sent, Clip.Transform.NONE, false); // taken by the refused one
        helper.assertBlockPresent(Blocks.AIR, AT);

        int most = ServerConfig.INSTANCE.editorMaxBlocks;
        try {
            ServerConfig.INSTANCE.editorMaxBlocks = 3;
            paste(helper, player, send(player, row()), Clip.Transform.NONE, false);
            helper.assertBlockPresent(Blocks.AIR, AT);
            // Four blocks in a box of six: only too big with the air
            ServerConfig.INSTANCE.editorMaxBlocks = 5;
            paste(helper, player, send(player, row()), Clip.Transform.NONE, true);
            helper.assertBlockPresent(Blocks.AIR, AT);
        } finally {
            ServerConfig.INSTANCE.editorMaxBlocks = most;
        }

        // Survival without operator rights has no editor
        player.setGameMode(GameType.SURVIVAL);
        paste(helper, player, send(player, row()), Clip.Transform.NONE, false);
        helper.assertBlockPresent(Blocks.AIR, AT);
        helper.succeed();
    }

    @GameTest(template = "empty8")
    public static void editorSchematicPasteLeavesClaims(GameTestHelper helper) {
        ServerPlayer player = builder(helper, "schematic-claim", false);
        BlockPos claimed = helper.absolutePos(AT.east());
        helper.setBlock(AT.east(), Blocks.DIRT);
        Consumer<BlockEvent.BreakEvent> claim = event -> {
            if (event.getPos().equals(claimed)) event.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.BreakEvent.class, claim);
        try {
            paste(helper, player, send(player, row()), Clip.Transform.NONE, false);
        } finally {
            NeoForge.EVENT_BUS.unregister(claim);
        }
        helper.assertBlockPresent(Blocks.DIRT, AT.east());
        helper.assertBlockPresent(Blocks.GOLD_BLOCK, AT);
        undo(player);
        helper.assertBlockPresent(Blocks.AIR, AT);
        helper.succeed();
    }
}
