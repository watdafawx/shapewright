package io.github.watdafawx.shapewright.buildpipeline;

import org.jetbrains.annotations.Nullable;

/**
 * Something else in the world moved with the anchor controls while it is active: the radial menu key belongs to its
 * tool bar (Shift + key still opens the menu) and the anchor nudge keys move it. The Drone Station's schematic uses
 * this while the player holds a linked Architect's Wand. Only one at a time; the anchored preview itself wins.
 */
public interface ExternalAnchor {

    /** Whether it takes the controls right now. */
    boolean active();

    /** Moves it relative to where the player looks: forward/right/up in blocks. */
    void nudgeRelative(int forward, int right, int up);

    /** Set by whoever provides one (client only). */
    final class Holder {
        private static @Nullable ExternalAnchor current;

        private Holder() {}

        public static void set(@Nullable ExternalAnchor anchor) {
            current = anchor;
        }

        /** The external anchor if it is active and nothing is anchored the ordinary way, else null. */
        public static @Nullable ExternalAnchor active() {
            ExternalAnchor a = current;
            return a != null && !BuildPipelineClient.previewLocked && a.active() ? a : null;
        }
    }
}
