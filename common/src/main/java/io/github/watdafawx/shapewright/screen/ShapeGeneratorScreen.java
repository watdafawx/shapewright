package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.shapewright.client.kit.KitDisplayMenu;
import io.github.watdafawx.shapewright.client.kit.KitPopovers;
import io.github.watdafawx.shapewright.client.kit.KitScaleBinding;
import io.github.watdafawx.shapewright.client.kit.KitScaled;
import io.github.watdafawx.foxui.KitSprites;
import io.github.watdafawx.foxui.KitSwitch;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.wispforest.owo.ui.base.BaseComponent;
import io.wispforest.owo.ui.base.BaseOwoScreen;
import io.wispforest.owo.ui.component.ButtonComponent;
import io.wispforest.owo.ui.component.Components;
import io.wispforest.owo.ui.component.LabelComponent;
import io.wispforest.owo.ui.component.TextBoxComponent;
import io.wispforest.owo.ui.container.Containers;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.CursorStyle;
import io.wispforest.owo.ui.core.HorizontalAlignment;
import io.wispforest.owo.ui.core.Insets;
import io.wispforest.owo.ui.core.OwoUIAdapter;
import io.wispforest.owo.ui.core.OwoUIDrawContext;
import io.wispforest.owo.ui.core.Sizing;
import io.wispforest.owo.ui.core.Surface;
import io.wispforest.owo.ui.core.VerticalAlignment;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import io.github.watdafawx.shapewright.buildmode.BuildModeEnum;
import io.github.watdafawx.shapewright.buildmode.BuildModes;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.compat.FramedCompat;
import io.github.watdafawx.shapewright.compat.GhostCompat;
import io.github.watdafawx.shapewright.compat.create.CreateGlue;
import io.github.watdafawx.shapewright.network.BuildModeHintC2SPacket;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.palette.BlockColorCache;
import io.github.watdafawx.shapewright.palette.BlockPalette;
import io.github.watdafawx.shapewright.palette.PaletteClientState;
import io.github.watdafawx.shapewright.config.ClientConfig;
import io.github.watdafawx.shapewright.shape.*;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import io.github.watdafawx.shapewright.utilities.ShareCode;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import static io.github.watdafawx.shapewright.screen.Ui.w;

/**
 * Shape Generator: pick a parametric shape (or a template, or a schematic), combine more shapes into it
 * (unite, subtract, intersect, exclude), check it in a 3D or slice preview, then build it with
 * SHAPE mode or save it as a template.
 * <p>
 * Built with owo-ui. Layout: library (shapes, designs, templates) on the left, settings in the middle
 * (parts list, then collapsible groups, two columns when there is room), preview on the right,
 * name/save/build along the bottom. On narrow screens the library and the settings share one tabbed panel.
 */
public class ShapeGeneratorScreen extends BaseOwoScreen<FlowLayout> implements KitScaled {

    /** Auto keeps room for the library, two columns of settings and a useful preview. */
    private static final KitScaleBinding SCALE = KitScaleBinding.forScreen("shape-generator", 900, 500);

    private static final int SIDEBAR_W = 146, GRID_W = 196;
    private boolean gridLibrary, libraryHidden;
    private double libraryOffset;
    /** A library card's picture, the least a card is wide, and the gap between cards. */
    private static final int CARD_THUMB = 38, CARD_MIN_W = 84, CARD_GAP = 3;
    private static final int ROW_H = 18;
    /** Height of buttons and fields in the panels (vanilla's 20 leaves little room). */
    private static final int CONTROL_H = 16;
    private static final int GAP = 6, COL_GAP = 10;
    /** Room at the right of a scrolling list for its scrollbar (7 wide); a control under it would lose its clicks. */
    private static final int SCROLLBAR_ROOM = 9;
    /** Width the settings panel adds around its columns: padding and the scrollbar's room. */
    private static final int SETTINGS_CHROME = 12 + SCROLLBAR_ROOM + 1;
    private static final int MIN_PREVIEW_W = 170;
    /** The least room for the name of the design in the header. */
    private static final int MIN_HEADER_W = 80;
    /** The settings only take a second column when the preview keeps at least this much. */
    private static final int TWO_COLUMN_PREVIEW_W = 280;
    /** Below this screen width (scaled pixels) the library and settings share a tabbed panel. */
    private static final int COMPACT_W = 530;
    private static final int MIN_LABEL_W = 48, NAMED_LABEL_W = 62, MAX_LABEL_W = 110, MIN_FIELD_W = 84, MAX_FIELD_W = 150;
    private static final int THUMB = 16;
    private static final int TOOLTIP_W = 220;
    /** What a dropdown button is wider than its text: the label's padding and the chevron at the right edge. */
    private static final int DROP_EXTRA = 24;

    /** The display cog and the small icon buttons on list rows. */
    private static final int COG = 16, ROW_ICON = 15;
    /** The space between the window's edge and the screen's content: the panel's border is in it. */
    private static final int EDGE = 8;

    /** Settings are grouped under these headings; the closed ones fold away until clicked. */
    private enum Section {
        PART(true, false), DESIGN(true, false), SHAPE(true, false), MATERIALS(true, false), HEIGHTS(false, true),
        ROTATION(false, true), MODIFIERS(false, true), CROP(false, false), BUILD(true, true);

        final boolean openByDefault;
        /** Basic mode leaves the whole section out. */
        final boolean advancedOnly;

        Section(boolean openByDefault, boolean advancedOnly) {
            this.openByDefault = openByDefault;
            this.advancedOnly = advancedOnly;
        }
    }

    /** Which settings and library groups are open, by name; kept while the game runs. */
    private static final Map<String, Boolean> OPEN = new HashMap<>();
    /** Top-down thumbnails of designs (made once, reused while the game runs). */
    private static final Map<ShapeParams, int[]> THUMBNAILS = new HashMap<>();

    /**
     * One settings row: its label, optional hover text, whether it differs from the default, and its control.
     * {@code advanced} rows are left out in Basic mode; {@code exampleKey} names the setting whose effect the hover help shows in
     * small pictures (see {@link ShapeLibrary#examples}).
     */
    private record Row(Section section, String label, @Nullable String tooltipKey, boolean changed, boolean fullWidth,
                       Supplier<io.wispforest.owo.ui.core.Component> control, boolean advanced, @Nullable String exampleKey) {
        Row(Section section, String label, @Nullable String tooltipKey, boolean changed, boolean fullWidth,
            Supplier<io.wispforest.owo.ui.core.Component> control) {
            this(section, label, tooltipKey, changed, fullWidth, control, false, null);
        }

        Row(Section section, String label, @Nullable String tooltipKey, boolean changed,
            Supplier<io.wispforest.owo.ui.core.Component> control) {
            this(section, label, tooltipKey, changed, false, control);
        }

        Row(Section section, String label, @Nullable String tooltipKey, Supplier<io.wispforest.owo.ui.core.Component> control) {
            this(section, label, tooltipKey, false, false, control);
        }

        static Row full(Section section, Supplier<io.wispforest.owo.ui.core.Component> control) {
            return new Row(section, "", null, false, true, control);
        }

        /** The same row, shown only in Advanced mode. */
        Row inAdvanced() {
            return new Row(section, label, tooltipKey, changed, fullWidth, control, true, exampleKey);
        }

        /** The same row, with hover help that shows what the setting does. */
        Row withExample(@Nullable String key) {
            return new Row(section, label, tooltipKey, changed, fullWidth, control, advanced, key);
        }
    }

    // ---- state ----
    private ShapeParams params;
    /** Which part the settings edit: -1 for the main shape, otherwise an index into its parts. */
    private int editing = -1;
    /** Name of the template being edited, or null for an unsaved shape. */
    private @Nullable String templateName;
    private String nameDraft;
    private final ShapePreview preview = new ShapePreview();

    /** Switches the preview between 3D / top / front / side (used by the self-test screenshots). */
    public void setPreviewView(ShapePreview.View view) {
        preview.view = view;
    }
    /** Library search text. */
    private String filter = "";
    /** Narrow screens: whether the shared panel shows the library (else the settings). */
    private boolean libraryTab;

    // ---- layout, measured from the screen and the text ----
    private boolean compact;
    private int labelW = 60, fieldW = 110, cols = 1, settingsMaxW = 200, leftW = SIDEBAR_W, builtW, builtH;

    // ---- components refreshed on change ----
    private FlowLayout root;
    private @Nullable FlowLayout sidebarList, settings, viewTabs, gizmoTab, librarySections;
    private LibrarySection librarySection = LibrarySection.SHAPES;
    /** Pixels the library list moves per wheel notch (owo's default is about one pixel row). */
    private static final int SIDEBAR_SCROLL_STEP = 48;
    private @Nullable KeepScroll sidebarScroll, settingsScroll;
    private LabelComponent header, layerLabel;
    private TextBoxComponent nameBox, search;
    private ButtonComponent undoButton, redoButton;
    /** The "All" button next to the layer slider: marked while every layer shows. */
    private @Nullable UiParts.Btn allLayers;
    private String shownLayer = "", hint = "";
    private @Nullable KitDisplayMenu display;

    // ---- basic / advanced, variations, resize handles ----
    /** Advanced mode shows every setting; Basic keeps to dimensions, shape choices and blocks. Remembered between sessions. */
    private boolean advanced = ShapeUserState.advanced();
    /** Seed of the variations offered; Reroll changes it. */
    private int variationSeed = 1;
    /** What the screen is asked to show before it has been built (see {@link #devShowcaseGenerator}). */
    private @Nullable String showcasePending;
    /** A resize handle shown as if the mouse were on it (the showcase), or -1. */
    private int showcaseHandle = -1;
    /** The design the resize handles below were worked out for. */
    private @Nullable ShapeParams handleParams;
    private List<ShapeLibrary.Handle> handleList = List.of();
    private List<ShapePreview.ResizeHandle> handleViews = List.of();

    // ---- undo: earlier designs; quick successive edits (typing, dragging) count as one step ----
    private record Snapshot(ShapeParams params, int editing) {}
    private final java.util.ArrayDeque<Snapshot> undo = new java.util.ArrayDeque<>(), redo = new java.util.ArrayDeque<>();
    private ShapeParams lastSeen;
    private int lastSeenEditing;
    private long lastEditTime;
    private boolean resizing;
    private static final long EDIT_MERGE_MS = 800;
    private static final int UNDO_LIMIT = 100;

    // ---- dragging a part: blocks moved but not applied yet ----
    private final double[] dragRest = new double[3];

    // ---- docked side-panel mode (live world fine-tuning while anchored) ----
    private boolean docked;
    private int dockW;
    private boolean lookingAround;

    public ShapeGeneratorScreen() {
        this(false);
    }

    public ShapeGeneratorScreen(boolean docked) {
        super(Component.translatable("shapewright.screen.shape_generator"));
        this.docked = docked && BuildPipelineClient.canRotateAnchor();
        ShapePresets.reload();
        ShapeParams anchored = BuildPipelineClient.getAnchorShape();
        params = anchored != null ? anchored : ShapeClientState.getActive();
        // Nothing designed yet: open on a starter that already looks like something, not on the plain default gear
        if (anchored == null && ShapeLibrary.isFactoryDefault(params)) params = ShapeLibrary.initialDesign();
    }

    /** Edits part {@code index} (-1: the main shape), as picking it in the parts list does. */
    public void editPart(int index) {
        editing = Math.max(-1, Math.min(index, params.parts().size() - 1));
        if (root != null) refresh();
    }

    // =========================================================================
    // Editing target: the main shape or one of its parts
    // =========================================================================

    private ShapeParams current() {
        return editing < 0 ? params : params.parts().get(editing).shape();
    }

    private void setCurrent(ShapeParams shape) {
        params = editing < 0 ? shape.withParts(params.parts())
                : params.withPart(editing, params.parts().get(editing).withShape(shape));
    }

    private ShapeParams.Part currentPart() {
        return params.parts().get(editing);
    }

    private void setCurrentPart(ShapeParams.Part part) {
        params = params.withPart(editing, part);
    }

    // =========================================================================
    // Build
    // =========================================================================

    @Override
    protected OwoUIAdapter<FlowLayout> createAdapter() {
        return OwoUIAdapter.create(this, Containers::verticalFlow);
    }

    @Override
    protected void init() {
        boolean reopened = uiAdapter != null;
        super.init();
        if (!reopened || root == null) return;
        // owo keeps the old components on resize: rebuild when the room changed, else just show
        // what changed in the block picker, palette or pixel art screen
        if (width != builtW || height != builtH) {
            rebuild();
            return;
        }
        // Coming back from another screen drops the screen's popovers, but the cog kept with the components still opens its own
        if (display != null) display.popover.attach(this);
        refresh();
    }

    @Override
    public KitScaleBinding scaleBinding() {
        return SCALE;
    }

    /** The display cog, told where the layout will put it: after a scale change its menu reopens there before owo has laid it out. */
    private io.wispforest.owo.ui.core.Component cog(int x, int y) {
        KitPopovers.forget(this); // the one of the components just thrown away
        display = KitUi.display(this, SCALE);
        return w(display.trigger(x, y)).sizing(Sizing.fixed(COG), Sizing.fixed(COG));
    }

    private void rebuild() {
        // Resizing or switching tabs rebuilds the panels: put their scroll positions back
        if (sidebarScroll != null) libraryOffset = sidebarScroll.offset();
        double settingsAt = settingsScroll != null ? settingsScroll.offset() : 0;
        root.clearChildren();
        build(root);
        if (sidebarScroll != null) sidebarScroll.restore(libraryOffset);
        if (settingsScroll != null) settingsScroll.restore(settingsAt);
    }

    @Override
    protected void build(FlowLayout root) {
        this.root = root;
        builtW = width;
        builtH = height;
        BlockColorCache.ensureReady();
        sidebarList = null;
        sidebarScroll = null;
        librarySections = null;
        settingsScroll = null;
        settings = null;
        viewTabs = null;
        gizmoTab = null;
        allLayers = null;
        layerLabel = null;
        shownLayer = ""; // the new label starts empty
        nameBox = null;
        search = null;

        if (docked) {
            buildDocked(root);
            refresh();
            return;
        }

        root.surface(WellParts.fullScreen());
        root.padding(Insets.of(EDGE));
        // No gap on the root: menus are mounted there, and a gap would shift the screen when one opens

        int inner = width - 2 * EDGE;
        compact = width < COMPACT_W;
        if (compact) {
            leftW = Math.max(160, Math.min(inner / 2, inner - MIN_PREVIEW_W - GAP));
            settingsMaxW = leftW - SETTINGS_CHROME;
        } else {
            leftW = libraryHidden ? 0 : gridLibrary ? GRID_W : SIDEBAR_W;
            int available = inner - leftW - (libraryHidden ? GAP : 2 * GAP);
            settingsMaxW = Math.min(available - MIN_PREVIEW_W, Math.max(168, available - inner / 2)) - SETTINGS_CHROME;
        }

        root.child(headerBar(inner));

        FlowLayout body = Containers.horizontalFlow(Sizing.fill(100), Sizing.expand());
        body.gap(GAP);
        if (compact) {
            FlowLayout shared = Ui.panel(Containers.verticalFlow(Sizing.fixed(leftW), Sizing.fill(100)));
            shared.gap(4);
            shared.child(Ui.segmented(List.of(Component.translatable("shapewright.screen.library"),
                            Component.translatable("shapewright.screen.settings")), libraryTab ? 0 : 1,
                    i -> { libraryTab = i == 0; rebuild(); }).horizontalSizing(Sizing.fill(100)));
            if (libraryTab) fillLibrary(shared, leftW - 12);
            else {
                shared.child(modeBar());
                shared.child(buildSettingsScroll());
            }
            body.child(shared);
        } else {
            if (!libraryHidden) {
                FlowLayout sidebar = Ui.panel(Containers.verticalFlow(Sizing.fixed(leftW), Sizing.fill(100)));
                fillLibrary(sidebar, leftW - 12);
                body.child(sidebar);
            }
            FlowLayout settingsPanel = Ui.panel(Containers.verticalFlow(Sizing.content(), Sizing.fill(100)));
            settingsPanel.child(modeBar());
            settingsPanel.child(buildSettingsScroll());
            body.child(settingsPanel);
        }
        body.child(previewPanel());
        root.child(body);
        root.child(bottomBar(inner));
        refresh();
        if (showcasePending != null) {
            String example = showcasePending;
            showcasePending = null;
            runShowcase(example);
        }
    }

    /** Basic / Advanced: Basic keeps to dimensions, shape choices and blocks; Advanced adds mirror, modifiers, rotation and build options. */
    private io.wispforest.owo.ui.core.Component modeBar() {
        FlowLayout bar = Containers.horizontalFlow(Sizing.content(), Sizing.content());
        bar.gap(4).verticalAlignment(VerticalAlignment.CENTER);
        bar.margins(Insets.bottom(4));
        bar.child(tipped(Ui.segmented(List.of(Component.translatable("shapewright.screen.mode.basic"),
                        Component.translatable("shapewright.screen.mode.advanced")), advanced ? 1 : 0, i -> setAdvanced(i == 1)),
                I18n.get("shapewright.screen.mode.description")));
        bar.child(addPartButton());
        return bar;
    }

    /** Switches between Basic and Advanced settings. */
    private void setAdvanced(boolean on) {
        advanced = on;
        ShapeUserState.setAdvanced(on);
        if (root != null) rebuild();
    }

    private void toggleLibrary() {
        libraryHidden = !libraryHidden;
        rebuild();
    }

