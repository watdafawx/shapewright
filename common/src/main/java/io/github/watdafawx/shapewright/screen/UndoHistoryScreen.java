package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.KitButton;
import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.KitScaled;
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
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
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
public class UndoHistoryScreen extends Screen implements KitScaled {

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
    private Box list;
    private Scroll listScroll;
    private Node cog;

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
    protected void init() {
        cog = LayoutParts.cog(this, SCALE);
        ResizableBox box = LayoutParts.window("undo-history", PANEL_W, PANEL_H, 240, 150);
        box.gap(4).surface(KitUi::panel).padding(Insets.of(4, 10, 10, 10));
        box.content(this::fill);

        Box root = Box.column(Size.fill(), Size.fill()).align(Align.CENTER, Align.CENTER);
        root.surface(KitUi::backdrop);
        root.child(box);
        addRenderableWidget(LayoutParts.view(this, root));
        if (!loaded && minecraft != null && minecraft.getConnection() != null) PacketHandler.sendToServer(new UndoHistoryC2SPacket(editor));
    }

    /** The window's contents, {@code innerW} wide; run again whenever its size changes. */
    private void fill(Box box, int innerW, int innerH) {
        Box header = Box.row(Size.fill(), Size.content()).align(Align.START, Align.CENTER);
        header.child(text(title, Role.TEXT));
        header.child(new Node(Size.expand(), Size.fixed(0)));
        header.child(cog);
        box.child(header);
        box.child(text(Component.translatable("shapewright.screen.undo_history.hint"), Role.MUTED).maxWidth(innerW));

        double keepScroll = listScroll != null ? listScroll.offset() : 0;
        list = Box.column(Size.fill(), Size.content()).gap(1);
        listScroll = new Scroll(KitTheme::get, Size.fill(), Size.fill(), list);
        Box well = Box.column(Size.fill(), Size.expand());
        well.surface(KitUi::inset).padding(Insets.of(3));
        well.child(listScroll);
        box.child(well);

        Box bottom = Box.row(Size.fill(), Size.content()).align(Align.END, Align.START);
        bottom.child(new Widget<>(new KitButton(KitTheme::get, 0, 0, 70, 18, Component.translatable("gui.done"), x -> onClose())));
        box.child(bottom);

        fillList();
        // A rebuild (another size or GUI scale) keeps the place in the list
        listScroll.scrollTo(keepScroll);
    }

    /** The screen's surfaces are its own; vanilla's blur and dim stay out. */
    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
    }

    private static Text text(Component text, Role role) {
        return new Text(text, () -> KitUi.color(role));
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
        list.clear();
        hovered = -1;
        if (!loaded || rows.isEmpty()) {
            list.child(text(Component.translatable(loaded ? "shapewright.screen.undo_history.empty"
                    : "shapewright.screen.undo_history.loading"), Role.MUTED).margins(Insets.of(12, 0, 4, 0)));
            return;
        }
        for (int i = 0; i < rows.size(); i++) {
            // The line between undone and done operations
            if (i > 0 && rows.get(i - 1).undone() && !rows.get(i).undone()) {
                Node line = new Node(Size.fill(), Size.fixed(2));
                line.surface((g, x, y, w, h) -> KitUi.divider(g, x, y, w));
                list.child(line);
            }
            list.child(row(i));
        }
    }

    private Node row(int index) {
        Row row = rows.get(index);
        Summary s = row.summary();
        Box line = Box.row(Size.fill(), Size.fixed(ROW_H)).gap(6).align(Align.START, Align.CENTER);
        line.padding(Insets.horizontal(4));
        line.surface((g, x, y, w, h) -> paintRow(g, x, y, w, h, index));
        ItemStack icon = new ItemStack(s.item());
        line.child(new Node(Size.fixed(16), Size.fixed(16)).surface((g, x, y, w, h) -> g.renderItem(icon, x, y)));
        String what = I18n.get("shapewright.screen.undo_history." + s.kind().name().toLowerCase(),
                s.blocks(), new ItemStack(s.item()).getHoverName().getString());
        line.child(text(Component.literal(what), row.undone() ? Role.MUTED : Role.TEXT));
        line.child(new Node(Size.expand(), Size.fixed(0)));
        String when = age(s.ageSeconds()) + (s.free() ? " · " + I18n.get("shapewright.screen.undo_history.free") : "");
        line.child(text(Component.literal(when), Role.MUTED));
        line.tooltip(Component.translatable(row.undone() ? "shapewright.screen.undo_history.redo_to"
                : "shapewright.screen.undo_history.undo_to", row.steps()));

        line.onHover(() -> hovered = index, () -> { if (hovered == index) hovered = -1; });
        line.onClick((x, y, button) -> {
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
    private void paintRow(GuiGraphics g, int x, int y, int w, int h, int i) {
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
