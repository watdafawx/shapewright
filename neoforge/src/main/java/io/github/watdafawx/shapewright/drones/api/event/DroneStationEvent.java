package io.github.watdafawx.shapewright.drones.api.event;

import io.github.watdafawx.shapewright.drones.Drones;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.construction.ObstacleMode;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Events a Drone Station posts on {@link NeoForge#EVENT_BUS} (server side only), so other mods and KubeJS scripts
 * can watch builds and veto parts of them. The KubeJS plugin ({@code compat.kubejs}) forwards each of these to a
 * script event in the {@code ShapewrightDroneEvents} group; Java mods can listen to them directly.
 *
 * <p>Every event knows its station, level and the player the build runs as. That player is only non-null while
 * they're online: a build keeps going (as a fake player with their UUID) after its builder logs off.
 */
public abstract class DroneStationEvent extends Event {

    private final DroneStationBlockEntity station;
    private final ServerLevel level;
    @Nullable private final UUID builderId;

    protected DroneStationEvent(DroneStationBlockEntity station, ServerLevel level, @Nullable UUID builderId) {
        this.station = station;
        this.level = level;
        this.builderId = builderId;
    }

    public DroneStationBlockEntity getStation() { return this.station; }
    public ServerLevel getLevel() { return this.level; }
    public BlockPos getStationPos() { return this.station.getBlockPos(); }
    /** File name of the schematic being built, like "house.litematic". */
    public String getSchematicName() { return this.station.getBlueprintName(); }
    /** UUID of the player the drones act as (claims and protection judge them as this player). */
    @Nullable public UUID getBuilderId() { return this.builderId; }

    /** The builder, if they're online right now. */
    @Nullable
    public ServerPlayer getPlayer() {
        return this.builderId == null ? null : this.level.getServer().getPlayerList().getPlayer(this.builderId);
    }

    /**
     * Posts an event, never letting a broken listener take the station (or the server) down with it: a listener that
     * throws is logged and the event goes on as it stood when the error happened.
     */
    public static <E extends DroneStationEvent> E post(E event) {
        try {
            NeoForge.EVENT_BUS.post(event);
        } catch (RuntimeException e) {
            Drones.LOGGER.error("Shapewright Drones: a listener for {} threw an error", event.getClass().getSimpleName(), e);
        }
        return event;
    }

    // ------------------------------------------------------------------ build lifecycle

    /**
     * A player pressed Build (or Resume Build) and the station is about to survey the area. Cancel it to refuse the
     * build; the player is told {@link #getCancelMessage()}.
     */
    public static class BuildStarted extends DroneStationEvent implements ICancellableEvent {
        private final boolean resuming;
        private final boolean opOverride;
        private final ObstacleMode obstacleMode;
        private String cancelMessage = "The server didn't allow this build.";

        public BuildStarted(DroneStationBlockEntity station, ServerLevel level, ServerPlayer player, boolean resuming,
                            boolean opOverride, ObstacleMode obstacleMode) {
            super(station, level, player.getUUID());
            this.resuming = resuming;
            this.opOverride = opOverride;
            this.obstacleMode = obstacleMode;
        }

        /** A paused build being resumed (it keeps its own settings). */
        public boolean isResuming() { return this.resuming; }
        /** An OP override build: no network, power or items involved. */
        public boolean isOpOverride() { return this.opOverride; }
        /** What happens to blocks in the way: STOP ("Don't build"), BUILD_AROUND, CLEAR or CLEAR_CONFLICTS. */
        public ObstacleMode getObstacleMode() { return this.obstacleMode; }
        public String getCancelMessage() { return this.cancelMessage; }
        /** What the player is told if the build is cancelled. */
        public void setCancelMessage(String message) { this.cancelMessage = message == null ? "" : message; }
    }

    /** How a build ended. */
    public enum Outcome {
        /** Everything that could be built was built. */
        COMPLETED,
        /** A drone was refused (a claim, something in the way, outside the world) and the build stopped there. */
        HALTED,
        /** A player pressed Stop Build or Cancel Build, or the station was broken. */
        CANCELLED,
        /** The station ran into an error and stopped its build (details are in the server log). */
        ERROR
    }

    /** A build ended, one way or another. Fired once per build, after the station has cleaned up. */
    public static class BuildFinished extends DroneStationEvent {
        private final Outcome outcome;
        @Nullable private final String message;
        private final int blocksTotal;
        private final int skippedMaterials, skippedObstructed, skippedProtected, skippedByEvents;

        public BuildFinished(DroneStationBlockEntity station, ServerLevel level, @Nullable UUID builderId, Outcome outcome,
                             @Nullable String message, int blocksTotal, int skippedMaterials, int skippedObstructed,
                             int skippedProtected, int skippedByEvents) {
            super(station, level, builderId);
            this.outcome = outcome;
            this.message = message;
            this.blocksTotal = blocksTotal;
            this.skippedMaterials = skippedMaterials;
            this.skippedObstructed = skippedObstructed;
            this.skippedProtected = skippedProtected;
            this.skippedByEvents = skippedByEvents;
        }

        public Outcome getOutcome() { return this.outcome; }
        public boolean isCompleted() { return this.outcome == Outcome.COMPLETED; }
        /** Why a halted build stopped, or null. */
        @Nullable public String getMessage() { return this.message; }
        /** Blocks the build set out to place or clear. */
        public int getBlocksTotal() { return this.blocksTotal; }
        /** Blocks left out because the player skipped their material. */
        public int getSkippedMaterials() { return this.skippedMaterials; }
        /** Blocks left out because something was in the way ("Build around them"). */
        public int getSkippedObstructed() { return this.skippedObstructed; }
        /** Blocks left out because their spot holds bedrock, an ME block or a drone_proof block. */
        public int getSkippedProtected() { return this.skippedProtected; }
        /** Blocks left out because a {@link BlockPlaced} or {@link BlockCleared} listener cancelled them. */
        public int getSkippedByEvents() { return this.skippedByEvents; }
    }

    /** Why a build can't go on by itself. */
    public enum BlockedReason {
        /** Interrupted (part of the area unloaded...): it waits for a player to press Resume Build. */
        PAUSED,
        /** A drone was refused and the build stopped; {@link BuildFinished} with HALTED follows. */
        HALTED,
        /** "Blocks in the way: Don't build" found blocks in the way, so the build never started. */
        OBSTRUCTED
    }

    /** A build is blocked: paused, halted, or refused to start because of blocks in the way. */
    public static class BuildBlocked extends DroneStationEvent {
        private final BlockedReason reason;
        private final String message;

        public BuildBlocked(DroneStationBlockEntity station, ServerLevel level, @Nullable UUID builderId, BlockedReason reason, String message) {
            super(station, level, builderId);
            this.reason = reason;
            this.message = message;
        }

        public BlockedReason getReason() { return this.reason; }
        /** The explanation the player is shown. */
        public String getMessage() { return this.message; }
    }

    // ------------------------------------------------------------------ per block

    /**
     * A construction drone has arrived and is about to place a block. Cancel it to leave this spot out of the build:
     * the drone's materials go back to the network and the build carries on. Fired before claim checks, so a
     * block that passes here can still be refused by a protection mod.
     */
    public static class BlockPlaced extends DroneStationEvent implements ICancellableEvent {
        private final BlockPos pos;
        private final BlockState state;

        public BlockPlaced(DroneStationBlockEntity station, ServerLevel level, @Nullable UUID builderId, BlockPos pos, BlockState state) {
            super(station, level, builderId);
            this.pos = pos;
            this.state = state;
        }

        /** Where the block goes. */
        public BlockPos getPos() { return this.pos; }
        /** The block about to be placed (already rotated to match the build). */
        public BlockState getState() { return this.state; }
    }

    /**
     * A destruction drone is about to break a block (clearing the area, or a block in the way). Cancel it to leave the
     * block alone; if it stood where the schematic wants a block, that block is left out.
     */
    public static class BlockCleared extends DroneStationEvent implements ICancellableEvent {
        private final BlockPos pos;
        private final BlockState state;

        public BlockCleared(DroneStationBlockEntity station, ServerLevel level, @Nullable UUID builderId, BlockPos pos, BlockState state) {
            super(station, level, builderId);
            this.pos = pos;
            this.state = state;
        }

        public BlockPos getPos() { return this.pos; }
        /** The block about to be broken. */
        public BlockState getState() { return this.state; }
    }
}
