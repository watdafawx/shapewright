package io.github.watdafawx.shapewright.mixin;

import io.github.watdafawx.shapewright.editor.client.EditorSession;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** World editor: its undo and redo keys reach nothing else, so no other mod's undo goes off with them. */
@Mixin(value = KeyboardHandler.class, priority = 500)
public class MixinKeyboardHandler {

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void shapewright$editorUndo(long window, int key, int scanCode, int action, int modifiers, CallbackInfo ci) {
        if (action != GLFW.GLFW_RELEASE && window == Minecraft.getInstance().getWindow().getWindow()
                && EditorSession.takeUndoKey(key, scanCode)) ci.cancel();
    }
}
