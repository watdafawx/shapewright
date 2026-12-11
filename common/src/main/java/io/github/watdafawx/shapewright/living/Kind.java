package io.github.watdafawx.shapewright.living;

import java.util.List;
import java.util.Locale;

/**
 * What a living build is. Style order is saved and sent as an index: only append.
 */
public enum Kind {
    /** height = wall height, width = thickness. The only kind that takes {@link Opening}s. */
    WALL(4, 1, 16, 1, 1, 3, "brick", "battlements", "rubble", "colonnade", "timber"),
    /** height = railing height; width unused (always 1). */
    FENCE(1, 1, 3, 1, 1, 1, "post_rail", "stone_rail", "log_fence", "lamp_rail", "balustrade"),
    /** height unused (the rise comes from the points); width = stair width. */
    STAIRS(1, 1, 1, 3, 1, 7, "solid", "floating", "runner", "railed", "grand"),
    /** height = how far arches / supports reach below the deck; width = deck width. */
    BRIDGE(4, 1, 12, 3, 2, 7, "arched", "trestle", "rope");

    public final int defaultHeight, minHeight, maxHeight, defaultWidth, minWidth, maxWidth;
    private final List<String> styles;

    Kind(int defaultHeight, int minHeight, int maxHeight, int defaultWidth, int minWidth, int maxWidth, String... styles) {
        this.defaultHeight = defaultHeight;
        this.minHeight = minHeight;
        this.maxHeight = maxHeight;
        this.defaultWidth = defaultWidth;
        this.minWidth = minWidth;
        this.maxWidth = maxWidth;
        this.styles = List.of(styles);
    }

    public int styleCount() {
        return styles.size();
    }

    public String style(int index) {
        return styles.get(Math.floorMod(index, styles.size()));
    }

    public String translationKey() {
        return "shapewright.living.kind." + name().toLowerCase(Locale.ROOT);
    }

    public String styleKey(int index) {
        return "shapewright.living.style." + name().toLowerCase(Locale.ROOT) + "." + style(index);
    }

    public static Kind byName(String name) {
        for (Kind k : values()) if (k.name().equals(name)) return k;
        return WALL;
    }
}
