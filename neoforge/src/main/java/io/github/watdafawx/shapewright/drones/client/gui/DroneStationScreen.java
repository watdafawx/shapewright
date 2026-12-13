package io.github.watdafawx.shapewright.drones.client.gui;

import io.github.watdafawx.shapewright.hud.MenuSkin;
import io.github.watdafawx.shapewright.drones.BlueprintParser;
import io.github.watdafawx.shapewright.drones.schematic.SchematicFormat;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AmountFormat;
import io.github.watdafawx.shapewright.drones.ae2.StationStatus;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.client.StationStatusText;
import io.github.watdafawx.shapewright.drones.client.BlueprintUploader;
import io.github.watdafawx.shapewright.drones.config.StationConfig;
import io.github.watdafawx.shapewright.drones.network.MaterialsPacket;
import io.github.watdafawx.shapewright.drones.network.ReplaceBlockPacket;
import io.github.watdafawx.shapewright.screen.BlockPickerScreen;
import io.github.watdafawx.shapewright.screen.MissingBlocks;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import io.github.watdafawx.shapewright.drones.network.SetPreviewPacket;
import io.github.watdafawx.shapewright.drones.network.SkipMaterialPacket;
import io.github.watdafawx.shapewright.drones.network.StationCardPacket;
import io.github.watdafawx.shapewright.drones.network.StartBuildPacket;
import io.github.watdafawx.shapewright.drones.network.StationActionPacket;
import io.github.watdafawx.shapewright.drones.security.DroneSecurity;
import io.github.watdafawx.shapewright.drones.security.StationAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import io.github.watdafawx.shapewright.drones.config.ClientConfig;
import io.github.watdafawx.shapewright.drones.construction.AccelCards;
import io.github.watdafawx.shapewright.drones.construction.ServerLoad;
import io.github.watdafawx.shapewright.drones.construction.ObstacleMode;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import io.github.watdafawx.shapewright.screen.SchematicLibraryScreen;
import io.github.watdafawx.shapewright.screen.SchematicThumbs;
import io.github.watdafawx.shapewright.utilities.ItemQuery;
import org.lwjgl.glfw.GLFW;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.nio.file.Path;
import java.util.stream.Stream;
import java.util.List;

/**
 * The Drone Station screen (client only). Two tabs: <i>Schematics</i> shows the loaded schematic (picture, size, block
 * count) and opens Shapewright's schematic library to choose another (search, folders, previews; the picked file is
 * uploaded to the station in pieces), <i>Materials</i> shows the build's bill
 * from {@link MaterialsPacket}, asked for again once a second, with a Skip button per material while building; above
 * it, the blocks this game doesn't have, each with a block to build instead (see {@link ReplaceBlockPacket}). A search
 * box (JEI's syntax, see {@link MaterialSearch}; right-click clears, Ctrl+F focuses) and a "Show" button (all, missing,
 * craftable, no pattern) narrow the list. Right of the panel, AE2-style card slots (see {@link StationCardPacket}).
 * Holding Alt scrolls a page at a time.
 * Footer: the "Blocks in the way" mode, Preview, Build / Stop / Resume and the cards' speed and load (see
 * {@link ServerLoad}). Creative and operator players holding Ctrl + Shift turn Build into the OP override.
 *
 * <p>Everything here is only a request. The server checks permissions and the server config (allowClearMode,
 * allowOpOverride, file size limits) again before it acts; the screen reads the same synced config only to hide
 * options the server would refuse.
 */
public class DroneStationScreen extends Screen {

    private static final int PANEL_WIDTH = 280;
    private static final int ENTRY_HEIGHT = 20;
    private static final int LIST_TOP = 56;
    private static final int FOOTER_HEIGHT = 128;
    private static final int BUTTON_HEIGHT = 20;
    private static final int MATERIALS_REFRESH_TICKS = 20;
    private static final int COLOR_OVERRIDE = 0xFFFF55FF; // light purple, like creative-only things in vanilla

    private static final int COLOR_TEXT = 0xFFFFFFFF;
    private static final int COLOR_DIM = 0xFFA0A0A0;
    private static final int COLOR_LOADED = StationStatusText.CYAN; // same cyan as the preview wireframe

    private static final int SEARCH_ROW = 20;
    private static final int SHOW_WIDTH = 96;
    /** A slot of the card column right of the panel: the station's cards on top, the player's own below. */
    private static final int CARD_SLOT = 18;

    private enum Tab { SCHEMATICS, MATERIALS }

    /** Which materials the list shows. "Missing" = the network holds fewer than are still to be placed. */
    private enum Show {
        ALL("All", "Every material."),
        MISSING("Missing", "What the ME network doesn't hold enough of, and blocks this game doesn't have that nothing was picked for."),
        CRAFTABLE("Craftable", "Missing, but the network has a pattern for it (or is crafting it)."),
        NO_PATTERN("No pattern", "Missing and can't be auto-crafted: these you have to get yourself.");

        private final String label, description;

        Show(String label, String description) {
            this.label = label;
            this.description = description;
        }

        private boolean accepts(MaterialsPacket.Entry e) {
            if (this == ALL) return true;
            if (e.stored() >= e.remaining()) return false;
            return this == MISSING || (this == CRAFTABLE) == (e.craftable() || e.crafting());
        }
    }

    /** Remembered between openings for convenience. */
    // Remembered in the client config, so they survive a restart
    private static ObstacleMode obstacleChoice = ClientConfig.read(ClientConfig.OBSTACLE_MODE, ObstacleMode.BUILD_AROUND);
    private static boolean drainChoice = ClientConfig.read(ClientConfig.DRAIN_FLUIDS, true);
    private static boolean mobsChoice = ClientConfig.read(ClientConfig.MOVE_MOBS, true);
    /** Edge slope width; 0 = sharp. Cycles through {@link #EDGE_WIDTHS}. */
    private static int edgeChoice = ClientConfig.read(ClientConfig.EDGE_WIDTH, 8);
    private static final int[] EDGE_WIDTHS = {0, 4, 8, 16, 32};
    private static Tab lastTab = Tab.SCHEMATICS;
    private static Show show = Show.ALL;

    private final BlockPos stationPos;
    /** The library file each station was last given from this client, so its card can show the right picture. */
    private static final Map<BlockPos, Path> LAST_PICKED = new HashMap<>();
    private Tab tab = lastTab;

    /** Picture of the loaded schematic; made in init, released when the screen goes away (also while the library is open). */
    @Nullable private SchematicThumbs currentThumb;
    @Nullable private Button chooseButton;
    @Nullable private MaterialList materialList;
    @Nullable private List<MaterialsPacket.Entry> shownMaterials;
    /** The parsed schematic the list's unknown-block rows came from. */
    @Nullable private BlueprintParser.Blueprint shownBlueprint;
    private final MaterialSearch materialSearch = new MaterialSearch();
    private String search = "";
    @Nullable private EditBox searchBox;
    /** The search or the filter changed: the rows need picking again. */
    private boolean rowsDirty;
    /** The search or the filter left nothing of a list that isn't empty. */
    private boolean allHidden;
    /** Where the list was before the block picker opened, or -1. */
    private double returnScroll = -1;
    private int ticksUntilRefresh = 0;

