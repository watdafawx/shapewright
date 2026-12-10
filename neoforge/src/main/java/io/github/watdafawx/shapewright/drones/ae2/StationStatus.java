package io.github.watdafawx.shapewright.drones.ae2;

/**
 * What a Drone Station is currently able to do. Computed on the server and synced to clients
 * for the floating display and the GUI.
 */
public enum StationStatus {
    /** Connected, powered, has a channel; nothing is blocking the drones. */
    OK,
    /** Not attached to any ME network. */
    NO_NETWORK,
    /** The ME network has no power. */
    NO_POWER,
    /** The network is powered but the station didn't get a channel (or the grid is still booting). */
    NO_CHANNEL,
    /** Not enough stored AE to keep the drones in the air. */
    LOW_POWER,
    /** A block is missing from the network and nothing can craft it. Waits until it shows up. */
    WAITING_ITEMS,
    /** A block is missing but an auto-crafting job for it is running or being planned. */
    CRAFTING,
    /** A crafting job couldn't start: no free / big enough crafting CPU. */
    NO_CRAFTING_CPU,
    /** The network knows a pattern, but can't craft it (missing ingredients). */
    CANT_CRAFT;

    private static final StationStatus[] VALUES = values();

    public static StationStatus byOrdinal(int ordinal) {
        return ordinal >= 0 && ordinal < VALUES.length ? VALUES[ordinal] : OK;
    }

    /** Problems with the network connection itself (as opposed to a specific missing item). */
    public boolean isNetworkProblem() {
        return this == NO_NETWORK || this == NO_POWER || this == NO_CHANNEL;
    }
}
