package io.github.watdafawx.shapewright.drones.gametest;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.api.storage.cells.ICellWorkbenchItem;
import appeng.blockentity.crafting.PatternProviderBlockEntity;
import appeng.blockentity.storage.DriveBlockEntity;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.construction.ObstacleMode;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.ByteArrayOutputStream;

/**
 * A MEGA Cells bulk cell with a compression card lists only its cutoff form (here ingots) and shows 0 blocks, but
 * hands out blocks when asked. The station must count what it can take, or it crafts blocks for ever: they go back
 * into the cell and the list still shows 0. Needs the megacells jar in run-gametest/mods; passes unrun without it.
 */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class BulkCellGameTests {

    private static final int INGOTS = 1000;

    private static Item mega(String id) {
        return BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("megacells", id));
    }

    /** 4x4x4 iron blocks, as a Sponge v2 schematic: still building when the crafting planner submits. */
    private static byte[] ironCube() throws Exception {
        CompoundTag palette = new CompoundTag();
        palette.putInt("minecraft:iron_block", 0);
        CompoundTag root = new CompoundTag();
        root.putInt("Version", 2);
        root.putInt("DataVersion", SharedConstants.getCurrentVersion().getDataVersion().getVersion());
        root.putShort("Width", (short) 4);
        root.putShort("Height", (short) 4);
        root.putShort("Length", (short) 4);
        root.put("Palette", palette);
        root.putByteArray("BlockData", new byte[64]);
        try (var out = new ByteArrayOutputStream()) {
            NbtIo.writeCompressed(root, out);
            return out.toByteArray();
        }
    }

    @SuppressWarnings("unchecked")
    private static ItemStack bulkIronCell() {
        ItemStack cell = new ItemStack(mega("bulk_item_cell"));
        var workbench = (ICellWorkbenchItem) cell.getItem();
        workbench.getConfigInventory(cell).setStack(0, new GenericStack(AEItemKey.of(Items.IRON_INGOT), 1));
        workbench.getUpgrades(cell).addItems(new ItemStack(mega("compression_card")));
        // Cutoff 1 of nugget, ingot, block: stored and listed as ingots
        cell.set((DataComponentType<Integer>) BuiltInRegistries.DATA_COMPONENT_TYPE.get(
                ResourceLocation.fromNamespaceAndPath("megacells", "compression_cutoff")), 1);
        return cell;
    }

    @GameTest(template = "empty8", timeoutTicks = 1200)
    public static void takesBlocksFromACompressedBulkCell(GameTestHelper helper) throws Exception {
        if (!ModList.get().isLoaded("megacells")) {
            helper.succeed();
            return;
        }
        DroneStationBlockEntity station = MeGameTests.network(helper, "test.litematic", true);
        station.setBlueprintDataLocal("iron.schem", ironCube());
        station.setPreviewOffset(new BlockPos(0, 10, 0)); // clear of the test's barrier walls
        helper.setBlock(MeGameTests.STATION.east(3), MeGameTests.ae2("64k_crafting_storage"));
        DriveBlockEntity drive = (DriveBlockEntity) helper.getBlockEntity(MeGameTests.STATION.east(2));
        drive.getInternalInventory().setItemDirect(0, bulkIronCell());

        // A pattern makes the block craftable, as MEGA's Decompression Module does
        PatternProviderBlockEntity provider = (PatternProviderBlockEntity) helper.getBlockEntity(MeGameTests.STATION.east(4));
        @SuppressWarnings("unchecked")
        RecipeHolder<CraftingRecipe> recipe = (RecipeHolder<CraftingRecipe>) helper.getLevel().getServer().getRecipeManager()
                .byKey(ResourceLocation.withDefaultNamespace("iron_block")).orElseThrow();
        ItemStack[] inputs = new ItemStack[9];
        java.util.Arrays.fill(inputs, new ItemStack(Items.IRON_INGOT));
        provider.getLogic().getPatternInv().setItemDirect(0,
                PatternDetailsHelper.encodeCraftingPattern(recipe, inputs, new ItemStack(Items.IRON_BLOCK), false, false));
        provider.getLogic().updatePatterns();

        ServerPlayer builder = MeGameTests.player(helper, "bulk");
        AEItemKey block = AEItemKey.of(Items.IRON_BLOCK);
        int[] stage = {0};
        long[] since = {0};
        String[] wrong = {null};
        helper.onEachTick(() -> {
            if (!station.getMainNode().isActive() || station.getBlueprint() == null) return;
            var grid = station.getMainNode().getGrid();
            if (stage[0] == 0) {
                MeGameTests.insert(station, Items.IRON_INGOT, INGOTS);
                stage[0] = 1;
                since[0] = helper.getTick();
            } else if (stage[0] == 1 && helper.getTick() - since[0] > 20) { // the pattern has registered
                var entry = station.getMaterialsSnapshot().get(0);
                if (!entry.craftable()) wrong[0] = "test setup: iron block isn't craftable";
                else if (grid.getStorageService().getCachedInventory().get(block) != 0) wrong[0] = "test setup: blocks are listed";
                else if (entry.stored() != INGOTS / 9) wrong[0] = "materials show " + entry.stored() + " blocks in ME, expected " + INGOTS / 9;
                station.startBuildPhase(ObstacleMode.CLEAR, builder, false);
                stage[0] = 2;
            }
            if (stage[0] == 2 && wrong[0] == null && grid.getCraftingService().isRequesting(block)) wrong[0] = "crafted iron blocks the cell already had";
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(wrong[0] == null, String.valueOf(wrong[0]));
            helper.assertTrue(stage[0] == 2 && !station.isBuilding, "stage " + stage[0] + ", status " + station.getStatus());
            BlockPos base = station.getBlockPos().offset(station.getPreviewOffset());
            long placed = BlockPos.betweenClosedStream(base, base.offset(3, 3, 3))
                    .filter(at -> helper.getLevel().getBlockState(at).is(Blocks.IRON_BLOCK)).count();
            helper.assertTrue(placed == 64, "placed " + placed + "/64");
            long ingots = MeGameTests.stored(station, Items.IRON_INGOT);
            helper.assertTrue(ingots == INGOTS - 64 * 9, "ME ingots left: " + ingots);
        });
    }
}
