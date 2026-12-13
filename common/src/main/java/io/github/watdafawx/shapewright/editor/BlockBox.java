package io.github.watdafawx.shapewright.editor;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** A box of whole blocks, both corners included: the editor's selection. */
public record BlockBox(BlockPos min, BlockPos max) {

    public BlockBox {
        BlockPos a = min, b = max;
        min = new BlockPos(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()));
        max = new BlockPos(Math.max(a.getX(), b.getX()), Math.max(a.getY(), b.getY()), Math.max(a.getZ(), b.getZ()));
    }

    public int sizeX() {
        return max.getX() - min.getX() + 1;
    }

    public int sizeY() {
        return max.getY() - min.getY() + 1;
    }

    public int sizeZ() {
        return max.getZ() - min.getZ() + 1;
    }

    /** Blocks inside, air included. Saturates instead of overflowing on absurd boxes. */
    public long volume() {
        long area = (long) sizeX() * sizeZ();
        return area > Long.MAX_VALUE / sizeY() ? Long.MAX_VALUE : area * sizeY();
    }

    public boolean contains(BlockPos pos) {
        return pos.getX() >= min.getX() && pos.getX() <= max.getX() && pos.getY() >= min.getY() && pos.getY() <= max.getY()
                && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ();
    }

    public BlockBox move(int x, int y, int z) {
        return new BlockBox(min.offset(x, y, z), max.offset(x, y, z));
    }

    /** The same box starting at {@code corner}. */
    public BlockBox at(BlockPos corner) {
        return new BlockBox(corner, corner.offset(sizeX() - 1, sizeY() - 1, sizeZ() - 1));
    }

    /** The same low corner with these sizes, each at least one block. */
    public BlockBox sized(int x, int y, int z) {
        return new BlockBox(min, min.offset(Math.max(1, x) - 1, Math.max(1, y) - 1, Math.max(1, z) - 1));
    }

    /**
     * Moves one face {@code blocks} outwards (negative: inwards). A face stops when the box is one block
     * thick: faces never cross.
     */
    public BlockBox withFace(Direction face, int blocks) {
        Direction.Axis axis = face.getAxis();
        int size = axis == Direction.Axis.X ? sizeX() : axis == Direction.Axis.Y ? sizeY() : sizeZ();
        int by = Math.max(blocks, 1 - size) * face.getAxisDirection().getStep();
        BlockPos shift = BlockPos.ZERO.relative(axis, by);
        return face.getAxisDirection() == Direction.AxisDirection.POSITIVE
                ? new BlockBox(min, max.offset(shift))
                : new BlockBox(min.offset(shift), max);
    }
}
