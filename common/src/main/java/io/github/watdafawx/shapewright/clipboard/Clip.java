package io.github.watdafawx.shapewright.clipboard;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BellAttachType;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.block.state.properties.SlabType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A box copied out of the world: its blocks (not the air), by position relative to the box's low corner,
 * from the bottom layer up. The same class serves the client's preview and the server's copy, so what is
 * shown is what gets pasted.
 */
public record Clip(Vec3i size, List<Cell> cells) {

    /** The biggest box, air included. */
    public static final int MAX_VOLUME = 1 << 18;
    /** The most blocks in one copy, whatever the server allows: it is pasted in one tick. */
    public static final int MAX_BLOCKS = 30_000;

    /** @param data the block entity's contents, only kept for a creative copy; null otherwise */
    public record Cell(BlockPos pos, BlockState state, @Nullable CompoundTag data) {}

    /**
     * How a clip is turned before it is put down: mirrored east to west first, then upside down, then a
     * number of clockwise quarter turns.
     */
    public record Transform(int turns, boolean mirrored, boolean upsideDown) {
        public static final Transform NONE = new Transform(0, false, false);

        public Transform turn(int quarterTurns) {
            return new Transform(Math.floorMod(turns + quarterTurns, 4), mirrored, upsideDown);
        }

        /** Mirrors what is shown now along a world axis, whatever turns came before. */
        public Transform flip(Direction.Axis axis) {
            return switch (axis) {
                case Y -> new Transform(turns, mirrored, !upsideDown);
                case X -> new Transform(Math.floorMod(-turns, 4), !mirrored, upsideDown);
                case Z -> new Transform(Math.floorMod(2 - turns, 4), !mirrored, upsideDown);
            };
        }

        public Rotation rotation() {
            return Rotation.values()[turns];
        }

        /** The size of the box once turned. */
        public Vec3i size(Vec3i size) {
            return turns % 2 == 0 ? size : new Vec3i(size.getZ(), size.getY(), size.getX());
        }

        /** Where a position in a box of the given size ends up. */
        public BlockPos apply(BlockPos pos, Vec3i size) {
            int x = mirrored ? size.getX() - 1 - pos.getX() : pos.getX();
            int y = upsideDown ? size.getY() - 1 - pos.getY() : pos.getY();
            int z = pos.getZ();
            int width = size.getX(), depth = size.getZ();
            for (int i = 0; i < turns; i++) {
                int nx = depth - 1 - z;
                z = x;
                x = nx;
                int w = width;
                width = depth;
                depth = w;
            }
            return new BlockPos(x, y, z);
        }

        public BlockState apply(BlockState state) {
            if (mirrored) {
                state = state.mirror(Mirror.FRONT_BACK);
                state = swapChestSide(state);
            }
            if (upsideDown) state = flipVertically(state);
            return state.rotate(rotation());
        }
    }

    // A mirrored double chest keeps its left and right halves in vanilla, which then no longer meet
    private static BlockState swapChestSide(BlockState state) {
        if (!state.hasProperty(ChestBlock.TYPE) || state.getValue(ChestBlock.TYPE) == ChestType.SINGLE) return state;
        return state.setValue(ChestBlock.TYPE, state.getValue(ChestBlock.TYPE).getOpposite());
    }

