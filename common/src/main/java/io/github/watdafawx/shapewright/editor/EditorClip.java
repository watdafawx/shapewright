package io.github.watdafawx.shapewright.editor;

import io.github.watdafawx.shapewright.clipboard.Clip;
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
