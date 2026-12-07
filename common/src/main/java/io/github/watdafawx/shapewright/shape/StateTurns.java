package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.block.state.properties.SlabType;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Turns block states along with a shape. A turn around the vertical axis uses each block's own rotation
 * (stairs, doors, fences, rails), to the nearest quarter turn. A tipped shape can only turn what blocks
 * allow: facings and axes that have a matching value, and top/bottom halves when it ends upside down.
 */
final class StateTurns {

    private StateTurns() {}

    static Map<Cell, BlockState> apply(Map<Cell, BlockState> states, double rx, double ry, double rz) {
        boolean tipped = rx % 360 != 0 || rz % 360 != 0;
        Rotation flat = quarter(ry);
        if (!tipped && flat == Rotation.NONE) return states;
        Map<BlockState, BlockState> done = new IdentityHashMap<>();
        Map<Cell, BlockState> out = new HashMap<>(states.size() * 2);
        states.forEach((cell, state) -> out.put(cell,
                done.computeIfAbsent(state, s -> tipped ? tip(s, rx, ry, rz) : s.rotate(flat))));
        return out;
    }

    /** The quarter turn nearest to a turn around the vertical axis; positive degrees go counterclockwise. */
    static Rotation quarter(double ry) {
        return switch (Math.floorMod((int) Math.round(ry / 90), 4)) {
            case 1 -> Rotation.COUNTERCLOCKWISE_90;
            case 2 -> Rotation.CLOCKWISE_180;
            case 3 -> Rotation.CLOCKWISE_90;
            default -> Rotation.NONE;
        };
    }

    private static BlockState tip(BlockState state, double rx, double ry, double rz) {
        BlockState out = state;
        for (Property<?> property : state.getProperties()) {
            if (property instanceof DirectionProperty facing) {
                Direction to = turn(state.getValue(facing), rx, ry, rz);
                if (facing.getPossibleValues().contains(to)) out = out.setValue(facing, to);
            }
        }
        for (var axis : new EnumProperty<?>[]{
                BlockStateProperties.AXIS, BlockStateProperties.HORIZONTAL_AXIS}) {
            if (!state.hasProperty(axis)) continue;
            Direction.Axis from = (Direction.Axis) state.getValue(axis);
            Direction.Axis to = turn(Direction.get(Direction.AxisDirection.POSITIVE, from), rx, ry, rz).getAxis();
            if (axis == BlockStateProperties.AXIS) out = out.setValue(BlockStateProperties.AXIS, to);
            else if (to != Direction.Axis.Y) out = out.setValue(BlockStateProperties.HORIZONTAL_AXIS, to);
        }
        if (turn(Direction.UP, rx, ry, rz) == Direction.DOWN) {
            if (state.hasProperty(BlockStateProperties.HALF)) {
                out = out.setValue(BlockStateProperties.HALF, state.getValue(BlockStateProperties.HALF) == Half.TOP ? Half.BOTTOM : Half.TOP);
            }
            if (state.hasProperty(BlockStateProperties.SLAB_TYPE) && state.getValue(BlockStateProperties.SLAB_TYPE) != SlabType.DOUBLE) {
                out = out.setValue(BlockStateProperties.SLAB_TYPE,
                        state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.TOP ? SlabType.BOTTOM : SlabType.TOP);
            }
        }
        return out;
    }

    /** The direction nearest to where this one points after the turn. */
    static Direction turn(Direction direction, double rx, double ry, double rz) {
        double[] v = ShapeGenerator.turnedStep(rx, ry, rz, direction.getStepX(), direction.getStepY(), direction.getStepZ());
        return Direction.getNearest(v[0], v[1], v[2]);
    }
}
