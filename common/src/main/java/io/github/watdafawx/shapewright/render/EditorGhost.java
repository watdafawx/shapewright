package io.github.watdafawx.shapewright.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Map;
import java.util.Set;

/** The editor's see-through blocks: built once, then drawn wherever they are being carried to. */
public final class EditorGhost implements AutoCloseable {

    private final GhostMesh mesh;

    private EditorGhost(GhostMesh mesh) {
        this.mesh = mesh;
    }

    /** @param blocks by position, kept relative to {@code origin} */
    public static EditorGhost build(ClientLevel level, BlockPos origin, Map<BlockPos, BlockState> blocks) {
        return new EditorGhost(GhostMesh.build(level, origin, blocks, Set.of(), 1f));
    }

    /** Draws it with what was at the origin now at {@code at}. */
    public void draw(PoseStack poseStack, BlockPos at, double camX, double camY, double camZ, float opacity) {
        mesh.draw(BlockPreviewRenderer.viewAt(poseStack, at, camX, camY, camZ), opacity);
        BlockPreviewRenderer.drawSpecials(poseStack, Minecraft.getInstance().renderBuffers().bufferSource(),
                camX, camY, camZ, at, mesh.specials(), opacity);
    }

    @Override
    public void close() {
        mesh.close();
    }
}
