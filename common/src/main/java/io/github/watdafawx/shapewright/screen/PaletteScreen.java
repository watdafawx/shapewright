package io.github.watdafawx.shapewright.screen;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.KitScaled;
import io.github.watdafawx.foxui.KitSprites;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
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
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import io.github.watdafawx.shapewright.palette.*;
import io.github.watdafawx.shapewright.shape.ShapeClientState;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ShapeType;
import io.github.watdafawx.shapewright.palette.PaletteSuggester.Mode;
import io.github.watdafawx.shapewright.palette.PaletteSuggester.Swatch;
import io.github.watdafawx.shapewright.utilities.ShareCode;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

import static io.github.watdafawx.shapewright.screen.Ui.choice;
import static io.github.watdafawx.shapewright.screen.Ui.w;

/**
 * Block palette: build with several blocks at once, mixed in a pattern.
 * <p>
 * Two views, switched at the top (the choice is remembered). <b>Basic</b> ({@link PaletteBasicView}): pick what you are
 * building (Castle, Modern, Medieval, Industrial, Fantasy, Natural) and choose from six generated palettes drawn as
 * miniature rooms, with locks, similar-block swaps, survival stock, undo, history, favorites, saved presets and
 * Send to Designer. <b>Advanced</b> (everything below): the tools that were here before.
 * <p>
 * Advanced, left: on/off, where the blocks come from (hotbar slots or a picked list), pattern, band width,
 * save as favorite, and a rotatable 3D preview built from the real blocks.
 * Right: suggestions (eight color strategies, rerollable), then tabs for all blocks by color,
 * saved favorites and ready-made presets.
 */
public class PaletteScreen extends BaseOwoScreen<FlowLayout> implements KitScaled {

    private static final int SLOT = 20;
    private static final int LEFT_W = 214;
    private static final int SUGGEST_COUNT_MAX = 9;
    private static final int BTN_H = 18;
    private static final int FIELD_H = 16;
    /** Text on the 3D preview's fixed dark cutout, which stays dark on both skins. */
    private static final int CUTOUT_WARN = 0xFFFF9A8A;
    /** The tint over a hotbar slot that is part of the palette (the alpha; the colour is the theme's OK colour). */
    private static final int ON_SLOT_ALPHA = 0x50000000;
    private static final KitScaleBinding SCALE = KitScaleBinding.forScreen(ShapeKit.PREFS, "palette", 600, 360);

    private enum Tab { ALL, FAVORITES, PRESETS }

    /** Basic: pick what you are building and choose from six generated palettes. Advanced: every tool (blocks, suggestions, favorites, presets). */
    private enum View { BASIC, ADVANCED }

    /** What the block grid and the suggestions may use: a {@link BlockPool.Source}, or every scanned block. */
    private enum PoolFilter {
        BUILDING(BlockPool.Source.ALL_ARCHITECTURAL, "shapewright.palette.source.all_architectural"),
        CRAFTABLE(BlockPool.Source.CRAFTABLE, "shapewright.palette.source.craftable"),
        INVENTORY(BlockPool.Source.AVAILABLE, "shapewright.palette.source.available"),
        EVERYTHING(null, "shapewright.screen.palette_pool.everything");

        final @Nullable BlockPool.Source source;
        final String nameKey;

        PoolFilter(@Nullable BlockPool.Source source, String nameKey) {
            this.source = source;
            this.nameKey = nameKey;
        }
    }

    private final Screen parent;
    /** Set when the palette is being picked for someone else: the building palette is left alone. */
    private final @Nullable Consumer<BlockPalette> use;
    private @Nullable ButtonComponent useButton;
    private BlockPalette palette;
    private boolean enabled;

    // ---- right side state ----
    private Tab tab = Tab.ALL;
    private KeepScroll listScroll; // the favorites / presets list, kept across refreshes
    private Tab listScrollTab;
    private KeepScroll leftScroll; // the left column, which scrolls when the window is short
    private final BlockGrid grid = new BlockGrid();
    private int suggestCount = 5;
    /** Suggest only blocks the search shows (when something is typed there). */
    private boolean suggestFromSearch;
    /** Picked blocks that every suggestion keeps. */
    private final Set<Item> pinned = new HashSet<>();
    private SlotsComponent slots;
    private FlowLayout fromSearchRow;
    /** Which blocks the grid and the suggestions draw from: plain building blocks by default (no TNT, ores, unbreakable blocks). */
    private PoolFilter pool = PoolFilter.BUILDING;
    /** Bumped to make the grid re-read its filter (the inventory or the scan changed). */
    private int poolRevision = 0;
    private Mode lastMode = null;
    private long rerollSeed = 0;
    private List<Item> suggestion = List.of();
    private String suggestionNote = "";

    // ---- hover preview ----
    /** A palette shown in the 3D preview while the mouse is over a preset, favorite or suggestion mode; never saved. */
    private @Nullable BlockPalette hoverPalette;
    /** What set {@link #hoverPalette}, so only that control's mouse-leave puts the active palette back. */
    private @Nullable Object hoverSource;
    private record SuggestKey(Mode mode, List<Item> start, int count, PoolFilter pool, int poolRevision,
                              String search, boolean hideCopies, Set<Item> pinned) {}
    private record SuggestResult(List<Item> items, String note) {}
    /** Un-rerolled suggestions, so hovering a mode (and clicking it) works the colours out once, not every frame. */
    private final Map<SuggestKey, SuggestResult> suggestCache = new HashMap<>();

    // ---- 3D preview camera ----
    private float yaw = -35, pitch = 25, zoom = 1;
    /** Show the Shape Generator's selected shape (built with the palette) instead of the test room. */
    private boolean showShape = false;
    private final ShapePreview shapePreview = new ShapePreview();
    {
        // A small panel: no gizmo, and zoomed in so a flat shape fills it
        shapePreview.gizmo = false;
        shapePreview.zoom = 1.6f;
    }

    // ---- Basic / Advanced ----
    private View view = PaletteGeneratorStore.get().advanced() ? View.ADVANCED : View.BASIC;
    private int builtWidth, builtHeight;
    private boolean showcasing;
    private final PaletteBasicView basic = new PaletteBasicView(new HostImpl());

    // ---- containers refreshed on change ----
    private FlowLayout root, left, suggestionRow, tabs, content, copiesRow;
    private LabelComponent status;
    private String shownStatus = "";

    public PaletteScreen(@Nullable Screen parent) {
        super(Component.translatable("shapewright.screen.palette"));
        this.parent = parent;
        this.use = null;
        this.palette = PaletteClientState.getPalette();
        this.enabled = PaletteClientState.isEnabled();
    }

    /** Picks a palette and hands it to {@code use}, with the same favorites and presets as for building. */
    public PaletteScreen(Screen parent, BlockPalette start, Consumer<BlockPalette> use) {
        super(Component.translatable("shapewright.screen.palette"));
        this.parent = parent;
        this.use = use;
        this.palette = start;
        this.enabled = true;
    }

    @Override
    public KitScaleBinding scaleBinding() {
        return SCALE;
    }

    @Override
    protected OwoUIAdapter<FlowLayout> createAdapter() {
        return OwoUIAdapter.create(this, Containers::verticalFlow);
    }

