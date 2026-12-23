package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.KitScaled;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import io.wispforest.owo.ui.base.BaseOwoScreen;
import io.wispforest.owo.ui.component.Components;
import io.wispforest.owo.ui.container.Containers;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.HorizontalAlignment;
import io.wispforest.owo.ui.core.Insets;
import io.wispforest.owo.ui.core.OwoUIAdapter;
import io.wispforest.owo.ui.core.Sizing;
import io.wispforest.owo.ui.core.Surface;
import io.wispforest.owo.ui.core.VerticalAlignment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.network.RedoPacket;
import io.github.watdafawx.shapewright.network.UndoHistoryC2SPacket;
import io.github.watdafawx.shapewright.network.UndoHistoryS2CPacket;
import io.github.watdafawx.shapewright.network.UndoPacket;
import io.github.watdafawx.shapewright.utilities.UndoManager.Summary;

import java.util.ArrayList;
import java.util.List;

/**
 * The undo history: undone operations (greyed, redo-able) above, done ones below, newest nearest
 * the line between them. Clicking a done operation undoes it and everything after it; clicking an
 * undone one redoes up to it. Hovering shows everything a click would change. The lists come from
 * the server and refresh after every step.
 */
public class UndoHistoryScreen extends BaseOwoScreen<FlowLayout> implements KitScaled {

    private static final int ROW_H = 20;
    private static final int PANEL_W = 440;
    private static final int PANEL_H = 380;
    private static final KitScaleBinding SCALE = KitScaleBinding.forScreen(ShapeKit.PREFS, "undo-history", PANEL_W + 20, PANEL_H + 20);
    /** The tints of the rows a click on the hovered row would undo (red) or redo (green); alpha keeps the theme's row readable. */
    private static final int UNDO_TINT = 0x45C03030, REDO_TINT = 0x452E9E48;

    /** One line: the operation and how many steps undo or redo takes to reach it. */
    private record Row(Summary summary, boolean undone, int steps) {}

    private static UndoHistoryS2CPacket latest;

    private final List<Row> rows = new ArrayList<>();
    private boolean loaded = false;
    private int hovered = -1;
    private FlowLayout list;
    private KeepScroll listScroll;

    /** Opened from the world editor: its history, not the building one. */
    private final boolean editor;

    public UndoHistoryScreen() {
        this(false);
    }

    public UndoHistoryScreen(boolean editor) {
        super(Component.translatable("shapewright.screen.undo_history"));
        this.editor = editor;
    }

    /** Called when the server sends the lists; refreshes the open screen. */
    public static void receive(UndoHistoryS2CPacket packet) {
        latest = packet;
        if (Minecraft.getInstance().screen instanceof UndoHistoryScreen screen) screen.refresh();
    }

    @Override
    public KitScaleBinding scaleBinding() {
        return SCALE;
    }

    @Override
    protected OwoUIAdapter<FlowLayout> createAdapter() {
        return OwoUIAdapter.create(this, Containers::verticalFlow);
    }

    @Override
    protected void build(FlowLayout root) {
        root.surface(Ui.backdrop());
        root.horizontalAlignment(HorizontalAlignment.CENTER).verticalAlignment(VerticalAlignment.CENTER);

        int boxW = Math.min(width - 16, PANEL_W), boxH = Math.min(height - 16, PANEL_H);
        FlowLayout box = Containers.verticalFlow(Sizing.fixed(boxW), Sizing.fixed(boxH));
        box.surface(Ui.window()).padding(Insets.of(4, 10, 10, 10));
        box.gap(4);

        FlowLayout header = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
        header.verticalAlignment(VerticalAlignment.CENTER);
        header.child(Ui.label(title, Role.TEXT));
        header.child(Ui.hspace());
        header.child(Ui.cog(this, SCALE));
        box.child(header);
        box.child(Ui.muted(Component.translatable("shapewright.screen.undo_history.hint")).maxWidth(boxW - 20));

        list = Containers.verticalFlow(Sizing.fill(100), Sizing.content());
        list.gap(1);
        listScroll = new KeepScroll(Sizing.fill(100), Sizing.fill(100), list);
        FlowLayout well = Containers.verticalFlow(Sizing.fill(100), Sizing.expand());
        well.surface(Ui.inset()).padding(Insets.of(3));
        well.child(listScroll);
        box.child(well);

        FlowLayout bottom = Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
        bottom.child(Ui.hspace());
        bottom.child(Ui.w(Ui.primaryBtn(Component.translatable("gui.done"), b -> onClose())).sizing(Sizing.fixed(70), Sizing.fixed(18)));
        box.child(bottom);
        root.child(box);

        fillList();
        if (!loaded && minecraft != null && minecraft.getConnection() != null) PacketHandler.sendToServer(new UndoHistoryC2SPacket(editor));
    }