    /** Title, what is being edited, undo/redo, share codes and the display cog. */
    private FlowLayout headerBar(int inner) {
        FlowLayout top = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
        top.margins(Insets.bottom(GAP));
        top.gap(4).verticalAlignment(VerticalAlignment.CENTER);
        Component titleText = title.copy().withStyle(s -> s.withBold(true));
        undoButton = iconButton(KitSprites.Icon.UNDO, "shapewright.screen.undo_design", this::undo);
        redoButton = iconButton(KitSprites.Icon.REDO, "shapewright.screen.redo_design", this::redo);
        ButtonComponent copy = textButton("shapewright.screen.copy_code", "shapewright.screen.copy_code.description", this::copyCode);
        ButtonComponent paste = textButton("shapewright.screen.paste_code", "shapewright.screen.paste_code.description", this::pasteCode);
        boolean canDock = BuildPipelineClient.canRotateAnchor();
        ButtonComponent side = canDock ? textButton("shapewright.screen.dock_side", "shapewright.screen.dock_side.description", () -> {
            docked = true;
            rebuild();
        }) : null;
        // Header, spacer, buttons and cog: gaps, plus the margins
        int fixed = 2 * CONTROL_H
                + 8 + buttonW("shapewright.screen.copy_code") + buttonW("shapewright.screen.paste_code") + COG + 6 * 4
                + (canDock ? buttonW("shapewright.screen.dock_side") + 4 : 0);
        if (!compact) {
            top.child(w(iconButton(libraryHidden ? KitSprites.Icon.ARROW_RIGHT : KitSprites.Icon.ARROW_LEFT,
                    libraryHidden ? "shapewright.library.show" : "shapewright.library.hide", this::toggleLibrary)).id("library-toggle"));
            fixed += CONTROL_H + 4;
        }
        // On a narrow screen the name of the design is worth more than the name of the screen
        int titleW = font.width(titleText) + 4 + 4;
        if (inner - fixed - titleW >= MIN_HEADER_W) {
            top.child(Ui.label(titleText).margins(Insets.right(4)));
            fixed += titleW;
        }
        header = Ui.label(Component.empty(), KitUi.Role.ACCENT);
        header.horizontalSizing(Sizing.fixed(Math.max(8, inner - fixed)));
        top.child(header);
        top.child(Ui.hspace());
        if (side != null) top.child(w(side));
        top.child(w(undoButton));
        top.child(w(redoButton).margins(Insets.right(8)));
        top.child(w(copy));
        top.child(w(paste));
        top.child(cog(width - EDGE - COG, EDGE));
        return top;
    }

    /** Docked left side panel: transparent world behind, live updates to the anchored preview. */
    private void buildDocked(FlowLayout root) {
        root.surface(Surface.BLANK);
        root.padding(Insets.of(6));
        dockW = Math.min(230, Math.max(200, width / 3));
        compact = true;
        settingsMaxW = dockW - SETTINGS_CHROME;

        FlowLayout panel = Containers.verticalFlow(Sizing.fixed(dockW), Sizing.fill(100));
        panel.surface(Ui.window());
        panel.padding(Insets.of(5));
        panel.gap(4);

        FlowLayout top = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
        top.gap(3).verticalAlignment(VerticalAlignment.CENTER);
        undoButton = iconButton(KitSprites.Icon.UNDO, "shapewright.screen.undo_design", this::undo);
        redoButton = iconButton(KitSprites.Icon.REDO, "shapewright.screen.redo_design", this::redo);
        ButtonComponent full = textButton("shapewright.screen.dock_full", "shapewright.screen.dock_full.description", () -> {
            docked = false;
            rebuild();
        });
        int topFixed = 2 * CONTROL_H
                + buttonW("shapewright.screen.dock_full") + COG + 5 * 3;
        header = Ui.label(Component.empty(), KitUi.Role.ACCENT);
        header.horizontalSizing(Sizing.fixed(Math.max(20, dockW - 10 - topFixed)));
        top.child(header);
        top.child(Ui.hspace());
        top.child(w(undoButton));
        top.child(w(redoButton));
        top.child(w(full));
        top.child(cog(6 + dockW - 5 - COG, 6 + 5));
        panel.child(top);

        panel.child(modeBar());
        panel.child(buildSettingsScroll());

        // Quick nudge + rotate row right in the docked panel (Shift = 5 blocks)
        FlowLayout nudgeRow = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
        nudgeRow.gap(2).verticalAlignment(VerticalAlignment.CENTER);
        String[][] moves = {{"W", "-1,0,0"}, {"E", "1,0,0"}, {"N", "0,0,-1"}, {"S", "0,0,1"}, {"▼", "0,-1,0"}, {"▲", "0,1,0"}};
        for (String[] m : moves) {
            String[] d = m[1].split(",");
            nudgeRow.child(tipped(w(Ui.flatBtn(Component.literal(m[0]), b -> {
                int step = Screen.hasShiftDown() ? 5 : 1;
                BuildPipelineClient.nudgeAnchor(Integer.parseInt(d[0]) * step, Integer.parseInt(d[1]) * step, Integer.parseInt(d[2]) * step);
            })).sizing(Sizing.fixed(22), Sizing.fixed(CONTROL_H)), I18n.get("shapewright.screen.anchor_move.description")));
        }
        nudgeRow.child(Ui.hspace());
        nudgeRow.child(tipped(w(Ui.flatBtn(Component.literal("90°"), b -> {
            BuildPipelineClient.rotateAnchor(1);
            ShapeParams updated = BuildPipelineClient.getAnchorShape();
            if (updated != null) {
                params = updated;
                lastSeen = params;
                refresh();
            }
        })).sizing(Sizing.fixed(28), Sizing.fixed(CONTROL_H)), I18n.get("shapewright.anchor_tool.rotate")));
        panel.child(nudgeRow);

        FlowLayout bottom = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
        bottom.gap(3).verticalAlignment(VerticalAlignment.CENTER);
        ButtonComponent build = mainButton("shapewright.screen.use_shape", "shapewright.screen.use_shape.description", () -> {
            if (refuseTooBig()) return;
            ShapeClientState.setActive(params);
            BuildPipelineClient.updateAnchorShape(params);
            BuildPipelineClient.buildAnchor();
            onClose();
        });
        ButtonComponent release = textButton("shapewright.screen.anchor_release", null, () -> {
            BuildPipelineClient.clearAnchor();
            onClose();
        });
        ButtonComponent done = textButton("gui.done", null, this::onClose);
        bottom.child(w(build));
        bottom.child(w(release));
        bottom.child(Ui.hspace());
        bottom.child(w(done));
        panel.child(bottom);

        root.child(panel);
    }

    /** Name box, save and palette on the left; build and done on the right. */
    private FlowLayout bottomBar(int inner) {
        FlowLayout bottom = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
        bottom.margins(Insets.top(GAP));
        bottom.gap(4).verticalAlignment(VerticalAlignment.CENTER);
        ButtonComponent save = textButton("shapewright.screen.save_template", "shapewright.screen.save_template.description", this::saveTemplate);
        ButtonComponent palette = textButton("shapewright.screen.palette_button", "shapewright.screen.palette_button.description",
                () -> { if (minecraft != null) minecraft.setScreen(new PaletteScreen(this)); });
        ButtonComponent build = mainButton("shapewright.screen.use_shape", "shapewright.screen.use_shape.description", this::useShape);
        ButtonComponent done = Ui.flatBtn(Component.translatable("gui.done"), b -> onClose());
        int buildW = Math.max(80, buttonW("shapewright.screen.use_shape") + 12), doneW = Math.max(60, buttonW("gui.done") + 12);
        for (ButtonComponent b : List.of(save, palette, build, done)) w(b).verticalSizing(Sizing.fixed(20));
        w(build).horizontalSizing(Sizing.fixed(buildW));
        w(done).horizontalSizing(Sizing.fixed(doneW));
        // Name box, save, palette, spacer, build, done: five gaps, plus palette's margin and some air
        int others = buttonW("shapewright.screen.save_template") + buttonW("shapewright.screen.palette_button")
                + buildW + doneW + 5 * 4 + 4 + 8;
        nameBox = new WellParts.Field(Sizing.fixed(Math.max(40, Math.min(180, inner - others))));
        w(nameBox).verticalSizing(Sizing.fixed(20));
        nameBox.setMaxLength(100);
        nameBox.setHint(Component.translatable("shapewright.screen.template_name"));
        nameBox.text(nameDraft != null ? nameDraft : templateName != null ? templateName : defaultName());
        nameBox.onChanged().subscribe(s -> nameDraft = s);
        bottom.child(w(nameBox));
        bottom.child(w(save));
        bottom.child(w(palette).margins(Insets.left(4)));
        bottom.child(Ui.hspace());
        bottom.child(w(build));
        bottom.child(w(done));
        return bottom;
    }

    /** The settings in a scroll area; scrolling over a number field changes it instead. */
    private io.wispforest.owo.ui.core.Component buildSettingsScroll() {
        settings = Containers.verticalFlow(Sizing.content(), Sizing.content());
        settings.gap(2);
        settings.padding(Insets.right(SCROLLBAR_ROOM));
        settingsScroll = new KeepScroll(Sizing.content(), Sizing.expand(), settings);
        return settingsScroll;
    }

    /** Preview with its info drawn on top, the view and layer pickers, then materials and export. */
    private FlowLayout previewPanel() {
        FlowLayout panel = Ui.panel(Containers.verticalFlow(Sizing.expand(), Sizing.fill(100)));
        panel.gap(4);
        panel.child(new PreviewComponent().sizing(Sizing.fill(100), Sizing.expand()));
        // Slice scrubber: drag along it to show the build up to a layer (inspect a hollow inside or the steps of stairs)
        panel.child(tipped(new LayerScrubber().sizing(Sizing.fill(100), Sizing.fixed(LayerScrubber.H)),
                I18n.get("shapewright.screen.slice_scrub.description")));

        // Each group may drop to the next line; the margins keep the lines of buttons apart
        FlowLayout tools = Containers.ltrTextFlow(Sizing.fill(100), Sizing.content());
        tools.gap(6);
        viewTabs = Containers.horizontalFlow(Sizing.content(), Sizing.content());
        viewTabs.gap(2);
        tools.child(viewTabs.margins(Insets.bottom(2)));
        // On its own so it can drop to the next line when the view tabs fill this one
        gizmoTab = Containers.horizontalFlow(Sizing.content(), Sizing.content());
        tools.child(gizmoTab.margins(Insets.bottom(2)));

        FlowLayout layers = Containers.horizontalFlow(Sizing.content(), Sizing.content());
        layers.gap(2).verticalAlignment(VerticalAlignment.CENTER);
        String layersTip = I18n.get("shapewright.palette.pattern.layers");
        layers.child(WellParts.icon(KitSprites.Icon.ARROW_LEFT, CONTROL_H, layersTip, () -> preview.stepLayer(params, -1)));
        layerLabel = Ui.label(Component.empty(), WellParts.TEXT);
        layerLabel.margins(Insets.horizontal(3));
        layers.child(layerLabel);
        layers.child(WellParts.icon(KitSprites.Icon.ARROW_RIGHT, CONTROL_H, layersTip, () -> preview.stepLayer(params, 1)));
        String allText = I18n.get("shapewright.screen.slice_all");
        allLayers = (UiParts.Btn) Ui.selectedBtn(Component.literal(allText), preview.layer < 0, b -> preview.layer = -1);
        layers.child(tipped(w(allLayers).sizing(Sizing.fixed(font.width(allText) + 12), Sizing.fixed(CONTROL_H)),
                I18n.get("shapewright.screen.slice_all.description")).margins(Insets.left(2)));
        tools.child(layers.margins(Insets.bottom(2)));

        // Materials and Export share the full footer width as two even halves, on their own row under the view tabs
        FlowLayout actions = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
        actions.gap(4);
        ButtonComponent materials = textButton("shapewright.screen.materials", "shapewright.screen.materials.description",
                () -> {
                    if (minecraft == null || refuseTooBig()) return;
                    MaterialsScreen.Substitutor sub = ShapeMaterials.of(params.withSubstitutions(Map.of())).isEmpty()
                            ? null
                            : new MaterialsScreen.Substitutor() {
                                @Override
                                public Map<String, String> substitutions() {
                                    return params.substitutions();
                                }
                                @Override
                                public void setSubstitutions(Map<String, String> subs) {
                                    params = params.withSubstitutions(subs);
                                    refresh();
                                }
                                @Override
                                public Map<Item, Integer> recomputeRequired() {
                                    return preview.requiredItems(params);
                                }
                                @Override
                                public Map<String, Integer> unknownBlocks() {
                                    return ShapeMaterials.unknownBlocks(params);
                                }
                            };
                    minecraft.setScreen(new MaterialsScreen(this, preview.requiredItems(params), sub));
                });
        actions.child(w(materials).sizing(Sizing.fill(49), Sizing.fixed(CONTROL_H)));
        String exportText = I18n.get("shapewright.screen.export");
        ButtonComponent export = Ui.dropBtn(Component.literal(exportText), b -> Ui.openMenu(this, root, b, "",
                GhostCompat.isAvailable() ? List.of(".schem", ".litematic", ".nbt", GHOST) : List.of(".schem", ".litematic", ".nbt"),
                ext -> I18n.get(ext.equals(".schem") ? "shapewright.screen.export_schem"
                        : ext.equals(".litematic") ? "shapewright.screen.export_litematic"
                        : ext.equals(GHOST) ? "shapewright.screen.export_ghost" : "shapewright.screen.export_nbt"), this::export, () -> {}));
        w(export).sizing(Sizing.fill(49), Sizing.fixed(CONTROL_H));
        w(export).tooltip(wrapped(I18n.get("shapewright.screen.export_schem.description") + "\n"
                + I18n.get("shapewright.screen.export_litematic.description") + "\n"
                + I18n.get("shapewright.screen.export_nbt.description")));
        actions.child(w(export));
        panel.child(tools);
        panel.child(actions);
        return panel;
    }

    /** Rebuilds everything that depends on the design: list selection, settings, header, hints, views. */
    private void refresh() {
        if (editing >= params.parts().size()) editing = -1;
        String headerText = nameDraft != null && !nameDraft.isBlank() ? nameDraft : I18n.get(params.type().getNameKey());
        if (!params.parts().isEmpty()) headerText += "  ·  " + I18n.get(params.parts().size() == 1 ? "shapewright.screen.part_count.one" : "shapewright.screen.part_count", params.parts().size());
        header.text(Component.literal(fit(headerText, header.horizontalSizing().get().value)));
        if (sidebarList != null) fillSidebar();
        if (settings != null) fillSettings();
        hint = params.type() != ShapeType.SCHEMATIC && params.sizing() == ShapeParams.Sizing.CLICKS
                ? I18n.get("shapewright.screen.click_sizing_hint")
                : params.sizing() == ShapeParams.Sizing.PATH ? I18n.get("shapewright.screen.path_sizing_hint")
                : preview.cropEdit ? I18n.get(preview.view == ShapePreview.View.THREE_D ? "shapewright.screen.crop_hint_3d" : "shapewright.screen.crop_hint_slice")
                : editing >= 0 ? I18n.get(preview.view == ShapePreview.View.THREE_D
                        ? "shapewright.screen.drag_part_3d" : "shapewright.screen.drag_part_slice")
                : preview.view == ShapePreview.View.THREE_D
                ? I18n.get(ShapeLibrary.canResizeByHandles(params) ? "shapewright.screen.drag_resize_hint" : "shapewright.screen.drag_to_rotate")
                : "";
        fillViewTabs();
    }

    private void toggleCrop() {
        preview.cropEdit = !preview.cropEdit;
        preview.cropHover = preview.cropActive = -1;
        refresh();
    }

    private void fillViewTabs() {
        if (viewTabs == null) return;
        viewTabs.clearChildren();
        ShapePreview.View[] views = ShapePreview.View.values();
        List<Component> viewNames = new ArrayList<>();
        for (ShapePreview.View view : views) {
            viewNames.add(Component.translatable("shapewright.screen.view." + view.name().toLowerCase(Locale.ROOT)));
        }
        viewTabs.child(tipped(Ui.segmented(viewNames, preview.view.ordinal(), i -> {
            preview.view = views[i];
            preview.layer = -1;
            refresh();
        }), I18n.get("shapewright.screen.view.description")));
        gizmoTab.clearChildren();
        if (params.type() != ShapeType.SCHEMATIC || editing >= 0) preview.cropEdit = false;
        else {
            // Crop box: drag its faces to cut a schematic down to the part that is wanted
            gizmoTab.child(pill(I18n.get("shapewright.screen.crop"), preview.cropEdit, "shapewright.screen.crop.description",
                    this::toggleCrop).margins(Insets.right(4)));
        }
        // The axis gizmo at the anchor, in this preview and in the world
        boolean gizmo = ClientConfig.INSTANCE.shouldShowGizmo();
        gizmoTab.child(pill(I18n.get("shapewright.screen.gizmo"), gizmo, "shapewright.screen.gizmo.description", () -> {
            ClientConfig.INSTANCE.setShowGizmo(!gizmo);
            ClientConfig.INSTANCE.save();
            refresh();
        }));
    }

    // =========================================================================
    // Library: shape types, built-in designs and templates
    // =========================================================================

    private void fillLibrary(FlowLayout panel, int listW) {
        search = new WellParts.Field(Sizing.fill(100));
        w(search).verticalSizing(Sizing.fixed(CONTROL_H)).margins(Insets.bottom(4));
        search.setHint(Component.translatable("shapewright.screen.search"));
        Ui.clearOnRightClick(search);
        search.text(filter);
        search.onChanged().subscribe(text -> {
            filter = text;
            fillSidebar();
        });
        panel.child(w(search));
        // Keep the tabs and view toggle on a single line.
        librarySections = Containers.ltrTextFlow(Sizing.fill(100), Sizing.content());
        librarySections.gap(2);
        librarySections.margins(Insets.bottom(4));
        panel.child(librarySections);
        sidebarList = Containers.verticalFlow(Sizing.fixed(listW - SCROLLBAR_ROOM), Sizing.content());
        sidebarList.gap(gridLibrary ? CARD_GAP : 1);
        sidebarScroll = new KeepScroll(Sizing.fill(100), Sizing.expand(), sidebarList);
        sidebarScroll.wheelPixels(SIDEBAR_SCROLL_STEP);
        panel.child(sidebarScroll);
    }