    private Button obstacleButton;
    private Button fluidsButton;
    private Button mobsButton;
    private Button edgesButton;
    private Button previewButton;
    private Button speedButton;
    private Button buildButton;
    @Nullable private Button accessButton;
    /** What Build's tooltip was last made for: plain or armed for OP override. */
    @Nullable private Boolean tooltipArmed;
    /** The in-game selftest can't hold real keys: true stands for Ctrl + Shift. */
    private boolean overrideKeysForTest;

    public DroneStationScreen(BlockPos stationPos) {
        super(Component.literal("Drone Station"));
        this.stationPos = stationPos;
    }

    private int left() {
        return (this.width - PANEL_WIDTH) / 2;
    }

    private int listHeight() {
        return Math.max(ENTRY_HEIGHT * 2, this.height - LIST_TOP - FOOTER_HEIGHT);
    }

    /**
     * Client-side only decides whether Ctrl + Shift arms the OP override: creative mode, or the server gave us
     * gamemaster (op) permission. The server checks again before honouring it.
     */
    private boolean clientMayOverride() {
        LocalPlayer player = this.minecraft == null ? null : this.minecraft.player;
        return StationConfig.allowOpOverride() && player != null && (player.isCreative() || player.hasPermissions(2));
    }

    @Override
    protected void init() {
        super.init();
        this.tooltipArmed = null;
        if (!isAllowed(obstacleChoice)) obstacleChoice = ObstacleMode.BUILD_AROUND; // the server turned "Clear them" off
        int left = left();
        DroneStationBlockEntity station = getStation();

        // Access button (owner only), right of the owner line.
        this.accessButton = null;
        if (station != null && this.minecraft != null && this.minecraft.player != null
                && StationAccess.clientIsOwner(this.minecraft.player, station)) {
            this.accessButton = this.addRenderableWidget(Button.builder(accessLabel(station), b ->
                    PacketDistributor.sendToServer(new StationActionPacket(this.stationPos, StationActionPacket.Action.CYCLE_ACCESS)))
                .pos(left + PANEL_WIDTH - 100, 16).size(100, 16).build());
        }

        // Tabs.
        int tabWidth = PANEL_WIDTH / 2 - 2;
        Button schematicsTab = this.addRenderableWidget(Button.builder(Component.literal("Schematics"), b -> switchTab(Tab.SCHEMATICS))
            .pos(left, 34).size(tabWidth, 18).build());
        Button materialsTab = this.addRenderableWidget(Button.builder(Component.literal("Materials"), b -> switchTab(Tab.MATERIALS))
            .pos(left + PANEL_WIDTH - tabWidth, 34).size(tabWidth, 18).build());
        schematicsTab.active = this.tab != Tab.SCHEMATICS;
        materialsTab.active = this.tab != Tab.MATERIALS;

        // The list for the current tab.
        this.materialList = null;
        this.chooseButton = null;
        this.searchBox = null;
        if (this.tab == Tab.SCHEMATICS) {
            if (this.currentThumb != null) this.currentThumb.close();
            this.currentThumb = new SchematicThumbs();
            this.chooseButton = this.addRenderableWidget(Button.builder(Component.literal("Choose schematic..."), b -> openLibrary())
                .pos(left, LIST_TOP + listHeight() - BUTTON_HEIGHT).size(PANEL_WIDTH, BUTTON_HEIGHT)
                .tooltip(Tooltip.create(Component.literal("Search, browse folders and preview every schematic file.")))
                .build());
        } else {
            addSearchRow(left);
            this.materialList = new MaterialList(this.minecraft, PANEL_WIDTH, listHeight() - SEARCH_ROW, LIST_TOP + SEARCH_ROW);
            this.materialList.setX(left);
            this.shownMaterials = null;
            this.shownBlueprint = null;
            refreshMaterials();
            if (this.returnScroll >= 0) {
                this.materialList.setScrollAmount(this.returnScroll);
                this.returnScroll = -1;
            }
            this.addRenderableWidget(this.materialList);
            requestMaterials();
        }

        // Footer.
        int y = LIST_TOP + listHeight() + 18; // room for the status line
        this.obstacleButton = this.addRenderableWidget(Button.builder(obstacleLabel(obstacleChoice), b -> {
                obstacleChoice = nextAllowed(obstacleChoice);
                ClientConfig.remember(ClientConfig.OBSTACLE_MODE, obstacleChoice);
                b.setMessage(obstacleLabel(obstacleChoice));
                b.setTooltip(obstacleTooltip(obstacleChoice));
            })
            .pos(left, y).size(PANEL_WIDTH, BUTTON_HEIGHT).tooltip(obstacleTooltip(obstacleChoice)).build());

        y += 24;
        int thirdWidth = (PANEL_WIDTH - 8) / 3;
        this.fluidsButton = this.addRenderableWidget(Button.builder(fluidsLabel(), b -> {
                drainChoice = !drainChoice;
                ClientConfig.remember(ClientConfig.DRAIN_FLUIDS, drainChoice);
                b.setMessage(fluidsLabel());
                b.setTooltip(fluidsTooltip());
            })
            .pos(left, y).size(thirdWidth, BUTTON_HEIGHT).tooltip(fluidsTooltip()).build());
        this.mobsButton = this.addRenderableWidget(Button.builder(mobsLabel(), b -> {
                mobsChoice = !mobsChoice;
                ClientConfig.remember(ClientConfig.MOVE_MOBS, mobsChoice);
                b.setMessage(mobsLabel());
                b.setTooltip(mobsTooltip());
            })
            .pos(left + thirdWidth + 4, y).size(thirdWidth, BUTTON_HEIGHT).tooltip(mobsTooltip()).build());
        this.edgesButton = this.addRenderableWidget(Button.builder(edgesLabel(), b -> {
                edgeChoice = nextEdgeWidth(edgeChoice);
                ClientConfig.remember(ClientConfig.EDGE_WIDTH, edgeChoice);
                b.setMessage(edgesLabel());
                b.setTooltip(edgesTooltip());
            })
            .pos(left + PANEL_WIDTH - thirdWidth, y).size(thirdWidth, BUTTON_HEIGHT).tooltip(edgesTooltip()).build());

        y += 24;
        int sideWidth = 80;
        this.previewButton = this.addRenderableWidget(Button.builder(Component.literal("Preview"), b -> togglePreview())
            .pos(left, y).size(sideWidth, BUTTON_HEIGHT).build());
        this.buildButton = this.addRenderableWidget(new BuildButton(left + sideWidth + 4, y, PANEL_WIDTH - 2 * sideWidth - 8));
        this.speedButton = this.addRenderableWidget(Button.builder(Component.empty(), b ->
                PacketDistributor.sendToServer(new StationActionPacket(this.stationPos, StationActionPacket.Action.CYCLE_LOAD)))
            .pos(left + PANEL_WIDTH - sideWidth, y).size(sideWidth, BUTTON_HEIGHT).build());

        y += 24;
        this.addRenderableWidget(Button.builder(Component.literal("Close"), b -> this.onClose())
            .pos(left, y).size(PANEL_WIDTH, BUTTON_HEIGHT).build());

        updateButtons();
    }

