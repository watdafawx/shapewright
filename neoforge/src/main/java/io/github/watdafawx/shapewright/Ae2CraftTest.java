package io.github.watdafawx.shapewright;

import appeng.api.config.Actionable;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.implementations.blockentities.IWirelessAccessPoint;
import appeng.api.networking.IGrid;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.blockentity.crafting.PatternProviderBlockEntity;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.api.ids.AEComponents;
import io.github.watdafawx.shapewright.compat.ae2.AE2Integration;
import io.github.watdafawx.shapewright.screen.MaterialsScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.GameType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A real ME network (power, drive, crafting storage, one stick pattern, wireless access point) and a linked
 * terminal: the Materials screen's craft request must start a job. Runs only with AE2 in the run's mods.
 */
final class Ae2CraftTest {
    private static final BlockPos BASE = new BlockPos(600, -60, 600);

    private Ae2CraftTest() {}

    static SelfTest.Seq scenario() {
        AtomicReference<List<AE2Integration.CraftResult>> results = new AtomicReference<>();
        AtomicInteger before = new AtomicInteger(-1);
        return new SelfTest.Seq("ae2-craft")
                .onServerRun(p -> {
                    SelfTest.clearPlayer(p);
                    p.teleportTo(p.serverLevel(), BASE.getX() + 0.5, BASE.getY(), BASE.getZ() - 3.5, 0, 0);
                })
                .waitTicks(20)
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    level.setBlockAndUpdate(BASE, AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
                    level.setBlockAndUpdate(BASE.east(), AEBlocks.DRIVE.block().defaultBlockState());
                    level.setBlockAndUpdate(BASE.west(), AEBlocks.PATTERN_PROVIDER.block().defaultBlockState());
                    level.setBlockAndUpdate(BASE.south(), AEBlocks.CRAFTING_STORAGE_1K.block().defaultBlockState());
                    // The access point only connects through its back, so face it away from the energy cell
                    level.setBlockAndUpdate(BASE.above(), AEBlocks.WIRELESS_ACCESS_POINT.block().defaultBlockState()
                            .setValue(BlockStateProperties.FACING, Direction.UP));
                })
                .waitTicks(20)
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    ((DriveBlockEntity) level.getBlockEntity(BASE.east())).getInternalInventory()
                            .addItems(AEItems.ITEM_CELL_64K.stack());
                    @SuppressWarnings("unchecked")
                    RecipeHolder<CraftingRecipe> recipe = (RecipeHolder<CraftingRecipe>) level.getRecipeManager()
                            .byKey(ResourceLocation.withDefaultNamespace("stick")).orElseThrow();
                    ItemStack[] in = new ItemStack[9];
                    Arrays.fill(in, ItemStack.EMPTY);
                    in[0] = new ItemStack(Items.OAK_PLANKS);
                    in[3] = new ItemStack(Items.OAK_PLANKS);
                    ((PatternProviderBlockEntity) level.getBlockEntity(BASE.west())).getLogic().getPatternInv()
                            .addItems(PatternDetailsHelper.encodeCraftingPattern(recipe, in, new ItemStack(Items.STICK, 4), false, false));
                    ItemStack terminal = AEItems.WIRELESS_TERMINAL.stack();
                    terminal.set(AEComponents.WIRELESS_LINK_TARGET, GlobalPos.of(level.dimension(), BASE.above()));
                    p.getInventory().setItem(0, terminal);
                })
                .waitTicks(100)
                .onServerRun(p -> grid(p).getStorageService().getInventory()
                        .insert(AEItemKey.of(Items.OAK_PLANKS), 500, Actionable.MODULATE, IActionSource.empty()))
                .waitTicks(20)
                .check("ae2-network-ready", () -> SelfTest.onServer(p -> {
                    IGrid grid = grid(p);
                    if (grid == null) return List.of("the access point has no network");
                    return grid.getCraftingService().isCraftable(AEItemKey.of(Items.STICK))
                            ? List.of() : List.of("sticks are not craftable on the test network of " + grid.size() + " nodes");
                }))
                .onServerRun(p -> AE2Integration.requestCrafts(p,
                        List.of(new AE2Integration.CraftRequest(Items.STICK, 41)), results::set))
                .waitUntil(() -> results.get() != null, 400, "AE2 never answered the craft request")
                .check("ae2-craft-starts", () -> results.get() != null
                        && results.get().getFirst().outcome() == AE2Integration.CraftOutcome.STARTED
                        ? List.of() : List.of("craft request ended as " + results.get()))
                // No machine takes the pattern, so the job stays unfinished: it must still count as crafting
                .waitTicks(40)
                .check("ae2-job-counts-as-crafting", () -> SelfTest.onServer(p -> {
                    int crafting = AE2Integration.queryNetworkInfo(p, Items.STICK).crafting();
                    return crafting >= 41 ? List.of() : List.of("a running job for 41 sticks reads as " + crafting + " crafting");
                }))
                // A row far below the visible ones must follow the network too
                .onServerRun(p -> p.setGameMode(GameType.SURVIVAL))
                .run(() -> {
                    Map<Item, Integer> required = new LinkedHashMap<>();
                    BuiltInRegistries.ITEM.stream().filter(i -> i instanceof BlockItem && i != Items.OAK_PLANKS)
                            .limit(120).forEach(i -> required.put(i, 1000));
                    required.put(Items.OAK_PLANKS, 1);
                    Minecraft.getInstance().setScreen(new MaterialsScreen(null, required));
                })
                .waitTicks(100)
                .run(() -> before.set(AE2Integration.getCachedCount(Items.OAK_PLANKS)))
                .onServerRun(p -> grid(p).getStorageService().getInventory()
                        .insert(AEItemKey.of(Items.OAK_PLANKS), 100, Actionable.MODULATE, IActionSource.empty()))
                .waitTicks(100)
                .check("ae2-offscreen-row-refreshes", () -> {
                    int now = AE2Integration.getCachedCount(Items.OAK_PLANKS);
                    return before.get() >= 0 && now == before.get() + 100
                            ? List.of() : List.of("off-screen planks showed " + before.get() + " then " + now + " after adding 100");
                })
                .run(() -> Minecraft.getInstance().setScreen(null))
                .onServerRun(p -> p.setGameMode(GameType.CREATIVE));
    }

    private static IGrid grid(ServerPlayer p) {
        return p.serverLevel().getBlockEntity(BASE.above()) instanceof IWirelessAccessPoint wap ? wap.getGrid() : null;
    }
}
