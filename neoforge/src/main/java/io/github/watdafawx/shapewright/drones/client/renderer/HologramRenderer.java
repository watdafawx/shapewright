package io.github.watdafawx.shapewright.drones.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.construction.Hologram;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * Draws every station's preview hologram from the world-render event, not from {@link DroneStationRenderer}.
 *
 * A block entity renderer only runs once its chunk section has been compiled, which happens when that section has
 * been on screen. A schematic hundreds of blocks tall rises far above its station, so you can easily stand looking at
 * where the build will go without the station block ever having been in view, and the whole hologram would be missing.
 * Here each hologram is culled against its own bounds instead.
 */
public final class HologramRenderer {

    private HologramRenderer() {}

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) return;
        var stations = DroneStationBlockEntity.clientStations();
        if (stations.isEmpty()) return;

        Vec3 camera = event.getCamera().getPosition();
        double range = minecraft.options.getEffectiveRenderDistance() * 16.0 + 32.0;
        PoseStack poseStack = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        boolean drew = false;

        for (DroneStationBlockEntity station : stations.toArray(DroneStationBlockEntity[]::new)) {
            if (station.isRemoved() || station.getLevel() != minecraft.level) continue;
            // Shows while previewing and stays up, unchanged, for the whole build (and while paused); gone when it ends.
            if (!(station.isPreviewing || station.isBuilding || station.isPaused())) continue;
            Hologram.Wireframe wireframe = station.getWireframe(); // also starts/collects the background build
            if (wireframe == null) continue;
            BlockPos origin = station.getBlockPos();
            AABB bounds = new AABB(
                origin.getX() + wireframe.min().getX(), origin.getY() + wireframe.min().getY(), origin.getZ() + wireframe.min().getZ(),
                origin.getX() + wireframe.max().getX() + 1, origin.getY() + wireframe.max().getY() + 1, origin.getZ() + wireframe.max().getZ() + 1);
            if (distanceSqr(bounds, camera) > range * range || !event.getFrustum().isVisible(bounds)) continue;

            poseStack.pushPose();
            poseStack.translate(origin.getX() - camera.x, origin.getY() - camera.y, origin.getZ() - camera.z);
            DroneStationRenderer.drawWireframe(poseStack, buffers, wireframe);
            poseStack.popPose();
            drew = true;
        }
        if (drew) {
            buffers.endBatch(DroneStationRenderer.WireLines.WIREFRAME);
            buffers.endBatch(DroneStationRenderer.WireLines.BOUNDS);
        }
    }

    private static double distanceSqr(AABB box, Vec3 p) {
        double dx = Math.max(0, Math.max(box.minX - p.x, p.x - box.maxX));
        double dy = Math.max(0, Math.max(box.minY - p.y, p.y - box.maxY));
        double dz = Math.max(0, Math.max(box.minZ - p.z, p.z - box.maxZ));
        return dx * dx + dy * dy + dz * dz;
    }
}
