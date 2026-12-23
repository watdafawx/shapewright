package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.KitScaled;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import io.github.watdafawx.shapewright.screen.ScreenWidgets;
import io.github.watdafawx.shapewright.screen.ScrollBar;
import io.github.watdafawx.shapewright.screen.SearchBox;
import io.github.watdafawx.shapewright.utilities.ItemQuery;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/** A window over the editor with a scrolled list of rows; closing it goes back. */
abstract class ListScreen extends Screen implements KitScaled {

    static final int W = 260, ROW_H = 18;
    private static final int FOOTER_H = 26, SEARCH_H = 20;
    /** The same scale for every list window: they are one kind of screen, and are 260 wide and as tall as they can be. */
    private static final KitScaleBinding SCALE = KitScaleBinding.forScreen(ShapeKit.PREFS, "editor-list", W + 40, 300);

    private final Screen back;
    /** Height above the rows: title, line under it, and whatever a screen adds. */
    private final int headerH;
    private final ScrollBar bar = new ScrollBar();
    private int scroll;
    private @Nullable SearchBox search;

    ListScreen(Component title, Screen back, int headerH) {
        super(title);
        this.back = back;
        this.headerH = headerH;
    }

    abstract int rowCount();

    abstract AbstractWidget row(int index, int x, int y, int w);

    @Override
    public KitScaleBinding scaleBinding() {
        return SCALE;
    }

    /** The line under the title. */
    abstract Component subtitle();

    int subtitleColour() {
        return KitUi.muted();
    }

    /** The hint of the search field over the rows, null for a list without one. */
    @Nullable Component searchHint() {
        return null;
    }

    /** What was typed changed: narrow the rows to it. */
    void searched(ItemQuery query) {}

    int left() {
        return (width - W) / 2;
    }

    private int panelH() {
        return Math.min(height - 24, 320);
    }

    int top() {
        return (height - panelH()) / 2;
    }

    private int rowsTop() {
        return top() + headerH + (search == null ? 0 : SEARCH_H);
    }

    private int visibleRows() {
        return Math.max(1, (top() + panelH() - FOOTER_H - rowsTop()) / ROW_H);
    }

    /** The text, or its start and an ellipsis when it would run under the cog. */
    private String fitText(String text, int max) {
        if (font.width(text) <= max) return text;
        return font.plainSubstrByWidth(text, Math.max(0, max - font.width("..."))) + "...";
    }

    private int barX() {
        return left() + W - 6 - ScrollBar.WIDTH;
    }

    private void scrollTo(int row) {
        int to = Math.max(0, Math.min(row, rowCount() - visibleRows()));
        if (to == scroll) return;
        scroll = to;
        rebuildWidgets();
    }

    @Override
    protected void init() {
        // The cog sits in the header, at its right end
        addRenderableWidget(KitUi.display(this, SCALE).trigger(left() + W - 6 - 16, top() + 6));
        Component hint = searchHint();
        if (hint != null) {
            if (search == null) {
                search = new SearchBox(font, 0, 0, W - 16, 14, hint).explainSyntax();
                search.setResponder(typed -> {
                    searched(ItemQuery.parse(typed));
                    scroll = 0;
                    rebuildWidgets();
                });
            }
            search.setPosition(left() + 8, top() + headerH);
            addRenderableWidget(search);
        }
        scroll = Math.max(0, Math.min(scroll, rowCount() - visibleRows()));
        int w = W - 12 - ScrollBar.WIDTH - 2; // the bar is always drawn
        for (int i = scroll; i < Math.min(rowCount(), scroll + visibleRows()); i++) {
            addRenderableWidget(row(i, left() + 6, rowsTop() + (i - scroll) * ROW_H, w));
        }
        addRenderableWidget(ScreenWidgets.flatButton(left() + W - 66, top() + panelH() - 22, 60, 16,
                Component.translatable("gui.done"), b -> onClose()));
        if (search != null) setFocused(search);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && bar.press(mouseX, mouseY, barX(), rowsTop(), visibleRows() * ROW_H, rowCount(),
                visibleRows(), scroll, this::scrollTo)) return true;
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dx, double dy) {
        if (bar.drag(mouseY, rowsTop(), visibleRows() * ROW_H, rowCount(), visibleRows(), this::scrollTo)) return true;
        return super.mouseDragged(mouseX, mouseY, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        bar.release();
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        scrollTo(scroll + (scrollY > 0 ? -3 : 3));
        return true;
    }

    /** What lies under the widgets: the panel, and the well the rows stand in. */
    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        KitUi.backdrop(g, 0, 0, width, height);
        KitUi.panel(g, left(), top(), W, panelH());
        KitUi.inset(g, left() + 5, rowsTop() - 1, W - 10, visibleRows() * ROW_H + 1);
        g.drawString(font, fitText(title.getString(), W - 20 - 26), left() + 10, top() + 8, KitUi.text(), false);
        g.drawString(font, fitText(subtitle().getString(), W - 20 - 26), left() + 10, top() + 20,
                subtitleColour(), false);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        bar.render(g, barX(), rowsTop(), visibleRows() * ROW_H, rowCount(), visibleRows(), scroll, mouseX, mouseY);
        if (rowCount() > visibleRows()) {
            KitUi.drawText(g, font, (scroll + 1) + "-" + Math.min(rowCount(), scroll + visibleRows()) + " / " + rowCount(),
                    left() + 10, top() + panelH() - 18, Role.MUTED);
        }
    }

    @Override
    public void onClose() {
        minecraft.setScreen(back);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
