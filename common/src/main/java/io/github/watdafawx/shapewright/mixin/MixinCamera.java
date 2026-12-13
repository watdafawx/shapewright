package io.github.watdafawx.shapewright.mixin;

import io.github.watdafawx.shapewright.editor.client.EditorCamera;
import io.github.watdafawx.shapewright.editor.client.EditorSession;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** While the world editor is open the world is seen from its camera, not from the player. */
@Mixin(Camera.class)
public abstract class MixinCamera {

    @Shadow private boolean detached;

    @Shadow protected abstract void setPosition(Vec3 pos);

    @Shadow protected abstract void setRotation(float yRot, float xRot);

    @Inject(method = "setup", at = @At("TAIL"))
    private void shapewright$editorView(BlockGetter level, Entity entity, boolean thirdPerson, boolean mirrored,
                                        float partialTick, CallbackInfo ci) {
        if (!EditorSession.isOpen()) return;
        EditorCamera camera = EditorSession.camera();
        setRotation(camera.yaw(), camera.pitch());
        setPosition(camera.position());
        // The player is drawn standing where they are, unless the camera is inside their own head
        detached = !entity.getBoundingBox().inflate(0.6).contains(camera.position());
    }
}