    private void addSearchRow(int left) {
        EditBox box = new EditBox(this.font, left + 1, LIST_TOP + 1, PANEL_WIDTH - SHOW_WIDTH - 6, 16,
                Component.literal("Search materials"));
        box.setMaxLength(128);
        box.setHint(Component.literal("Search  @mod #tag $tooltip"));
        box.setValue(this.search);
        box.setResponder(text -> {
            this.search = text;
            refilter();
        });
        box.setTooltip(Tooltip.create(Component.literal("Words match the name or tooltip.\n@ mod, # tag, $ tooltip, & id, "
                + "% creative tab\n-word leaves out, a|b either one, \"two words\" together\nRight-click clears.")));
        this.searchBox = this.addRenderableWidget(box);
        this.addRenderableWidget(Button.builder(showLabel(), b -> {
                show = Show.values()[(show.ordinal() + 1) % Show.values().length];
                b.setMessage(showLabel());
                b.setTooltip(Tooltip.create(Component.literal(show.description + "\nClick to change.")));
                refilter();
            })
            .pos(left + PANEL_WIDTH - SHOW_WIDTH, LIST_TOP).size(SHOW_WIDTH, 18)
            .tooltip(Tooltip.create(Component.literal(show.description + "\nClick to change."))).build());
    }

    private static Component showLabel() {
        return Component.literal("Show: " + show.label);
    }

    private void refilter() {
        if (this.materialList == null) return;
        this.rowsDirty = true;
        refreshMaterials();
        this.materialList.setScrollAmount(0);
    }

    private int cardsLeft() {
        return left() + PANEL_WIDTH + 4;
    }

    private static int installedTop(int index) {
        return LIST_TOP + index * CARD_SLOT;
    }

    private static int carriedTop(int index) {
        return installedTop(AccelCards.SLOTS) + 8 + index * CARD_SLOT;
    }

    private boolean overCardSlot(double mouseX, double mouseY, int top) {
        return mouseX >= cardsLeft() && mouseX < cardsLeft() + CARD_SLOT && mouseY >= top && mouseY < top + CARD_SLOT;
    }

