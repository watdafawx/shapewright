package io.github.watdafawx.shapewright.palette;

import java.util.Locale;

/**
 * What a block does in a generated wall/floor palette. Six roles, in the order the palette screen draws them
 * (bottom of a wall to its lights). Pure; the lang keys are {@code shapewright.palette.gen.role.<name>} plus
 * {@code .short} (one letter), {@code .desc} (what it is) and {@code .example}.
 */
public enum GenRole {
    /** The heavy, dark course along the ground: plinth, footings, the floor's border. */
    FOUNDATION,
    /** The field: most of a wall's area, calm so the rest can be read against it. */
    MAIN,
    /** The main block's weathered twin: speckled into the field so it is not flat. */
    SECONDARY,
    /** Lines and frames: corners, cornices, window frames. Crisply lighter or darker than the main block. */
    TRIM,
    /** The rare colourful block: a banner, a door, a feature. */
    ACCENT,
    /** A block that gives off light, so rooms can be lit without torches. */
    LIGHTING;

    public static final int COUNT = values().length;

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public String nameKey() {
        return "shapewright.palette.gen.role." + key();
    }

    public String shortKey() {
        return nameKey() + ".short";
    }

    public String descKey() {
        return nameKey() + ".desc";
    }

    public String exampleKey() {
        return nameKey() + ".example";
    }

    /** The role a missing block is drawn as in the miniature (no light block: use the accent, then the main block). */
    public GenRole fallback() {
        return switch (this) {
            case LIGHTING -> ACCENT;
            case ACCENT, SECONDARY -> MAIN;
            case TRIM, FOUNDATION -> MAIN;
            case MAIN -> MAIN;
        };
    }
}
