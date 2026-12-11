package io.github.watdafawx.shapewright.living;

/** Which member of a material family a generated cell wants; {@link Material} turns it into a block. */
public enum Part {
    /** The full block. */
    BASE,
    /** A weathered variant (mossy/cracked), or the full block where the family has none. */
    ACCENT,
    STAIRS,
    SLAB,
    WALL,
    FENCE,
    GATE,
    /** A pillar: the family's log (wood) or its chiseled/polished block (stone). */
    LOG,
    /** Glass pane. */
    PANE,
    DOOR,
    /** Lantern. */
    LAMP,
    /** The red stair runner: full block, stairs and slab. */
    RUNNER,
    RUNNER_STAIRS,
    RUNNER_SLAB
}
