package io.github.watdafawx.shapewright.living;

import net.minecraft.core.BlockPos;

import java.util.Map;
import java.util.Set;

/**
 * What the generator wants in the world.
 *
 * @param pieces cells to fill, in a stable order
 * @param clear  cells that must be empty for the build to be usable (headroom over stairs and bridge decks);
 *               never overlaps {@code pieces}
 */
public record Plan(Map<BlockPos, Piece> pieces, Set<BlockPos> clear) {

    public static final Plan EMPTY = new Plan(Map.of(), Set.of());
}
