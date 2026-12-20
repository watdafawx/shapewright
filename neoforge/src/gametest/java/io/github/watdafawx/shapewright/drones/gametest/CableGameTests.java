package io.github.watdafawx.shapewright.drones.gametest;

import appeng.api.networking.GridHelper;
import appeng.api.parts.IPartItem;
import appeng.api.parts.PartHelper;
import com.mojang.authlib.GameProfile;
import io.github.watdafawx.shapewright.buildmode.BuildModeEnum;
import io.github.watdafawx.shapewright.buildmode.BuildSettings;
import io.github.watdafawx.shapewright.buildmode.ModeOptions;
import io.github.watdafawx.shapewright.compat.FramedCompat;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.network.PlaceBuildModePacket;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ShapeType;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

/**
 * Blocks whose block entity says what they are, from a schematic: AE2 cables and covered Framed Blocks. A survival player
 * pays the cable (and the cover), gets exactly that back, and loses nothing that was hung on a cable since.
 */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class CableGameTests {
    /** Not a dense one: AE2 hangs no terminal on those. */
    private static final String CABLE = "ae2:orange_smart_cable";

    private static Item item(String id) {
        return BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
    }

    /** Three blocks in a row along x, all {@code state}, each with the block entity {@code data}. */
    private static void write(String name, String state, String kind, CompoundTag data) throws IOException {
        CompoundTag root = new CompoundTag(), palette = new CompoundTag();
        palette.putInt(state, 0);
        root.putInt("Version", 2);
        root.putInt("DataVersion", 3955);
        root.putShort("Width", (short) 3);
        root.putShort("Height", (short) 1);
        root.putShort("Length", (short) 1);
        root.put("Palette", palette);
        root.putInt("PaletteMax", 1);
        root.putByteArray("BlockData", new byte[3]);
        ListTag list = new ListTag();
        for (int x = 0; x < 3; x++) {
            CompoundTag e = data.copy();
            e.putString("Id", kind);
            e.putIntArray("Pos", new int[]{x, 0, 0});
            list.add(e);
        }
        root.put("BlockEntities", list);
        Files.createDirectories(SchematicLibrary.EXPORT_FOLDER);
        Path file = SchematicLibrary.EXPORT_FOLDER.resolve(name + ".schem");
        NbtIo.writeCompressed(root, file);
        SchematicLibrary.refresh();
    }

    private static FakePlayer survivor(ServerLevel level, String name, BlockPos at, Map<Item, Integer> stock) {
        FakePlayer player = new FakePlayer(level, new GameProfile(UUID.nameUUIDFromBytes(name.getBytes()), name));
        player.setGameMode(GameType.SURVIVAL);
        UndoManager.clearPlayer(player.getUUID());
        player.setPos(Vec3.atCenterOf(at));
        stock.forEach((item, n) -> player.getInventory().add(new ItemStack(item, n)));
        return player;
    }

    private static void build(FakePlayer player, BlockPos at, String name) {
        ShapeParams shape = ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic(name);
        PacketHandler.handlePlaceBuildMode(new PlaceBuildModePacket(BuildModeEnum.SHAPE, at, at, null, Direction.UP,
                Vec3.atCenterOf(at), ModeOptions.ActionEnum.FULL, ModeOptions.ActionEnum.CUBE_FULL,
                ModeOptions.ActionEnum.SHORT_EDGE, ModeOptions.ActionEnum.CIRCLE_START_CORNER,
                BuildSettings.ReplaceMode.ONLY_AIR, false, shape, null), player);
        BuildQueue.finish(player.getUUID());
    }

    private static int has(FakePlayer player, Item item) {
        return player.getInventory().countItem(item);
    }

    private static int dropped(ServerLevel level, BlockPos at) {
        return level.getEntitiesOfClass(ItemEntity.class, new AABB(at).inflate(6)).size();
    }

    private static int cables(ServerLevel level, BlockPos at) {
        int n = 0;
        for (int x = -1; x <= 1; x++) {
            var part = PartHelper.getPart(level, at.offset(x, 0, 0), null);
            if (part != null && part.getPartItem().asItem() == item(CABLE)) n++;
        }
        return n;
    }

    @GameTest(template = "empty8", timeoutTicks = 200)
    public static void cablesOfASchematicArePaidAndUndone(GameTestHelper helper) throws IOException {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(3, 3, 3));
        CompoundTag data = new CompoundTag(), cable = new CompoundTag();
        cable.putString("id", CABLE);
        data.put("cable", cable);
        write("swtest-cables", "ae2:cable_bus[light_level=0,waterlogged=false]", "ae2:cable_bus", data);
        String saved = ServerConfig.INSTANCE.toJson();
        ServerConfig.INSTANCE.copyFrom(new ServerConfig());
        ServerConfig.INSTANCE.animateBuilds = false;
        FakePlayer player = survivor(level, "swtest-cables", at, Map.of(item(CABLE), 5));
        try {
            build(player, at, "swtest-cables");
            helper.assertTrue(cables(level, at) == 3, cables(level, at) + " of 3 cables stand");
            helper.assertTrue(has(player, item(CABLE)) == 2, has(player, item(CABLE)) + " cables left of 5 after placing 3");
            PacketHandler.handleUndo(player, 1);
            BuildQueue.finish(player.getUUID());
            helper.assertTrue(cables(level, at) == 0 && level.getBlockState(at).isAir(), "undo left cables behind");
            helper.assertTrue(has(player, item(CABLE)) == 5, "undo gave back " + (has(player, item(CABLE)) - 2) + " of 3 cables");
            PacketHandler.handleRedo(player, 1);
            BuildQueue.finish(player.getUUID());
            helper.assertTrue(cables(level, at) == 3, "redo placed " + cables(level, at) + " of 3 cables");
            helper.assertTrue(has(player, item(CABLE)) == 2, "redo cost " + (5 - has(player, item(CABLE))) + " cables instead of 3");
        } finally {
            ServerConfig.INSTANCE.copyFrom(ServerConfig.fromJson(saved));
        }
        // One tick later the cables are in one network. Then a terminal is hung on the middle one
        helper.runAfterDelay(5, () -> {
            var first = GridHelper.getExposedNode(level, at.west(), Direction.WEST);
            var last = GridHelper.getExposedNode(level, at.east(), Direction.EAST);
            helper.assertTrue(first != null && last != null && first.getGrid() == last.getGrid(), "the cables are not connected");
            PartHelper.setPart(level, at, Direction.NORTH, player, (IPartItem<?>) item("ae2:terminal"));
            helper.assertTrue(PartHelper.getPart(level, at, Direction.NORTH) != null, "the terminal could not be hung on the cable");
            ServerConfig.INSTANCE.animateBuilds = false;
            PacketHandler.handleUndo(player, 1);
            BuildQueue.finish(player.getUUID());
            helper.assertTrue(PartHelper.getPart(level, at, Direction.NORTH) != null, "undo took the player's terminal away");
            helper.assertTrue(cables(level, at) == 1, cables(level, at) + " cables stand, only the one with the terminal should");
            helper.assertTrue(has(player, item(CABLE)) == 4, has(player, item(CABLE)) + " cables after undo, 4 expected");
            helper.assertTrue(dropped(level, at) == 0, "something was dropped");
            helper.succeed();
        });
    }

    /** Without enough cables only as many are built as were paid. */
    @GameTest(template = "empty8", timeoutTicks = 200)
    public static void cablesAreNotFree(GameTestHelper helper) throws IOException {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(3, 3, 3));
        CompoundTag data = new CompoundTag(), cable = new CompoundTag();
        cable.putString("id", CABLE);
        data.put("cable", cable);
        write("swtest-cables-poor", "ae2:cable_bus[light_level=0,waterlogged=false]", "ae2:cable_bus", data);
        FakePlayer player = survivor(level, "swtest-cables-poor", at, Map.of(item(CABLE), 1));
        build(player, at, "swtest-cables-poor");
        helper.assertTrue(cables(level, at) == 1, cables(level, at) + " cables stand, paid for 1");
        helper.assertTrue(has(player, item(CABLE)) == 0, "the cable was not taken");
        helper.succeed();
    }

    /** Only runs with the FramedBlocks jar in run-gametest/mods. */
    @GameTest(template = "empty8", timeoutTicks = 200)
    public static void coversOfFramedBlocksArePaidAndUndone(GameTestHelper helper) throws IOException {
        if (!FramedCompat.isAvailable()) {
            helper.succeed();
            return;
        }
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(3, 3, 3));
        CompoundTag data = new CompoundTag(), camo = new CompoundTag(), state = new CompoundTag();
        state.putString("Name", "minecraft:smooth_quartz");
        camo.putString("type", "framedblocks:block");
        camo.put("state", state);
        data.put("camo", camo);
        write("swtest-covers", "framedblocks:framed_slab", "framedblocks:framed_tile", data);
        Item slab = item("framedblocks:framed_slab"), quartz = Items.SMOOTH_QUARTZ;
        FakePlayer player = survivor(level, "swtest-covers", at, Map.of(slab, 3, quartz, 4));
        build(player, at, "swtest-covers");
        for (int x = -1; x <= 1; x++) {
            CompoundTag now = UndoManager.snapshot(level, at.offset(x, 0, 0));
            helper.assertTrue(FramedCompat.coverIn(now) == quartz, "no cover at " + x + ": " + now);
        }
        helper.assertTrue(has(player, slab) == 0 && has(player, quartz) == 1, "paid the wrong amount");
        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
        helper.assertTrue(level.getBlockState(at).is(Blocks.AIR), "undo left the slab");
        helper.assertTrue(has(player, slab) == 3 && has(player, quartz) == 4,
                "undo gave back " + has(player, slab) + " slabs and " + has(player, quartz) + " quartz of 3 and 4");
        PacketHandler.handleRedo(player, 1);
        BuildQueue.finish(player.getUUID());
        helper.assertTrue(FramedCompat.coverIn(UndoManager.snapshot(level, at)) == quartz, "redo lost the cover");
        helper.assertTrue(has(player, slab) == 0 && has(player, quartz) == 1, "redo cost the wrong amount");
        helper.assertTrue(dropped(level, at) == 0, "something was dropped");
        helper.succeed();
    }
}
