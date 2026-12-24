package io.github.watdafawx.shapewright.drones.construction;

/** What a build does about blocks that are already where the schematic wants to place something. */
public enum ObstacleMode {
    /** Don't start (and stop) if anything is in the way. Never touches blocks the schematic doesn't own. */
    STOP("Don't build", "If anything is in the way, the build won't start."),
    /** Leave anything in the way alone and skip those spots; build everything else. */
    BUILD_AROUND("Build around them", "Spots with something in the way are skipped; everything else gets built."),
    /** Remove anything in the way first (drops go into the ME network). */
    CLEAR("Clear everything", "The schematic's whole box is emptied first, where it has air too; drops go into the ME network."),
    /** Remove only what stands where the schematic puts a block; its air leaves the world as it is. */
    CLEAR_CONFLICTS("Clear conflicts", "Only what stands where a block goes is removed, into the ME network. "
            + "Where the schematic has air, the world is left as it is.");
    // New ones go last: stations and packets keep the position

    private static final ObstacleMode[] VALUES = values();

    private final String label;
    private final String description;

    ObstacleMode(String label, String description) {
        this.label = label;
        this.description = description;
    }

    /** Whether building this way may break blocks (the server can switch that off). */
    public boolean breaks() { return this == CLEAR || this == CLEAR_CONFLICTS; }

    public String label() { return this.label; }
    public String description() { return this.description; }

    public ObstacleMode next() {
        return VALUES[(ordinal() + 1) % VALUES.length];
    }

    public static ObstacleMode byOrdinal(int ordinal) {
        return ordinal >= 0 && ordinal < VALUES.length ? VALUES[ordinal] : STOP;
    }
}
