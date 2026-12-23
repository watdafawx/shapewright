package io.github.watdafawx.shapewright.editor.client;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.EditOp;
import io.github.watdafawx.shapewright.editor.BiomeBrush;
import io.github.watdafawx.shapewright.editor.EditRequest;
import io.github.watdafawx.shapewright.editor.EditorClip;
import io.github.watdafawx.shapewright.editor.EditorMath;
import io.github.watdafawx.shapewright.editor.Scatter;
import io.github.watdafawx.shapewright.editor.StepMaterial;
import io.github.watdafawx.shapewright.editor.path.PathSettings;
import io.github.watdafawx.shapewright.editor.Noise;
import io.github.watdafawx.shapewright.editor.Mix;
import io.github.watdafawx.shapewright.editor.Wand;
import io.github.watdafawx.shapewright.editor.Voxels;
import io.github.watdafawx.shapewright.editor.Region;
import io.github.watdafawx.shapewright.editor.SelectionShapes;
import io.github.watdafawx.shapewright.editor.brush.BrushSettings;
import io.github.watdafawx.shapewright.editor.brush.BrushTool;
import io.github.watdafawx.shapewright.editor.brush.Stroke;
import io.github.watdafawx.shapewright.hud.HudModel;
import io.github.watdafawx.foxui.KitButton;
import io.github.watdafawx.foxui.KitEditBox;
import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.KitScaled;
import io.github.watdafawx.shapewright.client.kit.KitText;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import io.github.watdafawx.shapewright.editor.client.EditorOverlay.Tone;
import io.github.watdafawx.shapewright.mixin.KeyMappingAccessor;
import io.github.watdafawx.shapewright.network.EditorGotoC2SPacket;
import io.github.watdafawx.shapewright.network.EditorStopC2SPacket;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.network.RedoPacket;
import io.github.watdafawx.shapewright.network.UndoPacket;
import io.github.watdafawx.shapewright.platform.Services;
import io.github.watdafawx.shapewright.screen.BlockPickerScreen;
import io.github.watdafawx.shapewright.screen.PaletteScreen;
import io.github.watdafawx.shapewright.palette.PaletteClientState;
import io.github.watdafawx.shapewright.palette.BlockPalette;
import io.github.watdafawx.shapewright.screen.SchematicLibraryFilter;
import io.github.watdafawx.shapewright.screen.SchematicLibraryScreen;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.screen.ScreenWidgets;
import io.github.watdafawx.shapewright.screen.UndoHistoryScreen;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.Util;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/** The world editor's panels and input. Whatever is not on a panel is the world. */
public final class EditorScreen extends Screen implements KitScaled {

    private static final int TOP_H = 22, BOTTOM_H = 20, SIDE_W = 170;
    /** The tool bar, the panels and the bottom bar over the world need about this much room (GUI pixels) for Auto. */
    private static final KitScaleBinding SCALE = KitScaleBinding.forScreen(ShapeKit.PREFS, "world-editor", 410, 240);
    /** Blocks looked at per frame for the counts on the buttons. */
    private static final int COUNT_PER_FRAME = 40_000;
    /** Flying speed in blocks a second, before the speed slider. */
    private static final double FLY_SPEED = 16;

    private enum Mode { NONE, LOOK, ORBIT, PAN, FACE, BOX, STROKE, LASSO, HANDLE, POINT, PAINT }

    private final EditorCounts counts = new EditorCounts();
    private final Brush brush = new Brush();
    private final ViewPanel view = new ViewPanel();
    private KitButton viewButton;
    /** The paint block Alt+click fills. */
    private int paintSlot;
    /** The column under the pointer while a stroke is drawn, and the view it was read with. */
    private @Nullable BlockPos aimed;
    private @Nullable Aim aim;
    /** Height of the tool strip, the panel on the right and the small one beside the tools. */
    private int toolsHeight, panelHeight, optionsHeight;
    /** The tool strip's buttons, each lit while its tool is the one in use. */
    private final List<ToolButton> toolButtons = new ArrayList<>();

    private record ToolButton(KitButton button, boolean current) {}
    /** The loop being drawn, as screen x, y, x, y... */
    private final DoubleArrayList loop = new DoubleArrayList();
    /** A box being dragged out that is to be joined to the selection. */
    private @Nullable BlockBox pending;
    private @Nullable MoveTool.Handle handle;
    private @Nullable KitButton matchButton, reachButton, surfaceButton, combineButton;
    private @Nullable KitButton turnLeft, turnRight, flip, flipUp, copy, moveAir, moveEntities, apply, resetMove;
    private @Nullable KitButton copySelection, cutSelection, pasteCopy, saveSelection;
    private @Nullable KitButton regenHeader, regenArea, regenSeed, regenFill, regenerate;
    private @Nullable KitButton adjustHeader, lassoDraw;
    private @Nullable SelectBrush painting;
    /** Around the block the selection brush would paint at. */
    private @Nullable BlockBox brushAt;
    /** The row for naming the schematic to save is up. */
    private boolean saving;
    private @Nullable EditBox saveName;
    private static final String[] FORMATS = {".schem", ".litematic", ".nbt"};
    private static int format;
    private static String lastName = "";
    /** The schematic last picked, shown selected in the library. */
    private static String lastSchematic = "";
    /** Where the pointer was last seen, for what a key press points at. */
    private double pointerX, pointerY;
    private @Nullable KitButton slopeToggle, slopeSteps, sculptToggle, smoothModeButton;
    private @Nullable KitButton paintModeButton, biomeButton, columnToggle, turnsToggle, mirrorToggle;
    /** Where the scatter brush says what is copied. */
    private int copyInfoY;
    private @Nullable KitButton heightLock, naturalOnly, clearPlants, inSelection, noiseButton;
    private @Nullable KitButton mixToggle, maskHeader, maskExcept, maskSurface, pathMode, pathLevel, pathSteps,
            pathReplace, pathPlants, pathNatural, buildPath, clearPath;
    private @Nullable StepSlot stepSlot;

    private Mode mode = Mode.NONE;
    private double pressX, pressY;
    private int modeButton;
    private Vec3 pivot = Vec3.ZERO;
    private double panDistance;
    private @Nullable BlockPos boxStart;
    private @Nullable EditorMath.FaceDrag faceDrag;
    private @Nullable EditorMath.Hit hover;
    /** The block slot Alt+click fills: 0 fill, 1 replace from, 2 replace with. */
    private int slot;
    private long lastFrame;

    private final List<EditBox> fields = new ArrayList<>();
    /** Set while the fields are written from the selection, so that does not count as typing. */
    private boolean syncing;
    private KitButton fit, fill, fillMode, replace, keepShape, delete, stop;
    private KitButton symmetry, symmetryCentre;

    EditorScreen() {
        super(Component.translatable("shapewright.editor.title"));
    }

    @Override
    public KitScaleBinding scaleBinding() {
        return SCALE;
    }

    /** The box face under the cursor, or being dragged. */
    @Nullable Direction highlighted() {
        if (faceDrag != null) return faceDrag.face();
        return mode == Mode.NONE && hover != null ? hover.face() : null;
    }

    Brush.@Nullable Preview preview() {
        return brush.preview();
    }

    @Nullable BlockBox pending() {
        return pending;
    }

    @Nullable BlockBox brushAt() {
        return brushAt;
    }

    /** The Move tool's handle under the cursor, or being pulled. */
    MoveTool.@Nullable Handle litHandle() {
        if (mode == Mode.HANDLE) return MoveTool.dragging();
        return mode == Mode.NONE ? handle : null;
    }

    private static boolean picking(EditorSession.Pick pick) {
        return EditorSession.tool == null && EditorSession.pick == pick;
    }

    // -------------------------------------------------------------------------
    // Layout
    // -------------------------------------------------------------------------

    private int sideX() {
        return width - SIDE_W - 4;
    }

    private static final int SIDE_Y = TOP_H + 6, SELECT_H = 190, TOOLS_W = 60, OPTIONS_X = TOOLS_W + 12, OPTIONS_W = 112;

    private boolean overPanel(double x, double y) {
        return y < TOP_H + 2 || y >= height - BOTTOM_H - 1
                || x >= sideX() - 2 && y >= SIDE_Y - 2 && y < SIDE_Y + panelHeight + 2
                || x < TOOLS_W + 8 && y >= SIDE_Y - 2 && y < SIDE_Y + toolsHeight + 2
                || optionsHeight > 0 && x >= OPTIONS_X - 2 && x < OPTIONS_X + OPTIONS_W + 2
                && y >= SIDE_Y - 2 && y < SIDE_Y + optionsHeight + 2;
    }

    @Override
    protected void init() {
        fields.clear();
        toolButtons.clear();

        // The display cog is the last thing in the tool bar, at its right end
        addRenderableWidget(KitUi.display(this, SCALE).trigger(width - 4 - 16, 3));
        int x = width - 4 - 18;
        x = topButton(x, 44, "close", b -> EditorSession.close());
        x = topButton(x, 58, "goto", b -> goThere());
        x = topButton(x, 50, "history", b -> EditorSession.visit(new UndoHistoryScreen(true)));
        x = topButton(x, 38, "redo", b -> redo());
        x = topButton(x, 38, "undo", b -> undo());
        symmetry = button(x - 62, 3, 60, 16, Component.empty(), b -> EditorSession.cycleSymmetry(inView()));
        symmetry.setTooltip(Tooltip.create(text("symmetry.tooltip")));
        symmetryCentre = button(x - 104, 3, 40, 16, text("symmetry.centre"),
                b -> EditorSession.centreSymmetry(EditorSession.symmetry.mode(), inView()));
        symmetryCentre.setTooltip(Tooltip.create(text("symmetry.centre.tooltip")));
        // Stands left of the symmetry buttons, wherever they end
        viewButton = button(0, 3, 40, 16, text("view"), b -> toggleView());
        viewButton.setTooltip(Tooltip.create(text("view.tooltip")));

        int toolY = SIDE_Y + 4;
        toolY = toolButton(toolY, null, EditorSession.Pick.BOX, "select");
        for (BrushTool tool : BrushTool.values()) toolY = toolButton(toolY, tool, EditorSession.pick, tool.key());
        toolY += 6;
        toolY = toolButton(toolY, null, EditorSession.Pick.WAND, "wand");
        toolY = toolButton(toolY, null, EditorSession.Pick.LASSO, "lasso");
        toolY = toolButton(toolY, null, EditorSession.Pick.MOVE, "move");
        toolY = toolButton(toolY, null, EditorSession.Pick.PATH, "path");
        toolsHeight = toolY + 2 - SIDE_Y;

        slopeToggle = slopeSteps = sculptToggle = smoothModeButton = heightLock = naturalOnly = clearPlants = inSelection = noiseButton = null;
        paintModeButton = biomeButton = columnToggle = turnsToggle = mirrorToggle = null;
        mixToggle = maskHeader = maskExcept = maskSurface = pathMode = pathLevel = pathSteps = pathReplace = null;
        pathPlants = pathNatural = buildPath = clearPath = null;
        stepSlot = null;
        fit = fill = fillMode = replace = keepShape = delete = null;
        matchButton = reachButton = surfaceButton = combineButton = null;
        turnLeft = turnRight = flip = flipUp = copy = moveAir = moveEntities = apply = resetMove = null;
        copiesSlider = null;
        copySelection = cutSelection = pasteCopy = saveSelection = null;
        regenHeader = regenArea = regenSeed = regenFill = regenerate = null;
        adjustHeader = lassoDraw = null;
        saveName = null;
        optionsHeight = 0;
        if (ViewAids.panelOpen) {
            view.init(this, sideX() + 4, SIDE_Y, SIDE_W - 8);
            panelHeight = view.height(panelRoom());
        } else if (EditorSession.tool != null) {
            initBrushPanel(EditorSession.tool);
            // A biome takes no mask
            if (!Brush.painting(EditorSession.PaintMode.BIOME)) initOptions();
        } else if (carries()) {
            initMovePanel();
        } else if (EditorSession.pick == EditorSession.Pick.PATH) {
            initPathPanel();
            initOptions();
        } else {
            initSelectPanel();
            initOptions();
        }

        addRenderableWidget(new SpeedSlider(width - 94, height - BOTTOM_H + 2, 90, 16));
        stop = button(width - 134, height - BOTTOM_H + 2, 38, 16, text("stop"),
                b -> Services.NETWORK.sendPayloadToServer(new EditorStopC2SPacket()));
        updateWidgets();
    }

    private int toolButton(int y, @Nullable BrushTool tool, EditorSession.Pick pick, String key) {
        KitButton b = button(8, y, TOOLS_W - 4, 16, text("tool." + key), press -> useTool(tool, pick));
        b.setTooltip(Tooltip.create(text("tool." + key + ".tooltip")));
        toolButtons.add(new ToolButton(b, tool == EditorSession.tool && (tool != null || pick == EditorSession.pick)));
        return y + 18;
    }

    private void useTool(@Nullable BrushTool tool, EditorSession.Pick pick) {
        brush.finish();
        brush.hover(null);
        letGo();
        MoveTool.close();
        handle = null;
        saving = false;
        ViewAids.panelOpen = ViewAids.ruler = false;
        EditorSession.schematic = null;
        EditorSession.tool = tool;
        EditorSession.pick = pick;
        rebuildWidgets();
    }

    /** Puts the View panel where the tool's is, or takes it away again; the ruler goes off with it. */
    private void toggleView() {
        letGo();
        brush.hover(null);
        handle = null;
        saving = false;
        ViewAids.panelOpen = !ViewAids.panelOpen;
        ViewAids.ruler &= ViewAids.panelOpen;
        rebuildWidgets();
    }

    /** How tall the panel on the right may be. */
    private int panelRoom() {
        return height - BOTTOM_H - 2 - SIDE_Y;
    }

