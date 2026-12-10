package io.github.watdafawx.shapewright.drones.client.gui;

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
import io.github.watdafawx.shapewright.drones.network.SetPreviewPacket;
import io.github.watdafawx.shapewright.drones.network.SkipMaterialPacket;
import io.github.watdafawx.shapewright.drones.network.StartBuildPacket;
import io.github.watdafawx.shapewright.drones.network.StationActionPacket;
import io.github.watdafawx.shapewright.drones.security.DroneSecurity;
import io.github.watdafawx.shapewright.drones.security.StationAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import io.github.watdafawx.shapewright.drones.construction.ObstacleMode;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The Drone Station screen (client only). Two tabs: <i>Schematics</i> lists the schematic files (.litematic, .schem, .schematic, .nbt) in the game's
 * {@code schematics} folder (clicking one uploads it to the station in pieces), <i>Materials</i> shows the build's bill
 * from {@link MaterialsPacket}, asked for again once a second, with a Skip button per material while building.
 * Footer: the "Blocks in the way" mode, Preview, Build / Stop / Resume, and for creative or operator players the
 * OP override button.
 *
 * <p>Everything here is only a request. The server checks permissions and the server config (allowClearMode,
 * allowOpOverride, file size limits) again before it acts; the screen reads the same synced config only to hide
 * options the server would refuse.
 */
public class DroneStationScreen extends Screen {

    private static final int PANEL_WIDTH = 280;
    private static final int ENTRY_HEIGHT = 20;
    private static final int LIST_TOP = 56;
    private static final int FOOTER_HEIGHT = 104;
    private static final int BUTTON_HEIGHT = 20;
    private static final int MATERIALS_REFRESH_TICKS = 20;
    private static final int OVERRIDE_ROW_HEIGHT = 24;
    private static final int COLOR_OVERRIDE = 0xFFFF55FF; // light purple, like creative-only things in vanilla

    private static final int COLOR_TEXT = 0xFFFFFFFF;
    private static final int COLOR_DIM = 0xFFA0A0A0;
    private static final int COLOR_LOADED = StationStatusText.CYAN; // same cyan as the preview wireframe

    private enum Tab { SCHEMATICS, MATERIALS }

    /** Remembered between openings for convenience. */
    private static ObstacleMode obstacleChoice = ObstacleMode.BUILD_AROUND;
    private static Tab lastTab = Tab.SCHEMATICS;

    private final BlockPos stationPos;
    private final List<File> schematicFiles = new ArrayList<>();
    private Tab tab = lastTab;

    @Nullable private SchematicList schematicList;
    @Nullable private MaterialList materialList;
    @Nullable private List<MaterialsPacket.Entry> shownMaterials;
    private int ticksUntilRefresh = 0;

    private Button obstacleButton;
    private Button previewButton;
    private Button buildButton;
    @Nullable private Button accessButton;
    @Nullable private Button overrideButton;
    /** Creative/op player: the footer has an extra row for the OP override button. */
    private boolean showOverride = false;

    public DroneStationScreen(BlockPos stationPos) {
        super(Component.literal("Drone Station"));
        this.stationPos = stationPos;
    }

    private int left() {
        return (this.width - PANEL_WIDTH) / 2;
    }

    private int listHeight() {
        int footer = FOOTER_HEIGHT + (this.showOverride ? OVERRIDE_ROW_HEIGHT : 0);
        return Math.max(ENTRY_HEIGHT * 2, this.height - LIST_TOP - footer);
    }

    /**
     * Client-side only decides whether the OP override button is shown: creative mode, or the server gave us
     * gamemaster (op) permission. The server checks again before honouring it.
     */
    private boolean clientMayOverride() {
        LocalPlayer player = this.minecraft == null ? null : this.minecraft.player;
        return StationConfig.allowOpOverride() && player != null && (player.isCreative() || player.hasPermissions(2));
    }

