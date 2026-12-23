package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.KitScaled;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import io.wispforest.owo.ui.base.BaseComponent;
import io.wispforest.owo.ui.base.BaseOwoScreen;
import io.wispforest.owo.ui.component.ButtonComponent;
import io.wispforest.owo.ui.component.LabelComponent;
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
public class AnchorViewScreen extends BaseOwoScreen<FlowLayout> implements KitScaled {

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
    private LabelComponent info, noteLabel;
    private ButtonComponent terrainButton;
    private String shownInfo = "", shownNote = "";

    public AnchorViewScreen() {
        super(Component.translatable("shapewright.screen.anchor_view"));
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
    protected void build(FlowLayout root) {
        root.surface(Ui.backdrop());
        root.horizontalAlignment(HorizontalAlignment.CENTER).verticalAlignment(VerticalAlignment.CENTER);

        // Nearly the whole screen: the view is for builds too big to see from where you stand
        FlowLayout win = Containers.verticalFlow(Sizing.fixed(Math.max(100, width - 16)), Sizing.fixed(Math.max(100, height - 16)));
        win.surface(Ui.window()).padding(Insets.of(4, 8, 10, 10));
        win.gap(4);

        // Header: the title at the left, the display cog at the top right
        FlowLayout top = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
        top.verticalAlignment(VerticalAlignment.CENTER);
        top.child(Ui.label(title, Role.TEXT));
        top.child(Ui.hspace());
        top.child(Ui.cog(this, SCALE));
        win.child(top);
        info = Ui.muted(Component.empty());
        info.horizontalSizing(Sizing.fill(100));
        win.child(info);

        FlowLayout body = Ui.panel(Containers.verticalFlow(Sizing.fill(100), Sizing.expand()));
        noteLabel = Ui.label(Component.empty(), Role.ACCENT);
        noteLabel.horizontalSizing(Sizing.fill(100));
        body.child(noteLabel);
        body.child(new ViewComponent().sizing(Sizing.fill(100), Sizing.expand()));
        win.child(body);

        // The buttons: one row when the window is wide enough, else the moves above the actions
        FlowLayout moveRow = Containers.horizontalFlow(Sizing.content(), Sizing.content());
        moveRow.gap(4).verticalAlignment(VerticalAlignment.CENTER);
        String[][] moves = {{"West", "-1,0,0"}, {"East", "1,0,0"}, {"North", "0,0,-1"}, {"South", "0,0,1"}, {"Down", "0,-1,0"}, {"Up", "0,1,0"}};
        for (String[] m : moves) {
            String[] d = m[1].split(",");
            moveRow.child(Ui.w(Ui.flatBtn(Component.literal(m[0]), b -> {
                        int step = Screen.hasShiftDown() ? 5 : 1;
                        BuildPipelineClient.nudgeAnchor(Integer.parseInt(d[0]) * step, Integer.parseInt(d[1]) * step,
                                Integer.parseInt(d[2]) * step);
                    })).sizing(Sizing.fixed(Math.max(36, font.width(m[0]) + 12)), Sizing.fixed(BTN_H))
                    .tooltip(Component.translatable("shapewright.screen.anchor_move.description")));
        }
        terrainButton = Ui.flatBtn(Component.empty(), b -> {
            showTerrain = !showTerrain;
            updateTerrainButton();
        });
        updateTerrainButton();
        int terrainW = Math.max(96, Math.max(font.width(Component.translatable("shapewright.screen.anchor_terrain_on")),
                font.width(Component.translatable("shapewright.screen.anchor_terrain_off"))) + 12);
        moveRow.child(Ui.w(terrainButton).sizing(Sizing.fixed(terrainW), Sizing.fixed(BTN_H)).margins(Insets.left(8)));

        FlowLayout actions = Containers.horizontalFlow(Sizing.content(), Sizing.content());
        actions.gap(4).verticalAlignment(VerticalAlignment.CENTER);
        actions.child(Ui.w(Ui.primaryBtn(Component.translatable("shapewright.screen.use_shape"), b -> {
            BuildPipelineClient.buildAnchor();
            onClose();
        })).sizing(Sizing.fixed(actionW("shapewright.screen.use_shape", 80)), Sizing.fixed(BTN_H)));
        actions.child(Ui.w(Ui.flatBtn(Component.translatable("shapewright.screen.anchor_release"), b -> {
            BuildPipelineClient.clearAnchor();
            onClose();
        })).sizing(Sizing.fixed(actionW("shapewright.screen.anchor_release", 80)), Sizing.fixed(BTN_H)));
        actions.child(Ui.w(Ui.flatBtn(Component.translatable("gui.done"), b -> onClose()))
                .sizing(Sizing.fixed(actionW("gui.done", 70)), Sizing.fixed(BTN_H)));

        int rowW = width - 16 - 20;
        if (moveRowWidth(terrainW) + 8 + actionsWidth() <= rowW) {
            FlowLayout bottom = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
            bottom.verticalAlignment(VerticalAlignment.CENTER);
            bottom.child(moveRow);
            bottom.child(Ui.hspace());
            bottom.child(actions);
            win.child(bottom);
        } else {
            win.child(moveRow);
            FlowLayout bottom = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
            bottom.child(Ui.hspace());
            bottom.child(actions);
            win.child(bottom);
        }
        root.child(win);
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
    public void render(net.minecraft.client.gui.GuiGraphics g, int mouseX, int mouseY, float partialTick) {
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
    private class ViewComponent extends BaseComponent {

        @Override
        public void draw(OwoUIDrawContext context, int mouseX, int mouseY, float partialTicks, float delta) {
            KitUi.cutout(context, x, y, width, height);
            BlockSet blocks = BuildPipelineClient.getAnchorBlocks();
            if (blocks == null || blocks.isEmpty()) {
                String none = I18n.get("shapewright.screen.anchor_none");
                int ty = y + height / 2 - font.split(Component.literal(none), width - 12).size() * 5;
                for (var line : font.split(Component.literal(none), width - 12)) {
                    context.drawString(font, line, x + (width - font.width(line)) / 2, ty, CUTOUT_TEXT, false);
                    ty += 10;
                }
                return;
            }
            updateCells(blocks);
            view.render(context, x, y, width, height);
        }

        @Override
        public boolean canFocus(FocusSource source) {
            return source == FocusSource.MOUSE_CLICK;
        }

        @Override
        public boolean onMouseDown(double mouseX, double mouseY, int button) {
            super.onMouseDown(mouseX, mouseY, button);
            return view.mouseClicked(x + 1, y + 1, x, y, width, height); // the click is on this view; start turning
        }

        @Override
        public boolean onMouseDrag(double mouseX, double mouseY, double deltaX, double deltaY, int button) {
            return view.mouseDragged(deltaX, deltaY);
        }

        @Override
        public boolean onMouseUp(double mouseX, double mouseY, int button) {
            view.mouseReleased();
            return super.onMouseUp(mouseX, mouseY, button);
        }

        @Override
        public boolean onMouseScroll(double mouseX, double mouseY, double amount) {
            view.zoom(amount);
            return true;
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
