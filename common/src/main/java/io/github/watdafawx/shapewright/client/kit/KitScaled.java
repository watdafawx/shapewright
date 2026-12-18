package io.github.watdafawx.shapewright.client.kit;

/**
 * A screen with its own GUI scale, independent of the game's. {@link KitScale} swaps the window's scale while such a
 * screen is open (and puts the game's back on the way out), using this binding. Every Shapewright screen implements it.
 */
public interface KitScaled {
    KitScaleBinding scaleBinding();

    /**
     * Whether Frosted Glass blurs the world behind this screen. False for a screen the player works in the world through (the world
     * editor, the docked shape panel): its panels are glass, but the world stays sharp.
     */
    default boolean blursWorld() {
        return true;
    }
}
