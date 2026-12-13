package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.editor.Region;
import io.github.watdafawx.shapewright.editor.Slices;
import io.github.watdafawx.shapewright.editor.Voxels;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;

/** Snapshot and flood in slices, before an edit changes its own input. */
final class SelectionInterior {
    private final Region region;
    private final ServerLevel level;
    private final boolean holes;
    private final Slices slices;
    private final Voxels solids = new Voxels(), air = new Voxels(), outside = new Voxels();
    private final LongArrayFIFOQueue flood = new LongArrayFIFOQueue();
    private long next;

    SelectionInterior(Region region, ServerLevel level, boolean holes) {
        this.region = region;
        this.level = level;
        this.holes = holes;
        slices = new Slices(region.box(), false);
    }

    boolean ready() {
        return next >= slices.count() && flood.isEmpty();
    }

    int work() {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        if (next < slices.count()) {
            Slices.Slice slice = slices.get(next++);
            for (int z = slice.z0(); z <= slice.z1(); z++) {
                for (int x = slice.x0(); x <= slice.x1(); x++) {
                    pos.set(x, slice.y(), z);
                    if (!region.contains(pos)) continue;
                    var state = level.getBlockState(pos);
                    if (!holes && state.isSolid()) solids.add(x, slice.y(), z);
                    if (holes && state.isAir()) {
                        air.add(x, slice.y(), z);
                        for (Direction side : Direction.values()) {
                            if (!region.contains(pos.relative(side))) {
                                outside.add(x, slice.y(), z);
                                flood.enqueue(pos.asLong());
                                break;
                            }
                        }
                    }
                }
            }
            return slice.blocks();
        }
        for (int i = 0; i < 256 && !flood.isEmpty(); i++) {
            pos.set(flood.dequeueLong());
            for (Direction side : Direction.values()) {
                BlockPos near = pos.relative(side);
                if (air.contains(near) && !outside.contains(near)) {
                    outside.add(near.getX(), near.getY(), near.getZ());
                    flood.enqueue(near.asLong());
                }
            }
        }
        return 256;
    }

    boolean hollow(BlockPos pos) {
        if (!solids.contains(pos)) return false;
        for (Direction side : Direction.values()) if (!solids.contains(pos.relative(side))) return false;
        return true;
    }

    boolean hole(BlockPos pos) {
        return air.contains(pos) && !outside.contains(pos);
    }
}
