package io.github.watdafawx.shapewright.mixin;

import io.github.watdafawx.shapewright.client.kit.KitPopovers;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Gui kit popovers (the display cog): drawn above the screen and its tooltips, and forgotten when the screen is rebuilt.
 * Done here, not with each loader's screen events, so NeoForge and Fabric share one path.
 */
@Mixin(Screen.class)
public class MixinKitScreen {

    @Inject(method = "renderWithTooltip", at = @At("TAIL"))
    private void shapewright$kitPopovers(GuiGraphics g, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        KitPopovers.render((Screen) (Object) this, g, mouseX, mouseY, partialTick);
    }

    @Inject(method = "clearWidgets", at = @At("HEAD"))
    private void shapewright$kitForget(CallbackInfo ci) {
        KitPopovers.forget((Screen) (Object) this);
    }
}
