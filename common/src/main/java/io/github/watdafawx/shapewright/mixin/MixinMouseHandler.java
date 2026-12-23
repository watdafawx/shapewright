package io.github.watdafawx.shapewright.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.screens.Screen;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import io.github.watdafawx.shapewright.living.client.LivingClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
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
    @Shadow private double accumulatedDX;
    @Shadow private double accumulatedDY;

    /**
     * The held button whose press a popover took, or -1. That press is cancelled before vanilla notes it in {@code activeButton}, so
     * vanilla sends no drags for it: the popover gets them from here, and the screen gets none.
     */
    @Unique private int shapewright$popoverButton = -1;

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
        if (s == null || window != mc.getWindow().getWindow() || mc.getOverlay() != null || ShapeKit.POPOVERS.open(s) == null) return;
        double x = shapewright$guiX(mc), y = shapewright$guiY(mc);
        if (ShapeKit.POPOVERS.mouseScrolled(s, x, y, xOffset, yOffset)) ci.cancel();
    }

    @Inject(method = "onPress", at = @At("HEAD"), cancellable = true)
    private void shapewright$kitPress(long window, int button, int action, int modifiers, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (window != mc.getWindow().getWindow()) return;
        if (button == shapewright$popoverButton) shapewright$popoverButton = -1;
        Screen s = mc.screen;
        if (s == null || mc.getOverlay() != null) return;
        double x = shapewright$guiX(mc), y = shapewright$guiY(mc);
        if (action == 1) {
            if (ShapeKit.POPOVERS.mouseClicked(s, x, y, button)) {
                shapewright$popoverButton = button;
                ci.cancel();
            }
        } else if (ShapeKit.POPOVERS.mouseReleased(s, x, y, button)) {
            // Asked with no popover open too: the click that closed one ends here. Its press was seen by vanilla (it opened the
            // popover) or by us.
            this.activeButton = -1;
            ci.cancel();
        }
    }

    @Inject(method = "handleAccumulatedMovement", at = @At("HEAD"))
    private void shapewright$kitDrag(CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        Screen s = mc.screen;
        if (s == null || mc.getOverlay() != null || !mc.isWindowActive()) return;
        if (shapewright$popoverButton == -1 || (this.accumulatedDX == 0.0 && this.accumulatedDY == 0.0)) return;
        double sw = (double) mc.getWindow().getGuiScaledWidth() / (double) mc.getWindow().getScreenWidth();
        double sh = (double) mc.getWindow().getGuiScaledHeight() / (double) mc.getWindow().getScreenHeight();
        ShapeKit.POPOVERS.mouseDragged(s, this.xpos * sw, this.ypos * sh, shapewright$popoverButton, this.accumulatedDX * sw, this.accumulatedDY * sh);
    }

    private double shapewright$guiX(Minecraft mc) {
        return this.xpos * (double) mc.getWindow().getGuiScaledWidth() / (double) mc.getWindow().getScreenWidth();
    }

    private double shapewright$guiY(Minecraft mc) {
        return this.ypos * (double) mc.getWindow().getGuiScaledHeight() / (double) mc.getWindow().getScreenHeight();
    }
}
