package io.github.watdafawx.shapewright.editor;

import io.github.watdafawx.shapewright.palette.BlockPalette;
import io.github.watdafawx.shapewright.palette.PalettePattern;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/**
 * A building {@link BlockPalette} laid over an edit's box, the same pattern as a build mode's. The client counts
 * with it and the server places with it.
 *
 * @param states the palette's blocks, as the player holds them now
 */
public record PaletteFill(List<BlockState> states, PalettePattern pattern, int band) {

    public static PaletteFill of(BlockPalette palette, Player player) {
        return new PaletteFill(palette.resolve(player).stream()
                .map(item -> ((BlockItem) item).getBlock().defaultBlockState()).toList(), palette.pattern(), palette.band());
    }

    public boolean isEmpty() {
        return states.isEmpty();
    }

    /** Which block goes at a position of an edit of {@code bounds}; the palette must not be empty. */
    public BlockState pick(BlockBox bounds, int x, int y, int z) {
        return states.get(index(pattern, states.size(), band, bounds, x, y, z));
    }

    /**
     * A build mode measures from its first click. A box has none: its lowest corner stands in, except that rings
     * go round its middle.
     */
    static int index(PalettePattern pattern, int count, int band, BlockBox bounds, int x, int y, int z) {
        BlockPos min = bounds.min(), max = bounds.max();
        boolean rings = pattern == PalettePattern.RINGS;
        int originX = rings ? Math.floorDiv(min.getX() + max.getX(), 2) : min.getX();
        int originZ = rings ? Math.floorDiv(min.getZ() + max.getZ(), 2) : min.getZ();
        return pattern.index(count, band, x - originX, y - min.getY(), z - originZ, 0, bounds.sizeY() - 1,
                BlockPos.asLong(x, y, z));
    }
}
