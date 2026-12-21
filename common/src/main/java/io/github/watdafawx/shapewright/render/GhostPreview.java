package io.github.watdafawx.shapewright.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import io.github.watdafawx.shapewright.config.ClientConfig;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.List;

/**
 * A ghost preview of a prepared {@link BigGhost.Model} that something other than the anchored preview owns (the Drone
 * Station's schematic): the same blocks, outlined faces, box, glide and swing as Shapewright's own big preview. The
 * model is relative to an origin that may move every frame; moving it costs nothing, a new model (a turn) rebuilds.
 * Client only; {@link #close()} frees the GPU buffers.
 */
public final class GhostPreview {

    private record MeshKey(BigGhost.Model model, float size, Object level, Object stone) {}

    private final PreviewMotion motion = new PreviewMotion(true);
    private final PreviewMotion targetMotion = new PreviewMotion(false);
    private final BlockPreviewRenderer.Buf box = new BlockPreviewRenderer.Buf();
    private final BlockPreviewRenderer.Buf absent = new BlockPreviewRenderer.Buf();
    private @Nullable BigGhost.Model model;
    private @Nullable BigGhostMesh mesh;
    private @Nullable MeshKey meshKey;
    private @Nullable BigGhost.Model boxOf;

    public @Nullable BigGhost.Model model() {
        return model;
    }

    /**
     * Shows another model from now on, keeping the motion. {@code quarterTurns} (clockwise) swings it round from how the
     * old one stood, the way the anchored preview turns.
     */
    public void setModel(BigGhost.Model next, int quarterTurns) {
        if (next == model) return;
        model = next;
        if (quarterTurns != 0) motion.turnBy(quarterTurns);
    }

    /**
     * Draws the preview with its blocks relative to {@code origin}; it glides there from where it was last drawn.
     * Call from the world render after entities, like Shapewright's own preview.
     */
    public void render(PoseStack poseStack, MultiBufferSource.BufferSource buffers, double camX, double camY, double camZ,
                       BlockPos origin, float red, float green, float blue) {
        render(poseStack, buffers, camX, camY, camZ, origin, red, green, blue, 1f);
    }

    private boolean hideBuilt;

    /** Leave out ghost blocks whose block already stands in the world (a build going up); off shows them all. */
    public void setHideBuilt(boolean hide) {
        hideBuilt = hide;
    }

    /**
     * As above, with the ghost blocks scaled by {@code sizeScale} on top of the player's preview size: below 1 keeps them
     * inside real blocks already standing there (a build in progress), so those hide them instead of flickering.
     */
    public void render(PoseStack poseStack, MultiBufferSource.BufferSource buffers, double camX, double camY, double camZ,
                       BlockPos origin, float red, float green, float blue, float sizeScale) {
        render(poseStack, buffers, camX, camY, camZ, origin, red, green, blue, sizeScale,
                ClientConfig.INSTANCE.getPreviewBlockTransparency());
    }

    /** As above, with an explicit {@code opacity} (0.10 – 1.0) instead of the global preview transparency. */
    public void render(PoseStack poseStack, MultiBufferSource.BufferSource buffers, double camX, double camY, double camZ,
                       BlockPos origin, float red, float green, float blue, float sizeScale, float opacity) {
        BigGhost.Model m = model;
        Minecraft mc = Minecraft.getInstance();
        if (m == null || mc.level == null) return;
        if (boxOf != m) {
            boxOf = m;
            box.set(BlockPreviewRenderer.edgeMesh(BlockPreviewRenderer.boxEdges(m.min(), m.max()), 0, 0, 0));
            absent.set(BlockPreviewRenderer.absentMesh(m));
        }
        float size = Math.min(ClientConfig.INSTANCE.getPreviewBlockSize(), sizeScale);
        MeshKey key = new MeshKey(m, size, mc.level, mc.getBlockRenderer().getBlockModel(Blocks.STONE.defaultBlockState()));
        if (mesh == null || !key.equals(meshKey)) {
            if (mesh != null) mesh.close();
            meshKey = key;
            mesh = new BigGhostMesh(mc.level, origin, m, size,
                    new double[]{camX - origin.getX(), camY - origin.getY(), camZ - origin.getZ()},
                    ClientConfig.INSTANCE.getMaxBlockPreviews());
        }

        mesh.hideBuilt(hideBuilt);

        BlockPos min = origin.offset(m.min()), max = origin.offset(m.max());
        poseStack.pushPose();
        motion.apply(poseStack, BlockPreviewRenderer.middle(min, max), true, new Vec3(camX, camY, camZ), Util.getMillis());
        Matrix4f view = BlockPreviewRenderer.viewAt(poseStack, origin, camX, camY, camZ);
        float fogStart = RenderSystem.getShaderFogStart();
        float fogEnd = RenderSystem.getShaderFogEnd();
        RenderSystem.setShaderFogStart(Math.max(fogStart, 1024f));
        RenderSystem.setShaderFogEnd(Math.max(fogEnd, 2048f));
        try {
            float alpha = Math.clamp(opacity, 0.10f, 1.0f);
            List<BlockPreviewRenderer.Buf> standIns = mesh.draw(view, alpha, origin, camX, camY, camZ);
            BlockPreviewRenderer.drawSpecials(poseStack, buffers, camX, camY, camZ, origin, mesh.specials(), alpha);
            RenderSystem.depthMask(false);
            for (BlockPreviewRenderer.Buf standIn : standIns) {
                BlockPreviewRenderer.drawBuffer(standIn, BlockPreviewRenderer.CHECKERBOARD_TEXTURE, view, 1f, 1f, 1f);
            }
            BlockPreviewRenderer.drawBuffer(absent, BlockPreviewRenderer.MISSING_TEXTURE, view, 1f, 1f, 1f);
            RenderSystem.depthMask(true);
            BlockPreviewRenderer.drawBuffer(box, BlockPreviewRenderer.OUTLINE_TEXTURE, view, red, green, blue);
        } catch (RuntimeException e) {
            RenderSystem.depthMask(true);
        } finally {
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        }
        poseStack.popPose();
    }

    /** Just the box, at another origin (where a move would put it). */
    public void renderBox(PoseStack poseStack, double camX, double camY, double camZ, BlockPos origin,
                          float red, float green, float blue) {
        BigGhost.Model m = model;
        if (m == null || box.vb == null) return;
        BlockPos min = origin.offset(m.min()), max = origin.offset(m.max());
        poseStack.pushPose();
        targetMotion.apply(poseStack, BlockPreviewRenderer.middle(min, max), true, new Vec3(camX, camY, camZ), Util.getMillis());
        try {
            BlockPreviewRenderer.drawBuffer(box, BlockPreviewRenderer.OUTLINE_TEXTURE,
                    BlockPreviewRenderer.viewAt(poseStack, origin, camX, camY, camZ), red, green, blue);
        } finally {
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        }
        poseStack.popPose();
    }

    /** Blocks drawn last frame and blocks it has, or null before the first frame. */
    public int @Nullable [] stats() {
        return mesh == null ? null : new int[]{mesh.drawnBlocks(), mesh.totalBlocks(), mesh.done() ? 1 : 0};
    }

    public void close() {
        if (mesh != null) mesh.close();
        mesh = null;
        meshKey = null;
        box.free();
        absent.free();
        boxOf = null;
    }
}
