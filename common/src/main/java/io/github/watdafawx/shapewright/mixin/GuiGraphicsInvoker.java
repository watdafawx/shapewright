package io.github.watdafawx.shapewright.mixin;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipPositioner;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.List;

/** Draws a tooltip made of text and pictures; vanilla only offers that for item tooltips. */
@Mixin(GuiGraphics.class)
public interface GuiGraphicsInvoker {
    @Invoker("renderTooltipInternal")
    void shapewright$renderTooltip(Font font, List<ClientTooltipComponent> lines, int mouseX, int mouseY,
            ClientTooltipPositioner positioner);
}
