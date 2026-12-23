package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.foxui.KitButton;
import io.github.watdafawx.foxui.KitCollapsibleHeader;
import io.github.watdafawx.foxui.KitDropdown;
import io.github.watdafawx.foxui.KitEditBox;
import io.github.watdafawx.foxui.KitNumericStepper;
import io.github.watdafawx.foxui.KitPopover;
import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.KitScaled;
import io.github.watdafawx.foxui.KitSprites;
import io.github.watdafawx.foxui.KitSwitch;
import io.github.watdafawx.foxui.KitTrackSlider;
import io.github.watdafawx.foxui.layout.Box;
import io.github.watdafawx.foxui.layout.Insets;
import io.github.watdafawx.foxui.layout.LayoutView;
import io.github.watdafawx.foxui.layout.Node;
import io.github.watdafawx.foxui.layout.ResizableBox;
import io.github.watdafawx.foxui.layout.Scroll;
import io.github.watdafawx.foxui.layout.Size;
import io.github.watdafawx.foxui.layout.Text;
import io.github.watdafawx.foxui.layout.Widget;
import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import io.github.watdafawx.shapewright.palette.BlockColorCache;
import io.github.watdafawx.shapewright.palette.BlockPool;
import io.github.watdafawx.shapewright.palette.SurfacePaletteGenerator;
import io.github.watdafawx.shapewright.palette.SurfaceSwaps;
import io.github.watdafawx.shapewright.shape.CeilingDesigner;
import io.github.watdafawx.shapewright.shape.FloorDesigner;
import io.github.watdafawx.shapewright.shape.FloorThemes;
import io.github.watdafawx.shapewright.shape.SchematicWriter;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import io.github.watdafawx.shapewright.shape.SurfaceDesigns;
import io.github.watdafawx.shapewright.shape.SurfaceRecipe.Surface;
import io.github.watdafawx.shapewright.shape.SurfaceRecipe.Variant;
import io.github.watdafawx.shapewright.shape.SurfaceRecipe;
import io.github.watdafawx.shapewright.shape.WallDesigner;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.UnaryOperator;

/**
 * The Surface Designer (Floor / Wall / Ceiling) on the Fox UI kit. Everything being edited is one {@link SurfaceRecipe}, so undo
 * covers settings, blocks and paint alike, and a saved design opens again as it was left.
 * <p>
 * <b>Design</b> mode: four alternatives at the left (the real size in the real blocks; pin one to keep it while the others are
 * rerolled), the design in the middle (flat, or in 3D to turn), and size / layout / materials / lighting / advanced at the
 * right. <b>Paint</b> mode: the drawing tools over a bigger canvas, and only the materials beside it.
 */
public class FloorDesignerScreen extends Screen implements KitScaled {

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

    /** Design shows the settings, Paint the drawing tools. */
    public enum Mode { DESIGN, PAINT }

    private static final int CONTROL_H = 16;
    /** Height of the header's and footer's controls. */
    private static final int BAR_H = 18;
    /** Width of the dropdown buttons in the inspector. */
    private static final int CHOICE_W = 100;
    /** Below this the alternatives move from their own column into the inspector. */
    private static final int NARROW = 440;
    private static final float MIN_ZOOM = 1f, MAX_ZOOM = 6f;
    /** Biggest cell, in GUI pixels, a small design is blown up to. */
    private static final float MAX_FIT_CELL = 28;
    /** Height of the status line under the canvas grid. */
    private static final int STATUS_H = 14;
    private static final int MAX_UNDO = 60;
    /** Steps of one control (typing a size, dragging a slider) within this time are one undo step. */
    private static final long UNDO_MERGE_MS = 1200;
    private static final int MAX_HISTORY = 12, SWAPS = 7;
    /** The tallest the list of saved designs gets before it scrolls. */
    private static final int SAVED_LIST_H = 198;
    private static final KitScaleBinding SCALE = KitScaleBinding.forScreen(ShapeKit.PREFS, "floor-designer", 560, 340);
    /** Colours inside the canvas and the tiles, which sit on fixed dark cutouts (the art itself, not chrome). */
    private static final int CANVAS_BG = 0xFF181C24, CANVAS_CHECK = 0xFF1D222C, CANVAS_RIM = 0xFFC0C0C0, CANVAS_HOVER = 0xCCFFFFFF;
    /** Text drawn on the canvas cutout. */
    private static final int CUTOUT_TEXT = 0xFFA8ADBB, CUTOUT_WARN = 0xFFF0B050;

    private static final String[] SLOT_KEYS = {"base", "primary", "secondary", "trim", "accent", "wear"};

    private final Screen parent;
    private final Consumer<String> onCreated;
    private final Random rng = new Random();

    // The design
    private SurfaceRecipe recipe;
    private SurfaceRecipe.Layout layout;
    private final SurfaceRecipe[] altRecipes = new SurfaceRecipe[Variant.values().length];
    private final SurfaceRecipe.Layout[] altLayouts = new SurfaceRecipe.Layout[Variant.values().length];
    private @Nullable Variant shownVariant;
    /** The frame the floor gets at its size, which may not be the one chosen. */
    private FloorDesigner.FrameStyle frameDrawn = FloorDesigner.FrameStyle.NONE;
    /** Counts changes to what the design looks like, for the 3D view. */
    private int revision;

    private final Deque<SurfaceRecipe> undoStack = new ArrayDeque<>();
    private final Deque<SurfaceRecipe> redoStack = new ArrayDeque<>();
    private String lastEdit;
    private long lastEditAt;

    // Saving
    /** The name this design was last saved or opened under, or null: saving again goes there. */
    private @Nullable String savedName;
    /** The design as it was last saved, opened or handed in: what closing without saving must not lose. */
    private SurfaceRecipe savedState;
    private String nameDraft;
    private boolean nameEdited;

    // View
    private Mode mode = Mode.DESIGN;
    private boolean show3d = false;
    private boolean showAdvanced = false;
    private boolean showGrid = false;
    private int activeBrush = FloorDesigner.PRIMARY;
    private Tool activeTool = Tool.BRUSH;
    private boolean paintMirror = true;
    private boolean strokeSnapshotTaken = false;
    /** Pick hands over to the brush: the rest of that press must not paint. */
    private boolean pressSpent = false;
    private BlockPool.Source paletteSource = BlockPool.Source.ALL_ARCHITECTURAL;
    /** The slot whose swap suggestions are open, or -1. */
    private int swapSlot = -1;
    /** Blocks to show instead of the design's own while a swap is pointed at; null otherwise. */
    private String @Nullable [] previewSlots;
    /** The last base a worn block was looked up for, and that block. */
    private @Nullable String wornBase;
    private String wornBlock = "";
    /** Canvas zoom (1 fits the whole grid) and the pan, in GUI pixels, that goes with it. Kept across rebuilds. */
    private float canvasZoom = MIN_ZOOM;
    private float panX, panY;
    private int gridW, gridH;
    private final VoxelView view3d = new VoxelView();
    private final BlockFaces blockFaces = new BlockFaces();
    private Map<Cell, BlockState> blocks3d = Map.of();
    private Object blocks3dKey;
    private SurfaceTiles.Skin skin;
    private String skinKey;

    // Widgets that follow the design without a rebuild
    private int sideW = 200, cardInnerW = 180;
    private LayoutView view;
    private ResizableBox window;
    private Node cog;
    private @Nullable Scroll inspector;
    private double scrollOnBuild = -1;
    private Text infoLabel, lightsLabel, stockLabel;
    /** Holds the line that tells when the chosen frame does not fit; empty when it does. */
    private Box frameHint;
    private KitButton undoBtn, redoBtn, swapBtn, clearPaintBtn;
    private final Text[] countLabels = new Text[SurfaceRecipe.KINDS];
    private final boolean[] slotShort = new boolean[SurfaceRecipe.KINDS];
    private String status = "";
    private boolean statusBad = false;

    /** What the player has (block id to count); null when stock does not matter: no player, or creative. */
    private Map<String, Integer> stockHave;
    private int stockShortCount;
    /** The blocks of the walls around the player: handed in by {@link #forRoom}, else looked up when the screen opens. */
    private List<Item> room;
    /** Set by {@link #forRoom} when the block colours were still being scanned: Match runs once they are in. */
    private boolean matchWhenReady = false;
    private boolean wasScanning = false;

    public FloorDesignerScreen(Screen parent, Consumer<String> onCreated) {
        this(parent, Tab.FLOOR, onCreated);
    }

    public FloorDesignerScreen(Screen parent, Tab initialTab, Consumer<String> onCreated) {
        super(Component.translatable("shapewright.screen.surface_designer"));
        this.parent = parent;
        this.onCreated = onCreated;
        FloorThemes.reload();
        FloorThemes.Theme first = FloorThemes.get().getFirst();
        recipe = freshRecipe(first.blocks());
        recipe.theme = first.id();
        recipe.surface = Surface.values()[(initialTab != null ? initialTab : Tab.FLOOR).ordinal()];
        restoreView();
        regenerate();
        markSaved(null);
    }

    /** A new design: each surface starts as one of its alternatives. */
    private static SurfaceRecipe freshRecipe(String[] blocks) {
        SurfaceRecipe r = new SurfaceRecipe(blocks);
        for (Surface s : Surface.values()) {
            r.surface = s;
            r.choose(s == Surface.FLOOR ? Variant.ORNATE : Variant.FRAMED);
        }
        r.surface = Surface.FLOOR;
        return r;
    }

    /**
     * A floor that matches a room: the Composed style at the room's {@code width x depth}, with the room's most common
     * wall block locked as the trim (and the next most common, if any, as the base) and the other slots matched to them.
     *
     * @param sampledWallBlocks the blocks sampled from the room's walls, one entry per block (repeats count)
     */
    public static FloorDesignerScreen forRoom(Screen parent, int width, int depth, List<Item> sampledWallBlocks, Consumer<String> onCreated) {
        FloorDesignerScreen s = new FloorDesignerScreen(parent, Tab.FLOOR, onCreated);
        SurfaceRecipe.Limits limits = SurfaceRecipe.limits(Surface.FLOOR);
        s.recipe.setSize(Math.max(limits.minWidth(), Math.min(limits.maxWidth(), width)),
                Math.max(limits.minDepth(), Math.min(limits.maxDepth(), depth)));

        List<Item> blocks = new ArrayList<>();
        if (sampledWallBlocks != null) {
            for (Item item : sampledWallBlocks) if (item instanceof BlockItem) blocks.add(item);
        }
        s.room = blocks;
        List<Item> anchors = SurfacePaletteGenerator.mostCommon(blocks, 2);
        if (!anchors.isEmpty()) {
            s.recipe.slots[FloorDesigner.TRIM] = idOf(anchors.get(0));
            s.recipe.slotLocked[FloorDesigner.TRIM] = true;
            if (anchors.size() > 1) {
                s.recipe.slots[FloorDesigner.BASE] = idOf(anchors.get(1));
                s.recipe.slotLocked[FloorDesigner.BASE] = true;
            }
            s.recipe.theme = null;
            BlockColorCache.ensureReady();
            if (BlockColorCache.isScanning()) s.matchWhenReady = true;
            else s.fillSlots(s.recipe, s.recipe.slotLocked);
        }
        s.regenerate();
        s.markSaved(null);
        return s;
    }

    /**
     * Opens a design saved by this screen again, with its settings, seed and paint; {@link SurfaceDesigns#exists} tells whether a
     * schematic has one. A design that cannot be read opens the designer as new, with a message.
     */
    public static FloorDesignerScreen forDesign(Screen parent, String name, Consumer<String> onCreated) {
        FloorDesignerScreen s = new FloorDesignerScreen(parent, Tab.FLOOR, onCreated);
        s.openDesign(name, false);
        s.undoStack.clear();
        return s;
    }

