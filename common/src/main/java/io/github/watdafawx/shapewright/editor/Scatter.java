package io.github.watdafawx.shapewright.editor;

import io.github.watdafawx.shapewright.clipboard.Clip;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntPredicate;

/** How copies of a clipboard are laid out by the scatter brush. */
public final class Scatter {

    public static final int MAX_SPACING = 32;
    /** Blocks a copy may hold: each one is checked before any is placed. */
    public static final int MOST_BLOCKS = 65_536;
    /** How much the ground under a copy may rise from one side to the other. */
    public static final int MAX_STEP = 2;

    private Scatter() {}

    /**
     * A copy turned and mirrored, without its air: where each block is from the low corner of the blocks
     * themselves (not of the selection, which may have air under them), and which entry of the clip it is.
     */
    public record Shape(Vec3i size, List<BlockPos> blocks, IntArrayList entries) {
        public boolean isEmpty() {
            return blocks.isEmpty();
        }
    }

    /** @param solid whether a block state id is anything but air */
    public static Shape shape(EditorClip clip, IntPredicate solid, Clip.Transform transform) {
        List<BlockPos> turned = new ArrayList<>();
        IntArrayList entries = new IntArrayList();
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (int i = 0; i < clip.positions().size(); i++) {
            if (!solid.test(clip.states().getInt(i))) continue;
            BlockPos at = transform.apply(BlockPos.of(clip.positions().getLong(i)), clip.size());
            turned.add(at);
            entries.add(i);
            minX = Math.min(minX, at.getX());
            minY = Math.min(minY, at.getY());
            minZ = Math.min(minZ, at.getZ());
            maxX = Math.max(maxX, at.getX());
            maxY = Math.max(maxY, at.getY());
            maxZ = Math.max(maxZ, at.getZ());
        }
        if (turned.isEmpty()) return new Shape(Vec3i.ZERO, turned, entries);
        BlockPos corner = new BlockPos(minX, minY, minZ);
        turned.replaceAll(at -> at.subtract(corner));
        return new Shape(new Vec3i(maxX - minX + 1, maxY - minY + 1, maxZ - minZ + 1), turned, entries);
    }

    /** The ground a copy covers, both corners included. */
    public record Rect(int x0, int z0, int x1, int z1) {
        /** Whether fewer than {@code spacing} blocks lie between the two, or they overlap. */
        public boolean tooClose(Rect other, int spacing) {
            return x0 <= other.x1 + spacing && other.x0 <= x1 + spacing
                    && z0 <= other.z1 + spacing && other.z0 <= z1 + spacing;
        }
    }

    /** A number of its own for a column: the order columns are tried in, and how a copy there is turned. */
    public static long hash(long seed, int x, int z) {
        long h = seed ^ x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL;
        h = (h ^ h >>> 30) * 0xBF58476D1CE4E5B9L;
        h = (h ^ h >>> 27) * 0x94D049BB133111EBL;
        return h ^ h >>> 31;
    }
}