    /** The small panel beside the tools: how picking works, and the mask. */
    private void initOptions() {
        int x = OPTIONS_X + 4, w = OPTIONS_W - 8, y = SIDE_Y + 4;
        boolean picks = EditorSession.tool == null && EditorSession.pick != EditorSession.Pick.PATH;
        if (picks) {
            combineButton = button(x, y, w, 16, Component.empty(), b -> {
                Region.Combine[] all = Region.Combine.values();
                EditorSession.combine = all[(EditorSession.combine.ordinal() + 1) % all.length];
            });
            combineButton.setTooltip(Tooltip.create(text("combine.tooltip")));
            y += 18;
        }
        if (picking(EditorSession.Pick.WAND)) {
            matchButton = button(x, y, w, 16, Component.empty(), b -> {
                Picker.Match[] all = Picker.Match.values();
                EditorSession.match = all[(EditorSession.match.ordinal() + 1) % all.length];
            });
            matchButton.setTooltip(Tooltip.create(text("match.tooltip")));
            y += 18;
            reachButton = button(x, y, w, 16, Component.empty(), b -> {
                Wand.Reach[] all = Wand.Reach.values();
                EditorSession.reach = all[(EditorSession.reach.ordinal() + 1) % all.length];
            });
            reachButton.setTooltip(Tooltip.create(text("reach.tooltip")));
            y += 18;
            surfaceButton = button(x, y, w, 16, Component.empty(), b -> EditorSession.surfaceOnly = !EditorSession.surfaceOnly);
            surfaceButton.setTooltip(Tooltip.create(text("surface.tooltip")));
            y += 18;
        } else if (picking(EditorSession.Pick.LASSO)) {
            lassoDraw = button(x, y, w, 16, Component.empty(), b -> {
                EditorSession.lassoBrush = !EditorSession.lassoBrush;
                rebuildWidgets();
            });
            lassoDraw.setTooltip(Tooltip.create(text("lasso_draw.tooltip")));
            y += 18;
            if (EditorSession.lassoBrush) {
                y = slider(x, y, w, "radius", 1, 16, () -> EditorSession.selectRadius, v -> EditorSession.selectRadius = v);
                surfaceButton = button(x, y, w, 16, Component.empty(), b -> EditorSession.surfaceOnly = !EditorSession.surfaceOnly);
                surfaceButton.setTooltip(Tooltip.create(text("surface.tooltip")));
                y += 18;
            } else {
                y = slider(x, y, w, "lasso_depth", 1, 64, () -> EditorSession.lassoDepth, v -> EditorSession.lassoDepth = v);
            }
        } else if (picking(EditorSession.Pick.BOX)) {
            y = adjustSection(x, y, w);
        }
        y = maskSection(x, y, w);
        if (picks) y = regenSection(x, y, w);
        optionsHeight = y + 2 - SIDE_Y;
    }

    /** Buttons that grow, shrink and thin the selection. @return where they end */
    private int adjustSection(int x, int y, int w) {
        adjustHeader = button(x, y, w, 16, Component.empty(), b -> {
            EditorSession.adjustOpen = !EditorSession.adjustOpen;
            if (EditorSession.adjustOpen) EditorSession.maskOpen = EditorSession.regenOpen = false;
            rebuildWidgets();
        });
        adjustHeader.setTooltip(Tooltip.create(text("adjust.tooltip")));
        y += 18;
        if (!EditorSession.adjustOpen) return y;
        int third = (w - 4) / 3, half = (w - 2) / 2;
        adjust(x, y, half, "grow", r -> SelectionShapes.grow(r, minecraft.level.getMinBuildHeight(),
                minecraft.level.getMaxBuildHeight() - 1));
        adjust(x + half + 2, y, half, "shrink", SelectionShapes::shrink);
        y += 18;
        adjust(x, y, half, "shell", r -> SelectionShapes.part(r, SelectionShapes.Part.SHELL));
        adjust(x + half + 2, y, half, "walls", r -> SelectionShapes.part(r, SelectionShapes.Part.WALLS));
        y += 18;
        adjust(x, y, third, "floor", r -> SelectionShapes.part(r, SelectionShapes.Part.FLOOR));
        adjust(x + third + 2, y, third, "top", r -> SelectionShapes.part(r, SelectionShapes.Part.TOP));
        adjust(x + 2 * (third + 2), y, w - 2 * (third + 2), "edges", r -> SelectionShapes.part(r, SelectionShapes.Part.EDGES));
        y += 18;
        // Unlike the ones above, these work on what is selected rather than on the selection
        button(x, y, third, 16, text("drain"), bt -> EditorSession.edit(EditOp.DRAIN))
                .setTooltip(Tooltip.create(text("drain.tooltip")));
        button(x + third + 2, y, third, 16, text("analyze"), bt -> {
            Region region = within();
            if (region != null) EditorSession.visit(new AnalyzeScreen(this, region));
        }).setTooltip(Tooltip.create(text("analyze.tooltip")));
        button(x + 2 * (third + 2), y, w - 2 * (third + 2), 16, text("biome"), bt -> {
            Region region = within();
            if (region != null) EditorSession.visit(new BiomeScreen(this, region));
        }).setTooltip(Tooltip.create(text("biome.tooltip")));
        y += 18;
        button(x, y, w, 16, text("ops.title"), bt -> {
            if (within() != null) EditorSession.visit(new OperationsScreen(this));
        }).setTooltip(Tooltip.create(text("ops.tooltip")));
        return y + 18;
    }

    /** The selection, unless there is none or it is more than an edit may take, which is said. */
    private @Nullable Region within() {
        Region region = EditorSession.region();
        if (region != null && region.size() > ServerConfig.INSTANCE.editorMaxBlocks) {
            EditorSession.say(text("too_big", ServerConfig.INSTANCE.editorMaxBlocks), HudModel.Tone.BAD);
            return null;
        }
        return region;
    }

    private void adjust(int x, int y, int w, String key, UnaryOperator<Region> change) {
        button(x, y, w, 16, text("adjust." + key), b -> EditorSession.reshape(change))
                .setTooltip(Tooltip.create(text("adjust." + key + ".tooltip")));
    }

    /** World gen again over the selection. Unfolding it folds the mask: there is not room for both. */
    private int regenSection(int x, int y, int w) {
        regenHeader = button(x, y, w, 16, Component.empty(), b -> {
            EditorSession.regenOpen = !EditorSession.regenOpen;
            if (EditorSession.regenOpen) EditorSession.maskOpen = EditorSession.adjustOpen = false;
            rebuildWidgets();
        });
        regenHeader.setTooltip(Tooltip.create(text("regen.tooltip")));
        y += 18;
        if (!EditorSession.regenOpen) return y;
        regenArea = button(x, y, w, 16, Component.empty(), b -> EditorSession.regenChunks = !EditorSession.regenChunks);
        regenArea.setTooltip(Tooltip.create(text("regen.area.tooltip")));
        y += 18;
        regenSeed = button(x, y, w, 16, Component.empty(), b -> EditorSession.regenNewSeed = !EditorSession.regenNewSeed);
        regenSeed.setTooltip(Tooltip.create(text("regen.seed.tooltip")));
        y += 18;
        regenFill = button(x, y, w, 16, Component.empty(), b -> EditorSession.regenGaps = !EditorSession.regenGaps);
        regenFill.setTooltip(Tooltip.create(text("regen.fill.tooltip")));
        y += 18;
        regenerate = button(x, y, w, 16, text("regen.go"), b -> EditorSession.regenerate());
        return y + 18;
    }

    /** The mask's rows, shown when unfolded. @return where they end */
    private int maskSection(int x, int y, int w) {
        maskHeader = button(x, y, w, 16, Component.empty(), b -> {
            EditorSession.maskOpen = !EditorSession.maskOpen;
            if (EditorSession.maskOpen) EditorSession.regenOpen = EditorSession.adjustOpen = false;
            rebuildWidgets();
        });
        maskHeader.setTooltip(Tooltip.create(text("mask.tooltip")));
        y += 18;
        if (!EditorSession.maskOpen) return y;
        for (int i = 0; i < EditorSession.maskBlocks.length; i++) addRenderableWidget(new MaskSlot(x + i * 26, y, i));
        y += 18;
        maskExcept = button(x, y, w, 16, Component.empty(), b -> EditorSession.maskExcept = !EditorSession.maskExcept);
        y += 18;
        heightField(x, y, w / 2 - 1, "mask.min_y", EditorSession.maskMinY, v -> EditorSession.maskMinY = v);
        heightField(x + w / 2 + 1, y, w / 2 - 1, "mask.max_y", EditorSession.maskMaxY, v -> EditorSession.maskMaxY = v);
        y += 18;
        y = slider(x, y, w, "mask.min_slope", 0, 90, () -> EditorSession.maskMinSlope, v -> EditorSession.maskMinSlope = v);
        y = slider(x, y, w, "mask.max_slope", 0, 90, () -> EditorSession.maskMaxSlope, v -> EditorSession.maskMaxSlope = v);
        maskSurface = button(x, y, w - 36, 16, Component.empty(), b -> EditorSession.maskSurface = !EditorSession.maskSurface);
        maskSurface.setTooltip(Tooltip.create(text("surface.tooltip")));
        button(x + w - 34, y, 34, 16, text("mask.clear"), b -> {
            EditorSession.clearMask();
            rebuildWidgets();
        });
        return y + 18;
    }

    private void heightField(int x, int y, int w, String key, @Nullable Integer value, Consumer<Integer> set) {
        EditBox field = new KitEditBox(KitTheme::get, font, x, y + 1, w, 14, text(key));
        field.setFilter(t -> t.matches("-?\\d{0,4}"));
        field.setMaxLength(5);
        field.setValue(value == null ? "" : value.toString());
        field.setHint(text(key));
        field.setResponder(typed -> {
            // Empty, or only a minus so far: no limit
            set.accept(typed.isEmpty() || typed.equals("-") ? null : Integer.valueOf(typed));
        });
        addRenderableWidget(field);
    }

    private void initPathPanel() {
        int px = sideX() + 4, w = SIDE_W - 8, half = (w - 2) / 2, y = SIDE_Y + 18;
        boolean road = EditorSession.pathMode == PathSettings.Mode.ROAD;
        if (road) {
            pathMode = button(px, y, half, 16, Component.empty(), b -> {
                EditorSession.pathMode = PathSettings.Mode.TUBE;
                rebuildWidgets();
            });
            pathMode.setTooltip(Tooltip.create(text("path.mode.tooltip")));
            pathSteps = button(px + half + 2, y, w - half - 2, 16, Component.empty(), b -> {
                EditorSession.pathSteps = !EditorSession.pathSteps;
                if (EditorSession.pathSteps) warnPathSteps();
            });
            pathSteps.setTooltip(Tooltip.create(text("steps.road.tooltip")));
            y += 18;
            addRenderableWidget(new IntSlider(px, y, half, "path.width", 1, PathSettings.MAX_WIDTH,
                    () -> EditorSession.pathWidth, v -> EditorSession.pathWidth = v));
            addRenderableWidget(new IntSlider(px + half + 2, y, w - half - 2, "path.blend", 0, PathSettings.MAX_BLEND,
                    () -> EditorSession.pathBlend, v -> EditorSession.pathBlend = v));
            y += 18;
            int third = (w - 4) / 3;
            pathLevel = button(px, y, third, 16, Component.empty(), b -> EditorSession.pathLevel = !EditorSession.pathLevel);
            pathLevel.setTooltip(Tooltip.create(text("path.level.tooltip")));
            pathPlants = button(px + third + 2, y, third, 16, Component.empty(), b -> EditorSession.clearPlants = !EditorSession.clearPlants);
            pathPlants.setTooltip(Tooltip.create(text("clear_plants.tooltip")));
            pathNatural = button(px + 2 * (third + 2), y, w - 2 * (third + 2), 16, Component.empty(),
                    b -> EditorSession.naturalOnly = !EditorSession.naturalOnly);
            pathNatural.setTooltip(Tooltip.create(text("natural_only.tooltip")));
            y += 18;
        } else {
            pathMode = button(px, y, w, 16, Component.empty(), b -> {
                EditorSession.pathMode = PathSettings.Mode.ROAD;
                rebuildWidgets();
            });
            pathMode.setTooltip(Tooltip.create(text("path.mode.tooltip")));
            y += 18;
            y = slider(px, y, w, "path.width", 1, PathSettings.MAX_WIDTH, () -> EditorSession.pathWidth, v -> EditorSession.pathWidth = v);
            y = slider(px, y, w, "path.offset", PathSettings.MIN_OFFSET, PathSettings.MAX_OFFSET,
                    () -> EditorSession.pathOffset, v -> EditorSession.pathOffset = v);
            y = slider(px, y, w, "path.sag", 0, PathSettings.MAX_SAG, () -> EditorSession.pathSag, v -> EditorSession.pathSag = v);
            pathReplace = button(px, y, w, 16, Component.empty(), b -> EditorSession.pathReplace = !EditorSession.pathReplace);
            pathReplace.setTooltip(Tooltip.create(text("path.replace.tooltip")));
            y += 18;
        }
        y = mixRows(px, y, w);
        buildPath = button(px, y, half, 16, text("path.build"), b -> EditorSession.buildPath());
        clearPath = button(px + half + 2, y, w - half - 2, 16, text("path.clear"), b -> PathTool.clear());
        panelHeight = y + 20 - SIDE_Y;
    }

    /** The mix: its blocks and shares, how they are spread and how big. */
    private int mixRows(int px, int y, int w) {
        for (int i = 0; i < EditorSession.paint.length; i++, y += 17) {
            addRenderableWidget(new PaintSlot(px, y, w - 54, i));
            addRenderableWidget(new ShareSlider(px + w - 52, y, 52, i));
        }
        noiseButton = button(px, y, w / 2 - 1, 16, Component.empty(), b -> {
            Noise[] all = Noise.values();
            EditorSession.noise = all[(EditorSession.noise.ordinal() + 1) % all.length];
        });
        noiseButton.setTooltip(Tooltip.create(text("noise.tooltip")));
        addRenderableWidget(new IntSlider(px + w / 2 + 1, y, w / 2 - 1, "scale", 1, Mix.MAX_SCALE,
                () -> EditorSession.scale, v -> EditorSession.scale = v));
        return y + 18;
    }

