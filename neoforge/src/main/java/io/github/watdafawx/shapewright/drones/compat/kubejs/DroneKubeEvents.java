package io.github.watdafawx.shapewright.drones.compat.kubejs;

import dev.latvian.mods.kubejs.event.EventGroup;
import dev.latvian.mods.kubejs.event.EventHandler;
import dev.latvian.mods.kubejs.level.KubeLevelEvent;
import io.github.watdafawx.shapewright.drones.api.event.DroneStationEvent;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * The {@code ShapewrightDroneEvents} group for server scripts. Each script event wraps a {@link DroneStationEvent};
 * the getters here are what scripts see ({@code event.player}, {@code event.pos}, ...). Events that can be
 * cancelled ({@code event.cancel()}) are registered with {@code hasResult()}.
 *
 * <pre>
 * ShapewrightDroneEvents.buildStarted(event =&gt; { ... })   // cancellable
 * ShapewrightDroneEvents.buildFinished(event =&gt; { ... })
 * ShapewrightDroneEvents.buildBlocked(event =&gt; { ... })
 * ShapewrightDroneEvents.blockPlaced(event =&gt; { ... })    // cancellable
 * ShapewrightDroneEvents.blockCleared(event =&gt; { ... })   // cancellable
 * </pre>
 */
public final class DroneKubeEvents {

    private DroneKubeEvents() {}

    public static final EventGroup GROUP = EventGroup.of("ShapewrightDroneEvents");

    public static final EventHandler BUILD_STARTED = GROUP.server("buildStarted", () -> BuildStarted.class).hasResult();
    public static final EventHandler BUILD_FINISHED = GROUP.server("buildFinished", () -> BuildFinished.class);
    public static final EventHandler BUILD_BLOCKED = GROUP.server("buildBlocked", () -> BuildBlocked.class);
    public static final EventHandler BLOCK_PLACED = GROUP.server("blockPlaced", () -> BlockPlaced.class).hasResult();
    public static final EventHandler BLOCK_CLEARED = GROUP.server("blockCleared", () -> BlockCleared.class).hasResult();

    /** What every Shapewright Drones script event has: the station, its level and position, the builder and schematic. */
    public abstract static class StationKubeEvent implements KubeLevelEvent {
        protected final DroneStationEvent event;

        protected StationKubeEvent(DroneStationEvent event) {
            this.event = event;
        }

        @Override
        public Level getLevel() { return this.event.getLevel(); }
        /** The Drone Station block entity. Safe to call: isBuilding(), isPaused(), getBuildLaunched(), getBuildTotal()... */
        public DroneStationBlockEntity getStation() { return this.event.getStation(); }
        public BlockPos getStationPos() { return this.event.getStationPos(); }
        /** The builder if they are online, else null. */
        @Nullable public ServerPlayer getPlayer() { return this.event.getPlayer(); }
        /** The builder's UUID as a string, or "" if unknown. Works while they're offline too. */
        public String getPlayerId() { return this.event.getBuilderId() == null ? "" : this.event.getBuilderId().toString(); }
        public String getSchematicName() { return this.event.getSchematicName(); }
    }

    public static class BuildStarted extends StationKubeEvent {
        private final DroneStationEvent.BuildStarted started;

        public BuildStarted(DroneStationEvent.BuildStarted event) {
            super(event);
            this.started = event;
        }

        public boolean isResuming() { return this.started.isResuming(); }
        public boolean isOpOverride() { return this.started.isOpOverride(); }
        /** "STOP", "BUILD_AROUND", "CLEAR" or "CLEAR_CONFLICTS". */
        public String getObstacleMode() { return this.started.getObstacleMode().name(); }
        /** What the player is told when a script cancels the build. */
        public void setCancelMessage(String message) { this.started.setCancelMessage(message); }
    }

    public static class BuildFinished extends StationKubeEvent {
        private final DroneStationEvent.BuildFinished finished;

        public BuildFinished(DroneStationEvent.BuildFinished event) {
            super(event);
            this.finished = event;
        }

        /** "COMPLETED", "HALTED", "CANCELLED" or "ERROR". */
        public String getOutcome() { return this.finished.getOutcome().name(); }
        public boolean isCompleted() { return this.finished.isCompleted(); }
        @Nullable public String getMessage() { return this.finished.getMessage(); }
        public int getBlocksTotal() { return this.finished.getBlocksTotal(); }
        public int getSkippedMaterials() { return this.finished.getSkippedMaterials(); }
        public int getSkippedObstructed() { return this.finished.getSkippedObstructed(); }
        public int getSkippedProtected() { return this.finished.getSkippedProtected(); }
        public int getSkippedByEvents() { return this.finished.getSkippedByEvents(); }
    }

    public static class BuildBlocked extends StationKubeEvent {
        private final DroneStationEvent.BuildBlocked blocked;

        public BuildBlocked(DroneStationEvent.BuildBlocked event) {
            super(event);
            this.blocked = event;
        }

        /** "PAUSED", "HALTED" or "OBSTRUCTED". */
        public String getReason() { return this.blocked.getReason().name(); }
        public String getMessage() { return this.blocked.getMessage(); }
    }

    public static class BlockPlaced extends StationKubeEvent {
        private final DroneStationEvent.BlockPlaced placed;

        public BlockPlaced(DroneStationEvent.BlockPlaced event) {
            super(event);
            this.placed = event;
        }

        public BlockPos getPos() { return this.placed.getPos(); }
        public BlockState getState() { return this.placed.getState(); }
        /** The block's id, like "minecraft:oak_planks". */
        public String getBlockId() { return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(this.placed.getState().getBlock()).toString(); }
    }

    public static class BlockCleared extends StationKubeEvent {
        private final DroneStationEvent.BlockCleared cleared;

        public BlockCleared(DroneStationEvent.BlockCleared event) {
            super(event);
            this.cleared = event;
        }

        public BlockPos getPos() { return this.cleared.getPos(); }
        public BlockState getState() { return this.cleared.getState(); }
        public String getBlockId() { return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(this.cleared.getState().getBlock()).toString(); }
    }
}
