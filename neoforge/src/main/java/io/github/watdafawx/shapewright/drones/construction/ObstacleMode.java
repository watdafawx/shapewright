package io.github.watdafawx.shapewright.drones.construction;

/** What a build does about blocks that are already where the schematic wants to place something. */
public enum ObstacleMode {
    /** Don't start (and stop) if anything is in the way. Never touches blocks the schematic doesn't own. */
    STOP("Don't build", "If anything is in the way, the build won't start."),
    /** Leave anything in the way alone and skip those spots; build everything else. */
    BUILD_AROUND("Build around them", "Spots with something in the way are skipped; everything else gets built."),
    /** Remove anything in the way first (drops go into the ME network). */
    CLEAR("Clear them", "Anything in the way is removed first; drops go into the ME network.");

    private static final ObstacleMode[] VALUES = values();

    private final String label;
    private final String description;

    ObstacleMode(String label, String description) {
        this.label = label;
        this.description = description;
    }

    public String label() { return this.label; }
    public String description() { return this.description; }

    public ObstacleMode next() {
        return VALUES[(ordinal() + 1) % VALUES.length];
    }

    public static ObstacleMode byOrdinal(int ordinal) {
        return ordinal >= 0 && ordinal < VALUES.length ? VALUES[ordinal] : STOP;
    }
}
