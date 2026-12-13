package io.github.watdafawx.shapewright.editor;

import io.github.watdafawx.shapewright.clipboard.Clip;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.world.phys.Vec3;

/**
 * Where a move, copy or paste takes things: block {@code p} lands on {@code r * p + t}, with {@code r} a turn
 * or mirror of the axes. The same motion takes the points, facings and headings of the entities that go
 * along, so a frame stays on its block's face and an armour stand keeps looking the same way along the build.
 */
public final class GridMotion {

    /** Row by row; each row and column has one entry of 1 or -1. */
    private final int[] r;
    private final int tx, ty, tz;

    private GridMotion(int[] r, int tx, int ty, int tz) {
        this.r = r;
        this.tx = tx;
        this.ty = ty;
        this.tz = tz;
    }

    /**
     * The motion that puts the box of {@code size} at {@code from}, turned, with its turned low corner at
     * {@code to}: the same as {@link Clip.Transform#apply(BlockPos, Vec3i)} does block by block.
     */
    public static GridMotion of(BlockPos from, Vec3i size, Clip.Transform transform, BlockPos to) {
        BlockPos zero = transform.apply(BlockPos.ZERO, size);
        int[] r = new int[9];
        BlockPos[] units = {new BlockPos(1, 0, 0), new BlockPos(0, 1, 0), new BlockPos(0, 0, 1)};
        for (int col = 0; col < 3; col++) {
            BlockPos image = transform.apply(units[col], size).subtract(zero);
            r[col] = image.getX();
            r[3 + col] = image.getY();
            r[6 + col] = image.getZ();
        }
        GridMotion turn = new GridMotion(r, 0, 0, 0);
        BlockPos turned = turn.block(from);
        return new GridMotion(r, to.getX() + zero.getX() - turned.getX(), to.getY() + zero.getY() - turned.getY(),
                to.getZ() + zero.getZ() - turned.getZ());
    }

    /** A move by a whole offset, as each further copy of a stack is. */
    public GridMotion then(Vec3i offset) {
        return new GridMotion(r, tx + offset.getX(), ty + offset.getY(), tz + offset.getZ());
    }

    /** The motion that takes everything back. */
    public GridMotion inverse() {
        int[] t = new int[9];
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) t[3 * i + j] = r[3 * j + i];
        GridMotion back = new GridMotion(t, 0, 0, 0);
        BlockPos shift = back.block(new BlockPos(tx, ty, tz));
        return new GridMotion(t, -shift.getX(), -shift.getY(), -shift.getZ());
    }

    public BlockPos block(BlockPos p) {
        return new BlockPos(r[0] * p.getX() + r[1] * p.getY() + r[2] * p.getZ() + tx,
                r[3] * p.getX() + r[4] * p.getY() + r[5] * p.getZ() + ty,
                r[6] * p.getX() + r[7] * p.getY() + r[8] * p.getZ() + tz);
    }

    /** A direction or offset, turned but not moved. */
    public Vec3 vector(Vec3 v) {
        return new Vec3(r[0] * v.x + r[1] * v.y + r[2] * v.z, r[3] * v.x + r[4] * v.y + r[5] * v.z,
                r[6] * v.x + r[7] * v.y + r[8] * v.z);
    }

    /** A point anywhere: a block's middle lands on the middle of the block it goes to. */
    public Vec3 point(Vec3 p) {
        Vec3 turned = vector(p.subtract(0.5, 0.5, 0.5));
        return turned.add(tx + 0.5, ty + 0.5, tz + 0.5);
    }

    public Direction direction(Direction d) {
        Vec3i n = d.getNormal();
        return Direction.fromDelta(r[0] * n.getX() + r[1] * n.getY() + r[2] * n.getZ(),
                r[3] * n.getX() + r[4] * n.getY() + r[5] * n.getZ(), r[6] * n.getX() + r[7] * n.getY() + r[8] * n.getZ());
    }

    /**
     * Where something hung on a wall lands: its block, when it is one block wide and high. A picture of an
     * even size has its middle on the edge between its block and the next (to the left, looking at it, and
     * above), and a mirror or flip moves that edge to the other side, so the block it hangs from shifts by one.
     */
    public BlockPos hanging(BlockPos pos, Direction facing, int width, int height) {
        int w = width % 2 == 0 ? 1 : 0, h = height % 2 == 0 ? 1 : 0;
        if (w == 0 && h == 0 || facing.getAxis() == Direction.Axis.Y) return block(pos);
        // Twice the middle's offset from the block's middle, as the picture is put up there and here
        Vec3i side = facing.getCounterClockWise().getNormal();
        Vec3 turned = vector(new Vec3(side.getX() * w, h, side.getZ() * w));
        Vec3i there = direction(facing).getCounterClockWise().getNormal();
        return block(pos).offset((int) Math.round((turned.x - there.getX() * w) / 2), (int) Math.round((turned.y - h) / 2),
                (int) Math.round((turned.z - there.getZ() * w) / 2));
    }

    /** Whether up becomes down. */
    public boolean upsideDown() {
        return r[4] < 0;
    }

    /** Whether it is a mirror image rather than a turn (looked at from above). */
    public boolean mirrors() {
        return r[0] * r[8] - r[2] * r[6] < 0;
    }

    /** A heading (Minecraft yaw: 0 looks south, 90 west), turned and mirrored with the build. */
    public float yaw(float yaw) {
        float south = direction(Direction.SOUTH).toYRot();
        return mirrors() ? south - yaw : south + yaw;
    }

    /** Looking up or down, which an upside down build swaps. */
    public float pitch(float pitch) {
        return upsideDown() ? -pitch : pitch;
    }
}
