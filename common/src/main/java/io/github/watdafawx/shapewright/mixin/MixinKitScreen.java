package io.github.watdafawx.shapewright.mixin;

import io.github.watdafawx.shapewright.client.kit.KitWorld;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Gui kit screens: the world behind one is blurred before it draws (Frosted Glass), and its popovers (the display cog) are drawn
 * above the screen and its tooltips, and forgotten when the screen is rebuilt.
 * Done here, not with each loader's screen events, so NeoForge and Fabric share one path.
 */
@Mixin(Screen.class)
public class MixinKitScreen {

    @Inject(method = "renderWithTooltip", at = @At("HEAD"))
    private void shapewright$kitBlur(GuiGraphics g, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        KitWorld.beforeScreen((Screen) (Object) this, g, partialTick);
    }

    /** The world behind a Frosted Glass screen is blurred already: no second, vanilla blur in the same frame. */
    @Inject(method = "renderBlurredBackground", at = @At("HEAD"), cancellable = true)
    private void shapewright$oneBlur(float partialTick, CallbackInfo ci) {
        if (KitWorld.blurs((Screen) (Object) this)) ci.cancel();
    }

    @Inject(method = "renderWithTooltip", at = @At("TAIL"))
    private void shapewright$kitPopovers(GuiGraphics g, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        ShapeKit.POPOVERS.render((Screen) (Object) this, g, mouseX, mouseY, partialTick);
    }

    @Inject(method = "clearWidgets", at = @At("HEAD"))
    private void shapewright$kitForget(CallbackInfo ci) {
        ShapeKit.POPOVERS.forget((Screen) (Object) this);
    }
}
