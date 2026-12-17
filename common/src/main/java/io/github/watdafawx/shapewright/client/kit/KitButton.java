package io.github.watdafawx.shapewright.client.kit;

import java.util.function.IntConsumer;
import java.util.function.Supplier;

import org.jetbrains.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/**
 * AE2-styled button with WCAG-verified text contrast, zero drop shadow, keyboard-only focus ring,
 * hover driven by {@link #isHovered()}, optional crosshair icon, optional active/selected/primary accent,
 * and optional scroll-wheel handler.
 */
public class KitButton extends Button {
    protected final Supplier<GuiKitTheme> themeSupplier;
    private final boolean crosshairIcon;
    private boolean selected;
    private boolean primary;
    @Nullable
    private IntConsumer onScroll;

    public KitButton(Supplier<GuiKitTheme> themeSupplier, int x, int y, int w, int h, Component msg, OnPress onPress) {
        this(themeSupplier, x, y, w, h, msg, false, onPress);
    }

    public KitButton(Supplier<GuiKitTheme> themeSupplier, int x, int y, int w, int h, Component msg,
                     boolean crosshairIcon, OnPress onPress) {
        super(x, y, w, h, msg, onPress, DEFAULT_NARRATION);
        this.themeSupplier = themeSupplier;
        this.crosshairIcon = crosshairIcon;
    }

    public KitButton setSelected(boolean selected) {
        this.selected = selected;
        return this;
    }

    public KitButton setPrimary(boolean primary) {
        this.primary = primary;
        return this;
    }

    public KitButton setOnScroll(@Nullable IntConsumer onScroll) {
        this.onScroll = onScroll;
        return this;
    }

    protected GuiKitTheme theme() {
        return themeSupplier.get();
    }

    @Override
    protected void renderWidget(GuiGraphics gg, int mouseX, int mouseY, float partialTick) {
        paintFace(gg, theme(), this, selected, primary);
        GuiKitTheme theme = theme();
        boolean hovered = this.active && this.isHovered();
        int color = !active ? theme.btnDisabledText : (hovered ? theme.btnHoverText : theme.btnText);
        renderLabel(gg, color, theme.buttonTextYOffset(active, hovered));
    }

    /**
     * The button face (bevel, selected or primary accent, keyboard focus ring) of any button-shaped widget, so widgets that
     * cannot extend {@link KitButton} (the owo ones) look exactly the same.
     */
    public static void paintFace(GuiGraphics gg, GuiKitTheme theme, net.minecraft.client.gui.components.AbstractWidget w,
                                 boolean selected, boolean primary) {
        int x = w.getX(), y = w.getY(), width = w.getWidth(), height = w.getHeight();
        boolean hovered = w.active && w.isHovered();
        theme.drawButtonBg(gg, x, y, width, height, w.active, hovered);

        if (w.active && selected) {
            int barCol = theme.dark ? 0xFF7CC0F5 : 0xFF1D62A8;
            gg.fill(x + 2, y + height - 3, x + width - 2, y + height - 1, barCol);
            gg.renderOutline(x, y, width, height, barCol);
        } else if (w.active && primary && !hovered) {
            int accent = theme.dark ? 0xFF4ADE80 : 0xFF167A3A;
            gg.fill(x + 2, y + height - 3, x + width - 2, y + height - 1, accent);
            gg.renderOutline(x, y, width, height, accent);
        }

        if (w.active && w.isFocused() && !hovered && Minecraft.getInstance().getLastInputType().isKeyboard())
            gg.renderOutline(x, y, width, height, theme.focusRing);
    }

    /** A centred label on a button face drawn by {@link #paintFace}: contrast-checked colour, no shadow. */
    public static void paintLabel(GuiGraphics gg, GuiKitTheme theme, net.minecraft.client.gui.components.AbstractWidget w, Component msg) {
        boolean hovered = w.active && w.isHovered();
        int color = !w.active ? theme.btnDisabledText : (hovered ? theme.btnHoverText : theme.btnText);
        int yOff = theme.buttonTextYOffset(w.active, hovered);
        Font font = Minecraft.getInstance().font;
        int startX = w.getX() + Math.max(3, (w.getWidth() - font.width(msg)) / 2);
        GuiKitTheme.drawClippedText(gg, font, msg, startX, w.getX() + w.getWidth() - 3, w.getY() + (w.getHeight() - 7) / 2 + yOff, color, theme.btnShadow);
    }

    protected void renderLabel(GuiGraphics gg, int color, int yOff) {
        GuiKitTheme theme = theme();
        Font font = Minecraft.getInstance().font;
        Component msg = getMessage();
        int textW = font.width(msg);
        int iconW = crosshairIcon ? 10 : 0;
        int totalW = iconW + textW;
        int startX = getX() + Math.max(3, (width - totalW) / 2);
        int textY = getY() + (height - 7) / 2 + yOff;
        if (crosshairIcon)
            drawCrosshair(gg, startX, textY, color);
        GuiKitTheme.drawClippedText(gg, font, msg, startX + iconW, getX() + width - 3, textY, color, theme.btnShadow);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (!active || !isHovered() || onScroll == null)
            return false;
        int dir = scrollY > 0 ? 1 : (scrollY < 0 ? -1 : 0);
        if (dir == 0)
            return false;
        onScroll.accept(dir);
        return true;
    }

    private static void drawCrosshair(GuiGraphics gg, int x, int y, int color) {
        // 7x7 crisp pixel-art target reticle
        gg.fill(x + 3, y, x + 4, y + 2, color);
        gg.fill(x + 3, y + 5, x + 4, y + 7, color);
        gg.fill(x, y + 3, x + 2, y + 4, color);
        gg.fill(x + 5, y + 3, x + 7, y + 4, color);
        gg.fill(x + 1, y + 1, x + 2, y + 2, color);
        gg.fill(x + 5, y + 1, x + 6, y + 2, color);
        gg.fill(x + 1, y + 5, x + 2, y + 6, color);
        gg.fill(x + 5, y + 5, x + 6, y + 6, color);
        gg.fill(x + 3, y + 3, x + 4, y + 4, color);
    }
}
