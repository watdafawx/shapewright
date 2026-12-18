package io.github.watdafawx.shapewright.mixin;

import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.HitResult;
import io.github.watdafawx.foxui.KitBackdrop;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipeline;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.buildmode.BuildModeEnum;
import io.github.watdafawx.shapewright.buildmode.BuildModes;
import io.github.watdafawx.shapewright.client.kit.KitWorld;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.PostChain;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Extends the crosshair raytrace ({@code hitResult}) to the effective build reach
 * when a build mode is active, so that pick-block (middle-click) and the block highlight
 * work at extended range. Also lends the game's menu blur to the gui kit ({@link KitWorld}).
 */
@Mixin(GameRenderer.class)
public class MixinGameRenderer implements KitWorld.Blur {

    @Shadow @Final Minecraft minecraft;
    @Shadow @Nullable private PostChain blurEffect;

    /** Gui kit: Frosted Glass blurs the world once per frame. */
    @Inject(method = "render", at = @At("HEAD"))
    private void shapewright$newFrame(DeltaTracker deltaTracker, boolean renderLevel, CallbackInfo ci) {
        KitBackdrop.beginFrame();
    }

    @Override
    public void shapewright$blurWorld(GuiGraphics g, float partialTick) {
        KitBackdrop.blur(g, blurEffect, partialTick);
    }

    @Inject(method = "pick(F)V", at = @At("TAIL"))
    private void onPick(float partialTicks, CallbackInfo ci) {
        if (minecraft.player == null || minecraft.level == null) return;
        if (BuildModes.CLIENT.getBuildMode() == BuildModeEnum.DISABLED) return;

        // Extend reach for build trigger items, empty hand (breaking/pick block), or mid-sequence.
        if (!minecraft.player.getMainHandItem().isEmpty()
                && !BuildPipeline.isBuildTriggerItem(minecraft.player.getMainHandItem())
                && BuildPipelineClient.getBuildState() == null) return;

        // Only extend if the vanilla pick didn't find a block.
        if (minecraft.hitResult != null && minecraft.hitResult.getType() == HitResult.Type.BLOCK) return;

        net.minecraft.world.phys.Vec3 start = minecraft.player.getEyePosition(partialTicks);
        net.minecraft.world.phys.Vec3 end = start.add(minecraft.player.getViewVector(partialTicks).scale(ServerConfig.INSTANCE.getReach(minecraft.player)));
        net.minecraft.world.level.ClipContext ctx = new net.minecraft.world.level.ClipContext(
                start, end, net.minecraft.world.level.ClipContext.Block.OUTLINE,
                net.minecraft.world.level.ClipContext.Fluid.NONE, minecraft.player);
        net.minecraft.world.phys.BlockHitResult hit = minecraft.level.clip(ctx);
        if (hit.getType() == HitResult.Type.BLOCK) {
            minecraft.hitResult = hit;
            minecraft.crosshairPickEntity = null;
        }
    }
}
