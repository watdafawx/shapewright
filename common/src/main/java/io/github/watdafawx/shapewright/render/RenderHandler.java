package io.github.watdafawx.shapewright.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.SoundType;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipeline;
import io.github.watdafawx.shapewright.editor.client.EditorSession;
import io.github.watdafawx.shapewright.editor.client.SelectionRenderer;
import io.github.watdafawx.shapewright.hud.BuildHud;
import io.github.watdafawx.shapewright.living.client.LivingClient;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Top-level render orchestrator.
 * Routes into {@link BlockPreviewRenderer} for block visuals and
 * {@link ModifierRenderer} for modifier overlays, while owning the
 * non-visual feedback (sound effects, the HUD's size readout).
 */
public class RenderHandler {

    private static int lastPreviewSize = 0;
    /** Block count and size of the shape being drawn, for the HUD. */
    private static @Nullable Component readout;

    // =========================================================================
    // World rendering entry point (called from loader hooks)
    // =========================================================================

    public static void onRenderLevel(PoseStack poseStack, MultiBufferSource.BufferSource bufferSource,
                                      double camX, double camY, double camZ) {
        // In the world editor only its selection is drawn: the previews follow where the player looks
        if (EditorSession.isOpen()) {
            BuildAnimations.render(poseStack, bufferSource, camX, camY, camZ);
            SelectionRenderer.render(poseStack, camX, camY, camZ);
            io.github.watdafawx.shapewright.editor.client.ViewRenderer.render(poseStack, camX, camY, camZ);
            return;
        }
        io.github.watdafawx.shapewright.living.client.LivingClient.renderWorld(poseStack, bufferSource, camX, camY, camZ);
        // Always render modifier overlays (mirrors, radial boundaries).
        ModifierRenderer.render(poseStack, bufferSource, camX, camY, camZ);

        // Blocks the server is about to place
        BuildAnimations.render(poseStack, bufferSource, camX, camY, camZ);

        // Block preview + feedback
        BlockPreviewRenderer.render(poseStack, bufferSource, camX, camY, camZ);
        ClipboardRenderer.render(poseStack, camX, camY, camZ);
        RoomGuides.render(poseStack, bufferSource, camX, camY, camZ);
    }

    // =========================================================================
    // HUD rendering entry point
    // =========================================================================

    public static void onRenderGui(GuiGraphics graphics) {
        if (EditorSession.isOpen()) return;
        RoomGuides.renderHud(graphics);
        // One thing above the hotbar at a time: the hammer's HUD, or the build modes'
        if (LivingClient.isHoldingHammer()) LivingClient.renderHud(graphics);
        else BuildHud.render(graphics, readout);
    }

    // =========================================================================
    // Sound + action-bar feedback (called from BlockPreviewRenderer)
    // =========================================================================

    /**
     * Called by {@link BlockPreviewRenderer#render} each frame with the
     * current preview positions so that sound + action-bar stay in sync.
     */
    static void updateFeedback(List<BlockPos> positions, boolean sequenceActive,
                                BuildPipeline.BuildState pendingAction) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;

        boolean isBreaking = pendingAction == BuildPipeline.BuildState.BREAKING;

        // Sound tick on preview size change.
        if (sequenceActive && positions.size() != lastPreviewSize) {
            SoundType soundType = isBreaking
                    ? mc.level.getBlockState(positions.getFirst()).getSoundType()
                    : (mc.player.getMainHandItem().getItem() instanceof BlockItem blockItem
                            ? blockItem.getBlock().defaultBlockState().getSoundType()
                            : SoundType.STONE);
            var sound = isBreaking ? soundType.getBreakSound() : soundType.getPlaceSound();
            mc.level.playLocalSound(positions.getFirst(), sound, SoundSource.BLOCKS,
                    soundType.getVolume() * 0.25f, soundType.getPitch(), false);
        }
        lastPreviewSize = positions.size();

        readout = sequenceActive && !positions.isEmpty() ? describe(positions) : null;
    }

    private static Component describe(List<BlockPos> positions) {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockPos pos : positions) {
            if (pos.getX() < minX) minX = pos.getX();
            if (pos.getX() > maxX) maxX = pos.getX();
            if (pos.getY() < minY) minY = pos.getY();
            if (pos.getY() > maxY) maxY = pos.getY();
            if (pos.getZ() < minZ) minZ = pos.getZ();
            if (pos.getZ() > maxZ) maxZ = pos.getZ();
        }
        String size = java.util.stream.IntStream.of(maxX - minX + 1, maxY - minY + 1, maxZ - minZ + 1)
                .filter(d -> d > 1).mapToObj(Integer::toString).collect(java.util.stream.Collectors.joining("×"));
        if (positions.size() == 1) return Component.translatable("shapewright.hud.one_block");
        return size.contains("×") ? Component.translatable("shapewright.hud.blocks_size", positions.size(), size)
                : Component.translatable("shapewright.hud.blocks", positions.size());
    }

    static void resetPreviewSize() {
        lastPreviewSize = 0;
        readout = null;
    }
}
