package io.github.watdafawx.shapewright.utilities;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/** Sets blocks without telling the neighbours and without anything spilling out of what was there. */
public final class QuietBlocks {

    public static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    private QuietBlocks() {}

    public static void put(ServerLevel level, BlockPos pos, BlockState state, @Nullable CompoundTag data) {
        // So a chest does not drop what is in it. Only where there is one: the call also reads and tells all the
        // neighbours, which was most of the cost of writing a block
        if (level.getBlockState(pos).hasBlockEntity()) level.removeBlockEntity(pos);
        level.setBlock(pos, state, FLAGS);
        load(level, pos, data);
    }

    /** Gives the block entity at {@code pos} the contents it was saved with. */
    public static void load(ServerLevel level, BlockPos pos, @Nullable CompoundTag data) {
        if (data == null) return;
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null) return;
        be.loadWithComponents(data, level.registryAccess());
        be.setChanged();
        BlockState state = level.getBlockState(pos);
        level.sendBlockUpdated(pos, state, state, Block.UPDATE_CLIENTS);
    }

    /** What is inside the block entity at {@code pos}, or null when there is none. */
    public static @Nullable CompoundTag save(ServerLevel level, BlockPos pos) {
        BlockEntity be = level.getBlockEntity(pos);
        return be == null ? null : be.saveWithoutMetadata(level.registryAccess());
    }
}
