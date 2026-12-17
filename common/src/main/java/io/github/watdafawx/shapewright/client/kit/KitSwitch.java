package io.github.watdafawx.shapewright.client.kit;

import java.util.function.Consumer;
import java.util.function.Supplier;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

/**
 * AE2's 22x12 sliding switch (the "checkbox" sprites in AE2's {@code checkbox.png}) with an optional label to its right.
 * Click, Space/Enter on focus, or {@link #setOn} flips it. Falls back to an original bevelled switch off AE2.
 */
public class KitSwitch extends AbstractButton {
    public static final int W = 22;
    public static final int H = 12;

    private final Supplier<GuiKitTheme> themeSupplier;
    private final Component label;
    private final Consumer<Boolean> onToggle;
    private boolean on;

    public KitSwitch(Supplier<GuiKitTheme> themeSupplier, int x, int y, Component label, boolean on, Consumer<Boolean> onToggle) {
        super(x, y, W + (label.getString().isEmpty() ? 0 : 4 + Minecraft.getInstance().font.width(label)), H, label);
        this.themeSupplier = themeSupplier;
        this.label = label;
        this.on = on;
        this.onToggle = onToggle;
    }

    public boolean isOn() {
        return on;
    }

    /** Sets the state without calling the toggle listener (for syncing from the model). */
    public void setOn(boolean on) {
        this.on = on;
    }

    @Override
    public void onPress() {
        on = !on;
        onToggle.accept(on);
    }

    @Override
    protected void renderWidget(GuiGraphics gg, int mouseX, int mouseY, float partialTick) {
        GuiKitTheme t = themeSupplier.get();
        int x = getX();
        int y = getY() + (height - H) / 2;
        boolean hot = active && (isHovered() || (isFocused() && Minecraft.getInstance().getLastInputType().isKeyboard()));

        paint(gg, t, x, y, on, hot, active);

        if (!label.getString().isEmpty()) {
            int color = active ? t.text : t.muted;
            GuiKitTheme.drawClippedText(gg, Minecraft.getInstance().font, label, x + W + 4, getX() + width, getY() + (height - 7) / 2, color, false);
        }
    }

    /** Draws the 22x12 switch at {@code (x, y)}; the owo screens draw theirs through this too. */
    public static void paint(GuiGraphics gg, GuiKitTheme t, int x, int y, boolean on, boolean hot, boolean active) {
        if (t.skin == GuiKitTheme.Skin.AE2_TEXTURES)
            gg.blit(KitSprites.CHECKBOX, x, y, W, H, hot ? 22 : 0, on ? 40 : 28, W, H, 64, 64);
        else
            drawProcedural(gg, t, x, y, on, hot);
        if (!active)
            gg.fill(x, y, x + W, y + H, (0x80 << 24) | (t.panelBg & 0xFFFFFF));
    }

    private static void drawProcedural(GuiGraphics gg, GuiKitTheme t, int x, int y, boolean on, boolean hot) {
        int outer = t.dark ? 0xFF0E1016 : 0xFF3C3E50;
        int track = on ? (t.dark ? 0xFF6AB4F0 : 0xFF9ED2FF) : (t.dark ? 0xFF1B1E28 : 0xFF6C718A);
        gg.fill(x, y, x + W, y + H, hot ? t.focusRing : outer);
        gg.fill(x + 1, y + 1, x + W - 1, y + H - 1, track);
        if (on)
            gg.fill(x + 6, y + 3, x + 7, y + 9, 0xFF2C5A8C);
        else
            gg.renderOutline(x + 14, y + 4, 4, 4, t.dark ? 0xFF3A4054 : 0xFF4F5368);

        int kx = on ? x + 11 : x + 1;
        int hi = t.dark ? 0xFF5B6175 : 0xFFF4F5F8;
        int sh = t.dark ? 0xFF181B24 : 0xFF6B7088;
        gg.fill(kx, y + 1, kx + 10, y + H - 1, outer);
        gg.fill(kx + 1, y + 2, kx + 9, y + H - 2, t.btnBg);
        gg.fill(kx + 1, y + 2, kx + 9, y + 3, hi);
        gg.fill(kx + 1, y + 2, kx + 2, y + H - 2, hi);
        gg.fill(kx + 1, y + H - 3, kx + 9, y + H - 2, sh);
        gg.fill(kx + 8, y + 2, kx + 9, y + H - 2, sh);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        defaultButtonNarrationText(output);
    }
}