    /**
     * Takes over a palette made elsewhere: base, primary, secondary, trim and light (the accent), as block ids. An id that is
     * missing or is no block leaves its slot as it was.
     *
     * @return this screen
     */
    public FloorDesignerScreen withPalette(String[] blockIds) {
        if (blockIds == null) return this;
        boolean clean = recipe.equals(savedState);
        for (int i = 0; i < Math.min(SurfaceRecipe.SLOTS, blockIds.length); i++) {
            if (SurfaceTiles.itemOf(blockIds[i]) instanceof BlockItem) recipe.slots[i] = blockIds[i];
        }
        recipe.theme = null;
        matchWhenReady = false;
        regenerate();
        if (clean) savedState = recipe.copy();
        rebuildScreen();
        return this;
    }

    @Override
    public void tick() {
        super.tick();
        boolean scanning = BlockColorCache.isScanning();
        if (matchWhenReady && !scanning) {
            matchWhenReady = false;
            boolean clean = recipe.equals(savedState);
            fillSlots(recipe, recipe.slotLocked);
            regenerate();
            if (clean) savedState = recipe.copy();
            rebuildScreen();
        } else if (wasScanning && !scanning) {
            rebuildScreen(); // the swap suggestions need the colours
        }
        wasScanning = scanning;
    }

    // ---- what other code asks for ----

    public void selectTab(Tab next) {
        if (next == null || next == currentTab()) return;
        recipe.surface = Surface.values()[next.ordinal()];
        status = "";
        swapSlot = -1;
        lastEdit = null;
        restoreView();
        regenerate();
        rebuildScreen();
    }

    public Tab currentTab() {
        return Tab.values()[recipe.surface.ordinal()];
    }

    public String[] currentSlotBlocks() {
        return recipe.slots.clone();
    }

    public void setSlotLocked(int slot, boolean locked) {
        if (slot >= 0 && slot < SurfaceRecipe.SLOTS) edit(null, r -> r.slotLocked[slot] = locked);
    }

    /** New blocks in every slot that is not locked. */
    public void randomizePalette() {
        generatePalette(recipe.slotLocked);
    }

    /** New blocks to go with the locked slots (with the base and the primary when none is locked). */
    public void matchLockedPalette() {
        boolean any = false;
        for (boolean l : recipe.slotLocked) any |= l;
        generatePalette(any ? recipe.slotLocked : new boolean[]{true, true, false, false, false});
    }

    private void generatePalette(boolean[] locks) {
        if (recipe.paletteLocked) return;
        String[] before = recipe.slots.clone();
        edit(null, r -> fillSlots(r, locks));
        boolean anyFree = false;
        for (boolean l : locks) anyFree |= !l;
        if (Arrays.equals(before, recipe.slots) && anyFree && paletteSource != BlockPool.Source.ALL_ARCHITECTURAL) {
            say(I18n.get("shapewright.surface_designer.source_empty"), true);
        } else {
            say("", false);
        }
    }

    /** Fills the unlocked slots from the chosen block source. */
    private void fillSlots(SurfaceRecipe r, boolean[] locks) {
        String[] next = SurfacePaletteGenerator.generate(r.slots.clone(), locks.clone(), paletteSource, null, rng);
        if (Arrays.equals(next, 0, SurfaceRecipe.SLOTS, r.slots, 0, SurfaceRecipe.SLOTS)) return;
        System.arraycopy(next, 0, r.slots, 0, SurfaceRecipe.SLOTS);
        r.theme = null;
    }

    /** The walls' most common block becomes the trim and the next one the base; the other slots are matched to them. */
    private void matchRoom() {
        List<Item> anchors = SurfacePaletteGenerator.mostCommon(room, 2);
        if (anchors.isEmpty() || recipe.paletteLocked) return;
        edit(null, r -> {
            boolean[] locks = r.slotLocked.clone();
            int[] to = {FloorDesigner.TRIM, FloorDesigner.BASE};
            for (int i = 0; i < anchors.size(); i++) {
                if (!locks[to[i]]) r.slots[to[i]] = idOf(anchors.get(i));
                locks[to[i]] = true;
            }
            r.theme = null;
            fillSlots(r, locks);
        });
        say(I18n.get("shapewright.surface_designer.match_room.done", anchors.getFirst().getDescription().getString()), false);
    }

    private void shuffleLayout() {
        edit(null, r -> r.rerollLayout(rng));
    }

    /** Both rerolls in one step; a locked layout or palette sits it out. */
    private void randomizeAll() {
        edit(null, r -> {
            r.rerollLayout(rng);
            if (!r.paletteLocked) fillSlots(r, r.slotLocked);
        });
    }

    /** Test/showcase helper: applies a composed floor config + room dimensions and generates a fresh architectural palette. */
    public void devShowcase(FloorDesigner.ComposerConfig cfg, int width, int depth, long paletteSeed) {
        recipe.surface = Surface.FLOOR;
        recipe.floor = recipe.floor.withStyle(FloorDesigner.Style.COMPOSED).withComposer(cfg).withSize(width, depth);
        String[] next = SurfacePaletteGenerator.generate(recipe.slots, null, BlockPool.Source.ALL_ARCHITECTURAL, null, new Random(paletteSeed));
        System.arraycopy(next, 0, recipe.slots, 0, SurfaceRecipe.SLOTS);
        recipe.theme = null;
        regenerate();
        markSaved(null);
        rebuildScreen();
    }

    /**
     * Test/showcase helper: shows one fixed example, always the same, whatever was open before. {@code corridor} (5 x 17),
     * {@code even} (12 x 16), {@code room} (39 x 39), {@code wall} (with doorways), {@code ceiling} (coffered), {@code wall3d},
     * {@code ceiling3d}, {@code paint} (Paint mode, with painted cells the size cut off), {@code pinned} (a pinned alternative
     * after a reroll), {@code advanced} (the Advanced section open).
     */
    public void devShowcaseSurface(String example) {
        // Base, primary, secondary, trim, light
        String[] floorBlocks = {"minecraft:deepslate_bricks", "minecraft:yellow_concrete", "minecraft:orange_terracotta",
                "minecraft:blackstone", "minecraft:sea_lantern"};
        String[] wallBlocks = {"minecraft:stone_bricks", "minecraft:polished_deepslate", "minecraft:polished_andesite",
                "minecraft:deepslate_tiles", "minecraft:sea_lantern"};
        String[] ceilingBlocks = {"minecraft:smooth_quartz", "minecraft:stripped_dark_oak_wood", "minecraft:spruce_planks",
                "minecraft:dark_oak_planks", "minecraft:sea_lantern"};
        SurfaceRecipe r = freshRecipe(example.startsWith("wall") ? wallBlocks : example.startsWith("ceiling") ? ceilingBlocks : floorBlocks);
        FloorDesigner.ComposerConfig roomLayers = new FloorDesigner.ComposerConfig(FloorDesigner.FieldStyle.WEATHERED,
                FloorDesigner.FrameStyle.INSET_BORDER, FloorDesigner.FocalStyle.COMPASS, true);
        mode = Mode.DESIGN;
        show3d = example.endsWith("3d");
        showAdvanced = false;
        showGrid = false;
        swapSlot = -1;
        double scroll = 0;
        switch (example) {
            case "corridor" -> {
                r.floor = r.floor.withSize(5, 17);
                r.choose(Variant.FRAMED);
            }
            case "even" -> r.floor = r.floor.withSize(12, 16).withComposer(new FloorDesigner.ComposerConfig(FloorDesigner.FieldStyle.WEATHERED,
                    FloorDesigner.FrameStyle.INSET_BORDER, FloorDesigner.FocalStyle.DIAMOND, true));
            case "room" -> r.floor = r.floor.withSize(39, 39).withComposer(roomLayers);
            case "wall", "wall3d" -> {
                r.surface = Surface.WALL;
                r.wall = new SurfaceRecipe.Wall(WallDesigner.Style.MEDIEVAL_BAY, 13, 17, 3, 3, true, true, false, 1);
            }
            case "ceiling", "ceiling3d" -> {
                r.surface = Surface.CEILING;
                r.ceiling = new SurfaceRecipe.Ceiling(CeilingDesigner.Style.COFFERED, 25, 25, 3, 3, 1, true);
            }
            case "paint" -> {
                mode = Mode.PAINT;
                activeTool = Tool.BRUSH;
                activeBrush = FloorDesigner.PRIMARY;
                showGrid = true;
                r.floor = r.floor.withSize(39, 39).withComposer(roomLayers);
                SurfaceRecipe.Layout big = r.generate();
                int w = big.width(), h = big.height();
                for (int i = 0; i < 5; i++) {
                    for (int[] at : new int[][]{{i, 0}, {0, i}, {8 + i, 8}, {8, 8 + i}}) {
                        for (int x : new int[]{at[0], w - 1 - at[0]})
                            for (int z : new int[]{at[1], h - 1 - at[1]}) r.paint(big, x, z, FloorDesigner.PRIMARY);
                    }
                }
                r.floor = r.floor.withSize(33, 33);
            }
            case "pinned" -> {
                r.floor = r.floor.withSize(33, 33);
                r.togglePin(Variant.ORNATE);
                r.rerollLayout(new Random(5));
            }
            case "advanced" -> {
                r.floor = r.floor.withSize(39, 39).withComposer(roomLayers);
                showAdvanced = true;
                scroll = 10_000;
            }
            default -> throw new IllegalArgumentException("Unknown surface example: " + example);
        }
        recipe = r;
        undoStack.clear();
        redoStack.clear();
        previewSlots = null;
        matchWhenReady = false;
        status = "";
        restoreView();
        regenerate();
        markSaved(null);
        nameEdited = false;
        nameDraft = defaultName();
        rebuildScreen();
        if (inspector != null) inspector.scrollTo(scroll);
        else scrollOnBuild = scroll;
    }

    // ---- editing ----

    /** Changes the design as one undo step and lays the screen out again. Nothing happens when the change changes nothing. */
    private void edit(@Nullable String tag, Consumer<SurfaceRecipe> change) {
        if (editLive(tag, change)) rebuildScreen();
    }

    /**
     * {@link #edit} without laying the screen out again, for a control that must keep its focus or its drag.
     *
     * @param tag steps with the same tag in quick succession become one undo step; null never merges
     */
    private boolean editLive(@Nullable String tag, Consumer<SurfaceRecipe> change) {
        SurfaceRecipe before = recipe.copy();
        change.accept(recipe);
        if (recipe.equals(before)) return false;
        pushUndo(tag, before);
        regenerate();
        updateInfo();
        return true;
    }

    private void pushUndo(@Nullable String tag, SurfaceRecipe before) {
        long now = System.currentTimeMillis();
        boolean merge = tag != null && tag.equals(lastEdit) && now - lastEditAt < UNDO_MERGE_MS && !undoStack.isEmpty();
        if (!merge) {
            if (undoStack.size() >= MAX_UNDO) undoStack.removeFirst();
            undoStack.addLast(before);
        }
        lastEdit = tag;
        lastEditAt = now;
        redoStack.clear();
        syncHistoryButtons();
    }

    private void undo() {
        step(undoStack, redoStack);
    }

    private void redo() {
        step(redoStack, undoStack);
    }

    private void step(Deque<SurfaceRecipe> from, Deque<SurfaceRecipe> to) {
        if (from.isEmpty()) return;
        boolean favorite = recipe.favorite;
        Surface shown = recipe.surface;
        to.addLast(recipe.copy());
        recipe = from.removeLast();
        recipe.favorite = favorite;
        lastEdit = null;
        if (recipe.surface != shown) restoreView();
        regenerate();
        rebuildScreen();
    }

    /** Greys Undo / Redo out when there is nothing to step. */
    private void syncHistoryButtons() {
        if (undoBtn != null) undoBtn.active = !undoStack.isEmpty();
        if (redoBtn != null) redoBtn.active = !redoStack.isEmpty();
    }

