package io.github.watdafawx.shapewright.editor;

import io.github.watdafawx.shapewright.clipboard.Clip;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

/**
 * Where else an editor edit is made: mirrored or turned about an upright line.
 *
 * @param x2 twice the line's x, so it can run through the middle of a block (odd) or along its edge (even)
 * @param z2 twice the line's z
 */
public record Symmetry(Mode mode, int x2, int z2) {

    public enum Mode { NONE, EAST_WEST, NORTH_SOUTH, BOTH, HALF_TURN, QUARTER_TURNS }

    public static final Symmetry NONE = new Symmetry(Mode.NONE, 0, 0);

    public Symmetry {
        // A quarter turn only lands blocks on blocks when the line goes through a middle or a corner
        if (mode == Mode.QUARTER_TURNS && ((x2 - z2) & 1) != 0) z2++;
    }

    public boolean on() {
        return mode != Mode.NONE;
    }

    /** The other places, each as what to do to a block on the worked side to get it there. */
    public List<Image> images() {
        Clip.Transform none = Clip.Transform.NONE;
        return switch (mode) {
            case NONE -> List.of();
            case EAST_WEST -> List.of(new Image(none.flip(Direction.Axis.X), x2, z2));
            case NORTH_SOUTH -> List.of(new Image(none.flip(Direction.Axis.Z), x2, z2));
            case BOTH -> List.of(new Image(none.flip(Direction.Axis.X), x2, z2), new Image(none.flip(Direction.Axis.Z), x2, z2),
                    new Image(none.turn(2), x2, z2));
            case HALF_TURN -> List.of(new Image(none.turn(2), x2, z2));
            case QUARTER_TURNS -> {
                List<Image> turns = new ArrayList<>();
                for (int i = 1; i < 4; i++) turns.add(new Image(none.turn(i), x2, z2));
                yield turns;
            }
        };
    }

    public record Image(Clip.Transform turned, int x2, int z2) {

        /** Where a position on the worked side is over here. */
        public BlockPos at(BlockPos pos) {
            // Measured from the line in half blocks: the mirrored transforms flip x first, then turn
            int dx = 2 * pos.getX() + 1 - x2, dz = 2 * pos.getZ() + 1 - z2;
            if (turned.mirrored()) dx = -dx;
            for (int i = 0; i < turned.turns(); i++) {
                int was = dx;
                dx = -dz;
                dz = was;
            }
            return new BlockPos(Math.floorDiv(x2 + dx - 1, 2), pos.getY(), Math.floorDiv(z2 + dz - 1, 2));
        }

        public BlockState turn(BlockState state) {
            return turned.apply(state);
        }
    }
}