    /** A button of the kit's height, as wide as its label. */
    private static ButtonComponent btn(Component text, Consumer<ButtonComponent> press) {
        ButtonComponent b = Ui.flatBtn(text, press);
        w(b).verticalSizing(Sizing.fixed(BTN_H));
        return b;
    }

    // =========================================================================
    // Build
    // =========================================================================

    @Override
    protected void build(FlowLayout root) {
        this.root = root;
        builtWidth = width;
        builtHeight = height;
        BlockColorCache.ensureReady();
        grid.setFilter(poolRule(), List.of(pool, poolRevision));
        root.surface(Ui.backdrop());
        root.horizontalAlignment(HorizontalAlignment.CENTER).verticalAlignment(VerticalAlignment.CENTER);

        // Nearly the whole screen: the block list wants the room
        FlowLayout win = Containers.verticalFlow(Sizing.fixed(Math.max(100, width - 16)), Sizing.fixed(Math.max(100, height - 16)));
        win.surface(Ui.window()).padding(Insets.of(4, 8, 10, 10));
        win.gap(4);

        // Header: the title at the left, the code buttons and the display cog at the right
        FlowLayout top = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
        top.gap(4).verticalAlignment(VerticalAlignment.CENTER);
        top.child(Ui.label(title, Role.TEXT));
        top.child(Ui.segmented(List.of(Component.translatable("shapewright.palette.gen.mode.basic"),
                Component.translatable("shapewright.palette.gen.mode.advanced")), view.ordinal(), i -> {
            View picked = View.values()[i];
            if (picked != view) setView(picked);
        }).margins(Insets.left(8)).tooltip(Component.translatable("shapewright.palette.gen.mode.description")));
        top.child(Ui.hspace());
        top.child(w(btn(Component.translatable("shapewright.screen.copy_code"), b -> copyCode()))
                .tooltip(Component.translatable("shapewright.screen.copy_palette_code.description")));
        top.child(w(btn(Component.translatable("shapewright.screen.paste_code"), b -> pasteCode()))
                .tooltip(Component.translatable("shapewright.screen.paste_code.description")));
        top.child(Ui.cog(this, SCALE, BTN_H).margins(Insets.left(4)));
        win.child(top);

        FlowLayout body = Containers.horizontalFlow(Sizing.fill(100), Sizing.expand());
        body.gap(6);
        if (view == View.BASIC) {
            // The advanced controls are not built; the label that reads their state is gone too
            status = null;
            shownStatus = "";
            basic.build(body);
        } else {
            // The left column scrolls when the window is too short for all of it
            left = Containers.verticalFlow(Sizing.fill(100), Sizing.content());
            left.gap(4);
            left.padding(Insets.right(io.github.watdafawx.foxui.KitScrollbar.SMALL_W + 2)); // the bar draws over the content
            leftScroll = new KeepScroll(Sizing.fill(100), Sizing.fill(100), left);
            FlowLayout leftPanel = Ui.panel(Containers.verticalFlow(Sizing.fixed(LEFT_W), Sizing.fill(100)));
            leftPanel.child(leftScroll);
            body.child(leftPanel);
            body.child(buildRight());
        }
        win.child(body);

        FlowLayout bottom = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
        bottom.verticalAlignment(VerticalAlignment.CENTER);
        bottom.child(Ui.hspace());
        if (use == null) {
            bottom.child(w(Ui.primaryBtn(Component.translatable("gui.done"), b -> onClose())).sizing(Sizing.fixed(70), Sizing.fixed(BTN_H)));
        } else {
            bottom.gap(6);
            bottom.child(w(Ui.flatBtn(Component.translatable("gui.cancel"), b -> onClose())).sizing(Sizing.fixed(70), Sizing.fixed(BTN_H)));
            useButton = Ui.primaryBtn(Component.translatable("shapewright.screen.palette_use"), b -> {
                use.accept(palette);
                onClose();
            });
            bottom.child(w(useButton).sizing(Sizing.fixed(Math.max(90, font.width(Component.translatable("shapewright.screen.palette_use")) + 16)),
                    Sizing.fixed(BTN_H)));
        }
        win.child(bottom);
        root.child(win);

        if (view == View.ADVANCED) refresh();
    }

    public void showAdvanced() {
        if (view != View.ADVANCED) setView(View.ADVANCED);
    }

    /** Switches between the Basic generator and the Advanced tools, and remembers the choice. */
    private void setView(View next) {
        view = next;
        PaletteGeneratorStore.get().setAdvanced(next == View.ADVANCED);
        rebuildAll();
    }

    /** What the Basic view needs from the screen. */
    private final class HostImpl implements PaletteBasicView.Host {
        @Override public Screen screen() { return PaletteScreen.this; }
        @Override public FlowLayout root() { return root; }
        @Override public net.minecraft.client.Minecraft mc() { return minecraft; }
        @Override public net.minecraft.client.gui.Font font() { return font; }
        @Override public int screenWidth() { return width; }
        @Override public int screenHeight() { return height; }
        @Override public BlockPalette palette() { return palette; }
        @Override public boolean picking() { return use != null; }

        @Override
        public void applyPalette(BlockPalette next) {
            palette = next;
            enabled = true;
            apply();
        }

        @Override
        public void open(Screen next) {
            if (minecraft != null) minecraft.setScreen(next);
        }

        @Override
        public void useDesign(String schematic) {
            if (minecraft == null) return;
            if (parent instanceof ShapeGeneratorScreen generator) {
                generator.adoptDesignedSchematic(schematic);
                minecraft.setScreen(generator);
            } else if (parent == null) {
                ShapeGeneratorScreen.place(ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic(schematic));
                minecraft.setScreen(null);
            } else {
                // Opened from another tool (the World Editor): stay there, with the design ready for when they build
                ShapeClientState.setActive(ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic(schematic));
                basic.note(I18n.get("shapewright.palette.gen.note.design_ready", schematic));
            }
        }
    }

    /**
     * For the parent's rig tests: plays a walk through the real controls so a screenshot shows the result.
     * {@code basic}: the Basic view with a purpose chosen and its six cards. {@code advanced}: the Advanced tools with a
     * block picked and a suggestion made. {@code locked}: blocks locked on several cards and rerolled twice (the locks stay).
     * {@code similar}: blocks swapped for similar ones. {@code survival}: survival on, stock and affordability shown.
     * {@code favorites}: cards starred, a preset saved and the shelf open. Anything else is {@code basic}.
     */
    public void devShowcasePalette(String example) {
        showcasing = true;
        if ("advanced".equals(example)) {
            showAdvanced();
            // Pick a block from the grid and ask for a suggestion, as a click on the grid and on a strategy button do
            if (currentBlocks().isEmpty()) addCustom(net.minecraft.world.item.Items.STONE_BRICKS);
            rerollSeed = 0;
            suggest(Mode.ARCHITECTURAL);
            return;
        }
        if (view != View.BASIC) setView(View.BASIC);
        basic.devShowcase(example == null ? "basic" : example);
    }

