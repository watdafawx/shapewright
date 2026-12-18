package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.KitSprites;
import io.github.watdafawx.shapewright.client.kit.KitScaleBinding;
import io.github.watdafawx.shapewright.client.kit.KitScaled;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import io.wispforest.owo.ui.base.BaseComponent;
import io.wispforest.owo.ui.base.BaseOwoScreen;
import io.wispforest.owo.ui.component.ButtonComponent;
import io.wispforest.owo.ui.component.LabelComponent;
import io.wispforest.owo.ui.component.TextBoxComponent;
import io.wispforest.owo.ui.container.Containers;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.HorizontalAlignment;
import io.wispforest.owo.ui.core.Insets;
import io.wispforest.owo.ui.core.OwoUIAdapter;
import io.wispforest.owo.ui.core.OwoUIDrawContext;
import io.wispforest.owo.ui.core.Sizing;
import io.wispforest.owo.ui.core.VerticalAlignment;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.lwjgl.glfw.GLFW;
import io.github.watdafawx.shapewright.palette.BlockColorCache;
import io.github.watdafawx.shapewright.palette.BlockPool;
import io.github.watdafawx.shapewright.palette.SurfacePaletteGenerator;
import io.github.watdafawx.shapewright.shape.CeilingDesigner;
import io.github.watdafawx.shapewright.shape.FloorDesigner;
import io.github.watdafawx.shapewright.shape.FloorThemes;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.shape.SchematicWriter;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import io.github.watdafawx.shapewright.shape.WallDesigner;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.function.Consumer;
import java.util.function.Function;

import static io.github.watdafawx.shapewright.screen.Ui.w;

/**
 * Unified Surface Designer (Floor / Wall / Ceiling) on the Fox UI kit: a canvas hero on the left with the 5-slot palette
 * docked under it (swatches with lock badges, block source, random / match, themes), style preset tiles and size / composer
 * controls on the right. The canvas shows the blocks' own textures once cells are big enough, and zooms with the wheel.
 */
public class FloorDesignerScreen extends BaseOwoScreen<FlowLayout> implements KitScaled {

    public enum Tab {
        FLOOR("floor"),
        WALL("wall"),
        CEILING("ceiling");

        public final String key;
        Tab(String key) { this.key = key; }
        public String getNameKey() { return "shapewright.surface_designer.tab." + key; }
    }

    public enum Tool {
        BRUSH("brush"),
        FILL("fill"),
        ERASER("eraser"),
        PICK("pick");

        public final String key;
        Tool(String key) { this.key = key; }
        public String getNameKey() { return "shapewright.surface_designer.tool." + key; }
    }

    private static final int CONTROL_H = 16;
    /** Width of the dropdown buttons in the inspector. */
    private static final int CHOICE_W = 100;
    private static final int TILES_PER_ROW = 6;
    private static final float MIN_ZOOM = 1f, MAX_ZOOM = 4f;
    /** Smallest cell, in pixels, that shows the block's texture rather than its flat colour. */
    private static final int TEXTURE_CELL_PX = 6;
    /** Height of the status line under the canvas grid. */
    private static final int STATUS_H = 14;
    private static final int MAX_UNDO = 40;
    private static final KitScaleBinding SCALE = KitScaleBinding.forScreen("floor-designer", 560, 340);
    /** Colours inside the canvas and the tiles, which sit on fixed dark cutouts (the art itself, not chrome). */
    private static final int CANVAS_BG = 0xFF181C24, CANVAS_CHECK = 0xFF1D222C, CANVAS_RIM = 0xFFC0C0C0, CANVAS_HOVER = 0xCCFFFFFF;
    /** Text drawn on the canvas cutout. */
    private static final int CUTOUT_TEXT = 0xFFA8ADBB;
    private int sideW = 230;
    private int cardInnerW = 194;

    private static final String[] SLOT_KEYS = {"base", "primary", "secondary", "trim", "accent"};

    private final Screen parent;
    private final Consumer<String> onCreated;
    private final Random rng = new Random();

    private Tab tab;
    private boolean showAdvanced = false;

    // Floor state
    private FloorDesigner.Style floorStyle = FloorDesigner.Style.COMPOSED;
    private FloorDesigner.ComposerConfig floorComposer = FloorDesigner.ComposerConfig.defaults();
    private FloorDesigner.Outline floorOutline = FloorDesigner.Outline.QUATREFOIL;
    private int floorWidth = 33;
    private int floorDepth = 33;
    private boolean floorSquareLock = true;
    private int floorSymmetry = 8;
    private int floorComplexity = 3;
    private int floorSeed = 1;
    private boolean floorBorder = true;
    private boolean floorRelief = false;

    // Wall state
    private WallDesigner.Style wallStyle = WallDesigner.Style.MEDIEVAL_BAY;
    private int wallWidth = 13;
    private int wallHeight = 15;
    private int wallBays = 2;
    private int wallDepthLayers = 2;
    private boolean wallOpenWindow = true;
    private boolean wallDoorway = false;
    private boolean wallBattlements = false;
    private int wallSeed = 1;

    // Ceiling state
    private CeilingDesigner.Style ceilingStyle = CeilingDesigner.Style.COFFERED;
    private int ceilingWidth = 25;
    private int ceilingDepth = 25;
    private int ceilingComplexity = 3;
    private int ceilingDepthLayers = 2;
    private boolean ceilingBorder = true;
    private int ceilingSeed = 1;

    // Shared palette & canvas tools
    private int themeIndex = 0;
    /** True once the slots were randomized or hand-picked, so the theme dropdown reads "Custom" instead of a stale theme name. */
    private boolean customPalette = false;
    private BlockPool.Source paletteSource = BlockPool.Source.ALL_ARCHITECTURAL;
    private final String[] slotBlocks;
    private final boolean[] slotLocked = new boolean[5];
    private int activeBrush = FloorDesigner.PRIMARY;
    private Tool activeTool = Tool.BRUSH;
    private boolean paintMirror = true;
    private boolean showGrid = false;

    // Active grid + optional 3D relief map
    private int[][] grid;
    private int[][] relief;
    private final Map<Long, Integer> painted = new HashMap<>();
    private final Deque<Map<Long, Integer>> undoStack = new ArrayDeque<>();
    private final Deque<Map<Long, Integer>> redoStack = new ArrayDeque<>();
    private boolean strokeSnapshotTaken = false;
    /** Canvas zoom (1 fits the whole grid) and the pan, in pixels, that goes with it. Kept across rebuilds. */
    private float canvasZoom = MIN_ZOOM;
    private int panX, panY;
    private int gridW, gridH;
    private ButtonComponent undoBtn, redoBtn;

    private FlowLayout root;
    /** The display cog, built once per init: a rebuild of the layout reuses it (and so its popover). */
    private io.wispforest.owo.ui.core.Component cog;
    private KeepScroll inspectorScroll;
    private TextBoxComponent nameBox;
    private String nameDraft;
    private LabelComponent infoLabel;
    private String themeStatus = null;
    private boolean themeStatusWarn = false;

    // Survival stock: what the player has (block id to count; null with no player), read when the layout is built
    private Map<String, Integer> stockHave;
    private final io.wispforest.owo.ui.core.Component[] swatchParts = new io.wispforest.owo.ui.core.Component[5];
    private final Component[] swatchTips = new Component[5];
    private final StockBar[] stockBars = new StockBar[5];
    private LabelComponent stockLabel;
    private int stockShortCount;
    private ButtonComponent swapBtn;
    /** Set by {@link #forRoom} when the block colours were still being scanned: Match runs once they are in. */
    private boolean matchWhenReady = false;

    public FloorDesignerScreen(Screen parent, Consumer<String> onCreated) {
        this(parent, Tab.FLOOR, onCreated);
    }

    public FloorDesignerScreen(Screen parent, Tab initialTab, Consumer<String> onCreated) {
        super(Component.translatable("shapewright.screen.surface_designer"));
        this.parent = parent;
        this.tab = initialTab != null ? initialTab : Tab.FLOOR;
        this.onCreated = onCreated;
        FloorThemes.reload();
        this.slotBlocks = FloorThemes.get().getFirst().blocks().clone();
        this.nameDraft = defaultNameForTab();
        regenerate();
    }

