package io.github.watdafawx.shapewright.client.kit;

import java.util.function.Supplier;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * AE2-styled cycling value button matching {@link KitToggleButton}'s left-label + right-pill grammar
 * with caller-chosen semantic {@link GuiKitTheme.PillColors}.
 */
public class KitValueButton extends KitButton {
    private final Component shortLabel;
    private final Supplier<Component> valueSupplier;
    private final Supplier<GuiKitTheme.PillColors> pillColorsSupplier;
    private int minPillWidth = 48;

    public KitValueButton(Supplier<GuiKitTheme> themeSupplier, int x, int y, int w, int h,
                          Component shortLabel,
                          Supplier<Component> valueSupplier,
                          Supplier<GuiKitTheme.PillColors> pillColorsSupplier,
                          OnPress onPress) {
        super(themeSupplier, x, y, w, h, shortLabel, false, onPress);
        this.shortLabel = shortLabel;
        this.valueSupplier = valueSupplier;
        this.pillColorsSupplier = pillColorsSupplier;
    }

    public KitValueButton setMinPillWidth(int minPillWidth) {
        this.minPillWidth = minPillWidth;
        return this;
    }

    @Override
    protected void renderLabel(GuiGraphics gg, int color, int yOff) {
        GuiKitTheme theme = theme();
        Font font = Minecraft.getInstance().font;
        Component val = valueSupplier.get();
        int maxPillW = Math.max(24, width - Math.min(52, font.width(shortLabel) + 14));
        int pillW = Math.min(maxPillW, Math.max(minPillWidth, font.width(val) + 12));
        int pillH = Math.min(12, Math.max(10, height - 4));
        int pillX = getX() + width - pillW - 6; // same 6 px inset as the label on the left
        int pillY = getY() + (height - pillH) / 2 + yOff;

        int labelX = getX() + 6;
        int labelY = getY() + (height - 7) / 2 + yOff;
        GuiKitTheme.drawClippedText(gg, font, shortLabel, labelX, pillX - 4, labelY, color, theme.btnShadow);

        GuiKitTheme.PillColors colors = !active
                ? GuiKitTheme.PILL_DIS_NEUTRAL
                : pillColorsSupplier.get();

        gg.fill(pillX, pillY, pillX + pillW, pillY + pillH, colors.border());
        gg.fill(pillX + 1, pillY + 1, pillX + pillW - 1, pillY + pillH - 1, colors.bg());
        int vw = font.width(val);
        GuiKitTheme.drawClippedText(gg, font, val,
                pillX + Math.max(4, (pillW - vw) / 2), pillX + pillW - 4,
                pillY + (pillH - 7) / 2, colors.text(), false);
    }
}
