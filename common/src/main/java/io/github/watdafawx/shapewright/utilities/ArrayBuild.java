package io.github.watdafawx.shapewright.utilities;

import io.github.watdafawx.shapewright.buildmode.BuildSettings;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The Personal Drone Array's way of building a shape in survival: a job that takes materials as they arrive (asking
 * AE2 to craft them) instead of placing only what the player has at the click. The loader provides it.
 */
public interface ArrayBuild {

    /** One position of the build. */
    record Cell(BlockPos pos, BlockState state, Item item, @Nullable String camo) {}

    /** For the upper half of a door or the head of a bed, where its other half is; null for anything else. */
    static @Nullable BlockPos primaryOf(BlockPos pos, BlockState state) {
        if (state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
                && state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER) return pos.below();
        return state.hasProperty(BlockStateProperties.BED_PART) && state.getValue(BlockStateProperties.BED_PART) == BedPart.HEAD
                ? pos.relative(state.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite()) : null;
    }

    /** Whether this player's next shape becomes a job. Both sides. */
    boolean active(Player player);

    /** Takes over the placing of a shape. */
    void start(ServerPlayer player, ServerLevel level, List<Cell> cells, BlockPos from, BuildSettings.ReplaceMode replaceMode);

    /** Whether this player has a job under way, which reports its own progress. */
    boolean busy(UUID player);

    /** The player undid what a job has built so far: that job stops. */
    void undone(Map<BlockPos, UndoManager.BlockChange> changes);

    final class Holder {
        private static @Nullable ArrayBuild hook;

        private Holder() {}

        public static void set(ArrayBuild build) {
            hook = build;
        }

        public static @Nullable ArrayBuild get() {
            return hook;
        }

        public static boolean active(Player player) {
            return hook != null && hook.active(player);
        }
    }
}