    @Override
    protected void init() {
        super.init();
        this.showOverride = clientMayOverride();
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
        this.schematicList = null;
        this.materialList = null;
        if (this.tab == Tab.SCHEMATICS) {
            loadSchematicFiles();
            this.schematicList = new SchematicList(this.minecraft, PANEL_WIDTH, listHeight(), LIST_TOP);
            this.schematicList.setX(left);
            String loadedName = loadedName();
            for (File file : this.schematicFiles) {
                SchematicEntry entry = new SchematicEntry(file);
                this.schematicList.addSchematic(entry);
                if (file.getName().equals(loadedName)) this.schematicList.setSelected(entry);
            }
            this.addRenderableWidget(this.schematicList);
        } else {
            this.materialList = new MaterialList(this.minecraft, PANEL_WIDTH, listHeight(), LIST_TOP);
            this.materialList.setX(left);
            this.shownMaterials = null;
            refreshMaterials();
            this.addRenderableWidget(this.materialList);
            requestMaterials();
        }

        // Footer.
        int y = LIST_TOP + listHeight() + 18; // room for the status line
        this.obstacleButton = this.addRenderableWidget(Button.builder(obstacleLabel(obstacleChoice), b -> {
                obstacleChoice = nextAllowed(obstacleChoice);
                b.setMessage(obstacleLabel(obstacleChoice));
                b.setTooltip(obstacleTooltip(obstacleChoice));
            })
            .pos(left, y).size(PANEL_WIDTH, BUTTON_HEIGHT).tooltip(obstacleTooltip(obstacleChoice)).build());

        y += 24;
        int buttonWidth = PANEL_WIDTH / 2 - 3;
        this.previewButton = this.addRenderableWidget(Button.builder(Component.literal("Preview"), b -> togglePreview())
            .pos(left, y).size(buttonWidth, BUTTON_HEIGHT).build());
        this.buildButton = this.addRenderableWidget(Button.builder(Component.literal("Build with Drones"), b -> buildOrStop())
            .pos(left + PANEL_WIDTH - buttonWidth, y).size(buttonWidth, BUTTON_HEIGHT).build());

        this.overrideButton = null;
        if (this.showOverride) {
            y += 24;
            this.overrideButton = this.addRenderableWidget(new OverrideButton(left, y, PANEL_WIDTH, BUTTON_HEIGHT, b -> buildOverride()));
        }

        y += 24;
        this.addRenderableWidget(Button.builder(Component.literal("Close"), b -> this.onClose())
            .pos(left, y).size(PANEL_WIDTH, BUTTON_HEIGHT).build());

        updateButtons();
    }

    private void switchTab(Tab newTab) {
        this.tab = newTab;
        lastTab = newTab;
        this.rebuildWidgets();
    }

    private void loadSchematicFiles() {
        this.schematicFiles.clear();
        File dir = schematicsDir();
        if (!dir.isDirectory()) {
            dir.mkdirs();
            return;
        }
        File[] files = dir.listFiles((d, name) -> SchematicFormat.hasSchematicExtension(name) && new File(d, name).isFile());
        if (files != null) {
            this.schematicFiles.addAll(List.of(files));
            this.schematicFiles.sort(Comparator.comparing(f -> f.getName().toLowerCase()));
        }
    }

