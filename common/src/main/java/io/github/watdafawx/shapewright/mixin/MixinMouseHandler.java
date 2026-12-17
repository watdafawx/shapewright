package io.github.watdafawx.shapewright.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.screens.Screen;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.client.kit.KitPopovers;
import io.github.watdafawx.shapewright.living.client.LivingClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Anchor toolbar: menu key + scroll picks a tool, Ctrl+scroll uses it, while a preview is anchored in the world.
 * Also feeds an open gui kit popover (the display cog) its mouse input before the screen sees it.
 */
@Mixin(MouseHandler.class)
public class MixinMouseHandler {

    @Shadow private double xpos;
    @Shadow private double ypos;
    @Shadow private int activeButton;
    @Shadow private double mousePressedTime;
    @Shadow private double accumulatedDX;
    @Shadow private double accumulatedDY;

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

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void shapewright$kitScroll(long window, double xOffset, double yOffset, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        Screen s = mc.screen;
        if (s == null || window != mc.getWindow().getWindow() || mc.getOverlay() != null || KitPopovers.open(s) == null) return;
        double x = shapewright$guiX(mc), y = shapewright$guiY(mc);
        if (KitPopovers.mouseScrolled(s, x, y, xOffset, yOffset)) ci.cancel();
    }

    @Inject(method = "onPress", at = @At("HEAD"), cancellable = true)
    private void shapewright$kitPress(long window, int button, int action, int modifiers, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        Screen s = mc.screen;
        if (s == null || window != mc.getWindow().getWindow() || mc.getOverlay() != null || KitPopovers.open(s) == null) return;
        double x = shapewright$guiX(mc), y = shapewright$guiY(mc);
        if (action == 1) {
            if (KitPopovers.mouseClicked(s, x, y, button)) ci.cancel();
        } else if (KitPopovers.mouseReleased(s, x, y, button)) {
            // The press that began this was seen by vanilla (it opened the popover) or by us; either way it ends here.
            this.activeButton = -1;
            ci.cancel();
        }
    }

    @Inject(method = "handleAccumulatedMovement", at = @At("HEAD"))
    private void shapewright$kitDrag(CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        Screen s = mc.screen;
        if (s == null || mc.getOverlay() != null || !mc.isWindowActive() || KitPopovers.open(s) == null) return;
        if (this.activeButton == -1 || this.mousePressedTime <= 0.0 || (this.accumulatedDX == 0.0 && this.accumulatedDY == 0.0)) return;
        double sw = (double) mc.getWindow().getGuiScaledWidth() / (double) mc.getWindow().getScreenWidth();
        double sh = (double) mc.getWindow().getGuiScaledHeight() / (double) mc.getWindow().getScreenHeight();
        KitPopovers.mouseDragged(s, this.xpos * sw, this.ypos * sh, this.activeButton, this.accumulatedDX * sw, this.accumulatedDY * sh);
    }

    private double shapewright$guiX(Minecraft mc) {
        return this.xpos * (double) mc.getWindow().getGuiScaledWidth() / (double) mc.getWindow().getScreenWidth();
    }

    private double shapewright$guiY(Minecraft mc) {
        return this.ypos * (double) mc.getWindow().getGuiScaledHeight() / (double) mc.getWindow().getScreenHeight();
    }
}