    /** One tab above the library list; starters are hidden while a part's shape is being picked. */
    private void fillLibrarySections() {
        if (librarySections == null) return;
        librarySections.clearChildren();
        if (editing >= 0 && librarySection == LibrarySection.STARTERS) librarySection = LibrarySection.SHAPES;
        // While searching, every group shows with its own heading, so the tabs would only repeat them
        boolean hidden = !filter.trim().isEmpty();
        librarySections.margins(Insets.bottom(hidden ? 0 : 4));
        if (hidden) return;
        for (LibrarySection tab : LibrarySection.values()) {
            if (tab == LibrarySection.STARTERS && editing >= 0) continue;
            librarySections.child(WellParts.maskIcon(tab.mask, 18, I18n.get(tab.titleKey) + "\n" + I18n.get(tab.titleKey + ".description"),
                    () -> chooseLibraryTab(tab), tab == librarySection));
        }
        librarySections.child(WellParts.maskIcon(gridLibrary ? LIST_ICON : GRID_ICON, 18,
                I18n.get(gridLibrary ? "shapewright.library.list" : "shapewright.library.grid"),
                () -> { gridLibrary = !gridLibrary; rebuild(); }).id("library-view"));
    }

    private static final String[] GRID_ICON = {"###.###","###.###","###.###",".......","###.###","###.###","###.###"};
    private static final String[] LIST_ICON = {"#.#####",".......","#.#####",".......","#.#####"};

    /** Opens a tab of the library (the cards of shapes, starters, saved designs, favorites or recent picks). */
    private void chooseLibraryTab(LibrarySection tab) {
        librarySection = tab;
        fillSidebar();
        if (sidebarScroll != null) sidebarScroll.restore(0);
    }

    private enum LibrarySection {
        SHAPES("shapewright.library.tab.shapes", "...#...", ".##.##.", "#.....#", "##...##", "#.###.#", "#..#..#", ".#.#.#.", "..###.."),
        STARTERS("shapewright.library.tab.starters", "#..#..#", "#..#..#", "#######", ".#####.", ".##.##.", ".##.##.", ".##.##."),
        SAVED("shapewright.library.tab.saved", "######.", "#...#.#", "#####.#", "#.....#", "#.###.#", "#.#.#.#", "#######"),
        FAVOURITES("shapewright.library.tab.favorites", "...#...", "..###..", "#######", ".#####.", "..###..", ".##.##.", ".#...#."),
        RECENT("shapewright.library.tab.recent", "..###..", ".#...#.", "#..#..#", "#..##.#", "#.....#", ".#...#.", "..###..");

        final String titleKey;
        final String[] mask;

        LibrarySection(String titleKey, String... mask) {
            this.mask = mask;
            this.titleKey = titleKey;
        }
    }

    /**
     * One card of the library: a shape, a starter, a ready-made design, a saved template or preset, or a tool.
     *
     * @param key    names the entry for favorites and recents, or null when it cannot be starred
     * @param delete what the small cross on the card does, or null for no cross
     */
    private record Entry(@Nullable String key, String label, ShapeParams shape, boolean selected, Runnable select,
                         @Nullable Runnable delete, IntSupplier color, List<ClientTooltipComponent> help) {}

    /** A shape type's picture in the library: its default shape (a floor with a pattern, so it shows as a floor). */
    private static ShapeParams cardShape(ShapeType type) {
        ShapeParams base = ShapeParams.defaults(type);
        return type == ShapeType.FLOOR ? base.withSize(7).with("length", 7).with("outline", 1).with("pattern", 8) : base;
    }

    private static String keywords(ShapeType type) {
        String key = "shapewright.shape.keywords." + type.name().toLowerCase(Locale.ROOT);
        return I18n.exists(key) ? I18n.get(key) : "";
    }

    /** Hover help for a library card: the name, what it is, and small pictures of it (and a take or two on it). */
    private List<ClientTooltipComponent> help(String title, @Nullable String text, ShapeParams shape, int variations) {
        List<ClientTooltipComponent> lines = wrapped(text == null || text.isEmpty() ? title : title + "\n" + text);
        List<ShapeThumbs.ExampleStrip.Item> items = new ArrayList<>();
        items.add(new ShapeThumbs.ExampleStrip.Item(I18n.get("shapewright.example.default"), shape));
        int number = 0;
        if (variations > 0) {
            for (ShapeParams variation : ShapeLibrary.variations(shape, variations, shape.type().ordinal() + 11)) {
                items.add(new ShapeThumbs.ExampleStrip.Item(I18n.get("shapewright.example.variation", ++number), variation));
            }
        }
        lines.add(new ShapeThumbs.ExampleStrip(items, 68, true));
        return lines;
    }

    private Entry typeEntry(ShapeType type) {
        boolean selected = (editing >= 0 || templateName == null) && current().type() == type;
        String helpKey = "shapewright.library.help." + type.name().toLowerCase(Locale.ROOT);
        return new Entry(ShapeUserState.typeKey(type), I18n.get(type.getNameKey()), cardShape(type), selected, () -> selectType(type),
                null, WellParts.TEXT, help(I18n.get(type.getNameKey()), I18n.exists(helpKey) ? I18n.get(helpKey) : "", cardShape(type), 2));
    }

    private Entry starterEntry(ShapeLibrary.Starter starter) {
        String name = I18n.get(starter.nameKey());
        return new Entry(ShapeUserState.starterKey(starter.id()), name, starter.params(), editing < 0 && name.equals(nameDraft), () -> selectStarter(starter), null,
                WellParts.GREEN, help(name, I18n.get(starter.descriptionKey()), starter.params(), 2));
    }

    private Entry designEntry(ShapePresets.Preset design) {
        String name = presetLabel(design);
        return new Entry(ShapeUserState.designKey(design.id()), name, design.params(), false, () -> selectPreset(design), null,
                WellParts.BLUE, help(name, I18n.get("shapewright.library.design.description"), design.params(), 0));
    }

    private Entry templateEntry(ShapeClientState.Template template) {
        boolean selected = template.name().equals(templateName) && editing < 0;
        return new Entry(ShapeUserState.templateKey(template.name()), template.name(), template.params(), selected,
                () -> selectTemplate(template), () -> {
            ShapeClientState.deleteTemplate(template.name());
            if (template.name().equals(templateName)) templateName = null;
            ShapeTemplateStorage.save();
            refresh();
        }, WellParts.ACCENT, help(template.name(), I18n.get("shapewright.library.template.description"), template.params(), 0));
    }

    private Entry presetEntry(ShapeUserState.Preset preset) {
        return new Entry(null, preset.name(), preset.shape(), false, () -> applyPreset(preset), () -> {
            ShapeUserState.deletePreset(preset.name(), preset.shape().type());
            refresh();
        }, WellParts.VIOLET, help(preset.name(), I18n.get("shapewright.library.preset.description"), preset.shape(), 0));
    }

    /** A card that opens the Surface Designer on its Floor or Wall tab. */
    private Entry surfaceEntry(boolean wall) {
        String name = I18n.get(wall ? "shapewright.library.wall_designer" : "shapewright.library.floor_designer");
        ShapeParams shape = wall ? ShapeParams.defaults(ShapeType.BOX).withSize(5).with("length", 0).with("height", 5)
                : cardShape(ShapeType.FLOOR);
        return new Entry(null, name, shape, false, () -> openSurfaceDesigner(wall), null, WellParts.BLUE,
                help(name, I18n.get(wall ? "shapewright.library.wall_designer.description" : "shapewright.library.floor_designer.description"),
                        shape, 0));
    }

    /** A card that opens the {@link ThemedRoomsScreen}. */
    private Entry themedRoomsEntry() {
        String name = I18n.get("shapewright.themed_rooms.title");
        ShapeParams shape = cardShape(ShapeType.ARCH);
        return new Entry(null, name, shape, false, () -> {
            if (minecraft != null) minecraft.setScreen(new ThemedRoomsScreen(this, this::adoptRoom));
        }, null, WellParts.BLUE, help(name, I18n.get("shapewright.themed_rooms.card.description"), shape, 0));
    }

    /** A themed room picked for editing becomes the design. */
    private void adoptRoom(ShapeParams room, String name) {
        params = room;
        templateName = null;
        editing = -1;
        setName(name);
        preview.layer = -1;
        refresh();
    }

    /** Goes straight to the Surface Designer; the design it makes comes back here as a schematic. */
    private void openSurfaceDesigner(boolean wall) {
        if (minecraft == null) return;
        minecraft.setScreen(wall ? new FloorDesignerScreen(this, FloorDesignerScreen.Tab.WALL, this::adoptDesignedSchematic)
                : new FloorDesignerScreen(this, this::adoptDesignedSchematic));
    }

    /** What the Surface Designer hands back: the schematic it saved becomes the design. */
    void adoptDesignedSchematic(String name) {
        params = ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic(name);
        templateName = null;
        setName(name);
        preview.layer = -1;
    }

