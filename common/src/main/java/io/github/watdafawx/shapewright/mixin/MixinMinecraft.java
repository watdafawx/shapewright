package io.github.watdafawx.shapewright.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.HitResult;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipeline;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.item.RandomizerToolItem;
import io.github.watdafawx.shapewright.living.client.LivingClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
public class MixinMinecraft {

    /** startUseItem repeats while the button is held; the hammer acts once per press. */
    @Unique private boolean shapewright$hammerUseHeld;

    /** Gui kit: the popovers of the screen that goes away are dropped, and the next screen's own GUI scale is in place before it lays itself out. */
    @Inject(method = "setScreen", at = @At("HEAD"))
    private void shapewright$kitScale(net.minecraft.client.gui.screens.Screen next, CallbackInfo ci) {
        Minecraft mc = (Minecraft) (Object) this;
        // A cog that is still on the screen (a screen that keeps its widgets) registers again when it is next drawn
        if (mc.screen != null) io.github.watdafawx.shapewright.client.kit.ShapeKit.POPOVERS.forget(mc.screen);
        io.github.watdafawx.foxui.KitScale.onOpening(next);
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void shapewright$livingTick(CallbackInfo ci) {
        Minecraft mc = (Minecraft) (Object) this;
        io.github.watdafawx.foxui.KitScale.onTick();
        if (!mc.options.keyUse.isDown()) shapewright$hammerUseHeld = false;
        if (mc.player != null && mc.level != null) LivingClient.tick();
    }

    // Cancel vanilla item use (right-click) when the build pipeline should intercept.
    @Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
    private void onStartUseItem(CallbackInfo ci) {
        Minecraft mc = (Minecraft) (Object) this;
        if (mc.player == null || mc.level == null) return;
        if (LivingClient.isHoldingHammer()) {
            if (!shapewright$hammerUseHeld) {
                shapewright$hammerUseHeld = true;
                LivingClient.onUse();
            }
            ci.cancel();
            return;
        }
        if (!BuildPipelineClient.shouldInterceptPlacing() || BuildPipelineClient.leavesClickToBlock()) return;
        if (mc.player.isShiftKeyDown()
                && mc.player.getMainHandItem().getItem() instanceof RandomizerToolItem) return;
        boolean sequenceActive = BuildPipelineClient.getBuildState() != null;
        if (BuildPipeline.isBuildTriggerItem(mc.player.getMainHandItem()) || sequenceActive
                || BuildPipelineClient.anchorToolWantsClick()) ci.cancel();
    }

    // Cancel vanilla block breaking (left-click on block) when the build pipeline should intercept.
    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void onStartAttack(CallbackInfoReturnable<Boolean> cir) {
        Minecraft mc = (Minecraft) (Object) this;
        if (mc.player == null || mc.level == null) return;
        if (LivingClient.isHoldingHammer()) {
            LivingClient.onAttack();
            cir.setReturnValue(false);
            return;
        }
        if (!BuildPipelineClient.shouldInterceptBreaking()) return;
        boolean sequenceActive = BuildPipelineClient.getBuildState() != null;
        if (!sequenceActive && !BuildPipelineClient.copyWantsLeftClick()
                && !BuildPipeline.isBuildTriggerItem(mc.player.getMainHandItem())) return;
        if (mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.BLOCK) {
            cir.setReturnValue(false);
            cir.cancel();
        }
    }

    // Cancel vanilla hold-to-mine (continueAttack) when the build pipeline should intercept.
    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void onContinueAttack(boolean leftClick, CallbackInfo ci) {
        if (!leftClick) return;
        Minecraft mc = (Minecraft) (Object) this;
        if (mc.player == null || mc.level == null) return;
        if (LivingClient.isHoldingHammer()) {
            ci.cancel();
            return;
        }
        if (!BuildPipelineClient.shouldInterceptBreaking()) return;
        boolean sequenceActive = BuildPipelineClient.getBuildState() != null;
        if (!sequenceActive && !BuildPipelineClient.copyWantsLeftClick()
                && !BuildPipeline.isBuildTriggerItem(mc.player.getMainHandItem())) return;
        if (mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.BLOCK) {
            ci.cancel();
        }
    }
}
