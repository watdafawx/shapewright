package io.github.watdafawx.shapewright.editor;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;

/** The magic wand: everything connected to a block that is like it. */
public final class Wand {

    /** How far apart two blocks may be and still count as connected. */
    public enum Reach {
        /** Sides touching. */
        FACES(1, 1),
        /** Also edges and corners. */
        CORNERS(1, 3),
        /** Also across a one block gap. */
        GAP(2, 6);

        private final List<int[]> offsets = new ArrayList<>();

        Reach(int far, int steps) {
            for (int x = -far; x <= far; x++) {
                for (int y = -far; y <= far; y++) {
                    for (int z = -far; z <= far; z++) {
                        int sum = Math.abs(x) + Math.abs(y) + Math.abs(z);
                        if (sum > 0 && sum <= steps) offsets.add(new int[]{x, y, z});
                    }
                }
            }
        }
    }

    public interface Matcher {
        boolean matches(int x, int y, int z);
    }

    /** @param limited whether it stopped at the limit with more to go */
    public record Result(Voxels voxels, boolean limited) {}

    private Wand() {}

    /** The matching blocks connected to {@code (x, y, z)}, nearest first, up to {@code limit} of them. */
    public static Result flood(int x, int y, int z, Reach reach, Matcher matcher, int limit) {
        Voxels found = new Voxels(), seen = new Voxels();
        LongArrayList queue = new LongArrayList();
        seen.add(x, y, z);
        if (!matcher.matches(x, y, z) || limit < 1) return new Result(found, false);
        found.add(x, y, z);
        queue.add(BlockPos.asLong(x, y, z));
        for (int head = 0; head < queue.size(); head++) {
            long at = queue.getLong(head);
            for (int[] offset : reach.offsets) {
                int nx = BlockPos.getX(at) + offset[0], ny = BlockPos.getY(at) + offset[1], nz = BlockPos.getZ(at) + offset[2];
                if (seen.contains(nx, ny, nz)) continue;
                seen.add(nx, ny, nz);
                if (!matcher.matches(nx, ny, nz)) continue;
                if (found.size() >= limit) return new Result(found, true);
                found.add(nx, ny, nz);
                queue.add(BlockPos.asLong(nx, ny, nz));
            }
        }
        return new Result(found, false);
    }
}
