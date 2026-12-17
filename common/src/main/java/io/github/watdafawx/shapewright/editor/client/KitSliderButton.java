package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.shapewright.client.kit.GuiKitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;

/**
 * A vanilla slider (its value, drag, click and keys, which the editor's checks drive) drawn like the kit's recessed progress bar:
 * a dark inset with an accent fill and cap, and the label centred over it. Subclasses give the label and apply the value.
 */
abstract class KitSliderButton extends AbstractSliderButton {

    /** The bar is a fixed dark inset on both themes, so its text is a fixed light colour (both checked against it). */
    private static final int LABEL = 0xFFF0F3FA, LABEL_OFF = 0xFF8D95AA;

    KitSliderButton(int x, int y, int w, int h, double value) {
        super(x, y, w, h, Component.empty(), value);
    }

    @Override
    public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        GuiKitTheme t = KitUi.theme();
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        // The frame of an inset lies one pixel outside its rectangle, which keeps it inside the widget
        t.drawInsetFrame(g, x + 1, y + 1, w - 2, h - 2, t.dark ? 0xFF151822 : 0xFF232836);

        int accent = t.dark ? 0xFF6AB4F0 : 0xFF4A9BE0;
        // Where a click at this value lands: AbstractSliderButton maps the pointer over x + 4 .. x + w - 4
        int edge = x + 4 + (int) Math.round((w - 8) * value);
        int barTop = y + h - 4;
        g.fill(x + 2, barTop, x + w - 2, y + h - 2, 0xFF0D1018);
        if (active) {
            if (edge > x + 2) {
                g.fill(x + 2, y + 2, edge, barTop, (0x24 << 24) | (accent & 0xFFFFFF));
                g.fill(x + 2, barTop, edge, y + h - 2, accent);
            }
            g.fill(Math.max(x + 2, edge - 2), y + 2, Math.min(x + w - 2, edge), y + h - 2, 0xFFF2F6FF);
        }

        if (active && (isHovered() || isFocused() && Minecraft.getInstance().getLastInputType().isKeyboard())) {
            g.renderOutline(x, y, w, h, t.focusRing);
        }

        Font font = Minecraft.getInstance().font;
        Component label = getMessage();
        int start = x + Math.max(4, (w - font.width(label)) / 2);
        GuiKitTheme.drawClippedText(g, font, label, start, x + w - 4, y + (h - 7) / 2 - 1, active ? LABEL : LABEL_OFF, false);
    }
}
