package io.github.watdafawx.shapewright.living;

import net.minecraft.core.Direction;

/**
 * One generated cell, independent of the material.
 *
 * @param facing stairs: the horizontal direction they climb towards. Doors and gates: the direction they face.
 *               Logs: their axis ({@code UP} = upright). Ignored otherwise.
 * @param top    slab: upper half. Stairs: upside down. Door: upper half. Lamp: hanging.
 */
public record Piece(Part part, Direction facing, boolean top) {

    public static final Piece BASE = of(Part.BASE);

    public static Piece of(Part part) {
        return new Piece(part, part == Part.LOG ? Direction.UP : Direction.NORTH, false);
    }

    public static Piece stairs(Direction ascending, boolean upsideDown) {
        return new Piece(Part.STAIRS, ascending, upsideDown);
    }

    public static Piece slab(boolean top) {
        return new Piece(Part.SLAB, Direction.NORTH, top);
    }
}
