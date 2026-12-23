package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.compat.create.CreateClipboard;
import io.github.watdafawx.shapewright.compat.jei.JeiBookmarks;
import io.github.watdafawx.shapewright.screen.MaterialsScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The Materials screen's two exports, pressed like a player would: the missing blocks go onto a Create
 * clipboard and into JEI's bookmarks. Runs only with Create and JEI in the run's mods.
 */
final class MaterialsExportTest {

    private MaterialsExportTest() {}

    static SelfTest.Seq scenario() {
        return new SelfTest.Seq("materials-export")
                .onServerRun(p -> {
                    SelfTest.clearPlayer(p);
                    p.setGameMode(GameType.SURVIVAL);
                    p.getInventory().setItem(0, new ItemStack(clipboard()));
                    p.getInventory().setItem(1, new ItemStack(Items.GLASS, 64));
                })
                .waitTicks(20)
                .run(MaterialsExportTest::openList)
                .waitTicks(20)
                .screenshotStep("materials-export-buttons")
                .run(() -> press("To clipboard"))
                .waitTicks(20)
                .check("clipboard-lists-only-the-missing", () -> SelfTest.onServer(p -> {
                    String content = content(p.getInventory().getItem(0));
                    List<String> problems = new ArrayList<>();
                    for (String wanted : List.of("minecraft:stone", "x200", "minecraft:oak_planks", "minecraft:white_wool")) {
                        if (!content.replace(" ", "").contains(wanted.replace(" ", ""))) problems.add(wanted + " not on the clipboard: " + content);
                    }
                    if (content.contains("minecraft:glass")) problems.add("glass is carried but was listed");
                    return problems;
                }))
                .run(() -> Minecraft.getInstance().setScreen(null))
                .run(() -> Minecraft.getInstance().player.getInventory().selected = 0)
                .waitTicks(10)
                .run(() -> Minecraft.getInstance().gameMode.useItem(Minecraft.getInstance().player, InteractionHand.MAIN_HAND))
                .waitTicks(30)
                .screenshotStep("materials-export-clipboard-open")
                .run(() -> Minecraft.getInstance().setScreen(null))
                // A clipboard holding the player's own notes must be left alone
                .check("clipboard-keeps-own-notes", () -> SelfTest.onServer(p -> {
                    ItemStack ours = p.getInventory().getItem(0);
                    if (CreateClipboard.findSlot(p) != 0) return List.of("the written clipboard was not found again");
                    ItemStack notes = ours.copy();
                    notes.remove(DataComponents.CUSTOM_DATA);
                    p.getInventory().setItem(0, notes);
                    int slot = CreateClipboard.findSlot(p);
                    p.getInventory().setItem(0, ours);
                    return slot < 0 ? List.of() : List.of("would overwrite a clipboard with the player's notes");
                }))
                .waitTicks(10)
                .run(MaterialsExportTest::openList)
                .waitTicks(20)
                .run(() -> press("Bookmark missing"))
                .waitTicks(10)
                .check("jei-bookmarks-the-missing", () -> expectBookmarks(Set.of(Items.STONE, Items.OAK_PLANKS, Items.WHITE_WOOL)))
                .run(() -> Minecraft.getInstance().setScreen(new InventoryScreen(Minecraft.getInstance().player)))
                .waitTicks(30)
                .screenshotStep("materials-export-bookmarks")
                .run(() -> Minecraft.getInstance().setScreen(null))
                // Once the stone is gathered, updating drops its bookmark and keeps the others
                .onServerRun(p -> {
                    for (int i = 0; i < 4; i++) p.getInventory().setItem(2 + i, new ItemStack(Items.STONE, 64));
                })
                .waitTicks(20)
                .run(MaterialsExportTest::openList)
                .waitTicks(20)
                .run(() -> press("Update bookmarks"))
                .waitTicks(10)
                .check("jei-update-drops-gathered", () -> expectBookmarks(Set.of(Items.OAK_PLANKS, Items.WHITE_WOOL)))
                .run(() -> press("Remove bookmarks"))
                .waitTicks(10)
                .check("jei-remove-bookmarks", () -> expectBookmarks(Set.of()))
                .run(() -> Minecraft.getInstance().setScreen(null))
                .onServerRun(p -> {
                    SelfTest.clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                });
    }

    private static void openList() {
        Map<Item, Integer> required = new LinkedHashMap<>();
        required.put(Items.STONE, 200);
        required.put(Items.OAK_PLANKS, 30);
        required.put(Items.GLASS, 5);
        required.put(Items.WHITE_WOOL, 3);
        Minecraft.getInstance().setScreen(new MaterialsScreen(null, required));
    }

    private static void press(String label) {
        KitScreensTest.widgets(Minecraft.getInstance().screen).stream()
                .filter(c -> c instanceof Button b && b.active && b.getMessage().getString().startsWith(label))
                .map(c -> (Button) c)
                .findFirst()
                .ifPresent(Button::onPress);
    }

    private static List<String> expectBookmarks(Set<Item> wanted) {
        if (!JeiBookmarks.isAvailable()) return List.of("JEI never handed over its bookmarks");
        Set<Item> got = Set.copyOf(JeiBookmarks.added());
        return got.equals(wanted) ? List.of() : List.of("bookmarked " + got + ", expected " + wanted);
    }

    private static Item clipboard() {
        return BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("create", "clipboard"));
    }

    /** The clipboard's data as the server saves it. */
    private static String content(ItemStack stack) {
        DataComponentType<?> type = BuiltInRegistries.DATA_COMPONENT_TYPE.get(
                ResourceLocation.fromNamespaceAndPath("create", "clipboard_content"));
        Object value = stack.get(type);
        return value == null ? "nothing" : encode(type, value);
    }

    @SuppressWarnings("unchecked")
    private static <T> String encode(DataComponentType<T> type, Object value) {
        ServerPlayer p = Minecraft.getInstance().getSingleplayerServer().getPlayerList().getPlayers().getFirst();
        return type.codec().encodeStart(p.registryAccess().createSerializationContext(
                com.mojang.serialization.JsonOps.INSTANCE), (T) value).getOrThrow().toString();
    }
}
