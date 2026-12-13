package io.github.watdafawx.shapewright.editor.server;

/** A running brush stroke (ground columns or 3D sculpt) that accepts more dabs until ended. */
interface BrushJob extends EditJob {

    int id();

    void dab(long dab);

    /** The client is still drawing, even if it has nowhere new to say. */
    void heard();
}