    private void initMovePanel() {
        int px = sideX() + 4, w = SIDE_W - 8, half = (w - 2) / 2, y = SIDE_Y + 46;
        boolean pasting = picking(EditorSession.Pick.PASTE);
        turnLeft = button(px, y, half, 16, text("turn_left"), b -> MoveTool.turn(-1));
        turnRight = button(px + half + 2, y, half, 16, text("turn_right"), b -> MoveTool.turn(1));
        y += 18;
        flip = button(px, y, half, 16, text("flip"), b -> mirror());
        flip.setTooltip(Tooltip.create(text("flip.tooltip")));
        flipUp = button(px + half + 2, y, half, 16, text("flip_up"), b -> MoveTool.flip(Direction.Axis.Y));
        flipUp.setTooltip(Tooltip.create(text("flip_up.tooltip")));
        y += 18;
        if (!pasting) {
            copy = button(px, y, w, 16, Component.empty(), b -> EditorSession.moveCopy = !EditorSession.moveCopy);
            copy.setTooltip(Tooltip.create(text("copy.tooltip")));
            y += 18;
        }
        moveAir = button(px, y, half, 16, Component.empty(), b -> {
            if (pasting) EditorSession.pasteAir = !EditorSession.pasteAir;
            else EditorSession.moveAir = !EditorSession.moveAir;
        });
        moveAir.setTooltip(Tooltip.create(text(pasting ? "paste.air.tooltip" : "move_air.tooltip")));
        moveEntities = button(px + half + 2, y, half, 16, Component.empty(), b -> EditorSession.entities = !EditorSession.entities);
        moveEntities.setTooltip(Tooltip.create(text("entities.tooltip")));
        y += 22;
        apply = button(px, y, half, 16, text(pasting ? "paste" : "apply"), b -> {
            if (pasting) paste();
            else EditorSession.move();
        });
        resetMove = button(px + half + 2, y, half, 16, text(pasting ? "cancel" : "reset"), b -> {
            if (pasting) useTool(null, EditorSession.Pick.BOX);
            else MoveTool.reset();
        });
        copiesSlider = null;
        if (!pasting) {
            y += 22;
            copiesSlider = addRenderableWidget(new IntSlider(px, y, w, "copies", 1, 32,
                    () -> MoveTool.copies, v -> MoveTool.copies = v));
            y += 18;
            button(px, y, half, 16, text("beside"), b -> MoveTool.beside(Direction.fromYRot(EditorSession.camera().yaw())))
                    .setTooltip(Tooltip.create(text("beside.tooltip")));
            button(px + half + 2, y, half, 16, text("above"), b -> MoveTool.beside(Direction.UP))
                    .setTooltip(Tooltip.create(text("above.tooltip")));
        }
        panelHeight = y + 20 - SIDE_Y;
    }

    /** Whether the Move tool's ghost and handles are up, for a move or a paste. */
    private static boolean carries() {
        return picking(EditorSession.Pick.MOVE) || picking(EditorSession.Pick.PASTE);
    }

    /** Takes up the copy, standing on what is pointed at, else on what is in the middle of the view. */
    private void startPaste() {
        if (EditorSession.clip == null) {
            EditorSession.say(text("nothing_copied"), HudModel.Tone.BAD);
            return;
        }
        useTool(null, EditorSession.Pick.PASTE);
        MoveTool.carry(EditorSession.clip, EditorSession.clipCorner);
        BlockHitResult block = overPanel(pointerX, pointerY) ? blockUnder(width / 2.0, height / 2.0)
                : blockUnder(pointerX, pointerY);
        if (block != null) standOn(block);
    }

    private void browseSchematics() {
        EditorSession.visit(new SchematicLibraryScreen(this, lastSchematic, text("schematic.title"),
                SchematicLibrary::entries, entry -> null, this::startSchematic));
    }

    /** Takes up a schematic of the library, standing on what is in the middle of the view. */
    private void startSchematic(String name) {
        lastSchematic = name;
        SchematicPaste picked = SchematicPaste.read(name);
        if (picked == null) return;
        useTool(null, EditorSession.Pick.PASTE);
        EditorSession.schematic = picked;
        MoveTool.carry(picked.clip(), BlockPos.containing(EditorSession.camera().position()));
        BlockHitResult block = blockUnder(width / 2.0, height / 2.0);
        if (block != null) standOn(block);
    }

    private void standOn(BlockHitResult block) {
        MoveTool.standOn(block.getBlockPos().relative(block.getDirection()));
    }

    private void paste() {
        if (EditorSession.paste()) useTool(null, EditorSession.Pick.BOX);
    }

    private void setSaving(boolean on) {
        saving = on;
        rebuildWidgets();
        if (on) setFocused(saveName);
    }

    private void saveNow() {
        if (saveName == null) return;
        lastName = saveName.getValue();
        EditorSession.save(lastName, FORMATS[format]);
        setSaving(false);
    }

    /** Mirrors left to right as seen. */
    private void mirror() {
        MoveTool.flip(Direction.fromYRot(EditorSession.camera().yaw()).getAxis() == Direction.Axis.Z
                ? Direction.Axis.X : Direction.Axis.Z);
    }

    private void initBrushPanel(BrushTool tool) {
        int px = sideX() + 4, w = SIDE_W - 8, y = SIDE_Y + 18;
        if (tool == BrushTool.PAINT) {
            // Beside the title: the panel has no row to spare
            paintModeButton = button(px + w - 66, SIDE_Y + 2, 66, 14, Component.empty(), b -> {
                EditorSession.PaintMode[] all = EditorSession.PaintMode.values();
                EditorSession.paintMode = all[(EditorSession.paintMode.ordinal() + 1) % all.length];
                brush.hover(null);
                rebuildWidgets();
            });
            paintModeButton.setTooltip(Tooltip.create(text("paint_mode.tooltip")));
            if (EditorSession.paintMode != EditorSession.PaintMode.BLOCKS) {
                initPaintModePanel(px, y, w);
                return;
            }
        }
        y = slider(px, y, w, "radius", 1, BrushSettings.MAX_RADIUS, () -> EditorSession.radius, v -> EditorSession.radius = v);
        if (tool == BrushTool.FLATTEN) {
            y = slider(px, y, w, "flat", 0, 100, () -> EditorSession.flat, v -> EditorSession.flat = v);
        } else if (tool != BrushTool.PAINT) {
            y = slider(px, y, w, "strength", 1, 100, () -> EditorSession.strength, v -> EditorSession.strength = v);
        }
        boolean sculpt3d = (tool == BrushTool.RAISE || tool == BrushTool.LOWER) && EditorSession.sculpt3d;
        if (tool != BrushTool.SMOOTH && tool != BrushTool.PAINT && !sculpt3d) {
            y = slider(px, y, w, "smooth", 0, 100, () -> EditorSession.smooth, v -> EditorSession.smooth = v);
        }
        y = slider(px, y, w, "natural", 0, 100, () -> EditorSession.natural, v -> EditorSession.natural = v);
        if (tool == BrushTool.RAISE || tool == BrushTool.LOWER) {
            sculptToggle = button(px, y, w, 16, Component.empty(), b -> {
                EditorSession.sculpt3d = !EditorSession.sculpt3d;
                rebuildWidgets();
            });
            sculptToggle.setTooltip(Tooltip.create(text("sculpt.tooltip")));
            y += 18;
        }
        if (tool == BrushTool.SMOOTH) {
            smoothModeButton = button(px, y, w, 16, Component.empty(), b -> {
                EditorSession.smoothMode = switch (EditorSession.smoothMode) {
                    case GROUND -> BrushSettings.Mode.ROUGHEN;
                    case ROUGHEN -> BrushSettings.Mode.MELT;
                    default -> BrushSettings.Mode.GROUND;
                };
                rebuildWidgets();
            });
            smoothModeButton.setTooltip(Tooltip.create(text("smooth_mode.tooltip")));
            y += 18;
        }
        if (tool == BrushTool.FLATTEN) {
            int half = (w - 2) / 2;
            if (EditorSession.slope) {
                slopeToggle = button(px, y, half, 16, Component.empty(), b -> {
                    EditorSession.slope = false;
                    rebuildWidgets();
                });
                slopeSteps = button(px + half + 2, y, w - half - 2, 16, Component.empty(), b -> {
                    EditorSession.slopeSteps = !EditorSession.slopeSteps;
                    if (EditorSession.slopeSteps) warnStepMaterial(EditorSession.stepMaterial);
                    rebuildWidgets();
                });
                slopeSteps.setTooltip(Tooltip.create(text("steps.tooltip")));
            } else {
                slopeToggle = button(px, y, w, 16, Component.empty(), b -> {
                    EditorSession.slope = true;
                    rebuildWidgets();
                });
            }
            slopeToggle.setTooltip(Tooltip.create(text("slope.tooltip")));
            y += 18;
            heightLock = button(px, y, w, 16, Component.empty(), b -> {
                if (EditorSession.slope) EditorSession.slopeFrom = null;
                else EditorSession.lockedHeight = null;
            });
            heightLock.setTooltip(Tooltip.create(text(EditorSession.slope ? "slope.from.tooltip" : "height.tooltip")));
            y += 18;
            if (EditorSession.slope && EditorSession.slopeSteps) {
                stepSlot = addRenderableWidget(new StepSlot(px, y, w));
                y += 18;
            }
        }
        // Paint has the most rows: set closer, or the panel reaches under the bottom bar on the smallest screen
        int row = tool == BrushTool.PAINT ? 17 : 18;
        if (tool == BrushTool.PAINT) {
            y = mixRows(px, y, w) - 1;
            y = slider(px, y, w, "depth", 1, BrushSettings.MAX_DEPTH, () -> EditorSession.depth, v -> EditorSession.depth = v) - 1;
        }
        if (tool == BrushTool.FLATTEN) {
            // Keep Flatten within the 427x240 panel height even when slope + steps + material slot are all shown
            int half = (w - 2) / 2;
            naturalOnly = button(px, y, half, 16, Component.empty(), b -> EditorSession.naturalOnly = !EditorSession.naturalOnly);
            naturalOnly.setTooltip(Tooltip.create(text("natural_only.tooltip")));
            clearPlants = button(px + half + 2, y, w - half - 2, 16, Component.empty(), b -> EditorSession.clearPlants = !EditorSession.clearPlants);
            clearPlants.setTooltip(Tooltip.create(text("clear_plants.tooltip")));
            y += row;
        } else {
            naturalOnly = button(px, y, w, 16, Component.empty(), b -> EditorSession.naturalOnly = !EditorSession.naturalOnly);
            naturalOnly.setTooltip(Tooltip.create(text("natural_only.tooltip")));
            y += row;
            if (tool != BrushTool.PAINT) {
                clearPlants = button(px, y, w, 16, Component.empty(), b -> EditorSession.clearPlants = !EditorSession.clearPlants);
                clearPlants.setTooltip(Tooltip.create(text("clear_plants.tooltip")));
                y += 18;
            }
        }
        inSelection = button(px, y, w, 16, Component.empty(), b -> EditorSession.inSelection = !EditorSession.inSelection);
        inSelection.setTooltip(Tooltip.create(text("in_selection.tooltip")));
        panelHeight = y + row + 2 - SIDE_Y - (tool == BrushTool.PAINT ? 1 : 0);
    }

    /** The Paint brush painting a biome, or scattering copies. */
    private void initPaintModePanel(int px, int y, int w) {
        y = slider(px, y, w, "radius", 1, BrushSettings.MAX_RADIUS, () -> EditorSession.radius, v -> EditorSession.radius = v);
        if (EditorSession.paintMode == EditorSession.PaintMode.BIOME) {
            biomeButton = button(px, y, w, 16, Component.empty(), b -> EditorSession.visit(new BiomeScreen(this,
                    EditorSession.brushBiome, biome -> EditorSession.brushBiome = biome)));
            biomeButton.setTooltip(Tooltip.create(text("biome_brush.tooltip")));
            y += 18;
            y = slider(px, y, w, "biome_height", BiomeBrush.MIN_HEIGHT, BiomeBrush.MAX_HEIGHT,
                    () -> EditorSession.biomeHeight, v -> EditorSession.biomeHeight = v);
            columnToggle = button(px, y, w, 16, Component.empty(), b -> EditorSession.biomeColumn = !EditorSession.biomeColumn);
            columnToggle.setTooltip(Tooltip.create(text("biome_column.tooltip")));
            y += 18;
        } else {
            y = slider(px, y, w, "spacing", 0, Scatter.MAX_SPACING, () -> EditorSession.spacing, v -> EditorSession.spacing = v);
            turnsToggle = button(px, y, w, 16, Component.empty(), b -> EditorSession.randomTurns = !EditorSession.randomTurns);
            turnsToggle.setTooltip(Tooltip.create(text("random_turns.tooltip")));
            y += 18;
            mirrorToggle = button(px, y, w, 16, Component.empty(), b -> EditorSession.randomMirror = !EditorSession.randomMirror);
            mirrorToggle.setTooltip(Tooltip.create(text("random_mirror.tooltip")));
            y += 18;
            naturalOnly = button(px, y, w, 16, Component.empty(), b -> EditorSession.naturalOnly = !EditorSession.naturalOnly);
            naturalOnly.setTooltip(Tooltip.create(text("natural_only.tooltip")));
            y += 18;
        }
        inSelection = button(px, y, w, 16, Component.empty(), b -> EditorSession.inSelection = !EditorSession.inSelection);
        inSelection.setTooltip(Tooltip.create(text("in_selection.tooltip")));
        y += 20;
        if (EditorSession.paintMode == EditorSession.PaintMode.SCATTER) {
            copyInfoY = y;
            y += 24;
        }
        panelHeight = y - SIDE_Y;
    }

    private @Nullable IntSlider copiesSlider;

    private int slider(int x, int y, int w, String key, int min, int max, IntSupplier get, IntConsumer set) {
        addRenderableWidget(new IntSlider(x, y, w, key, min, max, get, set));
        return y + 18;
    }