    private void regenerate() {
        layout = recipe.generate();
        for (Variant v : Variant.values()) {
            altRecipes[v.ordinal()] = recipe.alternative(v);
            altLayouts[v.ordinal()] = altRecipes[v.ordinal()].generate();
        }
        shownVariant = recipe.variant();
        frameDrawn = recipe.frameDrawn();
        revision++;
        if (!nameEdited && savedName == null) nameDraft = defaultName();
        // A grid of another size starts fitted again
        if (layout.width() != gridW || layout.height() != gridH) {
            gridW = layout.width();
            gridH = layout.height();
            resetZoom();
        }
    }

    private void resetZoom() {
        canvasZoom = MIN_ZOOM;
        panX = 0;
        panY = 0;
        view3d.zoom = 1;
    }

    /**
     * Fits the canvas again and turns the 3D view to the side the surface is seen from: a floor from above, a wall from in front,
     * a ceiling from below.
     */
    private void restoreView() {
        switch (recipe.surface) {
            case FLOOR -> { view3d.yaw = 35; view3d.pitch = 42; }
            case WALL -> { view3d.yaw = -28; view3d.pitch = 14; }
            case CEILING -> { view3d.yaw = 35; view3d.pitch = -40; }
        }
        resetZoom();
    }

    private String defaultName() {
        return recipe.styleKey() + "_" + recipe.surface.key;
    }

    private void say(String text, boolean bad) {
        status = text;
        statusBad = bad;
    }

    private String[] shownSlots() {
        return previewSlots != null ? previewSlots : withWear(recipe.slots);
    }

    /** The five slots' blocks, then the one worn base is built from: the player's own, or a look-alike of the base. */
    private String[] withWear(String[] slots) {
        String[] out = Arrays.copyOf(slots, SurfaceRecipe.KINDS);
        String base = slots[FloorDesigner.BASE];
        String own = base.equals(recipe.slots[FloorDesigner.BASE]) ? recipe.wear() : null;
        out[FloorDesigner.WEAR] = own != null ? own : autoWear(base);
        return out;
    }

    private String autoWear(String base) {
        if (base.equals(wornBase)) return wornBlock;
        BlockColorCache.ensureReady();
        if (BlockColorCache.isScanning()) return base; // no wear to show until the colours are known
        String worn = SurfaceSwaps.wornFrom(base);
        wornBase = base;
        wornBlock = worn != null ? worn : base;
        return wornBlock;
    }

    /** The look of the blocks on show; the textures are looked up again only when the blocks change. */
    private SurfaceTiles.Skin skin() {
        String key = recipe.surface + "|" + String.join("|", shownSlots());
        if (!key.equals(skinKey)) {
            skinKey = key;
            skin = new SurfaceTiles.Skin(recipe.surface, shownSlots(), blockFaces);
        }
        return skin;
    }

    private static String idOf(Item item) {
        return BuiltInRegistries.ITEM.getKey(item).toString();
    }

    private static Component blockName(String id) {
        Item item = SurfaceTiles.itemOf(id);
        return item != null && item != Items.AIR ? item.getDescription() : Component.translatable("shapewright.surface_designer.no_block");
    }

    private static Component slotName(int slot) {
        return Component.translatable("shapewright.floor_designer.slot." + SLOT_KEYS[slot]);
    }

    private static ItemStack stackOf(String id) {
        Item item = SurfaceTiles.itemOf(id);
        return item != null && item != Items.AIR ? new ItemStack(item) : ItemStack.EMPTY;
    }

    // ---- the screen ----

    @Override
    public KitScaleBinding scaleBinding() {
        return SCALE;
    }

    @Override
    protected void init() {
        if (room == null) room = minecraft != null && minecraft.player != null ? RoomSample.around(minecraft.player) : List.of();
        cog = LayoutParts.cog(this, SCALE, BAR_H); // as tall as Randomize
        // Nearly the whole screen unless made smaller: the canvas wants the room
        window = LayoutParts.window("floor-designer", ResizableBox.MAX, ResizableBox.MAX, 360, 240);
        window.gap(4).surface(KitUi::panel).padding(Insets.of(4, 8, 10, 10));
        window.content(this::fill);
        Box root = Box.column(Size.fill(), Size.fill()).align(Box.Align.CENTER, Box.Align.CENTER);
        root.surface(KitUi::backdrop);
        root.child(window);
        view = LayoutParts.view(this, root);
        addRenderableWidget(view);
    }