    private static BlockState flipVertically(BlockState state) {
        if (state.hasProperty(BlockStateProperties.HALF)) {
            state = state.setValue(BlockStateProperties.HALF,
                    state.getValue(BlockStateProperties.HALF) == Half.TOP ? Half.BOTTOM : Half.TOP);
        }
        if (state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) {
            state = state.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF,
                    state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER
                            ? DoubleBlockHalf.LOWER : DoubleBlockHalf.UPPER);
        }
        if (state.hasProperty(BlockStateProperties.SLAB_TYPE)) {
            SlabType type = state.getValue(BlockStateProperties.SLAB_TYPE);
            if (type != SlabType.DOUBLE) {
                state = state.setValue(BlockStateProperties.SLAB_TYPE, type == SlabType.TOP ? SlabType.BOTTOM : SlabType.TOP);
            }
        }
        if (state.hasProperty(BlockStateProperties.ATTACH_FACE)) {
            AttachFace face = state.getValue(BlockStateProperties.ATTACH_FACE);
            if (face != AttachFace.WALL) {
                state = state.setValue(BlockStateProperties.ATTACH_FACE, face == AttachFace.FLOOR ? AttachFace.CEILING : AttachFace.FLOOR);
            }
        }
        if (state.hasProperty(BlockStateProperties.BELL_ATTACHMENT)) {
            BellAttachType bell = state.getValue(BlockStateProperties.BELL_ATTACHMENT);
            if (bell == BellAttachType.FLOOR) state = state.setValue(BlockStateProperties.BELL_ATTACHMENT, BellAttachType.CEILING);
            else if (bell == BellAttachType.CEILING) state = state.setValue(BlockStateProperties.BELL_ATTACHMENT, BellAttachType.FLOOR);
        }
        if (state.hasProperty(BlockStateProperties.HANGING)) state = state.cycle(BlockStateProperties.HANGING);
        if (state.hasProperty(BlockStateProperties.UP) && state.hasProperty(BlockStateProperties.DOWN)) {
            boolean up = state.getValue(BlockStateProperties.UP), down = state.getValue(BlockStateProperties.DOWN);
            state = state.setValue(BlockStateProperties.UP, down).setValue(BlockStateProperties.DOWN, up);
        }
        for (Property<?> property : state.getProperties()) {
            if (!(property instanceof DirectionProperty direction)) continue;
            Direction value = state.getValue(direction);
            if (value.getAxis() == Direction.Axis.Y && direction.getPossibleValues().contains(value.getOpposite())) {
                state = state.setValue(direction, value.getOpposite());
            }
        }
        return state;
    }

    /** Where the other half of a door, bed or tall plant is, or null for a block that stands alone. */
    public static @Nullable BlockPos partner(BlockPos pos, BlockState state) {
        if (state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) {
            return state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER ? pos.above() : pos.below();
        }
        if (state.hasProperty(BlockStateProperties.BED_PART) && state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            Direction facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
            return pos.relative(state.getValue(BlockStateProperties.BED_PART) == BedPart.FOOT ? facing : facing.getOpposite());
        }
        return null;
    }

    /** Whether a box from {@code a} to {@code b} is small enough to look through at all. */
    public static boolean fits(BlockPos a, BlockPos b) {
        long x = Math.abs((long) a.getX() - b.getX()) + 1;
        long y = Math.abs((long) a.getY() - b.getY()) + 1;
        long z = Math.abs((long) a.getZ() - b.getZ()) + 1;
        return x <= MAX_VOLUME && y <= MAX_VOLUME && z <= MAX_VOLUME && x * y <= MAX_VOLUME && x * y * z <= MAX_VOLUME;
    }

    /**
     * Copies the box between two corners. Half a door or bed whose other half is outside the box is left out,
     * as are moving pistons.
     *
     * @param withData keep what is inside chests and the like
     * @return null when there are more than {@code limit} blocks in the box
     */
    public static @Nullable Clip capture(Level level, BlockPos a, BlockPos b, int limit, boolean withData) {
        BlockPos min = BlockPos.min(a, b), max = BlockPos.max(a, b);
        List<Cell> cells = new ArrayList<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = min.getY(); y <= max.getY(); y++) {
            for (int z = min.getZ(); z <= max.getZ(); z++) {
                for (int x = min.getX(); x <= max.getX(); x++) {
                    BlockState state = level.getBlockState(pos.set(x, y, z));
                    if (state.isAir() || state.is(Blocks.PISTON_HEAD) || state.is(Blocks.MOVING_PISTON)
                            || state.getBlock() instanceof PistonBaseBlock && state.getValue(PistonBaseBlock.EXTENDED)) continue;
                    BlockPos other = partner(pos, state);
                    if (other != null && (!within(other, min, max) || !level.getBlockState(other).is(state.getBlock()))) continue;
                    if (state.hasProperty(ChestBlock.TYPE) && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE
                            && !within(pos.relative(ChestBlock.getConnectedDirection(state)), min, max)) {
                        state = state.setValue(ChestBlock.TYPE, ChestType.SINGLE);
                    }
                    if (cells.size() >= limit) return null;
                    CompoundTag data = null;
                    if (withData) {
                        BlockEntity be = level.getBlockEntity(pos);
                        if (be != null) data = be.saveWithoutMetadata(level.registryAccess());
                    }
                    cells.add(new Cell(new BlockPos(x - min.getX(), y - min.getY(), z - min.getZ()), state, data));
                }
            }
        }
        return new Clip(new Vec3i(max.getX() - min.getX() + 1, max.getY() - min.getY() + 1, max.getZ() - min.getZ() + 1), cells);
    }

    private static boolean within(BlockPos pos, BlockPos min, BlockPos max) {
        return pos.getX() >= min.getX() && pos.getX() <= max.getX() && pos.getY() >= min.getY() && pos.getY() <= max.getY()
                && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ();
    }

    /** The world positions and states of this clip, turned and put down with its low corner at {@code origin}. */
    public Map<BlockPos, Cell> placed(Transform transform, BlockPos origin) {
        Map<BlockPos, Cell> out = new LinkedHashMap<>(cells.size() * 2);
        for (Cell cell : cells) {
            BlockPos pos = origin.offset(transform.apply(cell.pos(), size));
            out.put(pos, new Cell(cell.pos(), transform.apply(cell.state()), cell.data()));
        }
        return out;
    }
}
