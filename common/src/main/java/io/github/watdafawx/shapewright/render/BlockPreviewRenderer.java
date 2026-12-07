package io.github.watdafawx.shapewright.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.joml.Matrix4f;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import io.github.watdafawx.shapewright.compat.FramedCompat;
import net.minecraft.world.level.material.Fluids;
import io.github.watdafawx.shapewright.buildmode.BuildModeEnum;
import io.github.watdafawx.shapewright.config.ClientConfig;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.mixin.BucketItemAccessor;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.resources.ResourceLocation;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipeline;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.buildmode.BuildModes;
import io.github.watdafawx.shapewright.utilities.BlockEntry;
import io.github.watdafawx.shapewright.utilities.BlockSet;
import io.github.watdafawx.shapewright.item.RandomizerToolItem;
import io.github.watdafawx.shapewright.palette.PaletteClientState;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class BlockPreviewRenderer {


    private static final ResourceLocation CHECKERBOARD_TEXTURE =
            ResourceLocation.fromNamespaceAndPath("shapewright", "textures/special/checkerboard.png");

    private static final ResourceLocation OUTLINE_TEXTURE =
            ResourceLocation.fromNamespaceAndPath("shapewright", "textures/special/blank.png");

    // Vanilla survival block reach; used to suppress the extended-reach outline
    // when the player is already within normal interaction range.
    private static final double VANILLA_REACH_SQ = 4.5 * 4.5;

    public static void render(PoseStack poseStack, MultiBufferSource.BufferSource bufferSource,
                               double camX, double camY, double camZ) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;

        boolean emptyHand = !BuildPipeline.isBuildTriggerItem(mc.player.getMainHandItem());
        boolean sequenceActive = BuildPipelineClient.getBuildState() != null;
        boolean modeActive = BuildModes.CLIENT.getBuildMode() != BuildModeEnum.DISABLED;

        BlockSet blockSet = BuildPipelineClient.getPreviewBlocks(mc);
        BuildPipelineClient.BigView big = BuildPipelineClient.getBigView();
        if (big != null) {
            RenderHandler.resetPreviewSize();
            renderBig(poseStack, bufferSource, camX, camY, camZ, big);
            return;
        }
        announcedBig = null;
        if (blockSet == null || blockSet.isEmpty()) {
            RenderHandler.resetPreviewSize();
            return;
        }

        // Don't show preview for a single block (the cursor target itself).
        // Only render when modifiers or the build mode produced additional copies.
        if (blockSet.size() <= 1 && !sequenceActive) {
            RenderHandler.resetPreviewSize();
            return;
        }

        List<BlockPos> positions = new ArrayList<>(blockSet.keySet());

        GizmoRenderer.render(poseStack, bufferSource, camX, camY, camZ, blockSet);

        BuildPipeline.BuildState pendingAction = BuildPipelineClient.getBuildState();

        // Delegate sound + action-bar to RenderHandler.
        RenderHandler.updateFeedback(positions, sequenceActive, pendingAction);

        boolean isBreaking = pendingAction == BuildPipeline.BuildState.BREAKING;

        // Separate valid and rejected positions using BlockEntry status from the constraint pipeline
        List<BlockPos> breakablePositions = new ArrayList<>();
        List<BlockPos> unbreakablePositions = new ArrayList<>();
        long shapeKey = positions.size();
        for (BlockPos pos : positions) {
            BlockEntry entry = blockSet.get(pos);
            boolean bad = entry != null && !entry.isValid();
            if (bad) {
                unbreakablePositions.add(pos);
            } else {
                breakablePositions.add(pos);
            }
            // Cheap order-independent fingerprint of the shape, so the outline is only rebuilt when it changes
            long h = (pos.asLong() + (bad ? 0x9E3779B97F4A7C15L : 0)) * 0xBF58476D1CE4E5B9L;
            shapeKey += h ^ (h >>> 29);
        }

        // Narrow the working list so block previews and wireframes only cover actionable positions
        positions = breakablePositions;

        // Pass 1: block/fluid preview (placing only).
        // Limit rendered block models to maxBlockPreviews to avoid lag with large shapes.
        int maxPreviews = ClientConfig.INSTANCE.getMaxBlockPreviews();
        if (!isBreaking) {
            
            float blockScale = ClientConfig.INSTANCE.getPreviewBlockSize();
            int blockAlpha = (int) (ClientConfig.INSTANCE.getPreviewBlockTransparency() * 255);
            
            var held = mc.player.getMainHandItem();
            BlockState baseState = null;
            if (held.getItem() instanceof BlockItem blockItem) {
                baseState = getPlacementState(blockItem, mc);
            } else if (held.getItem() instanceof BucketItem bucketItem) {
                var fluid = ((BucketItemAccessor) bucketItem).shapewright$getFluid();
                if (!fluid.isSame(Fluids.EMPTY)) {
                    baseState = fluid.defaultFluidState().createLegacyBlock();
                }
            }
            // Randomizer tool, palette, or positions with their own block (a shape's center block):
            // those blocks show their own item, the rest the held block
            boolean randomized = blockSet.values().stream().anyMatch(e -> e.item != null)
                    || held.getItem() instanceof RandomizerToolItem
                    || PaletteClientState.isActiveFor(mc.player);
            if (baseState != null || randomized) {
                try {
                    var wrappedSource = new AlphaMultiBufferSource(bufferSource, blockAlpha);
                    var missingSource = new TintedMultiBufferSource(bufferSource, 255, 80, 80, 200);
                    Set<BlockPos> missingPositions = BuildPipelineClient.ITEM_USAGE.missingPositions;
                    Map<net.minecraft.world.item.Item, BlockState> randomStates = new HashMap<>();
                    int rendered = 0;
                    for (BlockPos pos : positions) {
                        if (rendered >= maxPreviews) break;
                        // Apply per-block mirror/rotation transforms from the modifier pipeline.
                        BlockState state = baseState;
                        BlockEntry entry = blockSet.get(pos);
                        if (entry != null && entry.exactState && entry.blockState != null) {
                            state = entry.blockState;
                        } else if (entry != null && entry.item instanceof BlockItem randomBlock) {
                            state = randomStates.computeIfAbsent(entry.item,
                                    item -> getPlacementState(randomBlock, mc, new ItemStack(item)));
                        }
                        if (state == null) continue;
                        if (entry != null) {
                            state = entry.applyTransforms(state);
                            if (entry.camo != null) state = FramedCompat.ghostState(state, entry.camo);
                        }
                        boolean isMissing = missingPositions.contains(pos);
                        poseStack.pushPose();
                        poseStack.translate(pos.getX() - camX, pos.getY() - camY, pos.getZ() - camZ);
                        poseStack.translate(0.5, 0.5, 0.5);
                        poseStack.scale(blockScale, blockScale, blockScale);
                        poseStack.translate(-0.5, -0.5, -0.5);
                        mc.getBlockRenderer().renderSingleBlock(state, poseStack,
                                isMissing ? missingSource : wrappedSource,
                                LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
                        poseStack.popPose();
                        rendered++;
                    }
                    // Flush all render types — entity-rendered blocks (beds, chests)
                    // may use types other than translucent().
                    bufferSource.endBatch();
                } catch (Exception ignored) {
                    // Render failed; outline-only fallback handled by Pass 2.
                }
            }
        }

        // Passes 2 and 3 only look at the shape, so its faces and edges are uploaded to the GPU once and
        // redrawn from there each frame until the shape changes (no per-frame CPU work, however big it is).
        Set<BlockPos> missingSet = BuildPipelineClient.ITEM_USAGE.missingPositions;
        Geometry geo = geometryFor(shapeKey, breakablePositions, unbreakablePositions, missingSet);

        // The buffers hold positions relative to the shape's anchor; shift so they land camera-relative.
        // (the camera's rotation lives in the global model-view matrix, the pose stack only adds to it)
        Matrix4f view = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(poseStack.last().pose())
                .translate((float) (geo.anchorX - camX), (float) (geo.anchorY - camY), (float) (geo.anchorZ - camZ));
        boolean isLocked = BuildPipelineClient.previewLocked;
        try {
            // Pass 2: bounding box faces with checkerboard texture. No depth writes, so the translucent faces
            // don't hide the outline edges of Pass 3.
            RenderSystem.depthMask(false);
            ResourceLocation faceType = CHECKERBOARD_TEXTURE;
            drawBuffer(geo.faces, faceType, view, 1f, isBreaking ? 0f : 1f, isBreaking ? 0f : 1f);
            drawBuffer(geo.badFaces, faceType, view, 1f, 80 / 255f, 80 / 255f);
            RenderSystem.depthMask(true);

            // Pass 3: wireframe
            ResourceLocation edgeType = OUTLINE_TEXTURE;
            drawBuffer(geo.validEdges, edgeType, view, 1f, isLocked ? 215 / 255f : (isBreaking ? 0f : 1f),
                    isLocked ? 0f : (isBreaking ? 0f : 1f));
            drawBuffer(geo.missingEdges, edgeType, view, 1f, 0f, 0f);
            drawBuffer(geo.badEdges, edgeType, view, 100 / 255f, 100 / 255f, 100 / 255f);
        } catch (RuntimeException e) {
            RenderSystem.depthMask(true);
        } finally {
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        }

        renderSizeLabels(poseStack, bufferSource, blockSet.keySet(), camX, camY, camZ);
    }

    // -------------------------------------------------------------------------
    // Big previews (see BigGhost): prepared once, only moved from then on
    // -------------------------------------------------------------------------

    private static BigGhost.Model uploadedBig;
    private static final Buf BIG_FACES = new Buf(), BIG_BOX = new Buf();
    /** What the action bar last said about a big preview, so it is said once and not every frame. */
    private static Object announcedBig;
    private static BlockSet bigCorners;

    private static void renderBig(PoseStack poseStack, MultiBufferSource.BufferSource bufferSource,
                                  double camX, double camY, double camZ, BuildPipelineClient.BigView big) {
        Minecraft mc = Minecraft.getInstance();
        BigGhost.Model model = big.state().model();
        if (model == null) {
            mc.player.displayClientMessage(Component.translatable("shapewright.message.preview_loading"), true);
            return;
        }
        int max = ServerConfig.INSTANCE.getMaxBlocksPlaced(mc.player);
        boolean overLimit = model.count() > max;
        if (announcedBig != model) {
            announcedBig = model;
            mc.player.displayClientMessage(overLimit
                    ? Component.translatable("shapewright.message.preview_over_limit", model.count(), max)
                    : Component.translatable("shapewright.message.preview_big", model.count()), true);
        }
        if (uploadedBig != model) {
            uploadedBig = model;
            BIG_FACES.set(faceMesh(model.faces(), 0, 0, 0, 150));
            BIG_BOX.set(edgeMesh(boxEdges(model.min(), model.max()), 0, 0, 0));
            bigCorners = null;
        }

        BlockPos origin = big.origin();
        BlockPos min = origin.offset(model.min()), maxPos = origin.offset(model.max());
        if (bigCorners == null || !origin.equals(bigCorners.firstPos)) {
            bigCorners = new BlockSet();
            bigCorners.add(new BlockEntry(min));
            bigCorners.add(new BlockEntry(maxPos));
            bigCorners.firstPos = origin;
            bigCorners.lastPos = origin;
        }
        GizmoRenderer.render(poseStack, bufferSource, camX, camY, camZ, bigCorners);

        // The nearest outer blocks as models
        var source = new AlphaMultiBufferSource(bufferSource, (int) (ClientConfig.INSTANCE.getPreviewBlockTransparency() * 255));
        float size = ClientConfig.INSTANCE.getPreviewBlockSize();
        for (int i = 0; i < model.ghosts().size(); i++) {
            BlockPos pos = model.ghosts().get(i);
            poseStack.pushPose();
            poseStack.translate(origin.getX() + pos.getX() - camX + 0.5, origin.getY() + pos.getY() - camY + 0.5,
                    origin.getZ() + pos.getZ() - camZ + 0.5);
            poseStack.scale(size, size, size);
            poseStack.translate(-0.5, -0.5, -0.5);
            mc.getBlockRenderer().renderSingleBlock(model.ghostStates().get(i), poseStack, source,
                    LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
            poseStack.popPose();
        }
        bufferSource.endBatch();

        Matrix4f view = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(poseStack.last().pose())
                .translate((float) (origin.getX() - camX), (float) (origin.getY() - camY), (float) (origin.getZ() - camZ));
        boolean locked = BuildPipelineClient.previewLocked;
        float green = overLimit ? 0.55f : locked ? 215 / 255f : 1f;
        float blue = overLimit ? 0.2f : locked ? 0f : 1f;
        try {
            RenderSystem.depthMask(false);
            drawBuffer(BIG_FACES, CHECKERBOARD_TEXTURE, view, 1f, overLimit ? 0.55f : 1f, overLimit ? 0.2f : 1f);
            RenderSystem.depthMask(true);
            drawBuffer(BIG_BOX, OUTLINE_TEXTURE, view, 1f, green, blue);
        } catch (RuntimeException e) {
            RenderSystem.depthMask(true);
        } finally {
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        }
        renderSizeLabels(poseStack, bufferSource, bigCorners.keySet(), camX, camY, camZ);
    }

    /** The twelve sides of the box around the blocks, as the unit edges {@link #edgeMesh} draws. */
    private static int[] boxEdges(BlockPos min, BlockPos max) {
        int[] lo = {min.getX(), min.getY(), min.getZ()};
        int[] hi = {max.getX() + 1, max.getY() + 1, max.getZ() + 1};
        List<int[]> edges = new ArrayList<>();
        for (int axis = 0; axis < 3; axis++) {
            int a = (axis + 1) % 3, b = (axis + 2) % 3;
            for (int corner = 0; corner < 4; corner++) {
                for (int t = lo[axis]; t < hi[axis]; t++) {
                    int[] p = new int[3];
                    p[axis] = t;
                    p[a] = (corner & 1) == 0 ? lo[a] : hi[a];
                    p[b] = (corner & 2) == 0 ? lo[b] : hi[b];
                    edges.add(new int[]{axis, p[0], p[1], p[2]});
                }
            }
        }
        int[] out = new int[edges.size() * 4];
        for (int i = 0; i < edges.size(); i++) System.arraycopy(edges.get(i), 0, out, i * 4, 4);
        return out;
    }

    /**
     * Width, height and depth written along the preview's bounding box (width on the front bottom edge,
     * depth on the side bottom edge, height up the front corner), facing the camera and visible through
     * blocks, so the size can be judged before placing. Skipped for flat or tiny previews' 1-block sides.
     */
    private static void renderSizeLabels(PoseStack poseStack, MultiBufferSource.BufferSource bufferSource,
                                         Set<BlockPos> positions, double camX, double camY, double camZ) {
        if (positions.size() < 2) return;
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockPos p : positions) {
            minX = Math.min(minX, p.getX()); maxX = Math.max(maxX, p.getX());
            minY = Math.min(minY, p.getY()); maxY = Math.max(maxY, p.getY());
            minZ = Math.min(minZ, p.getZ()); maxZ = Math.max(maxZ, p.getZ());
        }
        int w = maxX - minX + 1, h = maxY - minY + 1, d = maxZ - minZ + 1;
        // Label the sides nearest the camera
        double frontZ = Math.abs(camZ - minZ) < Math.abs(camZ - (maxZ + 1)) ? minZ - 0.3 : maxZ + 1.3;
        double sideX = Math.abs(camX - minX) < Math.abs(camX - (maxX + 1)) ? minX - 0.3 : maxX + 1.3;
        if (w > 1) sizeLabel(poseStack, bufferSource, "W " + w, (minX + maxX + 1) / 2.0, minY + 0.2, frontZ, camX, camY, camZ);
        if (d > 1) sizeLabel(poseStack, bufferSource, "D " + d, sideX, minY + 0.2, (minZ + maxZ + 1) / 2.0, camX, camY, camZ);
        if (h > 1) sizeLabel(poseStack, bufferSource, "H " + h, sideX, (minY + maxY + 1) / 2.0, frontZ, camX, camY, camZ);
        bufferSource.endBatch();
    }

    private static void sizeLabel(PoseStack poseStack, MultiBufferSource.BufferSource bufferSource, String text,
                                  double x, double y, double z, double camX, double camY, double camZ) {
        Minecraft mc = Minecraft.getInstance();
        // Keep the text readable at any distance: scale with how far it is
        double dist = Math.sqrt((x - camX) * (x - camX) + (y - camY) * (y - camY) + (z - camZ) * (z - camZ));
        float scale = (float) (0.025 * Math.max(1, dist / 8));
        poseStack.pushPose();
        poseStack.translate(x - camX, y - camY, z - camZ);
        poseStack.mulPose(mc.gameRenderer.getMainCamera().rotation());
        poseStack.scale(scale, -scale, scale);
        var font = mc.font;
        float left = -font.width(text) / 2f;
        font.drawInBatch(text, left, -4, 0xFFFFFFFF, false, poseStack.last().pose(), bufferSource,
                net.minecraft.client.gui.Font.DisplayMode.SEE_THROUGH, 0x80000000, LightTexture.FULL_BRIGHT);
        poseStack.popPose();
    }

    /**
     * A shape's outline, built once and kept on the GPU: visible faces and border edges, each in a static
     * vertex buffer of positions relative to an anchor block. Edges are two crossed quads (so they read from
     * any angle without facing the camera); faces rely on the GPU's back-face culling.
     */
    private static final class Geometry {
        long key = Long.MIN_VALUE;
        int missingCount = -1;
        int anchorX, anchorY, anchorZ;
        Buf faces = new Buf(), badFaces = new Buf(), validEdges = new Buf(), missingEdges = new Buf(), badEdges = new Buf();
    }

    /** One uploaded vertex buffer; null until built, or when it has nothing to draw. */
    private static final class Buf {
        VertexBuffer vb;

        void set(MeshData mesh) {
            free();
            if (mesh == null) return;
            vb = new VertexBuffer(VertexBuffer.Usage.STATIC);
            vb.bind();
            vb.upload(mesh);
            VertexBuffer.unbind();
        }

        void free() {
            if (vb != null) vb.close();
            vb = null;
        }
    }

    private static final Geometry GEOMETRY = new Geometry();

    private static Geometry geometryFor(long key, List<BlockPos> breakable, List<BlockPos> unbreakable, Set<BlockPos> missing) {
        Geometry g = GEOMETRY;
        if (g.key == key && g.missingCount == missing.size()) return g;
        List<BlockPos> valid = new ArrayList<>(), lacking = new ArrayList<>();
        for (BlockPos pos : breakable) (missing.contains(pos) ? lacking : valid).add(pos);
        int ax = Integer.MAX_VALUE, ay = Integer.MAX_VALUE, az = Integer.MAX_VALUE;
        for (List<BlockPos> list : List.of(breakable, unbreakable)) {
            for (BlockPos p : list) { ax = Math.min(ax, p.getX()); ay = Math.min(ay, p.getY()); az = Math.min(az, p.getZ()); }
        }
        if (ax == Integer.MAX_VALUE) { ax = ay = az = 0; }
        g.anchorX = ax; g.anchorY = ay; g.anchorZ = az;
        g.faces.set(faceMesh(faceList(breakable), ax, ay, az, 150));
        g.badFaces.set(faceMesh(faceList(unbreakable), ax, ay, az, 120)); // under 113 the shader drops it
        g.validEdges.set(edgeMesh(edgeList(valid), ax, ay, az));
        g.missingEdges.set(edgeMesh(edgeList(lacking), ax, ay, az));
        g.badEdges.set(edgeMesh(edgeList(unbreakable), ax, ay, az));
        g.key = key;
        g.missingCount = missing.size();
        return g;
    }

    /**
     * Draws one uploaded buffer, tinted by the shader colour (vertices are white). Uses the plain
     * position/texture/colour shader with blending set by hand: shader packs handle that program without
     * needing the extra vertex attributes they expect from entity render types.
     */
    private static void drawBuffer(Buf buf, ResourceLocation texture, Matrix4f view, float r, float g, float b) {
        if (buf.vb == null) return;
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, texture);
        RenderSystem.setShaderColor(r, g, b, 1f);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.enableDepthTest();
        RenderSystem.disableCull();
        buf.vb.bind();
        buf.vb.drawWithShader(view, RenderSystem.getProjectionMatrix(), RenderSystem.getShader());
        VertexBuffer.unbind();
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    private static int[] edgeList(List<BlockPos> positions) {
        if (positions.isEmpty()) return new int[0];
        Set<EdgeKey> edges = computeBorderEdges(positions);
        int[] out = new int[edges.size() * 4];
        int i = 0;
        for (EdgeKey e : edges) { out[i++] = e.axis(); out[i++] = e.x(); out[i++] = e.y(); out[i++] = e.z(); }
        return out;
    }

    /** Sides: 0 below, 1 above, 2 north, 3 south, 4 west, 5 east. Only sides with no neighbouring block. */
    private static int[] faceList(List<BlockPos> positions) {
        if (positions.isEmpty()) return new int[0];
        Set<BlockPos> posSet = new HashSet<>(positions);
        int[] out = new int[positions.size() * 6 * 4];
        int n = 0;
        for (BlockPos pos : positions) {
            for (int side = 0; side < 6; side++) {
                BlockPos next = switch (side) {
                    case 0 -> pos.below(); case 1 -> pos.above(); case 2 -> pos.north();
                    case 3 -> pos.south(); case 4 -> pos.west(); default -> pos.east();
                };
                if (posSet.contains(next)) continue;
                if (n + 4 > out.length) out = java.util.Arrays.copyOf(out, out.length * 2);
                out[n++] = pos.getX(); out[n++] = pos.getY(); out[n++] = pos.getZ(); out[n++] = side;
            }
        }
        return java.util.Arrays.copyOf(out, n);
    }

    private static final float FACE_EPS = 0.002f;
    private static final float EDGE_HALF_WIDTH = 0.02f;

    private static MeshData faceMesh(int[] faces, int ax, int ay, int az, int alpha) {
        if (faces.length == 0) return null;
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        final float eps = FACE_EPS;
        for (int i = 0; i < faces.length; i += 4) {
            float x0 = faces[i] - ax - eps, x1 = x0 + 1 + eps * 2;
            float y0 = faces[i + 1] - ay - eps, y1 = y0 + 1 + eps * 2;
            float z0 = faces[i + 2] - az - eps, z1 = z0 + 1 + eps * 2;
            switch (faces[i + 3]) {
                case 0 -> addFace(bb, x0,y0,z0, x1,y0,z0, x1,y0,z1, x0,y0,z1, 255, alpha);
                case 1 -> addFace(bb, x0,y1,z0, x0,y1,z1, x1,y1,z1, x1,y1,z0, 255, alpha);
                case 2 -> addFace(bb, x0,y0,z0, x0,y1,z0, x1,y1,z0, x1,y0,z0, 255, alpha);
                case 3 -> addFace(bb, x1,y0,z1, x1,y1,z1, x0,y1,z1, x0,y0,z1, 255, alpha);
                case 4 -> addFace(bb, x0,y0,z1, x0,y1,z1, x0,y1,z0, x0,y0,z0, 255, alpha);
                default -> addFace(bb, x1,y0,z0, x1,y1,z0, x1,y1,z1, x1,y0,z1, 255, alpha);
            }
        }
        return bb.build();
    }

    /** Each border edge as two crossed quads along its length, so it shows as a line from any direction. */
    private static MeshData edgeMesh(int[] edges, int ax, int ay, int az) {
        if (edges.length == 0) return null;
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        final float w = EDGE_HALF_WIDTH;
        for (int i = 0; i < edges.length; i += 4) {
            int axis = edges[i];
            float x0 = edges[i + 1] - ax, y0 = edges[i + 2] - ay, z0 = edges[i + 3] - az;
            float x1 = x0 + (axis == 0 ? 1 : 0), y1 = y0 + (axis == 1 ? 1 : 0), z1 = z0 + (axis == 2 ? 1 : 0);
            // Extend the ends so edges meeting at a corner overlap instead of leaving a gap
            if (axis == 0) { x0 -= w; x1 += w; } else if (axis == 1) { y0 -= w; y1 += w; } else { z0 -= w; z1 += w; }
            // The two directions across the edge
            float ux, uy, uz, vx, vy, vz;
            if (axis == 0) { ux = 0; uy = w; uz = 0; vx = 0; vy = 0; vz = w; }
            else if (axis == 1) { ux = w; uy = 0; uz = 0; vx = 0; vy = 0; vz = w; }
            else { ux = w; uy = 0; uz = 0; vx = 0; vy = w; vz = 0; }
            addFace(bb, x0 - ux, y0 - uy, z0 - uz, x0 + ux, y0 + uy, z0 + uz, x1 + ux, y1 + uy, z1 + uz, x1 - ux, y1 - uy, z1 - uz, 255, 255);
            addFace(bb, x0 - vx, y0 - vy, z0 - vz, x0 + vx, y0 + vy, z0 + vz, x1 + vx, y1 + vy, z1 + vz, x1 - vx, y1 - vy, z1 - vz, 255, 255);
        }
        return bb.build();
    }

    private static void addFace(VertexConsumer c,
                                 float x0, float y0, float z0, float x1, float y1, float z1,
                                 float x2, float y2, float z2, float x3, float y3, float z3,
                                 int rgb, int a) {
        c.addVertex(x0, y0, z0).setUv(0, 0).setColor(rgb, rgb, rgb, a);
        c.addVertex(x1, y1, z1).setUv(0, 1).setColor(rgb, rgb, rgb, a);
        c.addVertex(x2, y2, z2).setUv(1, 1).setColor(rgb, rgb, rgb, a);
        c.addVertex(x3, y3, z3).setUv(1, 0).setColor(rgb, rgb, rgb, a);
    }

    /**
     * Returns the block state that would actually be placed given the player's current look.
     * Raytraces to get a real {@link BlockHitResult} and feeds it into {@link BlockPlaceContext}
     * so that {@code getStateForPlacement} sees the correct clicked face and player facing.
     * Falls back to {@code defaultBlockState()} on miss or null result.
     */
    private static BlockState getPlacementState(BlockItem blockItem, Minecraft mc) {
        return getPlacementState(blockItem, mc, mc.player.getMainHandItem());
    }

    private static BlockState getPlacementState(BlockItem blockItem, Minecraft mc, ItemStack placementStack) {
        Player player = mc.player;

        // Mid-sequence: use the first click's hit result so that face-dependent properties
        // (log axis, upside-down stairs/slabs) match the actual placement.
        // The player object is always current, so getHorizontalDirection() (stair facing) stays live.
        BlockHitResult hit = BuildPipelineClient.getFirstClickHit();

        if (hit == null) {
            // Pre-click: raytrace to show what would be placed at the current target.
            Vec3 start = player.getEyePosition();
            Vec3 end = start.add(player.getLookAngle().scale(ServerConfig.INSTANCE.getReach(player)));
            ClipContext clipCtx = new ClipContext(start, end, ClipContext.Block.OUTLINE,
                    ClipContext.Fluid.NONE, player);
            hit = mc.level.clip(clipCtx);
            if (hit.getType() != HitResult.Type.BLOCK) {
                return blockItem.getBlock().defaultBlockState();
            }
        }

        BlockPlaceContext placeCtx = new OpenBlockPlaceContext(
                mc.level, player, InteractionHand.MAIN_HAND, placementStack, hit);
        BlockState state = blockItem.getBlock().getStateForPlacement(placeCtx);
        return state != null ? state : blockItem.getBlock().defaultBlockState();
    }

    private record EdgeKey(int axis, int x, int y, int z) {}

    /**
     * Returns only the boundary edges of the block set using a parity/toggle algorithm.
     * Each block contributes 12 edges; when two adjacent blocks share an edge it is
     * toggled twice (added then removed), so only edges with a single contribution survive.
     */
    private static Set<EdgeKey> computeBorderEdges(List<BlockPos> positions) {
        Set<EdgeKey> edges = new HashSet<>();
        for (BlockPos pos : positions) {
            int x = pos.getX(), y = pos.getY(), z = pos.getZ();
            // 4 X-aligned edges
            toggleEdge(edges, 0, x, y,     z    );
            toggleEdge(edges, 0, x, y + 1, z    );
            toggleEdge(edges, 0, x, y,     z + 1);
            toggleEdge(edges, 0, x, y + 1, z + 1);
            // 4 Y-aligned edges
            toggleEdge(edges, 1, x,     y, z    );
            toggleEdge(edges, 1, x + 1, y, z    );
            toggleEdge(edges, 1, x,     y, z + 1);
            toggleEdge(edges, 1, x + 1, y, z + 1);
            // 4 Z-aligned edges
            toggleEdge(edges, 2, x,     y,     z);
            toggleEdge(edges, 2, x + 1, y,     z);
            toggleEdge(edges, 2, x,     y + 1, z);
            toggleEdge(edges, 2, x + 1, y + 1, z);
        }
        return edges;
    }

    private static void toggleEdge(Set<EdgeKey> edges, int axis, int x, int y, int z) {
        var key = new EdgeKey(axis, x, y, z);
        if (!edges.remove(key)) edges.add(key);
    }

    /**
     * Routes all render type requests to {@link RenderType#translucent()} and
     * overrides the alpha channel on every vertex so the block preview appears
     * semi-transparent. All other vertex data (position, UV, lightmap, normal)
     * is forwarded unchanged.
     */
    private static class AlphaMultiBufferSource implements MultiBufferSource {
        private final MultiBufferSource.BufferSource delegate;
        private final int alpha;

        AlphaMultiBufferSource(MultiBufferSource.BufferSource delegate, int alpha) {
            this.delegate = delegate;
            this.alpha = alpha;
        }

        @Override
        public VertexConsumer getBuffer(RenderType renderType) {
            // Keep the original render type so entity-rendered blocks (beds, chests, banners)
            // retain their correct textures. Only override alpha on the vertex consumer.
            var renderTypeToUse = renderType.toString().contains("entity_cutout") ? RenderType.translucent() : renderType;
            return new AlphaVertexConsumer(delegate.getBuffer(renderTypeToUse), alpha);
        }
    }

    private static class AlphaVertexConsumer implements VertexConsumer {
        private final VertexConsumer delegate;
        private final int alpha;

        AlphaVertexConsumer(VertexConsumer delegate, int alpha) {
            this.delegate = delegate;
            this.alpha = alpha;
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            delegate.addVertex(x, y, z);
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            delegate.setColor(r, g, b, alpha);
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            delegate.setUv(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            delegate.setUv1(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            delegate.setUv2(u, v);
            return this;
        }

        @Override
        public VertexConsumer setNormal(float nx, float ny, float nz) {
            delegate.setNormal(nx, ny, nz);
            return this;
        }
    }

    /** Exposes the protected {@link BlockPlaceContext} constructor for client-side preview use. */
    private static final class OpenBlockPlaceContext extends BlockPlaceContext {
        OpenBlockPlaceContext(net.minecraft.world.level.Level level, net.minecraft.world.entity.player.Player player,
                              InteractionHand hand, net.minecraft.world.item.ItemStack stack,
                              BlockHitResult hit) {
            super(level, player, hand, stack, hit);
        }
    }

    /**
     * Like {@link AlphaMultiBufferSource} but also forces a specific RGB tint on every vertex,
     * used to mark missing-block positions red in the preview.
     */
    private static class TintedMultiBufferSource implements MultiBufferSource {
        private final MultiBufferSource.BufferSource delegate;
        private final int r, g, b, a;

        TintedMultiBufferSource(MultiBufferSource.BufferSource delegate, int r, int g, int b, int a) {
            this.delegate = delegate;
            this.r = r; this.g = g; this.b = b; this.a = a;
        }

        @Override
        public VertexConsumer getBuffer(RenderType renderType) {
            var renderTypeToUse = renderType.toString().contains("entity_cutout") ? RenderType.translucent() : renderType;
            return new TintedVertexConsumer(delegate.getBuffer(renderTypeToUse), r, g, b, a);
        }
    }

    private static class TintedVertexConsumer implements VertexConsumer {
        private final VertexConsumer delegate;
        private final int r, g, b, a;

        TintedVertexConsumer(VertexConsumer delegate, int r, int g, int b, int a) {
            this.delegate = delegate;
            this.r = r; this.g = g; this.b = b; this.a = a;
        }

        @Override public VertexConsumer addVertex(float x, float y, float z) { delegate.addVertex(x, y, z); return this; }
        @Override public VertexConsumer setColor(int cr, int cg, int cb, int ca) { delegate.setColor(r, g, b, a); return this; }
        @Override public VertexConsumer setUv(float u, float v) { delegate.setUv(u, v); return this; }
        @Override public VertexConsumer setUv1(int u, int v) { delegate.setUv1(u, v); return this; }
        @Override public VertexConsumer setUv2(int u, int v) { delegate.setUv2(u, v); return this; }
        @Override public VertexConsumer setNormal(float nx, float ny, float nz) { delegate.setNormal(nx, ny, nz); return this; }
    }
}
