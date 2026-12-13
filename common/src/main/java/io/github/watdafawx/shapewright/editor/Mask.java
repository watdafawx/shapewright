package io.github.watdafawx.shapewright.editor;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

/**
 * Which blocks an edit may touch: all of these have to hold.
 *
 * @param blocks   state ids naming the blocks (any state of them), or empty for any block
 * @param except   leave exactly those blocks alone, instead of touching only them
 * @param minY     lowest height touched (likewise {@code maxY})
 * @param minSlope how steep the ground must at least be there, in degrees (likewise {@code maxSlope})
 * @param surface  only blocks with an open side
 */
public record Mask(List<Integer> blocks, boolean except, int minY, int maxY, int minSlope, int maxSlope, boolean surface) {

    public static final int MOST = 8, NO_MIN = Integer.MIN_VALUE, NO_MAX = Integer.MAX_VALUE;
    public static final Mask NONE = new Mask(List.of(), false, NO_MIN, NO_MAX, 0, 90, false);
    /** No ground in a column. */
    public static final int NO_GROUND = Integer.MIN_VALUE;

    /** The world as it was before the edit. */
    public interface World {
        BlockState state(int x, int y, int z);

        /** The height of the ground in a column, or {@link #NO_GROUND}. */
        int ground(int x, int z);
    }

    public Mask {
        blocks = List.copyOf(blocks.subList(0, Math.min(blocks.size(), MOST)));
        minSlope = Math.max(0, Math.min(90, minSlope));
        maxSlope = Math.max(0, Math.min(90, maxSlope));
    }

    public boolean isEmpty() {
        return blocks.isEmpty() && minY == NO_MIN && maxY == NO_MAX && !slopes() && !surface;
    }

    /** Whether it asks how steep the ground is, which needs the columns around. */
    public boolean slopes() {
        return minSlope > 0 || maxSlope < 90;
    }

    public boolean test(World world, int x, int y, int z) {
        if (y < minY || y > maxY) return false;
        if (!blocks.isEmpty() && listed(world.state(x, y, z)) == except) return false;
        if (surface && !exposed(world, x, y, z)) return false;
        if (slopes()) {
            int slope = slope(world, x, z);
            if (slope < minSlope || slope > maxSlope) return false;
        }
        return true;
    }

    private boolean listed(BlockState state) {
        for (int id : blocks) {
            if (state.is(Block.stateById(id).getBlock())) return true;
        }
        return false;
    }

    private static boolean exposed(World world, int x, int y, int z) {
        for (Direction side : Direction.values()) {
            if (!world.state(x + side.getStepX(), y + side.getStepY(), z + side.getStepZ()).canOcclude()) return true;
        }
        return false;
    }

    /** How steep the ground is at a column, in degrees, from the ground two blocks to each side. */
    public static int slope(World world, int x, int z) {
        int here = world.ground(x, z);
        if (here == NO_GROUND) return 0;
        double rise = Math.hypot(rise(world.ground(x - 2, z), world.ground(x + 2, z), here),
                rise(world.ground(x, z - 2), world.ground(x, z + 2), here)) / 4;
        return (int) Math.round(Math.toDegrees(Math.atan(rise)));
    }

    private static double rise(int before, int after, int here) {
        return (after == NO_GROUND ? here : after) - (double) (before == NO_GROUND ? here : before);
    }

    /** Ground heights read once, so that what an edit has already changed does not change the answers. */
    public static final class Heights {

        private static final int UNREAD = Integer.MIN_VALUE + 1;
        private final Long2IntOpenHashMap read = new Long2IntOpenHashMap();
        private final Column reader;

        public interface Column {
            int ground(int x, int z);
        }

        public Heights(Column reader) {
            this.reader = reader;
            read.defaultReturnValue(UNREAD);
        }

        public int ground(int x, int z) {
            long key = ((long) x << 32) | (z & 0xFFFFFFFFL);
            int height = read.get(key);
            if (height == UNREAD) {
                height = reader.ground(x, z);
                read.put(key, height);
            }
            return height;
        }
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeVarInt(blocks.size());
        blocks.forEach(buf::writeVarInt);
        buf.writeBoolean(except);
        buf.writeInt(minY);
        buf.writeInt(maxY);
        buf.writeByte(minSlope);
        buf.writeByte(maxSlope);
        buf.writeBoolean(surface);
    }

    public static Mask read(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > MOST) throw new IllegalArgumentException("Too many blocks in a mask: " + count);
        List<Integer> blocks = new ArrayList<>(count);
        for (int i = 0; i < count; i++) blocks.add(buf.readVarInt());
        return new Mask(blocks, buf.readBoolean(), buf.readInt(), buf.readInt(), buf.readByte(), buf.readByte(),
                buf.readBoolean());
    }
}