    /** The entry a favorite or recent key names, or null when it is gone (a deleted template). */
    private @Nullable Entry entryFor(String key) {
        int colon = key.indexOf(':');
        if (colon < 0) return null;
        String kind = key.substring(0, colon), id = key.substring(colon + 1);
        if (kind.equals("type")) {
            try {
                ShapeType type = ShapeType.valueOf(id);
                return type.pickable() ? typeEntry(type) : null;
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
        if (kind.equals("starter")) {
            for (ShapeLibrary.Starter s : ShapeLibrary.starters()) if (s.id().equals(id)) return starterEntry(s);
        } else if (kind.equals("design")) {
            for (ShapePresets.Preset d : ShapePresets.get()) if (d.id().equals(id)) return designEntry(d);
        } else if (kind.equals("template")) {
            for (ShapeClientState.Template t : ShapeClientState.getTemplates()) if (t.name().equals(id)) return templateEntry(t);
        }
        return null;
    }

    /** Stars or un-stars a library entry. */
    private void toggleFavourite(String key) {
        ShapeUserState.toggleFavourite(key);
        fillSidebar();
    }

    private void fillSidebar() {
        if (sidebarList == null) return;
        double keepScroll = sidebarScroll != null ? sidebarScroll.offset() : 0;
        sidebarList.clearChildren();
        int listW = sidebarList.horizontalSizing().get().value;
        String query = filter.trim().toLowerCase(Locale.ROOT);
        boolean searching = !query.isEmpty();
        fillLibrarySections();
        // Searching looks through the shapes, starters and saved designs, each under its own heading; otherwise only the chosen tab shows
        int shown = 0;
        if (searching || librarySection == LibrarySection.SHAPES) shown += fillShapeCards(listW, query, searching);
        if ((searching || librarySection == LibrarySection.STARTERS) && editing < 0) shown += fillStarterCards(listW, query, searching);
        if (searching || librarySection == LibrarySection.SAVED) shown += fillSavedCards(listW, query, searching);
        if (!searching && librarySection == LibrarySection.FAVOURITES) {
            shown += fillKeyCards(listW, ShapeUserState.favourites(), "shapewright.library.no_favorites");
        }
        if (!searching && librarySection == LibrarySection.RECENT) {
            shown += fillKeyCards(listW, ShapeUserState.recents(), "shapewright.library.no_recent");
            fillHistory(listW);
        }
        if (searching && shown == 0) {
            sidebarList.child(Ui.label(Component.translatable("shapewright.screen.no_matches"), WellParts.MUTED)
                    .maxWidth(listW).margins(Insets.left(3)));
        }
        if (sidebarScroll != null) sidebarScroll.restore(keepScroll);
    }

    /** The shapes by group, as cards; returns how many cards. */
    private int fillShapeCards(int listW, String query, boolean searching) {
        int shown = 0;
        if (editing >= 0) {
            // While a part is being edited, the list sets that part's shape
            sidebarList.child(Ui.label(Component.translatable("shapewright.screen.shapes_for_part", editing + 1), WellParts.MUTED)
                    .maxWidth(listW).margins(Insets.of(0, 3, 3, 0)));
        }
        for (ShapeLibrary.Category category : ShapeLibrary.Category.values()) {
            String categoryName = I18n.get(category.titleKey());
            List<Entry> entries = new ArrayList<>();
            for (ShapeType type : ShapeLibrary.inCategory(category)) {
                if (ShapeLibrary.matches(query, I18n.get(type.getNameKey()), categoryName, keywords(type))) entries.add(typeEntry(type));
            }
            if (category == ShapeLibrary.Category.SURFACES && editing < 0) {
                // The Surface Designer, one click away
                for (boolean wall : new boolean[]{false, true}) {
                    Entry tool = surfaceEntry(wall);
                    if (ShapeLibrary.matches(query, tool.label(), categoryName, "surface designer")) entries.add(tool);
                }
            }
            if (entries.isEmpty()) continue;
            shown += entries.size();
            if (groupHeading(sidebarList, "library.cat." + category.name(), categoryName, entries.size(), true, searching,
                    this::fillSidebar)) {
                cardGrid(sidebarList, entries, listW);
            }
        }
        return shown;
    }

    private int fillStarterCards(int listW, String query, boolean searching) {
        int shown = 0;
        List<Entry> starters = new ArrayList<>();
        Entry rooms = themedRoomsEntry();
        if (ShapeLibrary.matches(query, rooms.label(), "create factory building machines mod")) starters.add(rooms);
        for (ShapeLibrary.Starter s : ShapeLibrary.starters()) {
            if (ShapeLibrary.matches(query, I18n.get(s.nameKey()))) starters.add(starterEntry(s));
        }
        if (!starters.isEmpty()) {
            shown += starters.size();
            if (groupHeading(sidebarList, "library.starters", I18n.get("shapewright.library.group.starters"), starters.size(), true,
                    searching, this::fillSidebar)) {
                cardGrid(sidebarList, starters, listW);
            }
        }
        List<Entry> designs = new ArrayList<>();
        for (ShapePresets.Preset d : ShapePresets.get()) if (matches(presetLabel(d), query)) designs.add(designEntry(d));
        if (!designs.isEmpty()) {
            shown += designs.size();
            if (groupHeading(sidebarList, "library.designs", I18n.get("shapewright.library.group.designs"), designs.size(), true,
                    searching, this::fillSidebar)) {
                cardGrid(sidebarList, designs, listW);
            }
        }
        return shown;
    }

    private int fillSavedCards(int listW, String query, boolean searching) {
        int shown = 0;
        List<Entry> templates = new ArrayList<>();
        for (ShapeClientState.Template t : ShapeClientState.getTemplates()) if (matches(t.name(), query)) templates.add(templateEntry(t));
        shown += templates.size();
        if (groupHeading(sidebarList, "library.templates", I18n.get("shapewright.screen.templates"), templates.size(), true, searching,
                this::fillSidebar)) {
            if (templates.isEmpty()) {
                sidebarList.child(Ui.label(Component.translatable(searching ? "shapewright.screen.no_matches"
                        : "shapewright.screen.no_templates"), WellParts.MUTED).maxWidth(listW).margins(Insets.left(3)));
            } else {
                cardGrid(sidebarList, templates, listW);
            }
        }
        // Presets saved for the shape being edited
        List<Entry> presets = new ArrayList<>();
        for (ShapeUserState.Preset p : ShapeUserState.presets(current().type())) if (matches(p.name(), query)) presets.add(presetEntry(p));
        if (!presets.isEmpty()) {
            shown += presets.size();
            if (groupHeading(sidebarList, "library.presets", I18n.get("shapewright.library.group.presets",
                    I18n.get(current().type().getNameKey())), presets.size(), true, searching, this::fillSidebar)) {
                cardGrid(sidebarList, presets, listW);
            }
        }
        return shown;
    }

    /** Cards for favorites or recent picks; says so when there are none. */
    private int fillKeyCards(int listW, List<String> keys, String emptyKey) {
        List<Entry> entries = new ArrayList<>();
        for (String key : keys) {
            Entry entry = entryFor(key);
            if (entry != null) entries.add(entry);
        }
        if (entries.isEmpty()) {
            sidebarList.child(Ui.label(Component.translatable(emptyKey), WellParts.MUTED).maxWidth(listW).margins(Insets.left(3)));
            return 0;
        }
        cardGrid(sidebarList, entries, listW);
        return entries.size();
    }

    /** The steps of this session's design: click one to go there (Ctrl+Z / Ctrl+Y walk the same list). */
    private void fillHistory(int listW) {
        trackChanges();
        List<Snapshot> past = new ArrayList<>(undo), future = new ArrayList<>(redo);
        if (past.isEmpty() && future.isEmpty()) return;
        if (!groupHeading(sidebarList, "library.history", I18n.get("shapewright.library.group.history"), past.size() + future.size(),
                true, false, this::fillSidebar)) return;
        FlowLayout rows = Containers.verticalFlow(Sizing.fixed(listW), Sizing.content());
        rows.gap(1);
        int shownFuture = Math.min(future.size(), 8);
        for (int j = shownFuture - 1; j >= 0; j--) {
            int steps = j + 1;
            Snapshot s = future.get(j);
            rows.child(listRow(historyText(s.params()), WellParts.MUTED, false, () -> {
                for (int k = 0; k < steps; k++) redo();
            }, null, s.params(), listW));
        }
        rows.child(listRow(I18n.get("shapewright.library.history_now"), WellParts.ACCENT, true, () -> {}, null, params, listW));
        for (int i = 0; i < Math.min(past.size(), 12); i++) {
            int steps = i + 1;
            Snapshot s = past.get(i);
            rows.child(listRow(historyText(s.params()), WellParts.TEXT, false, () -> {
                for (int k = 0; k < steps; k++) undo();
            }, null, s.params(), listW));
        }
        sidebarList.child(rows);
    }

    private String historyText(ShapeParams shape) {
        return ShapeLibrary.summary(shape, I18n.get(shape.type().getNameKey()), partsText(shape));
    }

    private static String partsText(ShapeParams shape) {
        int n = shape.parts().size();
        return n == 0 ? "" : I18n.get(n == 1 ? "shapewright.screen.part_count.one" : "shapewright.screen.part_count", n);
    }

    /** Lays cards out in rows as wide as the list: two columns when there is room, else one wide card per row. */
    private void cardGrid(FlowLayout parent, List<Entry> entries, int listW) {
        if (!gridLibrary) {
            for (Entry entry : entries) parent.child(card(entry, listW));
            return;
        }
        int cols = Math.max(1, (listW + CARD_GAP) / (CARD_MIN_W + CARD_GAP));
        int cardW = (listW - (cols - 1) * CARD_GAP) / cols;
        for (int i = 0; i < entries.size(); i += cols) {
            FlowLayout row = Containers.horizontalFlow(Sizing.fixed(listW), Sizing.content());
            row.gap(CARD_GAP);
            for (int k = i; k < Math.min(entries.size(), i + cols); k++) row.child(card(entries.get(k), cardW));
            parent.child(row);
        }
    }

    /** A library card: a picture, the name, a star for favorites (and a cross for what can be deleted). Click to use it, hover for help. */
    private FlowLayout card(Entry entry, int w) {
        boolean wide = !gridLibrary || w >= 120;
        int thumb = gridLibrary ? CARD_THUMB : THUMB;
        FlowLayout card = wide ? Containers.horizontalFlow(Sizing.fixed(w), Sizing.fixed(thumb + (gridLibrary ? 8 : 2)))
                : Containers.verticalFlow(Sizing.fixed(w), Sizing.fixed(CARD_THUMB + 9 + ROW_ICON));
        card.padding(gridLibrary ? Insets.of(3) : Insets.of(1, 1, 2, 2));
        card.gap(2);
        WellParts.row(card, entry.selected(), entry.select());
        card.tooltip(entry.help());
        if (entry.key() != null) card.id(entry.key());

        FlowLayout tools = Containers.horizontalFlow(Sizing.content(), Sizing.content());
        tools.gap(1).verticalAlignment(VerticalAlignment.CENTER);
        if (entry.key() != null) {
            String key = entry.key();
            boolean on = ShapeUserState.isFavourite(key);
            tools.child(ShapeThumbs.star(on, ROW_ICON, I18n.get(on ? "shapewright.library.favorite_remove" : "shapewright.library.favorite_add"),
                    () -> toggleFavourite(key)));
        }
        if (entry.delete() != null) {
            tools.child(WellParts.icon(KitSprites.Icon.CLEAR, ROW_ICON, I18n.get("shapewright.screen.delete_template"), entry.delete()));
        }
        int toolsW = (entry.key() != null ? ROW_ICON + 1 : 0) + (entry.delete() != null ? ROW_ICON + 1 : 0);
        if (wide) {
            card.verticalAlignment(VerticalAlignment.CENTER);
            card.child(new ShapeThumbs.Thumb(entry.shape(), thumb));
            card.child(fittedLabel(entry.label(), WellParts.onRow(entry.selected(), entry.color()), w - 6 - thumb - 6 - toolsW));
            card.child(Ui.hspace());
            card.child(tools);
        } else {
            card.horizontalAlignment(HorizontalAlignment.CENTER);
            card.child(new ShapeThumbs.Thumb(entry.shape(), thumb));
            FlowLayout line = Containers.horizontalFlow(Sizing.fixed(w - 6), Sizing.fixed(ROW_ICON));
            line.verticalAlignment(VerticalAlignment.CENTER);
            line.child(fittedLabel(entry.label(), WellParts.onRow(entry.selected(), entry.color()), w - 6 - toolsW - 2));
            line.child(Ui.hspace());
            line.child(tools);
            card.child(line);
        }
        return card;
    }

    private static boolean matches(String name, String query) {
        return query.isEmpty() || name.toLowerCase(Locale.ROOT).contains(query);
    }

    /**
     * A small top-down picture of a design: THUMB x THUMB colors (0 = empty), higher blocks lighter.
     * Parts with their own block show its color.
     */
    private static int[] thumbnail(ShapeParams params) {
        if (THUMBNAILS.size() > 512) THUMBNAILS.clear();
        return THUMBNAILS.computeIfAbsent(params, p -> {
            int[] pixels = new int[THUMB * THUMB];
            var labels = ShapeGenerator.generateLabeled(p, 256, SchematicLibrary::cells);
            if (labels.isEmpty()) return pixels;
            int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
            int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
            for (Cell c : labels.keySet()) {
                minX = Math.min(minX, c.x()); maxX = Math.max(maxX, c.x());
                minZ = Math.min(minZ, c.z()); maxZ = Math.max(maxZ, c.z());
                minY = Math.min(minY, c.y()); maxY = Math.max(maxY, c.y());
            }
            int span = Math.max(maxX - minX, maxZ - minZ) + 1;
            // The highest block of every column, then each thumbnail pixel looks up its column (no gaps when a small shape is enlarged)
            Map<Long, Map.Entry<Cell, Integer>> highest = new HashMap<>();
            for (var e : labels.entrySet()) {
                Cell c = e.getKey();
                highest.merge((((long) c.x() << 32) ^ (c.z() & 0xFFFFFFFFL)), e, (a, b) -> b.getKey().y() > a.getKey().y() ? b : a);
            }
            for (int i = 0; i < THUMB * THUMB; i++) {
                int cx = minX + (i % THUMB) * span / THUMB, cz = minZ + (i / THUMB) * span / THUMB;
                var e = highest.get((((long) cx << 32) ^ (cz & 0xFFFFFFFFL)));
                if (e == null) continue;
                Cell c = e.getKey();
                int base = 0xE8A33D;
                Integer label = e.getValue();
                if (label != null && label >= 0 && label < p.parts().size() && !p.parts().get(label).block().isEmpty()) {
                    Item item = itemOf(p.parts().get(label).block());
                    if (item != null) base = BlockColorCache.colorOf(item);
                }
                float light = maxY == minY ? 1f : 0.55f + 0.45f * (c.y() - minY) / (maxY - minY);
                int r = (int) (((base >> 16) & 0xFF) * light), g = (int) (((base >> 8) & 0xFF) * light), b = (int) ((base & 0xFF) * light);
                pixels[i] = 0xFF000000 | r << 16 | g << 8 | b;
            }
            return pixels;
        });
    }

    /** A shape type's default shape lying flat, so upright ones (arch, wheel, text) show their outline from above. */
    private static ShapeParams typeIcon(ShapeType type) {
        return ShapeParams.defaults(type).withOrientation(ShapeParams.Orientation.FLAT);
    }

    /** Thumbnails built so far this frame; building one generates the whole shape, so only a few are done per frame. */
    private static int thumbnailBudget;

    /**
     * Draws a design's thumbnail; a file icon when it has no blocks of its own (a schematic). The pixels are merged
     * into a few rectangles once, so drawing a row costs a handful of fills instead of one per pixel.
     */
    private static class ThumbnailComponent extends BaseComponent {
        private final ShapeParams params;
        /** x, y, width, height, color per rectangle; null until built. */
        private int[] rects;
        private boolean file;

        ThumbnailComponent(ShapeParams params) {
            this.params = params;
            sizing(Sizing.fixed(THUMB), Sizing.fixed(THUMB));
        }

        private void build() {
            int[] pixels = thumbnail(params);
            file = true;
            for (int p : pixels) if (p != 0) { file = false; break; }
            List<int[]> out = new ArrayList<>();
            boolean[] used = new boolean[pixels.length];
            for (int py = 0; py < THUMB; py++) {
                for (int px = 0; px < THUMB; px++) {
                    int i = py * THUMB + px;
                    if (pixels[i] == 0 || used[i]) continue;
                    int w = 1;
                    while (px + w < THUMB && !used[i + w] && pixels[i + w] == pixels[i]) w++;
                    int h = 1;
                    grow:
                    while (py + h < THUMB) {
                        for (int k = 0; k < w; k++) if (used[(py + h) * THUMB + px + k] || pixels[(py + h) * THUMB + px + k] != pixels[i]) break grow;
                        h++;
                    }
                    for (int dy = 0; dy < h; dy++) for (int dx = 0; dx < w; dx++) used[(py + dy) * THUMB + px + dx] = true;
                    out.add(new int[]{px, py, w, h, pixels[i]});
                }
            }
            rects = new int[out.size() * 5];
            for (int r = 0; r < out.size(); r++) System.arraycopy(out.get(r), 0, rects, r * 5, 5);
        }

        @Override
        public void draw(OwoUIDrawContext context, int mouseX, int mouseY, float partialTicks, float delta) {
            context.fill(x, y, x + THUMB, y + THUMB, WellParts.CUTOUT_BG);
            if (rects == null) {
                if (thumbnailBudget <= 0) return; // a later frame builds it
                thumbnailBudget--;
                build();
            }
            if (file) {
                // A page with a folded corner
                context.fill(x + 4, y + 2, x + 10, y + 14, 0xFF8A8A8A);
                context.fill(x + 10, y + 5, x + 12, y + 14, 0xFF8A8A8A);
                context.fill(x + 10, y + 2, x + 12, y + 5, 0xFF5A5A5A);
                for (int line = 0; line < 3; line++) context.fill(x + 6, y + 6 + line * 2, x + 10, y + 7 + line * 2, 0xFF4A4A4A);
                return;
            }
            for (int r = 0; r < rects.length; r += 5) {
                context.fill(x + rects[r], y + rects[r + 1], x + rects[r] + rects[r + 2], y + rects[r + 1] + rects[r + 3], rects[r + 4]);
            }
        }
    }

    /** A clickable list line with a thumbnail, highlighted when selected or hovered, with an optional delete button. */
    private FlowLayout listRow(String text, IntSupplier color, boolean selected, Runnable select, @Nullable Runnable delete,
                               ShapeParams thumbnail, int rowW) {
        FlowLayout row = Containers.horizontalFlow(Sizing.fill(100), Sizing.fixed(ROW_H));
        row.verticalAlignment(VerticalAlignment.CENTER).padding(Insets.horizontal(2));
        WellParts.row(row, selected, select);
        row.child(new ThumbnailComponent(thumbnail).margins(Insets.right(4)));
        row.child(fittedLabel(text, WellParts.onRow(selected, color), rowW - THUMB - 10 - (delete != null ? ROW_ICON + 2 : 0)));
        if (delete != null) {
            row.child(Ui.hspace());
            row.child(WellParts.icon(KitSprites.Icon.CLEAR, ROW_ICON, I18n.get("shapewright.screen.delete_template"), delete));
        }
        return row;
    }

    // =========================================================================
    // Settings
    // =========================================================================

    private void fillSettings() {
        if (settings == null) return;
        // Basic mode leaves out the advanced rows (and the sections that only hold such rows)
        List<Row> rows = rows().stream().filter(r -> advanced || (!r.advanced() && !r.section().advancedOnly)).toList();
        measure(rows);
        int contentW = cols * (labelW + fieldW) + (cols - 1) * COL_GAP;
        double keepScroll = settingsScroll != null ? settingsScroll.offset() : 0;
        settings.clearChildren();
        if (!params.parts().isEmpty()) settings.child(partsList(contentW));
        fillSections(rows, contentW);
        FlowLayout variations = variationsBlock(contentW);
        if (variations != null) settings.child(variations);
        if (settingsScroll != null) settingsScroll.restore(keepScroll);
    }

    /** The collapsible groups of settings. */
    private void fillSections(List<Row> rows, int contentW) {
        for (Section section : Section.values()) {
            List<Row> inSection = rows.stream().filter(r -> r.section() == section).toList();
            if (inSection.isEmpty()) continue;
            String title = section == Section.PART
                    ? I18n.get("shapewright.screen.section.part", editing + 1, I18n.get(current().type().getNameKey()))
                    : I18n.get("shapewright.screen.section." + section.name().toLowerCase(Locale.ROOT));
            int changed = (int) inSection.stream().filter(Row::changed).count();
            FlowLayout heading = Containers.verticalFlow(Sizing.fixed(contentW), Sizing.content());
            if (!groupHeading(heading, "settings." + section.name(), fit(title, contentW - 40), changed, section.openByDefault, false, this::fillSettings)) {
                settings.child(heading);
                continue;
            }
            settings.child(heading);
            // Rows fill the first column, then the second
            FlowLayout columns = Containers.horizontalFlow(Sizing.content(), Sizing.content());
            columns.gap(COL_GAP);
            int perColumn = (inSection.size() + cols - 1) / cols;
            for (int c = 0; c < cols; c++) {
                FlowLayout column = Containers.verticalFlow(Sizing.fixed(labelW + fieldW), Sizing.content());
                column.gap(2);
                for (int i = c * perColumn; i < Math.min(inSection.size(), (c + 1) * perColumn); i++) column.child(settingRow(inSection.get(i)));
                columns.child(column);
            }
            settings.child(columns);
        }
    }

    private io.wispforest.owo.ui.core.Component addPartButton() {
        String addText = settingsMaxW >= 195 ? I18n.get("shapewright.screen.add_part_button") : "+";
        ButtonComponent add = Ui.flatBtn(Component.literal(addText),
                b -> Ui.openMenu(this, root, b, "", Arrays.stream(ShapeType.values()).filter(ShapeType::pickable).toList(), t -> I18n.get(t.getNameKey()), this::addPart, () -> {}));
        add.active(params.parts().size() < ShapeParams.MAX_PARTS);
        io.wispforest.owo.ui.core.Component addButton = tipped(w(add).sizing(Sizing.fixed(font.width(addText) + 12), Sizing.fixed(CONTROL_H)),
                I18n.get("shapewright.screen.add_part"));
        addButton.id("shape-add-part");
        return addButton;
    }

    private FlowLayout partsList(int width) {
        FlowLayout list = Containers.verticalFlow(Sizing.fixed(width), Sizing.content());
        list.gap(1);
        String title = I18n.get("shapewright.screen.section.parts") + "  " + params.parts().size();
        if (!groupHeading(list, "settings.PARTS", title, 0, true, false, this::fillSettings)) return list;
        for (int i = -1; i < params.parts().size(); i++) list.child(partRow(i, width));
        return list;
    }

    /**
     * Takes on the design with other sizes and settings, as pictures to click (Ctrl+Z undoes the pick). Folded away by default in
     * Advanced mode; null for shapes that cannot be reshaped by numbers, and while a part is being edited.
     */
    private @Nullable FlowLayout variationsBlock(int contentW) {
        if (editing >= 0) return null;
        List<ShapeParams> variations = ShapeLibrary.variations(params, 4, variationSeed);
        if (variations.isEmpty()) return null;
        FlowLayout box = Containers.verticalFlow(Sizing.fixed(contentW), Sizing.content());
        box.gap(2);
        box.margins(Insets.top(4));
        if (!groupHeading(box, "settings.VARIATIONS", I18n.get("shapewright.screen.variations"), 0, !advanced, false, this::fillSettings)) {
            return box;
        }
        int n = Math.max(16, Math.min(CARD_THUMB + 8, (contentW - 3 * 4 - 4 * 8) / 4));
        FlowLayout strip = Containers.horizontalFlow(Sizing.fixed(contentW), Sizing.content());
        strip.gap(4).verticalAlignment(VerticalAlignment.CENTER);
        for (ShapeParams variation : variations) {
            FlowLayout cell = Containers.verticalFlow(Sizing.fixed(n + 8), Sizing.fixed(n + 8));
            cell.padding(Insets.of(4));
            WellParts.row(cell, false, () -> {
                params = variation.withSizing(params.sizing());
                preview.layer = -1;
                refresh();
            });
            cell.tooltip(wrapped(I18n.get("shapewright.screen.variations.apply")));
            cell.child(new ShapeThumbs.Thumb(variation, n));
            strip.child(cell);
        }
        box.child(strip);
        // On a row of its own: the four pictures take the whole width of a narrow column
        ButtonComponent reroll = Ui.flatBtn(Component.literal(I18n.get("shapewright.screen.reroll")), b -> {
            variationSeed++;
            fillSettings();
        });
        box.child(tipped(w(reroll).sizing(Sizing.fixed(font.width(I18n.get("shapewright.screen.reroll")) + 12), Sizing.fixed(CONTROL_H)),
                I18n.get("shapewright.screen.reroll.description")));
        return box;
    }

    /** Uses a saved preset on the shape being edited (the main shape keeps its parts and how it is sized). */
    private void applyPreset(ShapeUserState.Preset preset) {
        ShapeParams shape = editing < 0 ? preset.shape().withSizing(params.sizing()) : preset.shape();
        setCurrent(shape);
        preview.layer = -1;
        refresh();
    }

    /** The presets row: pick one saved for this shape, save the shape's settings as a new one, or delete one. */
    private io.wispforest.owo.ui.core.Component presetControl() {
        ShapeType type = current().type();
        List<ShapeUserState.Preset> saved = ShapeUserState.presets(type);
        String save = "+ " + I18n.get("shapewright.screen.preset_save");
        List<Runnable> actions = new ArrayList<>();
        List<String> names = new ArrayList<>();
        names.add(save);
        actions.add(() -> {
            ShapeUserState.savePreset(chosenName(), current());
            refresh();
        });
        for (ShapeUserState.Preset p : saved) {
            names.add(p.name());
            actions.add(() -> applyPreset(p));
        }
        for (ShapeUserState.Preset p : saved) {
            names.add("− " + I18n.get("shapewright.screen.preset_delete", p.name()));
            actions.add(() -> {
                ShapeUserState.deletePreset(p.name(), type);
                refresh();
            });
        }
        String shown = fit(I18n.get("shapewright.screen.presets_button", saved.size()), fieldW - DROP_EXTRA);
        ButtonComponent button = Ui.dropBtn(Component.literal(shown), b -> Ui.openMenu(this, root, b, "", names, n -> n,
                n -> actions.get(names.indexOf(n)).run(), () -> {}));
        return w(button).sizing(Sizing.fixed(fieldW), Sizing.fixed(CONTROL_H));
    }

    /** The blocks row: what the shape is built with, and a button that picks a palette for it. */
    private io.wispforest.owo.ui.core.Component blocksControl() {
        FlowLayout flow = Containers.horizontalFlow(Sizing.fixed(fieldW), Sizing.fixed(ROW_H));
        flow.gap(2).verticalAlignment(VerticalAlignment.CENTER);
        BlockPalette active = PaletteClientState.getActive();
        List<Item> blocks = active != null && minecraft != null && minecraft.player != null ? active.resolve(minecraft.player) : List.of();
        int swatches = Math.min(2, blocks.size());
        for (int i = 0; i < swatches; i++) {
            FlowLayout slot = Containers.verticalFlow(Sizing.fixed(18), Sizing.fixed(18));
            slot.surface(WellParts.slot()).padding(Insets.of(1));
            slot.child(Components.item(new ItemStack(blocks.get(i))).sizing(Sizing.fixed(16), Sizing.fixed(16)));
            flow.child(slot);
        }
        String text = I18n.get(active != null ? "shapewright.screen.blocks_palette" : "shapewright.screen.blocks_held");
        flow.child(fixedButton(text, fieldW - swatches * 20, this::choosePalette));
        return flow;
    }

    /** Opens the Block Palette screen to pick the blocks this shape is built with; what is picked is used (and switched on) at once. */
    private void choosePalette() {
        if (minecraft == null) return;
        minecraft.setScreen(new PaletteScreen(this, PaletteClientState.getPalette(), picked -> {
            PaletteClientState.setPalette(picked);
            PaletteClientState.setEnabled(true);
        }));
    }

    private FlowLayout partRow(int index, int width) {
        ShapeParams shape = index < 0 ? params : params.parts().get(index).shape();
        FlowLayout row = Containers.horizontalFlow(Sizing.fill(100), Sizing.fixed(ROW_H));
        row.verticalAlignment(VerticalAlignment.CENTER).padding(Insets.horizontal(2));
        boolean selected = index == editing;
        WellParts.row(row, selected, () -> {
            editing = index;
            refresh();
        });
        row.child(new ThumbnailComponent(typeIcon(shape.type())).margins(Insets.right(4)));
        String name = index < 0 ? I18n.get("shapewright.screen.main_shape") + ": "
                + (shape.name().isEmpty() ? I18n.get(shape.type().getNameKey()) : shape.name())
                : partLabel(index);
        // The row's padding, the picture and the eye button
        int room = width - 4 - THUMB - 4 - ROW_ICON - 2;
        if (index >= 0) {
            ShapeParams.Operation op = params.parts().get(index).operation();
            String opText = I18n.get(op.getNameKey());
            room -= font.width(opText) + 4 + ROW_ICON + 1;
            row.child(fittedLabel(name, WellParts.onRow(selected, WellParts.TEXT), room));
            row.child(Ui.hspace());
            row.child(Ui.label(Component.literal(opText), WellParts.onRow(selected, operationColor(op))).margins(Insets.right(4)));
            row.child(eyeButton(index, shape.hidden()).margins(Insets.right(1)));
            row.child(WellParts.icon(KitSprites.Icon.CLEAR, ROW_ICON, I18n.get("shapewright.screen.remove_part"), () -> removePart(index)));
        } else {
            row.child(fittedLabel(name, WellParts.onRow(selected, WellParts.TEXT), room));
            row.child(Ui.hspace());
            row.child(eyeButton(index, shape.hidden()));
        }
        return row;
    }

    /** The hide/show toggle on a shape's row (index -1 is the main shape): a closed eye when the shape is hidden. */
    private io.wispforest.owo.ui.core.Component eyeButton(int index, boolean hidden) {
        return WellParts.maskIcon(hidden ? WellParts.EYE_CLOSED : WellParts.EYE, ROW_ICON,
                I18n.get(hidden ? "shapewright.screen.show_shape" : "shapewright.screen.hide_shape"), () -> {
            if (index < 0) params = params.withHidden(!params.hidden());
            else params = params.withPart(index, params.parts().get(index).withShape(params.parts().get(index).shape().withHidden(!hidden)));
            refresh();
        });
    }

    private static IntSupplier operationColor(ShapeParams.Operation op) {
        return switch (op) {
            case UNITE -> WellParts.GREEN;
            case SUBTRACT -> WellParts.RED;
            case INTERSECT -> WellParts.BLUE;
            case EXCLUDE -> WellParts.VIOLET;
        };
    }

    private FlowLayout settingRow(Row row) {
        if (row.fullWidth()) {
            FlowLayout box = Containers.verticalFlow(Sizing.fixed(labelW + fieldW), Sizing.content());
            box.child(row.control().get());
            return box;
        }
        FlowLayout line = Containers.horizontalFlow(Sizing.fixed(labelW + fieldW), Sizing.fixed(ROW_H));
        line.verticalAlignment(VerticalAlignment.CENTER);
        String shown = fit(row.label(), labelW - 6);
        LabelComponent label = WellParts.label(shown, WellParts.TEXT);
        label.horizontalSizing(Sizing.fixed(labelW));
        // Hover: the full name when it is cut short, and what the setting does
        String tip = row.tooltipKey() != null && I18n.exists(row.tooltipKey()) ? I18n.get(row.tooltipKey()) : "";
        if (!shown.equals(row.label())) tip = tip.isEmpty() ? row.label() : row.label() + "\n" + tip;
        List<ClientTooltipComponent> help = tip.isEmpty() ? new ArrayList<>() : wrapped(tip);
        // Small pictures of the shape with the setting at a few values
        if (row.exampleKey() != null) {
            List<ShapeThumbs.ExampleStrip.Item> items = exampleItems(row.exampleKey());
            if (items.size() >= 2) help.add(new ShapeThumbs.ExampleStrip(items, 44));
        }
        if (!help.isEmpty()) label.tooltip(help);
        line.child(label);
        line.child(row.control().get());
        return line;
    }

    /** The labelled pictures for a setting's hover help: the shape being edited with the setting at a few values. */
    private List<ShapeThumbs.ExampleStrip.Item> exampleItems(String key) {
        List<ShapeThumbs.ExampleStrip.Item> items = new ArrayList<>();
        ShapeType.ParamSpec spec = null;
        for (ShapeType.ParamSpec s : current().type().params) if (s.key().equals(key)) spec = s;
        for (ShapeLibrary.Example example : ShapeLibrary.examples(current(), key)) {
            String tag = example.tag();
            String text = tag;
            if (tag.startsWith("option:")) {
                int option = Integer.parseInt(tag.substring("option:".length()));
                text = key.equals("hollow") ? I18n.get(option == 1 ? "options.on" : "options.off")
                        : key.equals("orientation") ? I18n.get(ShapeParams.Orientation.values()[option].getNameKey())
                        : spec != null ? I18n.get(spec.getOptionKey(option)) : tag;
            }
            items.add(new ShapeThumbs.ExampleStrip.Item(text, example.shape()));
        }
        return items;
    }

    /**
     * Label column as wide as the longest label and controls as wide as the longest choice, within limits;
     * two columns when the preview keeps enough room, else one column squeezed into the room there is.
     */
    private void measure(List<Row> rows) {
        labelW = MIN_LABEL_W;
        for (Row row : rows) {
            if (!row.fullWidth()) labelW = Math.max(labelW, font.width(row.label()) + 8);
        }
        labelW = Math.min(labelW, MAX_LABEL_W);
        fieldW = MIN_FIELD_W;
        for (ShapeType.ParamSpec spec : current().type().params) {
            for (int i = 0; i < spec.options().size(); i++) fieldW = Math.max(fieldW, font.width(I18n.get(spec.getOptionKey(i))) + 22);
        }
        for (ShapeParams.Orientation o : ShapeParams.Orientation.values()) fieldW = Math.max(fieldW, font.width(I18n.get(o.getNameKey())) + 22);
        for (ShapeParams.Sizing z : ShapeParams.Sizing.values()) fieldW = Math.max(fieldW, font.width(I18n.get(z.getNameKey())) + 22);
        fieldW = Math.min(fieldW, MAX_FIELD_W);
        int twoColumns = 2 * (labelW + fieldW) + COL_GAP;
        cols = !compact && settingsMaxW - twoColumns >= TWO_COLUMN_PREVIEW_W - MIN_PREVIEW_W ? 2 : 1;
        int over = labelW + fieldW - settingsMaxW;
        if (cols == 1 && over > 0) {
            // Names first: a control stays usable at its smallest width, a cut name does not read
            int named = Math.min(labelW, Math.min(NAMED_LABEL_W, settingsMaxW - MIN_FIELD_W));
            labelW = Math.max(Math.max(MIN_LABEL_W, named), labelW - (over + 1) / 2);
            fieldW = Math.max(MIN_FIELD_W, settingsMaxW - labelW);
        }
    }

    /** All settings for what is being edited. */
    private List<Row> rows() {
        List<Row> list = new ArrayList<>();
        if (editing >= 0) {
            list.add(new Row(Section.PART, I18n.get("shapewright.screen.operation"), null, () -> choice(
                    I18n.get(currentPart().operation().getNameKey()), ShapeParams.Operation.values(), o -> I18n.get(o.getNameKey()),
                    o -> setCurrentPart(currentPart().withOperation(o)))));
            String[] axes = {"x", "y", "z"};
            for (int a = 0; a < 3; a++) {
                int axis = a;
                list.add(new Row(Section.PART, I18n.get("shapewright.screen.offset_" + axes[a]), null,
                        () -> number(offset(currentPart(), axis), 1, true, v -> setCurrentPart(withOffset(currentPart(), axis, (int) v)))));
            }
            list.add(new Row(Section.PART, I18n.get("shapewright.screen.center_part"), "shapewright.screen.center_part.description",
                    this::centerButtons));
            list.add(new Row(Section.PART, I18n.get("shapewright.screen.off_center"), "shapewright.screen.off_center.description",
                    this::offCenterReadout));
            int index = editing;
            list.add(new Row(Section.PART, I18n.get("shapewright.screen.part_block"), "shapewright.screen.part_block.description",
                    () -> blockControl(currentPart().block(), "shapewright.screen.pick_part_block",
                            id -> params = params.withPart(index, params.parts().get(index).withBlock(id)))));
            if (FramedCompat.isAvailable()) {
                list.add(new Row(Section.PART, I18n.get("shapewright.screen.part_camo"), "shapewright.screen.part_camo.description",
                        () -> blockControl(currentPart().camo(), "shapewright.screen.pick_part_camo",
                                id -> params = params.withPart(index, params.parts().get(index).withCamo(id)))));
            }
            list.add(new Row(Section.PART, I18n.get("shapewright.screen.part_repeat"), "shapewright.screen.part_repeat.description",
                    currentPart().repeat() > 1, () -> number(currentPart().repeat(), 1, true, v -> setCurrentPart(currentPart().withRepeat((int) v)))));
        }

        // Mirror: one row of X / Y / Z pills, and for each axis that is on, where its plane is (twice its position: 0 is the anchor)
        String[] mirrorAxes = {"x", "y", "z"};
        boolean mirrored = current().mirror().get(0) != null || current().mirror().get(1) != null || current().mirror().get(2) != null;
        list.add(new Row(Section.DESIGN, I18n.get("shapewright.screen.mirror"), "shapewright.screen.mirror.description", mirrored,
                this::mirrorPills));
        for (int a = 0; a < 3; a++) {
            int axis = a;
            Integer plane = current().mirror().get(axis);
            if (plane != null) {
                list.add(new Row(Section.DESIGN, I18n.get("shapewright.screen.mirror_plane_" + mirrorAxes[a]), "shapewright.screen.mirror_plane.description",
                        () -> number(current().mirror().get(axis) == null ? 0 : current().mirror().get(axis), 1, true,
                                v -> setCurrent(current().withMirror(current().mirror().with(axis, (int) v))))));
            }
        }

        ShapeType type = current().type();
        if (type == ShapeType.SCHEMATIC) {
            list.add(new Row(Section.DESIGN, I18n.get("shapewright.shape.param.file"), "shapewright.screen.schematic.description",
                    this::schematicControl));
            list.add(new Row(Section.DESIGN, I18n.get("shapewright.screen.library_row"), "shapewright.screen.library.description",
                    () -> fixedButton(I18n.get("shapewright.screen.library_open"), fieldW, () -> {
                        if (minecraft != null) minecraft.setScreen(new SchematicLibraryScreen(this, current().schematic(),
                                this::pickSchematic));
                    })));
            list.add(new Row(Section.DESIGN, I18n.get("shapewright.screen.reload_schematics_row"), "shapewright.screen.reload_schematics.description",
                    () -> fixedButton(I18n.get("shapewright.screen.reload_schematics"), fieldW, () -> { SchematicLibrary.refresh(); rebuild(); })));
            if (GhostCompat.canImport() && !GhostCompat.ids().isEmpty()) {
                list.add(new Row(Section.DESIGN, I18n.get("shapewright.screen.ghost_row"), "shapewright.screen.ghost_import.description",
                        () -> choice(I18n.get("shapewright.screen.ghost_import"), GhostCompat.ids().toArray(new String[0]), n -> n, this::importGhost)));
            }
            list.add(new Row(Section.DESIGN, I18n.get("shapewright.screen.pixel_art_row"), "shapewright.screen.pixel_art.description",
                    () -> fixedButton(I18n.get("shapewright.screen.pixel_art_open"), fieldW, () -> {
                        if (minecraft != null) minecraft.setScreen(new PixelArtScreen(this, this::pickSchematic));
                    })));
        } else {
            if (type == ShapeType.EQUATION) {
                list.add(new Row(Section.DESIGN, I18n.get("shapewright.equation.studio.row"), "shapewright.equation.studio.row.description",
                        () -> fixedButton(I18n.get("shapewright.equation.studio.open"), fieldW, () -> {
                            if (minecraft != null) {
                                minecraft.setScreen(new EquationStudioScreen(this, current(), updated -> {
                                    setCurrent(updated);
                                    preview.layer = -1;
                                }));
                            }
                        })));
                list.add(new Row(Section.DESIGN, I18n.get("shapewright.equation.examples"), "shapewright.equation.examples.description", () -> {
                    String currentPreset = EquationPresets.match(current())
                            .map(p -> I18n.get(p.nameKey()))
                            .orElse(I18n.get("shapewright.equation.custom"));
                    return choice(currentPreset, EquationPresets.ALL.toArray(EquationPresets.Preset[]::new),
                            p -> I18n.get(p.nameKey()), p -> setCurrent(p.applyTo(current())));
                }));
                list.add(Row.full(Section.DESIGN, this::equationControl));
                list.add(new Row(Section.DESIGN, I18n.get(sizeLabelKey(type)), null,
                        () -> number(current().size(), 1, true, v -> setCurrent(current().withSize((int) v)))));
            } else if (type == ShapeType.TEXT) {
                list.add(new Row(Section.DESIGN, I18n.get("shapewright.shape.param.text"), "shapewright.shape.param.text.description", () -> {
                    // owo's TextBoxComponent adds 1px margins on every side, so inset by 2px to avoid clipping
                    WellParts.Field box = new WellParts.Field(Sizing.fixed(fieldW - 2));
                    w(box).verticalSizing(Sizing.fixed(CONTROL_H - 2));
                    box.setMaxLength(200);
                    box.text(current().text());
                    box.onChanged().subscribe(text -> setCurrent(current().withSchematic(text)));
                    return w(box);
                }));
            } else {
                list.add(new Row(Section.DESIGN, I18n.get(sizeLabelKey(type)), null,
                        () -> number(current().size(), 1, true, v -> setCurrent(current().withSize((int) v)))));
            }
            list.add(new Row(Section.DESIGN, I18n.get("shapewright.shape.param.orientation"), null, () -> choice(
                    I18n.get(current().orientation().getNameKey()), ShapeParams.Orientation.values(), o -> I18n.get(o.getNameKey()),
                    o -> setCurrent(current().withOrientation(o)))));
            if (editing < 0) {
                // Sizing belongs to the whole shape: parts scale along with it
                list.add(new Row(Section.DESIGN, I18n.get("shapewright.shape.param.sizing"), null, () -> choice(
                        I18n.get(params.sizing().getNameKey()), ShapeParams.Sizing.values(), z -> I18n.get(z.getNameKey()),
                        z -> params = params.withSizing(z))));
            }
            if (type.hollowable) {
                list.add(new Row(Section.DESIGN, I18n.get("shapewright.shape.param.hollow"), null, () -> toggle(current().hollow(),
                        I18n.get(current().hollow() ? "options.on" : "options.off"),
                        () -> setCurrent(current().withHollow(!current().hollow())))));
            }
            if (type == ShapeType.FLOOR && editing < 0) {
                list.add(new Row(Section.DESIGN, I18n.get("shapewright.floor_designer.row"), "shapewright.floor_designer.row.description",
                        () -> fixedButton(I18n.get("shapewright.floor_designer.open"), fieldW, () -> openSurfaceDesigner(false))));
            }
            if (type == ShapeType.BOX && editing < 0) {
                list.add(new Row(Section.DESIGN, I18n.get("shapewright.wall_designer.row"), "shapewright.wall_designer.row.description",
                        () -> fixedButton(I18n.get("shapewright.wall_designer.open"), fieldW, () -> openSurfaceDesigner(true))));
            }
        }
        if (editing < 0) {
            // A center axle in its own block; 2 by 2 when the shape has no single middle block
            list.add(new Row(Section.DESIGN, I18n.get("shapewright.shape.param.center_block"),
                    "shapewright.shape.param.center_block.description",
                    () -> blockControl(params.centerBlock(), "shapewright.screen.pick_center_block", id -> params = params.withCenterBlock(id))));
        }

        if (type == ShapeType.SCHEMATIC && editing < 0) {
            list.add(new Row(Section.CROP, I18n.get("shapewright.screen.crop_box"), "shapewright.screen.crop_box.description",
                    preview.cropEdit, () -> toggle(preview.cropEdit, I18n.get(preview.cropEdit ? "options.on" : "options.off"), this::toggleCrop)));
            if (SchematicCrop.active(params)) {
                list.add(new Row(Section.CROP, I18n.get("shapewright.screen.crop_reset_row"), "shapewright.screen.crop_reset.description",
                        () -> fixedButton(I18n.get("shapewright.screen.crop_reset"), fieldW, () -> {
                            setCurrent(SchematicCrop.cleared(current()));
                            refresh();
                        })));
            }
        }

        // What the shape is built with: a palette, unless a schematic brings its own blocks
        if (editing < 0 && !(type == ShapeType.SCHEMATIC && params.getInt(ShapeMaterials.USE_SAVED_BLOCKS) == 1)) {
            list.add(new Row(Section.MATERIALS, I18n.get("shapewright.screen.blocks_row"), "shapewright.screen.blocks_row.description",
                    this::blocksControl));
        }
        // Settings saved for this kind of shape
        if (type != ShapeType.SCHEMATIC) {
            list.add(new Row(Section.DESIGN, I18n.get("shapewright.screen.presets_row"), "shapewright.screen.presets_row.description",
                    this::presetControl));
        }

        for (ShapeType.ParamSpec spec : type.params) {
            if (hidden(spec)) continue;
            String tooltip = spec.getNameKey() + ".description";
            boolean changed = Math.abs(current().get(spec.key()) - spec.defaultValue()) > 1e-6;
            Supplier<io.wispforest.owo.ui.core.Component> control;
            if (spec.options().equals(List.of("off", "on"))) {
                control = () -> {
                    boolean on = current().getInt(spec.key()) == 1;
                    return toggle(on, I18n.get(spec.getOptionKey(on ? 1 : 0)), () -> setCurrent(current().with(spec.key(), on ? 0 : 1)));
                };
            } else if (!spec.options().isEmpty()) {
                Integer[] options = new Integer[spec.options().size()];
                for (int i = 0; i < options.length; i++) options[i] = i;
                control = () -> choice(I18n.get(spec.getOptionKey(current().getInt(spec.key()))), options,
                        i -> I18n.get(spec.getOptionKey(i)), i -> setCurrent(current().with(spec.key(), i)));
            } else {
                double step = spec.integer() ? 1 : spec.step();
                control = () -> number(current().get(spec.key()), step, spec.integer(), v -> setCurrent(current().with(spec.key(), v)));
            }
            Row specRow = new Row(sectionOf(spec.key()), I18n.get(spec.getNameKey()), tooltip, changed, control).withExample(spec.key());
            list.add(ShapeLibrary.isBasicParam(type, spec.key()) ? specRow : specRow.inAdvanced());
        }
        return decorate(list, type);
    }

    /**
     * Marks which rows only Advanced mode shows and which get pictures in their hover help. Rows are told apart by their labels:
     * mirror, sizing, the middle block, presets, and the schematic extras are for Advanced; size, orientation and hollow show
     * what they do.
     */
    private List<Row> decorate(List<Row> rows, ShapeType type) {
        java.util.Set<String> advancedLabels = new java.util.HashSet<>();
        for (String key : List.of("shapewright.screen.mirror", "shapewright.screen.mirror_plane_x", "shapewright.screen.mirror_plane_y",
                "shapewright.screen.mirror_plane_z", "shapewright.shape.param.sizing", "shapewright.shape.param.center_block",
                "shapewright.screen.presets_row", "shapewright.screen.reload_schematics_row", "shapewright.screen.ghost_row")) {
            advancedLabels.add(I18n.get(key));
        }
        if (!ShapeLibrary.orientationMatters(type)) advancedLabels.add(I18n.get("shapewright.shape.param.orientation"));
        String sizeLabel = I18n.get(sizeLabelKey(type)), orientationLabel = I18n.get("shapewright.shape.param.orientation"),
                hollowLabel = I18n.get("shapewright.shape.param.hollow");
        List<Row> out = new ArrayList<>(rows.size());
        for (Row row : rows) {
            Row r = row;
            if (r.section() == Section.DESIGN && advancedLabels.contains(r.label())) r = r.inAdvanced();
            if (r.section() == Section.DESIGN && r.exampleKey() == null && !r.fullWidth()) {
                if (r.label().equals(sizeLabel) && type.resizable()) r = r.withExample("size");
                else if (r.label().equals(orientationLabel)) r = r.withExample("orientation");
                else if (r.label().equals(hollowLabel)) r = r.withExample("hollow");
            }
            out.add(r);
        }
        return out;
    }

    /** The mirror row's control: an X, a Y and a Z pill, each lit while that axis is mirrored. */
    private io.wispforest.owo.ui.core.Component mirrorPills() {
        FlowLayout flow = Containers.horizontalFlow(Sizing.fixed(fieldW), Sizing.fixed(CONTROL_H));
        flow.gap(2).verticalAlignment(VerticalAlignment.CENTER);
        String[] names = {"X", "Y", "Z"};
        String[] keys = {"shapewright.screen.mirror_x", "shapewright.screen.mirror_y", "shapewright.screen.mirror_z"};
        int each = (fieldW - 2 * 2) / 3;
        for (int a = 0; a < 3; a++) {
            int axis = a;
            boolean on = current().mirror().get(axis) != null;
            ButtonComponent pill = Ui.selectedBtn(Component.literal(names[a]), on, b -> {
                Integer next = on ? null : 0;
                setCurrent(current().withMirror(current().mirror().with(axis, next)));
                refresh();
            });
            flow.child(tipped(w(pill).sizing(Sizing.fixed(each), Sizing.fixed(CONTROL_H)), I18n.get(keys[a])));
        }
        return flow;
    }

    /** Buttons that center the part in the main shape: on every axis, or on one. */
    private io.wispforest.owo.ui.core.Component centerButtons() {
        FlowLayout flow = Containers.horizontalFlow(Sizing.fixed(fieldW), Sizing.fixed(CONTROL_H));
        flow.gap(2).verticalAlignment(VerticalAlignment.CENTER);
        String[] names = {I18n.get("shapewright.screen.center_all"), "X", "Y", "Z"};
        int each = (fieldW - 6) / 4;
        for (int i = 0; i < 4; i++) {
            int which = i;
            flow.child(w(Ui.flatBtn(Component.literal(names[i]), b -> centerPart(which))).sizing(Sizing.fixed(each), Sizing.fixed(CONTROL_H)));
        }
        return flow;
    }

    /** Centers the part being edited in the main shape: which 0 is every axis, 1 to 3 is x, y or z. */
    private void centerPart(int which) {
        if (editing < 0) return;
        int[] at = ShapeGenerator.centeredOffset(params, editing, SchematicLibrary::cells);
        if (at == null) return;
        ShapeParams.Part part = currentPart();
        setCurrentPart(part.withOffset(which == 0 || which == 1 ? at[0] : part.x(),
                which == 0 || which == 2 ? at[1] : part.y(), which == 0 || which == 3 ? at[2] : part.z()));
        refresh();
    }

    /** Says how far the part is from the middle of the main shape, so it is clear whether an offset is centered. */
    private io.wispforest.owo.ui.core.Component offCenterReadout() {
        int[] at = editing < 0 ? null : ShapeGenerator.centeredOffset(params, editing, SchematicLibrary::cells);
        if (at == null) return WellParts.label("", WellParts.MUTED);
        ShapeParams.Part part = currentPart();
        int dx = part.x() - at[0], dy = part.y() - at[1], dz = part.z() - at[2];
        if (dx == 0 && dy == 0 && dz == 0) return WellParts.label("✓ " + I18n.get("shapewright.screen.centered"), WellParts.GREEN);
        return Ui.label(Component.literal("X " + signed(dx) + "  Y " + signed(dy) + "  Z " + signed(dz)), operationColor(ShapeParams.Operation.EXCLUDE));
    }

    private static String signed(int v) { return v > 0 ? "+" + v : String.valueOf(v); }

    private static int offset(ShapeParams.Part part, int axis) {
        return axis == 0 ? part.x() : axis == 1 ? part.y() : part.z();
    }

    private static ShapeParams.Part withOffset(ShapeParams.Part part, int axis, int value) {
        return part.withOffset(axis == 0 ? value : part.x(), axis == 1 ? value : part.y(), axis == 2 ? value : part.z());
    }

    private static Section sectionOf(String key) {
        if (ShapeModifiers.isModifierKey(key)) return Section.MODIFIERS;
        if (SchematicCrop.isKey(key)) return Section.CROP;
        if (key.equals(ShapeType.ROTATE_X) || key.equals(ShapeType.ROTATE_Y) || key.equals(ShapeType.ROTATE_Z)) return Section.ROTATION;
        if (ShapeType.isBuildSetting(key) || key.equals(TerrainBlender.ENABLED) || key.equals(TerrainBlender.MARGIN)
                || key.equals(TerrainBlender.CLEAR) || key.equals(ShapeMaterials.USE_SAVED_BLOCKS)) return Section.BUILD;
        // Where each layer of a layered shape (the gear) sits: many rows, rarely changed
        if (key.endsWith("_start") || (key.endsWith("_height") && !key.equals("height")) || key.equals("align")) return Section.HEIGHTS;
        return Section.SHAPE;
    }

    /** Per-shape label for the main size parameter so non-radial shapes aren't mislabelled as "Radius". */
    private static String sizeLabelKey(ShapeType type) {
        return switch (type) {
            case FLOOR, BOX, WEDGE, ROOF, STAIRS, PYRAMID, EQUATION -> "shapewright.shape.param.size.half_width";
            case ARCH, CATENARY -> "shapewright.shape.param.size.half_span";
            case ELLIPSOID -> "shapewright.shape.param.size.radius_x";
            default -> "shapewright.shape.param.size";
        };
    }

    /** Super glue (only with Create), ground blending, and shape params that have no effect in the current mode. */
    private boolean hidden(ShapeType.ParamSpec spec) {
        String key = spec.key();
        if (editing >= 0 && ShapeType.isBuildSetting(key)) return true;
        if (editing >= 0 && SchematicCrop.isKey(key)) return true; // a crop cuts the whole build, not a part
        if (key.equals(ShapeType.SUPER_GLUE)) return !CreateGlue.isAvailable();
        if (key.equals(ShapeType.BEARING)) return !CreateGlue.isAvailable() || params.getInt(ShapeType.SUPER_GLUE) != 1;
        if (key.equals(ShapeType.PATH_SPACING) || key.equals(ShapeType.PATH_ALIGN)) {
            return params.sizing() != ShapeParams.Sizing.PATH;
        }
        if (editing >= 0 && (key.equals(TerrainBlender.ENABLED) || key.equals(TerrainBlender.MARGIN) || key.equals(TerrainBlender.CLEAR))) return true;

        ShapeParams cur = current();
        return switch (cur.type()) {
            case ROOF -> (key.equals("ridge_length") && cur.getInt("roof_style") != 1)
                    || (key.equals("gable_ends") && cur.getInt("roof_style") == 1);
            case PIPE -> (key.equals("bend_radius") || key.equals("pipe_arm")) && cur.getInt("bend") == 0;
            case TOWER -> key.equals("battlement") && cur.getInt("roof") == 1;
            case DOME -> key.equals("wall") && !cur.hollow();
            case FRUSTUM -> (key.equals("wall") || key.equals("caps")) && !cur.hollow();
            case PRISM, STAR -> key.equals("caps") && !cur.hollow();
            case FLOOR -> (key.equals("tile") || key.equals("invert")) && cur.getInt("pattern") == 0;
            case EQUATION -> (key.equals("height") && cur.getInt("eq_mode") >= 3 && cur.getInt("eq_mode") != 5)
                    || (key.equals("thickness") && cur.getInt("eq_mode") == 4);
            case GEAR -> (key.equals("rim_width") && !cur.hollow())
                    || (cur.hollow() && (key.startsWith("frame_") || key.startsWith("inner_") || key.startsWith("hub_")));
            default -> false;
        };
    }

    // ---- controls: all fieldW wide and CONTROL_H high ----

    /** Turns a mc-mcp ghost into a schematic in the library and selects it as this shape's source. */
    private void importGhost(String id) {
        var blocks = GhostCompat.fetch(id);
        if (blocks == null || minecraft == null || minecraft.player == null) return;
        String name = SchematicWriter.safeName("ghost-" + id);
        try {
            SchematicWriter.write(SchematicLibrary.FOLDERS.getFirst().resolve(name + ".schem"), blocks);
            pickSchematic(name);
        } catch (java.io.IOException e) {
            minecraft.player.displayClientMessage(Component.translatable("shapewright.message.export_failed", e.getMessage()), false);
        }
    }

    private io.wispforest.owo.ui.core.Component schematicControl() {
        List<String> names = SchematicLibrary.list();
        String name = current().schematic().isEmpty() && !names.isEmpty() ? names.getFirst() : current().schematic();
        if (!name.equals(current().schematic())) setCurrent(current().withSchematic(name));
        if (names.isEmpty()) {
            return fittedLabel(I18n.get("shapewright.screen.no_schematics"), WellParts.MUTED, fieldW);
        }
        return choice(name, names.toArray(new String[0]), n -> n, this::pickSchematic);
    }

    /** Another schematic is another design: the name box lets go of the last one's name, as picking a shape does. */
    private void pickSchematic(String name) {
        if (editing < 0 && !name.equals(current().schematic())) {
            templateName = null;
            nameDraft = null;
        }
        setCurrent(current().withSchematic(name));
    }

    /** A button showing the current choice; clicking opens a menu with every option. */
    private <T> io.wispforest.owo.ui.core.Component choice(String shown, T[] options, Function<T, String> name, Consumer<T> pick) {
        // The kit draws the chevron at the button's right edge; the label gets what is left of the width
        String text = fit(shown, fieldW - DROP_EXTRA);
        ButtonComponent button = Ui.dropBtn(Component.literal(text),
                b -> Ui.openMenu(this, root, b, shown, List.of(options), name, pick, this::refresh));
        if (!text.equals(shown)) w(button).tooltip(Component.literal(shown));
        return w(button).sizing(Sizing.fixed(fieldW), Sizing.fixed(CONTROL_H));
    }

    /** The kit's on/off switch with its state in words; the whole field can be clicked. */
    private io.wispforest.owo.ui.core.Component toggle(boolean on, String text, Runnable flip) {
        KitSwitch toggle = new KitSwitch(KitTheme::get, 0, 0, Component.literal(fit(text, fieldW - KitSwitch.W - 6)), on, now -> {
            flip.run();
            refresh();
        });
        return w(toggle).sizing(Sizing.fixed(fieldW), Sizing.fixed(CONTROL_H));
    }

    /** The block's icon and name; clicking opens the block picker. */
    private io.wispforest.owo.ui.core.Component blockControl(String itemId, String pickTitleKey, Consumer<String> set) {
        FlowLayout flow = Containers.horizontalFlow(Sizing.fixed(fieldW), Sizing.fixed(ROW_H));
        flow.gap(2).verticalAlignment(VerticalAlignment.CENTER);
        Item item = itemOf(itemId);
        FlowLayout slot = Containers.verticalFlow(Sizing.fixed(18), Sizing.fixed(18));
        slot.surface(WellParts.slot()).padding(Insets.of(1));
        if (item != null && item != Items.AIR) {
            slot.child(Components.item(new ItemStack(item)).sizing(Sizing.fixed(16), Sizing.fixed(16)));
        }
        flow.child(slot);
        flow.child(fixedButton(blockLabel(itemId), fieldW - 20, () -> {
            if (minecraft == null) return;
            minecraft.setScreen(new BlockPickerScreen(this, Component.translatable(pickTitleKey),
                    picked -> set.accept(picked == null ? "" : BuiltInRegistries.ITEM.getKey(picked).toString())));
        }));
        return flow;
    }

    /**
     * Full-width formula editor for {@link ShapeType#EQUATION}: a header with a hoverable syntax cheat-sheet
     * badge and live parse-error feedback, plus a full-column text box inset by 2px for owo's EditBox margins.
     */
    private io.wispforest.owo.ui.core.Component equationControl() {
        int fullW = labelW + fieldW;
        FlowLayout wrap = Containers.verticalFlow(Sizing.fixed(fullW), Sizing.content());
        wrap.gap(2).margins(Insets.bottom(2));

        FlowLayout head = Containers.horizontalFlow(Sizing.fixed(fullW), Sizing.fixed(14));
        head.gap(4).verticalAlignment(VerticalAlignment.CENTER);
        String formulaLabel = I18n.get("shapewright.shape.param.equation");
        LabelComponent title = WellParts.label(formulaLabel, WellParts.TEXT);
        title.tooltip(wrapped(I18n.get("shapewright.shape.param.equation.description")));
        head.child(title);

        int errMaxW = Math.max(24, fullW - font.width(formulaLabel) - 14 - 3 * 4 - 2);
        LabelComponent errLabel = Ui.label(Component.empty(), WellParts.RED);
        head.child(errLabel);
        head.child(Ui.hspace());

        head.child(WellParts.help(14, formulaLabel, wrapped(I18n.get("shapewright.equation.help.description"))));
        wrap.child(head);

        // owo's TextBoxComponent adds 1px margins on every side, so inset by 2px to keep all borders unclipped
        WellParts.Field box = new WellParts.Field(Sizing.fixed(fullW - 2));
        w(box).verticalSizing(Sizing.fixed(CONTROL_H - 2));
        box.setMaxLength(120);
        box.text(current().text());
        Consumer<String> validate = text -> {
            try {
                Expr.parse(text, current().getInt("eq_mode") >= 3 && current().getInt("eq_mode") != 5);
                box.invalid = false;
                errLabel.text(Component.empty());
                errLabel.tooltip(List.<ClientTooltipComponent>of());
            } catch (Expr.ParseException e) {
                box.invalid = true;
                String msg = e.getMessage() != null ? e.getMessage() : "invalid";
                errLabel.text(Component.literal(fit(msg, errMaxW)));
                errLabel.tooltip(wrapped(I18n.get("shapewright.equation.error", msg)));
            }
        };
        validate.accept(current().text());
        box.onChanged().subscribe(text -> {
            setCurrent(current().withSchematic(text));
            validate.accept(text);
        });
        wrap.child(w(box));
        return wrap;
    }

    /** A number field with − and + buttons; scrolling over it steps too (Alt: 5 steps). */
    private io.wispforest.owo.ui.core.Component number(double value, double step, boolean integer, DoubleConsumer set) {
        FlowLayout flow = Containers.horizontalFlow(Sizing.fixed(fieldW), Sizing.content());
        flow.gap(2).verticalAlignment(VerticalAlignment.CENTER);
        // 14 (-) + 2 gap + (fieldW - 34 + 2 owo EditBox margin) + 2 gap + 14 (+) == fieldW
        WellParts.Field box = new WellParts.Field(Sizing.fixed(fieldW - 34));
        w(box).verticalSizing(Sizing.fixed(CONTROL_H - 2));
        box.text(format(value, integer));
        box.setFilter(s -> s.matches("-?\\d*" + (integer ? "" : "\\.?\\d*")));
        box.onChanged().subscribe(s -> {
            try {
                set.accept(Double.parseDouble(s));
            } catch (NumberFormatException ignored) {
            }
        });
        flow.child(w(Ui.flatBtn(Component.literal("−"), b -> stepBox(box, -step, integer))).sizing(Sizing.fixed(14), Sizing.fixed(CONTROL_H)));
        flow.child(w(box));
        flow.child(w(Ui.flatBtn(Component.literal("+"), b -> stepBox(box, step, integer))).sizing(Sizing.fixed(14), Sizing.fixed(CONTROL_H)));
        // The wheel over the field changes the number (Alt: 5 steps); over labels it scrolls the settings
        w(box).mouseScroll().subscribe((x, y, amount) -> {
            stepBox(box, (amount > 0 ? step : -step) * (Screen.hasAltDown() ? 5 : 1), integer);
            return true;
        });
        return flow;
    }

    private static void stepBox(TextBoxComponent box, double delta, boolean integer) {
        double value;
        try {
            value = Double.parseDouble(box.getValue());
        } catch (NumberFormatException e) {
            value = 0;
        }
        box.text(format(Math.round((value + delta) * 1000) / 1000.0, integer)); // fires onChanged
    }

    private static String format(double v, boolean integer) {
        if (integer || v == Math.rint(v)) return String.valueOf((long) Math.rint(v));
        return String.valueOf(v);
    }

    // ---- building blocks ----

    /** A button sized to its translated text, with an optional wrapped tooltip. */
    private ButtonComponent textButton(String key, @Nullable String tooltipKey, Runnable action) {
        ButtonComponent b = Ui.flatBtn(Component.literal(I18n.get(key)), btn -> action.run());
        w(b).sizing(Sizing.fixed(buttonW(key)), Sizing.fixed(CONTROL_H));
        if (tooltipKey != null) w(b).tooltip(wrapped(I18n.get(tooltipKey)));
        return b;
    }

    /** Hover text on a button. (owo's {@code tooltip} hands back its wrapper, and a wrapper added as the child never lights up on hover.) */
    private io.wispforest.owo.ui.core.Component tipped(io.wispforest.owo.ui.core.Component button, String text) {
        button.tooltip(wrapped(text));
        return button;
    }

    /** A {@link #textButton} marked as the main action. */
    private ButtonComponent mainButton(String key, String tooltipKey, Runnable action) {
        ButtonComponent b = Ui.primaryBtn(Component.literal(I18n.get(key)), btn -> action.run());
        w(b).sizing(Sizing.fixed(buttonW(key)), Sizing.fixed(CONTROL_H)).tooltip(wrapped(I18n.get(tooltipKey)));
        return b;
    }

    /** Width of a {@link #textButton} for a translation key. */
    private int buttonW(String key) {
        return font.width(I18n.get(key)) + 12;
    }

    /** A button of a fixed width whose text is shortened to fit (the full text then shows on hover). */
    private io.wispforest.owo.ui.core.Component fixedButton(String text, int width, Runnable action) {
        String shown = fit(text, width - 8);
        ButtonComponent b = Ui.flatBtn(Component.literal(shown), btn -> action.run());
        if (!shown.equals(text)) w(b).tooltip(Component.literal(text));
        return w(b).sizing(Sizing.fixed(width), Sizing.fixed(CONTROL_H));
    }

    /** A label cut to {@code width} with "…", the full text on hover when cut. */
    private LabelComponent fittedLabel(String text, IntSupplier color, int width) {
        String shown = fit(text, width);
        LabelComponent label = WellParts.label(shown, color);
        if (!shown.equals(text)) label.tooltip(Component.literal(text));
        return label;
    }

    /** A square icon button as high as the row's other controls; its tooltip (also its narration) comes from a translation key. */
    private ButtonComponent iconButton(KitSprites.Icon icon, String tooltipKey, Runnable action) {
        return Ui.iconBtn(icon, Component.translatable(tooltipKey), CONTROL_H, b -> action.run());
    }

    /** A tab or a choice, as wide as its text; the open one is marked. */
    private io.wispforest.owo.ui.core.Component pill(String text, boolean selected, @Nullable String tooltipKey, Runnable action) {
        io.wispforest.owo.ui.core.Component pill = w(Ui.pillTab(Component.literal(text), selected, b -> action.run()))
                .sizing(Sizing.fixed(font.width(text) + 12), Sizing.fixed(CONTROL_H));
        if (tooltipKey != null) pill.tooltip(wrapped(I18n.get(tooltipKey)));
        return pill;
    }

    /**
     * Adds a clickable group heading (the kit's collapsible header: a down chevron when open, a right one when folded, then the
     * title and a count) to {@code parent}.
     * {@code count}: for library groups the number of entries, for settings how many differ from the default.
     *
     * @return whether the group is open
     */
    private boolean groupHeading(FlowLayout parent, String id, String title, int count, boolean openByDefault, boolean forceOpen,
                                 Runnable redraw) {
        boolean open = forceOpen || OPEN.getOrDefault(id, openByDefault);
        boolean library = id.startsWith("library.");
        // The count rides in the label: how many entries a library group holds, or (folded) how many settings are changed
        String label = library ? title + "  " + count
                : !open && count > 0 ? title + "  " + I18n.get("shapewright.screen.changed_count", count) : title;
        parent.child(Ui.collapsibleHeader(Component.literal(label), open, () -> {
            OPEN.put(id, !open);
            redraw.run();
        }).margins(Insets.of(library && parent.children().isEmpty() ? 0 : 4, 1, 0, 0)));
        return open;
    }

    /** Hover text wrapped to a readable width. */
    private List<ClientTooltipComponent> wrapped(String text) {
        List<ClientTooltipComponent> lines = new ArrayList<>();
        for (String paragraph : text.split("\n")) {
            for (FormattedCharSequence line : font.split(Component.literal(paragraph), TOOLTIP_W)) lines.add(ClientTooltipComponent.create(line));
        }
        return lines;
    }

    /** {@code text}, cut with "…" to fit {@code width} pixels. */
    private String fit(String text, int width) {
        if (font.width(text) <= width) return text;
        return font.plainSubstrByWidth(text, Math.max(0, width - font.width("…"))) + "…";
    }

    // =========================================================================
    // Actions
    // =========================================================================

    private String partLabel(int index) {
        ShapeParams.Part part = params.parts().get(index);
        // Names and groups come from the web editor; the group shows by its name, else its id
        String label = (index + 1) + ". " + (part.shape().name().isEmpty() ? I18n.get(part.shape().type().getNameKey()) : part.shape().name());
        ShapeParams.Group group = params.group(part.group());
        if (group != null) label += " [" + (group.name().isEmpty() ? group.id() : group.name()) + "]";
        return label;
    }

    /** Adds a part of the chosen shape, half the main shape's size, joined on (Operation changes that). */
    private void addPart(ShapeType type) {
        if (params.parts().size() >= ShapeParams.MAX_PARTS) return;
        ShapeParams shape = ShapeParams.defaults(type);
        if (type.resizable()) shape = shape.withSize(Math.max(1, params.size() / 2));
        List<ShapeParams.Part> parts = new ArrayList<>(params.parts());
        parts.add(new ShapeParams.Part(shape, ShapeParams.Operation.UNITE, 0, 0, 0));
        params = params.withParts(parts);
        editing = parts.size() - 1;
        refresh();
    }

    private void removePart(int index) {
        List<ShapeParams.Part> parts = new ArrayList<>(params.parts());
        parts.remove(index);
        params = params.withParts(parts);
        if (editing == index) editing = Math.min(index, parts.size() - 1);
        else if (editing > index) editing--;
        refresh();
    }

    private void saveTemplate() {
        String name = chosenName();
        ShapeClientState.saveTemplate(new ShapeClientState.Template(name, params));
        templateName = name;
        nameDraft = null;
        ShapeTemplateStorage.save();
        refresh();
    }

    /** Says so when the schematic is too big to build, so a button that would do nothing explains itself. */
    private boolean refuseTooBig() {
        if (!preview.tooBig(params)) return false;
        if (minecraft != null && minecraft.player != null) {
            minecraft.player.displayClientMessage(Component.translatable("shapewright.message.too_big_to_build",
                    SchematicLibrary.MAX_BLOCKS), false);
        }
        return true;
    }

    /** Makes this the active shape, switches to SHAPE mode and closes. */
    private void useShape() {
        if (refuseTooBig()) return;
        place(params);
        onClose();
    }

    /** Makes a shape the one to place and switches to the Shape build mode. */
    static void place(ShapeParams params) {
        ShapeClientState.setActive(params);
        ShapeTemplateStorage.save();
        if (BuildModes.CLIENT.getBuildMode() != BuildModeEnum.SHAPE) {
            BuildPipelineClient.clearAnchor();
            BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
            PacketHandler.sendToServer(new BuildModeHintC2SPacket());
        } else {
            BuildPipelineClient.updateAnchorShape(params);
        }
        var player = net.minecraft.client.Minecraft.getInstance().player;
        if (player != null) player.displayClientMessage(Component.translatable(BuildModeEnum.SHAPE.getNameKey()), true);
    }

    /** Picking a shape type changes what is being edited: a fresh main shape or a part's shape. */
    private void selectType(ShapeType type) {
        if (type == current().type() && (editing >= 0 || params.parts().isEmpty())) return;
        if (editing < 0) {
            params = ShapeParams.defaults(type).withSizing(params.sizing());
            templateName = null;
            setName(null);
            ShapeUserState.noteRecent(ShapeUserState.typeKey(type));
        } else {
            setCurrent(ShapeParams.defaults(type));
        }
        preview.layer = -1;
        refresh();
    }

    private void selectTemplate(ShapeClientState.Template template) {
        params = template.params();
        templateName = template.name();
        editing = -1;
        setName(template.name());
        preview.layer = -1;
        ShapeUserState.noteRecent(ShapeUserState.templateKey(template.name()));
        refresh();
    }

    /** Loads a built-in or JSON design for editing; it is saved as a template only when the player saves it. */
    private void selectPreset(ShapePresets.Preset design) {
        params = design.params();
        templateName = null;
        editing = -1;
        setName(presetLabel(design));
        preview.layer = -1;
        ShapeUserState.noteRecent(ShapeUserState.designKey(design.id()));
        refresh();
    }

    /** Loads a starter design (tower, arch, dome, bridge, roof) for editing, as picking a design does. */
    private void selectStarter(ShapeLibrary.Starter starter) {
        params = starter.params();
        templateName = null;
        editing = -1;
        setName(I18n.get(starter.nameKey()));
        preview.layer = -1;
        ShapeUserState.noteRecent(ShapeUserState.starterKey(starter.id()));
        refresh();
    }

    private static String presetLabel(ShapePresets.Preset design) {
        return design.displayName() != null ? design.displayName() : I18n.get(design.getNameKey());
    }

    /** Puts a name in the name box (null: the default name for the design). */
    private void setName(@Nullable String name) {
        nameBox.text(name != null ? name : defaultName());
        nameDraft = name; // after the box, whose change listener has just taken its text as typed
    }

    /** What save and export call the design: the name in the box if it was typed or loaded, else one from the design. */
    private String chosenName() {
        if (nameDraft == null) return templateName != null ? templateName : defaultName();
        return nameDraft.isBlank() ? defaultName() : nameDraft.trim();
    }

    /** Keeps an untouched name box on the design as it is now. */
    private void showName() {
        if (nameBox == null || nameDraft != null) return;
        String name = chosenName();
        if (nameBox.getValue().equals(name)) return;
        nameBox.text(name);
        nameDraft = null;
    }

    private void copyCode() {
        if (minecraft == null) return;
        com.google.gson.JsonObject json = new com.google.gson.JsonObject();
        json.addProperty("name", nameBox.getValue());
        json.add("shape", ShapeTemplateStorage.toJson(params));
        minecraft.keyboardHandler.setClipboard(ShareCode.encode(ShareCode.SHAPE, json));
        if (minecraft.player != null) minecraft.player.displayClientMessage(Component.translatable("shapewright.message.code_copied"), true);
    }

    private void pasteCode() {
        if (minecraft == null) return;
        com.google.gson.JsonObject json = ShareCode.decode(ShareCode.SHAPE, minecraft.keyboardHandler.getClipboard());
        ShapeParams pasted = json != null && json.has("shape") ? ShapeTemplateStorage.fromJson(json.getAsJsonObject("shape")) : null;
        if (pasted == null) {
            if (minecraft.player != null) minecraft.player.displayClientMessage(Component.translatable("shapewright.message.code_invalid"), true);
            return;
        }
        params = pasted;
        editing = -1;
        templateName = null;
        setName(json.has("name") ? json.get("name").getAsString() : null);
        preview.layer = -1;
        refresh();
    }

    /** Saves exactly what would be built (saved blocks, middle block, palette, else the held block) as a schematic. */
    /** Export-menu entry that sends the build to the optional mc-mcp mod as a ghost instead of writing a file. */
    private static final String GHOST = "ghost";

    private void export(String extension) {
        if (minecraft == null || minecraft.player == null || refuseTooBig()) return;
        Map<Cell, BlockState> blocks = preview.blocksToExport(params);
        if (blocks.isEmpty()) {
            minecraft.player.displayClientMessage(Component.translatable("shapewright.message.export_hold_block"), true);
            return;
        }
        String name = SchematicWriter.safeName(chosenName());
        if (extension.equals(GHOST)) {
            boolean sent = GhostCompat.send(name, minecraft.player.blockPosition(), blocks);
            minecraft.player.displayClientMessage(Component.translatable(sent ? "shapewright.message.ghost_sent" : "shapewright.message.ghost_failed", name), false);
            return;
        }
        try {
            java.nio.file.Path file = SchematicWriter.writeNew(SchematicLibrary.EXPORT_FOLDER, name, extension, blocks);
            minecraft.player.displayClientMessage(Component.translatable("shapewright.message.exported", file.toString()), false);
        } catch (java.io.IOException e) {
            minecraft.player.displayClientMessage(Component.translatable("shapewright.message.export_failed", e.getMessage()), false);
        }
    }

    private static @Nullable Item itemOf(String itemId) {
        ResourceLocation id = itemId.isEmpty() ? null : ResourceLocation.tryParse(itemId);
        return id == null ? null : BuiltInRegistries.ITEM.get(id);
    }

    /** A block's name from its item id, or "None" when empty. */
    private static String blockLabel(String itemId) {
        Item item = itemOf(itemId);
        if (item == null) return I18n.get("shapewright.screen.picker_none");
        return item.getDescription().getString();
    }

    private String defaultName() {
        String base = I18n.get(params.type().getNameKey());
        if (params.type() == ShapeType.TEXT) return base + " " + params.text().replace('|', ' ');
        if (params.type() != ShapeType.SCHEMATIC) return base + " " + params.size();
        return params.schematic().isEmpty() ? base : SchematicWriter.baseName(params.schematic());
    }

    // =========================================================================
    // Undo / redo of design changes
    // =========================================================================

    /** Notices a design change since the last frame and keeps the design before it for undo. */
    private void trackChanges() {
        if (resizing) return;
        if (lastSeen == null) {
            lastSeen = params;
            lastSeenEditing = editing;
            return;
        }
        if (params.equals(lastSeen)) {
            lastSeenEditing = editing;
            return;
        }
        long now = System.currentTimeMillis();
        // Adding or removing a part, or changing a shape, is always its own step
        boolean structural = !structure(lastSeen).equals(structure(params));
        if (structural || now - lastEditTime > EDIT_MERGE_MS || undo.isEmpty()) {
            undo.push(new Snapshot(lastSeen, lastSeenEditing));
            while (undo.size() > UNDO_LIMIT) undo.removeLast();
        }
        redo.clear();
        lastEditTime = structural ? 0 : now;
        lastSeen = params;
        lastSeenEditing = editing;
        if (docked) {
            ShapeClientState.setActive(params);
            BuildPipelineClient.updateAnchorShape(params);
        }
    }

    /** The main shape type and each part's type: what changes when a design changes shape rather than a value. */
    private static List<ShapeType> structure(ShapeParams p) {
        List<ShapeType> out = new ArrayList<>();
        out.add(p.type());
        for (ShapeParams.Part part : p.parts()) out.add(part.shape().type());
        return out;
    }

    private void undo() {
        trackChanges();
        if (undo.isEmpty()) return;
        redo.push(new Snapshot(params, editing));
        restore(undo.pop());
    }

    private void redo() {
        trackChanges();
        if (redo.isEmpty()) return;
        undo.push(new Snapshot(params, editing));
        restore(redo.pop());
    }

    private void restore(Snapshot snapshot) {
        params = snapshot.params();
        editing = Math.min(snapshot.editing(), params.parts().size() - 1);
        lastSeen = params;
        lastSeenEditing = editing;
        lastEditTime = 0; // the next edit starts a new step
        if (docked) {
            ShapeClientState.setActive(params);
            BuildPipelineClient.updateAnchorShape(params);
        }
        refresh();
    }

    /**
     * Ctrl+Z / Ctrl+Y (or Ctrl+Shift+Z): undo / redo. Ctrl+S or Enter in the name box: save the template.
     * Ctrl+F: search the library.
     */
    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        boolean control = (modifiers & GLFW.GLFW_MOD_CONTROL) != 0;
        if (control && keyCode == GLFW.GLFW_KEY_Z) {
            if ((modifiers & GLFW.GLFW_MOD_SHIFT) != 0) redo(); else undo();
            return true;
        }
        if (control && keyCode == GLFW.GLFW_KEY_Y) {
            redo();
            return true;
        }
        boolean enter = keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER;
        if ((control && keyCode == GLFW.GLFW_KEY_S) || (enter && nameBox != null && nameBox.isFocused())) {
            saveTemplate();
            return true;
        }
        if (control && keyCode == GLFW.GLFW_KEY_F) {
            if ((!compact && libraryHidden) || (compact && !libraryTab)) {
                libraryHidden = false;
                libraryTab = true;
                rebuild();
            }
            if (search != null) uiAdapter.rootComponent.focusHandler().focus(w(search), io.wispforest.owo.ui.core.Component.FocusSource.KEYBOARD_CYCLE);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    // =========================================================================
    // Dragging a part in the preview
    // =========================================================================

    /** Moves the part being edited by a screen drag; whole blocks only, the rest carries over. */
    private void dragPart(double dx, double dy, boolean vertical) {
        movePart(preview.dragToBlocks(dx, dy, vertical));
    }

    /** Moves the part being edited along one axis by a screen drag (a gizmo arrow). */
    private void dragPartAlong(int axis, double dx, double dy) {
        double[] move = new double[3];
        move[axis] = preview.dragAlongAxis(axis, dx, dy);
        movePart(move);
    }

    /** Moves one face of the crop box by whole blocks (the box keeps at least one block on each axis). */
    private void moveCrop(int handle, int step) {
        int axis = handle / 2;
        boolean high = handle % 2 == 1;
        int span = preview.cropSpan(axis);
        if (span <= 0 || editing >= 0) return;
        int other = SchematicCrop.trim(params, axis, !high);
        int now = SchematicCrop.trim(params, axis, high);
        int next = Math.max(0, Math.min(span - 1 - other, now + (high ? -step : step)));
        if (next == now) return;
        params = params.with(SchematicCrop.key(axis, high), next);
        refresh(); // the crop fields show the new box
    }

    private void movePart(double[] move) {
        if (editing < 0) return;
        int[] step = new int[3];
        for (int a = 0; a < 3; a++) {
            dragRest[a] += move[a];
            step[a] = (int) dragRest[a];
            dragRest[a] -= step[a];
        }
        if (step[0] == 0 && step[1] == 0 && step[2] == 0) return;
        ShapeParams.Part part = currentPart();
        setCurrentPart(part.withOffset(part.x() + step[0], part.y() + step[1], part.z() + step[2]));
        refresh(); // the offset fields show the new position
    }

    // =========================================================================
    // Resize handles on the 3D preview
    // =========================================================================

    /** Works out the resize handles of the design shown: only in 3D, for one plain shape that is not being cropped or taken apart. */
    private void updateHandles() {
        boolean wanted = editing < 0 && preview.view == ShapePreview.View.THREE_D && !preview.cropEdit && !docked;
        if (!wanted) {
            handleParams = null;
            handleList = List.of();
            handleViews = List.of();
        } else if (handleParams != params) {
            handleParams = params;
            handleList = ShapeLibrary.handles(params);
            List<ShapePreview.ResizeHandle> views = new ArrayList<>();
            for (int i = 0; i < handleList.size(); i++) {
                ShapeLibrary.Handle h = handleList.get(i);
                views.add(new ShapePreview.ResizeHandle(i, h.axis(), h.high()));
            }
            handleViews = views;
        }
        preview.resizeHandles = handleViews;
    }

    /** "Height: 14": the length a handle resizes and what it is now. */
    private String handleReadout(ShapeLibrary.Handle handle) {
        boolean size = handle.key().equals("size");
        String name = I18n.get(size ? sizeLabelKey(params.type()) : params.type().param(handle.key()).getNameKey());
        boolean integer = size || params.type().param(handle.key()).integer();
        double value = ShapeLibrary.valueOf(params, handle);
        return I18n.get("shapewright.screen.resize_readout", name, format(integer ? value : Math.round(value * 100) / 100.0, integer));
    }

    /** Sets the length a handle resizes (dragging a handle in the preview does this; so does the showcase). */
    private void resizeTo(ShapeLibrary.Handle handle, double value) {
        ShapeParams next = ShapeLibrary.resized(params, handle, value);
        if (next.equals(params)) return;
        params = next;
        refresh(); // the number fields show the new length
    }

    // =========================================================================
    // Showcase for the parent's rig captures
    // =========================================================================

    private static ShapeLibrary.Starter starter(String id) {
        for (ShapeLibrary.Starter s : ShapeLibrary.starters()) if (s.id().equals(id)) return s;
        return ShapeLibrary.starters().getFirst();
    }

    /**
     * Sets the screen up as one of the captures, by using the same controls a player does: {@code basic} (a tower in Basic mode),
     * {@code advanced} (modifiers and rotation open), {@code starters} (the Starters tab with the dome picked), {@code resize}
     * (a tower made taller by its height handle, which stays lit), {@code favorites} (some entries starred, the Favorites tab) and
     * {@code parts} (the bridge, with its parts list open and its deck being edited). Nothing is written to the player's files.
     * May be called before the screen is built; it then runs as soon as it is.
     */
    public void devShowcaseGenerator(String example) {
        String name = example == null ? "" : example;
        if (root == null) {
            showcasePending = name;
            return;
        }
        runShowcase(name);
    }

    private void runShowcase(String example) {
        ShapeUserState.setPersist(false);
        showcaseHandle = -1;
        preview.view = ShapePreview.View.THREE_D;
        switch (example.toLowerCase(Locale.ROOT)) {
            case "basic" -> {
                libraryHidden = gridLibrary = false;
                setAdvanced(false);
                chooseLibraryTab(LibrarySection.SHAPES);
                selectStarter(starter("tower"));
            }
            case "advanced" -> {
                setAdvanced(true);
                OPEN.put("settings." + Section.MODIFIERS.name(), true);
                OPEN.put("settings." + Section.ROTATION.name(), true);
                chooseLibraryTab(LibrarySection.SHAPES);
                selectStarter(starter("tower"));
                setCurrent(current().with(ShapeModifiers.TWIST, 90).with(ShapeModifiers.TAPER, 0.25));
                refresh();
            }
            case "starters" -> {
                setAdvanced(false);
                chooseLibraryTab(LibrarySection.STARTERS);
                selectStarter(starter("dome"));
            }
            case "resize" -> {
                setAdvanced(false);
                chooseLibraryTab(LibrarySection.SHAPES);
                selectStarter(starter("tower"));
                updateHandles();
                for (int i = 0; i < handleList.size(); i++) {
                    ShapeLibrary.Handle h = handleList.get(i);
                    if (h.key().equals("height") && h.high()) {
                        // As if dragged six blocks up: the same path the mouse takes
                        resizeTo(h, ShapeLibrary.valueOf(params, h) + 6 * h.perBlock());
                        showcaseHandle = i;
                    }
                }
            }
            case "favorites" -> {
                setAdvanced(false);
                selectStarter(starter("bridge"));
                for (String key : List.of(ShapeUserState.typeKey(ShapeType.ARCH), ShapeUserState.starterKey("dome"),
                        ShapeUserState.typeKey(ShapeType.TOWER), ShapeUserState.starterKey("bridge"),
                        ShapeUserState.typeKey(ShapeType.GEAR))) {
                    if (!ShapeUserState.isFavourite(key)) toggleFavourite(key);
                }
                chooseLibraryTab(LibrarySection.FAVOURITES);
            }
            case "parts" -> {
                setAdvanced(false);
                chooseLibraryTab(LibrarySection.SHAPES);
                OPEN.put("settings.PARTS", true);
                selectStarter(starter("bridge"));
                editPart(0);
            }
            default -> { }
        }
    }

    @Override
    public void render(net.minecraft.client.gui.GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        thumbnailBudget = 3;
        ShapeThumbs.startFrame();
        trackChanges();
        showName();
        preview.highlight =editing >= 0 ? editing : Integer.MIN_VALUE;
        if (undoButton != null) {
            undoButton.active(!undo.isEmpty());
            redoButton.active(!redo.isEmpty());
        }
        if (allLayers != null) allLayers.selected(preview.layer < 0);
        // Only touch the label when its text changes (each change re-lays out the screen)
        if (layerLabel != null) {
            String layer = preview.layerText(params);
            if (!layer.equals(shownLayer)) {
                shownLayer = layer;
                layerLabel.text(Component.literal(layer));
            }
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    /**
     * A slim slider under the preview that picks the layer shown: drag or click along it, wheel to step. At the far right it is on
     * the top layer; the "All" button next to the layer arrows shows every layer again. In 3D and the top view the layers are
     * heights (Y), in the front and side views they are the depth of the slice.
     */
    private class LayerScrubber extends BaseComponent {
        static final int H = 12, HANDLE_W = 8;
        private boolean dragging;

        LayerScrubber() {
            cursorStyle(CursorStyle.HAND);
        }

        @Override
        protected int determineHorizontalContentSize(Sizing sizing) {
            return 60;
        }

        @Override
        protected int determineVerticalContentSize(Sizing sizing) {
            return H;
        }

        @Override
        public void draw(OwoUIDrawContext context, int mouseX, int mouseY, float partialTicks, float delta) {
            KitUi.inset(context, x, y + 4, width, H - 8);
            boolean usable = preview.depth(params) > 1;
            if (!usable) return;
            int travel = width - HANDLE_W - 2;
            int handleX = x + 1 + (int) Math.round(preview.layerFraction(params) * travel);
            // What is shown, filled in up to the handle
            if (preview.layer >= 0) {
                context.fill(x, y + 5, handleX + HANDLE_W / 2, y + H - 4, KitUi.selectionFill());
            }
            boolean hot = dragging || isInBoundingBox(mouseX, mouseY);
            KitUi.handle(context, handleX, y, HANDLE_W, H,
                    dragging || preview.layer >= 0 ? KitUi.State.SELECTED : hot ? KitUi.State.HOVER : KitUi.State.NORMAL);
        }

        private void pick(double localX) {
            preview.setLayerAt(params, (localX - HANDLE_W / 2.0 - 1) / Math.max(1, width - HANDLE_W - 2));
        }

        @Override
        public boolean canFocus(FocusSource source) {
            return source == FocusSource.MOUSE_CLICK;
        }

        @Override
        public boolean onMouseDown(double mouseX, double mouseY, int button) {
            super.onMouseDown(mouseX, mouseY, button);
            if (button != 0 || preview.depth(params) <= 1) return false;
            dragging = true;
            pick(mouseX);
            return true;
        }

        @Override
        public boolean onMouseDrag(double mouseX, double mouseY, double deltaX, double deltaY, int button) {
            if (!dragging) return false;
            pick(mouseX);
            return true;
        }

        @Override
        public boolean onMouseUp(double mouseX, double mouseY, int button) {
            dragging = false;
            return super.onMouseUp(mouseX, mouseY, button);
        }

        @Override
        public boolean onMouseScroll(double mouseX, double mouseY, double amount) {
            preview.stepLayer(params, amount > 0 ? 1 : -1);
            return true;
        }
    }

    /** The 3D or slice preview: drag to turn, scroll to zoom (or step layers in slice views). Size and hints on top. */
    private class PreviewComponent extends BaseComponent {

        @Override
        public void draw(OwoUIDrawContext context, int mouseX, int mouseY, float partialTicks, float delta) {
            preview.gizmoAt = editing >= 0 ? new int[]{params.parts().get(editing).x(), params.parts().get(editing).y(), params.parts().get(editing).z()} : null;
            preview.gizmoHover = editing >= 0 ? preview.pickGizmo(mouseX, mouseY) : -1;
            preview.cropHover = cropDrag >= 0 ? cropDrag : preview.cropEdit ? preview.pickCrop(mouseX, mouseY) : -1;
            preview.cropActive = cropDrag;
            updateHandles();
            preview.resizeHover = resizeDrag >= 0 ? resizeDrag : showcaseHandle >= 0 ? showcaseHandle : preview.pickResize(mouseX, mouseY);
            preview.resizeActive = resizeDrag;
            // One pixel in: the cutout's frame goes around the preview
            preview.render(context, font, x + 1, y + 1, width - 2, height - 2, params);
            // Block count and size in the top left corner, one fact per line
            int lineY = y + 4;
            String size = preview.sizeText(params);
            // (nothing to build: the preview says so in the middle)
            for (String line : size.equals(I18n.get("shapewright.screen.nothing_to_build")) ? new String[0] : size.split(" {2}· {2}")) {
                WellParts.overPreview(context, font, Component.literal(fit(line, width - 12)).getVisualOrderText(), x + 5, lineY, WellParts.CUTOUT_TEXT);
                lineY += 11;
            }
            // The length a resize handle under the mouse (or being dragged) changes, and what it is now
            int handle = preview.resizeHover;
            if (handle >= 0 && handle < handleList.size()) {
                WellParts.overPreview(context, font, Component.literal(fit(handleReadout(handleList.get(handle)), width - 12))
                        .getVisualOrderText(), x + 5, lineY + 2, WellParts.CUTOUT_TEXT);
            }
            // How to use the preview along the bottom, wrapped
            List<FormattedCharSequence> lines = hint.isEmpty() ? List.of() : font.split(Component.literal(hint), width - 12);
            int hintY = y + height - 4 - lines.size() * 10;
            for (FormattedCharSequence line : lines) {
                WellParts.overPreview(context, font, line, x + 5, hintY, WellParts.CUTOUT_MUTED);
                hintY += 10;
            }
        }

        @Override
        public boolean canFocus(FocusSource source) {
            return source == FocusSource.MOUSE_CLICK;
        }

        /** Gizmo axis being dragged (0 x, 1 y, 2 z), 3 for the centre (across the ground), or -1. */
        private int gizmoDrag = -1;
        /** Crop box handle being dragged (see {@link ShapePreview#pickCrop}), or -1; and the part of a block dragged so far. */
        private int cropDrag = -1;
        private double cropRest;
        /** Resize handle being dragged (its index in {@link #handleList}), or -1; the value it had and the blocks dragged so far. */
        private int resizeDrag = -1;
        private double resizeStart, resizeTotal;

        @Override
        public boolean onMouseDown(double mouseX, double mouseY, int button) {
            super.onMouseDown(mouseX, mouseY, button);
            Arrays.fill(dragRest, 0);
            cropRest = 0;
            cropDrag = preview.cropEdit && button == 0 ? preview.pickCrop(x + mouseX, y + mouseY) : -1;
            if (cropDrag >= 0) return true;
            resizeDrag = button == 0 ? preview.pickResize(x + mouseX, y + mouseY) : -1;
            if (resizeDrag >= 0 && resizeDrag < handleList.size()) {
                showcaseHandle = -1;
                trackChanges();
                lastEditTime = 0;
                resizing = true;
                resizeStart = ShapeLibrary.valueOf(params, handleList.get(resizeDrag));
                resizeTotal = 0;
                return true;
            }
            resizeDrag = -1;
            // owo hands mouse positions over relative to this component; the picking works in screen positions
            gizmoDrag = editing >= 0 ? preview.pickGizmo(x + mouseX, y + mouseY) : -1;
            // 3D turns; slice views drag the part being edited
            return preview.view == ShapePreview.View.THREE_D || editing >= 0;
        }

        @Override
        public boolean onMouseUp(double mouseX, double mouseY, int button) {
            gizmoDrag = -1;
            preview.gizmoActive = -1;
            cropDrag = -1;
            preview.cropActive = -1;
            if (resizeDrag >= 0) {
                resizing = false;
                trackChanges();
                lastEditTime = 0;
            }
            resizeDrag = -1;
            preview.resizeActive = -1;
            return super.onMouseUp(mouseX, mouseY, button);
        }

        @Override
        public boolean onMouseDrag(double mouseX, double mouseY, double deltaX, double deltaY, int button) {
            if (resizeDrag >= 0 && resizeDrag < handleList.size()) {
                // The handle follows the mouse along its axis: the length changes by the blocks it moved
                ShapeLibrary.Handle h = handleList.get(resizeDrag);
                double along = preview.dragAlongAxis(h.axis(), deltaX, deltaY);
                resizeTotal += h.high() ? along : -along;
                resizeTo(h, resizeStart + resizeTotal * h.perBlock());
                return true;
            }
            if (cropDrag >= 0) {
                cropRest += preview.cropDragBlocks(cropDrag, deltaX, deltaY);
                int step = (int) cropRest;
                cropRest -= step;
                if (step != 0) moveCrop(cropDrag, step);
                return true;
            }
            if (gizmoDrag >= 0 && editing >= 0) {
                preview.gizmoActive = gizmoDrag;
                if (gizmoDrag == 3) dragPart(deltaX, deltaY, false);
                else dragPartAlong(gizmoDrag, deltaX, deltaY);
                return true;
            }
            boolean moving = editing >= 0 && (preview.view != ShapePreview.View.THREE_D || Screen.hasShiftDown() || Screen.hasControlDown());
            if (moving) {
                dragPart(deltaX, deltaY, preview.view == ShapePreview.View.THREE_D && Screen.hasControlDown());
                return true;
            }
            if (preview.view != ShapePreview.View.THREE_D) return false;
            preview.drag(deltaX, deltaY);
            return true;
        }

        @Override
        public boolean onMouseScroll(double mouseX, double mouseY, double amount) {
            preview.scroll(params, amount);
            return true;
        }
    }

    /** Docked, the world is the preview: it stays sharp. */
    @Override
    public boolean blursWorld() {
        return !docked;
    }

    @Override
    public void renderBackground(net.minecraft.client.gui.GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (docked) return;
        super.renderBackground(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (docked && mouseX > dockW + 6) {
            lookingAround = true;
            return true;
        }
        lookingAround = false;
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (docked && lookingAround && minecraft != null && minecraft.player != null) {
            minecraft.player.turn(deltaX * 5.0, deltaY * 5.0);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        lookingAround = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