    private void initSelectPanel() {
        panelHeight = SELECT_H;
        int px = sideX() + 4, w = SIDE_W - 8, y = SIDE_Y + 4;
        for (int row = 0; row < 2; row++) {
            for (int axis = 0; axis < 3; axis++) addField(px + 26 + axis * 46, y + 10 + row * 16, row, axis);
        }
        // Beside the title, where it needs no selection and no row of its own
        button(px + w - 62, SIDE_Y + 1, 62, 12, text("schematic"), b -> browseSchematics())
                .setTooltip(Tooltip.create(text("schematic.tooltip")));
        fit = button(px + w - 40, y + 42, 40, 14, text("fit"), b -> fit());
        fit.setTooltip(Tooltip.create(text("fit.tooltip")));

        addRenderableWidget(new Slot(px, y + 59, w - 34, 0, () -> EditorSession.fillWith.getBlock()));
        mixToggle = button(px + w - 32, y + 59, 32, 16, text("mix"), b -> {
            EditorSession.useMix = !EditorSession.useMix;
        });
        mixToggle.setTooltip(Tooltip.create(text("mix.tooltip")));
        fill = button(px, y + 76, w - 52, 16, text("fill"), b -> EditorSession.edit(EditOp.FILL));
        fillMode = button(px + w - 50, y + 76, 50, 16, Component.empty(),
                b -> EditorSession.airOnly = !EditorSession.airOnly);
        fillMode.setTooltip(Tooltip.create(text("air_only.tooltip")));

        addRenderableWidget(new Slot(px, y + 95, w, 1, () -> EditorSession.replaceFrom));
        addRenderableWidget(new Slot(px, y + 112, w, 2, () -> EditorSession.replaceTo.getBlock()));
        replace = button(px, y + 129, w - 52, 16, text("replace"), b -> EditorSession.edit(EditOp.REPLACE));
        keepShape = button(px + w - 50, y + 129, 50, 16, Component.empty(),
                b -> EditorSession.keepShape = !EditorSession.keepShape);
        keepShape.setTooltip(Tooltip.create(text("keep_shape.tooltip")));

        delete = button(px, y + 148, w, 16, text("delete"), b -> EditorSession.edit(EditOp.DELETE));
        if (saving) {
            saveName = new KitEditBox(KitTheme::get, font, px + 1, y + 168, w - 90, 14, text("save.name"));
            saveName.setMaxLength(60);
            saveName.setHint(text("save.name"));
            saveName.setValue(lastName);
            addRenderableWidget(saveName);
            button(px + w - 86, y + 167, 52, 16, Component.literal(FORMATS[format]), b -> {
                format = (format + 1) % FORMATS.length;
                b.setMessage(Component.literal(FORMATS[format]));
            });
            saveSelection = button(px + w - 32, y + 167, 32, 16, text("save.confirm"), b -> saveNow());
            saveSelection.setTooltip(Tooltip.create(text("save.tooltip")));
            return;
        }
        int quarter = (w - 6) / 4;
        copySelection = button(px, y + 167, quarter, 16, text("clip.copy"), b -> EditorSession.copy());
        copySelection.setTooltip(Tooltip.create(text("clip.copy.tooltip")));
        cutSelection = button(px + quarter + 2, y + 167, quarter, 16, text("clip.cut"), b -> EditorSession.cut());
        cutSelection.setTooltip(Tooltip.create(text("clip.cut.tooltip")));
        pasteCopy = button(px + 2 * (quarter + 2), y + 167, quarter, 16, text("paste"), b -> startPaste());
        pasteCopy.setTooltip(Tooltip.create(text("clip.paste.tooltip")));
        saveSelection = button(px + 3 * (quarter + 2), y + 167, w - 3 * (quarter + 2), 16, text("save"),
                b -> setSaving(true));
        saveSelection.setTooltip(Tooltip.create(text("save.tooltip")));
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("shapewright.editor." + key, args);
    }

    KitButton button(int x, int y, int w, int h, Component label, Button.OnPress press) {
        return addRenderableWidget(ScreenWidgets.flatButton(x, y, w, h, label, press));
    }

    private int topButton(int right, int w, String key, Button.OnPress press) {
        KitButton b = button(right - w, 3, w, 16, text(key), press);
        if (key.equals("goto")) b.setTooltip(Tooltip.create(text("goto.tooltip")));
        return right - w - 2;
    }

    private void addField(int x, int y, int row, int axis) {
        EditBox field = new KitEditBox(KitTheme::get, font, x, y, 44, 14, text(row == 0 ? "corner" : "size"));
        field.setFilter(s -> s.matches("-?\\d{0,8}"));
        field.setMaxLength(9);
        field.setResponder(value -> typed(row, axis, value));
        fields.add(addRenderableWidget(field));
    }

    private void typed(int row, int axis, String value) {
        BlockBox box = EditorSession.selection();
        if (syncing || box == null) return;
        Region region = EditorSession.region();
        int number;
        try {
            number = Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return; // empty or a lone minus: still typing
        }
        if (Math.abs(number) > 30_000_000) return;
        if (row == 0) {
            BlockPos min = box.min();
            EditorSession.selectRegion(region.move(axis == 0 ? number - min.getX() : 0, axis == 1 ? number - min.getY() : 0,
                    axis == 2 ? number - min.getZ() : 0));
        } else if (number > 0 && region.isBox()) {
            int size = Math.min(number, 100_000);
            EditorSession.select(box.sized(axis == 0 ? size : box.sizeX(), axis == 1 ? size : box.sizeY(),
                    axis == 2 ? size : box.sizeZ()));
        }
    }

    // -------------------------------------------------------------------------
    // Drawing
    // -------------------------------------------------------------------------

    /** Nothing: the world is what is being worked on, so no dimming or blur. */
    /** The editor is worked in the world: it stays sharp behind the glass panels. */
    @Override
    public boolean blursWorld() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {}

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (minecraft == null || minecraft.level == null || minecraft.player == null) return;
        pointerX = mouseX;
        pointerY = mouseY;
        fly();
        ViewAids.follow(minecraft.level);
        boolean measuring = ViewAids.measuring();
        if (ViewAids.panelOpen) panelHeight = view.height(panelRoom());
        boolean overWorld = !overPanel(mouseX, mouseY);
        ViewAids.pointed = overWorld && mode == Mode.NONE && (ViewAids.blockInfo || measuring)
                ? target(mouseX, mouseY) : null;
        boolean selecting = EditorSession.tool == null;
        Region region = EditorSession.region();
        if (picking(EditorSession.Pick.MOVE)) MoveTool.follow(region);
        if (picking(EditorSession.Pick.PATH)) PathTool.follow(minecraft.level);
        if (mode == Mode.NONE) {
            hover = overWorld && resizable() ? faceUnder(mouseX, mouseY) : null;
            handle = overWorld && carries() && !measuring ? MoveTool.handleAt(mouseX, mouseY, width, height) : null;
        }
        if (!selecting) aimBrush(mouseX, mouseY, overWorld && !measuring);
        aimSelectBrush(mouseX, mouseY, overWorld && !measuring);
        // Inside solid ground the game would hide the chunks around the camera
        BlockPos eye = BlockPos.containing(EditorSession.camera().position());
        minecraft.smartCull = !minecraft.level.getBlockState(eye).isSolidRender(minecraft.level, eye);
        BlockBox box = EditorSession.selection();
        boolean pasting = picking(EditorSession.Pick.PASTE);
        boolean moving = pasting || picking(EditorSession.Pick.MOVE);
        boolean pathing = picking(EditorSession.Pick.PATH);
        if (selecting && !moving && !pathing && region != null && region.size() <= ServerConfig.INSTANCE.editorMaxBlocks) {
            counts.update(minecraft.level, region, COUNT_PER_FRAME);
        }
        updateWidgets();

        // Writing stands a little in front of its own depth: set back, or it shows through the panels drawn after
        g.pose().pushPose();
        g.pose().translate(0, 0, -100);
        if (moving && MoveTool.pending()) sizeLabel(g, MoveTool.destination(), null);
        else if (pending != null) sizeLabel(g, pending, null);
        else if (box != null && !pathing) sizeLabel(g, box, region.isBox() ? null : text("volume", number(region.size())));
        drawLoop(g);
        ViewPanel.labels(g, font, width, height);
        g.pose().popPose();
        // The bars run off the screen's edges; the kit's 4 px frame lies outside the buttons in them
        KitUi.panel(g, -1, -3, width + 2, TOP_H + 5);
        frame(g, 6, SIDE_Y, TOOLS_W, toolsHeight);
        if (optionsHeight > 0) frame(g, OPTIONS_X, SIDE_Y, OPTIONS_W, optionsHeight);
        frame(g, sideX(), SIDE_Y, SIDE_W, panelHeight);
        KitUi.panel(g, -1, height - BOTTOM_H - 2, width + 2, BOTTOM_H + 5);
        super.render(g, mouseX, mouseY, partialTick);