    /** For the rig tests: works the picked blocks' slots and the suggestion switches as the mouse does; says what went wrong. */
    public List<String> devSlotControls() {
        List<String> wrong = new ArrayList<>();
        Item dark = net.minecraft.world.item.Items.DEEPSLATE_BRICKS, mid = net.minecraft.world.item.Items.STONE_BRICKS,
                light = net.minecraft.world.item.Items.CALCITE;
        showAdvanced();
        showcasing = true;
        palette = palette.withSource(BlockPalette.Source.CUSTOM);
        setCustom(List.of(light, dark, mid));
        java.util.function.BiConsumer<String, List<Item>> expect = (what, want) -> {
            if (!palette.custom().equals(want)) wrong.add(what + ": " + palette.custom() + " instead of " + want);
        };
        sortByLightness();
        expect.accept("sort", List.of(dark, mid, light));
        reverse();
        expect.accept("reverse", List.of(light, mid, dark));
        slots.onMouseDown(5, 5, 0);
        slots.onMouseDrag(2 * SLOT + 5, 5, 1, 0, 0);
        slots.onMouseUp(2 * SLOT + 5, 5, 0);
        expect.accept("drag", List.of(mid, dark, light));
        slots.onMouseScroll(5, 5, 1);
        expect.accept("scroll up", List.of(mid, mid, dark, light));
        slots.onMouseScroll(5, 5, -1);
        slots.onMouseScroll(5, 5, -1);
        expect.accept("scroll down", List.of(mid, dark, light));
        slots.onMouseDown(SLOT + 5, 5, 0);
        slots.onMouseUp(SLOT + 5, 5, 0);
        expect.accept("click", List.of(mid, light));
        slots.onMouseDown(SLOT + 5, 5, 1);
        for (Mode mode : Mode.values()) {
            for (int seed = 0; seed < 3; seed++) {
                if (!suggestionFor(mode, seed).items().contains(light)) wrong.add(mode + " dropped the pinned block");
            }
        }
        suggestFromSearch = true;
        grid.setSearch("terracotta");
        List<Item> found = suggestionFor(Mode.SIMILAR, 0).items();
        if (found.size() < 4) wrong.add("only " + found.size() + " blocks from the search");
        for (Item item : found) {
            if (item != mid && item != light && !BuiltInRegistries.ITEM.getKey(item).getPath().contains("terracotta")) {
                wrong.add(item + " is not in the search");
            }
        }
        fillFromSearch();
        suggest(Mode.SIMILAR);
        return wrong;
    }

    /** For the rig tests: shows these blocks in the Advanced view's 3D room. */
    public void devShowBlocks(List<Item> blocks) {
        showAdvanced();
        showcasing = true;
        palette = palette.withSource(BlockPalette.Source.CUSTOM).withPattern(PalettePattern.LAYERS).withBand(2);
        setCustom(blocks);
    }

    public String[] devSendToDesigner() {
        return basic.sendToDesigner(0);
    }

    private FlowLayout buildRight() {
        FlowLayout right = Ui.panel(Containers.verticalFlow(Sizing.expand(), Sizing.fill(100)));
        right.gap(5);

        // Search, pool filter, rescan on one row; Hide copies and the status sit on the tabs row below
        FlowLayout searchRow = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
        searchRow.gap(6).verticalAlignment(VerticalAlignment.CENTER);
        TextBoxComponent search = Ui.textBox(Sizing.fixed(150));
        w(search).verticalSizing(Sizing.fixed(FIELD_H));
        search.setHint(Component.translatable("shapewright.screen.palette_search"));
        search.setMaxLength(100);
        Ui.clearOnRightClick(search);
        search.text(grid.search());
        search.onChanged().subscribe(s -> {
            grid.setSearch(s);
            if (tab != Tab.ALL) { tab = Tab.ALL; refresh(); }
        });
        searchRow.child(w(search));
        searchRow.child(w(choice(this, root, I18n.get(pool.nameKey), List.of(PoolFilter.values()), f -> I18n.get(f.nameKey),
                f -> { pool = f; applyPool(); }, this::rebuildAll))
                .sizing(Sizing.fixed(104), Sizing.fixed(FIELD_H))
                .tooltip(Component.translatable("shapewright.screen.palette_pool.description")));
        copiesRow = tickRow(this::flipCopies);
        fillCopies();
        fromSearchRow = tickRow(this::flipFromSearch);
        fromSearchRow.tooltip(Component.translatable("shapewright.screen.palette_from_search.description"));
        fillFromSearch();
        searchRow.child(w(btn(Component.translatable("shapewright.screen.palette_rescan"), b -> { BlockColorCache.scan(); poolRevision++; applyPool(); }))
                .tooltip(Component.translatable("shapewright.screen.palette_rescan.description")));
        status = Ui.muted(Component.empty());
        right.child(searchRow);

        // Suggestion strategies: an even 3-column grid (every button the same width), so none is left alone on a line
        Mode[] all = Mode.values();
        int perRow = 3;
        FlowLayout modes = Containers.verticalFlow(Sizing.fill(100), Sizing.content());
        modes.gap(3);
        for (int start = 0; start < all.length; start += perRow) {
            FlowLayout line = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
            line.gap(3);
            for (int i = start; i < start + perRow; i++) {
                if (i >= all.length) {
                    line.child(Containers.horizontalFlow(Sizing.fill(32), Sizing.fixed(BTN_H))); // keeps the last row's cells the same width
                    continue;
                }
                Mode mode = all[i];
                io.wispforest.owo.ui.core.Component modeButton = w(btn(Component.translatable(mode.getNameKey()), b -> {
                    rerollSeed = 0;
                    suggest(mode);
                })).horizontalSizing(Sizing.fill(32)).tooltip(Component.translatable(mode.getNameKey() + ".description"));
                modeButton.mouseEnter().subscribe(() -> previewSuggestion(mode));
                modeButton.mouseLeave().subscribe(() -> endHover(mode));
                line.child(modeButton);
            }
            modes.child(line);
        }
        right.child(modes);

        suggestionRow = Containers.ltrTextFlow(Sizing.fill(100), Sizing.content());
        suggestionRow.gap(4);
        right.child(suggestionRow);

        tabs = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
        tabs.gap(3).margins(Insets.top(4)).verticalAlignment(VerticalAlignment.CENTER);
        right.child(tabs);

        content = Containers.verticalFlow(Sizing.fill(100), Sizing.expand());
        right.child(content);
        return right;
    }

    /** A row for a tick box and its label; a click anywhere on it flips the box. */
    private static FlowLayout tickRow(Runnable flip) {
        FlowLayout row = Containers.horizontalFlow(Sizing.content(), Sizing.fixed(BTN_H));
        row.gap(4).verticalAlignment(VerticalAlignment.CENTER);
        row.mouseDown().subscribe((x, y, button) -> {
            if (button != 0) return false;
            flip.run();
            return true;
        });
        return row;
    }

    private void fillFromSearch() {
        fromSearchRow.clearChildren();
        fromSearchRow.child(Ui.tickBox(suggestFromSearch, this::flipFromSearch));
        fromSearchRow.child(Ui.label(Component.translatable("shapewright.screen.palette_from_search"), Role.TEXT));
    }

    private void flipFromSearch() {
        suggestFromSearch = !suggestFromSearch;
        fillFromSearch();
    }

    /** The "Hide copies" tick box and its label, redrawn after each flip (the box takes its state at construction). */
    private void fillCopies() {
        copiesRow.clearChildren();
        copiesRow.child(Ui.tickBox(grid.hideCopies(), this::flipCopies));
        copiesRow.child(Ui.label(Component.translatable("shapewright.screen.palette_hide_copies"), Role.TEXT));
    }

