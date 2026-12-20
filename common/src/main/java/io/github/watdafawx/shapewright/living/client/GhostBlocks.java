package io.github.watdafawx.shapewright.living.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.watdafawx.shapewright.render.BlockModels;
import io.github.watdafawx.shapewright.render.PreviewLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Textured ghost blocks of a preview, uploaded to the GPU once per shape and then only redrawn (same approach as the
 * main preview's {@code GhostMesh}). Positions are relative to {@link #origin}.
 */
final class GhostBlocks {

    /** More than this many blocks are left out of a ghost; the outline still shows the shape. */
    static final int LIMIT = 6000;

    final BlockPos origin;
    final int count;
    private final Map<RenderType, VertexBuffer> layers = new LinkedHashMap<>();

    private GhostBlocks(BlockPos origin, int count) {
        this.origin = origin;
        this.count = count;
    }

    static @Nullable GhostBlocks build(ClientLevel level, Map<BlockPos, BlockState> blocks) {
        if (blocks.isEmpty()) return null;
        BlockPos origin = blocks.keySet().iterator().next();
        GhostBlocks mesh = new GhostBlocks(origin, blocks.size());
        PreviewLevel layout = new PreviewLevel(level, blocks::get);
        Map<RenderType, List<BlockPos>> byLayer = new LinkedHashMap<>();
        int n = 0;
        for (var e : blocks.entrySet()) {
            if (n++ >= LIMIT) break;
            BlockState state = e.getValue();
            if (state.getRenderShape() != RenderShape.MODEL) continue;
            for (RenderType layer : BlockModels.INSTANCE.layers(state, e.getKey(), layout)) {
                byLayer.computeIfAbsent(layer, k -> new ArrayList<>()).add(e.getKey());
            }
        }
        byLayer.forEach((layer, list) -> upload(mesh, layer, layout, list));
        return mesh;
    }

    private static void upload(GhostBlocks mesh, RenderType layer, PreviewLevel layout, List<BlockPos> positions) {
        BufferBuilder buffer = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
        PoseStack pose = new PoseStack();
        RandomSource random = RandomSource.create();
        BlockPos o = mesh.origin;
        ModelBlockRenderer.enableCaching();
        try {
            for (BlockPos pos : positions) {
                BlockState state = layout.getBlockState(pos);
                try {
                    pose.pushPose();
                    pose.translate(pos.getX() - o.getX() + 0.5f, pos.getY() - o.getY() + 0.5f, pos.getZ() - o.getZ() + 0.5f);
                    // A hair larger than a block so the ghost wins over a real block in the same place
                    pose.scale(1.004f, 1.004f, 1.004f);
                    pose.translate(-0.5f, -0.5f, -0.5f);
                    BlockModels.INSTANCE.render(state, pos, layout, pose, buffer, true, random, layer);
                } catch (RuntimeException e) {
                    // A block that needs the real world to draw itself is left out
                } finally {
                    pose.popPose();
                }
            }
        } finally {
            ModelBlockRenderer.clearCache();
        }
        MeshData data = buffer.build();
        if (data == null) return;
        VertexBuffer vb = new VertexBuffer(VertexBuffer.Usage.STATIC);
        vb.bind();
        vb.upload(data);
        VertexBuffer.unbind();
        mesh.layers.put(layer, vb);
    }

    /**
     * @param view model-view matrix with {@link #origin} already in place
     */
    void draw(Matrix4f view, float r, float g, float b, float a) {
        float fogStart = RenderSystem.getShaderFogStart(), fogEnd = RenderSystem.getShaderFogEnd();
        RenderSystem.setShaderFogStart(Float.MAX_VALUE);
        RenderSystem.setShaderFogEnd(Float.MAX_VALUE);
        try {
            List<Map.Entry<RenderType, VertexBuffer>> order = new ArrayList<>(layers.entrySet());
            order.sort(Comparator.comparingInt(e -> isSeeThrough(e.getKey()) ? 1 : 0));
            for (var e : order) {
                RenderType layer = e.getKey();
                RenderType setup = isSeeThrough(layer) ? RenderType.cutout()
                        : layer == RenderType.solid() ? RenderType.cutoutMipped() : layer;
                setup.setupRenderState();
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.setShaderColor(r, g, b, a);
                VertexBuffer vb = e.getValue();
                vb.bind();
                vb.drawWithShader(view, RenderSystem.getProjectionMatrix(), RenderSystem.getShader());
                VertexBuffer.unbind();
                RenderSystem.disableBlend();
                setup.clearRenderState();
            }
        } finally {
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        }
    }

    private static boolean isSeeThrough(RenderType layer) {
        return layer == RenderType.translucent() || layer == RenderType.tripwire();
    }

    void close() {
        layers.values().forEach(VertexBuffer::close);
        layers.clear();
    }
}
