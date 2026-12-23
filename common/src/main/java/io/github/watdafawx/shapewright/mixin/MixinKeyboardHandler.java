package io.github.watdafawx.shapewright.mixin;

import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import io.github.watdafawx.shapewright.editor.client.EditorSession;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * World editor: its undo and redo keys reach nothing else, so no other mod's undo goes off with them.
 * Also gives an open gui kit popover (the display cog) the keys first, so Esc closes it before the screen.
 */
@Mixin(value = KeyboardHandler.class, priority = 500)
public class MixinKeyboardHandler {

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void shapewright$editorUndo(long window, int key, int scanCode, int action, int modifiers, CallbackInfo ci) {
        if (action != GLFW.GLFW_RELEASE && window == Minecraft.getInstance().getWindow().getWindow()
                && EditorSession.takeUndoKey(key, scanCode)) ci.cancel();
    }

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void shapewright$kitKey(long window, int key, int scanCode, int action, int modifiers, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        Screen s = mc.screen;
        if (s == null || window != mc.getWindow().getWindow() || action == GLFW.GLFW_RELEASE || mc.getOverlay() != null) return;
        if (ShapeKit.POPOVERS.open(s) != null && ShapeKit.POPOVERS.keyPressed(s, key, scanCode, modifiers)) ci.cancel();
    }

    @Inject(method = "charTyped", at = @At("HEAD"), cancellable = true)
    private void shapewright$kitChar(long window, int codePoint, int modifiers, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        Screen s = mc.screen;
        if (s == null || window != mc.getWindow().getWindow() || mc.getOverlay() != null || ShapeKit.POPOVERS.open(s) == null) return;
        if (Character.charCount(codePoint) == 1 && ShapeKit.POPOVERS.charTyped(s, (char) codePoint, modifiers)) ci.cancel();
    }
}