    private static File schematicsDir() {
        return new File(Minecraft.getInstance().gameDirectory, "schematics");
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

    private static Tooltip obstacleTooltip(ObstacleMode mode) {
        return Tooltip.create(Component.literal(mode.description() + "\nClick to change."));
    }

    /** Preview button: show/hide the hologram, or cancel a paused build. */
    private void togglePreview() {
        DroneStationBlockEntity station = getStation();
        if (station == null) return;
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
        PacketDistributor.sendToServer(new StartBuildPacket(this.stationPos, obstacleChoice, false));
        this.onClose();
    }

    /** OP override: build the whole thing with materials made from nothing (server re-checks creative/op). */
    private void buildOverride() {
        DroneStationBlockEntity station = getStation();
        if (station == null || station.isBuilding || station.isPaused() || station.getBlueprint() == null) return;
        PacketDistributor.sendToServer(new StartBuildPacket(this.stationPos, obstacleChoice, true));
        this.onClose();
    }

    private void requestMaterials() {
        PacketDistributor.sendToServer(new StationActionPacket(this.stationPos, StationActionPacket.Action.REQUEST_MATERIALS));
        this.ticksUntilRefresh = MATERIALS_REFRESH_TICKS;
    }

    private void refreshMaterials() {
        if (this.materialList == null) return;
        List<MaterialsPacket.Entry> latest = MaterialsPacket.CLIENT_CACHE.get(this.stationPos);
        if (latest == null || latest == this.shownMaterials) return; // null = no reply yet
        this.shownMaterials = latest;
        List<MaterialEntry> rows = new ArrayList<>(latest.size());
        for (MaterialsPacket.Entry entry : latest) rows.add(new MaterialEntry(entry));
        this.materialList.replaceEntries(rows);
    }

    private void updateButtons() {
        DroneStationBlockEntity station = getStation();
        boolean allowed = canUse();
        boolean hasBlueprint = station != null && station.getBlueprint() != null;
        boolean building = station != null && station.isBuilding;
        boolean paused = station != null && station.isPaused();

        this.previewButton.active = allowed && (paused || (hasBlueprint && !building));
        this.previewButton.setMessage(Component.literal(paused ? "Cancel Build"
            : station != null && station.isPreviewing ? "Hide Preview" : "Preview"));
        this.buildButton.active = allowed && (building || hasBlueprint);
        this.buildButton.setMessage(Component.literal(building ? "Stop Build" : paused ? "Resume Build" : "Build with Drones"));
        this.obstacleButton.active = allowed && !building && !paused;
        if (this.overrideButton != null) this.overrideButton.active = allowed && hasBlueprint && !building && !paused;
        if (this.accessButton != null && station != null) this.accessButton.setMessage(accessLabel(station));
    }

    private static Component accessLabel(DroneStationBlockEntity station) {
        return Component.literal("Access: " + station.getAccessMode().displayName());
    }

    @Override
    public void tick() {
        super.tick();
        if (clientMayOverride() != this.showOverride) { // switched game mode / got opped while the screen is open
            this.rebuildWidgets();
            return;
        }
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
        if (this.tab == Tab.SCHEMATICS && this.schematicFiles.isEmpty()) {
            graphics.drawCenteredString(this.font, "No schematics found", this.width / 2, listCenterY - 10, COLOR_TEXT);
            graphics.drawCenteredString(this.font, "Put .litematic / .schem / .nbt files in .minecraft/schematics", this.width / 2, listCenterY + 2, COLOR_DIM);
        } else if (this.tab == Tab.MATERIALS && (this.shownMaterials == null || this.shownMaterials.isEmpty())) {
            String message;
            if (station != null && station.isBlueprintLoading()) message = "Reading schematic...";
            else if (station == null || station.getBlueprint() == null) message = "Select a schematic first";
            else if (this.shownMaterials == null) message = "Loading...";
            else message = "Nothing to place";
            graphics.drawCenteredString(this.font, message, this.width / 2, listCenterY - 4, COLOR_DIM);
        }

        Component status = statusLine(station);
        int statusColor = station == null ? COLOR_DIM : statusColor(station);
        graphics.drawCenteredString(this.font, status, this.width / 2, LIST_TOP + listHeight() + 6, statusColor);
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

    // ------------------------------------------------------------------ OP override button

    /** Big red button, drawn by hand so it can't be mistaken for the normal build button. */
    private static class OverrideButton extends Button {
        private static final Component LABEL = Component.literal("OP OVERRIDE, BUILD ANYWAY").withStyle(net.minecraft.ChatFormatting.BOLD);

        OverrideButton(int x, int y, int width, int height, Button.OnPress onPress) {
            super(x, y, width, height, LABEL, onPress, DEFAULT_NARRATION);
            this.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
                "Creative / operators only. Builds the whole schematic from nothing: no ME network, power or items needed. "
                + "Cleared blocks are deleted without drops. Claims and the \"Blocks in the way\" setting still apply.")));
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float a) {
            int x0 = this.getX(), y0 = this.getY(), x1 = x0 + this.getWidth(), y1 = y0 + this.getHeight();
            int fill, border, text;
            if (!this.active) {
                fill = 0xFF3A2020; border = 0xFF5A3030; text = 0xFF8A6A6A;
            } else if (this.isHoveredOrFocused()) {
                fill = 0xFFE02020; border = 0xFFFFD0D0; text = 0xFFFFFFFF;
            } else {
                fill = 0xFFB01010; border = 0xFF600000; text = 0xFFFFFFFF;
            }
            graphics.fill(x0, y0, x1, y1, fill);
            graphics.renderOutline(x0, y0, this.getWidth(), this.getHeight(), border);
            Font font = Minecraft.getInstance().font;
            graphics.drawCenteredString(font, this.getMessage(), x0 + this.getWidth() / 2, y0 + (this.getHeight() - font.lineHeight) / 2 + 1, text);
        }
    }

    // ------------------------------------------------------------------ schematic list

    private class SchematicList extends ObjectSelectionList<SchematicEntry> {
        SchematicList(Minecraft minecraft, int width, int height, int y) {
            super(minecraft, width, height, y, ENTRY_HEIGHT);
        }

        void addSchematic(SchematicEntry entry) {
            this.addEntry(entry);
        }

        @Override
        public int getRowWidth() {
            return this.width - 16; // leave room for the scrollbar
        }
    }

    private class SchematicEntry extends ObjectSelectionList.Entry<SchematicEntry> {
        private final File file;
        private final String displayName;
        private final String size;
        /** Over the upload limit: shown in red with a warning, and can't be selected. */
        private final boolean tooLarge;

        SchematicEntry(File file) {
            this.file = file;
            this.displayName = stripExtension(file.getName());
            long bytes = file.length();
            int maxBytes = StationConfig.maxSchematicBytes();
            this.tooLarge = bytes > maxBytes;
            this.size = this.tooLarge
                ? DroneSecurity.formatSize(bytes) + " - over " + DroneSecurity.formatSize(maxBytes) + ", can't load"
                : DroneSecurity.formatSize(bytes);
        }

        @Override
        public void render(GuiGraphics graphics, int index, int top, int left, int width, int height, int mouseX, int mouseY, boolean hovered, float a) {
            Font font = DroneStationScreen.this.font;
            int contentX = left, contentRight = left + width, contentYMiddle = top + height / 2;
            boolean loaded = this.file.getName().equals(loadedName());

            int sizeWidth = font.width(this.size);
            int textY = contentYMiddle - font.lineHeight / 2;
            String name = trimToWidth(font, this.displayName, width - sizeWidth - 12);

            int nameColor = this.tooLarge ? COLOR_DIM : loaded ? COLOR_LOADED : (hovered ? COLOR_TEXT : 0xFFE0E0E0);
            graphics.drawString(font, name, contentX + 2, textY, nameColor);
            graphics.drawString(font, this.size, contentRight - sizeWidth - 2, textY, this.tooLarge ? StationStatusText.RED : COLOR_DIM);
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            loadSchematic(this.file);
            return true;
        }

        @Override
        public Component getNarration() {
            return Component.literal(this.displayName);
        }
    }

    // ------------------------------------------------------------------ materials list

    private class MaterialList extends ObjectSelectionList<MaterialEntry> {
        MaterialList(Minecraft minecraft, int width, int height, int y) {
            super(minecraft, width, height, y, ENTRY_HEIGHT);
        }

        @Override
        public void replaceEntries(java.util.Collection<MaterialEntry> entries) {
            double scroll = this.getScrollAmount();
            super.replaceEntries(entries);
            this.setScrollAmount(scroll); // keep the scroll position across refreshes
        }

        @Override
        public int getRowWidth() {
            return this.width - 16;
        }
    }

    /**
     * One material: icon, name, how many are placed out of the total (or needed, before building),
     * and where it'll come from: in the network (green), being crafted (cyan), craftable (yellow) or missing (red).
     */
    private class MaterialEntry extends ObjectSelectionList.Entry<MaterialEntry> {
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
}
