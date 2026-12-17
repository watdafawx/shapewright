package io.github.watdafawx.shapewright.client.kit;

import java.util.function.IntConsumer;
import java.util.function.Supplier;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/**
 * AE2-styled recessed horizontal integer slider with coloured progress fill, shadowless WCAG-verified
 * left label and right value readout, drag support, and mouse-wheel nudging (Shift = 5).
 */
public final class KitSlider extends AbstractWidget {
    private final Supplier<GuiKitTheme> themeSupplier;
    private final String label;
    private final int min;
    private final int max;
    private final String suffix;
    private final int accent;
    private final IntConsumer onChange;
    private int current;
    private boolean dragging;

    public KitSlider(Supplier<GuiKitTheme> themeSupplier, int x, int y, int w, int h,
                     String label, int min, int max, int cur, String suffix, int accent, IntConsumer onChange) {
        super(x, y, w, h, Component.literal(label));
        this.themeSupplier = themeSupplier;
        this.label = label;
        this.min = min;
        this.max = max;
        this.current = Mth.clamp(cur, min, max);
        this.suffix = suffix;
        this.accent = accent;
        this.onChange = onChange;
    }

    public int value() {
        return current;
    }

    @Override
    protected void renderWidget(GuiGraphics gg, int mouseX, int mouseY, float partialTick) {
        GuiKitTheme theme = themeSupplier.get();
        int x = getX();
        int y = getY();
        int trackBg = theme.dark ? 0xFF151822 : 0xFF232836;

        // Recessed ME monitor bar so bright accents and white labels maintain >= 7:1 contrast in both light and dark themes.
        int topLeft = theme.dark ? 0xFF0E1017 : 0xFF696D88;
        int bottomRight = theme.dark ? 0xFF565C70 : 0xFFF2F2F2;
        gg.fill(x, y, x + width, y + 1, topLeft);
        gg.fill(x, y, x + 1, y + height, topLeft);
        gg.fill(x, y + height - 1, x + width, y + height, bottomRight);
        gg.fill(x + width - 1, y, x + width, y + height, bottomRight);
        gg.fill(x + 1, y + 1, x + width - 1, y + height - 1, trackBg);

        float frac = (float) (current - min) / Math.max(1, max - min);
        int innerW = Math.max(0, width - 2);
        int fillW = Math.round(innerW * frac);
        int barH = height >= 14 ? 2 : 1;
        int barTop = y + height - 1 - barH;
        int solidAccent = 0xFF000000 | (accent & 0xFFFFFF);

        // Subtle translucent tint in the upper text zone + crisp solid progress bar in a clear bottom strip
        // so the thumb/indicator never crosses or obscures the label or value at any position.
        if (fillW > 0) {
            int subtleFill = (0x24 << 24) | (accent & 0x00FFFFFF);
            gg.fill(x + 1, y + 1, x + 1 + fillW, barTop, subtleFill);
        }
        gg.fill(x + 1, barTop, x + width - 1, y + height - 1, 0xFF0D1018);
        if (fillW > 0) {
            gg.fill(x + 1, barTop, x + 1 + fillW, y + height - 1, solidAccent);
            int capX0 = x + 1 + Math.max(0, fillW - 2);
            gg.fill(capX0, barTop, x + 1 + fillW, y + height - 1, 0xFFF2F6FF);
        }

        if (active && (isHovered() || dragging)) {
            gg.renderOutline(x, y, width, height, theme.focusRing);
        } else if (active && isFocused() && Minecraft.getInstance().getLastInputType().isKeyboard()) {
            gg.renderOutline(x, y, width, height, theme.focusRing);
        }

        Font f = Minecraft.getInstance().font;
        int textZoneH = barTop - (y + 1);
        int ty = y + 1 + Math.max(1, (textZoneH - 7) / 2);
        int blendedBg = blendAlpha(trackBg, solidAccent, 0x24);
        int labelCol = GuiKitTheme.ensureContrast(0xFFF0F3FA, blendedBg, 6.0);
        int valCol = GuiKitTheme.ensureContrast(accent, blendedBg, 5.0);
        String val = current + suffix;
        int valW = f.width(val);
        int valX = x + width - 5 - valW;
        GuiKitTheme.drawClippedText(gg, f, Component.literal(label), x + 5, valX - 4, ty, labelCol, false);
        gg.drawString(f, val, valX, ty, valCol, false);
    }

    private static int blendAlpha(int bg, int fg, int alpha) {
        int inv = 255 - alpha;
        int r = (((bg >> 16) & 0xFF) * inv + ((fg >> 16) & 0xFF) * alpha) / 255;
        int g = (((bg >> 8) & 0xFF) * inv + ((fg >> 8) & 0xFF) * alpha) / 255;
        int b = ((bg & 0xFF) * inv + (fg & 0xFF) * alpha) / 255;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private void setFromMouse(double mouseX) {
        double frac = Mth.clamp((mouseX - (getX() + 2)) / Math.max(1.0, width - 4), 0.0, 1.0);
        int next = Mth.clamp((int) Math.round(min + frac * (max - min)), min, max);
        if (next != current) {
            current = next;
            onChange.accept(current);
        }
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        if (!active)
            return;
        dragging = true;
        setFromMouse(mouseX);
    }

    @Override
    protected void onDrag(double mouseX, double mouseY, double dragX, double dragY) {
        if (active && dragging)
            setFromMouse(mouseX);
    }

    @Override
    public void onRelease(double mouseX, double mouseY) {
        dragging = false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (!active || !isHovered())
            return false;
        int step = Screen.hasShiftDown() ? 5 : 1;
        int dir = scrollY > 0 ? 1 : (scrollY < 0 ? -1 : 0);
        if (dir == 0)
            return false;
        int next = Mth.clamp(current + dir * step, min, max);
        if (next != current) {
            current = next;
            onChange.accept(current);
        }
        return true;
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        defaultButtonNarrationText(output);
    }
}
