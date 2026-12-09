package io.github.watdafawx.shapewright.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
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
import org.joml.Matrix4f;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A preview's blocks as they would look built: neighbours cull and shade each other the way placed blocks do.
 * Worked out once into buffers on the GPU, then only redrawn, so moving or turning it costs nothing however
 * many blocks there are. Blocks that are drawn by their own renderer (chests, beds, signs) are listed apart.
 * Approach after Create's schematic preview.
 */
final class GhostMesh {

    /** A block that has no ordinary model, at its place relative to the mesh's origin. */
    record Special(BlockPos pos, BlockState state, boolean missing) {}

    private final Map<RenderType, VertexBuffer> normal = new LinkedHashMap<>();
    private final Map<RenderType, VertexBuffer> missing = new LinkedHashMap<>();
    private final List<Special> specials = new ArrayList<>();

    private GhostMesh() {}

    List<Special> specials() {
        return specials;
    }

    /**
     * @param origin  the block everything is stored relative to (drawn wherever {@link #draw} is told)
     * @param blocks  the blocks by world position, which decides tint and model variants
     * @param lacking positions the player has no item for; drawn apart so they can be tinted
     * @param size    block size, 1 being a full block
     */
    static GhostMesh build(ClientLevel level, BlockPos origin, Map<BlockPos, BlockState> blocks,
                           Set<BlockPos> lacking, float size) {
        return build(level, origin, blocks, null, lacking, size);
    }

    /**
     * As above, but drawing only {@code only} of the blocks (the rest still count as neighbours, for culling and
     * shading). Null draws all of them.
     */
    static GhostMesh build(ClientLevel level, BlockPos origin, Map<BlockPos, BlockState> blocks,
                           @Nullable Collection<BlockPos> only, Set<BlockPos> lacking, float size) {
        GhostMesh mesh = new GhostMesh();
        Layout layout = new Layout(level, blocks, size >= 1);
        Map<RenderType, List<BlockPos>> byLayer = new LinkedHashMap<>(), lackingByLayer = new LinkedHashMap<>();
        for (BlockPos pos : only != null ? only : blocks.keySet()) {
            BlockState state = blocks.get(pos);
            if (state == null) continue;
            boolean isMissing = lacking.contains(pos);
            var target = isMissing ? lackingByLayer : byLayer;
            if (state.getRenderShape() == RenderShape.MODEL) {
                target.computeIfAbsent(ItemBlockRenderTypes.getChunkRenderType(state), k -> new ArrayList<>()).add(pos);
            } else if (state.getRenderShape() == RenderShape.ENTITYBLOCK_ANIMATED) {
                mesh.specials.add(new Special(pos.subtract(origin), state, isMissing));
            }
            if (!state.getFluidState().isEmpty()) {
                RenderType fluidLayer = ItemBlockRenderTypes.getRenderLayer(state.getFluidState());
                List<BlockPos> list = target.computeIfAbsent(fluidLayer, k -> new ArrayList<>());
                if (list.isEmpty() || list.getLast() != pos) list.add(pos);
            }
        }
        byLayer.forEach((layer, list) -> upload(mesh.normal, layer, layout, origin, list, size));
        lackingByLayer.forEach((layer, list) -> upload(mesh.missing, layer, layout, origin, list, size));
        return mesh;
    }

