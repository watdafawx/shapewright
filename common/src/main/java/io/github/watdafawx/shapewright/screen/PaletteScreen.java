package io.github.watdafawx.shapewright.screen;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import io.github.watdafawx.foxui.KitButton;
import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.KitScaled;
import io.github.watdafawx.foxui.KitSprites;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import io.github.watdafawx.foxui.KitCheckbox;
import io.github.watdafawx.foxui.KitNumericStepper;
import io.github.watdafawx.foxui.KitSegmentedControl;
import io.github.watdafawx.foxui.KitSwitch;
import io.github.watdafawx.foxui.layout.Box;
import io.github.watdafawx.foxui.layout.Box.Align;
import io.github.watdafawx.foxui.layout.Insets;
import io.github.watdafawx.foxui.layout.LayoutView;
import io.github.watdafawx.foxui.layout.Node;
import io.github.watdafawx.foxui.layout.ResizableBox;
import io.github.watdafawx.foxui.layout.Scroll;
import io.github.watdafawx.foxui.layout.Size;
import io.github.watdafawx.foxui.layout.Text;
import io.github.watdafawx.foxui.layout.Widget;
import net.minecraft.client.gui.GuiGraphics;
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
public class PaletteScreen extends Screen implements KitScaled {

    private static final int SLOT = 20;
    private static final int LEFT_W = 214;
    private static final int SUGGEST_COUNT_MAX = 9;
    private static final int BTN_H = 18;
    private static final int FIELD_H = 16;
    /** Inside a window shorter than this the right column scrolls, with the block list this tall. */
    private static final int SHORT_H = 300;
    private static final int SHORT_LIST_H = 90;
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
    private @Nullable KitButton useButton;
    private BlockPalette palette;
    private boolean enabled;

    // ---- right side state ----
    private Tab tab = Tab.ALL;
    private @Nullable Scroll listScroll; // the favorites / presets list, its place kept across refreshes
    private Tab listScrollTab;
    private @Nullable Scroll leftScroll; // the left column, which scrolls when the window is short
    private @Nullable Scroll rightScroll; // the right column, scrolled only on a very short window
    private final BlockGrid grid = new BlockGrid();
    private int suggestCount = 5;
    /** Suggest only blocks the search shows (when something is typed there). */
    private boolean suggestFromSearch;
    /** Picked blocks that every suggestion keeps. */
    private final Set<Item> pinned = new HashSet<>();
    private SlotsNode slots;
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
    private boolean showcasing;
    private final PaletteBasicView basic = new PaletteBasicView(new HostImpl());

    // ---- containers refreshed on change ----
    private ResizableBox window;
    private Node cog;
    private Box left, suggestionRow, tabs, content;
    private Text status;
    private String shownStatus = "";
    /** The room inside the window, set each time it is filled. */
    private int innerWidth, innerHeight;
    /** The tooltip of whatever drawn thing is under the mouse, asked for while it draws. */
    private @Nullable Consumer<GuiGraphics> tooltip;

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

    // =========================================================================
    // Build
    // =========================================================================

    @Override
    protected void init() {
        BlockColorCache.ensureReady();
        cog = LayoutParts.cog(this, SCALE, BTN_H);
        // Nearly the whole screen unless made smaller: the block list wants the room
        window = LayoutParts.window("palette", ResizableBox.MAX, ResizableBox.MAX, 520, 260);
        window.gap(4).surface(KitUi::panel).padding(Insets.of(4, 8, 10, 10));
        window.content(this::fill);
        Box root = Box.column(Size.fill(), Size.fill()).align(Align.CENTER, Align.CENTER);
        root.surface(KitUi::backdrop);
        root.child(window);
        addRenderableWidget(LayoutParts.view(this, root));
    }

