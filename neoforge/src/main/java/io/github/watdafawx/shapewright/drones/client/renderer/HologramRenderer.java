package io.github.watdafawx.shapewright.drones.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.watdafawx.shapewright.drones.block.DroneStationBlock;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.construction.Hologram;
import io.github.watdafawx.shapewright.drones.client.WandControls;
import io.github.watdafawx.shapewright.drones.config.ClientConfig;
import io.github.watdafawx.shapewright.render.GhostPreview;
import net.minecraft.Util;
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

    /** A station's ghost blocks are freed after it hasn't been drawn for this long. */
    private static final long GHOST_IDLE_MILLIS = 15_000;

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            DroneStationRenderer.frustum.set(event.getProjectionMatrix().mul(event.getModelViewMatrix(), DroneStationRenderer.clip));
            renderGhosts(event);
            return;
        }
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) return;
        var stations = DroneStationBlockEntity.clientStations();
        if (stations.isEmpty()) return;

        Vec3 camera = event.getCamera().getPosition();
        double range = range(minecraft);
        PoseStack poseStack = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        boolean drew = false;

        for (DroneStationBlockEntity station : stations.toArray(DroneStationBlockEntity[]::new)) {
            if (station.isRemoved() || station.getLevel() != minecraft.level) continue;
            // Shows while previewing and stays up, unchanged, for the whole build (and while paused); gone when it ends.
            if (!(station.isPreviewing || station.isBuilding || station.isPaused())) continue;
            // The ghost blocks show it instead, before and during the build (see renderGhosts)
            if (ClientConfig.ghostBlocks()) continue;
            if (hiddenDuringBuild(station)) continue;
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

    /**
     * Before a build, the schematic as Shapewright's ghost blocks (with its glide and swing), while the station previews
     * it or the player holds a wand linked to it; with the wand's Position tool, also the box where it would go.
     */
    private static void renderGhosts(RenderLevelStageEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        long now = Util.getMillis();
        StationGhosts.collect(now, GHOST_IDLE_MILLIS);
        if (minecraft.level == null || !ClientConfig.ghostBlocks()) return;
        var stations = DroneStationBlockEntity.clientStations();
        DroneStationBlockEntity wanded = WandControls.movableStation();
        Vec3 camera = event.getCamera().getPosition();
        double range = range(minecraft);
        PoseStack poseStack = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        java.util.Set<BlockPos> seenLoaded = new java.util.HashSet<>();
        for (DroneStationBlockEntity station : stations.toArray(DroneStationBlockEntity[]::new)) {
            if (station.isRemoved() || station.getLevel() != minecraft.level) continue;
            seenLoaded.add(station.getBlockPos());
            boolean building = station.isBuilding || station.isPaused();
            // During a build it stays up (unless hidden from the station screen), the real blocks filling it in
            boolean hidden = building && hiddenDuringBuild(station);
            StationGhosts.sync(station, hidden);
            if (building ? hidden : !station.isPreviewing && station != wanded) continue;
            var blueprint = station.getBlueprint();
            if (blueprint == null) continue;
            GhostPreview ghost = StationGhosts.get(station, blueprint, now);
            if (ghost == null || ghost.model() == null || ghost.model().count() + ghost.model().missingCount() == 0) continue;
            BlockPos origin = station.getBlockPos().offset(station.getPreviewOffset());
            var model = ghost.model();
            AABB bounds = new AABB(origin.getX() + model.min().getX(), origin.getY() + model.min().getY(), origin.getZ() + model.min().getZ(),
                origin.getX() + model.max().getX() + 1, origin.getY() + model.max().getY() + 1, origin.getZ() + model.max().getZ() + 1);
            if (station == wanded) {
                BlockPos target = WandControls.positionOffset();
                if (target != null) {
                    ghost.renderBox(poseStack, camera.x, camera.y, camera.z, station.getBlockPos().offset(target), 1f, 0.84f, 0f);
                }
            }
            if (distanceSqr(bounds, camera) > range * range || !event.getFrustum().isVisible(bounds)) continue;
            // Shapewright's colours for an anchored preview's box
            ghost.setHideBuilt(building); // each block disappears as it is built
            // While building, a little smaller than a block so the placed blocks hide it rather than flicker with it
            ghost.render(poseStack, buffers, camera.x, camera.y, camera.z, origin, 0x68 / 255f, 0x86 / 255f, 0xC5 / 255f,
                building ? BUILDING_GHOST_SIZE : 1f, ClientConfig.previewOpacity());
        }

        // Keep rendering previews whose station chunk unloaded on the client while the player inspects a huge build
        for (StationGhosts.Entry cached : StationGhosts.cachedIn(minecraft.level.dimension())) {
            if (seenLoaded.contains(cached.stationPos)) continue;
            // The chunk is here and the station is not: it was broken (the block, as the entity can load a tick later)
            if (minecraft.level.isLoaded(cached.stationPos)
                    && !(minecraft.level.getBlockState(cached.stationPos).getBlock() instanceof DroneStationBlock)) {
                StationGhosts.remove(cached);
                continue;
            }
            if (!cached.previewing && !cached.building) continue;
            var model = cached.preview.model();
            if (model == null || model.count() + model.missingCount() == 0) continue;
            BlockPos origin = cached.stationPos.offset(cached.offset);
            AABB bounds = new AABB(origin.getX() + model.min().getX(), origin.getY() + model.min().getY(), origin.getZ() + model.min().getZ(),
                origin.getX() + model.max().getX() + 1, origin.getY() + model.max().getY() + 1, origin.getZ() + model.max().getZ() + 1);
            if (distanceSqr(bounds, camera) > range * range) continue;
            StationGhosts.touch(cached, now);
            if (!event.getFrustum().isVisible(bounds)) continue;
            cached.preview.setHideBuilt(cached.building);
            cached.preview.render(poseStack, buffers, camera.x, camera.y, camera.z, origin, 0x68 / 255f, 0x86 / 255f, 0xC5 / 255f,
                cached.building ? BUILDING_GHOST_SIZE : 1f, ClientConfig.previewOpacity());
        }
    }

    /** Ghost blocks during a build: inside the real blocks as they land. */
    private static final float BUILDING_GHOST_SIZE = 0.96f;

    /** How far away a hologram is drawn (to its nearest edge): the render distance, or the configured range if further. */
    static double range(Minecraft minecraft) {
        return Math.max(minecraft.options.getEffectiveRenderDistance() * 16.0 + 32.0, ClientConfig.hologramRange());
    }

    /** The player hid this station's hologram for the build; forgotten once the build ends, so the next one shows. */
    private static boolean hiddenDuringBuild(DroneStationBlockEntity station) {
        if (!station.isBuilding && !station.isPaused()) {
            station.setClientHideHologram(false);
            return false;
        }
        return station.isClientHideHologram();
    }

    private static double distanceSqr(AABB box, Vec3 p) {
        double dx = Math.max(0, Math.max(box.minX - p.x, p.x - box.maxX));
        double dy = Math.max(0, Math.max(box.minY - p.y, p.y - box.maxY));
        double dz = Math.max(0, Math.max(box.minZ - p.z, p.z - box.maxZ));
        return dx * dx + dy * dy + dz * dz;
    }
}