    private void flipCopies() {
        grid.toggleHideCopies();
        fillCopies();
    }

    /** Rebuilds everything that depends on the palette, the suggestion or the tab. */
    private void refresh() {
        hoverPalette = null; // rows are rebuilt below and will not report the mouse leaving
        hoverSource = null;
        if (view == View.BASIC) {
            basic.refresh();
            return;
        }
        fillLeft();
        fillSuggestion();
        fillTabs();
        fillContent();
    }

    // =========================================================================
    // Left: on/off, source, blocks, pattern, preview
    // =========================================================================

    /** The 3D preview's height: what is left of the window after the other controls, within reason. */
    private int previewHeight() {
        return Math.max(70, Math.min(210, height - 310));
    }

    private void fillLeft() {
        double keepScroll = leftScroll != null ? leftScroll.offset() : 0;
        left.clearChildren();
        int inner = LEFT_W - 12 - 10;
        if (use == null) left.child(settingRow("shapewright.screen.palette_enabled", Ui.toggleSwitch(enabled, () -> {
            enabled = !enabled;
            apply();
            refresh();
        })));
        left.child(settingRow("shapewright.screen.palette_source", w(choice(this, root, I18n.get(palette.source().getNameKey()),
                List.of(BlockPalette.Source.values()), s -> I18n.get(s.getNameKey()),
                s -> { palette = palette.withSource(s); apply(); }, this::refresh))
                .sizing(Sizing.fixed(104), Sizing.fixed(BTN_H)).tooltip(Component.translatable("shapewright.screen.palette_source.description"))));

        slots = new SlotsComponent();
        left.child(slots);
        if (palette.source() == BlockPalette.Source.HOTBAR) {
            left.child(Ui.muted(Component.translatable("shapewright.screen.palette_hotbar_hint")).maxWidth(inner));
        } else {
            if (palette.custom().isEmpty()) {
                left.child(Ui.muted(Component.translatable("shapewright.screen.palette_custom_hint")).maxWidth(inner));
            }
            FlowLayout buttons = Containers.horizontalFlow(Sizing.content(), Sizing.content());
            buttons.gap(4);
            buttons.child(w(btn(Component.translatable("shapewright.screen.palette_add_held"), b -> addHeld())));
            buttons.child(w(btn(Component.translatable("shapewright.screen.palette_clear"), b -> {
                pinned.clear();
                palette = palette.withCustom(List.of());
                apply();
                refresh();
            })));
            buttons.child(w(btn(Component.literal("\u2195"), b -> sortByLightness())).horizontalSizing(Sizing.fixed(BTN_H))
                    .tooltip(Component.translatable("shapewright.screen.palette_sort_lightness.description")));
            buttons.child(w(btn(Component.literal("\u21C4"), b -> reverse())).horizontalSizing(Sizing.fixed(BTN_H))
                    .tooltip(Component.translatable("shapewright.screen.palette_reverse.description")));
            left.child(buttons);
        }

        left.child(settingRow("shapewright.screen.palette_pattern", w(choice(this, root, I18n.get(palette.pattern().getNameKey()),
                List.of(PalettePattern.values()), p -> I18n.get(p.getNameKey()),
                p -> { palette = palette.withPattern(p); apply(); }, this::refresh))
                .sizing(Sizing.fixed(104), Sizing.fixed(BTN_H)).tooltip(Component.translatable("shapewright.screen.palette_pattern.description"))));
        left.child(settingRow("shapewright.screen.palette_band", bandField()));
        left.child(w(btn(Component.translatable("shapewright.screen.palette_save_favorite"), b -> saveFavorite()))
                .horizontalSizing(Sizing.fill(100))
                .tooltip(Component.translatable("shapewright.screen.palette_save_favorite.description")));

        left.child(Ui.muted(Component.translatable("shapewright.screen.palette_preview")).maxWidth(inner).margins(Insets.top(4)));
        left.child(w(btn(Component.translatable(showShape
                        ? "shapewright.screen.palette_scene_shape" : "shapewright.screen.palette_scene_room"),
                b -> { showShape = !showShape; fillLeft(); }))
                .horizontalSizing(Sizing.fill(100))
                .tooltip(Component.translatable("shapewright.screen.palette_scene.description")));
        left.child(new PreviewComponent().sizing(Sizing.fill(100), Sizing.fixed(previewHeight())));
        if (!enabled) left.child(Ui.label(Component.translatable("shapewright.screen.palette_off_hint"), Role.ACCENT).maxWidth(inner));
        leftScroll.restore(keepScroll);
    }

    /** A label at the left, the control at the right; a long label wraps instead of being cut. */
    private FlowLayout settingRow(String labelKey, io.wispforest.owo.ui.core.Component control) {
        FlowLayout row = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
        row.verticalAlignment(VerticalAlignment.CENTER);
        row.child(Ui.label(Component.translatable(labelKey), Role.TEXT).horizontalSizing(Sizing.expand()).margins(Insets.right(4)));
        row.child(control);
        return row;
    }

    private io.wispforest.owo.ui.core.Component bandField() {
        // 1 to 64 blocks per band (BlockPalette clamps the same way); Shift steps by 5
        return Ui.stepper(palette.band(), 1, 5, 1, 64, v -> {
            palette = palette.withBand(v);
            apply();
        });
    }

    // =========================================================================
    // Right: suggestion, tabs, content
    // =========================================================================

    private void fillSuggestion() {
        suggestionRow.clearChildren();
        suggestionRow.child(Ui.stepper(suggestCount, 1, 1, 2, SUGGEST_COUNT_MAX, v -> suggestCount = v));
        suggestionRow.child(Ui.muted(Component.translatable("shapewright.screen.suggest.blocks")).margins(Insets.top(4)));
        ButtonComponent reroll = btn(Component.translatable("shapewright.screen.palette_reroll"), b -> {
            rerollSeed = (rerollSeed * 31 + System.nanoTime()) | 1;
            if (lastMode != null) suggest(lastMode);
        });
        reroll.active(lastMode != null);
        suggestionRow.child(w(reroll).tooltip(Component.translatable("shapewright.screen.palette_reroll.description")));
        suggestionRow.child(fromSearchRow);
        if (suggestion.isEmpty()) {
            suggestionRow.child(Ui.muted(Component.literal(suggestionNote.isEmpty() ? I18n.get("shapewright.screen.suggest.hint") : suggestionNote))
                    .margins(Insets.top(4)));
        } else {
            // Clicking a suggested block adds just that one
            suggestionRow.child(new SwatchesComponent(suggestion, i -> addCustom(suggestion.get(i))));
            suggestionRow.child(w(btn(Component.translatable("shapewright.screen.palette_use_suggestion"), b -> {
                palette = palette.withSource(BlockPalette.Source.CUSTOM).withCustom(keepWeights(suggestion));
                enabled = true;
                apply();
                refresh();
            })));
        }
    }

