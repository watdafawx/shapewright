package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.KitButton;
import io.github.watdafawx.foxui.KitScaled;
import io.github.watdafawx.foxui.layout.Box;
import io.github.watdafawx.foxui.layout.Box.Align;
import io.github.watdafawx.foxui.layout.Insets;
import io.github.watdafawx.foxui.layout.LayoutView;
import io.github.watdafawx.foxui.layout.Node;
import io.github.watdafawx.foxui.layout.ResizableBox;
import io.github.watdafawx.foxui.layout.Size;
import io.github.watdafawx.foxui.layout.Text;
import io.github.watdafawx.foxui.layout.Widget;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.palette.BlockColorCache;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import io.github.watdafawx.shapewright.utilities.BlockEntry;
import io.github.watdafawx.shapewright.utilities.BlockSet;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;


/**
 * Overview of the anchored preview: a rotatable 3D view of the whole build with the real terrain around
 * it, for builds too big to see from where you stand. Buttons move the anchor a block at a time
 * (5 with Shift), build it, or release it.
 */
public class AnchorViewScreen extends Screen implements KitScaled {

    /** Terrain shown around the build, in blocks. */
    private static final int MARGIN = 6;
    /** Past this many sampled blocks the terrain is left out, to keep the view fast. */
    private static final long MAX_TERRAIN_VOLUME = 400_000;
    private static final int BTN_H = 18;
    /** Text on the view's fixed dark cutout, which stays dark on both skins. */
    private static final int CUTOUT_TEXT = 0xFFA8ADBB;
    private static final KitScaleBinding SCALE = KitScaleBinding.forScreen(ShapeKit.PREFS, "anchor-view", 540, 340);

    private final VoxelView view = new VoxelView();
    private boolean showTerrain = true;
    private String note = "";
    private Object cellsKey;
    private Text info, noteLabel;
    private KitButton terrainButton;
    private Node cog;
    private String shownInfo = "", shownNote = "";

    public AnchorViewScreen() {
        super(Component.translatable("shapewright.screen.anchor_view"));
    }

    @Override
    public KitScaleBinding scaleBinding() {
        return SCALE;
    }

    @Override
    protected void init() {
        cog = LayoutParts.cog(this, SCALE);
        // Nearly the whole screen unless made smaller: the view is for builds too big to see from where you stand
        ResizableBox win = LayoutParts.window("anchor-view", ResizableBox.MAX, ResizableBox.MAX, 260, 180);
        win.gap(4).surface(KitUi::panel).padding(Insets.of(4, 8, 10, 10));
        win.content(this::fill);

        Box root = Box.column(Size.fill(), Size.fill()).align(Align.CENTER, Align.CENTER);
        root.surface(KitUi::backdrop);
        root.child(win);
        addRenderableWidget(LayoutParts.view(this, root));
    }

