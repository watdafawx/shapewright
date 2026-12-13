package io.github.watdafawx.shapewright.editor;

import io.github.watdafawx.shapewright.clipboard.Clip;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;

/**
 * A selection copied out of the world, by place relative to the low corner of its bounds. The client keeps
 * one to show and the server its own, with what the chests hold.
 *
 * @param positions {@link BlockPos#asLong} of each place, relative
 * @param states    the block state id at each, air included
 */
public record EditorClip(Vec3i size, LongArrayList positions, IntArrayList states) {

    /**
     * Copies a selection. The other halves of doors, beds and double chests cut by it come along, so the
     * bounds may be a little bigger than the selection's.
     *
     * @return the copy and the low corner it was taken from
     */
    public static Taken take(Level level, Region selection) {
        LongArrayList world = new LongArrayList();
        LongOpenHashSet listed = new LongOpenHashSet();
        selection.forEach((x, y, z) -> {
            long key = BlockPos.asLong(x, y, z);
            world.add(key);
            listed.add(key);
        });
        int[] low = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] high = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        IntArrayList states = new IntArrayList(world.size());
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int i = 0; i < world.size(); i++) {
            pos.set(world.getLong(i));
            BlockState state = level.getBlockState(pos);
            states.add(Block.getId(state));
            BlockPos other = otherHalf(pos, state);
            if (other != null && level.getBlockState(other).is(state.getBlock()) && listed.add(other.asLong())) {
                world.add(other.asLong());
            }
            low[0] = Math.min(low[0], pos.getX());
            low[1] = Math.min(low[1], pos.getY());
            low[2] = Math.min(low[2], pos.getZ());
            high[0] = Math.max(high[0], pos.getX());
            high[1] = Math.max(high[1], pos.getY());
            high[2] = Math.max(high[2], pos.getZ());
        }
        BlockPos corner = new BlockPos(low[0], low[1], low[2]);
        LongArrayList relative = new LongArrayList(world.size());
        for (long at : world) {
            relative.add(BlockPos.asLong(BlockPos.getX(at) - low[0], BlockPos.getY(at) - low[1], BlockPos.getZ(at) - low[2]));
        }
        Vec3i size = new Vec3i(high[0] - low[0] + 1, high[1] - low[1] + 1, high[2] - low[2] + 1);
        return new Taken(new EditorClip(size, relative, states), corner);
    }

    public record Taken(EditorClip clip, BlockPos corner) {}

    /** The widest and tallest a schematic may be: a packed position holds no more height. */
    public static final int MOST_SIDE = 2048;

    /**
     * A schematic as a copy, bottom layer first, its low corner at the lowest of its blocks. Only blocks: a
     * schematic brings no block entity data.
     *
     * @param blocks what is at each offset, as the library reads them
     * @return null when there is nothing in it, or it spans more than {@link #MOST_SIDE}
     */
    public static <T> @Nullable EditorClip of(Map<Cell, T> blocks, ToIntFunction<T> stateId) {
        if (blocks.isEmpty()) return null;
        int[] low = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] high = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (Cell cell : blocks.keySet()) {
            int[] at = {cell.x(), cell.y(), cell.z()};
            for (int a = 0; a < 3; a++) {
                low[a] = Math.min(low[a], at[a]);
                high[a] = Math.max(high[a], at[a]);
            }
        }
        for (int a = 0; a < 3; a++) {
            if ((long) high[a] - low[a] >= MOST_SIDE) return null;
        }
        List<Map.Entry<Cell, T>> sorted = new ArrayList<>(blocks.entrySet());
        sorted.sort(Comparator.comparingInt((Map.Entry<Cell, T> e) -> e.getKey().y())
                .thenComparingInt(e -> e.getKey().z()).thenComparingInt(e -> e.getKey().x()));
        LongArrayList positions = new LongArrayList(sorted.size());
        IntArrayList states = new IntArrayList(sorted.size());
        for (var e : sorted) {
            Cell cell = e.getKey();
            positions.add(BlockPos.asLong(cell.x() - low[0], cell.y() - low[1], cell.z() - low[2]));
            states.add(stateId.applyAsInt(e.getValue()));
        }
        return new EditorClip(new Vec3i(high[0] - low[0] + 1, high[1] - low[1] + 1, high[2] - low[2] + 1), positions, states);
    }

    /** Places in the box around it. */
    public long volume() {
        return (long) size.getX() * size.getY() * size.getZ();
    }

    /** With air in every place of the box that holds nothing, so that pasting the air clears the whole box. */
    public EditorClip withAir() {
        LongArrayList all = new LongArrayList(positions);
        IntArrayList ids = new IntArrayList(states);
        LongOpenHashSet held = new LongOpenHashSet(positions);
        for (int y = 0; y < size.getY(); y++) {
            for (int z = 0; z < size.getZ(); z++) {
                for (int x = 0; x < size.getX(); x++) {
                    long at = BlockPos.asLong(x, y, z);
                    if (held.contains(at)) continue;
                    all.add(at);
                    ids.add(0); // air's state id
                }
            }
        }
        return new EditorClip(size, all, ids);
    }

    /** The other half of a door, bed, tall plant or double chest, or null. */
    public static BlockPos otherHalf(BlockPos pos, BlockState state) {
        BlockPos other = Clip.partner(pos, state);
        if (other == null && state.hasProperty(ChestBlock.TYPE) && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            other = pos.relative(ChestBlock.getConnectedDirection(state));
        }
        return other;
    }

    /** Where the {@code i}th block lands when the copy is turned and its low corner put at {@code to}. */
    public BlockPos placed(int i, Clip.Transform transform, BlockPos to) {
        return to.offset(transform.apply(BlockPos.of(positions.getLong(i)), size));
    }

    /** The places it fills, turned, with its low corner at {@code to}. */
    public Region placedAt(Clip.Transform transform, BlockPos to) {
        Voxels voxels = new Voxels();
        for (int i = 0; i < positions.size(); i++) {
            BlockPos at = placed(i, transform, to);
            voxels.add(at.getX(), at.getY(), at.getZ());
        }
        return Region.of(voxels);
    }
}