    private void fillTabs() {
        tabs.clearChildren();
        List<Component> labels = new ArrayList<>();
        for (Tab t : Tab.values()) {
            String text = I18n.get("shapewright.screen.palette_tab." + t.name().toLowerCase());
            if (t == Tab.FAVORITES) text += " (" + PaletteClientState.getFavorites().size() + ")";
            if (t == Tab.PRESETS) text += " (" + PalettePresets.get().size() + ")";
            labels.add(Component.literal(text));
        }
        tabs.child(Ui.segmented(labels, tab.ordinal(), i -> {
            Tab picked = Tab.values()[i];
            if (tab != picked) { tab = picked; refresh(); }
        }));
        if (tab == Tab.PRESETS) {
            tabs.child(w(btn(Component.translatable("shapewright.screen.palette_reload_presets"), b -> {
                PalettePresets.reload();
                refresh();
            })).margins(Insets.left(8)).tooltip(Component.translatable("shapewright.screen.palette_reload_presets.description")));
        }
        tabs.child(Ui.hspace());
        tabs.child(copiesRow);
        tabs.child(status.margins(Insets.left(2)));
    }

    private void fillContent() {
        double keepScroll = listScroll != null && listScrollTab == tab ? listScroll.offset() : 0;
        listScroll = null;
        content.clearChildren();
        switch (tab) {
            case ALL -> content.child(new GridComponent().sizing(Sizing.fill(100), Sizing.fill(100)));
            case FAVORITES -> {
                FlowLayout list = Containers.verticalFlow(Sizing.fill(100), Sizing.content());
                list.gap(2);
                List<PaletteClientState.Favorite> favorites = PaletteClientState.getFavorites();
                if (favorites.isEmpty()) list.child(Ui.muted(Component.translatable("shapewright.screen.palette_no_favorites")).maxWidth(260));
                for (PaletteClientState.Favorite f : favorites) {
                    list.child(paletteRow(f.name(), f.palette().custom(), f.palette(), () -> load(f.palette()), () -> {
                        PaletteClientState.deleteFavorite(f.name());
                        refresh();
                    }));
                }
                listScroll = new KeepScroll(Sizing.fill(100), Sizing.fill(100), list);
                listScrollTab = tab;
                content.child(listScroll);
                listScroll.restore(keepScroll);
            }
            case PRESETS -> {
                FlowLayout list = Containers.verticalFlow(Sizing.fill(100), Sizing.content());
                list.gap(2);
                for (PalettePresets.Preset p : PalettePresets.get()) {
                    list.child(paletteRow(p.name(), p.blocks(), null, () -> load(p.toPalette(palette)), null));
                }
                listScroll = new KeepScroll(Sizing.fill(100), Sizing.fill(100), list);
                listScrollTab = tab;
                content.child(listScroll);
                listScroll.restore(keepScroll);
            }
        }
    }

    /**
     * A favorite or preset: its name and blocks; click loads it, and the mouse over it previews it.
     *
     * @param shown what the preview shows while hovered; null builds it from the blocks with the current palette's settings
     */
    private FlowLayout paletteRow(String name, List<Item> blocks, @Nullable BlockPalette shown, Runnable load, @Nullable Runnable delete) {
        FlowLayout row = Containers.horizontalFlow(Sizing.fill(100), Sizing.fixed(SLOT + 2));
        row.gap(6).verticalAlignment(VerticalAlignment.CENTER).padding(Insets.horizontal(4));
        boolean[] hot = {false};
        row.surface((ctx, c) -> KitUi.row(ctx, c.x(), c.y(), c.width(), c.height(), hot[0], false));
        row.mouseEnter().subscribe(() -> {
            hot[0] = true;
            startHover(row, shown != null ? shown : palette.withSource(BlockPalette.Source.CUSTOM).withCustom(blocks));
        });
        row.mouseLeave().subscribe(() -> {
            hot[0] = false;
            endHover(row);
        });
        row.mouseDown().subscribe((x, y, button) -> {
            if (button != 0) return false;
            hoverPalette = null; // the row is about to be rebuilt and will not see the mouse leave
            hoverSource = null;
            load.run();
            return true;
        });
        LabelComponent label = Ui.label(Component.literal(name), Role.TEXT);
        label.horizontalSizing(Sizing.fixed(130));
        row.child(label);
        row.child(new SwatchesComponent(blocks, null));
        if (delete != null) {
            row.child(Ui.hspace());
            row.child(w(Ui.iconBtn(KitSprites.Icon.CLEAR, Component.translatable("shapewright.screen.palette_delete_favorite"),
                    b -> delete.run())));
        }
        return row;
    }

    // =========================================================================
    // Actions
    // =========================================================================

    private void apply() {
        if (use != null || showcasing) return;
        PaletteClientState.setPalette(palette);
        PaletteClientState.setEnabled(enabled);
    }

    private void addHeld() {
        if (minecraft == null || minecraft.player == null) return;
        Item held = minecraft.player.getMainHandItem().getItem();
        if (held instanceof BlockItem) addCustom(held);
    }

    private void addCustom(Item item) {
        List<Item> custom = new ArrayList<>(palette.source() == BlockPalette.Source.CUSTOM ? palette.custom() : List.of());
        if (custom.size() >= BlockPalette.MAX_CUSTOM) return;
        custom.add(item);
        palette = palette.withSource(BlockPalette.Source.CUSTOM).withCustom(custom);
        apply();
        fillLeft();
    }

    /** Puts the picked blocks in this order (or changes which there are) and redraws them. */
    private void setCustom(List<Item> custom) {
        pinned.retainAll(custom);
        palette = palette.withCustom(custom);
        apply();
        fillLeft();
    }

    private void sortByLightness() {
        List<Item> custom = new ArrayList<>(palette.custom());
        custom.sort(Comparator.comparingDouble(i -> PaletteSuggester.lab(BlockColorCache.colorOf(i))[0]));
        setCustom(custom);
    }

    private void reverse() {
        setCustom(palette.custom().reversed());
    }

    /** A suggestion with its pinned blocks as many times as they were picked, while there is room. */
    private List<Item> keepWeights(List<Item> blocks) {
        List<Item> out = new ArrayList<>();
        int room = BlockPalette.MAX_CUSTOM - blocks.size();
        for (Item item : blocks) {
            int extra = pinnedNow().contains(item) ? Math.min(room, Collections.frequency(palette.custom(), item) - 1) : 0;
            for (int i = 0; i <= extra; i++) out.add(item);
            room -= extra;
        }
        return out;
    }

    /** The pins that count: hotbar slots have none. */
    private Set<Item> pinnedNow() {
        return palette.source() == BlockPalette.Source.CUSTOM ? Set.copyOf(pinned) : Set.of();
    }

    private void load(BlockPalette p) {
        pinned.retainAll(p.custom());
        hoverPalette = null;
        hoverSource = null;
        palette = p;
        enabled = true;
        apply();
        refresh();
    }

    private void saveFavorite() {
        List<Item> blocks = currentBlocks();
        if (blocks.isEmpty()) return;
        // Name after the first two blocks, plus how many more
        String name = blocks.getFirst().getDescription().getString()
                + (blocks.size() > 1 ? " + " + blocks.get(1).getDescription().getString() : "")
                + (blocks.size() > 2 ? " +" + (blocks.size() - 2) : "");
        // A hotbar palette is saved as the blocks it holds right now
        PaletteClientState.saveFavorite(name, palette.withSource(BlockPalette.Source.CUSTOM).withCustom(blocks));
        tab = Tab.FAVORITES;
        refresh();
    }

