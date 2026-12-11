package io.github.watdafawx.shapewright.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import io.github.watdafawx.shapewright.buildmode.BuildModeEnum;
import io.github.watdafawx.shapewright.buildmode.BuildModes;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.clipboard.Clip;
import io.github.watdafawx.shapewright.clipboard.ClipboardClient;
import io.github.watdafawx.shapewright.living.client.LivingClient;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.joml.Vector3f;

/**
 * The Copy mode's outlines: the box being picked, and the place a held copy came from (red when pasting
 * will take it away). The copy itself is drawn like any anchored preview.
 */
final class ClipboardRenderer {

    private static final Vector3f TEAL = new Vector3f(0.2f, 0.9f, 0.9f);
    private static final Vector3f RED = new Vector3f(1f, 0.25f, 0.2f);

    private static final BlockPreviewRenderer.Buf BOX = new BlockPreviewRenderer.Buf();
    private static BlockPos boxSize;

    private ClipboardRenderer() {}

    static void render(PoseStack poseStack, double camX, double camY, double camZ) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        if (BuildPipelineClient.isCopyAnchored()) {
            ClipboardClient.Box source = ClipboardClient.getSource();
            var blocks = BuildPipelineClient.getAnchorBlocks();
            if (source == null || blocks == null) return;
            boolean cut = ClipboardClient.isCut();
            // While a plain copy still lies on its original, one outline is enough
            if (cut || !source.min().equals(blocks.firstPos)) {
                draw(poseStack, source, cut ? RED : TEAL, camX, camY, camZ);
            }
        } else if (!BuildPipelineClient.previewLocked && BuildModes.CLIENT.getBuildMode() == BuildModeEnum.COPY
                && !LivingClient.isHoldingHammer()) {
            ClipboardClient.Box box = ClipboardClient.selection();
            if (box == null) return;
            boolean fits = Clip.fits(box.min(), box.max());
            if (fits) draw(poseStack, box, TEAL, camX, camY, camZ);
            else draw(poseStack, new ClipboardClient.Box(box.min(), box.min()), RED, camX, camY, camZ);
        }
    }

    private static void draw(PoseStack poseStack, ClipboardClient.Box box, Vector3f color,
                             double camX, double camY, double camZ) {
        BlockPos size = box.max().subtract(box.min());
        if (!size.equals(boxSize)) {
            boxSize = size;
            BOX.set(BlockPreviewRenderer.edgeMesh(BlockPreviewRenderer.boxEdges(BlockPos.ZERO, size), 0, 0, 0));
        }
        try {
            BlockPreviewRenderer.drawBuffer(BOX, BlockPreviewRenderer.OUTLINE_TEXTURE,
                    BlockPreviewRenderer.viewAt(poseStack, box.min(), camX, camY, camZ), color.x, color.y, color.z);
        } finally {
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        }
    }
}
