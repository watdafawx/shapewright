package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.foxui.GuiKitTheme;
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
        // An AE2 text field holds the readout; the value bar runs in AE2's selection blue along its bottom
        t.drawFieldBg(g, x, y, w, h, true, false);

        int accent = t.btnHoverFill;
        // Where a click at this value lands: AbstractSliderButton maps the pointer over x + 4 .. x + w - 4
        int edge = x + 4 + (int) Math.round((w - 8) * value);
        int barTop = y + h - 4;
        g.fill(x + 1, barTop, x + w - 1, y + h - 1, t.fieldDisabledFill);
        if (active) {
            if (edge > x + 2) {
                g.fill(x + 2, y + 2, edge, barTop, (0x24 << 24) | (accent & 0xFFFFFF));
                g.fill(x + 1, barTop, edge, y + h - 1, accent);
            }
            g.fill(Math.max(x + 1, edge - 2), y + 1, Math.min(x + w - 1, edge), y + h - 1, 0xFFF2F2F2);
        }

        if (active && isFocused() && Minecraft.getInstance().getLastInputType().isKeyboard()) {
            g.renderOutline(x, y, w, h, t.focusRing);
        }

        Font font = Minecraft.getInstance().font;
        Component label = getMessage();
        int start = x + Math.max(4, (w - font.width(label)) / 2);
        GuiKitTheme.drawClippedText(g, font, label, start, x + w - 4, y + (h - 7) / 2 - 1, active ? LABEL : LABEL_OFF, false);
    }
}
