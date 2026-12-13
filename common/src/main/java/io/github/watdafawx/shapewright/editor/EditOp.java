package io.github.watdafawx.shapewright.editor;

/** What an editor edit does to the selection. Sent by ordinal: only append. */
public enum EditOp {
    FILL,
    DELETE,
    REPLACE,
    /** Takes the water and lava out, and the plants that only live in it. */
    DRAIN,
    PALETTE,
    FAMILY,
    WATER,
    LAVA,
    HOLLOW,
    HOLES,
    GRAVITY,
    SNOW
}
