package io.github.watdafawx.kitprobe;

import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.KitScaled;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Stands in for another mod's Fox UI screen in {@code KitScreensTest}. It is outside the {@code shapewright} package on purpose.
 * Draws no background, so the screenshot shows whether the HUD is there.
 */
public final class ForeignKitScreen extends Screen implements KitScaled {
    public ForeignKitScreen() {
        super(Component.literal("Another mod's Fox UI screen"));
    }

    @Override
    public KitScaleBinding scaleBinding() {
        return KitScaleBinding.of(() -> 0, v -> {}, (w, h) -> 1, 1);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, title, width / 2, 20, 0xFFFFFFFF);
    }
}
