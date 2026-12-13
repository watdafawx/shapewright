package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.shapewright.hud.MenuSkin;
import io.github.watdafawx.shapewright.screen.ScreenWidgets;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** A window over the editor with a scrolled list of rows; closing it goes back. */
abstract class ListScreen extends Screen {

    static final int W = 260, ROW_H = 18;
    private static final int FOOTER_H = 26;

    private final Screen back;
    /** Height above the rows: title, line under it, and whatever a screen adds. */
    private final int headerH;
    private int scroll;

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

    int left() {
        return (width - W) / 2;
    }

    private int panelH() {
        return Math.min(height - 24, 320);
    }

    int top() {
        return (height - panelH()) / 2;
    }

    private int visibleRows() {
        return (panelH() - headerH - FOOTER_H) / ROW_H;
    }

    void scrollToTop() {
        scroll = 0;
    }

    @Override
    protected void init() {
        scroll = Math.max(0, Math.min(scroll, rowCount() - visibleRows()));
        for (int i = scroll; i < Math.min(rowCount(), scroll + visibleRows()); i++) {
            addRenderableWidget(row(i, left() + 6, top() + headerH + (i - scroll) * ROW_H, W - 12));
        }
        addRenderableWidget(ScreenWidgets.flatButton(left() + W - 66, top() + panelH() - 22, 60, 16,
                Component.translatable("gui.done"), b -> onClose()));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        scroll += scrollY > 0 ? -3 : 3;
        rebuildWidgets();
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
