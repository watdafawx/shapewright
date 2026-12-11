package io.github.watdafawx.shapewright.living;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.WallSide;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** A spec turned into real block states: what the ghost shows and what the server places. */
public record Blueprint(Map<BlockPos, BlockState> blocks, Set<BlockPos> clear) {

    public static Blueprint of(Spec spec) {
        Material material = Material.of(spec.material());
        Plan plan = Generator.generate(spec);
        Map<BlockPos, BlockState> blocks = new LinkedHashMap<>();
        plan.pieces().forEach((pos, piece) -> blocks.put(pos, material.state(piece)));
        connect(blocks);
        return new Blueprint(blocks, plan.clear());
    }

    /**
     * Joins fences, panes and walls to their neighbours within the build, so the ghost looks like the result.
     * The server lets the game redo this against the real world after placing.
     */
    private static void connect(Map<BlockPos, BlockState> blocks) {
        for (var e : blocks.entrySet()) {
            BlockState state = e.getValue();
            if (state.getBlock() instanceof FenceBlock || state.getBlock() instanceof IronBarsBlock) {
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    var property = net.minecraft.world.level.block.PipeBlock.PROPERTY_BY_DIRECTION.get(d);
                    if (state.hasProperty(property)) {
                        state = state.setValue(property, joins(blocks.get(e.getKey().relative(d))));
                    }
                }
            } else if (state.getBlock() instanceof WallBlock) {
                boolean n = joins(blocks.get(e.getKey().north())), s = joins(blocks.get(e.getKey().south()));
                boolean w = joins(blocks.get(e.getKey().west())), east = joins(blocks.get(e.getKey().east()));
                boolean straight = (n && s && !w && !east) || (w && east && !n && !s);
                state = state.setValue(WallBlock.NORTH_WALL, side(n)).setValue(WallBlock.SOUTH_WALL, side(s))
                        .setValue(WallBlock.WEST_WALL, side(w)).setValue(WallBlock.EAST_WALL, side(east))
                        .setValue(WallBlock.UP, !straight);
            }
            e.setValue(state);
        }
    }

    private static boolean joins(BlockState other) {
        if (other == null) return false;
        return other.getBlock() instanceof CrossCollisionBlock || other.getBlock() instanceof WallBlock
                || other.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
    }

    private static WallSide side(boolean joined) {
        return joined ? WallSide.LOW : WallSide.NONE;
    }
}
