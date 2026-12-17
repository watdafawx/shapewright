package io.github.watdafawx.shapewright.client.kit;

import java.util.function.Supplier;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/**
 * Square-ish button showing one AE2 icon instead of a label. Pass a {@code tooltip} (it is also the narration text), so
 * the icon is never the only thing telling the player what the button does.
 */
public class KitIconButton extends KitButton {
    private final KitSprites.Icon icon;

    public KitIconButton(Supplier<GuiKitTheme> themeSupplier, int x, int y, int size, KitSprites.Icon icon,
                         Component tooltip, OnPress onPress) {
        super(themeSupplier, x, y, size, size, tooltip, false, onPress);
        this.icon = icon;
        setTooltip(Tooltip.create(tooltip));
    }

    @Override
    protected void renderLabel(GuiGraphics gg, int color, int yOff) {
        KitSprites.drawIcon(gg, theme(), icon, getX() + (width - 16) / 2, getY() + (height - 16) / 2 + yOff, color);
    }
}
