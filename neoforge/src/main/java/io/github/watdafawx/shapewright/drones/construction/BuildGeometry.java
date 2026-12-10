package io.github.watdafawx.shapewright.drones.construction;

import io.github.watdafawx.shapewright.drones.BlueprintParser.Blueprint;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Property;
import org.jetbrains.annotations.Nullable;

import java.util.Set;

/**
 * Where a schematic's cells end up and which cells belong together. Pure arithmetic on immutable data, so it is
 * safe to use from the hologram's background thread as well as the server tick.
 */
public final class BuildGeometry {

    private BuildGeometry() {}

    /** A schematic's placement: rotation around its own centre, then shifted by {@code offset} from the station. */
    public record Placement(BlockPos dims, BlockPos offset, Rotation rotation) {

        /** Local (x, z) to the X position relative to the station. */
        public int relX(int lx, int lz) {
            double x = lx - this.dims.getX() / 2.0, z = lz - this.dims.getZ() / 2.0;
            double rx = switch (this.rotation) {
                case CLOCKWISE_90 -> -z;
                case CLOCKWISE_180 -> -x;
                case COUNTERCLOCKWISE_90 -> z;
                default -> x;
            };
            return (int) Math.round(rx + this.dims.getX() / 2.0) + this.offset.getX();
        }

        /** Local (x, z) to the Z position relative to the station. */
        public int relZ(int lx, int lz) {
            double x = lx - this.dims.getX() / 2.0, z = lz - this.dims.getZ() / 2.0;
            double rz = switch (this.rotation) {
                case CLOCKWISE_90 -> x;
                case CLOCKWISE_180 -> -z;
                case COUNTERCLOCKWISE_90 -> -x;
                default -> z;
            };
            return (int) Math.round(rz + this.dims.getZ() / 2.0) + this.offset.getZ();
        }

        public int relY(int ly) {
            return ly + this.offset.getY();
        }

        public BlockPos relative(int lx, int ly, int lz) {
            return new BlockPos(relX(lx, lz), relY(ly), relZ(lx, lz));
        }

        /** Where a cell goes in the world. */
        public BlockPos.MutableBlockPos world(Blueprint blueprint, int cell, BlockPos station, BlockPos.MutableBlockPos out) {
            int lx = blueprint.xOf(cell), ly = blueprint.yOf(cell), lz = blueprint.zOf(cell);
            return out.set(station.getX() + relX(lx, lz), station.getY() + relY(ly), station.getZ() + relZ(lx, lz));
        }

        public BlockPos world(Blueprint blueprint, int cell, BlockPos station) {
            return world(blueprint, cell, station, new BlockPos.MutableBlockPos()).immutable();
        }
    }

    // ---------------------------------------------------------------- two-part blocks

    /**
     * Universal property filter: any block using the vanilla two-part properties (doors, tall flowers,
     * tall grass, pitcher plants, beds, and modded blocks reusing them) is treated as one unit.
     */
    public static boolean isSecondaryHalf(BlockState state) {
        if (state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
                && state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER) return true;
        return state.hasProperty(BlockStateProperties.BED_PART)
                && state.getValue(BlockStateProperties.BED_PART) == BedPart.HEAD;
    }

    /**
     * The cell holding the other half of a two-part block, worked out in the schematic's own (unrotated) frame,
     * or -1 for ordinary blocks or a partner outside the schematic. Rotation moves both halves together, so the
     * pairing found here holds wherever the build is placed.
     */
    public static int partnerCell(Blueprint blueprint, int cell, BlockState state) {
        int x = blueprint.xOf(cell), y = blueprint.yOf(cell), z = blueprint.zOf(cell);
        if (state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) {
            return blueprint.cellOf(x, state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER ? y + 1 : y - 1, z);
        }
        if (state.hasProperty(BlockStateProperties.BED_PART) && state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            Direction facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
            Direction toward = state.getValue(BlockStateProperties.BED_PART) == BedPart.FOOT ? facing : facing.getOpposite();
            return blueprint.cellOf(x + toward.getStepX(), y, z + toward.getStepZ());
        }
        return -1;
    }

    /** The partner cell if both halves are present and point at each other, otherwise -1. */
    public static int matchingPartner(Blueprint blueprint, int cell, BlockState state) {
        int partner = partnerCell(blueprint, cell, state);
        if (partner < 0) return -1;
        BlockState partnerState = blueprint.stateAt(partner);
        return partnerState != null && partnerCell(blueprint, partner, partnerState) == cell ? partner : -1;
    }

    /** {@code state.rotate(rotation)}, falling back to the unrotated state if a modded block throws. */
    public static BlockState rotate(BlockState state, Rotation rotation) {
        try {
            return state.rotate(rotation);
        } catch (RuntimeException | LinkageError e) {
            return state;
        }
    }

    // ---------------------------------------------------------------- "is it already built?"

    /**
     * Block state properties that the world changes on its own, so a difference in them doesn't mean the block is
     * wrong: leaf distance, redstone power, crop age, fence/wall/pane/redstone connections, whether a door or
     * trapdoor is open, lit furnaces, snowy grass, waterlogging... Matched by name, so modded blocks using the same
     * names are covered too.
     */
    private static final Set<String> DYNAMIC_PROPERTIES = Set.of(
        "distance", "persistent", "power", "powered", "triggered", "enabled", "lit", "open", "snowy", "age", "moisture",
        "north", "east", "south", "west", "up", "down", "in_wall", "attached", "disarmed", "occupied", "waterlogged",
        "stage", "instrument", "tilt", "sculk_sensor_phase", "shrieking", "can_summon", "bloom", "hatch", "berries",
        "bottom", "extended", "locked", "has_record", "has_book", "honey_level", "unstable");

    /**
     * Is {@code existing} the block we want here? Exact match, or the same block whose fixed properties (facing,
     * half, slab type, axis...) match, differing only in properties the world updates by itself (see
     * {@link #DYNAMIC_PROPERTIES}; plus stair shape and chest pairing, which follow their neighbours).
     */
    public static boolean matches(BlockState existing, @Nullable BlockState wanted) {
        if (existing == wanted) return true;
        if (wanted == null || existing.getBlock() != wanted.getBlock()) return false;
        for (Property<?> property : wanted.getProperties()) {
            if (DYNAMIC_PROPERTIES.contains(property.getName())) continue;
            if (property == BlockStateProperties.STAIRS_SHAPE || property == BlockStateProperties.CHEST_TYPE) continue;
            if (!existing.hasProperty(property) || !existing.getValue(property).equals(wanted.getValue(property))) return false;
        }
        return true;
    }
}
