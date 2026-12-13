package io.github.watdafawx.shapewright.editor.brush;

import java.util.Locale;

/** The editor's terrain brushes. Sent by ordinal: only append. */
public enum BrushTool {
    FLATTEN, RAISE, LOWER, SMOOTH, PAINT;

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }
}