    private void copyCode() {
        if (minecraft == null) return;
        // Basic copies the selected card; Advanced the palette's blocks
        List<Item> copied = view == View.BASIC ? basic.selectedBlocks() : currentBlocks();
        minecraft.keyboardHandler.setClipboard(ShareCode.encode(ShareCode.PALETTE,
                PaletteClientState.toJson(palette.withSource(BlockPalette.Source.CUSTOM).withCustom(copied))));
        if (minecraft.player != null) minecraft.player.displayClientMessage(Component.translatable("shapewright.message.code_copied"), true);
    }

    private void pasteCode() {
        if (minecraft == null) return;
        var json = ShareCode.decode(ShareCode.PALETTE, minecraft.keyboardHandler.getClipboard());
        try {
            if (json == null) throw new IllegalArgumentException();
            load(PaletteClientState.fromJson(json));
            if (view == View.BASIC) basic.note(I18n.get("shapewright.palette.gen.note.pasted"));
        } catch (RuntimeException e) {
            if (minecraft.player != null) minecraft.player.displayClientMessage(Component.translatable("shapewright.message.code_invalid"), true);
        }
    }

    /** Runs a strategy from the palette's blocks (or the held block when it has none). */
    private void suggest(Mode mode) {
        lastMode = mode;
        SuggestResult result = suggestionFor(mode, rerollSeed);
        suggestion = result.items();
        suggestionNote = result.note();
        fillSuggestion();
    }

    /** The blocks a strategy starts from: the palette's, or the held block when it has none. */
    private List<Swatch> suggestionStart() {
        Map<Item, Integer> colors = BlockColorCache.colors();
        List<Swatch> start = new ArrayList<>();
        for (Item item : currentBlocks()) {
            Integer rgb = colors.get(item);
            if (rgb != null) start.add(swatch(item, rgb));
        }
        if (start.isEmpty() && minecraft != null && minecraft.player != null) {
            Item held = minecraft.player.getMainHandItem().getItem();
            if (colors.containsKey(held)) start.add(swatch(held, colors.get(held)));
        }
        return start;
    }