    /** The window's contents, {@code innerW} wide; run again whenever its size changes. */
    private void fill(Box win, int innerW, int innerH) {
        // Header: the title at the left, the display cog at the top right
        Box top = Box.row(Size.fill(), Size.content()).align(Align.START, Align.CENTER);
        top.child(LayoutParts.text(title, Role.TEXT));
        top.child(LayoutParts.space());
        top.child(cog);
        win.child(top);
        info = LayoutParts.text(Component.literal(shownInfo), Role.MUTED);
        info.sizing(Size.fill(), Size.content());
        win.child(info);

        Box body = LayoutParts.panel(Box.column(Size.fill(), Size.expand()));
        noteLabel = LayoutParts.text(Component.literal(shownNote), Role.ACCENT);
        noteLabel.sizing(Size.fill(), Size.content());
        body.child(noteLabel);
        body.child(new ViewNode());
        win.child(body);

        // The buttons: one row when the window is wide enough, else the moves above the actions, on two lines if need be
        Box moveRow = Box.wrap(Size.content(), Size.content()).gap(4).align(Align.START, Align.CENTER);
        String[][] moves = {{"West", "-1,0,0"}, {"East", "1,0,0"}, {"North", "0,0,-1"}, {"South", "0,0,1"}, {"Down", "0,-1,0"}, {"Up", "0,1,0"}};
        for (String[] m : moves) {
            String[] d = m[1].split(",");
            KitButton move = LayoutParts.button(Component.literal(m[0]), Math.max(36, font.width(m[0]) + 12), BTN_H, () -> {
                int step = Screen.hasShiftDown() ? 5 : 1;
                BuildPipelineClient.nudgeAnchor(Integer.parseInt(d[0]) * step, Integer.parseInt(d[1]) * step,
                        Integer.parseInt(d[2]) * step);
            });
            move.setTooltip(Tooltip.create(Component.translatable("shapewright.screen.anchor_move.description")));
            moveRow.child(new Widget<>(move));
        }
        int terrainW = Math.max(96, Math.max(font.width(Component.translatable("shapewright.screen.anchor_terrain_on")),
                font.width(Component.translatable("shapewright.screen.anchor_terrain_off"))) + 12);
        terrainButton = LayoutParts.button(Component.empty(), terrainW, BTN_H, () -> {
            showTerrain = !showTerrain;
            updateTerrainButton();
        });
        updateTerrainButton();
        moveRow.child(new Widget<>(terrainButton).margins(Insets.left(8)));

        Box actions = Box.row(Size.content(), Size.content()).gap(4).align(Align.START, Align.CENTER);
        actions.child(LayoutParts.place(Component.translatable("shapewright.screen.use_shape"),
                actionW("shapewright.screen.use_shape", 80), BTN_H, () -> {
                    BuildPipelineClient.buildAnchor();
                    onClose();
                }));
        actions.child(LayoutParts.place(Component.translatable("shapewright.screen.anchor_release"),
                actionW("shapewright.screen.anchor_release", 80), BTN_H, () -> {
                    BuildPipelineClient.clearAnchor();
                    onClose();
                }));
        actions.child(LayoutParts.place(Component.translatable("gui.done"), actionW("gui.done", 70), BTN_H, this::onClose));

        Box bottom = Box.row(Size.fill(), Size.content()).align(Align.START, Align.CENTER);
        if (moveRowWidth(terrainW) + 8 + actionsWidth() <= innerW) bottom.child(moveRow);
        else win.child(moveRow);
        bottom.child(LayoutParts.space());
        bottom.child(actions);
        win.child(bottom);
    }