    /**
     * A floor that matches a room: the Composed style at the room's {@code width x depth}, with the room's most common
     * wall block locked as the trim (and the next most common, if any, as the base) and the other slots matched to them.
     *
     * @param sampledWallBlocks the blocks sampled from the room's walls, one entry per block (repeats count)
     */
    public static FloorDesignerScreen forRoom(Screen parent, int width, int depth, List<Item> sampledWallBlocks, Consumer<String> onCreated) {
        FloorDesignerScreen s = new FloorDesignerScreen(parent, Tab.FLOOR, onCreated);
        s.floorStyle = FloorDesigner.Style.COMPOSED;
        s.floorWidth = Math.max(11, Math.min(81, width | 1));
        s.floorDepth = Math.max(11, Math.min(81, depth | 1));
        s.floorSquareLock = s.floorWidth == s.floorDepth;
        s.nameDraft = s.defaultNameForTab();

        List<Item> blocks = new java.util.ArrayList<>();
        if (sampledWallBlocks != null) {
            for (Item item : sampledWallBlocks) if (item instanceof BlockItem) blocks.add(item);
        }
        List<Item> anchors = SurfacePaletteGenerator.mostCommon(blocks, 2);
        if (!anchors.isEmpty()) {
            s.slotBlocks[FloorDesigner.TRIM] = BuiltInRegistries.ITEM.getKey(anchors.get(0)).toString();
            s.slotLocked[FloorDesigner.TRIM] = true;
            if (anchors.size() > 1) {
                s.slotBlocks[FloorDesigner.BASE] = BuiltInRegistries.ITEM.getKey(anchors.get(1)).toString();
                s.slotLocked[FloorDesigner.BASE] = true;
            }
            s.customPalette = true;
            BlockColorCache.ensureReady();
            if (BlockColorCache.isScanning()) s.matchWhenReady = true;
            else s.matchLockedPalette();
        }
        s.regenerate();
        return s;
    }

    @Override
    public void tick() {
        super.tick();
        if (matchWhenReady && !BlockColorCache.isScanning()) {
            matchWhenReady = false;
            matchLockedPalette();
        }
    }

    public void selectTab(Tab next) {
        if (next == null || next == tab) return;
        tab = next;
        nameDraft = defaultNameForTab();
        themeStatus = null;
        regenerate();
        rebuildScreen();
    }

    public Tab currentTab() {
        return tab;
    }

    public String[] currentSlotBlocks() {
        return slotBlocks.clone();
    }

    public void setSlotLocked(int slot, boolean locked) {
        if (slot >= 0 && slot < slotLocked.length) {
            slotLocked[slot] = locked;
            rebuildScreen();
        }
    }

    public void randomizePalette() {
        applyGenerated(slotLocked);
    }

    /** Test/showcase helper: applies a composed floor config + room dimensions and generates a fresh architectural palette. */
    public void devShowcase(FloorDesigner.ComposerConfig cfg, int width, int depth, long paletteSeed) {
        this.tab = Tab.FLOOR;
        this.floorStyle = FloorDesigner.Style.COMPOSED;
        this.floorComposer = cfg;
        this.floorWidth = width | 1;
        this.floorDepth = depth | 1;
        this.floorSquareLock = (this.floorWidth == this.floorDepth);
        String[] next = SurfacePaletteGenerator.generate(slotBlocks, null, BlockPool.Source.ALL_ARCHITECTURAL, null, new Random(paletteSeed));
        System.arraycopy(next, 0, slotBlocks, 0, slotBlocks.length);
        customPalette = true;
        regenerate();
        rebuildScreen();
    }

    public void matchLockedPalette() {
        boolean anyLocked = false;
        for (boolean l : slotLocked) if (l) { anyLocked = true; break; }
        applyGenerated(anyLocked ? slotLocked : new boolean[]{true, true, false, false, false});
    }

    /** Fills the unlocked slots from the chosen block source; says so when that source has nothing to offer. */
    private void applyGenerated(boolean[] locks) {
        String[] next = SurfacePaletteGenerator.generate(slotBlocks, locks, paletteSource, null, rng);
        boolean same = java.util.Arrays.equals(next, 0, slotBlocks.length, slotBlocks, 0, slotBlocks.length);
        System.arraycopy(next, 0, slotBlocks, 0, slotBlocks.length);
        if (!same) customPalette = true;
        boolean anyFree = false;
        for (boolean l : locks) if (!l) { anyFree = true; break; }
        themeStatus = same && anyFree && paletteSource != BlockPool.Source.ALL_ARCHITECTURAL
                ? I18n.get("shapewright.surface_designer.source_empty") : null;
        themeStatusWarn = themeStatus != null;
        rebuildScreen();
    }

    private String defaultNameForTab() {
        return switch (tab) {
            case FLOOR -> floorStyle.key + "_floor";
            case WALL -> wallStyle.key + "_wall";
            case CEILING -> ceilingStyle.key + "_ceiling";
        };
    }

    private static String themeLabel(FloorThemes.Theme t) {
        return t.displayName() != null ? t.displayName() : I18n.get(t.getNameKey());
    }