    /** The player's inventory slots holding cards, one slot per kind of card. */
    private List<Integer> carriedCards() {
        List<Integer> slots = new ArrayList<>();
        LocalPlayer player = this.minecraft == null ? null : this.minecraft.player;
        if (player == null) return slots;
        var seen = new java.util.HashSet<net.minecraft.world.item.Item>();
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (!stack.isEmpty() && AccelCards.isCard(stack.getItem()) && seen.add(stack.getItem())) slots.add(i);
        }
        return slots;
    }

    /** Upgrade slots as AE2's machines have them: click yours to put one in, click the station's to take it out. */
    private void renderCards(GuiGraphics g, DroneStationBlockEntity station, int mouseX, int mouseY) {
        int x = cardsLeft();
        for (int i = 0; i < AccelCards.SLOTS; i++) {
            ItemStack card = station.getUpgrades().getStackInSlot(i);
            boolean hovered = overCardSlot(mouseX, mouseY, installedTop(i));
            MenuSkin.inset(g, x, installedTop(i), CARD_SLOT, CARD_SLOT);
            if (card.isEmpty()) g.drawCenteredString(this.font, "+", x + CARD_SLOT / 2, installedTop(i) + 5, COLOR_DIM);
            else g.renderItem(card, x + 1, installedTop(i) + 1);
            if (!hovered) continue;
            cardTooltip(card.isEmpty()
                ? "Acceleration card slot (AE2 or addon cards; they multiply). Click a card below to put it in."
                : card.getHoverName().getString() + ": x" + AccelCards.speed(card.getItem()) + " drones. Click to take it out.");
        }
        List<Integer> carried = carriedCards();
        for (int i = 0; i < carried.size() && this.minecraft != null && this.minecraft.player != null; i++) {
            ItemStack stack = this.minecraft.player.getInventory().getItem(carried.get(i));
            int top = carriedTop(i);
            g.fill(x, top, x + CARD_SLOT, top + CARD_SLOT, overCardSlot(mouseX, mouseY, top) ? 0x80FFFFFF : 0x60000000);
            g.renderItem(stack, x + 1, top + 1);
            g.renderItemDecorations(this.font, stack, x + 1, top + 1);
            if (overCardSlot(mouseX, mouseY, top)) {
                cardTooltip(stack.getHoverName().getString() + " (yours): x" + AccelCards.speed(stack.getItem())
                    + " drones. Click to put one in, shift + click for all that fit.");
            }
        }
    }

    private void cardTooltip(String text) {
        setTooltipForNextRenderPass(this.font.split(Component.literal(text), 200));
    }

    /** True if the click was on a card slot. */
    private boolean clickCards(double mouseX, double mouseY) {
        DroneStationBlockEntity station = getStation();
        if (station == null || !canUse()) return false;
        for (int i = 0; i < AccelCards.SLOTS; i++) {
            if (!overCardSlot(mouseX, mouseY, installedTop(i))) continue;
            if (!station.getUpgrades().getStackInSlot(i).isEmpty()) sendCard(false, i);
            return true;
        }
        List<Integer> carried = carriedCards();
        for (int i = 0; i < carried.size(); i++) {
            if (!overCardSlot(mouseX, mouseY, carriedTop(i))) continue;
            sendCard(true, carried.get(i));
            return true;
        }
        return false;
    }

    private void sendCard(boolean install, int slot) {
        PacketDistributor.sendToServer(new StationCardPacket(this.stationPos, install, slot, Screen.hasShiftDown()));
        if (this.minecraft != null) {
            this.minecraft.getSoundManager().play(
                net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && clickCards(mouseX, mouseY)) return true;
        if (button == 1 && this.searchBox != null && this.searchBox.isMouseOver(mouseX, mouseY)) {
            this.searchBox.setValue("");
            this.setFocused(this.searchBox);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (this.searchBox != null && Screen.hasControlDown() && keyCode == GLFW.GLFW_KEY_F) {
            this.setFocused(this.searchBox);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void switchTab(Tab newTab) {
        this.tab = newTab;
        lastTab = newTab;
        this.rebuildWidgets();
    }

    /** Shapewright's library, plus old MCEdit {@code .schematic} files (only the station reads those) from the same folders. */
    private static List<SchematicLibrary.Entry> libraryEntries() {
        List<SchematicLibrary.Entry> entries = new ArrayList<>(SchematicLibrary.entries());
        for (Path root : SchematicLibrary.folders()) {
            if (!Files.isDirectory(root)) continue;
            try (Stream<Path> files = Files.walk(root, 8)) {
                files.filter(f -> f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".schematic") && Files.isRegularFile(f))
                    .forEach(f -> {
                        String name = root.relativize(f).toString().replace('\\', '/');
                        int slash = name.indexOf('/');
                        long bytes;
                        try { bytes = Files.size(f); } catch (IOException e) { return; }
                        entries.add(new SchematicLibrary.Entry(name, slash < 0 ? "" : name.substring(0, slash), f, "schematic", bytes, null));
                    });
            } catch (IOException | RuntimeException ignored) {
                // an unreadable folder just adds nothing
            }
        }
        entries.sort(Comparator.comparing((SchematicLibrary.Entry e) -> e.folder().isEmpty())
            .thenComparing(SchematicLibrary.Entry::folder, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(SchematicLibrary.Entry::name, String.CASE_INSENSITIVE_ORDER));
        return entries;
    }

    /** Why the station can't take this file (the server's size limit, from the synced config), or null. */
    @Nullable
    private static String unavailableReason(SchematicLibrary.Entry entry) {
        int maxBytes = StationConfig.maxSchematicBytes();
        return entry.bytes() > maxBytes ? "Over " + DroneSecurity.formatSize(maxBytes) + ", can't load" : null;
    }

    private void openLibrary() {
        if (this.minecraft == null) return;
        Path last = LAST_PICKED.get(this.stationPos);
        String current = "";
        for (SchematicLibrary.Entry e : libraryEntries()) {
            if (last != null ? e.file().equals(last) : e.file().getFileName().toString().equals(loadedName())) { current = e.name(); break; }
        }
        this.minecraft.setScreen(new SchematicLibraryScreen(this, current, Component.literal("Drone Station: choose a schematic"),
            DroneStationScreen::libraryEntries, DroneStationScreen::unavailableReason, name -> {
                for (SchematicLibrary.Entry e : libraryEntries()) {
                    if (e.name().equals(name)) {
                        LAST_PICKED.put(this.stationPos, e.file());
                        loadSchematic(e.file().toFile());
                        return;
                    }
                }
            }));
    }

    /** The library file of the loaded schematic: the one picked here last, else a file of the same name. */
    @Nullable
    private Path currentFile() {
        String loaded = loadedName();
        if (loaded.isEmpty()) return null;
        Path last = LAST_PICKED.get(this.stationPos);
        if (last != null && last.getFileName().toString().equals(loaded) && Files.isRegularFile(last)) return last;
        for (SchematicLibrary.Entry e : SchematicLibrary.entries()) {
            if (e.file().getFileName().toString().equals(loaded)) return e.preview() != null ? e.preview() : e.file();
        }
        return null;
    }

    // ------------------------------------------------------------------ actions

    private boolean canUse() {
        DroneStationBlockEntity station = getStation();
        return station != null && this.minecraft != null && this.minecraft.player != null
            && StationAccess.clientCanUse(this.minecraft.player, station);
    }

    private void loadSchematic(File file) {
        DroneStationBlockEntity station = getStation();
        if (station == null || station.isBuilding || !canUse()) return;
        if (station.isPaused()) {
            sendLocalMessage("This build is paused. Resume it or cancel it before loading another schematic.");
            return;
        }
        // Re-clicking the loaded schematic shouldn't reset the wand's positioning.
        if (file.getName().equals(station.getBlueprintName()) && station.hasBlueprint()) return;
        int maxBytes = StationConfig.maxSchematicBytes(); // the server's limit (server config is synced)
        if (file.length() > maxBytes) {
            sendLocalMessage(file.getName() + " is over " + DroneSecurity.formatSize(maxBytes) + " and can't be loaded.");
            return;
        }

        // Read off the render thread (big files take a moment), then upload from the client thread.
        BlockPos pos = this.stationPos;
        Minecraft minecraft = Minecraft.getInstance();
        java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try {
                return Files.readAllBytes(file.toPath());
            } catch (IOException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }, net.minecraft.Util.ioPool()).whenCompleteAsync((data, error) -> {
            if (error != null) {
                sendLocalMessage("Couldn't read " + file.getName() + ": " + BlueprintParser.failureMessage(error));
                return;
            }
            if (!(minecraft.level != null && minecraft.level.getBlockEntity(pos) instanceof DroneStationBlockEntity target)
                    || target.isBuilding || target.isPaused()) return;
            BlueprintUploader.upload(pos, file.getName(), data); // in pieces, so big files work on any server
            target.setBlueprintDataLocal(file.getName(), data); // instant on this client; the server syncs everyone else
            if (minecraft.screen == this) updateButtons();
        }, minecraft);
        updateButtons();
    }

    /** "Clear them" can be switched off in the server config; the button then skips it. */
    private static boolean isAllowed(ObstacleMode mode) {
        return mode != ObstacleMode.CLEAR || StationConfig.allowClearMode();
    }

    private static ObstacleMode nextAllowed(ObstacleMode mode) {
        ObstacleMode next = mode.next();
        while (!isAllowed(next)) next = next.next();
        return next;
    }

    private static Component obstacleLabel(ObstacleMode mode) {
        return Component.literal("Blocks in the way: " + mode.label());
    }

    private static Component fluidsLabel() {
        return Component.literal("Fluids: " + (drainChoice ? "Drain" : "Keep"));
    }

    private static Tooltip fluidsTooltip() {
        return Tooltip.create(Component.literal((drainChoice
            ? "Water, lava, oil... where the schematic has air or another block is drained; each source goes into the ME network as a bucket."
            : "Fluids in the build area stay where they are; blocks are still placed over them.") + "\nClick to change."));
    }

    private static int nextEdgeWidth(int current) {
        for (int w : EDGE_WIDTHS) if (w > current) return w;
        return 0;
    }

    private static Component edgesLabel() {
        return Component.literal("Edges: " + (edgeChoice <= 0 ? "Sharp" : "Slope " + edgeChoice));
    }

    private static Tooltip edgesTooltip() {
        return Tooltip.create(Component.literal((edgeChoice <= 0
            ? "The ground round the build is left as it is: a box-shaped schematic leaves straight walls and steps."
            : "The natural ground within " + edgeChoice + " blocks of the build is cut down or filled up (dirt from the network) "
                + "into a slope that meets the build. Stations, cables, chests and anything built are left alone, with the "
                + "ground under them.")
            + "\nOnly with \"Blocks in the way: Clear them\".\nClick to change."));
    }

    private static Component mobsLabel() {
        return Component.literal("Mobs: " + (mobsChoice ? "Move out" : "Leave"));
    }

    private static Tooltip mobsTooltip() {
        return Tooltip.create(Component.literal((mobsChoice
            ? "Animals, mobs, armor stands and minecarts where a block is about to land are moved just outside the build."
            : "Mobs are left where they are and may suffocate or be walled in.") + " Drones always wait for players.\nClick to change."));
    }

    private static Tooltip obstacleTooltip(ObstacleMode mode) {
        return Tooltip.create(Component.literal(mode.description() + "\nClick to change."));
    }

    /** Preview button: show/hide the hologram, hide it for this build (just for you), or cancel a paused build. */
    private void togglePreview() {
        DroneStationBlockEntity station = getStation();
        if (station == null) return;
        if (station.isBuilding) {
            station.setClientHideHologram(!station.isClientHideHologram());
            return;
        }
        if (station.isPaused()) {
            PacketDistributor.sendToServer(new StationActionPacket(this.stationPos, StationActionPacket.Action.STOP_BUILD));
            return;
        }
        if (station.getBlueprint() == null) return;
        boolean newValue = !station.isPreviewing;
        PacketDistributor.sendToServer(new SetPreviewPacket(this.stationPos, newValue));
        station.isPreviewing = newValue; // show it instantly; the server sync confirms for everyone
        this.onClose();
    }

    private void buildOrStop() {
        DroneStationBlockEntity station = getStation();
        if (station == null) return;
        if (station.isBuilding) {
            PacketDistributor.sendToServer(new StationActionPacket(this.stationPos, StationActionPacket.Action.STOP_BUILD));
            return;
        }
        if (station.getBlueprint() == null) return;
        // A paused build resumes with its own settings; the server ignores the mode we send for it.
        PacketDistributor.sendToServer(new StartBuildPacket(this.stationPos, obstacleChoice, false, drainChoice, mobsChoice, edgeChoice));
        this.onClose();
    }

    /** Ctrl + Shift held by someone who may, with something to build: Build means OP override. */
    public boolean overrideArmed() {
        DroneStationBlockEntity station = getStation();
        return (this.overrideKeysForTest || Screen.hasControlDown() && Screen.hasShiftDown()) && clientMayOverride() && canUse()
            && station != null && !station.isBuilding && !station.isPaused() && station.getBlueprint() != null;
    }

    public void holdOverrideKeysForTest(boolean held) {
        this.overrideKeysForTest = held;
    }

    /** OP override: build the whole thing with materials made from nothing (server re-checks creative/op). */
    private void buildOverride() {
        DroneStationBlockEntity station = getStation();
        if (station == null || station.isBuilding || station.isPaused() || station.getBlueprint() == null) return;
        PacketDistributor.sendToServer(new StartBuildPacket(this.stationPos, obstacleChoice, true, drainChoice, mobsChoice, edgeChoice));
        this.onClose();
    }

    private void requestMaterials() {
        PacketDistributor.sendToServer(new StationActionPacket(this.stationPos, StationActionPacket.Action.REQUEST_MATERIALS));
        this.ticksUntilRefresh = MATERIALS_REFRESH_TICKS;
    }

    private void refreshMaterials() {
        if (this.materialList == null) return;
        DroneStationBlockEntity station = getStation();
        BlueprintParser.Blueprint blueprint = station == null ? null : station.getBlueprint();
        if (blueprint == null && station != null && station.isBlueprintLoading()) return; // being read again: keep what's shown
        List<MaterialsPacket.Entry> latest = MaterialsPacket.CLIENT_CACHE.get(this.stationPos);
        if (!this.rowsDirty && latest == this.shownMaterials && blueprint == this.shownBlueprint) return;
        this.rowsDirty = false;
        this.shownMaterials = latest;
        this.shownBlueprint = blueprint;
        List<Row> rows = new ArrayList<>();
        ItemQuery query = ItemQuery.parse(this.search);
        boolean any = latest != null && !latest.isEmpty();
        if (blueprint != null) {
            blueprint.missing().entrySet().stream()
                .filter(e -> e.getValue() > 0)
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .map(e -> new MissingEntry(e.getKey(), e.getValue()))
                .forEach(row -> {
                    Block block = row.replacement();
                    boolean wanted = show == Show.ALL || show == Show.MISSING && block == null;
                    if (wanted && this.materialSearch.matches(query, row.id, block)) rows.add(row);
                });
            any |= blueprint.missing().values().stream().anyMatch(count -> count > 0);
        }
        if (latest != null) {
            for (MaterialsPacket.Entry entry : latest) {
                if (show.accepts(entry) && this.materialSearch.matches(query, entry.key())) rows.add(new MaterialEntry(entry));
            }
        }
        this.allHidden = any && rows.isEmpty();
        this.materialList.replaceEntries(rows);
    }

    /** Lets the player choose what to build where the schematic wants {@code missing}. */
    private void chooseReplacement(String missing) {
        if (this.minecraft == null || this.materialList == null) return;
        this.returnScroll = this.materialList.getScrollAmount();
        this.minecraft.setScreen(BlockPickerScreen.everyBlock(this, Component.literal("Build instead of " + MissingBlocks.name(missing)),
            MissingBlocks.search(missing), item -> {
                if (item != null && !(item instanceof BlockItem)) return;
                String block = item == null ? "" : BuiltInRegistries.BLOCK.getKey(((BlockItem) item).getBlock()).toString();
                PacketDistributor.sendToServer(new ReplaceBlockPacket(this.stationPos, missing, block));
            }));
    }

    private void updateButtons() {
        DroneStationBlockEntity station = getStation();
        boolean allowed = canUse();
        boolean hasBlueprint = station != null && station.getBlueprint() != null;
        boolean building = station != null && station.isBuilding;
        boolean paused = station != null && station.isPaused();

        // While building it only hides the hologram on this screen's client, so anyone may use it
        this.previewButton.active = building || allowed && (paused || hasBlueprint);
        this.previewButton.setMessage(Component.literal(paused ? "Cancel Build"
            : building ? (station.isClientHideHologram() ? "Show Preview" : "Hide Preview")
            : station != null && station.isPreviewing ? "Hide Preview" : "Preview"));
        this.buildButton.active = allowed && (building || hasBlueprint);
        this.buildButton.setMessage(Component.literal(building ? "Stop Build" : paused ? "Resume Build" : "Build with Drones"));
        this.obstacleButton.active = allowed && !building && !paused;
        this.fluidsButton.active = this.obstacleButton.active;
        this.mobsButton.active = this.obstacleButton.active;
        this.edgesButton.active = this.obstacleButton.active && obstacleChoice == ObstacleMode.CLEAR;
        if (this.chooseButton != null) this.chooseButton.active = allowed && !building && !paused;
        if (this.accessButton != null && station != null) this.accessButton.setMessage(accessLabel(station));
        int cards = station == null ? 1 : station.cardSpeed();
        ServerLoad load = station == null ? ServerLoad.LOW : station.getServerLoad();
        this.speedButton.active = allowed && cards > 1;
        String label = cards > 1 ? "x" + cards + " " + load.label() : "No cards";
        if (!this.speedButton.getMessage().getString().equals(label)) {
            this.speedButton.setMessage(Component.literal(label));
            this.speedButton.setTooltip(Tooltip.create(Component.literal(cards > 1
                ? cards + "x the drones, using up to " + String.format(Locale.ROOT, "%.0f", load.millis())
                    + " ms of each server tick (" + load.label() + " load). Click to change, also while building."
                : "Put an AE2 (or addon) acceleration card in the slots on the right to build faster.")));
        }
    }

    private static Component accessLabel(DroneStationBlockEntity station) {
        return Component.literal("Access: " + station.getAccessMode().displayName());
    }

    @Override
    public void tick() {
        super.tick();
        updateButtons(); // reflect changes made by other players / the server
        if (this.tab == Tab.MATERIALS) {
            refreshMaterials();
            if (--this.ticksUntilRefresh <= 0) requestMaterials();
        }
    }

    private void sendLocalMessage(String text) {
        if (this.minecraft != null && this.minecraft.player != null) {
            this.minecraft.player.sendSystemMessage(Component.literal(text));
        }
    }

    // ------------------------------------------------------------------ drawing

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float a) {
        super.render(graphics, mouseX, mouseY, a);
        int left = left();
        graphics.drawCenteredString(this.font, this.title, this.width / 2, 4, COLOR_TEXT);

        DroneStationBlockEntity station = getStation();
        if (station != null) {
            String owner = station.getStationOwnerName().isEmpty() ? "nobody" : station.getStationOwnerName();
            String line = "Owner: " + owner + (this.accessButton == null ? "  (" + station.getAccessMode().displayName() + ")" : "");
            graphics.drawString(this.font, line, left, 20, canUse() ? COLOR_DIM : StationStatusText.RED);
        }

        int listCenterY = LIST_TOP + listHeight() / 2;
        if (this.tab == Tab.SCHEMATICS) {
            renderCurrentSchematic(graphics, station, left);
        } else if (this.tab == Tab.MATERIALS && (this.materialList == null || this.materialList.children().isEmpty())) {
            String message;
            if (station != null && station.isBlueprintLoading()) message = "Reading schematic...";
            else if (station == null || station.getBlueprint() == null) message = "Select a schematic first";
            else if (this.shownMaterials == null) message = "Loading...";
            else message = this.allHidden ? "Nothing matches" : "Nothing to place";
            graphics.drawCenteredString(this.font, message, this.width / 2, listCenterY - 4, COLOR_DIM);
        }

        if (station != null) renderCards(graphics, station, mouseX, mouseY);

        Component status = statusLine(station);
        BlueprintParser.Blueprint parsed = station == null ? null : station.getBlueprint();
        if (parsed != null && parsed.unknownCount() > 0 && !station.isBuilding && !station.isPaused()) {
            status = status.copy().append(Component.literal(String.format(Locale.ROOT, " - %,d missing blocks", parsed.unknownCount()))
                .withColor(StationStatusText.ORANGE));
        }
        int statusColor = station == null ? COLOR_DIM : statusColor(station);
        graphics.drawCenteredString(this.font, status, this.width / 2, LIST_TOP + listHeight() + 6, statusColor);
    }

    /** The Schematics tab: a card for the loaded schematic above the Choose button. */
    private void renderCurrentSchematic(GuiGraphics g, @Nullable DroneStationBlockEntity station, int left) {
        int top = LIST_TOP, height = listHeight() - BUTTON_HEIGHT - 4;
        MenuSkin.inset(g, left, top, PANEL_WIDTH, height);

        int side = Math.max(32, Math.min(height - 8, 160));
        int px = left + 4, py = top + 4;
        g.fill(px, py, px + side, py + side, 0xFF101010);

        Path file = currentFile();
        SchematicThumbs.Thumb thumb = file == null || this.currentThumb == null ? null : this.currentThumb.get(file);
        if (thumb != null && thumb.state == SchematicThumbs.State.READY) {
            double scale = Math.min(side / (double) thumb.width, side / (double) thumb.height);
            int dw = Math.max(1, (int) Math.round(thumb.width * scale)), dh = Math.max(1, (int) Math.round(thumb.height * scale));
            g.blit(thumb.id, px + (side - dw) / 2, py + (side - dh) / 2, dw, dh, 0f, 0f, thumb.width, thumb.height, thumb.width, thumb.height);
        } else {
            float scale = side / 32f;
            g.pose().pushPose();
            g.pose().translate(px + side / 2f - 8 * scale, py + side / 2f - 8 * scale, 0);
            g.pose().scale(scale, scale, 1);
            g.renderItem(new ItemStack(Items.STRUCTURE_BLOCK), 0, 0);
            g.pose().popPose();
        }

        int tx = px + side + 8, tw = left + PANEL_WIDTH - 6 - tx, ty = top + 8;
        String name = station == null ? "" : station.getBlueprintName();
        if (name.isEmpty()) {
            g.drawString(this.font, "No schematic loaded", tx, ty, COLOR_TEXT);
            for (var line : this.font.split(Component.literal("Choose one to preview it as a hologram and build it with drones."), tw)) {
                ty += 12;
                g.drawString(this.font, line, tx, ty, COLOR_DIM);
            }
            return;
        }
        for (var line : this.font.split(Component.literal(stripExtension(name)), tw)) {
            g.drawString(this.font, line, tx, ty, COLOR_LOADED);
            ty += 10;
        }
        ty += 4;
        BlueprintParser.Blueprint blueprint = station.getBlueprint();
        if (blueprint == null) {
            g.drawString(this.font, station.isBlueprintLoading() ? "Reading..." : "Not loaded", tx, ty, COLOR_DIM);
            return;
        }
        g.drawString(this.font, trimToWidth(this.font, blueprint.format().displayName(), tw), tx, ty, COLOR_DIM);
        ty += 12;
        g.drawString(this.font, blueprint.sizeX() + " x " + blueprint.sizeY() + " x " + blueprint.sizeZ(), tx, ty, COLOR_TEXT);
        ty += 12;
        g.drawString(this.font, String.format(Locale.ROOT, "%,d blocks", blueprint.blockCount()), tx, ty, COLOR_TEXT);
        if (blueprint.unknownCount() > 0) {
            ty += 12;
            for (var line : this.font.split(Component.literal(String.format(Locale.ROOT,
                    "%,d missing blocks. Replace them in Materials.", blueprint.unknownCount())), tw)) {
                g.drawString(this.font, line, tx, ty, StationStatusText.ORANGE);
                ty += 10;
            }
        }
    }

    @Override
    public void removed() {
        if (this.currentThumb != null) {
            this.currentThumb.close();
            this.currentThumb = null;
        }
        super.removed();
    }

    private Component statusLine(@Nullable DroneStationBlockEntity station) {
        if (station == null) return Component.empty();
        if (station.isPaused()) {
            int total = Math.max(1, station.getBuildTotal());
            return Component.literal("Paused at " + (100L * Math.min(station.getBuildLaunched(), total) / total) + "% - " + station.getPauseReason())
                .withColor(StationStatusText.ORANGE);
        }
        StationStatus status = station.getStatus();
        if (status != StationStatus.OK) {
            Component detail = StationStatusText.detail(status, station.getStatusKey(), station.getStatusAmount());
            Component head = Component.literal(StationStatusText.headline(status));
            return detail == null ? head : head.copy().append(Component.literal(" - ")).append(detail);
        }
        if (station.isBuilding && station.getBuildPhase() == DroneStationBlockEntity.BuildPhase.SURVEY) {
            return Component.literal("Surveying the build area... " + station.getSurveyPercent() + "%").withColor(StationStatusText.CYAN);
        }
        if (station.isBuilding) {
            int total = Math.max(1, station.getBuildTotal());
            long eta = station.getClientEtaTicks();
            String percent = (100L * Math.min(station.getBuildLaunched(), total) / total) + "%"
                + (eta < 0 ? "" : "  (~" + StationStatusText.duration(eta) + " left)");
            if (station.isCreativeBuild()) return Component.literal("OP override build... " + percent).withColor(COLOR_OVERRIDE);
            return Component.literal("Building... " + percent);
        }
        String name = station.getBlueprintName();
        if (!name.isEmpty() && station.isBlueprintLoading()) return Component.literal("Reading " + stripExtension(name) + "...");
        if (name.isEmpty() || station.getBlueprint() == null) return Component.literal("Select a schematic");
        return Component.literal("Loaded: " + stripExtension(name));
    }

    private static int statusColor(DroneStationBlockEntity station) {
        StationStatus status = station.getStatus();
        if (status != StationStatus.OK) return StationStatusText.color(status);
        return COLOR_DIM;
    }

    private String loadedName() {
        DroneStationBlockEntity station = getStation();
        return station == null ? "" : station.getBlueprintName();
    }

    private static String stripExtension(String name) {
        return SchematicFormat.stripExtension(name);
    }


    private static String trimToWidth(Font font, String text, int maxWidth) {
        if (font.width(text) <= maxWidth) return text;
        return font.plainSubstrByWidth(text, Math.max(0, maxWidth - font.width("..."))) + "...";
    }

    @Nullable
    private DroneStationBlockEntity getStation() {
        if (this.minecraft != null && this.minecraft.level != null
                && this.minecraft.level.getBlockEntity(this.stationPos) instanceof DroneStationBlockEntity station) {
            return station;
        }
        return null;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ------------------------------------------------------------------ build button

    /**
     * Build / Stop / Resume. While {@link #overrideArmed} it is the OP override instead: big red, drawn by hand so it
     * can't be mistaken for the normal build.
     */
    private class BuildButton extends Button {
        private static final Component OVERRIDE = Component.literal("OP OVERRIDE").withStyle(net.minecraft.ChatFormatting.BOLD);

        BuildButton(int x, int y, int width) {
            super(x, y, width, BUTTON_HEIGHT, Component.literal("Build with Drones"), b -> {
                if (overrideArmed()) buildOverride();
                else buildOrStop();
            }, DEFAULT_NARRATION);
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float a) {
            boolean armed = overrideArmed();
            if (tooltipArmed == null || tooltipArmed != armed) {
                tooltipArmed = armed;
                this.setTooltip(armed ? Tooltip.create(Component.literal(
                        "Creative / operators only. Builds the whole schematic from nothing: no ME network, power or items needed. "
                        + "Cleared blocks are deleted without drops. Claims and the \"Blocks in the way\" setting still apply."))
                    : clientMayOverride() ? Tooltip.create(Component.literal("Ctrl + Shift: OP override.")) : null);
            }
            if (!armed) {
                super.renderWidget(graphics, mouseX, mouseY, a);
                return;
            }
            boolean hot = this.isHoveredOrFocused();
            graphics.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), hot ? 0xFFE02020 : 0xFFB01010);
            graphics.renderOutline(getX(), getY(), getWidth(), getHeight(), hot ? 0xFFFFD0D0 : 0xFF600000);
            Font font = DroneStationScreen.this.font;
            graphics.drawCenteredString(font, OVERRIDE, getX() + getWidth() / 2, getY() + (getHeight() - font.lineHeight) / 2 + 1,
                0xFFFFFFFF);
        }
    }

    // ------------------------------------------------------------------ materials list

    private class MaterialList extends ObjectSelectionList<Row> {
        MaterialList(Minecraft minecraft, int width, int height, int y) {
            super(minecraft, width, height, y, ENTRY_HEIGHT);
        }

        @Override
        public void replaceEntries(java.util.Collection<Row> entries) {
            double scroll = this.getScrollAmount();
            super.replaceEntries(entries);
            this.setScrollAmount(scroll); // keep the scroll position across refreshes
        }

        @Override
        public int getRowWidth() {
            return this.width - 16;
        }

        /** Inside the list: vanilla puts it past the rows, outside the area that takes clicks. */
        @Override
        protected int getScrollbarPosition() {
            return this.getRight() - 6;
        }

        /** A click on the track outside the handle jumps there, and the handle can then be dragged. */
        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (button == 0 && this.scrollbarVisible() && this.isMouseOver(mouseX, mouseY) && mouseX >= this.getScrollbarPosition()) {
                int handle = Mth.clamp((int) ((float) (this.height * this.height) / this.getMaxPosition()), 32, this.height - 8);
                int handleY = this.getY() + (int) this.getScrollAmount() * (this.height - handle) / this.getMaxScroll();
                if (mouseY < handleY || mouseY >= handleY + handle) {
                    this.setScrollAmount((mouseY - this.getY() - handle / 2.0) * this.getMaxScroll() / (this.height - handle));
                }
            }
            return super.mouseClicked(mouseX, mouseY, button);
        }

        @Override
        public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
            if (!Screen.hasAltDown()) return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
            this.setScrollAmount(this.getScrollAmount() - scrollY * (this.height - ENTRY_HEIGHT)); // about a page
            return true;
        }
    }

    private abstract static class Row extends ObjectSelectionList.Entry<Row> {}

    /** A block the schematic wants and this game doesn't have: what is built instead, if anything. */
    private class MissingEntry extends Row {
        private final String id;
        private final int count;

        MissingEntry(String id, int count) {
            this.id = id;
            this.count = count;
        }

        private boolean canReplace() {
            DroneStationBlockEntity station = getStation();
            return station != null && !station.isBuilding && !station.isPaused() && canUse();
        }

        @Nullable
        private Block replacement() {
            DroneStationBlockEntity station = getStation();
            String chosen = station == null ? null : station.getReplacements().get(this.id);
            ResourceLocation key = chosen == null ? null : ResourceLocation.tryParse(chosen);
            return key == null ? null : BuiltInRegistries.BLOCK.getOptional(key).orElse(null);
        }

        @Override
        public void render(GuiGraphics graphics, int index, int top, int left, int width, int height, int mouseX, int mouseY, boolean hovered, float a) {
            Font font = DroneStationScreen.this.font;
            int contentRight = left + width, middle = top + height / 2;
            int textY = middle - font.lineHeight / 2;
            Block block = replacement();
            graphics.renderItem(new ItemStack(block == null || block.asItem() == Items.AIR ? Items.BARRIER : block.asItem()), left, middle - 8);

            String amount = "x" + String.format(Locale.ROOT, "%,d", this.count);
            graphics.drawString(font, amount, contentRight - font.width(amount) - 2, textY, COLOR_TEXT);
            int columnRight = contentRight - font.width(amount) - 12;

            String state = block != null ? "-> " + block.getName().getString() : canReplace() ? "Replace..." : "left out";
            state = trimToWidth(font, state, width / 2 - 20);
            int stateX = columnRight - font.width(state);
            graphics.drawString(font, state, stateX, textY, block != null ? StationStatusText.GREEN
                : hovered && canReplace() ? COLOR_TEXT : StationStatusText.ORANGE);
            graphics.drawString(font, trimToWidth(font, MissingBlocks.name(this.id), stateX - left - 26), left + 20, textY,
                block != null ? 0xFFE0E0E0 : StationStatusText.ORANGE);

            if (hovered) {
                String text = this.id + " isn't in this game."
                    + (block == null ? "" : " The drones build " + block.getName().getString() + " instead.")
                    + (canReplace() ? " Click to choose a block (\"None\" leaves it out)." : "");
                DroneStationScreen.this.setTooltipForNextRenderPass(font.split(Component.literal(text), 220));
            }
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (button != 0 || !canReplace()) return false;
            if (DroneStationScreen.this.minecraft != null) {
                DroneStationScreen.this.minecraft.getSoundManager().play(
                    net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
            }
            chooseReplacement(this.id);
            return true;
        }

        @Override
        public Component getNarration() {
            return Component.literal(MissingBlocks.name(this.id));
        }
    }

    /**
     * One material: icon, name, how many are placed out of the total (or needed, before building),
     * and where it'll come from: in the network (green), being crafted (cyan), craftable (yellow) or missing (red).
     */
    private class MaterialEntry extends Row {
        private static final String SKIP_LABEL = "Skip";

        private final MaterialsPacket.Entry data;
        private final ItemStack icon;
        private final String name;
        // Skip button bounds from the last frame (screen coordinates), for click handling.
        private boolean skipButtonVisible = false;
        private int skipX1, skipY1, skipX2, skipY2;

        MaterialEntry(MaterialsPacket.Entry data) {
            this.data = data;
            this.icon = data.key().wrapForDisplayOrFilter();
            this.name = data.key().getDisplayName().getString();
        }

        @Override
        public void render(GuiGraphics graphics, int index, int top, int left, int width, int height, int mouseX, int mouseY, boolean hovered, float a) {
            Font font = DroneStationScreen.this.font;
            int contentX = left, contentRight = left + width, contentYMiddle = top + height / 2;
            DroneStationBlockEntity station = getStation();
            // While surveying, the list is the schematic's full bill: no progress or Skip buttons yet.
            boolean building = station != null && station.isBuilding && station.getBuildPhase() != DroneStationBlockEntity.BuildPhase.SURVEY;
            AEKey key = this.data.key();

            int x = contentX;
            int textY = contentYMiddle - font.lineHeight / 2;
            graphics.renderItem(this.icon, x, contentYMiddle - 8);

            // Right column: progress. Then the Skip button (when it applies), then availability.
            boolean done = this.data.remaining() <= 0;
            String progress = building
                ? key.formatAmount(this.data.placed(), AmountFormat.SLOT) + "/" + key.formatAmount(this.data.total(), AmountFormat.SLOT)
                : "x" + key.formatAmount(this.data.total(), AmountFormat.SLOT);
            int progressWidth = font.width(progress);
            boolean anySkipped = this.data.skipped() > 0;
            int progressColor = done ? (anySkipped ? COLOR_DIM : StationStatusText.GREEN) : COLOR_TEXT;
            graphics.drawString(font, progress, contentRight - progressWidth - 2, textY, progressColor);

            int columnRight = contentRight - progressWidth - 12;
            boolean creative = building && station.isCreativeBuild();
            this.skipButtonVisible = building && !creative && canUse() && !done && !this.data.skipping()
                && this.data.stored() < this.data.remaining();
            if (this.skipButtonVisible) {
                int w = font.width(SKIP_LABEL) + 8;
                this.skipX1 = columnRight - w;
                this.skipY1 = contentYMiddle - 7;
                this.skipX2 = columnRight;
                this.skipY2 = contentYMiddle + 7;
                boolean over = mouseX >= this.skipX1 && mouseX < this.skipX2 && mouseY >= this.skipY1 && mouseY < this.skipY2;
                graphics.fill(this.skipX1, this.skipY1, this.skipX2, this.skipY2, over ? 0xC0603030 : 0xC0301818);
                graphics.renderOutline(this.skipX1, this.skipY1, w, this.skipY2 - this.skipY1, over ? StationStatusText.RED : 0xFF905050);
                graphics.drawString(font, SKIP_LABEL, this.skipX1 + 4, textY, over ? COLOR_TEXT : 0xFFE0C0C0);
                if (over) {
                    DroneStationScreen.this.setTooltipForNextRenderPass(font.split(Component.literal(
                        "Build without waiting for this. What the network has is still used; blocks that need more are left out."), Integer.MAX_VALUE)); // one line, as in the original
                }
                columnRight = this.skipX1 - 6;
            }

            String availability;
            int availabilityColor;
            if (done && anySkipped) {
                availability = "skipped " + key.formatAmount(this.data.skipped(), AmountFormat.SLOT);
                availabilityColor = COLOR_DIM;
            } else if (done) {
                availability = "done";
                availabilityColor = StationStatusText.GREEN;
            } else if (creative) {
                availability = "OP override";
                availabilityColor = COLOR_OVERRIDE;
            } else if (this.data.skipping() && this.data.stored() < this.data.remaining()) {
                availability = "skipping";
                availabilityColor = COLOR_DIM;
            } else if (this.data.stored() >= this.data.remaining()) {
                availability = "ME " + key.formatAmount(this.data.stored(), AmountFormat.SLOT);
                availabilityColor = StationStatusText.GREEN;
            } else if (this.data.crafting()) {
                availability = "crafting";
                availabilityColor = StationStatusText.CYAN;
            } else if (this.data.craftable()) {
                availability = "craftable";
                availabilityColor = StationStatusText.YELLOW;
            } else {
                availability = "missing " + key.formatAmount(this.data.remaining() - this.data.stored(), AmountFormat.SLOT);
                availabilityColor = StationStatusText.RED;
            }
            int availabilityWidth = font.width(availability);
            int availabilityX = columnRight - availabilityWidth;
            graphics.drawString(font, availability, availabilityX, textY, availabilityColor);

            int nameX = x + 20;
            graphics.drawString(font, trimToWidth(font, this.name, availabilityX - nameX - 6), nameX, textY, hovered ? COLOR_TEXT : 0xFFE0E0E0);
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (this.skipButtonVisible && button == 0
                    && mouseX >= this.skipX1 && mouseX < this.skipX2 && mouseY >= this.skipY1 && mouseY < this.skipY2) {
                PacketDistributor.sendToServer(new SkipMaterialPacket(DroneStationScreen.this.stationPos, this.data.key()));
                this.skipButtonVisible = false; // no double sends while the server's answer is on its way
                if (DroneStationScreen.this.minecraft != null) {
                    DroneStationScreen.this.minecraft.getSoundManager().play(
                        net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
                }
                return true;
            }
            return super.mouseClicked(mouseX, mouseY, button);
        }

        @Override
        public Component getNarration() {
            return Component.literal(this.name);
        }
    }

    // ---- for the in-game selftest ---------------------------------------------------------------------

    /** Whether the loaded schematic's picture shows on the Schematics tab. */
    public boolean currentPictureReady() {
        Path file = currentFile();
        return file != null && this.currentThumb != null && this.currentThumb.get(file).state == SchematicThumbs.State.READY;
    }

    /** How far the materials list is scrolled, out of {@link #materialMaxScroll()}. */
    public double materialScroll() {
        return this.materialList == null ? 0 : this.materialList.getScrollAmount();
    }

    public int materialMaxScroll() {
        return this.materialList == null ? 0 : this.materialList.getMaxScroll();
    }

    /** The names in the materials list, top to bottom. */
    public List<String> shownRows() {
        return this.materialList == null ? List.of()
                : this.materialList.children().stream().map(row -> row.getNarration().getString()).toList();
    }

    /** Presses "Choose schematic..." if it is there and enabled; false otherwise. */
    public boolean pressChoose() {
        if (this.chooseButton == null || !this.chooseButton.active) return false;
        this.chooseButton.onPress();
        return true;
    }
}
