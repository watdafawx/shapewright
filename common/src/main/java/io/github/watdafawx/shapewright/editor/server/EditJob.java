package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.utilities.BuildQueue;

/** A running edit of the world editor, as the Stop and Undo buttons see it. */
interface EditJob extends BuildQueue.Bulk {

    /** Whether the edit has changed anything, and so has its place in the history. */
    boolean recorded();

    /** Stops where it is. What was changed stays, in the history. */
    void cancel();
}
