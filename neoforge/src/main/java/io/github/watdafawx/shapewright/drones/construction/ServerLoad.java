package io.github.watdafawx.shapewright.drones.construction;

import io.github.watdafawx.shapewright.drones.config.StationConfig;

/**
 * How much of each server tick a station with acceleration cards may take, busy server or not. The cards say how many
 * drones it may send; this keeps a very strong card from stalling the server.
 */
public enum ServerLoad {
    LOW("Low"),
    MEDIUM("Medium"),
    HIGH("High");

    private static final ServerLoad[] VALUES = values();

    private final String label;

    ServerLoad(String label) {
        this.label = label;
    }

    public String label() { return this.label; }

    /** Milliseconds of each tick (server config). */
    public double millis() {
        return switch (this) {
            case LOW -> StationConfig.lowLoadMs();
            case MEDIUM -> StationConfig.mediumLoadMs();
            case HIGH -> StationConfig.highLoadMs();
        };
    }

    public ServerLoad next() {
        return VALUES[(ordinal() + 1) % VALUES.length];
    }

    public static ServerLoad byOrdinal(int ordinal) {
        return ordinal >= 0 && ordinal < VALUES.length ? VALUES[ordinal] : LOW;
    }
}
