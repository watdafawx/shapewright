package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.shapewright.hud.MenuSkin;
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
abstract class ListScreen extends Screen {

    static final int W = 260, ROW_H = 18;
    private static final int FOOTER_H = 26, SEARCH_H = 20;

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

    /** The line under the title. */
    abstract Component subtitle();

    int subtitleColour() {
        return 0xA8A8A8;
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
        int w = W - 12 - (rowCount() > visibleRows() ? ScrollBar.WIDTH + 2 : 0);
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

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        MenuSkin.backdrop(g, 0, 0, width, height);
        MenuSkin.window(g, left(), top(), W, panelH());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.drawString(font, title, left() + 8, top() + 8, 0xFFFF55);
        g.drawString(font, subtitle(), left() + 8, top() + 20, subtitleColour());
        bar.render(g, barX(), rowsTop(), visibleRows() * ROW_H, rowCount(), visibleRows(), scroll, mouseX, mouseY);
        if (rowCount() > visibleRows()) {
            g.drawString(font, (scroll + 1) + "-" + Math.min(rowCount(), scroll + visibleRows()) + " / " + rowCount(),
                    left() + 8, top() + panelH() - 18, 0x777777);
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
