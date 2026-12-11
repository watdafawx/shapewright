package io.github.watdafawx.shapewright.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.screens.Screen;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.living.client.LivingClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Anchor toolbar: menu key + scroll picks a tool, Ctrl+scroll uses it, while a preview is anchored in the world. */
@Mixin(MouseHandler.class)
public class MixinMouseHandler {

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void shapewright$anchorScroll(long window, double xOffset, double yOffset, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.player == null) return;
        if (LivingClient.isHoldingHammer() && LivingClient.onScroll(yOffset)) {
            ci.cancel();
            return;
        }
        if (BuildPipelineClient.handleAnchorScroll(BuildPipelineClient.isToolMenuHeld(), Screen.hasControlDown(),
                Screen.hasShiftDown(), yOffset)) ci.cancel();
    }
}
