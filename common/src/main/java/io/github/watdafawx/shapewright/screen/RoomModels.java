package io.github.watdafawx.shapewright.screen;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.watdafawx.shapewright.render.BlockModels;
import io.github.watdafawx.shapewright.render.PreviewLevel;
import io.wispforest.owo.ui.core.OwoUIDrawContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/** Draws a handful of blocks in a screen from their real models, lit like items and connected to each other. */
final class RoomModels {

    private RoomModels() {}

    /** Draws the blocks at their positions under the current pose: see-through ones last, so the rest shows behind them. */
    static void draw(OwoUIDrawContext g, Map<BlockPos, BlockState> blocks) {
        Minecraft mc = Minecraft.getInstance();
        PreviewLevel level = new PreviewLevel(mc.level, blocks::get);
        Map<BlockState, float[]> tints = new HashMap<>();
        for (boolean seeThrough : new boolean[]{false, true}) {
            VertexConsumer buffer = g.bufferSource().getBuffer(seeThrough ? Sheets.translucentCullBlockSheet() : Sheets.cutoutBlockSheet());
            blocks.forEach((pos, state) -> {
                if (seeThrough != (ItemBlockRenderTypes.getChunkRenderType(state) == RenderType.translucent())) return;
                PoseStack pose = g.pose();
                pose.pushPose();
                pose.translate(pos.getX(), pos.getY(), pos.getZ());
                float[] tint = tints.computeIfAbsent(state, st -> tint(mc, st));
                for (Direction side : Direction.values()) {
                    if (Block.shouldRenderFace(state, level, pos, side, pos.relative(side))) quads(pose.last(), buffer, state, pos, level, side, tint);
                }
                quads(pose.last(), buffer, state, pos, level, null, tint);
                pose.popPose();
            });
            g.flush();
        }
    }

    private static void quads(PoseStack.Pose pose, VertexConsumer buffer, BlockState state, BlockPos pos, PreviewLevel level,
                              @Nullable Direction side, float[] tint) {
        for (BakedQuad q : BlockModels.INSTANCE.quads(state, pos, level, side)) {
            boolean t = q.isTinted();
            buffer.putBulkData(pose, q, t ? tint[0] : 1, t ? tint[1] : 1, t ? tint[2] : 1, 1, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
        }
    }

    /** Grass, leaves and similar blocks are grey until tinted; use their default tint. */
    private static float[] tint(Minecraft mc, BlockState state) {
        int color = -1;
        try {
            color = mc.getBlockColors().getColor(state, null, null, 0);
        } catch (RuntimeException ignored) {
            // Tint needs a level
        }
        if (color == -1) return new float[]{1, 1, 1};
        return new float[]{((color >> 16) & 0xFF) / 255f, ((color >> 8) & 0xFF) / 255f, (color & 0xFF) / 255f};
    }
}
