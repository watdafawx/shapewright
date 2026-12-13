package io.github.watdafawx.shapewright.editor;

import net.minecraft.core.BlockPos;
import org.jetbrains.annotations.Nullable;

/**
 * What is selected: a whole box, or any set of blocks within one.
 *
 * @param box    the box itself, or the smallest one around {@code voxels}
 * @param voxels the selected blocks, or null when it is the whole box
 */
public record Region(BlockBox box, @Nullable Voxels voxels) {

    /** How a new pick joins what is already selected. */
    public enum Combine { REPLACE, ADD, SUBTRACT, INTERSECT }

    public static Region of(BlockBox box) {
        return new Region(box, null);
    }

    /** The region of a set of blocks, as a plain box when they fill one; null for none. */
    public static @Nullable Region of(Voxels voxels) {
        BlockBox bounds = voxels.bounds();
        if (bounds == null) return null;
        return new Region(bounds, voxels.size() == bounds.volume() ? null : voxels);
    }

    public boolean isBox() {
        return voxels == null;
    }

    public long size() {
        return voxels == null ? box.volume() : voxels.size();
    }

    public boolean contains(int x, int y, int z) {
        if (voxels != null) return voxels.contains(x, y, z);
        return x >= box.min().getX() && x <= box.max().getX() && y >= box.min().getY() && y <= box.max().getY()
                && z >= box.min().getZ() && z <= box.max().getZ();
    }

    public boolean contains(BlockPos pos) {
        return contains(pos.getX(), pos.getY(), pos.getZ());
    }

    public void forEach(Voxels.Visitor visitor) {
        if (voxels != null) {
            voxels.forEach(visitor);
            return;
        }
        for (int y = box.min().getY(); y <= box.max().getY(); y++) {
            for (int z = box.min().getZ(); z <= box.max().getZ(); z++) {
                for (int x = box.min().getX(); x <= box.max().getX(); x++) visitor.visit(x, y, z);
            }
        }
    }

    public Region move(int dx, int dy, int dz) {
        if (voxels == null) return of(box.move(dx, dy, dz));
        Voxels moved = new Voxels();
        voxels.forEach((x, y, z) -> moved.add(x + dx, y + dy, z + dz));
        return of(moved);
    }

    /** {@code current} with {@code picked} joined to it; null when nothing is left. */
    public static @Nullable Region combine(@Nullable Region current, @Nullable Region picked, Combine how) {
        if (how == Combine.REPLACE) return picked;
        if (current == null) return how == Combine.ADD ? picked : null;
        if (picked == null) return how == Combine.INTERSECT ? null : current;
        Voxels result;
        if (how == Combine.INTERSECT) {
            result = new Voxels();
            Voxels into = result;
            picked.forEach((x, y, z) -> {
                if (current.contains(x, y, z)) into.add(x, y, z);
            });
        } else {
            result = current.voxels != null ? current.voxels.copy() : Voxels.of(current.box);
            Voxels into = result;
            if (how == Combine.ADD) picked.forEach(into::add);
            else picked.forEach(into::remove);
        }
        return of(result);
    }
}
