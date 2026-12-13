package io.github.watdafawx.shapewright.editor;

import net.minecraft.core.BlockPos;
import org.jetbrains.annotations.Nullable;

/** A selection made bigger, smaller or thinned to one of its parts. */
public final class SelectionShapes {

    /**
     * Parts of a selection, told apart by the sides a block has outside it: any (shell), a horizontal one
     * (walls), the one below (floor) or above (top), or sides along two of the three axes (edges).
     */
    public enum Part { SHELL, WALLS, FLOOR, TOP, EDGES }

    private SelectionShapes() {}

    /**
     * One block more on every side, between {@code bottom} and {@code top}. A box stays a box; any other shape
     * takes the blocks its sides touch.
     */
    public static Region grow(Region region, int bottom, int top) {
        BlockBox box = region.box();
        if (region.isBox()) {
            BlockPos min = box.min(), max = box.max();
            return Region.of(new BlockBox(
                    new BlockPos(min.getX() - 1, Math.max(bottom, min.getY() - 1), min.getZ() - 1),
                    new BlockPos(max.getX() + 1, Math.min(top, max.getY() + 1), max.getZ() + 1)));
        }
        Voxels grown = region.voxels().copy();
        region.forEach((x, y, z) -> {
            grown.add(x - 1, y, z);
            grown.add(x + 1, y, z);
            grown.add(x, y, z - 1);
            grown.add(x, y, z + 1);
            if (y > bottom) grown.add(x, y - 1, z);
            if (y < top) grown.add(x, y + 1, z);
        });
        return Region.of(grown);
    }

    /** One block less on every side; null when nothing is left. */
    public static @Nullable Region shrink(Region region) {
        BlockBox box = region.box();
        if (region.isBox()) {
            if (box.sizeX() < 3 || box.sizeY() < 3 || box.sizeZ() < 3) return null;
            return Region.of(new BlockBox(box.min().offset(1, 1, 1), box.max().offset(-1, -1, -1)));
        }
        Voxels kept = new Voxels();
        region.forEach((x, y, z) -> {
            if (region.contains(x - 1, y, z) && region.contains(x + 1, y, z) && region.contains(x, y - 1, z)
                    && region.contains(x, y + 1, z) && region.contains(x, y, z - 1) && region.contains(x, y, z + 1)) {
                kept.add(x, y, z);
            }
        });
        return Region.of(kept);
    }

    /** Only one part of the selection; null when it has none. */
    public static @Nullable Region part(Region region, Part part) {
        Voxels kept = new Voxels();
        region.forEach((x, y, z) -> {
            boolean acrossX = !region.contains(x - 1, y, z) || !region.contains(x + 1, y, z);
            boolean below = !region.contains(x, y - 1, z), above = !region.contains(x, y + 1, z);
            boolean acrossZ = !region.contains(x, y, z - 1) || !region.contains(x, y, z + 1);
            boolean keep = switch (part) {
                case SHELL -> acrossX || below || above || acrossZ;
                case WALLS -> acrossX || acrossZ;
                case FLOOR -> below;
                case TOP -> above;
                case EDGES -> (acrossX ? 1 : 0) + (below || above ? 1 : 0) + (acrossZ ? 1 : 0) >= 2;
            };
            if (keep) kept.add(x, y, z);
        });
        return Region.of(kept);
    }
}
