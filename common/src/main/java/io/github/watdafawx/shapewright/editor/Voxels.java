package io.github.watdafawx.shapewright.editor;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;

import java.util.Arrays;

/**
 * A set of block positions, kept as a bit a block in cubes of 16: a selection of any shape, millions of
 * blocks if need be.
 */
public final class Voxels {

    /** Longs of one cube's bits. */
    public static final int WORDS = 64;

    private final Long2ObjectOpenHashMap<long[]> cubes = new Long2ObjectOpenHashMap<>();
    private int size;
    private BlockBox bounds; // null until asked for, or when empty

    public interface Visitor {
        void visit(int x, int y, int z);
    }

    private static long cube(int x, int y, int z) {
        return BlockPos.asLong(x >> 4, y >> 4, z >> 4);
    }

    private static int bit(int x, int y, int z) {
        return (y & 15) << 8 | (z & 15) << 4 | (x & 15);
    }

    public int size() {
        return size;
    }

    public boolean isEmpty() {
        return size == 0;
    }

    public boolean contains(int x, int y, int z) {
        long[] words = cubes.get(cube(x, y, z));
        if (words == null) return false;
        int bit = bit(x, y, z);
        return (words[bit >>> 6] & 1L << bit) != 0;
    }

    public boolean contains(BlockPos pos) {
        return contains(pos.getX(), pos.getY(), pos.getZ());
    }

    public void add(int x, int y, int z) {
        long[] words = cubes.computeIfAbsent(cube(x, y, z), k -> new long[WORDS]);
        int bit = bit(x, y, z);
        if ((words[bit >>> 6] & 1L << bit) != 0) return;
        words[bit >>> 6] |= 1L << bit;
        size++;
        bounds = null;
    }

    public void remove(int x, int y, int z) {
        long key = cube(x, y, z);
        long[] words = cubes.get(key);
        if (words == null) return;
        int bit = bit(x, y, z);
        if ((words[bit >>> 6] & 1L << bit) == 0) return;
        words[bit >>> 6] &= ~(1L << bit);
        size--;
        bounds = null;
        for (long word : words) {
            if (word != 0) return;
        }
        cubes.remove(key);
    }

    /** Positions by layer from the bottom within each cube of 16; the cubes come in no particular order. */
    public void forEach(Visitor visitor) {
        for (Long2ObjectMap.Entry<long[]> entry : cubes.long2ObjectEntrySet()) {
            int cx = BlockPos.getX(entry.getLongKey()) << 4, cy = BlockPos.getY(entry.getLongKey()) << 4,
                    cz = BlockPos.getZ(entry.getLongKey()) << 4;
            long[] words = entry.getValue();
            for (int w = 0; w < WORDS; w++) {
                for (long rest = words[w]; rest != 0; rest &= rest - 1) {
                    int bit = w << 6 | Long.numberOfTrailingZeros(rest);
                    visitor.visit(cx + (bit & 15), cy + (bit >> 8), cz + (bit >> 4 & 15));
                }
            }
        }
    }

    public static Voxels of(BlockBox box) {
        Voxels voxels = new Voxels();
        for (int y = box.min().getY(); y <= box.max().getY(); y++) {
            for (int z = box.min().getZ(); z <= box.max().getZ(); z++) {
                for (int x = box.min().getX(); x <= box.max().getX(); x++) voxels.add(x, y, z);
            }
        }
        return voxels;
    }

    public Voxels copy() {
        Voxels copy = new Voxels();
        cubes.long2ObjectEntrySet().forEach(e -> copy.cubes.put(e.getLongKey(), e.getValue().clone()));
        copy.size = size;
        copy.bounds = bounds;
        return copy;
    }

    /** The smallest box around the set, or null when it is empty. */
    public BlockBox bounds() {
        if (bounds == null && size > 0) {
            int[] low = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
            int[] high = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
            forEach((x, y, z) -> {
                low[0] = Math.min(low[0], x);
                low[1] = Math.min(low[1], y);
                low[2] = Math.min(low[2], z);
                high[0] = Math.max(high[0], x);
                high[1] = Math.max(high[1], y);
                high[2] = Math.max(high[2], z);
            });
            bounds = new BlockBox(new BlockPos(low[0], low[1], low[2]), new BlockPos(high[0], high[1], high[2]));
        }
        return size == 0 ? null : bounds;
    }

    // -------------------------------------------------------------------------
    // By cube, for sending
    // -------------------------------------------------------------------------

    public long[] cubeKeys() {
        return cubes.keySet().toLongArray();
    }

    public long[] cubeWords(long key) {
        return cubes.get(key);
    }

    /** Adds a whole cube's bits, as {@link #cubeWords} gave them. */
    public void addCube(long key, long[] words) {
        if (words.length != WORDS) throw new IllegalArgumentException("A cube is " + WORDS + " longs");
        long[] into = cubes.computeIfAbsent(key, k -> new long[WORDS]);
        for (int i = 0; i < WORDS; i++) {
            size += Long.bitCount(words[i] & ~into[i]);
            into[i] |= words[i];
        }
        if (Arrays.stream(into).allMatch(w -> w == 0)) cubes.remove(key);
        bounds = null;
    }
}
