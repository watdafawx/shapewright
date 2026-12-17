package io.github.watdafawx.shapewright.client.kit;

/**
 * A screen with its own GUI scale, independent of the game's. {@link KitScale} swaps the window's scale while such a
 * screen is open (and puts the game's back on the way out), using this binding. Every Shapewright screen implements it.
 */
public interface KitScaled {
    KitScaleBinding scaleBinding();
}