    /** The screen's surfaces are its own; vanilla's blur and dim stay out. */
    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
    }

    /** The window's contents; run again whenever its size changes. */
    private void fill(Box win, int innerW, int innerH) {
        innerWidth = innerW;
        innerHeight = innerH;
        grid.setFilter(poolRule(), List.of(pool, poolRevision));

        // Header: the title at the left, the code buttons and the display cog at the right
        Box top = Box.row(Size.fill(), Size.content()).gap(4).align(Align.START, Align.CENTER);
        top.child(LayoutParts.text(title, Role.TEXT));
        List<Component> views = List.of(Component.translatable("shapewright.palette.gen.mode.basic"),
                Component.translatable("shapewright.palette.gen.mode.advanced"));
        top.child(segmented(views, BTN_H, view.ordinal(), i -> {
            View picked = View.values()[i];
            if (picked != view) setView(picked);
        }).margins(Insets.left(8)).tooltip(Component.translatable("shapewright.palette.gen.mode.description")));
        top.child(LayoutParts.space());
        top.child(new Widget<>(LayoutParts.button(Component.translatable("shapewright.screen.copy_code"), BTN_H, this::copyCode))
                .tooltip(Component.translatable("shapewright.screen.copy_palette_code.description")));
        top.child(new Widget<>(LayoutParts.button(Component.translatable("shapewright.screen.paste_code"), BTN_H, this::pasteCode))
                .tooltip(Component.translatable("shapewright.screen.paste_code.description")));
        cog.margins(Insets.left(4));
        top.child(cog);
        win.child(top);

        Box body = Box.row(Size.fill(), Size.expand()).gap(6);
        if (view == View.BASIC) {
            // The advanced controls are not built; the label that reads their state is gone too
            status = null;
            shownStatus = "";
            leftScroll = null;
            basic.build(body);
        } else {
            // The left column scrolls when the window is too short for all of it
            double keep = leftScroll != null ? leftScroll.offset() : 0;
            left = Box.column(Size.fill(), Size.content()).gap(4);
            leftScroll = LayoutParts.scroll(Size.fill(), Size.fill(), left);
            leftScroll.scrollTo(keep);
            Box leftPanel = LayoutParts.panel(Box.column(Size.fixed(LEFT_W), Size.fill()));
            leftPanel.child(leftScroll);
            body.child(leftPanel);
            body.child(buildRight());
        }
        win.child(body);

        Box bottom = Box.row(Size.fill(), Size.content()).gap(6).align(Align.START, Align.CENTER);
        bottom.child(LayoutParts.space());
        useButton = null;
        if (use == null) {
            bottom.child(LayoutParts.place(Component.translatable("gui.done"), 70, BTN_H, this::onClose));
        } else {
            bottom.child(LayoutParts.place(Component.translatable("gui.cancel"), 70, BTN_H, this::onClose));
            Component label = Component.translatable("shapewright.screen.palette_use");
            useButton = LayoutParts.button(label, Math.max(90, font.width(label) + 16), BTN_H, () -> {
                use.accept(palette);
                onClose();
            });
            bottom.child(new Widget<>(useButton));
        }
        win.child(bottom);

        if (view == View.ADVANCED) refresh();
    }

    private Node segmented(List<Component> labels, int height, int selected, IntConsumer onSelect) {
        return new Widget<>(new KitSegmentedControl(KitTheme::get, 0, 0, KitSegmentedControl.preferredWidth(font, labels, null), height,
                labels, selected, onSelect));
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
        @Override public net.minecraft.client.Minecraft mc() { return minecraft; }
        @Override public net.minecraft.client.gui.Font font() { return font; }
        @Override public int innerWidth() { return innerWidth; }
        @Override public int innerHeight() { return innerHeight; }
        @Override public void tooltip(Consumer<GuiGraphics> draw) { tooltip = draw; }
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
        slots.press(5, 5, 0);
        slots.drag(2 * SLOT + 5, 5);
        slots.release(2 * SLOT + 5, 5);
        expect.accept("drag", List.of(mid, dark, light));
        slots.wheel(5, 5, 1);
        expect.accept("scroll up", List.of(mid, mid, dark, light));
        slots.wheel(5, 5, -1);
        slots.wheel(5, 5, -1);
        expect.accept("scroll down", List.of(mid, dark, light));
        slots.press(SLOT + 5, 5, 0);
        slots.release(SLOT + 5, 5);
        expect.accept("click", List.of(mid, light));
        slots.press(SLOT + 5, 5, 1);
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

    private Box buildRight() {
        Box right = LayoutParts.panel(Box.column(Size.expand(), Size.fill())).gap(5);

        // Search, pool filter, rescan on one row; Hide copies and the status sit on the tabs row below
        Box searchRow = Box.wrap(Size.fill(), Size.content()).gap(6);
        SearchBox search = new SearchBox(font, 0, 0, 150, FIELD_H, Component.translatable("shapewright.screen.palette_search"));
        search.setValue(grid.search());
        search.setResponder(typed -> {
            grid.setSearch(typed);
            if (tab != Tab.ALL) { tab = Tab.ALL; refresh(); }
        });
        searchRow.child(new Widget<>(search));
        searchRow.child(new Widget<>(LayoutParts.dropdown(104, FIELD_H, PoolFilter.values(), pool, f -> I18n.get(f.nameKey), f -> {
            pool = f;
            applyPool();
            rebuildAll();
        })).tooltip(Component.translatable("shapewright.screen.palette_pool.description")));
        searchRow.child(new Widget<>(LayoutParts.button(Component.translatable("shapewright.screen.palette_rescan"), FIELD_H, () -> {
            BlockColorCache.scan();
            poolRevision++;
            applyPool();
        })).tooltip(Component.translatable("shapewright.screen.palette_rescan.description")));
        status = LayoutParts.text(Component.literal(shownStatus), Role.MUTED);
        right.child(searchRow);

        // Suggestion strategies: an even 3-column grid (every button the same width), so none is left alone on a line
        Mode[] all = Mode.values();
        int perRow = 3;
        Box modes = Box.column(Size.fill(), Size.content()).gap(3);
        for (int start = 0; start < all.length; start += perRow) {
            Box line = Box.row(Size.fill(), Size.content()).gap(3);
            for (int i = start; i < start + perRow; i++) {
                if (i >= all.length) {
                    line.child(new Node(Size.expand(), Size.fixed(BTN_H))); // keeps the last row's cells the same width
                    continue;
                }
                Mode mode = all[i];
                Node button = new Widget<>(LayoutParts.button(Component.translatable(mode.getNameKey()), BTN_H, () -> {
                    rerollSeed = 0;
                    suggest(mode);
                }), Size.expand(), Size.fixed(BTN_H));
                button.tooltip(Component.translatable(mode.getNameKey() + ".description"));
                button.onHover(() -> previewSuggestion(mode), () -> endHover(mode));
                line.child(button);
            }
            modes.child(line);
        }
        right.child(modes);

        suggestionRow = Box.wrap(Size.fill(), Size.content()).gap(4).align(Align.START, Align.CENTER);
        right.child(suggestionRow);

        tabs = Box.wrap(Size.fill(), Size.content()).gap(8).align(Align.START, Align.CENTER);
        tabs.margins(Insets.top(4));
        right.child(tabs);

        // On a short window the whole column scrolls, so the block list keeps some height
        boolean shortWindow = innerHeight < SHORT_H;
        content = Box.column(Size.fill(), shortWindow ? Size.fixed(SHORT_LIST_H) : Size.expand());
        right.child(content);
        if (!shortWindow) return right;
        double keep = rightScroll != null ? rightScroll.offset() : 0;
        right.surface(null).padding(Insets.NONE).sizing(Size.fill(), Size.content());
        rightScroll = LayoutParts.scroll(Size.fill(), Size.fill(), right);
        rightScroll.scrollTo(keep);
        Box panel = LayoutParts.panel(Box.column(Size.expand(), Size.fill()));
        panel.child(rightScroll);
        return panel;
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
        return Math.max(70, Math.min(210, innerHeight - 282));
    }

    private void fillLeft() {
        left.clear();
        int inner = LEFT_W - 12 - 10;
        if (use == null) left.child(LayoutParts.setting("shapewright.screen.palette_enabled",
                new Widget<>(new KitSwitch(KitTheme::get, 0, 0, Component.empty(), enabled, on -> {
                    enabled = on;
                    apply();
                    refresh();
                }))));
        left.child(LayoutParts.setting("shapewright.screen.palette_source", new Widget<>(LayoutParts.dropdown(104, BTN_H,
                BlockPalette.Source.values(), palette.source(), s -> I18n.get(s.getNameKey()), s -> {
                    palette = palette.withSource(s);
                    apply();
                    refresh();
                })).tooltip(Component.translatable("shapewright.screen.palette_source.description"))));

        slots = new SlotsNode();
        left.child(slots);
        if (palette.source() == BlockPalette.Source.HOTBAR) {
            left.child(LayoutParts.text(Component.translatable("shapewright.screen.palette_hotbar_hint"), Role.MUTED).maxWidth(inner));
        } else {
            if (palette.custom().isEmpty()) {
                left.child(LayoutParts.text(Component.translatable("shapewright.screen.palette_custom_hint"), Role.MUTED).maxWidth(inner));
            }
            Box buttons = Box.wrap(Size.fill(), Size.content()).gap(4);
            buttons.child(LayoutParts.place(Component.translatable("shapewright.screen.palette_add_held"),
                    font.width(Component.translatable("shapewright.screen.palette_add_held")) + 12, BTN_H, this::addHeld));
            Component clear = Component.translatable("shapewright.screen.palette_clear");
            buttons.child(LayoutParts.place(clear, font.width(clear) + 12, BTN_H, () -> {
                pinned.clear();
                palette = palette.withCustom(List.of());
                apply();
                refresh();
            }));
            buttons.child(LayoutParts.place(Component.literal("\u2195"), BTN_H, BTN_H, this::sortByLightness)
                    .tooltip(Component.translatable("shapewright.screen.palette_sort_lightness.description")));
            buttons.child(LayoutParts.place(Component.literal("\u21C4"), BTN_H, BTN_H, this::reverse)
                    .tooltip(Component.translatable("shapewright.screen.palette_reverse.description")));
            left.child(buttons);
        }

        left.child(LayoutParts.setting("shapewright.screen.palette_pattern", new Widget<>(LayoutParts.dropdown(104, BTN_H,
                PalettePattern.values(), palette.pattern(), p -> I18n.get(p.getNameKey()), p -> {
                    palette = palette.withPattern(p);
                    apply();
                    refresh();
                })).tooltip(Component.translatable("shapewright.screen.palette_pattern.description"))));
        // 1 to 64 blocks per band (BlockPalette clamps the same way); Shift steps by 5
        left.child(LayoutParts.setting("shapewright.screen.palette_band", new Widget<>(new KitNumericStepper(KitTheme::get, 0, 0,
                56, 16, palette.band(), 1, 64, 1, 5, v -> {
                    palette = palette.withBand(v);
                    apply();
                }))));
        left.child(LayoutParts.wide(LayoutParts.button(Component.translatable("shapewright.screen.palette_save_favorite"), BTN_H,
                this::saveFavorite)).tooltip(Component.translatable("shapewright.screen.palette_save_favorite.description")));

        Text previewLabel = LayoutParts.text(Component.translatable("shapewright.screen.palette_preview"), Role.MUTED).maxWidth(inner);
        previewLabel.margins(Insets.top(4));
        left.child(previewLabel);
        left.child(LayoutParts.wide(LayoutParts.button(Component.translatable(showShape
                        ? "shapewright.screen.palette_scene_shape" : "shapewright.screen.palette_scene_room"), BTN_H,
                () -> { showShape = !showShape; fillLeft(); }))
                .tooltip(Component.translatable("shapewright.screen.palette_scene.description")));
        left.child(new PreviewNode(previewHeight()));
        if (!enabled) {
            left.child(LayoutParts.text(Component.translatable("shapewright.screen.palette_off_hint"), Role.ACCENT).maxWidth(inner));
        }
    }

    // =========================================================================
    // Right: suggestion, tabs, content
    // =========================================================================

    private void fillSuggestion() {
        suggestionRow.clear();
        suggestionRow.child(new Widget<>(new KitNumericStepper(KitTheme::get, 0, 0, 56, 16, suggestCount, 2, SUGGEST_COUNT_MAX,
                1, 1, v -> suggestCount = v)));
        suggestionRow.child(LayoutParts.text(Component.translatable("shapewright.screen.suggest.blocks"), Role.MUTED));
        KitButton reroll = LayoutParts.button(Component.translatable("shapewright.screen.palette_reroll"), BTN_H, () -> {
            rerollSeed = (rerollSeed * 31 + System.nanoTime()) | 1;
            if (lastMode != null) suggest(lastMode);
        });
        reroll.active = lastMode != null;
        suggestionRow.child(new Widget<>(reroll).tooltip(Component.translatable("shapewright.screen.palette_reroll.description")));
        suggestionRow.child(new Widget<>(new KitCheckbox(KitTheme::get, 0, 0,
                Component.translatable("shapewright.screen.palette_from_search"), suggestFromSearch, on -> suggestFromSearch = on))
                .tooltip(Component.translatable("shapewright.screen.palette_from_search.description")));
        if (suggestion.isEmpty()) {
            suggestionRow.child(LayoutParts.text(Component.literal(suggestionNote.isEmpty()
                    ? I18n.get("shapewright.screen.suggest.hint") : suggestionNote), Role.MUTED));
        } else {
            // Clicking a suggested block adds just that one
            suggestionRow.child(new SwatchesNode(suggestion, i -> addCustom(suggestion.get(i))));
            Component label = Component.translatable("shapewright.screen.palette_use_suggestion");
            suggestionRow.child(LayoutParts.place(label, font.width(label) + 12, BTN_H, () -> {
                palette = palette.withSource(BlockPalette.Source.CUSTOM).withCustom(keepWeights(suggestion));
                enabled = true;
                apply();
                refresh();
            }));
        }
    }

    private void fillTabs() {
        tabs.clear();
        List<Component> labels = new ArrayList<>();
        for (Tab t : Tab.values()) {
            String text = I18n.get("shapewright.screen.palette_tab." + t.name().toLowerCase());
            if (t == Tab.FAVORITES) text += " (" + PaletteClientState.getFavorites().size() + ")";
            if (t == Tab.PRESETS) text += " (" + PalettePresets.get().size() + ")";
            labels.add(Component.literal(text));
        }
        tabs.child(segmented(labels, 16, tab.ordinal(), i -> {
            Tab picked = Tab.values()[i];
            if (tab != picked) { tab = picked; refresh(); }
        }));
        if (tab == Tab.PRESETS) {
            Component reload = Component.translatable("shapewright.screen.palette_reload_presets");
            tabs.child(LayoutParts.place(reload, font.width(reload) + 12, BTN_H, () -> {
                PalettePresets.reload();
                refresh();
            }).tooltip(Component.translatable("shapewright.screen.palette_reload_presets.description")));
        }
        tabs.child(new Widget<>(new KitCheckbox(KitTheme::get, 0, 0, Component.translatable("shapewright.screen.palette_hide_copies"),
                grid.hideCopies(), on -> grid.toggleHideCopies())));
        if (status != null) tabs.child(status);
    }

    private void fillContent() {
        double keepScroll = listScroll != null && listScrollTab == tab ? listScroll.offset() : 0;
        listScroll = null;
        content.clear();
        if (tab == Tab.ALL) {
            content.child(new GridNode());
            return;
        }
        Box list = Box.column(Size.fill(), Size.content()).gap(2);
        if (tab == Tab.FAVORITES) {
            List<PaletteClientState.Favorite> favorites = PaletteClientState.getFavorites();
            if (favorites.isEmpty()) {
                list.child(LayoutParts.text(Component.translatable("shapewright.screen.palette_no_favorites"), Role.MUTED).maxWidth(260));
            }
            for (PaletteClientState.Favorite f : favorites) {
                list.child(paletteRow(f.name(), f.palette().custom(), f.palette(), () -> load(f.palette()), () -> {
                    PaletteClientState.deleteFavorite(f.name());
                    refresh();
                }));
            }
        } else {
            for (PalettePresets.Preset p : PalettePresets.get()) {
                list.child(paletteRow(p.name(), p.blocks(), null, () -> load(p.toPalette(palette)), null));
            }
        }
        listScroll = LayoutParts.scroll(Size.fill(), Size.expand(), list);
        listScroll.scrollTo(keepScroll);
        listScrollTab = tab;
        content.child(listScroll);
    }

    /**
     * A favorite or preset: its name and blocks; click loads it, and the mouse over it previews it.
     *
     * @param shown what the preview shows while hovered; null builds it from the blocks with the current palette's settings
     */
    private Box paletteRow(String name, List<Item> blocks, @Nullable BlockPalette shown, Runnable load, @Nullable Runnable delete) {
        Box row = Box.row(Size.fill(), Size.fixed(SLOT + 2)).gap(6).align(Align.START, Align.CENTER);
        row.padding(Insets.horizontal(4));
        row.surface((g, x, y, w, h) -> KitUi.row(g, x, y, w, h, row.hovered(), false));
        row.onHover(() -> startHover(row, shown != null ? shown : palette.withSource(BlockPalette.Source.CUSTOM).withCustom(blocks)),
                () -> endHover(row));
        row.onClick((x, y, button) -> {
            if (button != 0) return false;
            hoverPalette = null; // the row is about to be rebuilt and will not see the mouse leave
            hoverSource = null;
            load.run();
            return true;
        });
        Text label = LayoutParts.text(Component.literal(name), Role.TEXT);
        label.sizing(Size.fixed(130), Size.content());
        row.child(label);
        row.child(new SwatchesNode(blocks, null));
        if (delete != null) {
            row.child(LayoutParts.space());
            row.child(new Widget<>(LayoutParts.icon(KitSprites.Icon.CLEAR,
                    Component.translatable("shapewright.screen.palette_delete_favorite"), 16, delete)));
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

    /** Fills the window again (the view or the pool changed). */
    private void rebuildAll() {
        hoverPalette = null;
        hoverSource = null;
        if (window != null) window.rebuild();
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
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // Only touch the label when its text changes (each change re-lays out the screen)
        String text = BlockColorCache.isScanning() ? I18n.get("shapewright.screen.palette_scanning")
                : I18n.get("shapewright.screen.palette_block_count", grid.items().size());
        if (status != null && !text.equals(shownStatus)) { shownStatus = text; status.text(Component.literal(text)); }
        if (useButton != null) useButton.active = !currentBlocks().isEmpty();
        tooltip = null;
        super.render(g, mouseX, mouseY, partialTick);
        // An open list or the display menu is drawn over the screen; nothing under it may speak
        if (tooltip != null && ShapeKit.POPOVERS.open(this) == null) tooltip.accept(g);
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
    // Drawn parts
    // =========================================================================

    /** Asks for the item's tooltip when the mouse is on the node. */
    private void itemTooltip(Node node, @Nullable Item item, int mouseX, int mouseY) {
        if (item != null && node.hovered()) tooltip = g -> g.renderTooltip(font, new ItemStack(item), mouseX, mouseY);
    }

    private static boolean over(double mouseX, double mouseY, int sx, int sy) {
        return mouseX >= sx && mouseX < sx + SLOT - 2 && mouseY >= sy && mouseY < sy + SLOT - 2;
    }

    /** Hotbar slots to toggle, or the picked blocks (click: remove, drag: move, right-click: pin, scroll: weight). */
    private class SlotsNode extends Node {
        private static final int PER_ROW = 8;
        /** The block being dragged, or -1, and whether it left its slot (else letting go removes it). */
        private int dragged = -1;
        private boolean moved;

        SlotsNode() {
            int rows = palette.source() == BlockPalette.Source.HOTBAR ? 1 : Math.max(1, (palette.custom().size() + PER_ROW - 1) / PER_ROW);
            int cols = palette.source() == BlockPalette.Source.HOTBAR ? Inventory.getSelectionSize() : PER_ROW;
            sizing(Size.fixed(cols * SLOT), Size.fixed(rows * SLOT));
        }

        @Override
        protected void draw(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int x = x(), y = y();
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
                    if (over(mouseX, mouseY, sx, y) && !stack.isEmpty()) itemTooltip(this, stack.getItem(), mouseX, mouseY);
                }
                return;
            }
            List<Item> custom = palette.custom();
            for (int i = 0; i < Math.max(custom.size(), 1); i++) {
                int sx = x + (i % PER_ROW) * SLOT, sy = y + (i / PER_ROW) * SLOT;
                KitSprites.drawSlot(g, KitTheme.get(), sx, sy);
                if (i >= custom.size()) continue;
                Item item = custom.get(i);
                if (pinned.contains(item)) {
                    g.fill(sx + 1, sy + 1, sx + SLOT - 3, sy + SLOT - 3, (KitUi.selectionFill() & 0xFFFFFF) | ON_SLOT_ALPHA);
                    KitUi.tileRing(g, sx, sy, SLOT - 2, SLOT - 2, true, false);
                }
                g.renderItem(new ItemStack(item), sx + 1, sy + 1);
                if (over(mouseX, mouseY, sx, sy) && hovered()) {
                    List<Component> lines = new ArrayList<>();
                    lines.add(new ItemStack(item).getHoverName());
                    for (String line : I18n.get("shapewright.screen.palette_slot_controls").split("\n")) {
                        lines.add(Component.literal(line).withStyle(net.minecraft.ChatFormatting.GRAY));
                    }
                    tooltip = gg -> gg.renderComponentTooltip(font, lines, mouseX, mouseY);
                }
            }
        }

        /** The picked block at a point of this node, or -1. */
        private int slotAt(double px, double py) {
            if (px < 0 || py < 0 || px >= PER_ROW * SLOT || palette.source() == BlockPalette.Source.HOTBAR) return -1;
            int i = (int) py / SLOT * PER_ROW + (int) px / SLOT;
            return i < palette.custom().size() ? i : -1;
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            return press(mouseX - x(), mouseY - y(), button);
        }

        @Override
        public void mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
            drag(mouseX - x(), mouseY - y());
        }

        @Override
        public void mouseReleased(double mouseX, double mouseY, int button) {
            if (button == 0) release(mouseX - x(), mouseY - y());
        }

        @Override
        public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
            return scrollY != 0 && wheel(mouseX - x(), mouseY - y(), scrollY);
        }

        boolean press(double px, double py, int button) {
            if (palette.source() == BlockPalette.Source.HOTBAR) {
                int col = (int) px / SLOT;
                if (px < 0 || col >= Inventory.getSelectionSize()) return false;
                palette = palette.withHotbarSlots(palette.hotbarSlots() ^ (1 << col));
                apply();
                return true;
            }
            int i = slotAt(px, py);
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

        void drag(double px, double py) {
            if (dragged < 0) return;
            int to = slotAt(px, py);
            if (to == dragged) return;
            moved = true;
            if (to < 0) return;
            List<Item> custom = new ArrayList<>(palette.custom());
            custom.add(to, custom.remove(dragged));
            palette = palette.withCustom(custom); // not through setCustom, which makes new slots and would end the drag
            apply();
            dragged = to;
        }

        void release(double px, double py) {
            if (dragged < 0) return;
            int i = dragged;
            dragged = -1;
            if (moved) return;
            List<Item> custom = new ArrayList<>(palette.custom());
            custom.remove(i);
            setCustom(custom);
        }

        /** Once more or once less of a block; the last one stays (a click removes it). */
        boolean wheel(double px, double py, double amount) {
            int i = slotAt(px, py);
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
    private class SwatchesNode extends Node {
        private final List<Item> items;
        private final @Nullable IntConsumer click;

        SwatchesNode(List<Item> items, @Nullable IntConsumer click) {
            super(Size.fixed(Math.max(1, items.size()) * SLOT), Size.fixed(SLOT));
            this.items = items;
            this.click = click;
        }

        @Override
        protected void draw(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            for (int i = 0; i < items.size(); i++) {
                int sx = x() + i * SLOT, y = y();
                g.fill(sx, y, sx + SLOT - 2, y + SLOT - 2, 0xFF000000 | BlockColorCache.colorOf(items.get(i)));
                g.renderItem(new ItemStack(items.get(i)), sx + 1, y + 1);
                if (over(mouseX, mouseY, sx, y)) itemTooltip(this, items.get(i), mouseX, mouseY);
            }
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            int i = (int) (mouseX - x()) / SLOT;
            if (click == null || i < 0 || i >= items.size()) return false;
            click.accept(i);
            return true;
        }
    }

    /** Every block, sorted by color; click adds one to the picked blocks. */
    private class GridNode extends Node {
        GridNode() {
            super(Size.fill(), Size.expand());
        }

        @Override
        protected void draw(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            Item item = grid.render(g, font, x(), y(), width(), height(), mouseX, mouseY,
                    I18n.get(BlockColorCache.isScanning() ? "shapewright.screen.palette_scanning" : "shapewright.screen.palette_no_match"));
            itemTooltip(this, item, mouseX, mouseY);
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (button == 0 && grid.pressBar(mouseX, mouseY, x(), y(), width(), height())) return true;
            Item item = grid.itemAt(mouseX, mouseY, x(), y(), width(), height());
            if (item == null) return false;
            addCustom(item);
            return true;
        }

        @Override
        public void mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
            grid.dragBar(mouseY, y(), width(), height());
        }

        @Override
        public void mouseReleased(double mouseX, double mouseY, int button) {
            grid.releaseBar();
        }

        @Override
        public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
            grid.scroll(scrollY, width(), height());
            return true;
        }
    }

    /** A floor and two walls built from the palette with its pattern, lit like items; drag to turn. */
    private class PreviewNode extends Node {
        PreviewNode(int height) {
            super(Size.fill(), Size.fixed(height));
        }

        @Override
        protected void draw(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int x = x(), y = y(), width = width(), height = height();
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

        private void renderBlocks(GuiGraphics g, List<Item> blocks) {
            if (minecraft == null) return;
            int size = 6, height3d = 5;
            List<int[]> cells = new ArrayList<>();
            for (int a = 0; a < size; a++) for (int b = 0; b < size; b++) cells.add(new int[]{a, 0, b}); // floor
            for (int yy = 1; yy < height3d; yy++) {
                for (int a = 0; a < size; a++) cells.add(new int[]{a, yy, 0});      // back wall
                for (int b = 1; b < size; b++) cells.add(new int[]{0, yy, b});      // side wall
            }
            int x = x(), y = y(), width = width(), height = height();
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
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            return true;
        }

        @Override
        public void mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
            if (showShape) { shapePreview.drag(dragX, dragY); return; }
            yaw += (float) dragX * 0.9f;
            pitch = Math.max(-89, Math.min(89, pitch + (float) dragY * 0.9f));
        }

        @Override
        public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
            if (showShape) { shapePreview.scroll(ShapeClientState.getActive(), scrollY); return true; }
            zoom = Math.max(0.4f, Math.min(4f, zoom * (scrollY > 0 ? 1.15f : 1 / 1.15f)));
            return true;
        }
    }
}