        // On the smallest screen the symmetry buttons leave no room for it
        if (viewButton.getX() >= 12 + font.width(title)) KitUi.drawText(g, font, title, 8, 7, Role.TEXT);
        int px = sideX() + 4, y = SIDE_Y + 4;
        if (ViewAids.panelOpen) {
            view.draw(g, font, px, SIDE_Y, SIDE_W - 8, panelRoom());
        } else if (EditorSession.tool != null) {
            KitUi.drawText(g, font, text("brush." + EditorSession.tool.key()), px, y, Role.TEXT);
            if (Brush.painting(EditorSession.PaintMode.SCATTER)) copyInfo(g, px, copyInfoY);
        } else if (pathing) {
            KitUi.drawText(g, font, text("path.title", PathTool.points.size()), px, y, Role.TEXT);
        } else if (pasting) {
            if (EditorSession.schematic == null) {
                KitUi.drawText(g, font, text("paste.title"), px, y, Role.TEXT);
            } else {
                KitUi.drawText(g, font, font.plainSubstrByWidth(SchematicLibraryFilter.leafName(EditorSession.schematic.name()),
                        SIDE_W - 8), px, y, Role.TEXT);
            }
            BlockBox to = MoveTool.destination();
            EditorClip carried = EditorSession.carried();
            if (to != null && carried != null) {
                KitUi.drawText(g, font, text("volume", number(carried.positions().size())), px, y + 14, Role.TEXT);
                KitUi.drawText(g, font, text("paste.at", to.min().getX(), to.min().getY(), to.min().getZ()), px, y + 26, Role.MUTED);
            }
        } else if (moving) {
            KitUi.drawText(g, font, text("move_title"), px, y, Role.TEXT);
            if (region == null) {
                KitUi.drawText(g, font, text("select_first"), px, y + 16, Role.MUTED);
            } else {
                KitUi.drawText(g, font, text("volume", number(region.size())), px, y + 14, Role.TEXT);
                KitUi.drawText(g, font, text("offset", MoveTool.dx, MoveTool.dy, MoveTool.dz), px, y + 26, Role.MUTED);
            }
        } else {
            KitUi.drawText(g, font, text(box == null ? "no_selection" : "selection"), px, y, Role.TEXT);
            KitUi.drawText(g, font, text("corner"), px, y + 13, Role.MUTED);
            KitUi.drawText(g, font, text("size"), px, y + 29, Role.MUTED);
            if (region != null) KitUi.drawText(g, font, text("volume", number(region.size())), px, y + 45, Role.TEXT);
        }
        bottomBar(g, box);
        ViewPanel.readout(g, font, mouseX, mouseY, mouseY < SIDE_Y + panelHeight + 2 ? sideX() - 4 : width - 4,
                height - BOTTOM_H - 2);
    }

    /** A kit panel round a rectangle of widgets: its 4 px frame lies 3 px outside, so the widgets keep 1 px clear. */
    private static void frame(GuiGraphics g, int x, int y, int w, int h) {
        KitUi.panel(g, x - 3, y - 3, w + 6, h + 6);
    }

    /** What the scatter brush would sprinkle, or that nothing is copied. */
    private void copyInfo(GuiGraphics g, int x, int y) {
        Scatter.Shape copy = EditorSession.copyShape();
        if (copy == null || copy.isEmpty()) {
            KitUi.drawText(g, font, text("scatter.nothing"), x, y, Role.ERROR);
            KitUi.drawText(g, font, text("scatter.how"), x, y + 11, Role.MUTED);
            return;
        }
        KitUi.drawText(g, font, text("scatter.copy", copy.size().getX(), copy.size().getY(), copy.size().getZ()), x, y, Role.TEXT);
        KitUi.drawText(g, font, text("volume", number(copy.blocks().size())), x, y + 11, Role.MUTED);
    }

    private void drawLoop(GuiGraphics g) {
        for (int i = 2; i < loop.size(); i += 2) {
            line(g, loop.getDouble(i - 2), loop.getDouble(i - 1), loop.getDouble(i), loop.getDouble(i + 1), 0xFFFFFFFF);
        }
        // Where letting go would close it
        if (loop.size() > 4) {
            line(g, loop.getDouble(loop.size() - 2), loop.getDouble(loop.size() - 1), loop.getDouble(0),
                    loop.getDouble(1), 0x80FFFFFF);
        }
    }

    private static void line(GuiGraphics g, double x0, double y0, double x1, double y1, int colour) {
        int steps = (int) Math.ceil(Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0)));
        for (int i = 0; i <= steps; i++) {
            double t = steps == 0 ? 0 : (double) i / steps;
            int x = (int) Math.round(x0 + (x1 - x0) * t), y = (int) Math.round(y0 + (y1 - y0) * t);
            g.fill(x, y, x + 1, y + 1, colour);
        }
    }

    private void bottomBar(GuiGraphics g, @Nullable BlockBox box) {
        int y = height - BOTTOM_H + 6;
        int room = width - 150, left = 8;
        if (EditorSession.running()) {
            g.fill(4, height - BOTTOM_H + 2, 4 + (int) ((width - 8) * EditorSession.progress()), height - BOTTOM_H + 4,
                    KitUi.color(Role.OK));
        }
        Component line = EditorSession.status();
        Brush.Preview preview = brush.preview();
        boolean pathing = picking(EditorSession.Pick.PATH);
        long plus = pathing ? PathTool.added : preview == null ? 0 : preview.added;
        long minus = pathing ? PathTool.removed : preview == null ? 0 : preview.removed;
        if (plus > 0 || minus > 0) {
            // What the click would do, ahead of the line on the left
            String added = "+" + number(plus), removed = " / -" + number(minus) + "   ";
            KitUi.drawText(g, font, added, 8, y, Role.OK);
            KitUi.drawText(g, font, removed, 8 + font.width(added), y, Role.ACCENT);
            int taken = font.width(added) + font.width(removed);
            left += taken;
            room -= taken;
        }
        Role colour = switch (EditorSession.statusTone()) {
            case GOOD -> Role.OK;
            case BAD -> Role.ERROR;
            default -> Role.TEXT;
        };
        if (line == null) {
            line = text(hint(box));
            colour = Role.MUTED;
        }
        KitUi.drawText(g, font, font.plainSubstrByWidth(line.getString(), room), left, y, colour);
    }

    private String hint(@Nullable BlockBox box) {
        if (ViewAids.measuring()) return "hint.ruler";
        if (Brush.painting(EditorSession.PaintMode.BIOME)) return "hint.paint_biome";
        if (Brush.painting(EditorSession.PaintMode.SCATTER)) return "hint.paint_scatter";
        if (EditorSession.tool != null) {
            return switch (EditorSession.brushMode()) {
                case SCULPT -> "hint.sculpt." + EditorSession.tool.key();
                case ROUGHEN -> "hint.roughen";
                case MELT -> "hint.melt";
                case GROUND -> "hint." + EditorSession.tool.key();
            };
        }
        return switch (EditorSession.pick) {
            case WAND -> "hint.wand";
            case LASSO -> EditorSession.lassoBrush ? "hint.paint_select" : "hint.lasso";
            case MOVE -> box == null ? "hint.move_empty" : "hint.move";
            case PASTE -> "hint.paste";
            case PATH -> PathTool.tooBig ? "path.too_big" : PathTool.points.size() < 2 ? "hint.path_start" : "hint.path";
            case BOX -> highlighted() != null ? "hint.face" : box == null ? "hint.world"
                    : EditorSession.region().isBox() ? "hint.box" : "hint.shape";
        };
    }

    /** Outlines where the selection brush is, and paints there while the button is held. */
    private void aimSelectBrush(double mouseX, double mouseY, boolean overWorld) {
        brushAt = null;
        if (!picking(EditorSession.Pick.LASSO) || !EditorSession.lassoBrush || !overWorld
                || mode != Mode.NONE && mode != Mode.PAINT) return;
        BlockHitResult block = blockUnder(mouseX, mouseY);
        if (block == null) return;
        BlockPos at = block.getBlockPos();
        int radius = EditorSession.selectRadius;
        brushAt = new BlockBox(at.offset(-radius, -radius, -radius), at.offset(radius, radius, radius));
        if (painting != null) painting.moveTo(minecraft.level, at, radius, EditorSession.surfaceOnly);
    }

    private void paintDown(double mouseX, double mouseY) {
        BlockHitResult block = blockUnder(mouseX, mouseY);
        if (block == null) return;
        painting = SelectBrush.start(EditorSession.region(), joining());
        if (painting == null) {
            EditorSession.say(text("too_big_to_join"), HudModel.Tone.BAD);
            return;
        }
        mode = Mode.PAINT;
        painting.moveTo(minecraft.level, block.getBlockPos(), EditorSession.selectRadius, EditorSession.surfaceOnly);
    }

    private void paintUp() {
        painting.finish();
        long size = EditorSession.region() == null ? 0 : EditorSession.region().size();
        EditorSession.say(text(painting.limited ? "picked_limit" : "picked.replace", number(size)),
                painting.limited ? HudModel.Tone.BAD : HudModel.Tone.GOOD);
        painting = null;
    }

    private record Aim(double mouseX, double mouseY, Vec3 from, float yaw, float pitch) {}

    private Aim aimNow(double mouseX, double mouseY) {
        EditorCamera camera = EditorSession.camera();
        return new Aim(mouseX, mouseY, camera.position(), camera.yaw(), camera.pitch());
    }

    private void aimBrush(double mouseX, double mouseY, boolean overWorld) {
        if (mode == Mode.STROKE) {
            // Only a moved pointer or view moves the brush: ground that changes under a still one must not
            Aim now = aimNow(mouseX, mouseY);
            if (overWorld && !now.equals(aim)) {
                aim = now;
                BlockPos column = strokeColumn(mouseX, mouseY);
                if (column != null) {
                    aimed = column;
                    brush.moveTo(column);
                }
            }
            brush.hover(aimed);
            return;
        }
        BlockHitResult under = overWorld && mode == Mode.NONE ? brushTarget(mouseX, mouseY) : null;
        brush.hover(under == null ? null : under.getBlockPos());
    }

    private @Nullable BlockPos strokeColumn(double mouseX, double mouseY) {
        Brush.Plane plane3d = brush.plane3d();
        if (plane3d != null) {
            Vec3 from = EditorSession.camera().position(), dir = ray(mouseX, mouseY);
            double denom = dir.dot(plane3d.normal());
            if (Math.abs(denom) > 0.15) {
                double along = plane3d.point().subtract(from).dot(plane3d.normal()) / denom;
                if (along > 0 && along < minecraft.options.getEffectiveRenderDistance() * 16 + 128) {
                    Vec3 hit = from.add(dir.scale(along));
                    return BlockPos.containing(hit.subtract(plane3d.normal().scale(0.5)));
                }
            }
        }
        if (brush.followsGround()) {
            BlockHitResult ground = brushTarget(mouseX, mouseY);
            return ground == null ? null : ground.getBlockPos();
        }
        Integer plane = brush.plane();
        if (plane != null) {
            Vec3 from = EditorSession.camera().position(), dir = ray(mouseX, mouseY);
            double along = (plane + 1 - from.y) / dir.y;
            if (along > 0 && along < minecraft.options.getEffectiveRenderDistance() * 16 + 128) {
                return BlockPos.containing(from.add(dir.scale(along)));
            }
        }
        BlockHitResult block = blockUnder(mouseX, mouseY);
        return block == null ? null : block.getBlockPos();
    }

    /**
     * What a brush works on under the pointer. Scatter looks for the ground itself, through trees and leaves: the
     * copies it has just put down must not draw the brush up to them.
     */
    private @Nullable BlockHitResult brushTarget(double mouseX, double mouseY) {
        BlockHitResult block = blockUnder(mouseX, mouseY);
        if (!Brush.painting(EditorSession.PaintMode.SCATTER)) return block;
        Vec3 from = EditorSession.camera().position(), dir = ray(mouseX, mouseY);
        double range = minecraft.options.getEffectiveRenderDistance() * 16 + 128;
        long column = Long.MIN_VALUE;
        int ground = Stroke.NONE;
        for (double along = 0; along < range; along += 0.25) {
            Vec3 at = from.add(dir.scale(along));
            int x = (int) Math.floor(at.x), z = (int) Math.floor(at.z);
            if (Stroke.column(x, z) != column) {
                column = Stroke.column(x, z);
                ground = Brush.ground(x, z, false);
            }
            if (ground != Stroke.NONE && at.y < ground + 1) {
                // Under the ground at the very start: a cave, where the block pointed at is the better guess
                if (along == 0) return block;
                return new BlockHitResult(at, Direction.UP, new BlockPos(x, ground, z), false);
            }
        }
        return block;
    }

    /** A box's size written over it, or what is to be said instead. */
    private void sizeLabel(GuiGraphics g, BlockBox box, @Nullable Component instead) {
        Vec3 top = new Vec3(box.min().getX() + box.sizeX() / 2.0, box.max().getY() + 1, box.min().getZ() + box.sizeZ() / 2.0);
        double[] at = EditorSession.project(top);
        if (at == null || Math.abs(at[0]) > 1 || Math.abs(at[1]) > 1) return;
        int x = (int) ((at[0] + 1) / 2 * width), y = (int) ((1 - at[1]) / 2 * height) - 12;
        String label = instead != null ? instead.getString() : box.sizeX() + " × " + box.sizeY() + " × " + box.sizeZ();
        int w = font.width(label);
        EditorOverlay.box(g, x - w / 2 - 5, y - 4, w + 10, 15);
        EditorOverlay.text(g, font, label, x - w / 2, y, Tone.TEXT);
    }

    private static String number(long n) {
        return String.format(Locale.ROOT, "%,d", n);
    }

    private void updateWidgets() {
        stop.visible = EditorSession.running();
        boolean measuring = ViewAids.measuring();
        for (ToolButton tool : toolButtons) tool.button().setSelected(tool.current() && !measuring);
        viewButton.setSelected(ViewAids.panelOpen);
        symmetry.setMessage(text("symmetry." + EditorSession.symmetry.mode().name().toLowerCase(Locale.ROOT)));
        symmetryCentre.visible = EditorSession.symmetry.on();
        viewButton.setX((EditorSession.symmetry.on() ? symmetryCentre : symmetry).getX() - 2 - viewButton.getWidth());
        updateOptions();
        if (ViewAids.panelOpen) {
            view.update();
            return;
        }
        if (EditorSession.tool != null) {
            updateBrushWidgets();
            return;
        }
        if (EditorSession.pick == EditorSession.Pick.PATH) {
            updatePathWidgets();
            return;
        }
        if (carries()) {
            updateMoveWidgets();
            return;
        }
        Region region = EditorSession.region();
        BlockBox box = EditorSession.selection();
        syncing = true;
        for (int i = 0; i < fields.size(); i++) {
            EditBox field = fields.get(i);
            // Any shape can be moved by its corner; only a box can be given a size
            boolean editable = box != null && (i < 3 || region.isBox());
            field.active = editable;
            field.setEditable(editable);
            if (field.isFocused() && editable) continue;
            String value = box == null ? "" : String.valueOf(switch (i) {
                case 0 -> box.min().getX();
                case 1 -> box.min().getY();
                case 2 -> box.min().getZ();
                case 3 -> box.sizeX();
                case 4 -> box.sizeY();
                default -> box.sizeZ();
            });
            if (!field.getValue().equals(value)) field.setValue(value);
        }
        syncing = false;

        boolean tooBig = region != null && region.size() > ServerConfig.INSTANCE.editorMaxBlocks;
        boolean ready = box != null && !tooBig && !EditorSession.running();
        fit.active = box != null;
        fill.active = ready;
        delete.active = ready;
        replace.active = ready && EditorSession.replaceFrom != null;
        label(fill, "fill", box, tooBig, counts.fill());
        label(delete, "delete", box, tooBig, counts.delete());
        label(replace, "replace", box, tooBig || EditorSession.replaceFrom == null, counts.replace());
        if (copySelection != null) {
            copySelection.active = box != null;
            cutSelection.active = ready;
            pasteCopy.active = EditorSession.clip != null;
        }
        saveSelection.active = box != null;
        fillMode.setMessage(text(EditorSession.airOnly ? "air_only" : "everything"));
        keepShape.setMessage(text(EditorSession.keepShape ? "keep_shape.on" : "keep_shape.off"));
        mixToggle.setMessage(text(EditorSession.useMix ? "mix.on" : "mix"));
        lit(fillMode, EditorSession.airOnly);
        lit(keepShape, EditorSession.keepShape);
        lit(mixToggle, EditorSession.useMix);
    }

    /** A button for something on or off shows it with the kit's accent bar. */
    private static void lit(@Nullable KitButton button, boolean on) {
        if (button != null) button.setSelected(on);
    }

    private void updateOptions() {
        if (maskHeader != null) {
            maskHeader.setMessage(text(EditorSession.maskOpen ? "mask.open" : "mask.closed",
                    text(EditorSession.mask().isEmpty() ? "mask.off" : "mask.on")));
        }
        if (maskExcept != null) maskExcept.setMessage(text(EditorSession.maskExcept ? "mask.except" : "mask.only"));
        lit(maskSurface, EditorSession.maskSurface);
        if (maskSurface != null) maskSurface.setMessage(toggle("mask.surface", EditorSession.maskSurface));
        if (adjustHeader != null) adjustHeader.setMessage(text(EditorSession.adjustOpen ? "adjust.open" : "adjust.closed"));
        if (lassoDraw != null) lassoDraw.setMessage(text(EditorSession.lassoBrush ? "lasso_draw.brush" : "lasso_draw.loop"));
        if (regenHeader != null) regenHeader.setMessage(text(EditorSession.regenOpen ? "regen.open" : "regen.closed"));
        if (regenArea != null) {
            regenArea.setMessage(text(EditorSession.regenChunks ? "regen.area.chunks" : "regen.area.selection"));
            regenSeed.setMessage(text(EditorSession.regenNewSeed ? "regen.seed.new" : "regen.seed.world"));
            regenFill.setMessage(text(EditorSession.regenGaps ? "regen.fill.gaps" : "regen.fill.all"));
            regenerate.active = EditorSession.selection() != null && !EditorSession.running();
        }
        if (noiseButton != null) noiseButton.setMessage(text("noise." + EditorSession.noise.name().toLowerCase(Locale.ROOT)));
        if (combineButton != null) {
            combineButton.setMessage(text("combine." + EditorSession.combine.name().toLowerCase(Locale.ROOT)));
        }
        if (matchButton != null) matchButton.setMessage(text("match." + EditorSession.match.name().toLowerCase(Locale.ROOT)));
        if (reachButton != null) reachButton.setMessage(text("reach." + EditorSession.reach.name().toLowerCase(Locale.ROOT)));
        lit(surfaceButton, EditorSession.surfaceOnly);
        if (surfaceButton != null) surfaceButton.setMessage(toggle("surface", EditorSession.surfaceOnly));
    }

    private void updateMoveWidgets() {
        boolean pasting = picking(EditorSession.Pick.PASTE);
        for (Button b : new Button[]{turnLeft, turnRight, flip, flipUp}) b.active = MoveTool.carrying();
        if (copiesSlider != null) copiesSlider.sync();
        if (copy != null) {
            // Several in a row always leave the original
            copy.setMessage(toggle("copy", EditorSession.moveCopy || MoveTool.copies > 1));
            copy.setSelected(EditorSession.moveCopy || MoveTool.copies > 1);
            copy.active = MoveTool.copies == 1;
        }
        moveAir.setMessage(pasting ? toggle("paste.air", EditorSession.pasteAir) : toggle("move_air", EditorSession.moveAir));
        moveEntities.setMessage(toggle("entities", EditorSession.entities));
        lit(moveAir, pasting ? EditorSession.pasteAir : EditorSession.moveAir);
        lit(moveEntities, EditorSession.entities);
        apply.active = MoveTool.pending() && !EditorSession.running();
        resetMove.active = pasting || MoveTool.pending();
    }

    private void updatePathWidgets() {
        pathMode.setMessage(text("path.mode." + EditorSession.pathMode.name().toLowerCase(Locale.ROOT)));
        lit(pathSteps, EditorSession.pathSteps);
        lit(pathLevel, EditorSession.pathLevel);
        lit(pathReplace, EditorSession.pathReplace);
        lit(pathPlants, EditorSession.clearPlants);
        lit(pathNatural, EditorSession.naturalOnly);
        if (pathSteps != null) pathSteps.setMessage(toggle("steps", EditorSession.pathSteps));
        if (pathLevel != null) pathLevel.setMessage(text(EditorSession.pathLevel ? "path.level.on" : "path.level.off"));
        if (pathReplace != null) pathReplace.setMessage(toggle("path.replace", EditorSession.pathReplace));
        if (pathPlants != null) pathPlants.setMessage(text(EditorSession.clearPlants ? "path.trees.short.on" : "path.trees.short.off"));
        if (pathNatural != null) pathNatural.setMessage(text(EditorSession.naturalOnly ? "path.natural.on" : "path.natural.short.off"));
        buildPath.active = PathTool.points.size() > 1 && !EditorSession.running() && !PathTool.tooBig;
        clearPath.active = !PathTool.points.isEmpty();
    }

    private void updateBrushWidgets() {
        lit(slopeToggle, EditorSession.slope);
        lit(slopeSteps, EditorSession.slopeSteps);
        lit(sculptToggle, EditorSession.sculpt3d);
        lit(columnToggle, EditorSession.biomeColumn);
        lit(turnsToggle, EditorSession.randomTurns);
        lit(mirrorToggle, EditorSession.randomMirror);
        lit(naturalOnly, EditorSession.naturalOnly);
        lit(clearPlants, EditorSession.clearPlants);
        lit(inSelection, EditorSession.inSelection);
        if (slopeToggle != null) slopeToggle.setMessage(text(EditorSession.slope ? "slope.on" : "slope.off"));
        if (slopeSteps != null) slopeSteps.setMessage(toggle("steps", EditorSession.slopeSteps));
        if (sculptToggle != null) sculptToggle.setMessage(text(EditorSession.sculpt3d ? "sculpt.on" : "sculpt.off"));
        if (smoothModeButton != null) {
            smoothModeButton.setMessage(text("smooth_mode." + EditorSession.smoothMode.name().toLowerCase(Locale.ROOT)));
        }
        if (heightLock != null && EditorSession.slope) {
            BlockPos from = EditorSession.slopeFrom;
            heightLock.setMessage(from == null ? text("slope.pick")
                    : text("slope.from", from.getX(), from.getY(), from.getZ()));
            heightLock.active = from != null;
        } else if (heightLock != null) {
            heightLock.setMessage(EditorSession.lockedHeight == null ? text("height.stroke")
                    : text("height.locked", EditorSession.lockedHeight));
            heightLock.active = EditorSession.lockedHeight != null;
        }
        if (paintModeButton != null) {
            paintModeButton.setMessage(text("paint_mode." + EditorSession.paintMode.name().toLowerCase(Locale.ROOT)));
        }
        if (biomeButton != null) {
            ResourceLocation biome = EditorSession.brushBiome;
            Component label = biome == null ? text("biome_brush.choose")
                    : Component.translatable(Util.makeDescriptionId("biome", biome));
            biomeButton.setMessage(Component.literal(font.plainSubstrByWidth(label.getString(), biomeButton.getWidth() - 8)));
        }
        if (columnToggle != null) columnToggle.setMessage(toggle("biome_column", EditorSession.biomeColumn));
        if (turnsToggle != null) turnsToggle.setMessage(toggle("random_turns", EditorSession.randomTurns));
        if (mirrorToggle != null) mirrorToggle.setMessage(toggle("random_mirror", EditorSession.randomMirror));
        if (stepSlot != null) stepSlot.refreshTooltip();
        boolean compactFlatten = EditorSession.tool == BrushTool.FLATTEN;
        if (naturalOnly != null) {
            naturalOnly.setMessage(compactFlatten
                    ? text(EditorSession.naturalOnly ? "natural_only.short.on" : "natural_only.short.off")
                    : toggle("natural_only", EditorSession.naturalOnly));
        }
        if (clearPlants != null) {
            clearPlants.setMessage(compactFlatten
                    ? text(EditorSession.clearPlants ? "path.trees.on" : "path.trees.off")
                    : toggle("clear_plants", EditorSession.clearPlants));
        }
        if (inSelection != null) {
            inSelection.setMessage(toggle("in_selection", EditorSession.inSelection));
            inSelection.active = EditorSession.selection() != null || EditorSession.inSelection;
        }
    }

    /** Reports clearly when a chosen step material lacks slabs, stairs, or both (and confirms when both match). */
    private static void warnStepMaterial(Block block) {
        StepMaterial mat = StepMaterial.of(block);
        if (!mat.hasAny()) {
            EditorSession.say(text("steps.none", block.getName()), HudModel.Tone.BAD);
        } else if (!mat.hasStairs()) {
            EditorSession.say(text("steps.slab_only", block.getName()), HudModel.Tone.PLAIN);
        } else if (!mat.hasSlab()) {
            EditorSession.say(text("steps.stairs_only", block.getName()), HudModel.Tone.PLAIN);
        } else {
            EditorSession.say(text("steps.ready", block.getName()), HudModel.Tone.GOOD);
        }
    }

    /** Reports clearly when the Path road mix has no slabs or stairs. */
    private static void warnPathSteps() {
        Block first = null;
        StepMaterial slabMat = null, stairsMat = null;
        int count = 0;
        for (BlockState state : EditorSession.paint) {
            if (state == null) continue;
            Block block = state.getBlock();
            if (first == null) first = block;
            count++;
            StepMaterial mat = StepMaterial.of(block);
            if (slabMat == null && mat.hasSlab()) slabMat = mat;
            if (stairsMat == null && mat.hasStairs()) stairsMat = mat;
        }
        if (count == 0) {
            EditorSession.say(text("steps.pick_road"), HudModel.Tone.BAD);
        } else if (slabMat == null && stairsMat == null) {
            EditorSession.say(count == 1 ? text("steps.none", first.getName()) : text("steps.none_mix"),
                    HudModel.Tone.BAD);
        } else if (stairsMat == null) {
            EditorSession.say(text("steps.slab_only", slabMat.full().getName()), HudModel.Tone.PLAIN);
        } else if (slabMat == null) {
            EditorSession.say(text("steps.stairs_only", stairsMat.full().getName()), HudModel.Tone.PLAIN);
        } else {
            EditorSession.say(text("steps.ready_road"), HudModel.Tone.GOOD);
        }
    }

    private static Component toggle(String key, boolean on) {
        return text(key, Component.translatable(on ? "options.on" : "options.off"));
    }

    /** A button's verb, with the number of blocks it would change once that is counted. */
    private void label(Button button, String key, @Nullable BlockBox box, boolean unknown, long count) {
        button.setMessage(box == null || unknown || !counts.done() ? text(key) : text(key + "_count", number(count)));
    }

    // -------------------------------------------------------------------------
    // Camera and picking
    // -------------------------------------------------------------------------

    private boolean isDown(KeyMapping mapping) {
        InputConstants.Key key = ((KeyMappingAccessor) mapping).shapewright$getKey();
        return key.getType() == InputConstants.Type.KEYSYM && key.getValue() != InputConstants.UNKNOWN.getValue()
                && InputConstants.isKeyDown(minecraft.getWindow().getWindow(), key.getValue());
    }

    private void fly() {
        long now = System.nanoTime();
        double seconds = lastFrame == 0 ? 0 : Math.min(0.1, (now - lastFrame) / 1e9);
        lastFrame = now;
        // A loop is drawn over a still view
        if (getFocused() instanceof EditBox || mode == Mode.LASSO) return;
        var keys = minecraft.options;
        int ahead = (isDown(keys.keyUp) ? 1 : 0) - (isDown(keys.keyDown) ? 1 : 0);
        int side = (isDown(keys.keyRight) ? 1 : 0) - (isDown(keys.keyLeft) ? 1 : 0);
        // Shift also moves a dragged box and its faces, and with Ctrl takes away from the selection: it only
        // means "down" when doing neither
        boolean taking = hasControlDown() && ahead == 0 && side == 0 && mode != Mode.FACE
                && (picking(EditorSession.Pick.WAND) || picking(EditorSession.Pick.LASSO));
        int rise = (isDown(keys.keyJump) ? 1 : 0)
                - (isDown(keys.keyShift) && highlighted() == null && mode != Mode.PAN && !taking ? 1 : 0);
        if (ahead == 0 && side == 0 && rise == 0) return;
        EditorCamera camera = EditorSession.camera();
        double step = FLY_SPEED * EditorSession.speed * (isDown(keys.keySprint) ? 3 : 1) * seconds;
        Vec3 level = EditorMath.forward(camera.yaw(), 0);
        camera.move(level.scale(ahead).add(EditorMath.right(camera.yaw()).scale(side)).add(0, rise, 0).scale(step));
    }

    private Vec3 ray(double mouseX, double mouseY) {
        EditorCamera camera = EditorSession.camera();
        return EditorMath.ray(camera.yaw(), camera.pitch(), EditorSession.tanHalfY(), EditorSession.aspect(),
                mouseX / width * 2 - 1, 1 - mouseY / height * 2);
    }

    /** The block the cursor is on, or null over the sky. */
    private @Nullable BlockHitResult blockUnder(double mouseX, double mouseY) {
        Vec3 from = EditorSession.camera().position();
        Vec3 to = from.add(ray(mouseX, mouseY).scale(minecraft.options.getEffectiveRenderDistance() * 16 + 128));
        // From under water the water itself is in the way
        ClipContext.Fluid fluid = minecraft.level.getFluidState(BlockPos.containing(from)).isEmpty()
                ? ClipContext.Fluid.ANY : ClipContext.Fluid.NONE;
        BlockHitResult hit = minecraft.level.clip(new ClipContext(from, to, ClipContext.Block.OUTLINE, fluid, minecraft.player));
        return hit.getType() == HitResult.Type.BLOCK ? hit : null;
    }

    /** What the ruler and the readout point at: a marked block counts, seen by the game or not. */
    private @Nullable BlockPos target(double mouseX, double mouseY) {
        BlockHitResult block = blockUnder(mouseX, mouseY);
        if (ViewAids.showHidden) {
            Vec3 from = EditorSession.camera().position();
            BlockPos marked = HiddenBlocks.pick(from, ray(mouseX, mouseY),
                    block == null ? Double.MAX_VALUE : block.getLocation().distanceTo(from));
            if (marked != null) return marked;
        }
        return block == null ? null : block.getBlockPos();
    }

    private @Nullable EditorMath.Hit faceUnder(double mouseX, double mouseY) {
        BlockBox box = EditorSession.selection();
        if (box == null) return null;
        Vec3 from = EditorSession.camera().position();
        EditorMath.Hit face = EditorMath.hitBox(from, ray(mouseX, mouseY), box);
        if (face != null && EditorMath.inside(from, box)) {
            // From inside, the ground in front of a far face wins: otherwise no new box could be started
            BlockHitResult block = blockUnder(mouseX, mouseY);
            if (block != null && block.getLocation().distanceTo(from) < face.distance() - 0.01) return null;
        }
        return face;
    }

    private void goThere() {
        EditorCamera camera = EditorSession.camera();
        Vec3 at = camera.position();
        Services.NETWORK.sendPayloadToServer(new EditorGotoC2SPacket(at.x, at.y - minecraft.player.getEyeHeight(), at.z,
                camera.yaw(), camera.pitch()));
    }

    /** The block in the middle of the view, or where the camera is when that is the sky. */
    private BlockPos inView() {
        BlockHitResult block = blockUnder(width / 2.0, height / 2.0);
        return block != null ? block.getBlockPos() : BlockPos.containing(EditorSession.camera().position());
    }

    /** Shrinks the selection to the blocks in it. */
    private void fit() {
        Region region = EditorSession.region();
        if (region == null || region.size() > 8_000_000) return;
        BlockBox box = region.box();
        if (!region.isBox()) {
            // Any shape: just let go of its air
            Voxels kept = new Voxels();
            BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
            region.forEach((x, y, z) -> {
                if (!minecraft.level.getBlockState(at.set(x, y, z)).isAir()) kept.add(x, y, z);
            });
            if (kept.isEmpty()) EditorSession.say(text("empty"), HudModel.Tone.BAD);
            else EditorSession.selectRegion(Region.of(kept));
            return;
        }
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockPos pos : BlockPos.betweenClosed(box.min(), box.max())) {
            if (minecraft.level.getBlockState(pos).isAir()) continue;
            minX = Math.min(minX, pos.getX()); maxX = Math.max(maxX, pos.getX());
            minY = Math.min(minY, pos.getY()); maxY = Math.max(maxY, pos.getY());
            minZ = Math.min(minZ, pos.getZ()); maxZ = Math.max(maxZ, pos.getZ());
        }
        if (minX == Integer.MAX_VALUE) EditorSession.say(text("empty"), HudModel.Tone.BAD);
        else EditorSession.select(new BlockBox(new BlockPos(minX, minY, minZ), new BlockPos(maxX, maxY, maxZ)));
    }

    // -------------------------------------------------------------------------
    // Mouse
    // -------------------------------------------------------------------------

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) return true;
        setFocused(null);
        if (overPanel(mouseX, mouseY) || mode != Mode.NONE) return true;
        modeButton = button;
        Vec3 from = EditorSession.camera().position();
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && ViewAids.measuring()) {
            // Nothing is selected or painted while measuring
            BlockPos at = target(mouseX, mouseY);
            if (at != null) ViewAids.add(at);
        } else if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            if (hasAltDown()) eyedrop(mouseX, mouseY);
            else if (EditorSession.tool != null) strokeDown(mouseX, mouseY);
            else switch (EditorSession.pick) {
                case BOX -> leftDown(mouseX, mouseY);
                case WAND -> wand(mouseX, mouseY);
                case LASSO -> {
                    if (EditorSession.lassoBrush) {
                        paintDown(mouseX, mouseY);
                        break;
                    }
                    loop.clear();
                    loop.add(mouseX);
                    loop.add(mouseY);
                    mode = Mode.LASSO;
                }
                case PATH -> pathDown(mouseX, mouseY);
                case MOVE, PASTE -> {
                    MoveTool.Handle under = MoveTool.handleAt(mouseX, mouseY, width, height);
                    if (under != null) {
                        MoveTool.grab(under, from, ray(mouseX, mouseY));
                        mode = Mode.HANDLE;
                    } else if (EditorSession.pick == EditorSession.Pick.PASTE) {
                        // A click puts the copy there; the button or Enter pastes it
                        BlockHitResult block = blockUnder(mouseX, mouseY);
                        if (block != null) standOn(block);
                    }
                }
            }
        } else if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            mode = Mode.LOOK;
            grab(true);
        } else if (button == GLFW.GLFW_MOUSE_BUTTON_MIDDLE) {
            BlockHitResult block = blockUnder(mouseX, mouseY);
            pivot = block != null ? block.getLocation() : from.add(ray(mouseX, mouseY).scale(24));
            panDistance = pivot.distanceTo(from);
            mode = hasShiftDown() ? Mode.PAN : Mode.ORBIT;
            grab(true);
        }
        return true;
    }

    /** Takes hold of a point, or puts down a new one. */
    private void pathDown(double mouseX, double mouseY) {
        PathTool.follow(minecraft.level);
        int at = PathTool.pointAt(mouseX, mouseY, width, height);
        if (at >= 0) {
            PathTool.selected = at;
        } else {
            BlockHitResult block = blockUnder(mouseX, mouseY);
            if (block == null) return;
            PathTool.add(block.getBlockPos(), block.getDirection());
        }
        // A click that does not move must leave the point where it is
        pressX = mouseX;
        pressY = mouseY;
        mode = Mode.POINT;
    }

    /** Whether the selection's faces can be dragged: a box, and picks replace it. */
    private boolean resizable() {
        Region region = EditorSession.region();
        return !ViewAids.measuring() && picking(EditorSession.Pick.BOX) && region != null && region.isBox()
                && EditorSession.combine == Region.Combine.REPLACE;
    }

    private void leftDown(double mouseX, double mouseY) {
        BlockBox box = EditorSession.selection();
        EditorMath.Hit face = resizable() ? faceUnder(mouseX, mouseY) : null;
        // Ctrl starts a new box even over the old one
        if (face != null && !hasControlDown()) {
            Vec3 anchor = EditorSession.camera().position().add(ray(mouseX, mouseY).scale(face.distance()));
            faceDrag = new EditorMath.FaceDrag(box, face.face(), anchor, hasShiftDown());
            mode = Mode.FACE;
            return;
        }
        BlockHitResult block = blockUnder(mouseX, mouseY);
        if (block == null) return;
        boxStart = block.getBlockPos();
        dragBox(boxStart);
        mode = Mode.BOX;
    }

    private void dragBox(BlockPos to) {
        BlockBox box = new BlockBox(boxStart, to);
        if (EditorSession.combine == Region.Combine.REPLACE) EditorSession.select(box);
        else pending = box;
    }

    /** How a wand click or a loop joins the selection: Ctrl adds and Ctrl+Shift takes away, whatever is set. */
    private static Region.Combine joining() {
        if (!hasControlDown()) return EditorSession.combine;
        return hasShiftDown() ? Region.Combine.SUBTRACT : Region.Combine.ADD;
    }

    private void wand(double mouseX, double mouseY) {
        BlockHitResult block = blockUnder(mouseX, mouseY);
        if (block == null) return;
        Wand.Result result = Picker.wand(minecraft.level, block.getBlockPos(), EditorSession.match, EditorSession.reach,
                EditorSession.surfaceOnly, Math.min(Picker.MOST, ServerConfig.INSTANCE.editorMaxBlocks));
        picked(result.voxels(), joining(), result.limited());
    }

    private void finishLoop(double mouseX, double mouseY) {
        loop.add(mouseX);
        loop.add(mouseY);
        double left = width, top = height, right = 0, bottom = 0;
        for (int i = 0; i < loop.size(); i += 2) {
            left = Math.min(left, loop.getDouble(i));
            right = Math.max(right, loop.getDouble(i));
            top = Math.min(top, loop.getDouble(i + 1));
            bottom = Math.max(bottom, loop.getDouble(i + 1));
        }
        // A click is not a loop
        if (right - left < 4 && bottom - top < 4) return;
        Voxels found = Picker.lasso(minecraft.level, loop, EditorSession.camera().position(), this::ray,
                this::blockUnder, EditorSession.lassoDepth);
        if (found == null) found = new Voxels();
        picked(found, joining(), found.size() >= Picker.MOST);
    }

    private void picked(Voxels found, Region.Combine how, boolean limited) {
        EditorSession.join(Region.of(found), how);
        if (limited) EditorSession.say(text("picked_limit", number(found.size())), HudModel.Tone.BAD);
        else if (found.isEmpty()) EditorSession.say(text("empty"), HudModel.Tone.BAD);
        else EditorSession.say(text("picked." + how.name().toLowerCase(Locale.ROOT), number(found.size())), HudModel.Tone.GOOD);
    }

    private void strokeDown(double mouseX, double mouseY) {
        BlockHitResult block = brushTarget(mouseX, mouseY);
        if (block == null) return;
        brush.start(block);
        if (!brush.stroking()) return;
        aimed = block.getBlockPos();
        aim = aimNow(mouseX, mouseY);
        mode = Mode.STROKE;
    }

    /** Alt+click: a block for the slot in use; with Flatten, the height to level to. */
    private void eyedrop(double mouseX, double mouseY) {
        BlockHitResult block = blockUnder(mouseX, mouseY);
        if (block == null) return;
        BlockState state = minecraft.level.getBlockState(block.getBlockPos());
        if (picking(EditorSession.Pick.PATH)) {
            EditorSession.paint[paintSlot] = state;
            if (EditorSession.pathMode == PathSettings.Mode.ROAD && EditorSession.pathSteps) warnStepMaterial(state.getBlock());
        } else if (EditorSession.tool == null) pick(slot, state);
        else if (Brush.sloping()) {
            Brush.slopeFrom(block.getBlockPos());
        } else if (EditorSession.tool == BrushTool.FLATTEN) {
            EditorSession.lockedHeight = null;
            EditorSession.lockedHeight = Brush.targetHeight(block.getBlockPos());
        } else if (Brush.painting(EditorSession.PaintMode.BIOME)) {
            minecraft.level.getBiome(block.getBlockPos()).unwrapKey().ifPresent(key -> {
                EditorSession.brushBiome = key.location();
                EditorSession.say(text("biome_brush.picked",
                        Component.translatable(Util.makeDescriptionId("biome", key.location()))), HudModel.Tone.GOOD);
            });
        } else if (Brush.painting(EditorSession.PaintMode.BLOCKS)) {
            EditorSession.paint[paintSlot] = state;
        }
    }

    private void pick(int into, BlockState state) {
        EditorSession.patterns[into] = null;
        switch (into) {
            case 0 -> EditorSession.fillWith = state;
            case 1 -> EditorSession.replaceFrom = state.getBlock();
            default -> EditorSession.replaceTo = state;
        }
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dx, double dy) {
        if (mode == Mode.NONE) return super.mouseDragged(mouseX, mouseY, button, dx, dy);
        if (button != modeButton) return true;
        EditorCamera camera = EditorSession.camera();
        switch (mode) {
            case LOOK -> camera.look(dx, dy);
            case ORBIT -> camera.orbit(pivot, dx, dy);
            case PAN -> camera.pan(dx, dy, panDistance, 2 * EditorSession.tanHalfY() / height);
            case FACE -> {
                BlockBox moved = faceDrag.drag(camera.position(), ray(mouseX, mouseY));
                if (moved != null) EditorSession.select(moved);
            }
            case BOX -> {
                BlockHitResult block = blockUnder(mouseX, mouseY);
                if (block != null) dragBox(block.getBlockPos());
            }
            case LASSO -> {
                int last = loop.size() - 2;
                if (Math.hypot(mouseX - loop.getDouble(last), mouseY - loop.getDouble(last + 1)) >= 3 && loop.size() < 2000) {
                    loop.add(mouseX);
                    loop.add(mouseY);
                }
            }
            case HANDLE -> MoveTool.drag(camera.position(), ray(mouseX, mouseY));
            case POINT -> {
                if (Math.hypot(mouseX - pressX, mouseY - pressY) < 4) break;
                BlockHitResult block = blockUnder(mouseX, mouseY);
                if (block != null) PathTool.moveSelected(block.getBlockPos(), block.getDirection());
            }
            default -> {}
        }
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (mode != Mode.NONE && button == modeButton) {
            if (mode == Mode.LASSO) finishLoop(mouseX, mouseY);
            else if (mode == Mode.PAINT) paintUp();
            else if (mode == Mode.BOX && pending != null) EditorSession.join(Region.of(pending), EditorSession.combine);
            letGo();
        }
        boolean handled = super.mouseReleased(mouseX, mouseY, button);
        // Only a text field keeps the keyboard; a clicked button would stay highlighted
        if (!(getFocused() instanceof EditBox)) setFocused(null);
        return handled;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (overPanel(mouseX, mouseY)) return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
        double amount = scrollY != 0 ? scrollY : scrollX;
        if (amount == 0) return true;
        // Ctrl + wheel changes the tool in hand or what it works on, which has to wait
        if (hasControlDown() && ViewAids.measuring()) return true;
        int towards = amount > 0 ? 1 : -1;
        if (hasControlDown() && EditorSession.tool != null) {
            EditorSession.radius = Math.clamp(EditorSession.radius + towards * (hasShiftDown() ? 5 : 1), 1,
                    BrushSettings.MAX_RADIUS);
            rebuildWidgets(); // the radius slider shows it
            return true;
        }
        if (hasControlDown() && picking(EditorSession.Pick.PATH)) {
            PathTool.nudge(0, towards * (hasShiftDown() ? 5 : 1), 0);
            return true;
        }
        if (hasControlDown() && picking(EditorSession.Pick.LASSO)) {
            if (EditorSession.lassoBrush) {
                EditorSession.selectRadius = Math.clamp(EditorSession.selectRadius + towards * (hasShiftDown() ? 5 : 1), 1, 16);
            } else EditorSession.lassoDepth = Math.clamp(EditorSession.lassoDepth + towards * (hasShiftDown() ? 5 : 1), 1, 64);
            rebuildWidgets();
            return true;
        }
        BlockBox box = EditorSession.selection();
        EditorMath.Hit face = resizable() ? faceUnder(mouseX, mouseY) : null;
        if (hasControlDown()) {
            if (box != null && face != null) {
                EditorSession.select(box.withFace(face.face(), towards * (hasShiftDown() ? 5 : 1)));
            }
            return true;
        }
        BlockHitResult block = blockUnder(mouseX, mouseY);
        double distance = block != null ? block.getLocation().distanceTo(EditorSession.camera().position()) : 24;
        EditorSession.camera().move(ray(mouseX, mouseY).scale(towards * Math.max(1, distance * 0.15)));
        return true;
    }

    private void grab(boolean on) {
        GLFW.glfwSetInputMode(minecraft.getWindow().getWindow(), GLFW.GLFW_CURSOR,
                on ? GLFW.GLFW_CURSOR_DISABLED : GLFW.GLFW_CURSOR_NORMAL);
    }

    /** Ends whatever the mouse was doing. */
    void letGo() {
        if (mode == Mode.LOOK || mode == Mode.ORBIT || mode == Mode.PAN) grab(false);
        brush.finish();
        MoveTool.release();
        if (painting != null) {
            painting.finish();
            painting = null;
        }
        mode = Mode.NONE;
        faceDrag = null;
        boxStart = null;
        pending = null;
        loop.clear();
    }

    // -------------------------------------------------------------------------
    // Keys
    // -------------------------------------------------------------------------

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            escape();
            return true;
        }
        if (getFocused() instanceof EditBox) {
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                if (getFocused() == saveName) saveNow();
                setFocused(null);
                return true;
            }
            return super.keyPressed(key, scanCode, modifiers);
        }
        BlockBox box = EditorSession.selection();
        // Before the tools: Delete must take back a point, not the blocks
        if (ViewAids.measuring() && (key == GLFW.GLFW_KEY_DELETE || key == GLFW.GLFW_KEY_BACKSPACE)) {
            ViewAids.removeLast();
            return true;
        }
        if (picking(EditorSession.Pick.PATH) && pathKey(key, scanCode)) return true;
        if (KeyBindings.openWorldEditor.matches(key, scanCode)) {
            EditorSession.close();
        } else if (undoKey(key, scanCode)) {
            return true;
        } else if (hasControlDown() && key == GLFW.GLFW_KEY_C) {
            if (mode == Mode.NONE) EditorSession.copy();
        } else if (hasControlDown() && key == GLFW.GLFW_KEY_X) {
            if (mode == Mode.NONE) EditorSession.cut();
        } else if (hasControlDown() && key == GLFW.GLFW_KEY_V) {
            if (mode == Mode.NONE) startPaste();
        } else if (hasControlDown() && key == GLFW.GLFW_KEY_F) {
            if (fill != null && fill.active) EditorSession.edit(EditOp.FILL);
        } else if (key == GLFW.GLFW_KEY_DELETE) {
            if (delete != null && delete.active) EditorSession.edit(EditOp.DELETE);
        } else if (key == GLFW.GLFW_KEY_F) {
            BlockBox at = carries() && MoveTool.pending() ? MoveTool.destination() : box;
            if (at != null) EditorSession.camera().frame(at, EditorSession.tanHalfY());
        } else if (key >= GLFW.GLFW_KEY_1 && key <= GLFW.GLFW_KEY_9) {
            if (mode == Mode.NONE) numbered(key - GLFW.GLFW_KEY_1);
        } else if (key == GLFW.GLFW_KEY_0) {
            if (mode == Mode.NONE) useTool(null, EditorSession.Pick.PATH);
        } else if (picking(EditorSession.Pick.PASTE)) {
            carryKey(key, scanCode);
        } else if (box != null && EditorSession.tool == null && EditorSession.pick != EditorSession.Pick.PATH) {
            MoveTool.follow(EditorSession.region()); // the selection may be newer than the last frame
            if (EditorSession.pick != EditorSession.Pick.MOVE) nudge(key, scanCode);
            else carryKey(key, scanCode);
        }
        // Nothing else reaches the widgets: the movement keys are read every frame
        return true;
    }

    /**
     * Ctrl with the undo or redo key, which in here is the editor's alone: undo and redo of its own edits.
     * Also called before anything else hears the key, so that no other undo goes off with it.
     *
     * @return whether it was one of the two
     */
    boolean undoKey(int key, int scanCode) {
        if (!hasControlDown()) return false;
        boolean back = KeyBindings.undo.matches(key, scanCode);
        if (!back && !KeyBindings.redo.matches(key, scanCode)) return false;
        if (!(getFocused() instanceof EditBox)) {
            if (back) undo();
            else redo();
        }
        return true;
    }

    private static void undo() {
        PacketHandler.sendToServer(new UndoPacket(1, true));
    }

    private static void redo() {
        PacketHandler.sendToServer(new RedoPacket(1, true));
    }

    /** The keys that work on what the Move tool carries. */
    private void carryKey(int key, int scanCode) {
        boolean pasting = picking(EditorSession.Pick.PASTE);
        if (key == GLFW.GLFW_KEY_R) MoveTool.turn(hasShiftDown() ? -1 : 1);
        else if (key == GLFW.GLFW_KEY_M) mirror();
        else if (key == GLFW.GLFW_KEY_U) MoveTool.flip(Direction.Axis.Y);
        else if (key == GLFW.GLFW_KEY_C && !pasting) EditorSession.moveCopy = !EditorSession.moveCopy;
        else if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            if (pasting) paste();
            else EditorSession.move();
        } else nudge(key, scanCode);
    }

    /** The keys that work on the path's points. */
    private boolean pathKey(int key, int scanCode) {
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) EditorSession.buildPath();
        else if (key == GLFW.GLFW_KEY_DELETE || key == GLFW.GLFW_KEY_BACKSPACE) PathTool.removeSelected();
        else {
            BlockPos step = step(key, scanCode);
            if (step == null) return false;
            PathTool.nudge(step.getX(), step.getY(), step.getZ());
        }
        return true;
    }

    /** How far a nudge key moves, or null for other keys. */
    private @Nullable BlockPos step(int key, int scanCode) {
        Direction ahead = Direction.fromYRot(EditorSession.camera().yaw());
        Direction way = KeyBindings.anchorForward.matches(key, scanCode) ? ahead
                : KeyBindings.anchorBack.matches(key, scanCode) ? ahead.getOpposite()
                : KeyBindings.anchorRight.matches(key, scanCode) ? ahead.getClockWise()
                : KeyBindings.anchorLeft.matches(key, scanCode) ? ahead.getCounterClockWise()
                : KeyBindings.anchorUp.matches(key, scanCode) ? Direction.UP
                : KeyBindings.anchorDown.matches(key, scanCode) ? Direction.DOWN : null;
        return way == null ? null : BlockPos.ZERO.relative(way, hasShiftDown() ? 5 : 1);
    }

    /** The number keys, in the order the tool strip shows. */
    private void numbered(int n) {
        BrushTool[] brushes = BrushTool.values();
        if (n == 0) useTool(null, EditorSession.Pick.BOX);
        else if (n <= brushes.length) useTool(brushes[n - 1], EditorSession.pick);
        else if (n - brushes.length < EditorSession.Pick.values().length) {
            useTool(null, EditorSession.Pick.values()[n - brushes.length]);
        }
    }

    /** Arrows move as seen from the camera, Page Up and Down move up and down. */
    private void nudge(int key, int scanCode) {
        BlockPos step = step(key, scanCode);
        if (step == null) return;
        if (carries()) {
            MoveTool.dx += step.getX();
            MoveTool.dy += step.getY();
            MoveTool.dz += step.getZ();
        } else {
            EditorSession.selectRegion(EditorSession.region().move(step.getX(), step.getY(), step.getZ()));
        }
    }

    /** One step back: out of a field, out of a drag, out of the selection, out of the editor. */
    private void escape() {
        if (saving) {
            setSaving(false);
        } else if (getFocused() instanceof EditBox) {
            setFocused(null);
        } else if (mode == Mode.FACE && faceDrag != null) {
            EditorSession.select(faceDrag.start());
            letGo();
        } else if (mode == Mode.PAINT && painting != null) {
            painting.cancel();
            painting = null;
            letGo();
        } else if (mode == Mode.HANDLE) {
            MoveTool.cancelDrag();
            letGo();
        } else if (mode != Mode.NONE) {
            letGo();
        } else if (ViewAids.measuring() && !ViewAids.points.isEmpty()) {
            ViewAids.points.clear();
        } else if (ViewAids.panelOpen) {
            toggleView();
        } else if (picking(EditorSession.Pick.PATH) && !PathTool.points.isEmpty()) {
            PathTool.clear();
        } else if (picking(EditorSession.Pick.MOVE) && MoveTool.pending()) {
            MoveTool.reset();
        } else if (EditorSession.tool != null || EditorSession.pick != EditorSession.Pick.BOX) {
            useTool(null, EditorSession.Pick.BOX);
        } else if (EditorSession.selection() != null) {
            EditorSession.select(null);
        } else {
            EditorSession.close();
        }
    }

    @Override
    public void removed() {
        letGo();
        brush.close();
    }

    @Override
    public void tick() {
        brush.tick();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // -------------------------------------------------------------------------
    // Widgets
    // -------------------------------------------------------------------------

    /** A block choice: click to pick from every block, or Alt+click one in the world. */
    private final class Slot extends AbstractButton {

        private final int index;
        private final Supplier<Block> block;

        Slot(int x, int y, int w, int index, Supplier<Block> block) {
            super(x, y, w, 16, Component.empty());
            this.index = index;
            this.block = block;
            setTooltip(Tooltip.create(text("slot." + index + ".tooltip")));
        }

        @Override
        public void onPress() {
            // The mix is made in the Paint brush's panel
            if (EditorSession.useMix && index != 1) {
                EditorSession.paintMode = EditorSession.PaintMode.BLOCKS;
                useTool(BrushTool.PAINT, EditorSession.pick);
                return;
            }
            slot = index;
            BlockPickerScreen picker = BlockPickerScreen.everyBlock(EditorScreen.this, text("slot." + index), "", item -> {
                Block picked = item instanceof BlockItem blockItem ? blockItem.getBlock() : null;
                if (picked != null) pick(index, picked.defaultBlockState());
                // "None": nothing to replace, or replace with air
                else if (index == 1) EditorSession.replaceFrom = null;
                else {
                    EditorSession.patterns[index] = null;
                    if (index == 2) EditorSession.replaceTo = Blocks.AIR.defaultBlockState();
                }
            });
            // What is replaced is one block; what goes in can be a whole palette
            if (index != 1) picker.offerPalette(() -> {
                BlockPalette start = EditorSession.patterns[index];
                Minecraft.getInstance().setScreen(new PaletteScreen(EditorScreen.this,
                        start != null ? start : PaletteClientState.getPalette(),
                        chosen -> EditorSession.patterns[index] = chosen));
            });
            EditorSession.visit(picker);
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            EditorOverlay.wellFace(g, getX(), getY(), getWidth(), getHeight(), isHovered(), slot == index);
            Block shown = block.get();
            Component name = text("slot." + index);
            if (EditorSession.useMix && index != 1) {
                name = text("slot.mix", EditorSession.mix().states().size());
                shown = EditorSession.mix().isEmpty() ? null
                        : Block.stateById(EditorSession.mix().states().getFirst()).getBlock();
                ItemStack first = shown == null ? ItemStack.EMPTY : new ItemStack(shown);
                if (!first.isEmpty()) g.renderItem(first, getX() + 2, getY());
            } else if (index != 1 && EditorSession.patterns[index] != null) {
                BlockPalette palette = EditorSession.patterns[index];
                List<Item> blocks = palette.resolve(minecraft.player);
                if (!blocks.isEmpty()) g.renderItem(new ItemStack(blocks.getFirst()), getX() + 2, getY());
                name = text("slot.palette", blocks.size(), Component.translatable(palette.pattern().getNameKey()));
            } else if (shown != null) {
                ItemStack stack = new ItemStack(shown);
                if (!stack.isEmpty()) g.renderItem(stack, getX() + 2, getY());
                name = text("slot." + index + ".value", shown.getName());
            }
            g.drawString(font, font.plainSubstrByWidth(name.getString(), getWidth() - 26), getX() + 22, getY() + 4,
                    EditorOverlay.wellText(slot == index), false);
            EditorOverlay.wellEdge(g, getX(), getY(), getWidth(), getHeight(), slot == index);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput narration) {
            defaultButtonNarrationText(narration);
        }
    }

    /** One of the blocks Paint mixes: click to pick from every block, or Alt+click one in the world. */
    private final class PaintSlot extends AbstractButton {

        private final int index;

        PaintSlot(int x, int y, int w, int index) {
            super(x, y, w, 16, Component.empty());
            this.index = index;
            setTooltip(Tooltip.create(text("paint.tooltip")));
        }

        @Override
        public void onPress() {
            paintSlot = index;
            EditorSession.visit(BlockPickerScreen.everyBlock(EditorScreen.this, text("paint"), "", item -> {
                Block picked = item instanceof BlockItem blockItem ? blockItem.getBlock() : null;
                // "None" empties the slot
                EditorSession.paint[index] = picked == null ? null : picked.defaultBlockState();
                if (picking(EditorSession.Pick.PATH) && EditorSession.pathMode == PathSettings.Mode.ROAD
                        && EditorSession.pathSteps) {
                    if (picked != null && !StepMaterial.of(picked).hasAny()) warnStepMaterial(picked);
                    else warnPathSteps();
                }
            }));
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            EditorOverlay.wellFace(g, getX(), getY(), getWidth(), getHeight(), isHovered(), paintSlot == index);
            BlockState state = EditorSession.paint[index];
            Component name = text("paint.empty");
            int colour = EditorOverlay.wellText(paintSlot == index);
            if (state != null) {
                ItemStack stack = new ItemStack(state.getBlock());
                if (!stack.isEmpty()) g.renderItem(stack, getX() + 2, getY());
                name = state.getBlock().getName();
                if (picking(EditorSession.Pick.PATH) && EditorSession.pathMode == PathSettings.Mode.ROAD
                        && EditorSession.pathSteps && !StepMaterial.of(state.getBlock()).hasAny()) {
                    int gold = KitUi.theme().rowAccentGold;
                    colour = paintSlot == index ? KitText.onSelection(gold) : gold;
                }
            }
            g.drawString(font, font.plainSubstrByWidth(name.getString(), getWidth() - 26), getX() + 22, getY() + 4, colour, false);
            EditorOverlay.wellEdge(g, getX(), getY(), getWidth(), getHeight(), paintSlot == index);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput narration) {
            defaultButtonNarrationText(narration);
        }
    }

    /** Material chosen once for Flatten slope steps: slab and stairs are found from its registry name. */
    private final class StepSlot extends AbstractButton {

        private @Nullable Block lastTooltipBlock;

        StepSlot(int x, int y, int w) {
            super(x, y, w, 16, text("steps.material"));
            refreshTooltip();
        }

        void refreshTooltip() {
            Block block = EditorSession.stepMaterial;
            if (block == lastTooltipBlock) return;
            lastTooltipBlock = block;
            StepMaterial mat = StepMaterial.of(block);
            if (!mat.hasAny()) {
                setTooltip(Tooltip.create(text("steps.none", block.getName())));
            } else if (!mat.hasStairs()) {
                setTooltip(Tooltip.create(text("steps.material.slab_only", mat.slab().getName())));
            } else if (!mat.hasSlab()) {
                setTooltip(Tooltip.create(text("steps.material.stairs_only", mat.stairs().getName())));
            } else {
                setTooltip(Tooltip.create(text("steps.material.both", mat.slab().getName(), mat.stairs().getName())));
            }
        }

        @Override
        public void onPress() {
            EditorSession.visit(BlockPickerScreen.everyBlock(EditorScreen.this, text("steps.material"), "", item -> {
                Block picked = item instanceof BlockItem blockItem ? blockItem.getBlock() : null;
                if (picked == null) return;
                if (EditRequest.isTwoBlocks(picked.defaultBlockState())) {
                    EditorSession.say(text("two_blocks"), HudModel.Tone.BAD);
                    return;
                }
                EditorSession.stepMaterial = picked;
                lastTooltipBlock = null;
                warnStepMaterial(picked);
            }));
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            EditorOverlay.wellFace(g, getX(), getY(), getWidth(), getHeight(), isHovered(), false);
            Block block = EditorSession.stepMaterial;
            ItemStack stack = new ItemStack(block);
            if (!stack.isEmpty()) g.renderItem(stack, getX() + 2, getY());
            StepMaterial mat = StepMaterial.of(block);
            Component label = mat.hasAny() ? block.getName() : text("steps.missing_short", block.getName());
            int colour = mat.hasAny() ? EditorOverlay.wellText(false) : KitUi.theme().rowAccentGold;
            g.drawString(font, font.plainSubstrByWidth(label.getString(), getWidth() - 26), getX() + 22, getY() + 4, colour, false);
            EditorOverlay.wellEdge(g, getX(), getY(), getWidth(), getHeight(), false);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput narration) {
            defaultButtonNarrationText(narration);
        }
    }

    /** A block the mask names: click to pick from every block; "None" empties it. */
    private final class MaskSlot extends AbstractButton {

        private final int index;

        MaskSlot(int x, int y, int index) {
            super(x, y, 24, 16, Component.empty());
            this.index = index;
            BlockState state = EditorSession.maskBlocks[index];
            setTooltip(Tooltip.create(state == null ? text("mask.slot.tooltip") : state.getBlock().getName()));
        }

        @Override
        public void onPress() {
            EditorSession.visit(BlockPickerScreen.everyBlock(EditorScreen.this, text("mask.slot"), "", item -> {
                Block picked = item instanceof BlockItem blockItem ? blockItem.getBlock() : null;
                EditorSession.maskBlocks[index] = picked == null ? null : picked.defaultBlockState();
            }));
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            EditorOverlay.wellFace(g, getX(), getY(), getWidth(), getHeight(), isHovered(), false);
            BlockState state = EditorSession.maskBlocks[index];
            ItemStack stack = state == null ? ItemStack.EMPTY : new ItemStack(state.getBlock());
            if (!stack.isEmpty()) g.renderItem(stack, getX() + 4, getY());
            else g.drawString(font, state == null ? "+" : "?", getX() + 10, getY() + 4, EditorOverlay.wellMuted(), false);
            EditorOverlay.wellEdge(g, getX(), getY(), getWidth(), getHeight(), false);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput narration) {
            defaultButtonNarrationText(narration);
        }
    }

    /** How much of the mix one block gets, shown as its part of the whole. */
    private static final class ShareSlider extends KitSliderButton {

        private final int index;

        ShareSlider(int x, int y, int w, int index) {
            super(x, y, w, 16, (EditorSession.shares[index] - 1) / (double) (Mix.MAX_SHARE - 1));
            this.index = index;
            updateMessage();
            setTooltip(Tooltip.create(text("share.tooltip")));
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.literal(EditorSession.shares[index] + ""));
        }

        @Override
        protected void applyValue() {
            EditorSession.shares[index] = 1 + (int) Math.round(value * (Mix.MAX_SHARE - 1));
        }

        @Override
        public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int total = 0;
            for (int i = 0; i < EditorSession.paint.length; i++) {
                if (EditorSession.paint[i] != null) total += EditorSession.shares[i];
            }
            boolean used = EditorSession.paint[index] != null;
            active = used;
            setMessage(Component.literal(used ? Math.round(EditorSession.shares[index] * 100f / total) + "%" : "-"));
            super.renderWidget(g, mouseX, mouseY, partialTick);
        }
    }

    private static final class IntSlider extends KitSliderButton {

        private final String key;
        private final int min, max;
        private final IntSupplier get;
        private final IntConsumer set;

        IntSlider(int x, int y, int w, String key, int min, int max, IntSupplier get, IntConsumer set) {
            super(x, y, w, 16, (get.getAsInt() - min) / (double) (max - min));
            this.key = key;
            this.min = min;
            this.max = max;
            this.get = get;
            this.set = set;
            updateMessage();
            setTooltip(Tooltip.create(text(key + ".tooltip")));
        }

        /** Takes up a value changed from elsewhere. */
        void sync() {
            value = (get.getAsInt() - min) / (double) (max - min);
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            setMessage(text(key, get.getAsInt()));
        }

        @Override
        protected void applyValue() {
            set.accept(min + (int) Math.round(value * (max - min)));
        }
    }

    private static final class SpeedSlider extends KitSliderButton {

        private static final double SLOWEST = 0.25, FASTEST = 8;

        SpeedSlider(int x, int y, int w, int h) {
            super(x, y, w, h, Math.log(EditorSession.speed / SLOWEST) / Math.log(FASTEST / SLOWEST));
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            setMessage(text("speed", String.format(Locale.ROOT, "%.2g", EditorSession.speed)));
        }

        @Override
        protected void applyValue() {
            EditorSession.speed = SLOWEST * Math.pow(FASTEST / SLOWEST, value);
        }
    }
}
