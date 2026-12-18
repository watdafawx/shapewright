package io.github.watdafawx.shapewright.mixin;

import io.github.watdafawx.shapewright.client.kit.KitWorld;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Gui kit: no HUD or hotbar behind a kit screen. At the head, so the loaders' own HUD events are skipped with it. */
@Mixin(Gui.class)
public class MixinGui {

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void shapewright$noHudBehindKit(GuiGraphics g, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (KitWorld.hidesHud(Minecraft.getInstance().screen)) ci.cancel();
    }
}