    private static void upload(Map<RenderType, VertexBuffer> into, RenderType layer, Layout layout, BlockPos origin,
                               List<BlockPos> positions, float size) {
        BlockRenderDispatcher blocks = Minecraft.getInstance().getBlockRenderer();
        BufferBuilder buffer = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
        PoseStack pose = new PoseStack();
        RandomSource random = RandomSource.create();
        // A hair larger than a block, so a preview over existing blocks does not flicker against them
        float scale = size >= 1 ? 1.002f : size;
        ModelBlockRenderer.enableCaching();
        try {
            for (BlockPos pos : positions) {
                BlockState state = layout.getBlockState(pos);
                try {
                    if (state.getRenderShape() == RenderShape.MODEL && ItemBlockRenderTypes.getChunkRenderType(state) == layer) {
                        pose.pushPose();
                        pose.translate(pos.getX() - origin.getX() + 0.5f, pos.getY() - origin.getY() + 0.5f,
                                pos.getZ() - origin.getZ() + 0.5f);
                        pose.scale(scale, scale, scale);
                        pose.translate(-0.5f, -0.5f, -0.5f);
                        blocks.renderBatched(state, pos, layout, pose, buffer, layout.culls(), random);
                        pose.popPose();
                    }
                    FluidState fluid = state.getFluidState();
                    if (!fluid.isEmpty() && ItemBlockRenderTypes.getRenderLayer(fluid) == layer) {
                        // The liquid renderer writes positions within a chunk section, as when meshing one
                        blocks.renderLiquid(pos, layout, new Shifted(buffer,
                                (pos.getX() & ~15) - origin.getX(), (pos.getY() & ~15) - origin.getY(),
                                (pos.getZ() & ~15) - origin.getZ()), state, fluid);
                    }
                } catch (RuntimeException e) {
                    // A block that needs the real world to draw itself is left out of the preview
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
        into.put(layer, vb);
    }

    /**
     * @param view    model-view matrix with the mesh's origin already in place
     * @param opacity 1 is solid
     */
    void draw(Matrix4f view, float opacity) {
        // The block shaders measure fog from the vertex position, which here is not relative to the camera
        float fogStart = RenderSystem.getShaderFogStart();
        float fogEnd = RenderSystem.getShaderFogEnd();
        RenderSystem.setShaderFogStart(Float.MAX_VALUE);
        RenderSystem.setShaderFogEnd(Float.MAX_VALUE);
        try {
            normal.forEach((layer, vb) -> drawLayer(layer, List.of(vb), view, 1f, 1f, 1f, opacity));
            missing.forEach((layer, vb) -> drawLayer(layer, List.of(vb), view, 1f, 0.35f, 0.35f, opacity));
        } finally {
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        }
    }

    /** Draws several meshes together, a layer at a time (the see-through layers last, over the solid ones). */
    static void drawMany(List<GhostMesh> meshes, Matrix4f view, float opacity) {
        Map<RenderType, List<VertexBuffer>> byLayer = new LinkedHashMap<>();
        for (GhostMesh mesh : meshes) mesh.normal.forEach((layer, vb) -> byLayer.computeIfAbsent(layer, k -> new ArrayList<>()).add(vb));
        float fogStart = RenderSystem.getShaderFogStart();
        float fogEnd = RenderSystem.getShaderFogEnd();
        RenderSystem.setShaderFogStart(Float.MAX_VALUE);
        RenderSystem.setShaderFogEnd(Float.MAX_VALUE);
        try {
            List<Map.Entry<RenderType, List<VertexBuffer>>> order = new ArrayList<>(byLayer.entrySet());
            order.sort(java.util.Comparator.comparingInt(e -> e.getKey() == RenderType.translucent() || e.getKey() == RenderType.tripwire() ? 1 : 0));
            for (var e : order) drawLayer(e.getKey(), e.getValue(), view, 1f, 1f, 1f, opacity);
        } finally {
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        }
    }

    boolean isEmpty() {
        return normal.isEmpty() && missing.isEmpty() && specials.isEmpty();
    }

    private static void drawLayer(RenderType layer, List<VertexBuffer> buffers, Matrix4f view, float r, float g, float b, float a) {
        // See-through layers are drawn like cut-out ones with blending: their own target is for chunks only.
        // The solid layer cuts out too: NeoForge models can name their own layer, which the vanilla lookup
        // does not see, and their empty pixels would otherwise come out black.
        boolean seeThrough = layer == RenderType.translucent() || layer == RenderType.tripwire();
        RenderType setup = seeThrough ? RenderType.cutout() : layer == RenderType.solid() ? RenderType.cutoutMipped() : layer;
        setup.setupRenderState();
        if (seeThrough || a < 1) {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
        }
        RenderSystem.setShaderColor(r, g, b, a);
        for (VertexBuffer vb : buffers) {
            vb.bind();
            vb.drawWithShader(view, RenderSystem.getProjectionMatrix(), RenderSystem.getShader());
        }
        VertexBuffer.unbind();
        RenderSystem.disableBlend();
        setup.clearRenderState();
    }

    void close() {
        normal.values().forEach(VertexBuffer::close);
        missing.values().forEach(VertexBuffer::close);
        normal.clear();
        missing.clear();
        specials.clear();
    }

    /** The preview's blocks as a little world of their own, lit fully, tinted like the real place. */
    private record Layout(ClientLevel level, Map<BlockPos, BlockState> blocks, boolean culls) implements BlockAndTintGetter {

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

    /** Moves every vertex by a fixed amount. */
    private record Shifted(VertexConsumer to, float dx, float dy, float dz) implements VertexConsumer {
        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            to.addVertex(x + dx, y + dy, z + dz);
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            to.setColor(r, g, b, a);
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            to.setUv(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            to.setUv1(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            to.setUv2(u, v);
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            to.setNormal(x, y, z);
            return this;
        }
    }
}