    private void refresh() {
        loaded = true;
        rows.clear();
        if (latest != null) {
            // Furthest redo on top, down to the next redo, then the latest done operation and older ones
            for (int j = latest.redo().size() - 1; j >= 0; j--) rows.add(new Row(latest.redo().get(j), true, j + 1));
            for (int i = 0; i < latest.undo().size(); i++) rows.add(new Row(latest.undo().get(i), false, i + 1));
        }
        if (list != null) fillList();
    }

    private void fillList() {
        double keepScroll = listScroll != null ? listScroll.offset() : 0;
        list.clearChildren();
        hovered = -1;
        if (!loaded || rows.isEmpty()) {
            list.child(Ui.muted(Component.translatable(loaded ? "shapewright.screen.undo_history.empty"
                    : "shapewright.screen.undo_history.loading")).margins(Insets.of(12, 0, 4, 0)));
            return;
        }
        for (int i = 0; i < rows.size(); i++) {
            // The line between undone and done operations
            if (i > 0 && rows.get(i - 1).undone() && !rows.get(i).undone()) {
                FlowLayout line = Containers.horizontalFlow(Sizing.fill(100), Sizing.fixed(2));
                line.surface((ctx, c) -> KitUi.divider(ctx, c.x(), c.y(), c.width()));
                list.child(line);
            }
            list.child(row(i));
        }
        if (listScroll != null) listScroll.restore(keepScroll);
    }

    private FlowLayout row(int index) {
        Row row = rows.get(index);
        Summary s = row.summary();
        FlowLayout line = Containers.horizontalFlow(Sizing.fill(100), Sizing.fixed(ROW_H));
        line.gap(6).verticalAlignment(VerticalAlignment.CENTER).padding(Insets.horizontal(4));
        line.surface((ctx, c) -> paintRow(ctx, c.x(), c.y(), c.width(), c.height(), index));
        line.child(Components.item(new ItemStack(s.item())));
        String what = I18n.get("shapewright.screen.undo_history." + s.kind().name().toLowerCase(),
                s.blocks(), new ItemStack(s.item()).getHoverName().getString());
        line.child(Ui.label(Component.literal(what), row.undone() ? Role.MUTED : Role.TEXT));
        line.child(Ui.hspace());
        String when = age(s.ageSeconds()) + (s.free() ? " · " + I18n.get("shapewright.screen.undo_history.free") : "");
        line.child(Ui.muted(Component.literal(when)));
        line.tooltip(Component.translatable(row.undone() ? "shapewright.screen.undo_history.redo_to"
                : "shapewright.screen.undo_history.undo_to", row.steps()));

        line.mouseEnter().subscribe(() -> hovered = index);
        line.mouseLeave().subscribe(() -> { if (hovered == index) hovered = -1; });
        line.mouseDown().subscribe((x, y, button) -> {
            if (button != 0) return false;
            if (row.undone()) PacketHandler.sendToServer(new RedoPacket(row.steps(), editor));
            else PacketHandler.sendToServer(new UndoPacket(row.steps(), editor));
            // Handled in order on the server, so this answer already shows the change
            PacketHandler.sendToServer(new UndoHistoryC2SPacket(editor));
            return true;
        });
        return line;
    }

    /**
     * Draws a row: the kit's list row, and for those a click on the hovered row would change a tint (red undo, green redo) with a
     * bar of the theme's error / ok colour at the left, which reads on the light and the dark skin alike.
     */
    private void paintRow(net.minecraft.client.gui.GuiGraphics g, int x, int y, int w, int h, int i) {
        if (i >= rows.size()) return;
        Row row = rows.get(i);
        boolean affected = hovered >= 0 && hovered < rows.size() && rows.get(hovered).undone() == row.undone()
                && (row.undone() ? i >= hovered : i <= hovered);
        KitUi.row(g, x, y, w, h, hovered == i, false);
        if (affected) {
            g.fill(x, y, x + w, y + h, row.undone() ? REDO_TINT : UNDO_TINT);
            g.fill(x, y, x + 2, y + h, KitUi.color(row.undone() ? Role.OK : Role.ERROR));
        }
    }

    private static String age(long seconds) {
        if (seconds < 60) return I18n.get("shapewright.screen.undo_history.seconds", seconds);
        if (seconds < 3600) return I18n.get("shapewright.screen.undo_history.minutes", seconds / 60);
        return I18n.get("shapewright.screen.undo_history.hours", seconds / 3600);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