    private void regenerate() {
        switch (tab) {
            case FLOOR -> {
                grid = FloorDesigner.generate(floorConfig(floorStyle, floorWidth, floorDepth, floorComplexity, floorBorder));
                int h = grid.length, w = grid[0].length;
                relief = new int[h][w];
                if (floorRelief) {
                    for (int z = 0; z < h; z++) {
                        for (int x = 0; x < w; x++) {
                            int v = grid[z][x];
                            relief[z][x] = (v == FloorDesigner.TRIM || v == FloorDesigner.PRIMARY) ? 1 : 0;
                        }
                    }
                }
            }
            case WALL -> {
                grid = WallDesigner.generate(new WallDesigner.Config(
                        wallStyle, wallWidth, wallHeight, wallOpenWindow, wallBattlements, wallSeed, wallBays, wallDoorway, wallDepthLayers));
                int h = grid.length, w = grid[0].length;
                relief = new int[h][w];
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        relief[y][x] = WallDesigner.reliefFor(grid[y][x], wallDepthLayers);
                    }
                }
            }
            case CEILING -> {
                CeilingDesigner.Result res = CeilingDesigner.generate(new CeilingDesigner.Config(
                        ceilingStyle, ceilingWidth, ceilingDepth, ceilingComplexity, ceilingDepthLayers, ceilingSeed, ceilingBorder));
                grid = res.grid();
                relief = res.relief();
            }
        }
        painted.clear();
        undoStack.clear();
        redoStack.clear();
        // A grid of another size starts fitted again
        if (grid[0].length != gridW || grid.length != gridH) {
            gridW = grid[0].length;
            gridH = grid.length;
            canvasZoom = MIN_ZOOM;
            panX = 0;
            panY = 0;
        }
    }

    /** The floor generator's settings for {@code style}; a composed floor carries its layers. */
    private FloorDesigner.Config floorConfig(FloorDesigner.Style style, int width, int depth, int complexity, boolean border) {
        return new FloorDesigner.Config(style, floorOutline, width, depth, floorSymmetry, complexity, floorSeed, border)
                .withComposer(style == FloorDesigner.Style.COMPOSED ? floorComposer : null);
    }

    private void pushUndo() {
        if (undoStack.size() >= MAX_UNDO) undoStack.removeFirst();
        undoStack.addLast(new HashMap<>(painted));
        redoStack.clear();
        syncHistoryButtons();
    }

    private void undo() {
        if (undoStack.isEmpty()) return;
        redoStack.addLast(new HashMap<>(painted));
        painted.clear();
        painted.putAll(undoStack.removeLast());
        syncHistoryButtons();
        updateInfo();
    }

    private void redo() {
        if (redoStack.isEmpty()) return;
        undoStack.addLast(new HashMap<>(painted));
        painted.clear();
        painted.putAll(redoStack.removeLast());
        syncHistoryButtons();
        updateInfo();
    }

    /** Greys Undo / Redo out when there is nothing to step. */
    private void syncHistoryButtons() {
        if (undoBtn != null) undoBtn.active(!undoStack.isEmpty());
        if (redoBtn != null) redoBtn.active(!redoStack.isEmpty());
    }

    @Override
    protected OwoUIAdapter<FlowLayout> createAdapter() {
        return OwoUIAdapter.create(this, Containers::verticalFlow);
    }

    @Override
    public KitScaleBinding scaleBinding() {
        return SCALE;
    }

    @Override
    protected void init() {
        boolean reopened = uiAdapter != null;
        // The screen's popovers are dropped when it initialises, so the cog is made anew
        cog = null;
        super.init();
        if (reopened && root != null) {
            root.clearChildren();
            build(root);
        }
    }

    @Override
    protected void build(FlowLayout root) {
        this.root = root;
        this.sideW = Math.min(230, Math.max(166, (this.width * 42) / 100));
        this.cardInnerW = this.sideW - 22;
        BlockColorCache.ensureReady();
        root.surface(Ui.backdrop());
        root.horizontalAlignment(HorizontalAlignment.CENTER).verticalAlignment(VerticalAlignment.CENTER);

        // Nearly the whole screen: the canvas wants the room
        FlowLayout win = Containers.verticalFlow(Sizing.fixed(Math.max(100, width - 16)), Sizing.fixed(Math.max(100, height - 16)));
        win.surface(Ui.window()).padding(Insets.of(4, 8, 10, 10));
        win.gap(4);
        root.child(win);

        // Header: title + info at the left, Randomize and the display cog at the right
        FlowLayout top = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
        top.gap(8).verticalAlignment(VerticalAlignment.CENTER);
        top.child(Ui.label(title, Role.TEXT));
        infoLabel = Ui.muted(Component.empty());
        top.child(infoLabel);
        top.child(Ui.hspace());

        ButtonComponent randomize = Ui.flatBtn(Component.translatable("shapewright.floor_designer.randomize"), b -> {
            int nextSeed = rng.nextInt(1, 9999);
            switch (tab) {
                case FLOOR -> {
                    floorSeed = nextSeed;
                    if (floorStyle == FloorDesigner.Style.COMPOSED) floorComposer = FloorDesigner.ComposerConfig.fromSeed(nextSeed);
                }
                case WALL -> wallSeed = nextSeed;
                case CEILING -> ceilingSeed = nextSeed;
            }
            regenerate();
            rebuildScreen();
        });
        top.child(w(randomize).sizing(Sizing.fixed(font.width(randomize.getMessage()) + 12), Sizing.fixed(18)));
        if (cog == null) cog = Ui.cog(this, SCALE, 18); // as tall as Randomize
        top.child(cog);
        win.child(top);

        // Floor / Wall / Ceiling
        List<Component> tabLabels = new java.util.ArrayList<>();
        for (Tab t : Tab.values()) tabLabels.add(Component.translatable(t.getNameKey()));
        win.child(Ui.segmented(tabLabels, tab.ordinal(), i -> selectTab(Tab.values()[i])));

        // Main body: LEFT hero canvas, RIGHT calm 3-card inspector
        FlowLayout body = Containers.horizontalFlow(Sizing.fill(100), Sizing.expand());
        body.gap(6);

        FlowLayout canvasCol = Containers.verticalFlow(Sizing.expand(), Sizing.fill(100));
        canvasCol.surface(Ui.inset()).padding(Insets.of(6));
        canvasCol.child(buildCanvasToolbar());
        canvasCol.child(new CanvasComponent().sizing(Sizing.fill(100), Sizing.expand()));
        canvasCol.child(buildPaletteDock());
        body.child(canvasCol);

        FlowLayout rightCards = Containers.verticalFlow(Sizing.content(), Sizing.content());
        rightCards.gap(4).padding(Insets.right(4));
        rightCards.child(buildStyleCard());
        rightCards.child(buildOptionsCard());

        FlowLayout rightPanel = Containers.verticalFlow(Sizing.fixed(sideW), Sizing.fill(100));
        inspectorScroll = new KeepScroll(Sizing.fill(100), Sizing.fill(100), rightCards);
        rightPanel.child(inspectorScroll);
        body.child(rightPanel);

        win.child(body);

        // Footer bar: schematic name + Cancel + primary CTA
        FlowLayout bottom = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
        bottom.gap(6).verticalAlignment(VerticalAlignment.CENTER);
        nameBox = Ui.textBox(Sizing.fixed(180));
        w(nameBox).verticalSizing(Sizing.fixed(16));
        nameBox.setMaxLength(40);
        nameBox.text(nameDraft);
        nameBox.onChanged().subscribe(s -> nameDraft = s);
        bottom.child(w(nameBox));
        bottom.child(Ui.hspace());

        String useKey = switch (tab) {
            case FLOOR -> "shapewright.floor_designer.use";
            case WALL -> "shapewright.wall_designer.use";
            case CEILING -> "shapewright.ceiling_designer.use";
        };
        ButtonComponent cancel = Ui.flatBtn(Component.translatable("gui.cancel"), b -> onClose());
        ButtonComponent use = Ui.primaryBtn(Component.translatable(useKey), b -> saveAndUse());
        bottom.child(w(cancel).sizing(Sizing.fixed(64), Sizing.fixed(18)));
        bottom.child(w(use).sizing(Sizing.fixed(Math.max(92, font.width(use.getMessage()) + 16)), Sizing.fixed(18)));
        win.child(bottom);

        updateInfo();
    }

    /** Card 1: visual style preset tiles (six to a row) + the full style dropdown. */
    private FlowLayout buildStyleCard() {
        FlowLayout card = Ui.card(Containers.verticalFlow(Sizing.fixed(sideW - 10), Sizing.content()));
        card.gap(3);

        FlowLayout head = Containers.horizontalFlow(Sizing.fixed(cardInnerW), Sizing.content());
        head.verticalAlignment(VerticalAlignment.CENTER);
        head.child(Ui.label(Component.translatable("shapewright.surface_designer.card.style"), Role.MUTED));
        head.child(Ui.hspace());
        switch (tab) {
            case FLOOR -> head.child(compactChoice(I18n.get(floorStyle.getNameKey()),
                    FloorDesigner.Style.values(), s -> I18n.get(s.getNameKey()), s -> {
                        floorStyle = s;
                        nameDraft = s.key + "_floor";
                        regenerate();
                        rebuildScreen();
                    }));
            case WALL -> head.child(compactChoice(I18n.get(wallStyle.getNameKey()),
                    WallDesigner.Style.values(), s -> I18n.get(s.getNameKey()), s -> {
                        wallStyle = s;
                        nameDraft = s.key + "_wall";
                        regenerate();
                        rebuildScreen();
                    }));
            case CEILING -> head.child(compactChoice(I18n.get(ceilingStyle.getNameKey()),
                    CeilingDesigner.Style.values(), s -> I18n.get(s.getNameKey()), s -> {
                        ceilingStyle = s;
                        nameDraft = s.key + "_ceiling";
                        regenerate();
                        rebuildScreen();
                    }));
        }
        card.child(head);

        // Thumbnail grid: up to 12 presets in 2 rows of 6, small enough that the options and palette stay in view at 1080p
        int[] palColors = resolveSlotColors();
        int tileSize = (cardInnerW - (TILES_PER_ROW - 1) * 3) / TILES_PER_ROW;
        for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
            FlowLayout tileRow = Containers.horizontalFlow(Sizing.fixed(cardInnerW), Sizing.fixed(tileSize));
            tileRow.gap(3);
            boolean anyInRow = false;
            for (int colIdx = 0; colIdx < TILES_PER_ROW; colIdx++) {
                int idx = rowIdx * TILES_PER_ROW + colIdx;
                BaseComponent tile = makePresetTile(idx, tileSize, palColors);
                if (tile != null) {
                    tileRow.child(tile);
                    anyInRow = true;
                }
            }
            if (anyInRow) card.child(tileRow);
        }
        return card;
    }

    private BaseComponent makePresetTile(int idx, int size, int[] palColors) {
        return switch (tab) {
            case FLOOR -> {
                FloorDesigner.Style[] featured = {
                        FloorDesigner.Style.COMPOSED, FloorDesigner.Style.MANDALA, FloorDesigner.Style.FLORAL,
                        FloorDesigner.Style.SUNBURST, FloorDesigner.Style.COMPASS, FloorDesigner.Style.ORNATE_TILE,
                        FloorDesigner.Style.MEDALLION, FloorDesigner.Style.HERRINGBONE, FloorDesigner.Style.RUG_RUNNER,
                        FloorDesigner.Style.PARQUET, FloorDesigner.Style.ROSE_WINDOW, FloorDesigner.Style.CRESCENT
                };
                if (idx >= featured.length) yield null;
                FloorDesigner.Style st = featured[idx];
                int[][] mini = FloorDesigner.generate(floorConfig(st, 11, 11, 3, true));
                yield new PresetTileComponent(mini, palColors, st == floorStyle, size, Component.translatable(st.getNameKey()), () -> {
                    floorStyle = st;
                    nameDraft = st.key + "_floor";
                    regenerate();
                    rebuildScreen();
                });
            }
            case WALL -> {
                WallDesigner.Style[] styles = WallDesigner.Style.values();
                if (idx >= styles.length) yield null;
                WallDesigner.Style st = styles[idx];
                int[][] mini = WallDesigner.generate(new WallDesigner.Config(st, 9, 9, wallOpenWindow, wallBattlements, wallSeed, 1, wallDoorway, 1));
                yield new PresetTileComponent(mini, palColors, st == wallStyle, size, Component.translatable(st.getNameKey()), () -> {
                    wallStyle = st;
                    nameDraft = st.key + "_wall";
                    regenerate();
                    rebuildScreen();
                });
            }
            case CEILING -> {
                CeilingDesigner.Style[] styles = CeilingDesigner.Style.values();
                if (idx >= styles.length) yield null;
                CeilingDesigner.Style st = styles[idx];
                int[][] mini = CeilingDesigner.generate(new CeilingDesigner.Config(st, 11, 11, 3, 1, ceilingSeed, true)).grid();
                yield new PresetTileComponent(mini, palColors, st == ceilingStyle, size, Component.translatable(st.getNameKey()), () -> {
                    ceilingStyle = st;
                    nameDraft = st.key + "_ceiling";
                    regenerate();
                    rebuildScreen();
                });
            }
        };
    }

    /** Card 2: size and core options (the composer's layers for a composed floor) + a collapsible Advanced section. */
    private FlowLayout buildOptionsCard() {
        FlowLayout card = Ui.card(Containers.verticalFlow(Sizing.fixed(sideW - 10), Sizing.content()));
        card.gap(3);

        card.child(Ui.label(Component.translatable("shapewright.surface_designer.card.size"), Role.MUTED));

        switch (tab) {
            case FLOOR -> {
                card.child(optRow(floorSquareLock ? "shapewright.floor_designer.size" : "shapewright.wall_designer.width",
                        stepper(floorWidth, 2, 10, 11, 81, v -> {
                            floorWidth = v | 1;
                            if (floorSquareLock) floorDepth = floorWidth;
                            regenerate();
                            rebuildScreen();
                        })));
                if (!floorSquareLock) {
                    card.child(optRow("shapewright.surface_designer.depth", stepper(floorDepth, 2, 10, 11, 81, v -> {
                        floorDepth = v | 1;
                        regenerate();
                        rebuildScreen();
                    })));
                }
                if (floorStyle == FloorDesigner.Style.COMPOSED) {
                    // A composed floor fills the room rectangle, so there is no outline: its four layers instead
                    card.child(optRow("shapewright.floor_designer.field", compactChoice(I18n.get(floorComposer.field().getNameKey()),
                            FloorDesigner.FieldStyle.values(), f -> I18n.get(f.getNameKey()), f -> {
                                floorComposer = floorComposer.withField(f);
                                regenerate();
                                rebuildScreen();
                            })));
                    card.child(optRow("shapewright.floor_designer.frame", compactChoice(I18n.get(floorComposer.frame().getNameKey()),
                            FloorDesigner.FrameStyle.values(), f -> I18n.get(f.getNameKey()), f -> {
                                floorComposer = floorComposer.withFrame(f);
                                regenerate();
                                rebuildScreen();
                            })));
                    card.child(optRow("shapewright.floor_designer.focal", compactChoice(I18n.get(floorComposer.focal().getNameKey()),
                            FloorDesigner.FocalStyle.values(), f -> I18n.get(f.getNameKey()), f -> {
                                floorComposer = floorComposer.withFocal(f);
                                regenerate();
                                rebuildScreen();
                            })));
                    card.child(optRow("shapewright.floor_designer.hidden_lighting", "shapewright.floor_designer.hidden_lighting.description",
                            Ui.toggleSwitch(floorComposer.hiddenLighting(), () -> {
                                floorComposer = floorComposer.withHiddenLighting(!floorComposer.hiddenLighting());
                                regenerate();
                                rebuildScreen();
                            })));
                } else {
                    card.child(optRow("shapewright.floor_designer.outline", compactChoice(I18n.get(floorOutline.getNameKey()),
                            FloorDesigner.Outline.values(), o -> I18n.get(o.getNameKey()), o -> {
                                floorOutline = o;
                                regenerate();
                                rebuildScreen();
                            })));
                }
                card.child(optRow("shapewright.floor_designer.border", Ui.toggleSwitch(floorBorder, () -> {
                    floorBorder = !floorBorder;
                    regenerate();
                    rebuildScreen();
                })));
            }
            case WALL -> {
                card.child(optRow("shapewright.wall_designer.width", stepper(wallWidth, 2, 6, 7, 35, v -> {
                    wallWidth = v | 1;
                    regenerate();
                    rebuildScreen();
                })));
                card.child(optRow("shapewright.wall_designer.height", stepper(wallHeight, 1, 5, 7, 35, v -> {
                    wallHeight = v;
                    regenerate();
                    rebuildScreen();
                })));
                card.child(optRow("shapewright.wall_designer.bays", stepper(wallBays, 1, 1, 1, 5, v -> {
                    wallBays = v;
                    regenerate();
                    rebuildScreen();
                })));
                card.child(optRow("shapewright.surface_designer.depth_layers", stepper(wallDepthLayers, 1, 1, 1, 3, v -> {
                    wallDepthLayers = v;
                    regenerate();
                    rebuildScreen();
                })));
            }
            case CEILING -> {
                card.child(optRow("shapewright.wall_designer.width", stepper(ceilingWidth, 2, 10, 11, 61, v -> {
                    ceilingWidth = v | 1;
                    regenerate();
                    rebuildScreen();
                })));
                card.child(optRow("shapewright.surface_designer.depth", stepper(ceilingDepth, 2, 10, 11, 61, v -> {
                    ceilingDepth = v | 1;
                    regenerate();
                    rebuildScreen();
                })));
                card.child(optRow("shapewright.surface_designer.depth_layers", stepper(ceilingDepthLayers, 1, 1, 1, 3, v -> {
                    ceilingDepthLayers = v;
                    regenerate();
                    rebuildScreen();
                })));
                card.child(optRow("shapewright.floor_designer.border", Ui.toggleSwitch(ceilingBorder, () -> {
                    ceilingBorder = !ceilingBorder;
                    regenerate();
                    rebuildScreen();
                })));
            }
        }

        // Collapsible Advanced section
        card.child(Ui.collapsibleHeader(Component.translatable("shapewright.surface_designer.advanced"), showAdvanced, () -> {
            showAdvanced = !showAdvanced;
            rebuildScreen();
        }).sizing(Sizing.fixed(cardInnerW), Sizing.fixed(14)));

        if (showAdvanced) {
            switch (tab) {
                case FLOOR -> {
                    card.child(optRow("shapewright.surface_designer.square_lock", Ui.toggleSwitch(floorSquareLock, () -> {
                        floorSquareLock = !floorSquareLock;
                        if (floorSquareLock) floorDepth = floorWidth;
                        regenerate();
                        rebuildScreen();
                    })));
                    if (floorStyle != FloorDesigner.Style.COMPOSED) {
                        card.child(optRow("shapewright.floor_designer.symmetry", compactChoice(floorSymmetry + "-way",
                                new Integer[]{4, 8, 12}, n -> n + "-way", n -> {
                                    floorSymmetry = n;
                                    regenerate();
                                    rebuildScreen();
                                })));
                    }
                    card.child(optRow("shapewright.floor_designer.complexity", stepper(floorComplexity, 1, 1, 1, 5, v -> {
                        floorComplexity = v;
                        regenerate();
                        rebuildScreen();
                    })));
                    card.child(optRow("shapewright.surface_designer.relief", Ui.toggleSwitch(floorRelief, () -> {
                        floorRelief = !floorRelief;
                        regenerate();
                        rebuildScreen();
                    })));
                    card.child(optRow("shapewright.floor_designer.seed", stepper(floorSeed, 1, 10, 1, 9999, v -> {
                        floorSeed = v;
                        regenerate();
                        rebuildScreen();
                    })));
                }
                case WALL -> {
                    card.child(optRow("shapewright.wall_designer.open_window", Ui.toggleSwitch(wallOpenWindow, () -> {
                        wallOpenWindow = !wallOpenWindow;
                        regenerate();
                        rebuildScreen();
                    })));
                    card.child(optRow("shapewright.wall_designer.doorway", Ui.toggleSwitch(wallDoorway, () -> {
                        wallDoorway = !wallDoorway;
                        regenerate();
                        rebuildScreen();
                    })));
                    card.child(optRow("shapewright.wall_designer.battlements", Ui.toggleSwitch(wallBattlements, () -> {
                        wallBattlements = !wallBattlements;
                        regenerate();
                        rebuildScreen();
                    })));
                    card.child(optRow("shapewright.floor_designer.seed", stepper(wallSeed, 1, 10, 1, 9999, v -> {
                        wallSeed = v;
                        regenerate();
                        rebuildScreen();
                    })));
                }
                case CEILING -> {
                    card.child(optRow("shapewright.floor_designer.complexity", stepper(ceilingComplexity, 1, 1, 1, 5, v -> {
                        ceilingComplexity = v;
                        regenerate();
                        rebuildScreen();
                    })));
                    card.child(optRow("shapewright.floor_designer.seed", stepper(ceilingSeed, 1, 10, 1, 9999, v -> {
                        ceilingSeed = v;
                        regenerate();
                        rebuildScreen();
                    })));
                }
            }
        }
        return card;
    }

    /**
     * The palette, docked under the canvas so it is always in view: the five slot swatches (left click picks the brush, right
     * click locks), the block picker and lock for the picked slot, then the block source, Random / Match and the themes.
     */
    private FlowLayout buildPaletteDock() {
        FlowLayout dock = Containers.verticalFlow(Sizing.fill(100), Sizing.content());
        dock.gap(4).margins(Insets.top(5));

        int slot = Math.max(0, Math.min(4, activeBrush));
        stockHave = readStock();
        FlowLayout swatchRow = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
        swatchRow.gap(3).verticalAlignment(VerticalAlignment.CENTER);
        for (int i = 0; i < 5; i++) {
            final int s = i;
            Item item = itemOf(slotBlocks[i]);
            ItemStack stack = item != null && item != Items.AIR ? new ItemStack(item) : ItemStack.EMPTY;
            Component name = item != null && item != Items.AIR ? item.getDescription() : Component.translatable("shapewright.surface_designer.no_block");
            swatchTips[i] = Component.translatable("shapewright.floor_designer.slot." + SLOT_KEYS[i])
                    .append(": ").append(name)
                    .append("\n").append(Component.translatable("shapewright.surface_designer.swatch_hint").withStyle(ChatFormatting.GRAY));
            swatchParts[i] = Ui.swatch(i + 1, stack, activeBrush == i && activeTool != Tool.ERASER, slotLocked[i], () -> {
                activeBrush = s;
                if (activeTool == Tool.ERASER || activeTool == Tool.PICK) activeTool = Tool.BRUSH;
                rebuildScreen();
            }, () -> setSlotLocked(s, !slotLocked[s]), swatchTips[i]);
            if (stockHave != null) {
                // A thin gauge under the swatch: how much of what the slot places the player has
                FlowLayout cell = Containers.verticalFlow(Sizing.content(), Sizing.content());
                cell.gap(1);
                cell.child(swatchParts[i]);
                stockBars[i] = new StockBar();
                cell.child(stockBars[i]);
                swatchRow.child(cell);
            } else {
                stockBars[i] = null;
                swatchRow.child(swatchParts[i]);
            }
        }

        // The picked slot: its role and block, which opens the block picker, and its lock
        Item activeItem = itemOf(slotBlocks[slot]);
        String slotLabel = I18n.get("shapewright.floor_designer.slot." + SLOT_KEYS[slot]);
        String blockLabel = activeItem != null && activeItem != Items.AIR ? activeItem.getDescription().getString()
                : I18n.get("shapewright.surface_designer.no_block");
        String combined = font.plainSubstrByWidth(slotLabel + ": " + blockLabel, 150);
        ButtonComponent pickBtn = Ui.flatBtn(Component.literal(combined), b -> {
            if (minecraft == null) return;
            minecraft.setScreen(new BlockPickerScreen(this,
                    Component.translatable("shapewright.floor_designer.slot." + SLOT_KEYS[slot]),
                    picked -> {
                        if (picked != null) {
                            slotBlocks[slot] = BuiltInRegistries.ITEM.getKey(picked).toString();
                            customPalette = true;
                        }
                    }));
        });
        w(pickBtn).tooltip(Component.translatable("shapewright.surface_designer.pick_block"));
        swatchRow.child(w(pickBtn).sizing(Sizing.expand(), Sizing.fixed(CONTROL_H)).margins(Insets.left(4)));
        swatchRow.child(w(Ui.iconBtn(KitSprites.Icon.LOCK, Component.translatable("shapewright.surface_designer.lock_slot"),
                slotLocked[slot], b -> setSlotLocked(slot, !slotLocked[slot]))));
        dock.child(swatchRow);

        // Source, Random / Match, theme, Save: one aligned row; the theme dropdown takes the slack
        FlowLayout tools = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
        tools.gap(3).verticalAlignment(VerticalAlignment.CENTER);
        tools.child(Ui.muted(Component.translatable("shapewright.surface_designer.source")));
        tools.child(w(Ui.choice(this, root, I18n.get(paletteSource.getNameKey()), List.of(BlockPool.Source.values()),
                src -> I18n.get(src.getNameKey()), src -> {
                    paletteSource = src;
                    themeStatus = null;
                    rebuildScreen();
                }, () -> {}))
                .sizing(Sizing.fixed(74), Sizing.fixed(CONTROL_H))
                .tooltip(Component.translatable("shapewright.surface_designer.source.description")));
        ButtonComponent randBtn = Ui.flatBtn(Component.literal("Random"), b -> randomizePalette());
        ButtonComponent matchBtn = Ui.flatBtn(Component.literal("Match"), b -> matchLockedPalette());
        tools.child(w(randBtn).sizing(Sizing.fixed(font.width(randBtn.getMessage()) + 10), Sizing.fixed(CONTROL_H))
                .tooltip(Component.translatable("shapewright.surface_designer.random_palette")));
        tools.child(w(matchBtn).sizing(Sizing.fixed(font.width(matchBtn.getMessage()) + 10), Sizing.fixed(CONTROL_H))
                .tooltip(Component.translatable("shapewright.surface_designer.match_palette")));

        List<FloorThemes.Theme> themes = FloorThemes.get();
        if (themeIndex >= themes.size()) themeIndex = 0;
        String themeShown = customPalette ? "Custom" : themeLabel(themes.get(themeIndex));
        tools.child(w(Ui.choice(this, root, themeShown, themes, FloorDesignerScreen::themeLabel, t -> {
            themeIndex = themes.indexOf(t);
            System.arraycopy(t.blocks(), 0, slotBlocks, 0, slotBlocks.length);
            customPalette = false;
            themeStatus = null;
            rebuildScreen();
        }, () -> {})).sizing(Sizing.expand(), Sizing.fixed(CONTROL_H)));
        ButtonComponent saveBtn = Ui.flatBtn(Component.translatable("shapewright.surface_designer.save_theme"), b -> saveCurrentTheme());
        tools.child(w(saveBtn).sizing(Sizing.fixed(font.width(saveBtn.getMessage()) + 12), Sizing.fixed(CONTROL_H)));
        dock.child(tools);

        // Survival stock: have / need per slot, and one click to swap short slots for blocks the player has
        stockLabel = null;
        swapBtn = null;
        if (stockHave != null) {
            FlowLayout stockRow = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
            stockRow.gap(3).verticalAlignment(VerticalAlignment.CENTER);
            stockRow.child(Ui.muted(Component.translatable("shapewright.surface_designer.stock.title"))
                    .tooltip(Component.translatable("shapewright.surface_designer.stock.description")));
            stockLabel = Ui.label(Component.empty(), () -> KitUi.color(stockShortCount == 0 ? Role.OK : Role.ERROR));
            stockRow.child(stockLabel);
            stockRow.child(Ui.hspace());
            swapBtn = Ui.flatBtn(Component.translatable("shapewright.surface_designer.swap_missing"), b -> swapMissing());
            stockRow.child(w(swapBtn).sizing(Sizing.fixed(font.width(swapBtn.getMessage()) + 12), Sizing.fixed(CONTROL_H))
                    .tooltip(Component.translatable("shapewright.surface_designer.swap_missing.description")));
            dock.child(stockRow);
        }

        if (themeStatus != null) {
            dock.child(Ui.label(Component.literal(themeStatus), themeStatusWarn ? Role.MUTED : Role.OK));
        }
        return dock;
    }

    private FlowLayout buildCanvasToolbar() {
        // Wraps rather than squeezing in a narrow window; every control is 16 px tall so a row lines up
        FlowLayout bar = Containers.ltrTextFlow(Sizing.fill(100), Sizing.content());
        bar.gap(4).margins(Insets.bottom(5));
        boolean compact = this.width < 520;

        List<Component> toolLabels = new java.util.ArrayList<>();
        for (Tool t : Tool.values()) {
            String text = I18n.get(t.getNameKey());
            toolLabels.add(Component.literal(compact ? text.substring(0, 1) : text));
        }
        bar.child(Ui.segmented(toolLabels, activeTool.ordinal(), i -> {
            activeTool = Tool.values()[i];
            rebuildScreen();
        }));

        Component mirrorTxt = Component.literal(compact ? "M" : I18n.get("shapewright.surface_designer.mirror"));
        ButtonComponent mirrorBtn = Ui.pillTab(mirrorTxt, paintMirror, b -> { paintMirror = !paintMirror; rebuildScreen(); });
        bar.child(w(mirrorBtn).sizing(Sizing.fixed(compact ? 18 : font.width(mirrorTxt) + 10), Sizing.fixed(CONTROL_H)));

        Component gridTxt = Component.literal(compact ? "G" : I18n.get("shapewright.surface_designer.grid"));
        ButtonComponent gridBtn = Ui.pillTab(gridTxt, showGrid, b -> { showGrid = !showGrid; rebuildScreen(); });
        bar.child(w(gridBtn).sizing(Sizing.fixed(compact ? 18 : font.width(gridTxt) + 10), Sizing.fixed(CONTROL_H)));

        undoBtn = Ui.iconBtn(KitSprites.Icon.UNDO, Component.translatable("shapewright.surface_designer.undo"), b -> undo());
        redoBtn = Ui.iconBtn(KitSprites.Icon.REDO, Component.translatable("shapewright.surface_designer.redo"), b -> redo());
        syncHistoryButtons();
        bar.child(w(undoBtn));
        bar.child(w(redoBtn));

        Component resetTxt = Component.literal(compact ? "R" : I18n.get("shapewright.surface_designer.reset"));
        ButtonComponent clearBtn = Ui.flatBtn(resetTxt, b -> {
            if (!painted.isEmpty()) {
                pushUndo();
                painted.clear();
                updateInfo();
            }
        });
        bar.child(w(clearBtn).sizing(Sizing.fixed(compact ? 18 : font.width(resetTxt) + 10), Sizing.fixed(CONTROL_H)));
        return bar;
    }

    private void saveCurrentTheme() {
        String raw = nameBox != null && !nameBox.getValue().isBlank() ? nameBox.getValue() : "custom_theme";
        String id = SchematicWriter.safeName(raw);
        try {
            FloorThemes.saveCustomTheme(id, raw, slotBlocks);
            List<FloorThemes.Theme> themes = FloorThemes.get();
            for (int i = 0; i < themes.size(); i++) {
                if (themes.get(i).id().equals(id)) {
                    themeIndex = i;
                    customPalette = false;
                    break;
                }
            }
            themeStatus = I18n.get("shapewright.surface_designer.theme_saved", raw);
            themeStatusWarn = false;
        } catch (IOException e) {
            themeStatus = I18n.get("shapewright.surface_designer.save_failed");
            themeStatusWarn = true;
        }
        rebuildScreen();
    }

    private void rebuildScreen() {
        if (root == null) return;
        // The inspector keeps its scroll position through the rebuild
        double keep = inspectorScroll != null ? inspectorScroll.offset() : 0;
        root.clearChildren();
        build(root);
        if (inspectorScroll != null) inspectorScroll.restore(keep);
    }

    private void updateInfo() {
        if (infoLabel == null || grid == null) return;
        int h = grid.length, w = grid[0].length;
        int count = 0;
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++)
                if (cellAt(c, r) != FloorDesigner.EMPTY) count++;
        int depth = switch (tab) {
            case FLOOR -> floorRelief ? 2 : 1;
            case WALL -> wallDepthLayers;
            case CEILING -> ceilingDepthLayers;
        };
        String dims = depth > 1 ? (w + " × " + h + " × " + depth) : (w + " × " + h);
        infoLabel.text(Component.literal(dims + "  ·  " + count + " blocks"));
        refreshStock();
    }

    private int cellAt(int x, int y) {
        Integer over = painted.get(((long) y << 32) | (x & 0xFFFFFFFFL));
        return over != null ? over : grid[y][x];
    }

    private void paintCell(int x, int y, int value) {
        int h = grid.length, w = grid[0].length;
        if (x < 0 || y < 0 || x >= w || y >= h) return;
        if (tab == Tab.FLOOR && grid[y][x] == FloorDesigner.EMPTY && value != FloorDesigner.EMPTY) return;
        setPaint(x, y, value);
        if (paintMirror) {
            int mx = w - 1 - x;
            int my = h - 1 - y;
            if (tab == Tab.WALL) {
                setPaint(mx, y, value);
            } else {
                setPaint(mx, y, value);
                setPaint(x, my, value);
                setPaint(mx, my, value);
                if (w == h) {
                    setPaint(y, x, value);
                    setPaint(my, x, value);
                    setPaint(y, mx, value);
                    setPaint(my, mx, value);
                }
            }
        }
        updateInfo();
    }

    private void floodFill(int sx, int sy, int replacement) {
        int h = grid.length, w = grid[0].length;
        if (sx < 0 || sy < 0 || sx >= w || sy >= h) return;
        int target = cellAt(sx, sy);
        if (target == replacement) return;
        if (tab == Tab.FLOOR && target == FloorDesigner.EMPTY) return;

        pushUndo();
        Deque<int[]> q = new ArrayDeque<>();
        boolean[][] seen = new boolean[h][w];
        q.add(new int[]{sx, sy});
        seen[sy][sx] = true;
        while (!q.isEmpty()) {
            int[] p = q.poll();
            int cx = p[0], cy = p[1];
            setPaint(cx, cy, replacement);
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            for (int[] d : dirs) {
                int nx = cx + d[0], ny = cy + d[1];
                if (nx < 0 || ny < 0 || nx >= w || ny >= h || seen[ny][nx]) continue;
                if (cellAt(nx, ny) == target) {
                    seen[ny][nx] = true;
                    q.add(new int[]{nx, ny});
                }
            }
        }
        updateInfo();
    }

    private void setPaint(int x, int y, int value) {
        if (tab == Tab.FLOOR && grid[y][x] == FloorDesigner.EMPTY) return;
        painted.put(((long) y << 32) | (x & 0xFFFFFFFFL), value);
    }

    /** Receives one block of the design: its schematic cell, its palette slot and the canvas cell it comes from. */
    @FunctionalInterface
    private interface PlacementSink {
        void place(int x, int y, int z, int slot, int col, int row);
    }

    /**
     * Every block the design places, canvas paint included: floor cells (and their relief layer), wall cells with the
     * base backing a relief block, ceiling cells with the base above a coffer and the fill between.
     */
    private void forEachPlacement(PlacementSink sink) {
        int h = grid.length, w = grid[0].length;
        int halfW = w / 2, halfH = h / 2;
        for (int r = 0; r < h; r++) {
            for (int c = 0; c < w; c++) {
                int idx = cellAt(c, r);
                if (idx < 0 || idx >= SLOT_KEYS.length) continue;
                int rel = relief != null ? relief[r][c] : 0;
                switch (tab) {
                    case FLOOR -> {
                        sink.place(c - halfW, 0, r - halfH, idx, c, r);
                        if (floorRelief && rel > 0) sink.place(c - halfW, 1, r - halfH, idx, c, r);
                    }
                    case WALL -> {
                        int wy = h - 1 - r;
                        sink.place(c - halfW, wy, rel, idx, c, r);
                        if (rel > 0) sink.place(c - halfW, wy, 0, WallDesigner.BASE, c, r);
                    }
                    case CEILING -> {
                        int cy = -rel;
                        sink.place(c - halfW, cy, r - halfH, idx, c, r);
                        if (rel > 0) {
                            sink.place(c - halfW, 0, r - halfH, CeilingDesigner.BASE, c, r);
                            for (int fillY = -1; fillY > cy; fillY--) sink.place(c - halfW, fillY, r - halfH, idx, c, r);
                        }
                    }
                }
            }
        }
    }

    /** How many blocks each of the five slots places. */
    private int[] slotNeeds() {
        int[] need = new int[SLOT_KEYS.length];
        if (grid != null) forEachPlacement((x, y, z, s, c, r) -> need[s]++);
        return need;
    }

    /** What the local player has (inventory plus ME and other providers), by block id; null without a player. */
    private Map<String, Integer> readStock() {
        if (minecraft == null || minecraft.player == null) return null;
        Map<String, Integer> have = new HashMap<>();
        BlockPool.availableCounts(minecraft.player)
                .forEach((item, n) -> have.merge(BuiltInRegistries.ITEM.getKey(item).toString(), n, Integer::sum));
        return have;
    }

    /** Brings the stock gauges, swatch tips, summary and Swap Missing in line with the design as it stands. */
    private void refreshStock() {
        if (stockHave == null || grid == null) return;
        int[] need = slotNeeds();
        int shortCount = 0;
        boolean swappable = false;
        for (int i = 0; i < SLOT_KEYS.length; i++) {
            int have = stockHave.getOrDefault(slotBlocks[i], 0);
            boolean isShort = SurfacePaletteGenerator.isShort(slotBlocks[i], need[i], stockHave);
            if (isShort) {
                shortCount++;
                if (!slotLocked[i]) swappable = true;
            }
            if (stockBars[i] != null) stockBars[i].set(have, need[i]);
            if (swatchParts[i] != null && swatchTips[i] != null) {
                Component line = Component.translatable("shapewright.surface_designer.stock", have, need[i])
                        .withStyle(isShort ? ChatFormatting.RED : ChatFormatting.GRAY);
                swatchParts[i].tooltip(swatchTips[i].copy().append("\n").append(line));
            }
        }
        stockShortCount = shortCount;
        if (stockLabel != null) {
            stockLabel.text(shortCount == 0 ? Component.translatable("shapewright.surface_designer.stock.ok")
                    : Component.translatable("shapewright.surface_designer.stock.short", shortCount));
        }
        if (swapBtn != null) swapBtn.active(swappable && !stockHave.isEmpty());
    }

    /** Swaps each unlocked slot the player is short of for the nearest block they have enough of. */
    private void swapMissing() {
        if (minecraft == null || minecraft.player == null) return;
        int[] need = slotNeeds();
        for (int i = 0; i < need.length; i++) if (slotLocked[i]) need[i] = 0;
        String[] next = SurfacePaletteGenerator.swapMissing(slotBlocks, need, minecraft.player);
        int changed = 0;
        for (int i = 0; i < slotBlocks.length; i++) {
            if (!Objects.equals(next[i], slotBlocks[i])) {
                slotBlocks[i] = next[i];
                changed++;
            }
        }
        if (changed > 0) customPalette = true;
        themeStatus = changed > 0 ? I18n.get("shapewright.surface_designer.swap_missing.done", changed)
                : I18n.get("shapewright.surface_designer.swap_missing.none");
        themeStatusWarn = changed == 0;
        rebuildScreen();
    }

    private void saveAndUse() {
        if (minecraft == null) return;
        // Each slot's block, upright and lying along X and along Z (the same state when it has no axis)
        BlockState[][] states = new BlockState[slotBlocks.length][3];
        for (int i = 0; i < slotBlocks.length; i++) {
            Item item = itemOf(slotBlocks[i]);
            if (!(item instanceof BlockItem bi)) continue;
            BlockState st = bi.getBlock().defaultBlockState();
            boolean axis = st.hasProperty(BlockStateProperties.AXIS);
            states[i][FloorDesigner.AXIS_DEFAULT] = st;
            states[i][FloorDesigner.AXIS_X] = axis ? st.setValue(BlockStateProperties.AXIS, Direction.Axis.X) : st;
            states[i][FloorDesigner.AXIS_Z] = axis ? st.setValue(BlockStateProperties.AXIS, Direction.Axis.Z) : st;
        }
        // Parquet and herringbone planks lie woven: logs, basalt and pillars turn their grain with the plank
        int[][] axes = tab == Tab.FLOOR
                ? FloorDesigner.axisMap(floorConfig(floorStyle, floorWidth, floorDepth, floorComplexity, floorBorder), grid) : null;
        Map<Cell, BlockState> blocks = new HashMap<>();
        forEachPlacement((x, y, z, s, c, r) -> {
            if (s >= states.length) return;
            int axis = axes != null && r < axes.length && c < axes[r].length ? axes[r][c] : FloorDesigner.AXIS_DEFAULT;
            BlockState st = states[s][axis];
            if (st != null) blocks.put(new Cell(x, y, z), st);
        });
        String raw = nameBox != null && !nameBox.getValue().isBlank() ? nameBox.getValue() : defaultNameForTab();
        String name = SchematicWriter.safeName(raw);
        try {
            SchematicWriter.write(SchematicLibrary.FOLDERS.getFirst().resolve(name + ".schem"), blocks);
            onCreated.accept(name);
            onClose();
        } catch (IOException e) {
            if (minecraft.player != null) {
                minecraft.player.displayClientMessage(Component.translatable("shapewright.message.export_failed", e.getMessage()), false);
            }
        }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if ((modifiers & GLFW.GLFW_MOD_CONTROL) != 0) {
            if (keyCode == GLFW.GLFW_KEY_Z) { undo(); return true; }
            if (keyCode == GLFW.GLFW_KEY_Y) { redo(); return true; }
        }
        if (nameBox == null || !nameBox.isFocused()) {
            if (keyCode == GLFW.GLFW_KEY_0 || keyCode == GLFW.GLFW_KEY_KP_0) {
                canvasZoom = MIN_ZOOM;
                panX = 0;
                panY = 0;
                return true;
            }
            if (keyCode >= GLFW.GLFW_KEY_1 && keyCode <= GLFW.GLFW_KEY_5) {
                activeBrush = keyCode - GLFW.GLFW_KEY_1;
                if (activeTool == Tool.ERASER || activeTool == Tool.PICK) activeTool = Tool.BRUSH;
                rebuildScreen();
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    // ---- UI helpers ----

    private FlowLayout optRow(String labelKey, io.wispforest.owo.ui.core.Component control) {
        return optRow(labelKey, null, control);
    }

    /** One setting: its label at the left (with a hover tip when {@code tipKey} is set), its control at the right. */
    private FlowLayout optRow(String labelKey, String tipKey, io.wispforest.owo.ui.core.Component control) {
        FlowLayout line = Containers.horizontalFlow(Sizing.fixed(cardInnerW), Sizing.fixed(CONTROL_H));
        line.verticalAlignment(VerticalAlignment.CENTER);
        LabelComponent label = Ui.label(Component.translatable(labelKey), Role.TEXT);
        if (tipKey != null) label.tooltip(Component.translatable(tipKey));
        line.child(label);
        line.child(Ui.hspace());
        line.child(control);
        return line;
    }

    /** A dropdown showing the current choice with the kit's chevron; picking one runs {@code pick}. */
    private <T> io.wispforest.owo.ui.core.Component compactChoice(String shown, T[] options, Function<T, String> name, Consumer<T> pick) {
        ButtonComponent btn = Ui.choice(this, root, shown, List.of(options), name, pick, () -> {});
        return w(btn).sizing(Sizing.fixed(CHOICE_W), Sizing.fixed(CONTROL_H));
    }

    /** The kit's {@code - value +} stepper: the wheel steps by {@code step}, Shift by {@code shiftStep}. */
    private static io.wispforest.owo.ui.core.Component stepper(int value, int step, int shiftStep, int min, int max, Consumer<Integer> set) {
        return Ui.stepper(value, step, shiftStep, min, max, set);
    }

    private int[] resolveSlotColors() {
        int[] colors = new int[slotBlocks.length];
        for (int i = 0; i < slotBlocks.length; i++) {
            Item item = itemOf(slotBlocks[i]);
            colors[i] = item != null ? (0xFF000000 | BlockColorCache.colorOf(item)) : 0xFF888888;
        }
        return colors;
    }

    private static Item itemOf(String id) {
        ResourceLocation loc = id == null || id.isEmpty() ? null : ResourceLocation.tryParse(id);
        return loc == null ? null : BuiltInRegistries.ITEM.get(loc);
    }

    // ---- Stock gauge ----

    /** A 20 x 2 gauge under a swatch: the share of the slot's blocks the player has, in the theme's OK or error colour. */
    private static class StockBar extends BaseComponent {
        private int have, need;

        StockBar() {
            sizing(Sizing.fixed(20), Sizing.fixed(2));
        }

        void set(int have, int need) {
            this.have = have;
            this.need = need;
        }

        @Override
        public void draw(OwoUIDrawContext ctx, int mouseX, int mouseY, float partialTicks, float delta) {
            if (need <= 0) return;
            ctx.fill(x, y, x + width, y + height, (KitUi.color(Role.MUTED) & 0x00FFFFFF) | 0x50000000);
            boolean enough = have >= need;
            int filled = enough ? width : (int) Math.round(width * Math.min(1.0, have / (double) need));
            if (filled > 0) ctx.fill(x, y, x + filled, y + height, KitUi.color(enough ? Role.OK : Role.ERROR));
            else ctx.fill(x, y, x + 2, y + height, KitUi.color(Role.ERROR));
        }
    }

    // ---- Visual Preset Thumbnail Tile ----

    private class PresetTileComponent extends BaseComponent {
        private final int[][] mini;
        private final int[] colors;
        private final boolean selected;
        private final Runnable onPick;

        PresetTileComponent(int[][] mini, int[] colors, boolean selected, int size, Component name, Runnable onPick) {
            this.mini = mini;
            this.colors = colors;
            this.selected = selected;
            this.onPick = onPick;
            sizing(Sizing.fixed(size), Sizing.fixed(size));
            tooltip(name);
        }

        @Override
        public void draw(OwoUIDrawContext ctx, int mouseX, int mouseY, float partialTicks, float delta) {
            boolean hover = isInBoundingBox(mouseX, mouseY);
            KitUi.cutout(ctx, x, y, width, height);
            int pad = 2;
            int gh = mini.length, gw = mini[0].length;
            int inner = Math.min(width, height) - pad * 2;
            int px = Math.max(1, inner / Math.max(gw, gh));
            int ox = x + (width - px * gw) / 2;
            int oy = y + (height - px * gh) / 2;
            for (int r = 0; r < gh; r++) {
                for (int c = 0; c < gw; c++) {
                    int idx = mini[r][c];
                    if (idx < 0 || idx >= colors.length) continue;
                    ctx.fill(ox + c * px, oy + r * px, ox + (c + 1) * px, oy + (r + 1) * px, colors[idx]);
                }
            }
            // The picked style and the hovered one are ringed in AE2's selection blue, like every other tile
            KitUi.tileRing(ctx, x, y, width, height, selected, hover);
        }

        @Override
        public boolean onMouseDown(double mouseX, double mouseY, int button) {
            if (button == 0) {
                onPick.run();
                return true;
            }
            return false;
        }
    }

    // ---- Live 2D Relief-Shaded Canvas ----

    /** The block's own texture (its particle sprite, the face a floor shows) or null when the block has none to draw. */
    private static TextureAtlasSprite[] resolveSprites(String[] blocks) {
        TextureAtlasSprite[] out = new TextureAtlasSprite[blocks.length];
        var shaper = Minecraft.getInstance().getBlockRenderer().getBlockModelShaper();
        for (int i = 0; i < blocks.length; i++) {
            if (!(itemOf(blocks[i]) instanceof BlockItem bi)) continue;
            try {
                TextureAtlasSprite sprite = shaper.getParticleIcon(bi.getBlock().defaultBlockState());
                if (sprite != null && !sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation())) out[i] = sprite;
            } catch (RuntimeException ignored) {
                // A modded model that cannot be read: the slot keeps its flat colour
            }
        }
        return out;
    }

    private class CanvasComponent extends BaseComponent {
        private int drawX, drawY, cellPx;

        /** Cell size that fits the whole grid in the canvas at zoom 1. */
        private int fitCell(int gw, int gh) {
            int availW = Math.max(16, width - 16);
            int availH = Math.max(16, height - 14 - STATUS_H);
            return Math.max(2, Math.min(availW / gw, availH / gh));
        }

        private int cellFor(float zoom, int gw, int gh) {
            return Math.max(2, Math.round(fitCell(gw, gh) * zoom));
        }

        /** Works out where the grid sits for the current zoom and pan; keeps the pan inside what can be seen. */
        private void layout() {
            int gh = grid.length, gw = grid[0].length;
            cellPx = cellFor(canvasZoom, gw, gh);
            int totalW = cellPx * gw, totalH = cellPx * gh;
            int viewH = height - STATUS_H;
            int limitX = Math.max(0, (totalW - (width - 8)) / 2);
            int limitY = Math.max(0, (totalH - (viewH - 8)) / 2);
            panX = Math.max(-limitX, Math.min(limitX, panX));
            panY = Math.max(-limitY, Math.min(limitY, panY));
            drawX = x + (width - totalW) / 2 + panX;
            drawY = y + (viewH - totalH) / 2 + panY;
        }

        @Override
        public void draw(OwoUIDrawContext ctx, int mouseX, int mouseY, float partialTicks, float delta) {
            KitUi.cutout(ctx, x, y, width, height);
            if (grid == null || grid.length == 0) return;
            int gh = grid.length, gw = grid[0].length;
            layout();
            int totalW = cellPx * gw;
            int totalH = cellPx * gh;
            int viewBottom = y + height - STATUS_H;

            int[] colors = resolveSlotColors();
            TextureAtlasSprite[] sprites = cellPx >= TEXTURE_CELL_PX ? resolveSprites(slotBlocks) : null;

            // Zoomed in, the grid is bigger than the canvas: only the cells in view are drawn, clipped to it
            ctx.enableScissor(x + 1, y + 1, x + width - 1, viewBottom);
            ctx.fill(drawX, drawY, drawX + totalW, drawY + totalH, CANVAS_BG);
            int c0 = Math.max(0, Math.floorDiv(x - drawX, cellPx)), c1 = Math.min(gw - 1, Math.floorDiv(x + width - drawX, cellPx));
            int r0 = Math.max(0, Math.floorDiv(y - drawY, cellPx)), r1 = Math.min(gh - 1, Math.floorDiv(viewBottom - drawY, cellPx));
            for (int r = r0; r <= r1; r++) {
                for (int c = c0; c <= c1; c++) {
                    int idx = cellAt(c, r);
                    int px = drawX + c * cellPx, py = drawY + r * cellPx;
                    if (idx < 0 || idx >= colors.length) {
                        if (((c + r) & 1) == 0) ctx.fill(px, py, px + cellPx, py + cellPx, CANVAS_CHECK);
                        continue;
                    }
                    TextureAtlasSprite sprite = sprites != null && idx < sprites.length ? sprites[idx] : null;
                    if (sprite != null) ctx.blit(px, py, 0, cellPx, cellPx, sprite);
                    else ctx.fill(px, py, px + cellPx, py + cellPx, colors[idx]);
                    int rel = relief != null ? relief[r][c] : 0;
                    if (rel > 0 && cellPx >= 4) {
                        ctx.fill(px, py, px + cellPx, py + 1, 0x45FFFFFF);
                        ctx.fill(px, py, px + 1, py + cellPx, 0x35FFFFFF);
                        ctx.fill(px, py + cellPx - 1, px + cellPx, py + cellPx, 0x45000000);
                    } else if (rel < 0 && cellPx >= 4) {
                        ctx.fill(px, py, px + cellPx, py + cellPx, 0x30000000);
                    }
                    if (showGrid && cellPx >= 5) {
                        ctx.fill(px + cellPx - 1, py, px + cellPx, py + cellPx, 0x22000000);
                        ctx.fill(px, py + cellPx - 1, px + cellPx, py + cellPx, 0x22000000);
                    }
                }
            }
            ctx.renderOutline(drawX - 1, drawY - 1, totalW + 2, totalH + 2, CANVAS_RIM);

            int hx = (int) Math.floor((mouseX - drawX) / (double) cellPx);
            int hy = (int) Math.floor((mouseY - drawY) / (double) cellPx);
            boolean overCanvas = isInBoundingBox(mouseX, mouseY) && mouseY < viewBottom;
            String status;
            if (overCanvas && hx >= 0 && hy >= 0 && hx < gw && hy < gh) {
                ctx.renderOutline(drawX + hx * cellPx, drawY + hy * cellPx, cellPx, cellPx, CANVAS_HOVER);
                int idx = cellAt(hx, hy);
                String slotName = (idx >= 0 && idx < SLOT_KEYS.length)
                        ? I18n.get("shapewright.floor_designer.slot." + SLOT_KEYS[idx])
                        : I18n.get("shapewright.surface_designer.empty");
                int rel = relief != null ? relief[hy][hx] : 0;
                String relStr = rel != 0 ? ("  ·  " + I18n.get("shapewright.surface_designer.depth") + " " + (rel > 0 ? "+" + rel : rel)) : "";
                status = "(" + hx + ", " + hy + ")  ·  " + slotName + relStr;
            } else {
                status = "Drag: paint · R-drag: erase · Scroll: zoom · 0: reset";
            }
            ctx.disableScissor();
            if (canvasZoom > MIN_ZOOM + 0.01f) {
                String zoomText = Math.round(canvasZoom * 100) + "%";
                ctx.drawString(font, zoomText, x + width - 6 - font.width(zoomText), y + height - STATUS_H + 3, CUTOUT_TEXT, false);
            }
            ctx.drawString(font, font.plainSubstrByWidth(status, width - 56), x + 6, y + height - STATUS_H + 3, CUTOUT_TEXT, false);
        }

        private boolean applyToolAt(double mouseX, double mouseY, int button, boolean isClick) {
            if (cellPx <= 0 || grid == null) return false;
            int gh = grid.length, gw = grid[0].length;
            int gx = (int) Math.floor((mouseX - drawX) / cellPx);
            int gy = (int) Math.floor((mouseY - drawY) / cellPx);
            if (gx < 0 || gy < 0 || gx >= gw || gy >= gh) return false;

            if (activeTool == Tool.PICK) {
                int picked = cellAt(gx, gy);
                if (picked >= 0 && picked < SLOT_KEYS.length) {
                    activeBrush = picked;
                    activeTool = Tool.BRUSH;
                    rebuildScreen();
                }
                return true;
            }

            int val = (button == 1 || activeTool == Tool.ERASER)
                    ? (tab == Tab.FLOOR ? FloorDesigner.BASE : FloorDesigner.EMPTY)
                    : activeBrush;

            if (activeTool == Tool.FILL && isClick) {
                floodFill(gx, gy, val);
                return true;
            }

            if (!strokeSnapshotTaken) {
                pushUndo();
                strokeSnapshotTaken = true;
            }
            paintCell(gx, gy, val);
            return true;
        }

        // owo hands a component's mouse events coordinates relative to its own corner

        @Override
        public boolean onMouseDown(double mouseX, double mouseY, int button) {
            if (button == 2) return true; // a middle drag pans
            strokeSnapshotTaken = false;
            return applyToolAt(x + mouseX, y + mouseY, button, true);
        }

        @Override
        public boolean onMouseDrag(double mouseX, double mouseY, double deltaX, double deltaY, int button) {
            if (button == 2) {
                panX += (int) Math.round(deltaX);
                panY += (int) Math.round(deltaY);
                return true;
            }
            if (activeTool == Tool.FILL || activeTool == Tool.PICK) return false;
            return applyToolAt(x + mouseX, y + mouseY, button, false);
        }

        @Override
        public boolean onMouseUp(double mouseX, double mouseY, int button) {
            strokeSnapshotTaken = false;
            return super.onMouseUp(mouseX, mouseY, button);
        }

        /** The wheel zooms (1x to 4x) around the cursor, so a big floor can be inspected and painted cell by cell. */
        @Override
        public boolean onMouseScroll(double mouseX, double mouseY, double amount) {
            if (grid == null || grid.length == 0 || amount == 0) return false;
            int gh = grid.length, gw = grid[0].length;
            layout();
            double mx = x + mouseX, my = y + mouseY;
            // The grid cell under the cursor stays under it as the zoom changes
            double gxf = (mx - drawX) / cellPx, gyf = (my - drawY) / cellPx;
            float next = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, canvasZoom * (amount > 0 ? 1.25f : 0.8f)));
            if (next < MIN_ZOOM + 0.05f) next = MIN_ZOOM;
            if (next == canvasZoom) return true;
            canvasZoom = next;
            int newCell = cellFor(next, gw, gh);
            int viewH = height - STATUS_H;
            panX = (int) Math.round(mx - gxf * newCell - (x + (width - newCell * gw) / 2.0));
            panY = (int) Math.round(my - gyf * newCell - (y + (viewH - newCell * gh) / 2.0));
            return true;
        }
    }

    @Override
    public void onClose() {
        if (minecraft != null) minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
