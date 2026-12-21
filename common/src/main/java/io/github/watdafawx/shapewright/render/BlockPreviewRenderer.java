package io.github.watdafawx.shapewright.render;

import io.github.watdafawx.shapewright.hud.HudModel;
import io.github.watdafawx.shapewright.hud.BuildHud;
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
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import io.github.watdafawx.shapewright.compat.FramedCompat;
import io.github.watdafawx.shapewright.compat.ae2.CableCompat;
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
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipeline;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.buildmode.BuildModes;
import io.github.watdafawx.shapewright.utilities.BlockEntry;
import io.github.watdafawx.shapewright.utilities.BlockStatus;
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


    static final ResourceLocation CHECKERBOARD_TEXTURE =
            ResourceLocation.fromNamespaceAndPath("shapewright", "textures/special/checkerboard.png");

    private static final ResourceLocation HIGHLIGHT_TEXTURE =
            ResourceLocation.fromNamespaceAndPath("shapewright", "textures/special/highlighted_checkerboard.png");

    static final ResourceLocation OUTLINE_TEXTURE =
            ResourceLocation.fromNamespaceAndPath("shapewright", "textures/special/blank.png");

    /** Vanilla's purple and black: what stands for a schematic's block this game doesn't have. */
    static final ResourceLocation MISSING_TEXTURE = MissingTextureAtlasSprite.getLocation();
    private static final int MISSING_ALPHA = 190;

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
        freeBig();
        if (blockSet == null || blockSet.isEmpty()) {
            RenderHandler.resetPreviewSize();
            return;
        }

        // Don't show preview for a single block (the cursor target itself).
        // Only render when modifiers or the build mode produced additional copies.
        if (blockSet.size() <= 1 && !sequenceActive && !BuildPipelineClient.previewLocked) {
            RenderHandler.resetPreviewSize();
            return;
        }

        List<BlockPos> positions = new ArrayList<>(blockSet.keySet());

        BuildPipeline.BuildState pendingAction = BuildPipelineClient.getBuildState();

        // Delegate sound + action-bar to RenderHandler.
        RenderHandler.updateFeedback(positions, sequenceActive, pendingAction);

        boolean isBreaking = pendingAction == BuildPipeline.BuildState.BREAKING;
        boolean isLocked = BuildPipelineClient.previewLocked;

        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockPos pos : positions) {
            minX = Math.min(minX, pos.getX()); maxX = Math.max(maxX, pos.getX());
            minY = Math.min(minY, pos.getY()); maxY = Math.max(maxY, pos.getY());
            minZ = Math.min(minZ, pos.getZ()); maxZ = Math.max(maxZ, pos.getZ());
        }
        BlockPos min = new BlockPos(minX, minY, minZ), max = new BlockPos(maxX, maxY, maxZ);

        // What block, if any, is shown at each position (nothing when breaking)
        States states = isBreaking ? null : States.of(mc, blockSet);
        Set<BlockPos> missingSet = BuildPipelineClient.ITEM_USAGE.missingPositions;
        int maxPreviews = ClientConfig.INSTANCE.getMaxBlockPreviews();

        // Separate valid and rejected positions using BlockEntry status from the constraint pipeline.
        // The fingerprint is order-independent and relative to the corner, so a preview that only moved keeps
        // everything that was worked out for it.
        List<BlockPos> breakablePositions = new ArrayList<>(positions.size());
        List<BlockPos> unbreakablePositions = new ArrayList<>();
        List<BlockPos> absentPositions = new ArrayList<>();
        long shapeKey = positions.size();
        int modelled = 0;
        for (BlockPos pos : positions) {
            BlockEntry entry = blockSet.get(pos);
            boolean bad = entry != null && !entry.isValid();
            boolean absent = bad && entry.getStatus() == BlockStatus.MISSING_BLOCK;
            (absent ? absentPositions : bad ? unbreakablePositions : breakablePositions).add(pos);
            long extra = absent ? 1L << 62 : bad ? 1 : 0;
            if (!bad && states != null) {
                BlockState state = states.at(entry);
                if (state != null) {
                    modelled++;
                    extra = ((long) Block.getId(state) << 2) | (missingSet.contains(pos) ? 2 : 0);
                    if (entry != null && entry.camo != null) extra += (long) entry.camo.hashCode() << 32;
                }
            } else if (missingSet.contains(pos)) {
                extra |= 2;
            }
            long h = (BlockPos.asLong(pos.getX() - minX, pos.getY() - minY, pos.getZ() - minZ) ^ extra * 0x9E3779B97F4A7C15L)
                    * 0xBF58476D1CE4E5B9L;
            shapeKey += h ^ (h >>> 29);
        }
        positions = breakablePositions;

        // Blocks are shown when there is something to show; otherwise the outlined faces stand for them
        boolean models = modelled > 0;
        boolean allModelled = models && modelled == breakablePositions.size() && modelled <= maxPreviews;

        poseStack.pushPose();
        // Same shape moved (or an anchored one): glide there. A shape being dragged out just changes.
        boolean sameShape = shapeKey == GEOMETRY.key;
        PreviewMotion.PREVIEW.apply(poseStack, middle(min, max), isLocked || sameShape, new Vec3(camX, camY, camZ), Util.getMillis());

        Geometry geo = geometryFor(shapeKey, min, max, breakablePositions, unbreakablePositions, absentPositions, missingSet,
                models, allModelled);

        // The buffers hold positions relative to the preview's corner; shift so they land camera-relative.
        // (the camera's rotation lives in the global model-view matrix, the pose stack only adds to it)
        Matrix4f view = viewAt(poseStack, min, camX, camY, camZ);
        float fogStart = RenderSystem.getShaderFogStart();
        float fogEnd = RenderSystem.getShaderFogEnd();
        RenderSystem.setShaderFogStart(Math.max(fogStart, 1024f));
        RenderSystem.setShaderFogEnd(Math.max(fogEnd, 2048f));

        // Pass 1: the blocks themselves (placing only)
        if (models) {
            try {
                renderModels(poseStack, bufferSource, camX, camY, camZ, min, blockSet, breakablePositions, states,
                        missingSet, maxPreviews, shapeKey, view);
            } catch (RuntimeException e) {
                // Outline-only; the passes below still run
                RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
            }
        }

        try {
            // Pass 2: rejected positions, and (without blocks to look at) the faces. No depth writes, so the
            // translucent faces don't hide the edges of Pass 3.
            RenderSystem.depthMask(false);
            drawBuffer(geo.faces, CHECKERBOARD_TEXTURE, view, 1f, isBreaking ? 0f : 1f, isBreaking ? 0f : 1f);
            drawBuffer(geo.badFaces, CHECKERBOARD_TEXTURE, view, 1f, 80 / 255f, 80 / 255f);
            drawBuffer(geo.absentFaces, MISSING_TEXTURE, view, 1f, 1f, 1f);
            RenderSystem.depthMask(true);

            // Pass 3: wireframe, or one box around the blocks
            ResourceLocation edgeType = OUTLINE_TEXTURE;
            drawBuffer(geo.validEdges, edgeType, view, 1f, isLocked ? 215 / 255f : (isBreaking ? 0f : 1f),
                    isLocked ? 0f : (isBreaking ? 0f : 1f));
            drawBuffer(geo.missingEdges, edgeType, view, 1f, 0f, 0f);
            drawBuffer(geo.badEdges, edgeType, view, 100 / 255f, 100 / 255f, 100 / 255f);
            drawBuffer(geo.box, edgeType, view, isLocked ? 0x68 / 255f : 1f, isLocked ? 0x86 / 255f : 1f,
                    isLocked ? 0xC5 / 255f : 1f);
            if (isLocked) renderFace(min, max, view);
        } catch (RuntimeException e) {
            RenderSystem.depthMask(true);
        } finally {
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        }
        poseStack.popPose();

        if (isLocked) renderTarget(poseStack, camX, camY, camZ, min, max);
        renderSizeLabels(poseStack, bufferSource, blockSet.keySet(), camX, camY, camZ);
    }

    static Vec3 middle(BlockPos min, BlockPos max) {
        return new Vec3((min.getX() + max.getX() + 1) / 2.0, (min.getY() + max.getY() + 1) / 2.0,
                (min.getZ() + max.getZ() + 1) / 2.0);
    }

    static Matrix4f viewAt(PoseStack poseStack, BlockPos origin, double camX, double camY, double camZ) {
        return new Matrix4f(RenderSystem.getModelViewMatrix()).mul(poseStack.last().pose())
                .translate((float) (origin.getX() - camX), (float) (origin.getY() - camY), (float) (origin.getZ() - camZ));
    }

    /** Which block is shown for each entry of a preview. */
    private record States(Minecraft mc, @Nullable BlockState base, Map<net.minecraft.world.item.Item, BlockState> random) {

        /** Null when nothing in hand or in the preview says what would be placed. */
        static @Nullable States of(Minecraft mc, BlockSet blockSet) {
            var held = mc.player.getMainHandItem();
            BlockState base = null;
            if (held.getItem() instanceof BlockItem blockItem) {
                base = getPlacementState(blockItem, mc);
            } else if (held.getItem() instanceof BucketItem bucketItem) {
                var fluid = ((BucketItemAccessor) bucketItem).shapewright$getFluid();
                if (!fluid.isSame(Fluids.EMPTY)) base = fluid.defaultFluidState().createLegacyBlock();
            }
            // Randomizer tool, palette, or positions with their own block (a shape's center block):
            // those blocks show their own item, the rest the held block
            boolean randomized = blockSet.values().stream().anyMatch(e -> e.item != null || e.exactState)
                    || held.getItem() instanceof RandomizerToolItem
                    || PaletteClientState.isActiveFor(mc.player);
            return base != null || randomized ? new States(mc, base, new HashMap<>()) : null;
        }

        /** The state with the mirror/rotation transforms of the modifier pipeline; camo is applied later. */
        @Nullable BlockState at(@Nullable BlockEntry entry) {
            BlockState state = base;
            if (entry != null && entry.exactState && entry.blockState != null) {
                state = entry.blockState;
            } else if (entry != null && entry.item instanceof BlockItem randomBlock) {
                state = random.computeIfAbsent(entry.item, item -> getPlacementState(randomBlock, mc, new ItemStack(item)));
            }
            return state == null || entry == null ? state : entry.applyTransforms(state);
        }
    }

    // -------------------------------------------------------------------------
    // The preview's blocks
    // -------------------------------------------------------------------------

    private static GhostMesh mesh;
    private static MeshKey meshKey;

    private record MeshKey(Object shape, float size, int limit, Object level, Object models) {}

    private static MeshKey meshKey(Minecraft mc, Object shape, float size, int limit) {
        // The stone model is a new object after a resource reload, when every mesh holds stale texture places
        return new MeshKey(shape, size, limit, mc.level,
                mc.getBlockRenderer().getBlockModel(net.minecraft.world.level.block.Blocks.STONE.defaultBlockState()));
    }

    private static void setMesh(MeshKey key, GhostMesh made) {
        if (mesh != null) mesh.close();
        mesh = made;
        meshKey = key;
    }

    private static void renderModels(PoseStack poseStack, MultiBufferSource.BufferSource bufferSource,
                                     double camX, double camY, double camZ, BlockPos min, BlockSet blockSet,
                                     List<BlockPos> positions, States states, Set<BlockPos> missing, int limit,
                                     long shapeKey, Matrix4f view) {
        Minecraft mc = Minecraft.getInstance();
        float size = ClientConfig.INSTANCE.getPreviewBlockSize();
        MeshKey key = meshKey(mc, shapeKey, size, limit);
        if (!key.equals(meshKey)) {
            Map<BlockPos, BlockState> blocks = new HashMap<>();
            for (BlockPos pos : positions) {
                if (blocks.size() >= limit) break;
                BlockEntry entry = blockSet.get(pos);
                BlockState state = states.at(entry);
                if (state == null) continue;
                if (entry != null && entry.camo != null) state = CableCompat.isBus(state) ? CableCompat.ghost() : FramedCompat.ghostState(state, entry.camo);
                blocks.put(pos.immutable(), state);
            }
            setMesh(key, GhostMesh.build(mc.level, min, blocks, missing, size));
        }
        drawMesh(poseStack, bufferSource, camX, camY, camZ, min, view);
    }

    /** Draws the current mesh with its corner at {@code origin}. */
    private static void drawMesh(PoseStack poseStack, MultiBufferSource.BufferSource bufferSource,
                                 double camX, double camY, double camZ, BlockPos origin, Matrix4f view) {
        float opacity = ClientConfig.INSTANCE.getPreviewBlockTransparency();
        mesh.draw(view, opacity);
        drawSpecials(poseStack, bufferSource, camX, camY, camZ, origin, mesh.specials(), opacity);
    }

    /** Chests, beds and the like draw themselves, so they go through the ordinary buffers every frame. */
    static void drawSpecials(PoseStack poseStack, MultiBufferSource.BufferSource bufferSource,
                                     double camX, double camY, double camZ, BlockPos origin,
                                     List<GhostMesh.Special> specials, float opacity) {
        if (specials.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        float size = ClientConfig.INSTANCE.getPreviewBlockSize();
        var alpha = new AlphaMultiBufferSource(bufferSource, (int) (opacity * 255));
        var red = new TintedMultiBufferSource(bufferSource, 255, 80, 80, 200);
        for (GhostMesh.Special special : specials) {
            poseStack.pushPose();
            poseStack.translate(origin.getX() + special.pos().getX() - camX + 0.5, origin.getY() + special.pos().getY() - camY + 0.5,
                    origin.getZ() + special.pos().getZ() - camZ + 0.5);
            poseStack.scale(size, size, size);
            poseStack.translate(-0.5, -0.5, -0.5);
            mc.getBlockRenderer().renderSingleBlock(special.state(), poseStack, special.missing() ? red : alpha,
                    LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
            poseStack.popPose();
        }
        // Flush all render types — entity-rendered blocks may use types other than translucent()
        bufferSource.endBatch();
    }

    // -------------------------------------------------------------------------
    // Anchored extras: the face the Move tool would push, and where the Position tool would put it
    // -------------------------------------------------------------------------

    private static final Buf FACE = new Buf(), TARGET_BOX = new Buf();
    private static Object faceKey, targetKey;

    private static void renderFace(BlockPos min, BlockPos max, Matrix4f view) {
        Direction face = BuildPipelineClient.getPointedFace();
        if (face == null) return;
        boolean using = net.minecraft.client.gui.screens.Screen.hasControlDown();
        var key = List.of(face, max.subtract(min));
        if (!key.equals(faceKey)) {
            faceKey = key;
            FACE.set(faceMesh(boxSide(max.subtract(min), face), 0, 0, 0, using ? 230 : 160));
        }
        RenderSystem.depthMask(false);
        drawBuffer(FACE, using ? HIGHLIGHT_TEXTURE : CHECKERBOARD_TEXTURE, view, 0x68 / 255f, 0x86 / 255f, 0xC5 / 255f);
        RenderSystem.depthMask(true);
    }

    /** The unit faces covering one side of a box from 0 to {@code last}, as {@link #faceMesh} takes them. */
    private static int[] boxSide(BlockPos last, Direction face) {
        int axis = face.getAxis() == Direction.Axis.X ? 0 : face.getAxis() == Direction.Axis.Y ? 1 : 2;
        int side = switch (face) {
            case DOWN -> 0; case UP -> 1; case NORTH -> 2; case SOUTH -> 3; case WEST -> 4; case EAST -> 5;
        };
        int[] size = {last.getX(), last.getY(), last.getZ()};
        int a = (axis + 1) % 3, b = (axis + 2) % 3;
        int[] out = new int[(size[a] + 1) * (size[b] + 1) * 4];
        int n = 0;
        for (int i = 0; i <= size[a]; i++) {
            for (int j = 0; j <= size[b]; j++) {
                int[] p = new int[3];
                p[axis] = face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? size[axis] : 0;
                p[a] = i;
                p[b] = j;
                out[n++] = p[0]; out[n++] = p[1]; out[n++] = p[2]; out[n++] = side;
            }
        }
        return out;
    }

    private static void renderTarget(PoseStack poseStack, double camX, double camY, double camZ, BlockPos min, BlockPos max) {
        BlockPos delta = BuildPipelineClient.getPositionOffset();
        if (delta == null) return;
        BlockPos size = max.subtract(min), to = min.offset(delta);
        if (!size.equals(targetKey)) {
            targetKey = size;
            TARGET_BOX.set(edgeMesh(boxEdges(BlockPos.ZERO, size), 0, 0, 0));
        }
        poseStack.pushPose();
        PreviewMotion.TARGET.apply(poseStack, middle(to, to.offset(size)), true, new Vec3(camX, camY, camZ), Util.getMillis());
        try {
            drawBuffer(TARGET_BOX, OUTLINE_TEXTURE, viewAt(poseStack, to, camX, camY, camZ), 1f, 215 / 255f, 0f);
        } finally {
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
            poseStack.popPose();
        }
    }

    // -------------------------------------------------------------------------
    // Big previews (see BigGhost): prepared once, only moved from then on
    // -------------------------------------------------------------------------

    private static BigGhost.Model uploadedBig;
    private static final Buf BIG_BOX = new Buf();
    private static final Buf BIG_ABSENT = new Buf();
    private static BigGhostMesh bigMesh;
    private static MeshKey bigMeshKey;

    /** What the big preview drew last frame: blocks drawn, blocks it has, 1 once every section is made. Null when there is none. */
    public static int[] bigStats() {
        return bigMesh == null ? null : new int[]{bigMesh.drawnBlocks(), bigMesh.totalBlocks(), bigMesh.done() ? 1 : 0};
    }

    /** Frees the big preview's blocks from the GPU once there is no big preview. */
    private static void freeBig() {
        if (bigMesh != null) bigMesh.close();
        bigMesh = null;
        bigMeshKey = null;
        uploadedBig = null;
    }
    /** What the action bar last said about a big preview, so it is said once and not every frame. */
    private static Object announcedBig;
    private static BlockSet bigCorners;

    private static void renderBig(PoseStack poseStack, MultiBufferSource.BufferSource bufferSource,
                                  double camX, double camY, double camZ, BuildPipelineClient.BigView big) {
        Minecraft mc = Minecraft.getInstance();
        BigGhost.Model model = big.state().model();
        if (model == null) {
            BuildHud.toast(Component.translatable("shapewright.message.preview_loading"), HudModel.Tone.QUIET);
            return;
        }
        int max = ServerConfig.INSTANCE.getMaxBlocksPlaced(mc.player, BuildPipelineClient.limitShape());
        boolean overLimit = model.count() > max;
        if (announcedBig != model) {
            announcedBig = model;
            if (overLimit) {
                BuildHud.toast(Component.translatable("shapewright.message.preview_over_limit", model.count(), max), HudModel.Tone.BAD);
            } else {
                BuildHud.toast(Component.translatable("shapewright.message.preview_big", model.count()), HudModel.Tone.PLAIN);
            }
        }
        if (uploadedBig != model) {
            uploadedBig = model;
            BIG_BOX.set(edgeMesh(boxEdges(model.min(), model.max()), 0, 0, 0));
            BIG_ABSENT.set(absentMesh(model));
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
        boolean locked = BuildPipelineClient.previewLocked;
        poseStack.pushPose();
        PreviewMotion.PREVIEW.apply(poseStack, middle(min, maxPos), true, new Vec3(camX, camY, camZ), Util.getMillis());

        // Every outer block, made a little each frame; what is drawn follows the frame rate (see BigGhostMesh)
        float size = ClientConfig.INSTANCE.getPreviewBlockSize();
        MeshKey key = meshKey(mc, model, size, 0);
        if (bigMesh == null || !key.equals(bigMeshKey)) {
            if (bigMesh != null) bigMesh.close();
            bigMeshKey = key;
            bigMesh = new BigGhostMesh(mc.level, origin, model, size,
                    new double[]{camX - origin.getX(), camY - origin.getY(), camZ - origin.getZ()},
                    ClientConfig.INSTANCE.getMaxBlockPreviews());
        }
        Matrix4f view = viewAt(poseStack, origin, camX, camY, camZ);
        float green = overLimit ? 0.55f : locked ? 0x86 / 255f : 1f;
        float blue = overLimit ? 0.2f : locked ? 0xC5 / 255f : 1f;
        float red = overLimit || !locked ? 1f : 0x68 / 255f;
        float fogStart = RenderSystem.getShaderFogStart();
        float fogEnd = RenderSystem.getShaderFogEnd();
        RenderSystem.setShaderFogStart(Math.max(fogStart, 1024f));
        RenderSystem.setShaderFogEnd(Math.max(fogEnd, 2048f));
        try {
            float opacity = ClientConfig.INSTANCE.getPreviewBlockTransparency();
            List<Buf> standIns = bigMesh.draw(view, opacity, origin, camX, camY, camZ);
            drawSpecials(poseStack, bufferSource, camX, camY, camZ, origin, bigMesh.specials(), opacity);
            RenderSystem.depthMask(false);
            for (Buf standIn : standIns) {
                drawBuffer(standIn, CHECKERBOARD_TEXTURE, view, 1f, overLimit ? 0.55f : 1f, overLimit ? 0.2f : 1f);
            }
            RenderSystem.depthMask(true);
            drawBuffer(BIG_ABSENT, MISSING_TEXTURE, view, 1f, 1f, 1f);
            drawBuffer(BIG_BOX, OUTLINE_TEXTURE, view, red, green, blue);
            if (locked) renderFace(min, maxPos, viewAt(poseStack, min, camX, camY, camZ));
        } catch (RuntimeException e) {
            RenderSystem.depthMask(true);
        } finally {
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        }
        poseStack.popPose();
        if (locked) renderTarget(poseStack, camX, camY, camZ, min, maxPos);
        renderSizeLabels(poseStack, bufferSource, bigCorners.keySet(), camX, camY, camZ);
    }

    /** The missing blocks of a big preview, relative to its anchor. */
    static MeshData absentMesh(BigGhost.Model model) {
        return faceMesh(model.missing(), 0, 0, 0, MISSING_ALPHA);
    }

    /** The twelve sides of the box around the blocks, as the unit edges {@link #edgeMesh} draws. */
    static int[] boxEdges(BlockPos min, BlockPos max) {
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
     * vertex buffer of positions relative to the preview's lowest corner. Edges are two crossed quads (so they read from
     * any angle without facing the camera); faces rely on the GPU's back-face culling.
     */
    private static final class Geometry {
        long key = Long.MIN_VALUE;
        boolean models, allModelled;
        Buf absentFaces = new Buf();
        Buf faces = new Buf(), badFaces = new Buf(), validEdges = new Buf(), missingEdges = new Buf(), badEdges = new Buf(),
                box = new Buf();
    }

    /** One uploaded vertex buffer; null until built, or when it has nothing to draw. */
    static final class Buf {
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

    /**
     * @param models      blocks are drawn, so a box goes round them instead of an outline of every block
     * @param allModelled every placeable block is drawn, so no faces are needed to stand in for any
     */
    private static Geometry geometryFor(long key, BlockPos min, BlockPos max, List<BlockPos> breakable,
                                        List<BlockPos> unbreakable, List<BlockPos> absent, Set<BlockPos> missing,
                                        boolean models, boolean allModelled) {
        Geometry g = GEOMETRY;
        if (g.key == key && g.models == models && g.allModelled == allModelled) return g;
        int ax = min.getX(), ay = min.getY(), az = min.getZ();
        List<BlockPos> valid = new ArrayList<>(), lacking = new ArrayList<>();
        if (!models) {
            for (BlockPos pos : breakable) (missing.contains(pos) ? lacking : valid).add(pos);
        }
        g.faces.set(allModelled ? null : faceMesh(faceList(breakable), ax, ay, az, 150));
        g.badFaces.set(faceMesh(faceList(unbreakable), ax, ay, az, 120)); // under 113 the shader drops it
        g.absentFaces.set(faceMesh(faceList(absent), ax, ay, az, MISSING_ALPHA));
        g.validEdges.set(edgeMesh(edgeList(valid), ax, ay, az));
        g.missingEdges.set(edgeMesh(edgeList(lacking), ax, ay, az));
        g.badEdges.set(edgeMesh(edgeList(unbreakable), ax, ay, az));
        g.box.set(models ? edgeMesh(boxEdges(BlockPos.ZERO, max.subtract(min)), 0, 0, 0) : null);
        g.key = key;
        g.models = models;
        g.allModelled = allModelled;
        return g;
    }

    /**
     * Draws one uploaded buffer, tinted by the shader colour (vertices are white). Uses the plain
     * position/texture/colour shader with blending set by hand: shader packs handle that program without
     * needing the extra vertex attributes they expect from entity render types.
     */
    static void drawBuffer(Buf buf, ResourceLocation texture, Matrix4f view, float r, float g, float b) {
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
    static int[] faceList(List<BlockPos> positions) {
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

    static MeshData faceMesh(int[] faces, int ax, int ay, int az, int alpha) {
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
    static MeshData edgeMesh(int[] edges, int ax, int ay, int az) {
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
            return new AlphaVertexConsumer(delegate.getBuffer(renderType), alpha);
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
            return new TintedVertexConsumer(delegate.getBuffer(renderType), r, g, b, a);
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
