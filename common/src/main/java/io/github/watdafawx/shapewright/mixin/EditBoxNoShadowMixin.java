package io.github.watdafawx.shapewright.mixin;

import io.github.watdafawx.shapewright.client.kit.PlainEditBox;
import net.minecraft.client.gui.components.EditBox;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * {@link PlainEditBox} fields draw their text, hint and suggestion without drop shadow. Vanilla's {@code renderWidget} passes
 * the shadow flag as the last argument of three {@code GuiGraphics#drawString} overloads (formatted text, hint component,
 * suggestion string); every other {@link EditBox} keeps its shadow.
 */
@Mixin(EditBox.class)
public abstract class EditBoxNoShadowMixin {
    @ModifyArg(method = "renderWidget", index = 5, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphics;drawString(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;IIIZ)I"))
    private boolean shapewright$noShadowText(boolean shadow) {
        return shadow && !((Object) this instanceof PlainEditBox);
    }

    @ModifyArg(method = "renderWidget", index = 5, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphics;drawString(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIIZ)I"))
    private boolean shapewright$noShadowHint(boolean shadow) {
        return shadow && !((Object) this instanceof PlainEditBox);
    }

    @ModifyArg(method = "renderWidget", index = 5, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphics;drawString(Lnet/minecraft/client/gui/Font;Ljava/lang/String;IIIZ)I"))
    private boolean shapewright$noShadowSuggestion(boolean shadow) {
        return shadow && !((Object) this instanceof PlainEditBox);
    }
}