    /**
     * What a strategy gives. A plain run (no reroll) is kept per mode, starting blocks, count and pool, so it
     * is worked out once however long the mouse rests on the button.
     */
    private SuggestResult suggestionFor(Mode mode, long seed) {
        List<Swatch> start = suggestionStart();
        boolean searched = suggestFromSearch && !grid.search().isBlank();
        SuggestKey key = null;
        if (seed == 0 && !BlockColorCache.isScanning()) {
            List<Item> startItems = new ArrayList<>();
            for (Swatch w : start) BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(w.id())).ifPresent(startItems::add);
            key = new SuggestKey(mode, startItems, suggestCount, pool, poolRevision,
                    searched ? grid.search() : "", searched && grid.hideCopies(), pinnedNow());
            SuggestResult cached = suggestCache.get(key);
            if (cached != null) return cached;
        }
        // Suggestions never offer copies of the same block, nor blocks outside the chosen pool
        List<Swatch> all = new ArrayList<>();
        Predicate<Item> rule = poolRule();
        if (searched) {
            for (Item item : grid.items()) all.add(swatch(item, BlockColorCache.colorOf(item)));
        } else {
            BlockColorCache.distinctColors().forEach((item, rgb) -> {
                if (rule == null || rule.test(item)) all.add(swatch(item, rgb));
            });
        }
        if (all.isEmpty() || start.isEmpty() && mode != Mode.SURPRISE) {
            return new SuggestResult(List.of(), I18n.get(all.isEmpty()
                    ? searched ? "shapewright.screen.palette_no_match" : "shapewright.screen.palette_scanning"
                    : "shapewright.screen.suggest.need_seed"));
        }
        if (start.isEmpty()) start.add(all.getFirst());
        List<Item> out = new ArrayList<>();
        Set<String> keep = new HashSet<>();
        for (Item item : pinnedNow()) keep.add(BuiltInRegistries.ITEM.getKey(item).toString());
        for (Swatch w : PaletteSuggester.suggest(mode, start, all, suggestCount, seed, keep)) {
            BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(w.id())).ifPresent(out::add);
        }
        SuggestResult result = new SuggestResult(out, "");
        if (key != null && !out.isEmpty()) {
            if (suggestCache.size() > 64) suggestCache.clear();
            suggestCache.put(key, result);
        }
        return result;
    }

    // ---- hover preview: the preview shows what a click would load, until the mouse leaves ----

    private void startHover(Object source, BlockPalette shown) {
        hoverSource = source;
        hoverPalette = shown;
    }

    private void endHover(Object source) {
        if (hoverSource != source) return;
        hoverSource = null;
        hoverPalette = null;
    }

    /** Shows what a strategy would suggest from the current blocks; nothing when it has no result yet. */
    private void previewSuggestion(Mode mode) {
        SuggestResult result = suggestionFor(mode, 0);
        if (result.items().isEmpty()) {
            endHover(mode);
            return;
        }
        startHover(mode, palette.withSource(BlockPalette.Source.CUSTOM).withCustom(result.items()));
    }

    /** The palette the 3D preview draws: the one under the mouse, else the one being edited. */
    private BlockPalette shownPalette() {
        return hoverPalette != null ? hoverPalette : palette;
    }

    private List<Item> shownBlocks() {
        BlockPalette hover = hoverPalette;
        if (hover == null) return currentBlocks();
        return minecraft != null && minecraft.player != null ? hover.resolve(minecraft.player) : hover.custom();
    }

    /** The rule of the chosen pool for one block, or null when every block counts. Lights are included. */
    private @Nullable Predicate<Item> poolRule() {
        if (pool.source == null) return null;
        Predicate<Item> allowed = BlockPool.allowed(pool.source, minecraft != null ? minecraft.player : null);
        return item -> BlockPool.isArchitectural(BlockPool.traitsOf(item)) && (allowed == null || allowed.test(item));
    }

    /** Draws the screen again (a control's label changed). */
    @Override
    protected void init() {
        super.init();
        if (root != null && (builtWidth != width || builtHeight != height)) rebuildAll();
    }

    private void rebuildAll() {
        hoverPalette = null;
        hoverSource = null;
        root.clearChildren();
        build(root);
    }

    /** Points the grid at the chosen pool and drops a suggestion made from another one. */
    private void applyPool() {
        poolRevision++;
        grid.setFilter(poolRule(), List.of(pool, poolRevision));
        suggestCache.clear();
        suggestion = List.of();
        suggestionNote = "";
    }

    private static Swatch swatch(Item item, int rgb) {
        return new Swatch(BuiltInRegistries.ITEM.getKey(item).toString(), rgb, BlockColorCache.roughnessOf(item));
    }

    private List<Item> currentBlocks() {
        return minecraft != null && minecraft.player != null ? palette.resolve(minecraft.player) : palette.custom();
    }

    @Override
    public void render(net.minecraft.client.gui.GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // Only touch the label when its text changes (each change re-lays out the screen)
        String text = BlockColorCache.isScanning() ? I18n.get("shapewright.screen.palette_scanning")
                : I18n.get("shapewright.screen.palette_block_count", grid.items().size());
        if (status != null && !text.equals(shownStatus)) { shownStatus = text; status.text(Component.literal(text)); }
        if (useButton != null) useButton.active(!currentBlocks().isEmpty());
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public void tick() {
        super.tick();
        if (view == View.BASIC) {
            basic.tick();
            return;
        }
        grid.warm();
    }

    @Override
    public void onClose() {
        apply();
        if (minecraft != null) minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // =========================================================================
    // Components
    // =========================================================================

    /** A component that shows the block under the mouse as an item tooltip. */
    private abstract static class ItemTooltips extends BaseComponent {
        protected @Nullable Item hoveredItem;

        @Override
        public boolean shouldDrawTooltip(double mouseX, double mouseY) {
            return hoveredItem != null && isInBoundingBox(mouseX, mouseY);
        }

        @Override
        public void drawTooltip(OwoUIDrawContext context, int mouseX, int mouseY, float partialTicks, float delta) {
            if (hoveredItem != null) context.renderTooltip(net.minecraft.client.Minecraft.getInstance().font, new ItemStack(hoveredItem), mouseX, mouseY);
        }

        protected boolean over(int mouseX, int mouseY, int sx, int sy) {
            return mouseX >= sx && mouseX < sx + SLOT - 2 && mouseY >= sy && mouseY < sy + SLOT - 2;
        }
    }

    /** Hotbar slots to toggle, or the picked blocks (click: remove, drag: move, right-click: pin, scroll: weight). */
    private class SlotsComponent extends ItemTooltips {
        private static final int PER_ROW = 8;
        /** The block being dragged, or -1, and whether it left its slot (else letting go removes it). */
        private int dragged = -1;
        private boolean moved;

        SlotsComponent() {
            int rows = palette.source() == BlockPalette.Source.HOTBAR ? 1 : Math.max(1, (palette.custom().size() + PER_ROW - 1) / PER_ROW);
            int cols = palette.source() == BlockPalette.Source.HOTBAR ? Inventory.getSelectionSize() : PER_ROW;
            sizing(Sizing.fixed(cols * SLOT), Sizing.fixed(rows * SLOT));
        }

        @Override
        public void draw(OwoUIDrawContext g, int mouseX, int mouseY, float partialTicks, float delta) {
            hoveredItem = null;
            if (palette.source() == BlockPalette.Source.HOTBAR) {
                for (int slot = 0; slot < Inventory.getSelectionSize(); slot++) {
                    int sx = x + slot * SLOT;
                    boolean on = palette.hasHotbarSlot(slot);
                    KitSprites.drawSlot(g, KitTheme.get(), sx, y);
                    // A slot in use: AE2's selection blue washed over the slot and ringed, as a picked tile
                    if (on) g.fill(sx + 1, y + 1, sx + SLOT - 3, y + SLOT - 3, (KitUi.selectionFill() & 0xFFFFFF) | ON_SLOT_ALPHA);
                    if (on) KitUi.tileRing(g, sx, y, SLOT - 2, SLOT - 2, true, false);
                    ItemStack stack = minecraft != null && minecraft.player != null ? minecraft.player.getInventory().getItem(slot) : ItemStack.EMPTY;
                    g.renderItem(stack, sx + 1, y + 1);
                    if (over(mouseX, mouseY, sx, y) && !stack.isEmpty()) hoveredItem = stack.getItem();
                }
            } else {
                List<Item> custom = palette.custom();
                for (int i = 0; i < Math.max(custom.size(), 1); i++) {
                    int sx = x + (i % PER_ROW) * SLOT, sy = y + (i / PER_ROW) * SLOT;
                    KitSprites.drawSlot(g, KitTheme.get(), sx, sy);
                    if (i < custom.size()) {
                        if (pinned.contains(custom.get(i))) {
                            g.fill(sx + 1, sy + 1, sx + SLOT - 3, sy + SLOT - 3, (KitUi.selectionFill() & 0xFFFFFF) | ON_SLOT_ALPHA);
                            KitUi.tileRing(g, sx, sy, SLOT - 2, SLOT - 2, true, false);
                        }
                        g.renderItem(new ItemStack(custom.get(i)), sx + 1, sy + 1);
                        if (over(mouseX, mouseY, sx, sy)) hoveredItem = custom.get(i);
                    }
                }
            }
        }

        @Override
        public void drawTooltip(OwoUIDrawContext context, int mouseX, int mouseY, float partialTicks, float delta) {
            if (hoveredItem == null || palette.source() == BlockPalette.Source.HOTBAR) {
                super.drawTooltip(context, mouseX, mouseY, partialTicks, delta);
                return;
            }
            List<Component> lines = new ArrayList<>();
            lines.add(new ItemStack(hoveredItem).getHoverName());
            for (String line : I18n.get("shapewright.screen.palette_slot_controls").split("\n")) {
                lines.add(Component.literal(line).withStyle(net.minecraft.ChatFormatting.GRAY));
            }
            context.renderComponentTooltip(font, lines, mouseX, mouseY);
        }

        /** The picked block at a point of this component, or -1. */
        private int slotAt(double mouseX, double mouseY) {
            if (mouseX < 0 || mouseY < 0 || mouseX >= PER_ROW * SLOT || palette.source() == BlockPalette.Source.HOTBAR) return -1;
            int i = (int) mouseY / SLOT * PER_ROW + (int) mouseX / SLOT;
            return i < palette.custom().size() ? i : -1;
        }

        @Override
        public boolean canFocus(FocusSource source) {
            return source == FocusSource.MOUSE_CLICK; // drags only reach a focused component
        }

        @Override
        public boolean onMouseDown(double mouseX, double mouseY, int button) {
            if (palette.source() == BlockPalette.Source.HOTBAR) {
                int col = (int) mouseX / SLOT;
                if (col < 0 || col >= Inventory.getSelectionSize()) return false;
                palette = palette.withHotbarSlots(palette.hotbarSlots() ^ (1 << col));
                apply();
                return true;
            }
            int i = slotAt(mouseX, mouseY);
            if (i < 0) return false;
            if (button == 1) {
                Item item = palette.custom().get(i);
                if (!pinned.remove(item)) pinned.add(item);
            } else if (button == 0) {
                dragged = i;
                moved = false;
            }
            return button <= 1;
        }

        @Override
        public boolean onMouseDrag(double mouseX, double mouseY, double deltaX, double deltaY, int button) {
            if (dragged < 0) return false;
            int to = slotAt(mouseX, mouseY);
            if (to == dragged) return true;
            moved = true;
            if (to < 0) return true;
            List<Item> custom = new ArrayList<>(palette.custom());
            custom.add(to, custom.remove(dragged));
            palette = palette.withCustom(custom); // not through setCustom, which makes new slots and would end the drag
            apply();
            dragged = to;
            return true;
        }

        @Override
        public boolean onMouseUp(double mouseX, double mouseY, int button) {
            if (dragged < 0 || button != 0) return false;
            int i = dragged;
            dragged = -1;
            if (moved) return true;
            List<Item> custom = new ArrayList<>(palette.custom());
            custom.remove(i);
            setCustom(custom);
            return true;
        }

        /** Once more or once less of a block; the last one stays (a click removes it). */
        @Override
        public boolean onMouseScroll(double mouseX, double mouseY, double amount) {
            int i = slotAt(mouseX, mouseY);
            if (i < 0 || dragged >= 0) return false;
            List<Item> custom = new ArrayList<>(palette.custom());
            if (amount > 0 && custom.size() < BlockPalette.MAX_CUSTOM) custom.add(i, custom.get(i));
            else if (amount < 0 && Collections.frequency(custom, custom.get(i)) > 1) custom.remove(i);
            else return true;
            setCustom(custom);
            return true;
        }
    }

    /** A row of blocks on their colors; optionally clickable. */
    private class SwatchesComponent extends ItemTooltips {
        private final List<Item> items;
        private final @Nullable IntConsumer click;

        SwatchesComponent(List<Item> items, @Nullable IntConsumer click) {
            this.items = items;
            this.click = click;
            sizing(Sizing.fixed(Math.max(1, items.size()) * SLOT), Sizing.fixed(SLOT));
        }

        @Override
        public void draw(OwoUIDrawContext g, int mouseX, int mouseY, float partialTicks, float delta) {
            hoveredItem = null;
            for (int i = 0; i < items.size(); i++) {
                int sx = x + i * SLOT;
                g.fill(sx, y, sx + SLOT - 2, y + SLOT - 2, 0xFF000000 | BlockColorCache.colorOf(items.get(i)));
                g.renderItem(new ItemStack(items.get(i)), sx + 1, y + 1);
                if (over(mouseX, mouseY, sx, y)) hoveredItem = items.get(i);
            }
        }

        @Override
        public boolean onMouseDown(double mouseX, double mouseY, int button) {
            int i = (int) mouseX / SLOT;
            if (click == null || i < 0 || i >= items.size()) return false;
            click.accept(i);
            return true;
        }
    }

    /** Every block, sorted by color; click adds one to the picked blocks. */
    private class GridComponent extends ItemTooltips {
        @Override
        public void draw(OwoUIDrawContext g, int mouseX, int mouseY, float partialTicks, float delta) {
            hoveredItem = grid.render(g, font, x, y, width, height, mouseX, mouseY,
                    I18n.get(BlockColorCache.isScanning() ? "shapewright.screen.palette_scanning" : "shapewright.screen.palette_no_match"));
        }

        @Override
        public boolean canFocus(FocusSource source) {
            // Drags of the scrollbar only reach a focused component
            return source == FocusSource.MOUSE_CLICK;
        }

        @Override
        public boolean onMouseDrag(double mouseX, double mouseY, double deltaX, double deltaY, int button) {
            return grid.dragBar(y + mouseY, y, width, height);
        }

        @Override
        public boolean onMouseUp(double mouseX, double mouseY, int button) {
            grid.releaseBar();
            return true;
        }

        @Override
        public boolean onMouseDown(double mouseX, double mouseY, int button) {
            if (button == 0 && grid.pressBar(x + mouseX, y + mouseY, x, y, width, height)) return true;
            Item item = grid.itemAt(x + mouseX, y + mouseY, x, y, width, height);
            if (item == null) return false;
            addCustom(item);
            return true;
        }

        @Override
        public boolean onMouseScroll(double mouseX, double mouseY, double amount) {
            grid.scroll(amount, width, height);
            return true;
        }
    }

    /** A floor and two walls built from the palette with its pattern, lit like items; drag to turn. */
    private class PreviewComponent extends BaseComponent {
        @Override
        public void draw(OwoUIDrawContext g, int mouseX, int mouseY, float partialTicks, float delta) {
            KitUi.cutout(g, x, y, width, height);
            List<Item> blocks = shownBlocks();
            if (showShape) {
                // Follow the palette being edited here (or hovered), even while it is switched off
                shapePreview.useOverride(shownPalette(), blocks.isEmpty() ? null : blocks);
                try {
                    shapePreview.render(g, font, x, y, width, height, ShapeClientState.getActive());
                } finally {
                    shapePreview.useOverride(null, null);
                }
                // Menus and tooltips drawn later must not hide behind the blocks
                com.mojang.blaze3d.systems.RenderSystem.clear(256, net.minecraft.client.Minecraft.ON_OSX);
            } else if (blocks.isEmpty()) {
                // Wrapped to the preview's width, centered
                var lines = font.split(Component.translatable("shapewright.screen.palette_empty"), width - 8);
                int ty = y + height / 2 - lines.size() * 5;
                for (var line : lines) {
                    g.drawString(font, line, x + (width - font.width(line)) / 2, ty, CUTOUT_WARN, false);
                    ty += 10;
                }
            } else {
                renderBlocks(g, blocks);
            }
        }

        private void renderBlocks(OwoUIDrawContext g, List<Item> blocks) {
            if (minecraft == null) return;
            int size = 6, height3d = 5;
            List<int[]> cells = new ArrayList<>();
            for (int a = 0; a < size; a++) for (int b = 0; b < size; b++) cells.add(new int[]{a, 0, b}); // floor
            for (int yy = 1; yy < height3d; yy++) {
                for (int a = 0; a < size; a++) cells.add(new int[]{a, yy, 0});      // back wall
                for (int b = 1; b < size; b++) cells.add(new int[]{0, yy, b});      // side wall
            }
            float scale = zoom * Math.min(width, height) / 11f;
            g.enableScissor(x, y, x + width, y + height);
            PoseStack pose = g.pose();
            pose.pushPose();
            pose.translate(x + width / 2f, y + height / 2f, 120);
            // Like vanilla item rendering: y flipped for the GUI. Depth squashed to stay above the background.
            pose.scale(scale, -scale, Math.min(scale, 12f));
            pose.mulPose(Axis.XP.rotationDegrees(pitch));
            pose.mulPose(Axis.YP.rotationDegrees(yaw));
            pose.translate(-size / 2f, -height3d / 2f, -size / 2f);
            Lighting.setupFor3DItems();
            Map<BlockPos, BlockState> room = new LinkedHashMap<>();
            BlockPalette shown = shownPalette();
            for (int[] c : cells) {
                int index = shown.pattern().index(blocks.size(), shown.band(), c[0], c[1], c[2], 0, height3d - 1,
                        BlockPos.asLong(c[0], c[1], c[2]));
                if (blocks.get(index) instanceof BlockItem b) room.put(new BlockPos(c[0], c[1], c[2]), b.getBlock().defaultBlockState());
            }
            RoomModels.draw(g, room);
            pose.popPose();
            g.disableScissor();
            // Menus and tooltips drawn later must not hide behind the blocks
            com.mojang.blaze3d.systems.RenderSystem.clear(256, net.minecraft.client.Minecraft.ON_OSX);
        }

        @Override
        public boolean canFocus(FocusSource source) {
            return source == FocusSource.MOUSE_CLICK;
        }

        @Override
        public boolean onMouseDown(double mouseX, double mouseY, int button) {
            super.onMouseDown(mouseX, mouseY, button);
            return true;
        }

        @Override
        public boolean onMouseDrag(double mouseX, double mouseY, double deltaX, double deltaY, int button) {
            if (showShape) { shapePreview.drag(deltaX, deltaY); return true; }
            yaw += (float) deltaX * 0.9f;
            pitch = Math.max(-89, Math.min(89, pitch + (float) deltaY * 0.9f));
            return true;
        }

        @Override
        public boolean onMouseScroll(double mouseX, double mouseY, double amount) {
            if (showShape) { shapePreview.scroll(ShapeClientState.getActive(), amount); return true; }
            zoom = Math.max(0.4f, Math.min(4f, zoom * (amount > 0 ? 1.15f : 1 / 1.15f)));
            return true;
        }
    }
}
