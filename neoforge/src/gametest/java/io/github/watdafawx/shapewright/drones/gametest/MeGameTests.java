package io.github.watdafawx.shapewright.drones.gametest;

import appeng.api.config.Actionable;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.networking.IGrid;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.storage.MEStorage;
import appeng.blockentity.crafting.PatternProviderBlockEntity;
import appeng.blockentity.storage.DriveBlockEntity;
import com.mojang.authlib.GameProfile;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.construction.ObstacleMode;
import io.github.watdafawx.shapewright.drones.init.DroneBlocks;
import io.github.watdafawx.shapewright.drones.security.StationAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.InputStream;
import java.util.UUID;

/**
 * Dev-only tests against a real AE2 network: building from ME storage, waiting for missing items,
 * auto-crafting the shortfall, and station access rules for a second player.
 *
 * Layout (relative, y=1): station, creative energy cell, drive with a 1k cell, 1k crafting storage,
 * pattern provider, molecular assembler. The schematic is built 3 blocks above the station.
 */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class MeGameTests {

    static final BlockPos STATION = new BlockPos(1, 1, 1);

    static Block ae2(String id) {
        return BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("ae2", id));
    }

    static Item ae2Item(String id) {
        return BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("ae2", id));
    }

    static byte[] schematic(String name) throws Exception {
        try (InputStream in = MeGameTests.class.getResourceAsStream("/aatest/" + name)) {
            return in.readAllBytes();
        }
    }

    /** Station + power + drive (with an empty 1k cell). Returns the station with the schematic loaded. */
    static DroneStationBlockEntity network(GameTestHelper helper, String schematic, boolean crafting) throws Exception {
        helper.setBlock(STATION, DroneBlocks.DRONE_STATION.get());
        helper.setBlock(STATION.east(1), ae2("creative_energy_cell"));
        helper.setBlock(STATION.east(2), ae2("drive"));
        DriveBlockEntity drive = (DriveBlockEntity) helper.getBlockEntity(STATION.east(2));
        drive.getInternalInventory().setItemDirect(0, new ItemStack(ae2Item("item_storage_cell_1k")));
        if (crafting) {
            helper.setBlock(STATION.east(3), ae2("1k_crafting_storage"));
            helper.setBlock(STATION.east(4), ae2("pattern_provider"));
            helper.setBlock(STATION.east(5), ae2("molecular_assembler"));
        }
        DroneStationBlockEntity station = (DroneStationBlockEntity) helper.getBlockEntity(STATION);
        station.setBlueprintDataLocal(schematic, schematic(schematic));
        station.setPreviewOffset(new BlockPos(0, 3, 0));
        return station;
    }

    static MEStorage storage(DroneStationBlockEntity station) {
        IGrid grid = station.getMainNode().getGrid();
        return grid.getStorageService().getInventory();
    }

    static long stored(DroneStationBlockEntity station, Item item) {
        if (station.getMainNode().getGrid() == null) return -1;
        return storage(station).getAvailableStacks().get(AEItemKey.of(item));
    }

    static void insert(DroneStationBlockEntity station, Item item, long amount) {
        long done = storage(station).insert(AEItemKey.of(item), amount, Actionable.MODULATE, IActionSource.empty());
        if (done != amount) throw new IllegalStateException("inserted " + done + "/" + amount);
    }

    static int countBuilt(GameTestHelper helper, DroneStationBlockEntity station, Block block) {
        BlockPos base = station.getBlockPos().offset(station.getPreviewOffset());
        int n = 0;
        for (int x = 0; x < 2; x++) for (int y = 0; y < 2; y++) for (int z = 0; z < 2; z++) {
            if (helper.getLevel().getBlockState(base.offset(x, y, z)).is(block)) n++;
        }
        return n;
    }

    static ServerPlayer player(GameTestHelper helper, String name) {
        return FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.nameUUIDFromBytes(name.getBytes()), name));
    }

    static ServerPlayer realPlayer(GameTestHelper helper, String name) {
        return new ServerPlayer(helper.getLevel().getServer(), helper.getLevel(),
            new GameProfile(UUID.nameUUIDFromBytes(name.getBytes()), name), net.minecraft.server.level.ClientInformation.createDefault());
    }

    /** A normal (survival) build takes its 8 stone out of the ME drive. */
    @GameTest(template = "empty8", timeoutTicks = 600)
    public static void buildFromMeStorage(GameTestHelper helper) throws Exception {
        DroneStationBlockEntity station = network(helper, "test.litematic", false);
        ServerPlayer builder = player(helper, "builder");
        int[] stage = {0};
        helper.onEachTick(() -> {
            if (stage[0] == 0 && station.getMainNode().isActive() && station.getBlueprint() != null) {
                insert(station, Items.STONE, 12);
                station.startBuildPhase(ObstacleMode.CLEAR, builder, false);
                helper.assertTrue(station.isBuilding, "build did not start (status " + station.getStatus() + ")");
                stage[0] = 1;
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(stage[0] == 1 && !station.isBuilding, "still building, status " + station.getStatus());
            helper.assertTrue(countBuilt(helper, station, Blocks.STONE) == 8, "placed " + countBuilt(helper, station, Blocks.STONE) + "/8");
            helper.assertTrue(stored(station, Items.STONE) == 4, "ME stone left: " + stored(station, Items.STONE) + " (expected 4)");
        });
    }

    /** With nothing in storage the build waits (WAITING_ITEMS, nothing placed), then finishes once stone arrives. */
    @GameTest(template = "empty8", timeoutTicks = 800)
    public static void waitsForMissingItems(GameTestHelper helper) throws Exception {
        DroneStationBlockEntity station = network(helper, "test.litematic", false);
        ServerPlayer builder = player(helper, "waiter");
        int[] stage = {0};
        long[] waitedSince = {0};
        helper.onEachTick(() -> {
            long now = helper.getTick();
            if (stage[0] == 0 && station.getMainNode().isActive() && station.getBlueprint() != null) {
                station.startBuildPhase(ObstacleMode.CLEAR, builder, false);
                stage[0] = 1;
                waitedSince[0] = now;
            } else if (stage[0] == 1 && now - waitedSince[0] > 100) {
                helper.assertTrue(station.isBuilding, "build gave up instead of waiting");
                helper.assertTrue(station.getStatus() == io.github.watdafawx.shapewright.drones.ae2.StationStatus.WAITING_ITEMS,
                    "status " + station.getStatus() + ", expected WAITING_ITEMS");
                helper.assertTrue(countBuilt(helper, station, Blocks.STONE) == 0, "placed blocks without materials");
                insert(station, Items.STONE, 8);
                stage[0] = 2;
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(stage[0] == 2 && !station.isBuilding, "stage " + stage[0] + ", status " + station.getStatus());
            helper.assertTrue(countBuilt(helper, station, Blocks.STONE) == 8, "placed " + countBuilt(helper, station, Blocks.STONE) + "/8");
            helper.assertTrue(stored(station, Items.STONE) == 0, "ME stone left: " + stored(station, Items.STONE));
        });
    }

    /** The network has 2 oak logs and a log->planks pattern: the station auto-crafts the 8 planks it needs. */
    @GameTest(template = "empty8", timeoutTicks = 2400)
    public static void autoCraftsMissingItems(GameTestHelper helper) throws Exception {
        DroneStationBlockEntity station = network(helper, "planks.litematic", true);
        PatternProviderBlockEntity provider = (PatternProviderBlockEntity) helper.getBlockEntity(STATION.east(4));
        @SuppressWarnings("unchecked")
        RecipeHolder<CraftingRecipe> recipe = (RecipeHolder<CraftingRecipe>) helper.getLevel().getServer().getRecipeManager()
            .byKey(ResourceLocation.withDefaultNamespace("oak_planks")).orElseThrow();
        ItemStack[] inputs = new ItemStack[9];
        java.util.Arrays.fill(inputs, ItemStack.EMPTY);
        inputs[0] = new ItemStack(Items.OAK_LOG);
        ItemStack pattern = PatternDetailsHelper.encodeCraftingPattern(recipe, inputs, new ItemStack(Items.OAK_PLANKS, 4), false, false);
        provider.getLogic().getPatternInv().setItemDirect(0, pattern);
        provider.getLogic().updatePatterns();

        ServerPlayer builder = player(helper, "crafter");
        int[] stage = {0};
        boolean[] sawCrafting = {false};
        helper.onEachTick(() -> {
            if (stage[0] == 0 && station.getMainNode().isActive() && station.getBlueprint() != null) {
                insert(station, Items.OAK_LOG, 2);
                station.startBuildPhase(ObstacleMode.CLEAR, builder, false);
                stage[0] = 1;
            }
            if (station.getStatus() == io.github.watdafawx.shapewright.drones.ae2.StationStatus.CRAFTING) sawCrafting[0] = true;
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(stage[0] == 1 && !station.isBuilding, "still building, status " + station.getStatus()
                + " logs=" + stored(station, Items.OAK_LOG) + " planks=" + stored(station, Items.OAK_PLANKS));
            helper.assertTrue(countBuilt(helper, station, Blocks.OAK_PLANKS) == 8, "placed " + countBuilt(helper, station, Blocks.OAK_PLANKS) + "/8");
            helper.assertTrue(stored(station, Items.OAK_LOG) == 0, "logs left: " + stored(station, Items.OAK_LOG));
            helper.assertTrue(sawCrafting[0], "never reported CRAFTING");
        });
    }

    /** Private stations are owner-only; Shared lets others use but not manage; override needs creative/op. */
    @GameTest(template = "empty8")
    public static void stationAccessRules(GameTestHelper helper) {
        helper.setBlock(STATION, DroneBlocks.DRONE_STATION.get());
        DroneStationBlockEntity station = (DroneStationBlockEntity) helper.getBlockEntity(STATION);
        // Real (not fake) players: fake players are never allowed to own a station.
        ServerPlayer owner = realPlayer(helper, "owner");
        ServerPlayer other = realPlayer(helper, "stranger");
        station.claimOwnership(owner);
        // The gametest server treats everyone as an operator (operators may use any station); make sure these aren't.
        var players = helper.getLevel().getServer().getPlayerList();
        helper.assertFalse(players.isOp(other.getGameProfile()), "test setup: fake player is an operator"
            + " (allowCommandsForAll=" + players.isAllowCommandsForAllPlayers() + ")");

        helper.assertTrue(station.getAccessMode() == StationAccess.Mode.PRIVATE, "new station should be private");
        helper.assertTrue(StationAccess.canUse(owner, station), "owner can't use own station");
        helper.assertFalse(StationAccess.canUse(other, station), "stranger can use a private station");
        helper.assertTrue(StationAccess.canManage(owner, station), "owner can't manage");
        helper.assertFalse(StationAccess.canManage(other, station), "stranger can manage");
        helper.assertFalse(StationAccess.mayOverride(other), "survival non-op may use OP override");

        station.setAccessMode(StationAccess.Mode.SHARED);
        helper.assertTrue(StationAccess.canUse(other, station), "stranger can't use a shared station");
        helper.assertFalse(StationAccess.canManage(other, station), "stranger can manage a shared station");
        helper.assertTrue(station.getStationOwnerId().equals(owner.getUUID()), "owner changed");
        helper.succeed();
    }
}