    /** The screen's surfaces are its own; vanilla's blur and dim stay out. */
    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
    }

    private int actionW(String key, int min) {
        return Math.max(min, font.width(Component.translatable(key)) + 14);
    }

    private int actionsWidth() {
        return actionW("shapewright.screen.use_shape", 80) + actionW("shapewright.screen.anchor_release", 80)
                + actionW("gui.done", 70) + 8;
    }

    private int moveRowWidth(int terrainW) {
        int w = 0;
        for (String m : new String[]{"West", "East", "North", "South", "Down", "Up"}) w += Math.max(36, font.width(m) + 12) + 4;
        return w + terrainW + 8;
    }

    private void updateTerrainButton() {
        terrainButton.setMessage(Component.translatable(showTerrain
                ? "shapewright.screen.anchor_terrain_on" : "shapewright.screen.anchor_terrain_off"));
    }

    /** Anchored blocks in their own colors, plus the terrain around them in dimmer map colors. */
    private void updateCells(BlockSet blocks) {
        if (minecraft == null || minecraft.level == null || minecraft.player == null) return;
        // Sampling the terrain is costly: only redo it when the anchor moved or the toggle changed
        Object key = List.of(System.identityHashCode(blocks), showTerrain);
        if (key.equals(cellsKey)) return;
        cellsKey = key;
        Level level = minecraft.level;
        Item held = minecraft.player.getMainHandItem().getItem();
        Map<Cell, Integer> colors = new HashMap<>();
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockEntry e : blocks.values()) {
            BlockPos p = e.blockPos;
            minX = Math.min(minX, p.getX()); minY = Math.min(minY, p.getY()); minZ = Math.min(minZ, p.getZ());
            maxX = Math.max(maxX, p.getX()); maxY = Math.max(maxY, p.getY()); maxZ = Math.max(maxZ, p.getZ());
            Item item = e.item != null ? e.item : held;
            int rgb = item instanceof BlockItem ? BlockColorCache.colorOf(item) : 0xE8A33D;
            colors.put(new Cell(p.getX(), p.getY(), p.getZ()), rgb);
        }
        Set<Cell> solid = new HashSet<>(colors.keySet());
        note = "";
        if (showTerrain && !blocks.isEmpty()) {
            long volume = (long) (maxX - minX + 1 + 2 * MARGIN) * (maxY - minY + 1 + MARGIN + 2) * (maxZ - minZ + 1 + 2 * MARGIN);
            if (volume > MAX_TERRAIN_VOLUME) {
                note = I18n.get("shapewright.screen.anchor_terrain_too_big");
            } else {
                BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
                for (int x = minX - MARGIN; x <= maxX + MARGIN; x++)
                    for (int z = minZ - MARGIN; z <= maxZ + MARGIN; z++)
                        for (int y = minY - MARGIN; y <= maxY + 2; y++) {
                            Cell c = new Cell(x, y, z);
                            if (colors.containsKey(c)) continue;
                            BlockState state = level.getBlockState(pos.set(x, y, z));
                            if (state.isAir()) continue;
                            MapColor map = state.getMapColor(level, pos);
                            if (map == MapColor.NONE) continue;
                            colors.put(c, dim(map.col));
                            solid.add(c);
                        }
            }
        }
        view.setCells(key, colors, solid);
    }

    /** Terrain is drawn dimmer and greyer so the build stands out. */
    private static int dim(int rgb) {
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        int grey = (r + g + b) / 3;
        r = (int) ((r * 0.5 + grey * 0.5) * 0.6); g = (int) ((g * 0.5 + grey * 0.5) * 0.6); b = (int) ((b * 0.5 + grey * 0.5) * 0.6);
        return r << 16 | g << 8 | b;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // Only touch the labels when their text changes (each change re-lays out the screen)
        BlockSet blocks = BuildPipelineClient.getAnchorBlocks();
        String text = "";
        if (blocks != null && !blocks.isEmpty()) {
            BlockPos first = blocks.firstPos;
            text = I18n.get("shapewright.screen.block_count", blocks.size())
                    + (first != null ? "   @ " + first.getX() + ", " + first.getY() + ", " + first.getZ() : "")
                    + "   " + I18n.get("shapewright.screen.drag_to_rotate");
        }
        if (info != null && !text.equals(shownInfo)) { shownInfo = text; info.text(Component.literal(text)); }
        if (noteLabel != null && !note.equals(shownNote)) { shownNote = note; noteLabel.text(Component.literal(note)); }
        super.render(g, mouseX, mouseY, partialTick);
    }

    /** The 3D view of the build and its surroundings: drag to turn, scroll to zoom. */
    private class ViewNode extends Node {

        ViewNode() {
            super(Size.fill(), Size.expand());
        }

        @Override
        protected void draw(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int x = x(), y = y(), width = width(), height = height();
            KitUi.cutout(g, x, y, width, height);
            BlockSet blocks = BuildPipelineClient.getAnchorBlocks();
            if (blocks == null || blocks.isEmpty()) {
                String none = I18n.get("shapewright.screen.anchor_none");
                int ty = y + height / 2 - font.split(Component.literal(none), width - 12).size() * 5;
                for (var line : font.split(Component.literal(none), width - 12)) {
                    g.drawString(font, line, x + (width - font.width(line)) / 2, ty, CUTOUT_TEXT, false);
                    ty += 10;
                }
                return;
            }
            updateCells(blocks);
            view.render(g, x, y, width, height);
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            return view.mouseClicked(mouseX, mouseY, x(), y(), width(), height()); // the click is on this view; start turning
        }

        @Override
        public void mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
            view.mouseDragged(dragX, dragY);
        }

        @Override
        public void mouseReleased(double mouseX, double mouseY, int button) {
            view.mouseReleased();
        }

        @Override
        public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
            view.zoom(scrollY);
            return true;
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