    /** The screen's surfaces are its own; vanilla's blur and dim stay out. */
    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
    }

    @Override
    public void removed() {
        view3d.close();
        super.removed();
    }

    /** The window's contents; run again whenever its size changes or the design asks for other controls. */
    private void fill(Box win, int innerW, int innerH) {
        // A swap that was pointed at is gone with its swatch
        previewSlots = null;
        // The widths follow the window, counted as if it filled the screen
        int span = innerW + 32;
        boolean narrow = span < NARROW;
        boolean design = mode == Mode.DESIGN;
        sideW = narrow ? Math.max(150, span * 46 / 100) : Math.max(190, Math.min(250, span * 30 / 100));
        cardInnerW = sideW - 24;
        Arrays.fill(countLabels, null);
        lightsLabel = null;
        stockLabel = null;
        frameHint = null;
        swapBtn = null;
        clearPaintBtn = null;
        stockHave = readStock();
        BlockColorCache.ensureReady();

        win.child(buildHeader(narrow, span));

        Box body = Box.row(Size.fill(), Size.expand()).gap(6);
        if (design && !narrow) body.child(buildGallery(span));

        Box canvasCol = Box.column(Size.expand(), Size.fill());
        canvasCol.surface(KitUi::inset).padding(Insets.of(5));
        canvasCol.child(buildToolbar());
        canvasCol.child(new CanvasNode());
        body.child(canvasCol);

        Box cards = Box.column(Size.fill(), Size.content()).gap(4);
        cards.padding(Insets.of(0, 0, 0, 4));
        if (design) {
            if (narrow) cards.child(buildGalleryCard());
            cards.child(buildSizeCard());
            cards.child(buildLayoutCard());
        }
        cards.child(buildMaterialsCard());
        if (design) {
            cards.child(buildLightingCard());
            cards.child(buildAdvancedCard());
        }
        // The inspector keeps its scroll position through the rebuild
        double keep = scrollOnBuild >= 0 ? scrollOnBuild : inspector != null ? inspector.offset() : 0;
        scrollOnBuild = -1;
        inspector = LayoutParts.scroll(Size.fixed(sideW), Size.fill(), cards);
        inspector.scrollTo(keep);
        body.child(inspector);
        win.child(body);
        win.child(buildFooter(narrow, span));
        updateInfo();
    }

    private void rebuildScreen() {
        if (window != null) window.rebuild();
    }

    /** Title, Floor / Wall / Ceiling, size and block count; Randomize and the display cog at the right. */
    private Node buildHeader(boolean narrow, int span) {
        Box top = Box.row(Size.fill(), Size.content()).gap(8).align(Box.Align.START, Box.Align.CENTER);
        if (!narrow) top.child(LayoutParts.text(title, Role.TEXT));
        List<Component> tabLabels = new ArrayList<>();
        for (Tab t : Tab.values()) tabLabels.add(Component.translatable(t.getNameKey()));
        top.child(LayoutParts.segmented(tabLabels, BAR_H, recipe.surface.ordinal(), i -> selectTab(Tab.values()[i])));
        infoLabel = LayoutParts.text(Component.empty(), Role.MUTED);
        if (span >= 520) top.child(infoLabel);
        top.child(LayoutParts.space());
        if (mode == Mode.DESIGN) {
            KitButton randomize = textButton("shapewright.floor_designer.randomize", BAR_H, this::randomizeAll);
            randomize.active = !recipe.layoutLocked || !recipe.paletteLocked;
            top.child(helped("shapewright.floor_designer.randomize", new Widget<>(randomize)));
        }
        top.child(cog);
        return top;
    }

    /** The four alternatives in their own column, with the reroll and the layout lock under them. */
    private Node buildGallery(int span) {
        Box col = Box.column(Size.fixed(Math.max(88, Math.min(190, span * 15 / 100))), Size.fill()).gap(3);
        col.child(new GalleryNode(Size.expand()));
        col.child(shuffleRow());
        return col;
    }

    private Node buildGalleryCard() {
        Box card = card("shapewright.surface_designer.card.ideas");
        card.child(new GalleryNode(Size.fixed(Math.max(44, cardInnerW / 4 + 12))));
        card.child(shuffleRow());
        return card;
    }

    private Node shuffleRow() {
        Box row = Box.row(Size.fill(), Size.content()).gap(3).align(Box.Align.START, Box.Align.CENTER);
        KitButton shuffle = textButton("shapewright.surface_designer.shuffle_layout", CONTROL_H, this::shuffleLayout);
        shuffle.active = !recipe.layoutLocked;
        row.child(helped("shapewright.surface_designer.shuffle_layout", expanding(shuffle)));
        row.child(lockButton("shapewright.surface_designer.lock_layout", recipe.layoutLocked, r -> r.layoutLocked = !r.layoutLocked));
        return row;
    }

    /** Design or Paint, then what goes with it: the view, or the drawing tools and the brush. */
    private Node buildToolbar() {
        Box col = Box.column(Size.fill(), Size.content()).gap(3);
        col.margins(Insets.of(0, 4, 0, 0));
        // Wraps rather than squeezing in a narrow window; every control is 16 px tall so a row lines up
        Box bar = Box.wrap(Size.fill(), Size.content()).gap(4);
        bar.child(LayoutParts.segmented(List.of(Component.translatable("shapewright.surface_designer.mode.design"),
                Component.translatable("shapewright.surface_designer.mode.paint")), CONTROL_H, mode.ordinal(), i -> {
            mode = Mode.values()[i];
            swapSlot = -1;
            rebuildScreen();
        }).tooltip(Component.translatable("shapewright.surface_designer.mode.description")));
        if (mode == Mode.DESIGN) {
            bar.child(LayoutParts.segmented(List.of(Component.translatable("shapewright.surface_designer.view.flat"),
                    Component.translatable("shapewright.surface_designer.view.3d")), CONTROL_H, show3d ? 1 : 0, i -> {
                show3d = i == 1;
                rebuildScreen();
            }).tooltip(Component.translatable("shapewright.surface_designer.view.description")));
            if (!show3d) bar.child(pill("shapewright.surface_designer.grid", showGrid, () -> showGrid = !showGrid));
            col.child(bar);
            return col;
        }

        List<Component> toolLabels = new ArrayList<>();
        for (Tool t : Tool.values()) toolLabels.add(Component.translatable(t.getNameKey()));
        bar.child(LayoutParts.segmented(toolLabels, CONTROL_H, activeTool.ordinal(), i -> {
            activeTool = Tool.values()[i];
            rebuildScreen();
        }).tooltip(Component.translatable("shapewright.surface_designer.tool.description")));
        col.child(bar);

        Box brush = Box.wrap(Size.fill(), Size.content()).gap(3).align(Box.Align.START, Box.Align.CENTER);
        for (int i = 0; i < SurfaceRecipe.SLOTS; i++) {
            final int s = i;
            Component tip = slotName(i).copy().append(": ").append(blockName(recipe.slots[i]))
                    .append("\n").append(Component.translatable("shapewright.surface_designer.brush_hint", i + 1).withStyle(ChatFormatting.GRAY));
            brush.child(new SwatchNode(i + 1, stackOf(recipe.slots[i]), activeBrush == i && activeTool != Tool.ERASER, false,
                    () -> pickBrush(s), null).tooltip(tip));
        }
        brush.child(pill("shapewright.surface_designer.mirror", paintMirror, () -> paintMirror = !paintMirror));
        brush.child(pill("shapewright.surface_designer.grid", showGrid, () -> showGrid = !showGrid));
        clearPaintBtn = textButton("shapewright.surface_designer.clear_paint", CONTROL_H, () -> edit(null, SurfaceRecipe::clearPaint));
        brush.child(helped("shapewright.surface_designer.clear_paint", new Widget<>(clearPaintBtn)));
        col.child(brush);
        return col;
    }

    private void pickBrush(int slot) {
        activeBrush = slot;
        if (activeTool == Tool.ERASER || activeTool == Tool.PICK) activeTool = Tool.BRUSH;
        rebuildScreen();
    }

    private Node buildSizeCard() {
        Box card = card("shapewright.surface_designer.card.size");
        SurfaceRecipe.Limits l = SurfaceRecipe.limits(recipe.surface);
        boolean wall = recipe.surface == Surface.WALL;
        card.child(optRow(wall ? "shapewright.surface_designer.bay_width" : "shapewright.wall_designer.width",
                numberField(recipe.width(), l.minWidth(), l.maxWidth(), v -> editLive("width", r -> r.setSize(v, r.depth())))));
        card.child(optRow(wall ? "shapewright.wall_designer.height" : "shapewright.surface_designer.depth",
                numberField(recipe.depth(), l.minDepth(), l.maxDepth(), v -> editLive("depth", r -> r.setSize(r.width(), v)))));
        if (wall) {
            card.child(optRow("shapewright.wall_designer.bays", stepper(recipe.wall.bays(), 1, 5,
                    v -> edit("bays", r -> r.wall = r.wall.withBays(v)))));
            card.child(optRow("shapewright.surface_designer.depth_layers", stepper(recipe.wall.depthLayers(), 1, 3,
                    v -> edit("layers", r -> r.wall = r.wall.withDepthLayers(v)))));
        } else if (recipe.surface == Surface.CEILING) {
            card.child(optRow("shapewright.surface_designer.depth_layers", stepper(recipe.ceiling.depthLayers(), 1, 3,
                    v -> edit("layers", r -> r.ceiling = r.ceiling.withDepthLayers(v)))));
        }
        return card;
    }

    /** Every style by name, and what that style lets you choose. */
    private Node buildLayoutCard() {
        Box card = card("shapewright.surface_designer.card.layout");
        switch (recipe.surface) {
            case FLOOR -> {
                SurfaceRecipe.Floor f = recipe.floor;
                card.child(optRow("shapewright.floor_designer.style", compactChoice(FloorDesigner.Style.values(), f.style(),
                        s -> I18n.get(s.getNameKey()), s -> edit(null, r -> r.floor = r.floor.withStyle(s)))));
                if (f.style() == FloorDesigner.Style.COMPOSED) {
                    // A composed floor fills the room rectangle, so there is no outline: its layers instead
                    FloorDesigner.ComposerConfig c = f.composer();
                    card.child(optRow("shapewright.floor_designer.field", compactChoice(FloorDesigner.FieldStyle.values(), c.field(),
                            v -> I18n.get(v.getNameKey()), v -> layers(x -> x.withField(v)))));
                    card.child(optRow("shapewright.floor_designer.frame", compactChoice(FloorDesigner.FrameStyle.values(), c.frame(),
                            v -> I18n.get(v.getNameKey()), v -> layers(x -> x.withFrame(v)))));
                    frameHint = Box.column(Size.fill(), Size.content());
                    card.child(frameHint);
                    card.child(optRow("shapewright.floor_designer.focal", compactChoice(FloorDesigner.FocalStyle.values(), c.focal(),
                            v -> I18n.get(v.getNameKey()), v -> layers(x -> x.withFocal(v)))));
                } else {
                    card.child(optRow("shapewright.floor_designer.outline", compactChoice(FloorDesigner.Outline.values(), f.outline(),
                            o -> I18n.get(o.getNameKey()), o -> edit(null, r -> r.floor = r.floor.withOutline(o)))));
                }
                card.child(optRow("shapewright.floor_designer.border",
                        toggle(f.border(), () -> edit(null, r -> r.floor = r.floor.withBorder(!r.floor.border())))));
                card.child(detailSlider(f.complexity(), v -> editLive("detail", r -> r.floor = r.floor.withComplexity(v))));
            }
            case WALL -> {
                SurfaceRecipe.Wall x = recipe.wall;
                card.child(optRow("shapewright.floor_designer.style", compactChoice(WallDesigner.Style.values(), x.style(),
                        s -> I18n.get(s.getNameKey()), s -> edit(null, r -> r.wall = r.wall.withStyle(s)))));
                card.child(optRow("shapewright.wall_designer.open_window",
                        toggle(x.openWindow(), () -> edit(null, r -> r.wall = r.wall.withOpenWindow(!r.wall.openWindow())))));
                card.child(optRow("shapewright.wall_designer.doorway",
                        toggle(x.doorway(), () -> edit(null, r -> r.wall = r.wall.withDoorway(!r.wall.doorway())))));
                card.child(optRow("shapewright.wall_designer.battlements",
                        toggle(x.battlements(), () -> edit(null, r -> r.wall = r.wall.withBattlements(!r.wall.battlements())))));
            }
            case CEILING -> {
                SurfaceRecipe.Ceiling c = recipe.ceiling;
                card.child(optRow("shapewright.floor_designer.style", compactChoice(CeilingDesigner.Style.values(), c.style(),
                        s -> I18n.get(s.getNameKey()), s -> edit(null, r -> r.ceiling = r.ceiling.withStyle(s)))));
                card.child(optRow("shapewright.floor_designer.border",
                        toggle(c.border(), () -> edit(null, r -> r.ceiling = r.ceiling.withBorder(!r.ceiling.border())))));
                card.child(detailSlider(c.complexity(), v -> editLive("detail", r -> r.ceiling = r.ceiling.withComplexity(v))));
            }
        }
        return card;
    }

    private void layers(UnaryOperator<FloorDesigner.ComposerConfig> change) {
        edit(null, r -> r.floor = r.floor.withComposer(change.apply(r.floor.composer())));
    }

    /** "Simple ---|--- Detailed". */
    private Node detailSlider(int value, Consumer<Integer> set) {
        Box line = Box.row(Size.fill(), Size.fixed(CONTROL_H)).gap(4).align(Box.Align.START, Box.Align.CENTER);
        KitTrackSlider slider = new KitTrackSlider(KitTheme::get, 0, 0, 80, 14, Component.translatable("shapewright.floor_designer.complexity"),
                0, 1, 5, value, "", set::accept).formatter(v -> "");
        line.child(LayoutParts.text(Component.translatable("shapewright.surface_designer.detail.simple"), Role.MUTED));
        line.child(new Widget<>(slider, Size.expand(), Size.fixed(14)));
        line.child(LayoutParts.text(Component.translatable("shapewright.surface_designer.detail.detailed"), Role.MUTED));
        line.tooltip(Component.translatable("shapewright.surface_designer.detail.description"));
        return line;
    }

    /**
     * The five roles: the block of each, how many it takes (and, in survival, how many there are), its lock, and blocks to swap
     * it for, shown on the canvas while pointed at.
     */
    private Node buildMaterialsCard() {
        Box card = card("shapewright.surface_designer.card.materials");
        List<FloorThemes.Theme> themes = FloorThemes.get();
        FloorThemes.Theme theme = themes.stream().filter(t -> t.id().equals(recipe.theme)).findFirst().orElse(null);
        KitDropdown<FloorThemes.Theme> themeChoice = new KitDropdown<>(KitTheme::get, ShapeKit.POPOVERS,
                Math.min(120, cardInnerW - 44), CONTROL_H, themes, theme,
                t -> t == null ? Component.translatable("shapewright.surface_designer.theme.custom") : Component.literal(themeLabel(t)),
                t -> edit(null, r -> {
                    System.arraycopy(t.blocks(), 0, r.slots, 0, SurfaceRecipe.SLOTS);
                    r.theme = t.id();
                }));
        card.child(optRow("shapewright.floor_designer.theme", new Widget<>(themeChoice)));

        for (int i = 0; i < SurfaceRecipe.SLOTS; i++) {
            card.child(materialRow(i));
            if (swapSlot == i) card.child(swapStrip(i));
        }
        // Worn base is no palette slot of its own: shown only where the design has some
        countLabels[FloorDesigner.WEAR] = null;
        if (weathered()) {
            card.child(materialRow(FloorDesigner.WEAR));
            if (swapSlot == FloorDesigner.WEAR) card.child(swapStrip(FloorDesigner.WEAR));
        }

        Box roll = Box.row(Size.fill(), Size.content()).gap(3).align(Box.Align.START, Box.Align.CENTER);
        KitButton shuffle = textButton("shapewright.surface_designer.shuffle_palette", CONTROL_H, this::randomizePalette);
        KitButton match = textButton("shapewright.surface_designer.match_palette", CONTROL_H, this::matchLockedPalette);
        shuffle.active = !recipe.paletteLocked;
        match.active = !recipe.paletteLocked;
        roll.child(helped("shapewright.surface_designer.shuffle_palette", expanding(shuffle)));
        roll.child(helped("shapewright.surface_designer.match_palette", expanding(match)));
        roll.child(lockButton("shapewright.surface_designer.lock_palette", recipe.paletteLocked, r -> r.paletteLocked = !r.paletteLocked));
        card.child(roll);
        if (room != null && !room.isEmpty()) {
            KitButton fromRoom = textButton("shapewright.surface_designer.match_room", CONTROL_H, this::matchRoom);
            fromRoom.active = !recipe.paletteLocked;
            card.child(helped("shapewright.surface_designer.match_room", LayoutParts.wide(fromRoom)));
        }

        // Survival only: what is missing, and one click to swap it for blocks at hand
        if (stockHave != null) {
            stockLabel = LayoutParts.text(Component.empty(), () -> KitUi.color(stockShortCount == 0 ? Role.OK : Role.ERROR));
            stockLabel.tooltip(Component.translatable("shapewright.surface_designer.stock.description"));
            card.child(stockLabel);
            swapBtn = textButton("shapewright.surface_designer.swap_missing", CONTROL_H, this::swapMissing);
            Node swap = helped("shapewright.surface_designer.swap_missing", LayoutParts.wide(swapBtn));
            swap.onHover(() -> previewSlots = withWear(swapMissingResult()), () -> previewSlots = null);
            card.child(swap);
        }
        return card;
    }

    private boolean weathered() {
        return recipe.surface == Surface.FLOOR && recipe.floor.style() == FloorDesigner.Style.COMPOSED
                && recipe.floor.composer().field() == FloorDesigner.FieldStyle.WEATHERED;
    }

    private Node materialRow(int slot) {
        boolean wear = slot == FloorDesigner.WEAR;
        Box row = Box.row(Size.fill(), Size.content()).gap(4).align(Box.Align.START, Box.Align.CENTER);
        String id = withWear(recipe.slots)[slot];
        Component tip = slotName(slot).copy().append(": ").append(blockName(id)).append("\n")
                .append(Component.translatable("shapewright.surface_designer.slot." + SLOT_KEYS[slot] + ".description").withStyle(ChatFormatting.GRAY));
        row.child(new SwatchNode(wear ? 0 : slot + 1, stackOf(id), swapSlot == slot, !wear && recipe.slotLocked[slot], () -> toggleSwaps(slot),
                wear ? null : () -> setSlotLocked(slot, !recipe.slotLocked[slot])).tooltip(tip));

        int midW = cardInnerW - 20 - 16 - 8;
        Box mid = Box.column(Size.expand(), Size.content()).gap(1);
        Box head = Box.row(Size.fill(), Size.content());
        head.child(LayoutParts.text(slotName(slot), Role.MUTED));
        head.child(LayoutParts.space());
        countLabels[slot] = LayoutParts.text(Component.empty(),
                () -> KitUi.color(stockHave == null ? Role.MUTED : slotShort[slot] ? Role.ERROR : Role.OK));
        head.child(countLabels[slot]);
        mid.child(head);
        KitButton name = LayoutParts.menuButton(Component.literal(clip(blockName(id).getString(), midW - 24)), midW, 14, () -> toggleSwaps(slot));
        mid.child(LayoutParts.wide(name).tooltip(Component.translatable("shapewright.surface_designer.swap.description")));
        row.child(mid);
        if (!wear) row.child(lockButton("shapewright.surface_designer.lock_slot", recipe.slotLocked[slot], r -> r.slotLocked[slot] = !r.slotLocked[slot]));
        return row;
    }

    private void toggleSwaps(int slot) {
        swapSlot = swapSlot == slot ? -1 : slot;
        if (mode == Mode.PAINT && slot < SurfaceRecipe.SLOTS) activeBrush = slot;
        rebuildScreen();
    }

    /** Blocks close to the slot's own: pointing at one shows it on the canvas, a click takes it. Then every other block. */
    private Node swapStrip(int slot) {
        Box strip = Box.wrap(Size.fill(), Size.content()).gap(2);
        strip.margins(Insets.of(0, 2, 0, 0));
        int need = recipe.needs(layout)[slot];
        for (String id : SurfaceSwaps.nearest(withWear(recipe.slots), slot, need, stockHave, paletteSource, minecraft != null ? minecraft.player : null,
                Math.min(SWAPS, cardInnerW / 22))) {
            Component tip = blockName(id).copy();
            if (stockHave != null) {
                int have = stockHave.getOrDefault(id, 0);
                tip = tip.copy().append("\n").append(Component.translatable("shapewright.surface_designer.stock", have, need)
                        .withStyle(have >= need ? ChatFormatting.GRAY : ChatFormatting.RED));
            }
            Node swatch = new SwatchNode(0, stackOf(id), false, false, () -> setBlock(slot, id, true), null).tooltip(tip);
            swatch.onHover(() -> {
                String[] next = recipe.slots.clone();
                if (slot < next.length) next[slot] = id;
                next = withWear(next);
                next[slot] = id;
                previewSlots = next;
            }, () -> previewSlots = null);
            strip.child(swatch);
        }
        KitButton more = textButton("shapewright.surface_designer.pick_block", CONTROL_H, () -> {
            if (minecraft != null) minecraft.setScreen(new BlockPickerScreen(this, slotName(slot), picked -> {
                if (picked != null) setBlock(slot, idOf(picked), false); // coming back lays the screen out
            }));
        });
        strip.child(helped("shapewright.surface_designer.pick_block", new Widget<>(more)));
        return strip;
    }

    private void setBlock(int slot, String id, boolean rebuild) {
        boolean changed = editLive(null, r -> {
            if (slot == FloorDesigner.WEAR) {
                r.setWear(id);
                return;
            }
            if (id.equals(r.slots[slot])) return;
            r.slots[slot] = id;
            r.theme = null;
        });
        if (changed && rebuild) rebuildScreen();
    }

    private Node buildLightingCard() {
        Box card = card("shapewright.surface_designer.card.lighting");
        if (recipe.surface == Surface.FLOOR && recipe.floor.style() == FloorDesigner.Style.COMPOSED) {
            FloorDesigner.ComposerConfig c = recipe.floor.composer();
            card.child(optRow("shapewright.floor_designer.hidden_lighting",
                    toggle(c.hiddenLighting(), () -> layers(x -> x.withHiddenLighting(!x.hiddenLighting())))));
            if (c.hiddenLighting()) {
                card.child(optRow("shapewright.surface_designer.light_spacing", compactChoice(new Integer[]{0, 4, 5, 6, 7, 8},
                        c.lightSpacing(), FloorDesignerScreen::spacingName, v -> layers(x ->
                                new FloorDesigner.ComposerConfig(x.field(), x.frame(), x.focal(), x.hiddenLighting(), v)))));
            }
        }
        lightsLabel = LayoutParts.text(Component.empty(), Role.MUTED);
        lightsLabel.tooltip(Component.translatable("shapewright.surface_designer.lights.description"));
        card.child(lightsLabel);
        return card;
    }

    private static String spacingName(int spacing) {
        return spacing == 0 ? I18n.get("shapewright.surface_designer.light_spacing.auto") : I18n.get("shapewright.surface_designer.light_spacing.blocks", spacing);
    }

    private Node buildAdvancedCard() {
        Box card = LayoutParts.panel(Box.column(Size.fill(), Size.content()).gap(3));
        card.child(LayoutParts.wide(new KitCollapsibleHeader(KitTheme::get, 0, 0, cardInnerW, 14,
                Component.translatable("shapewright.surface_designer.advanced"), showAdvanced, open -> {
            showAdvanced = open;
            rebuildScreen();
        })));
        if (!showAdvanced) return card;

        card.child(optRow("shapewright.floor_designer.seed", numberField(recipe.seed(), 1, SurfaceRecipe.MAX_SEED,
                v -> editLive("seed", r -> r.reseed(v)))));
        if (recipe.surface == Surface.FLOOR) {
            if (recipe.floor.style() != FloorDesigner.Style.COMPOSED) {
                card.child(optRow("shapewright.floor_designer.symmetry", compactChoice(new Integer[]{4, 8, 12}, recipe.floor.symmetry(),
                        FloorDesignerScreen::symmetryName, n -> edit(null, r -> r.floor = r.floor.withSymmetry(n)))));
            }
            card.child(optRow("shapewright.surface_designer.relief",
                    toggle(recipe.floor.relief(), () -> edit(null, r -> r.floor = r.floor.withRelief(!r.floor.relief())))));
        }
        card.child(optRow("shapewright.surface_designer.source", compactChoice(BlockPool.Source.values(), paletteSource,
                s -> I18n.get(s.getNameKey()), s -> {
                    paletteSource = s;
                    rebuildScreen();
                })));
        card.child(helped("shapewright.surface_designer.save_theme",
                LayoutParts.wide(textButton("shapewright.surface_designer.save_theme", CONTROL_H, this::saveCurrentTheme))));
        return card;
    }

    private static String symmetryName(int n) {
        return I18n.get("shapewright.surface_designer.symmetry.ways", n);
    }

    /** Name, favorite and saved designs; undo and redo; then Cancel, Save and Use. */
    private Node buildFooter(boolean narrow, int span) {
        Box bottom = Box.row(Size.fill(), Size.content()).gap(4).align(Box.Align.START, Box.Align.CENTER);
        KitEditBox nameBox = new KitEditBox(KitTheme::get, font, 0, 0, narrow ? 60 : Math.min(160, span * 22 / 100), BAR_H);
        nameBox.setMaxLength(40);
        nameBox.setValue(nameDraft);
        nameBox.setResponder(s -> {
            nameDraft = s;
            nameEdited = true;
        });
        nameBox.moveCursorToStart(false); // a narrow field shows the start of the name
        bottom.child(new Widget<>(nameBox).tooltip(Component.translatable("shapewright.surface_designer.name.description")));
        bottom.child(new Widget<>(LayoutParts.icon(recipe.favorite ? KitSprites.Icon.STAR : KitSprites.Icon.STAR_OUTLINE,
                Component.translatable(recipe.favorite ? "shapewright.surface_designer.unfavorite" : "shapewright.surface_designer.favorite"),
                BAR_H, this::toggleFavorite)));
        Component openText = Component.translatable("shapewright.surface_designer.open");
        KitButton[] open = new KitButton[1];
        open[0] = LayoutParts.menuButton(openText, font.width(openText) + 30, BAR_H, () -> openSavedMenu(open[0]));
        bottom.child(new Widget<>(open[0]).tooltip(Component.translatable("shapewright.surface_designer.open.description")));
        bottom.child(new StatusNode());

        undoBtn = LayoutParts.icon(KitSprites.Icon.UNDO, Component.translatable("shapewright.surface_designer.undo"), BAR_H, this::undo);
        redoBtn = LayoutParts.icon(KitSprites.Icon.REDO, Component.translatable("shapewright.surface_designer.redo"), BAR_H, this::redo);
        syncHistoryButtons();
        bottom.child(new Widget<>(undoBtn));
        bottom.child(new Widget<>(redoBtn));
        if (!narrow) bottom.child(new Widget<>(textButton("gui.cancel", BAR_H, this::onClose)));
        bottom.child(helped("shapewright.surface_designer.save", new Widget<>(textButton("shapewright.surface_designer.save", BAR_H, () -> {
            if (saveDesign() != null) rebuildScreen();
        }))));
        Component useText = Component.translatable(switch (recipe.surface) {
            case FLOOR -> "shapewright.floor_designer.use";
            case WALL -> "shapewright.wall_designer.use";
            case CEILING -> "shapewright.ceiling_designer.use";
        });
        KitButton use = LayoutParts.button(useText, Math.max(narrow ? 0 : 84, font.width(useText) + 12), BAR_H, this::saveAndUse);
        bottom.child(new Widget<>(use).tooltip(Component.translatable("shapewright.surface_designer.use.description")));
        return bottom;
    }

    // ---- small widgets ----

    private static Box card(String titleKey) {
        Box card = LayoutParts.panel(Box.column(Size.fill(), Size.content()).gap(3));
        card.child(LayoutParts.text(Component.translatable(titleKey), Role.TEXT));
        return card;
    }

    /** One setting: its label at the left, its control at the right. {@code <key>.description} is the help on hover, if there is one. */
    private static Node optRow(String labelKey, Node control) {
        return helped(labelKey, LayoutParts.setting(labelKey, control));
    }

    /** Gives a node {@code <key>.description} as its help on hover, if there is one. */
    private static Node helped(String key, Node node) {
        String help = key + ".description";
        return I18n.exists(help) ? node.tooltip(Component.translatable(help)) : node;
    }

    /** A button as wide as its text. */
    private static KitButton textButton(String key, int height, Runnable run) {
        return LayoutParts.button(Component.translatable(key), height, run);
    }

    /** A button that shares the room left in its row. */
    private static Node expanding(AbstractWidget button) {
        return new Widget<>(button, Size.expand(), Size.fixed(button.getHeight()));
    }

    /** An on/off button of the canvas bar. */
    private Node pill(String key, boolean on, Runnable flip) {
        Component text = Component.translatable(key);
        KitButton b = LayoutParts.button(text, font.width(text) + 10, CONTROL_H, () -> {
            flip.run();
            rebuildScreen();
        });
        b.setSelected(on);
        return helped(key, new Widget<>(b));
    }

    /** A lock: closed and lit when on, open when off. */
    private Node lockButton(String tipKey, boolean locked, Consumer<SurfaceRecipe> flip) {
        var button = LayoutParts.icon(locked ? KitSprites.Icon.LOCK : KitSprites.Icon.UNLOCK, Component.translatable(tipKey), CONTROL_H,
                () -> edit(null, flip));
        button.setSelected(locked);
        return new Widget<>(button);
    }

    /** An on/off switch, in a row as tall as the other controls. */
    private static Node toggle(boolean on, Runnable flip) {
        Box box = Box.row(Size.content(), Size.fixed(CONTROL_H)).align(Box.Align.START, Box.Align.CENTER);
        return box.child(new Widget<>(new KitSwitch(KitTheme::get, 0, 0, Component.empty(), on, v -> flip.run())));
    }

    private static Node stepper(int value, int min, int max, IntConsumer set) {
        return new Widget<>(new KitNumericStepper(KitTheme::get, 0, 0, 54, CONTROL_H, value, min, max, 1, 1, set));
    }

    /** A dropdown showing the current choice; picking one runs {@code pick}. */
    private <T> Node compactChoice(T[] options, T value, Function<T, String> name, Consumer<T> pick) {
        return new Widget<>(LayoutParts.dropdown(Math.min(CHOICE_W, cardInnerW - 58), CONTROL_H, options, value, name, pick));
    }

    /**
     * {@code [-] 39 [+]} where the number can also be typed. A value in range is applied as it is typed; leaving the field puts
     * back the value in use. Shift steps by 10, and the wheel works while the field has the focus.
     */
    private Node numberField(int value, int min, int max, Consumer<Integer> set) {
        NumberBox box = new NumberBox(value, min, max, set);
        Component tip = Component.translatable("shapewright.surface_designer.number.description", min, max);
        Box row = Box.row(Size.content(), Size.content());
        row.child(new Widget<>(LayoutParts.button(Component.literal("-"), CONTROL_H, CONTROL_H, () -> box.step(-1))));
        row.child(new Widget<>(box));
        row.child(new Widget<>(LayoutParts.button(Component.literal("+"), CONTROL_H, CONTROL_H, () -> box.step(1))));
        return row.tooltip(tip);
    }

    private class NumberBox extends KitEditBox {
        private final int min, max;
        private int now;

        NumberBox(int value, int min, int max, Consumer<Integer> set) {
            super(KitTheme::get, FloorDesignerScreen.this.font, 0, 0, 34, CONTROL_H);
            this.min = min;
            this.max = max;
            this.now = value;
            setMaxLength(Integer.toString(max).length());
            setFilter(s -> s.chars().allMatch(c -> c >= '0' && c <= '9'));
            setValue(Integer.toString(value));
            setResponder(s -> {
                if (s.isEmpty()) return;
                int v = Integer.parseInt(s);
                if (v < min || v > max || v == now) return;
                now = v;
                set.accept(v);
            });
        }

        void step(int dir) {
            setValue(Integer.toString(Math.max(min, Math.min(max, now + dir * (hasShiftDown() ? 10 : 1)))));
        }

        @Override
        public void setFocused(boolean focused) {
            super.setFocused(focused);
            if (!focused) setValue(Integer.toString(now));
        }

        @Override
        public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
            // Only while typing in it: scrolling the panel past the field must not change the design
            if (scrollY == 0 || !isFocused()) return false;
            step(scrollY > 0 ? 1 : -1);
            return true;
        }
    }

    private String clip(String text, int room) {
        return font.width(text) <= room ? text : font.plainSubstrByWidth(text, room - font.width("…")) + "…";
    }

    private static String themeLabel(FloorThemes.Theme t) {
        return t.displayName() != null ? t.displayName() : I18n.get(t.getNameKey());
    }

    /** A block swatch: the item in a slot cell, its slot number (none for 0) and a lock badge; left picks, right locks. */
    private static class SwatchNode extends Node {
        private final int slot;
        private final ItemStack stack;
        private final boolean selected, locked;
        private final Runnable onSelect;
        private final @Nullable Runnable onToggleLock;

        SwatchNode(int slot, ItemStack stack, boolean selected, boolean locked, Runnable onSelect, @Nullable Runnable onToggleLock) {
            super(Size.fixed(20), Size.fixed(20));
            this.slot = slot;
            this.stack = stack;
            this.selected = selected;
            this.locked = locked;
            this.onSelect = onSelect;
            this.onToggleLock = onToggleLock;
        }

        @Override
        protected void draw(GuiGraphics ctx, int mouseX, int mouseY, float partialTick) {
            GuiKitTheme t = KitTheme.get();
            int x = x(), y = y();
            KitSprites.drawSlot(ctx, t, x + 1, y + 1);
            if (!stack.isEmpty()) ctx.renderItem(stack, x + 2, y + 2);
            KitUi.tileRing(ctx, x, y, width(), height(), selected, hovered());
            // Corner marks sit above the item (items draw up to z 150 + their depth).
            var pose = ctx.pose();
            pose.pushPose();
            pose.translate(0, 0, 250);
            if (slot > 0) {
                pose.pushPose();
                pose.translate(x + 2, y + 2, 0);
                pose.scale(0.5f, 0.5f, 1);
                ctx.drawString(Minecraft.getInstance().font, Integer.toString(slot), 0, 0, t.rowMuted, false);
                pose.popPose();
            }
            if (locked) {
                ctx.fill(x + width() - 8, y + height() - 8, x + width() - 1, y + height() - 1, (0xD0 << 24) | (t.panelBg & 0xFFFFFF));
                KitSprites.drawIcon(ctx, t, KitSprites.Icon.LOCK, x + width() - 8.5f, y + height() - 8.5f, 0.5f, t.text);
            }
            pose.popPose();
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            Runnable run = button == 0 ? onSelect : button == 1 ? onToggleLock : null;
            if (run == null) return false;
            LayoutParts.click();
            run.run();
            return true;
        }
    }

    // ---- counts ----

    /** What the local player has (inventory plus ME and other providers), by block id; null when it does not matter. */
    private Map<String, Integer> readStock() {
        if (minecraft == null || minecraft.player == null || minecraft.player.getAbilities().instabuild) return null;
        Map<String, Integer> have = new HashMap<>();
        BlockPool.availableCounts(minecraft.player).forEach((item, n) -> have.merge(idOf(item), n, Integer::sum));
        return have;
    }

    /** Brings the size, the material counts, the lights and the stock line in line with the design as it stands. */
    private void updateInfo() {
        if (window == null || layout == null) return;
        int[] need = recipe.needs(layout);
        int lights = 0;
        for (int r = 0; r < layout.height(); r++)
            for (int c = 0; c < layout.width(); c++)
                if (recipe.cellAt(layout, c, r) == FloorDesigner.ACCENT) lights++;
        if (infoLabel != null) {
            infoLabel.text(Component.literal(dimensions() + "  ·  ").append(Component.translatable("shapewright.surface_designer.blocks", Arrays.stream(need).sum())));
        }
        if (frameHint != null) {
            frameHint.clear();
            FloorDesigner.FrameStyle asked = recipe.floor.composer().frame();
            if (frameDrawn != asked) {
                Component text = asked == FloorDesigner.FrameStyle.GREEK_KEY && frameDrawn == FloorDesigner.FrameStyle.INSET_BORDER
                        ? Component.translatable("shapewright.surface_designer.frame_small.greek_key", FloorDesigner.GREEK_KEY_MIN)
                        : Component.translatable("shapewright.surface_designer.frame_small", Component.translatable(asked.getNameKey()));
                frameHint.child(LayoutParts.text(text, Role.MUTED));
            }
        }
        int shortCount = 0;
        boolean swappable = false;
        String[] blocks = withWear(recipe.slots);
        for (int i = 0; i < SurfaceRecipe.KINDS; i++) {
            int have = stockHave != null ? stockHave.getOrDefault(blocks[i], 0) : 0;
            slotShort[i] = stockHave != null && need[i] > 0 && SurfacePaletteGenerator.isShort(blocks[i], need[i], stockHave);
            if (slotShort[i]) {
                shortCount++;
                swappable |= i < SurfaceRecipe.SLOTS && !recipe.slotLocked[i];
            }
            if (countLabels[i] != null) {
                countLabels[i].text(Component.literal(stockHave != null ? have + " / " + need[i] : Integer.toString(need[i])));
                countLabels[i].tooltip(stockHave != null ? Component.translatable("shapewright.surface_designer.stock", have, need[i])
                        : Component.translatable("shapewright.surface_designer.needed", need[i]));
            }
        }
        stockShortCount = shortCount;
        if (stockLabel != null) {
            stockLabel.text(shortCount == 0 ? Component.translatable("shapewright.surface_designer.stock.ok")
                    : Component.translatable("shapewright.surface_designer.stock.short", shortCount));
        }
        if (swapBtn != null) swapBtn.active = swappable && !stockHave.isEmpty();
        if (clearPaintBtn != null) clearPaintBtn.active = recipe.paintedCount() > 0;
        if (lightsLabel != null) {
            Item accent = SurfaceTiles.itemOf(recipe.slots[FloorDesigner.ACCENT]);
            boolean glows = accent instanceof BlockItem b && b.getBlock().defaultBlockState().getLightEmission() > 0;
            lightsLabel.text(lights == 0 ? Component.translatable("shapewright.surface_designer.lights.none")
                    : Component.translatable(glows ? "shapewright.surface_designer.lights" : "shapewright.surface_designer.lights.dark", lights,
                            blockName(recipe.slots[FloorDesigner.ACCENT])));
        }
    }

    private String dimensions() {
        int depth = switch (recipe.surface) {
            case FLOOR -> recipe.floor.relief() ? 2 : 1;
            case WALL -> recipe.wall.depthLayers();
            case CEILING -> recipe.ceiling.depthLayers();
        };
        return layout.width() + " × " + layout.height() + (depth > 1 ? " × " + depth : "");
    }

    /** The palette with each unlocked slot the player is short of swapped for the nearest block they have enough of. */
    private String[] swapMissingResult() {
        if (minecraft == null || minecraft.player == null) return recipe.slots.clone();
        int[] need = Arrays.copyOf(recipe.needs(layout), SurfaceRecipe.SLOTS);
        for (int i = 0; i < need.length; i++) if (recipe.slotLocked[i]) need[i] = 0;
        return SurfacePaletteGenerator.swapMissing(recipe.slots.clone(), need, minecraft.player);
    }

    private void swapMissing() {
        String[] next = swapMissingResult();
        int changed = 0;
        for (int i = 0; i < SurfaceRecipe.SLOTS; i++) if (!Objects.equals(next[i], recipe.slots[i])) changed++;
        say(changed > 0 ? I18n.get("shapewright.surface_designer.swap_missing.done", changed)
                : I18n.get("shapewright.surface_designer.swap_missing.none"), changed == 0);
        edit(null, r -> {
            if (Arrays.equals(next, r.slots)) return;
            System.arraycopy(next, 0, r.slots, 0, SurfaceRecipe.SLOTS);
            r.theme = null;
        });
    }

    // ---- saving and opening ----

    private void markSaved(@Nullable String name) {
        savedName = name;
        savedState = recipe.copy();
    }

    private void saveCurrentTheme() {
        String raw = nameDraft.isBlank() ? "custom_theme" : nameDraft;
        String id = SchematicWriter.safeName(raw);
        try {
            FloorThemes.saveCustomTheme(id, raw, recipe.slots);
            edit(null, r -> r.theme = id);
            say(I18n.get("shapewright.surface_designer.theme_saved", raw), false);
        } catch (IOException e) {
            say(I18n.get("shapewright.surface_designer.save_failed"), true);
        }
        rebuildScreen();
    }

    /** The blocks the design builds, planks of a woven floor turned along their grain. */
    public Map<Cell, BlockState> designBlocks() {
        return blocks(new SurfaceTiles.Skin(recipe.surface, withWear(recipe.slots), blockFaces));
    }

    private Map<Cell, BlockState> blocks(SurfaceTiles.Skin look) {
        Map<Cell, BlockState> out = new HashMap<>();
        recipe.forEachPlacement(layout, (x, y, z, s, c, r) -> {
            BlockState st = SurfaceTiles.stateAt(look, layout, s, c, r);
            if (st != null) out.put(new Cell(x, y, z), st);
        });
        return out;
    }

    /**
     * Writes the schematic and, next to it, the design it came from. Goes back to the file it was opened from or last saved to;
     * otherwise never over other work.
     *
     * @return the name it was saved under, or null when that failed (the player is told)
     */
    private @Nullable String saveDesign() {
        String wanted = SchematicWriter.safeName(nameDraft.isBlank() ? defaultName() : nameDraft);
        try {
            String name = SurfaceDesigns.freeName(SurfaceDesigns.folder(), wanted, savedName, recipe);
            SchematicWriter.write(SurfaceDesigns.folder().resolve(name + SurfaceDesigns.SCHEMATIC_EXT),
                    designBlocks());
            SurfaceDesigns.save(SurfaceDesigns.folder(), name, recipe);
            markSaved(name);
            nameDraft = name;
            say(I18n.get("shapewright.surface_designer.saved", name), false);
            return name;
        } catch (IOException e) {
            Constants.LOG.warn("[Shapewright] Cannot save surface design {}", wanted, e);
            say(I18n.get("shapewright.message.export_failed", e.getMessage()), true);
            return null;
        }
    }

    private void saveAndUse() {
        if (minecraft == null) return;
        String name = saveDesign();
        if (name == null) return;
        onCreated.accept(name);
        if (minecraft.screen == this) onClose(); // what took the design may have moved on already
    }

    /** Starring saves the design as it is; taking the star off only changes the star. */
    private void toggleFavorite() {
        recipe.favorite = !recipe.favorite;
        if (recipe.favorite) {
            if (saveDesign() == null) recipe.favorite = false;
        } else if (savedName != null) {
            try {
                SurfaceRecipe saved = SurfaceDesigns.load(SurfaceDesigns.folder(), savedName);
                saved.favorite = false;
                SurfaceDesigns.save(SurfaceDesigns.folder(), savedName, saved);
            } catch (IOException e) {
                say(I18n.get("shapewright.surface_designer.save_failed"), true);
            }
        }
        rebuildScreen();
    }

    private record SavedEntry(String label, Runnable open) {}

    private void openSavedMenu(AbstractWidget button) {
        List<SavedEntry> entries = new ArrayList<>();
        for (SurfaceDesigns.Saved s : SurfaceDesigns.list(SurfaceDesigns.folder()))
            entries.add(new SavedEntry((s.favorite() ? "★ " : "") + s.name(), () -> openDesign(s.name(), false)));
        for (String h : SurfaceDesigns.history(SurfaceDesigns.HISTORY))
            entries.add(new SavedEntry(I18n.get("shapewright.surface_designer.open.unsaved", h), () -> openDesign(h, true)));
        if (entries.isEmpty()) {
            say(I18n.get("shapewright.surface_designer.open.none"), false);
            return;
        }
        int room = width / 2;
        int wide = button.getWidth();
        for (SavedEntry e : entries) wide = Math.max(wide, Math.min(room, font.width(e.label()) + 14));
        KitPopover menu = new KitPopover(KitTheme::get, wide, 0).maxContentHeight(SAVED_LIST_H).attach(ShapeKit.POPOVERS, this);
        for (SavedEntry e : entries) {
            // Too long: keep the end, which tells the designs apart
            String shown = font.width(e.label()) <= wide - 10 ? e.label()
                    : "…" + font.plainSubstrByWidth(e.label(), wide - 10 - font.width("…"), true);
            menu.addMenuItem(Component.literal(shown), e.open());
        }
        menu.open(button, KitPopover.Side.ABOVE, width, height);
    }

    /** Puts a saved design (or one that was left unsaved) on the canvas; what was there can be undone to, or opened again later. */
    private void openDesign(String name, boolean fromHistory) {
        try {
            SurfaceRecipe next = SurfaceDesigns.load(fromHistory ? SurfaceDesigns.HISTORY : SurfaceDesigns.folder(), name);
            rememberUnsaved();
            pushUndo(null, recipe.copy());
            recipe = next;
            swapSlot = -1;
            restoreView();
            regenerate();
            markSaved(fromHistory ? null : name);
            nameEdited = !fromHistory;
            nameDraft = fromHistory ? defaultName() : name;
            say(I18n.get("shapewright.surface_designer.opened", name), false);
        } catch (IOException e) {
            Constants.LOG.warn("[Shapewright] Cannot open surface design {}", name, e);
            say(I18n.get("shapewright.surface_designer.open_failed", name), true);
        }
        rebuildScreen();
    }

    /** Keeps changes that were never saved, so Open can bring them back. */
    private void rememberUnsaved() {
        if (recipe.equals(savedState)) return;
        try {
            SurfaceDesigns.remember(SurfaceDesigns.HISTORY, defaultName(), recipe, MAX_HISTORY);
        } catch (IOException e) {
            Constants.LOG.warn("[Shapewright] Cannot keep the unsaved surface design", e);
        }
    }

    @Override
    public void onClose() {
        rememberUnsaved();
        if (minecraft != null) minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if ((modifiers & GLFW.GLFW_MOD_CONTROL) != 0) {
            boolean shift = (modifiers & GLFW.GLFW_MOD_SHIFT) != 0;
            if (keyCode == GLFW.GLFW_KEY_Z && !shift) { undo(); return true; }
            if (keyCode == GLFW.GLFW_KEY_Y || keyCode == GLFW.GLFW_KEY_Z) { redo(); return true; }
        }
        if (view == null || !(view.getFocused() instanceof KitEditBox)) {
            if (keyCode == GLFW.GLFW_KEY_0 || keyCode == GLFW.GLFW_KEY_KP_0) {
                restoreView();
                return true;
            }
            if (mode == Mode.PAINT && keyCode >= GLFW.GLFW_KEY_1 && keyCode <= GLFW.GLFW_KEY_5) {
                pickBrush(keyCode - GLFW.GLFW_KEY_1);
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    /** A press outside the field being typed in leaves it: the number keys are the brush and the view's again. */
    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (view != null && view.getFocused() instanceof KitEditBox box && !box.isMouseOver(mouseX, mouseY)) view.setFocused(null);
        return super.mouseClicked(mouseX, mouseY, button);
    }

    // ---- painting ----

    private void paintCell(int x, int y, int value) {
        int h = layout.height(), w = layout.width();
        if (x < 0 || y < 0 || x >= w || y >= h) return;
        if (recipe.surface == Surface.FLOOR && layout.grid()[y][x] == FloorDesigner.EMPTY) return;
        recipe.paint(layout, x, y, value);
        if (paintMirror) {
            int mx = w - 1 - x, my = h - 1 - y;
            recipe.paint(layout, mx, y, value);
            if (recipe.surface != Surface.WALL) {
                recipe.paint(layout, x, my, value);
                recipe.paint(layout, mx, my, value);
                if (w == h) {
                    recipe.paint(layout, y, x, value);
                    recipe.paint(layout, my, x, value);
                    recipe.paint(layout, y, mx, value);
                    recipe.paint(layout, my, mx, value);
                }
            }
        }
        revision++;
        updateInfo();
    }

    private void floodFill(int sx, int sy, int replacement) {
        int h = layout.height(), w = layout.width();
        if (sx < 0 || sy < 0 || sx >= w || sy >= h) return;
        int target = recipe.cellAt(layout, sx, sy);
        if (target == replacement) return;
        if (recipe.surface == Surface.FLOOR && target == FloorDesigner.EMPTY) return;

        pushUndo(null, recipe.copy());
        Deque<int[]> q = new ArrayDeque<>();
        boolean[][] seen = new boolean[h][w];
        q.add(new int[]{sx, sy});
        seen[sy][sx] = true;
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!q.isEmpty()) {
            int[] p = q.poll();
            for (int[] d : dirs) {
                int nx = p[0] + d[0], ny = p[1] + d[1];
                if (nx < 0 || ny < 0 || nx >= w || ny >= h || seen[ny][nx] || recipe.cellAt(layout, nx, ny) != target) continue;
                seen[ny][nx] = true;
                q.add(new int[]{nx, ny});
            }
            recipe.paint(layout, p[0], p[1], replacement);
        }
        revision++;
        updateInfo();
    }

    // ---- the alternatives ----

    /**
     * The four alternatives, each drawn at the design's real size with its blocks. A click takes one over; the star keeps it as
     * it is while the others are rerolled.
     */
    private class GalleryNode extends Node {
        private static final int CAPTION = 12, GAP = 4;
        private int tipFor = -1;

        GalleryNode(Size vertical) {
            super(Size.fill(), vertical);
        }

        /** x, y, width, height of a tile: under each other in a tall space, side by side in a wide one. */
        private int[] tile(int i) {
            int n = Variant.values().length;
            if (height() >= width()) {
                int h = (height() - GAP * (n - 1)) / n;
                return new int[]{x(), y() + i * (h + GAP), width(), h};
            }
            int tw = (width() - GAP * (n - 1)) / n;
            return new int[]{x() + i * (tw + GAP), y(), tw, height()};
        }

        private boolean onStar(int[] t, double mx, double my) {
            return mx >= t[0] + t[2] - 14 && mx < t[0] + t[2] && my >= t[1] + t[3] - CAPTION && my < t[1] + t[3];
        }

        private int tileAt(double mx, double my) {
            for (int i = 0; i < Variant.values().length; i++) {
                int[] t = tile(i);
                if (mx >= t[0] && mx < t[0] + t[2] && my >= t[1] && my < t[1] + t[3]) return i;
            }
            return -1;
        }

        @Override
        protected void draw(GuiGraphics ctx, int mouseX, int mouseY, float partialTick) {
            int hovered = hovered() ? tileAt(mouseX, mouseY) : -1;
            boolean starHover = hovered >= 0 && onStar(tile(hovered), mouseX, mouseY);
            int tip = hovered < 0 ? -1 : hovered * 2 + (starHover ? 1 : 0);
            if (tip != tipFor) {
                tipFor = tip;
                if (hovered < 0) tooltip(null);
                else if (starHover) tooltip(Component.translatable("shapewright.surface_designer.pin.description"));
                else {
                    Variant v = Variant.values()[hovered];
                    tooltip(Component.translatable(v.getNameKey()).append("\n")
                            .append(Component.translatable(v.getNameKey() + ".description").withStyle(ChatFormatting.GRAY)));
                }
            }
            GuiKitTheme theme = KitTheme.get();
            double gs = minecraft != null ? minecraft.getWindow().getGuiScale() : 1;
            for (Variant v : Variant.values()) {
                int i = v.ordinal();
                int[] t = tile(i);
                int picH = t[3] - CAPTION;
                KitUi.cutout(ctx, t[0], t[1], t[2], picH);
                SurfaceRecipe.Layout l = altLayouts[i];
                float cell = Math.min(Math.min((t[2] - 6f) / l.width(), (picH - 6f) / l.height()), 12);
                // Whole screen pixels per block where there is room for it, so every block is the same size
                if (cell * gs >= 2) cell = (float) (Math.floor(cell * gs) / gs);
                float ox = t[0] + (t[2] - cell * l.width()) / 2, oy = t[1] + (picH - cell * l.height()) / 2;
                SurfaceTiles.draw(ctx, altRecipes[i], l, skin(), ox, oy, cell, false, 0, new int[]{t[0], t[1], t[0] + t[2], t[1] + picH});
                KitUi.tileRing(ctx, t[0], t[1], t[2], picH, v == shownVariant, i == hovered && !starHover);
                boolean pinned = recipe.pinned(v);
                int ty = t[1] + picH + 2;
                String name = clip(I18n.get(v.getNameKey()), t[2] - 16);
                ctx.drawString(font, name, t[0] + 2, ty, KitUi.color(v == shownVariant ? Role.TEXT : Role.MUTED), false);
                KitSprites.drawIcon(ctx, theme, pinned ? KitSprites.Icon.STAR : KitSprites.Icon.STAR_OUTLINE, t[0] + t[2] - 13, ty - 2, 0.75f,
                        KitUi.color(pinned || (starHover && i == hovered) ? Role.TEXT : Role.MUTED));
            }
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            int i = button == 0 || button == 1 ? tileAt(mouseX, mouseY) : -1;
            if (i < 0) return false;
            LayoutParts.click();
            Variant v = Variant.values()[i];
            if (button == 1 || onStar(tile(i), mouseX, mouseY)) edit(null, r -> r.togglePin(v));
            else edit(null, r -> r.choose(v));
            return true;
        }
    }

    /** One line of feedback in the footer, cut to the room there is. */
    private class StatusNode extends Node {
        private String tipFor = "";

        StatusNode() {
            super(Size.expand(), Size.fixed(10));
        }

        @Override
        protected void draw(GuiGraphics ctx, int mouseX, int mouseY, float partialTick) {
            if (!status.equals(tipFor)) {
                tipFor = status;
                if (status.isEmpty()) tooltip(null);
                else tooltip(Component.literal(status));
            }
            if (!status.isEmpty() && width() > 24) {
                ctx.drawString(font, clip(status, width() - 4), x() + 2, y() + 1, KitUi.color(statusBad ? Role.ERROR : Role.OK), false);
            }
        }
    }

    // ---- the canvas ----

    /**
     * The design: flat, centred and as big as fits, with its size along the edges; or in 3D, where a drag turns it. In Paint mode
     * the tools draw on it.
     */
    private class CanvasNode extends Node {
        /** Room for the size along the top and the left edge. */
        private static final int RULER_TOP = 12, RULER_LEFT = 18;
        private float drawX, drawY, cell;

        CanvasNode() {
            super(Size.fill(), Size.expand());
        }

        private boolean in3d() {
            return show3d && mode == Mode.DESIGN;
        }

        private int statusH() {
            return STATUS_H + (recipe.cropped(layout) > 0 ? 10 : 0);
        }

        private double pixel() {
            return minecraft != null ? minecraft.getWindow().getGuiScale() : 1;
        }

        /** GUI pixels per block at a zoom; a whole number of screen pixels, so every block looks the same. */
        private float cellFor(float zoom) {
            float availW = Math.max(16, width() - RULER_LEFT - 6), availH = Math.max(16, height() - statusH() - RULER_TOP - 4);
            float fit = Math.min(MAX_FIT_CELL, Math.min(availW / layout.width(), availH / layout.height()));
            return (float) (Math.max(1, Math.floor(fit * zoom * pixel())) / pixel());
        }

        /** Works out where the grid sits for the current zoom and pan; keeps the pan inside what can be seen. */
        private void place() {
            cell = cellFor(canvasZoom);
            float totalW = cell * layout.width(), totalH = cell * layout.height();
            float viewW = width() - RULER_LEFT, viewH = height() - statusH() - RULER_TOP;
            float limitX = Math.max(0, (totalW - viewW + 12) / 2), limitY = Math.max(0, (totalH - viewH + 12) / 2);
            panX = Math.max(-limitX, Math.min(limitX, panX));
            panY = Math.max(-limitY, Math.min(limitY, panY));
            drawX = snap(x() + RULER_LEFT + (viewW - totalW) / 2 + panX);
            drawY = snap(y() + RULER_TOP + (viewH - totalH) / 2 + panY);
        }

        private float snap(float v) {
            return (float) (Math.round(v * pixel()) / pixel());
        }

        @Override
        protected void draw(GuiGraphics ctx, int mouseX, int mouseY, float partialTick) {
            KitUi.cutout(ctx, x(), y(), width(), height());
            if (layout == null) return;
            int viewBottom = y() + height() - statusH();
            boolean over = hovered() && mouseY < viewBottom;
            String line = in3d() ? draw3d(ctx, mouseX, mouseY, viewBottom, over) : drawFlat(ctx, mouseX, mouseY, viewBottom, over);

            float zoom = in3d() ? view3d.zoom : canvasZoom;
            int room = width() - 12;
            if (Math.abs(zoom - 1) > 0.01f) {
                String zoomText = Math.round(zoom * 100) + "%";
                room -= font.width(zoomText) + 8;
                ctx.drawString(font, zoomText, x() + width() - 6 - font.width(zoomText), y() + height() - STATUS_H + 3, CUTOUT_TEXT, false);
            }
            ctx.drawString(font, clip(line, room), x() + 6, y() + height() - STATUS_H + 3, CUTOUT_TEXT, false);
            int cropped = recipe.cropped(layout);
            if (cropped > 0) {
                String warn = I18n.get("shapewright.surface_designer.cropped", cropped);
                ctx.drawString(font, clip(warn, width() - 12), x() + 6, y() + height() - STATUS_H - 8, CUTOUT_WARN, false);
            }
        }

        private String draw3d(GuiGraphics ctx, int mouseX, int mouseY, int viewBottom, boolean over) {
            SurfaceTiles.Skin look = skin();
            Object key = revision + "|" + skinKey;
            if (!key.equals(blocks3dKey)) {
                blocks3dKey = key;
                blocks3d = blocks(look);
            }
            view3d.setBlocks(key, blocks3d, blockFaces, st -> BlockColorCache.colorOf(st.getBlock().asItem()));
            view3d.render(ctx, x() + 1, y() + 1, width() - 2, viewBottom - y() - 1);
            Cell hit = over ? view3d.pick(mouseX, mouseY) : null;
            if (hit != null) {
                int col = hit.x() + layout.width() / 2;
                int row = recipe.surface == Surface.WALL ? layout.height() - 1 - hit.y() : hit.z() + layout.height() / 2;
                return "(" + col + ", " + row + ")  ·  " + blocks3d.get(hit).getBlock().getName().getString();
            }
            return dimensions() + "  ·  " + I18n.get("shapewright.surface_designer.hint.3d");
        }

        private String drawFlat(GuiGraphics ctx, int mouseX, int mouseY, int viewBottom, boolean over) {
            place();
            int gw = layout.width(), gh = layout.height();
            float totalW = cell * gw, totalH = cell * gh;
            int left = x() + 1, right = x() + width() - 1, top = y() + 1;

            // Zoomed in, the grid is bigger than the canvas: only the cells in view are drawn, clipped to it
            ctx.enableScissor(left, top, right, viewBottom);
            int rx0 = (int) Math.floor(drawX) - 1, ry0 = (int) Math.floor(drawY) - 1;
            int rx1 = (int) Math.ceil(drawX + totalW) + 1, ry1 = (int) Math.ceil(drawY + totalH) + 1;
            ctx.renderOutline(rx0, ry0, rx1 - rx0, ry1 - ry0, CANVAS_RIM);
            ctx.fill(rx0 + 1, ry0 + 1, rx1 - 1, ry1 - 1, CANVAS_BG);
            SurfaceTiles.draw(ctx, recipe, layout, skin(), drawX, drawY, cell, showGrid, CANVAS_CHECK, new int[]{left, top, right, viewBottom});
            drawRulers(ctx, totalW, totalH, viewBottom);

            int hx = (int) Math.floor((mouseX - drawX) / cell), hy = (int) Math.floor((mouseY - drawY) / cell);
            String line;
            if (over && hx >= 0 && hy >= 0 && hx < gw && hy < gh) {
                int px0 = Math.round(drawX + hx * cell), py0 = Math.round(drawY + hy * cell);
                int size = Math.max(2, Math.round(cell));
                ctx.renderOutline(px0, py0, size, size, CANVAS_HOVER);
                int slot = recipe.cellAt(layout, hx, hy);
                int rel = layout.relief()[hy][hx];
                line = "(" + hx + ", " + hy + ")  ·  " + (slot < 0 ? I18n.get("shapewright.surface_designer.empty")
                        : slotName(slot).getString() + "  ·  " + blockName(shownSlots()[slot]).getString());
                if (rel != 0) line += "  ·  " + I18n.get("shapewright.surface_designer.depth_layers") + " " + (rel > 0 ? "+" + rel : rel);
            } else {
                line = I18n.get(mode == Mode.PAINT ? "shapewright.surface_designer.hint.paint" : "shapewright.surface_designer.hint.design");
            }
            ctx.disableScissor();
            return line;
        }

        /** The width over the grid and the depth (a wall's height) beside it, each between two end marks. */
        private void drawRulers(GuiGraphics ctx, float totalW, float totalH, int viewBottom) {
            int x0 = Math.max(x() + 4, Math.round(drawX)), x1 = Math.min(x() + width() - 4, Math.round(drawX + totalW));
            int y0 = Math.max(y() + 4, Math.round(drawY)), y1 = Math.min(viewBottom - 2, Math.round(drawY + totalH));
            String wide = Integer.toString(layout.width()), deep = Integer.toString(layout.height());
            boolean zoomed = canvasZoom > MIN_ZOOM;
            int ly = zoomed ? y() + 2 : Math.max(y() + 2, Math.round(drawY) - 11);
            int lx = zoomed ? x() + 3 : Math.max(x() + 3, Math.round(drawX) - 4 - font.width(deep));
            int mx = (x0 + x1 - font.width(wide)) / 2, my = (y0 + y1 - 8) / 2;
            if (zoomed) {
                // Over the blocks: on a plate, so the numbers stay readable
                ctx.fill(mx - 2, ly - 1, mx + font.width(wide) + 2, ly + 9, 0xC0151822);
                ctx.fill(lx - 1, my - 1, lx + font.width(deep) + 1, my + 9, 0xC0151822);
            } else {
                int barY = ly + 4, barX = lx + font.width(deep) / 2;
                if (mx - 3 > x0) {
                    ctx.fill(x0, barY, mx - 3, barY + 1, 0x60A8ADBB);
                    ctx.fill(mx + font.width(wide) + 3, barY, x1, barY + 1, 0x60A8ADBB);
                }
                if (my - 3 > y0) {
                    ctx.fill(barX, y0, barX + 1, my - 3, 0x60A8ADBB);
                    ctx.fill(barX, my + 11, barX + 1, y1, 0x60A8ADBB);
                }
            }
            ctx.drawString(font, wide, mx, ly, CUTOUT_TEXT, false);
            ctx.drawString(font, deep, lx, my, CUTOUT_TEXT, false);
        }

        private boolean applyToolAt(double mouseX, double mouseY, int button, boolean isClick) {
            if (cell <= 0) return false;
            int gx = (int) Math.floor((mouseX - drawX) / cell), gy = (int) Math.floor((mouseY - drawY) / cell);
            if (gx < 0 || gy < 0 || gx >= layout.width() || gy >= layout.height()) return false;

            if (activeTool == Tool.PICK) {
                int picked = recipe.cellAt(layout, gx, gy);
                pressSpent = true;
                if (picked >= 0) pickBrush(picked == FloorDesigner.WEAR ? FloorDesigner.BASE : picked);
                return true;
            }
            int val = button == 1 || activeTool == Tool.ERASER
                    ? (recipe.surface == Surface.FLOOR ? FloorDesigner.BASE : FloorDesigner.EMPTY)
                    : activeBrush;
            if (activeTool == Tool.FILL) {
                if (isClick) floodFill(gx, gy, val);
                return true;
            }
            if (!strokeSnapshotTaken) {
                pushUndo(null, recipe.copy());
                strokeSnapshotTaken = true;
            }
            paintCell(gx, gy, val);
            return true;
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            strokeSnapshotTaken = false;
            pressSpent = false;
            if (mode == Mode.DESIGN || button == 2) return true; // a drag turns or pans
            place();
            return applyToolAt(mouseX, mouseY, button, true);
        }

        @Override
        public void mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
            if (in3d()) {
                view3d.yaw += (float) deltaX * 0.9f;
                view3d.pitch = Math.max(-89, Math.min(89, view3d.pitch + (float) deltaY * 0.9f));
            } else if (mode == Mode.DESIGN || button == 2) {
                panX += (float) deltaX;
                panY += (float) deltaY;
            } else if (!pressSpent && activeTool != Tool.FILL && activeTool != Tool.PICK) {
                applyToolAt(mouseX, mouseY, button, false);
            }
        }

        @Override
        public void mouseReleased(double mouseX, double mouseY, int button) {
            strokeSnapshotTaken = false;
        }

        /** The wheel zooms around the cursor, so a big floor can be inspected and painted block by block. */
        @Override
        public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
            if (layout == null || scrollY == 0) return false;
            if (in3d()) {
                view3d.zoom(scrollY);
                return true;
            }
            place();
            // The grid cell under the cursor stays under it as the zoom changes
            double gxf = (mouseX - drawX) / cell, gyf = (mouseY - drawY) / cell;
            float next = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, canvasZoom * (scrollY > 0 ? 1.25f : 0.8f)));
            if (next < MIN_ZOOM + 0.05f) next = MIN_ZOOM;
            if (next == canvasZoom) return true;
            canvasZoom = next;
            float newCell = cellFor(next);
            float viewW = width() - RULER_LEFT, viewH = height() - statusH() - RULER_TOP;
            panX = (float) (mouseX - gxf * newCell - (x() + RULER_LEFT + (viewW - newCell * layout.width()) / 2));
            panY = (float) (mouseY - gyf * newCell - (y() + RULER_TOP + (viewH - newCell * layout.height()) / 2));
            return true;
        }
    }
}
