package io.github.watdafawx.shapewright.living.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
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
        Layout layout = new Layout(level, blocks);
        Map<RenderType, List<BlockPos>> byLayer = new LinkedHashMap<>();
        int n = 0;
        for (var e : blocks.entrySet()) {
            if (n++ >= LIMIT) break;
            BlockState state = e.getValue();
            if (state.getRenderShape() != RenderShape.MODEL) continue;
            byLayer.computeIfAbsent(ItemBlockRenderTypes.getChunkRenderType(state), k -> new ArrayList<>()).add(e.getKey());
        }
        byLayer.forEach((layer, list) -> upload(mesh, layer, layout, list));
        return mesh;
    }

    private static void upload(GhostBlocks mesh, RenderType layer, Layout layout, List<BlockPos> positions) {
        BlockRenderDispatcher dispatcher = Minecraft.getInstance().getBlockRenderer();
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
                    dispatcher.renderBatched(state, pos, layout, pose, buffer, true, random);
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

    /** The ghost's blocks as a little world of their own, fully lit, tinted like the real place. */
    private record Layout(ClientLevel level, Map<BlockPos, BlockState> blocks) implements BlockAndTintGetter {
        @Override
        public BlockState getBlockState(BlockPos pos) {
            return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState());
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override
        public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public float getShade(Direction direction, boolean shade) {
            return level.getShade(direction, shade);
        }

        @Override
        public LevelLightEngine getLightEngine() {
            return level.getLightEngine();
        }

        @Override
        public int getBrightness(LightLayer layer, BlockPos pos) {
            return 15;
        }

        @Override
        public int getRawBrightness(BlockPos pos, int darkening) {
            return 15;
        }

        @Override
        public int getBlockTint(BlockPos pos, ColorResolver resolver) {
            return level.getBlockTint(pos, resolver);
        }

        @Override
        public int getHeight() {
            return level.getHeight();
        }

        @Override
        public int getMinBuildHeight() {
            return level.getMinBuildHeight();
        }
    }
}
