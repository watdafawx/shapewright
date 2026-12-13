package io.github.watdafawx.shapewright.editor;

import io.github.watdafawx.shapewright.editor.brush.Terrain;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * A level as masks and paths see it, on either side: unloaded chunks are empty and not loaded for the
 * asking, and ground heights are read once, so an edit under way does not change its own answers.
 */
public final class LevelView {

    private LevelView() {}

    /** @param naturalOnly a column topped by anything built has no ground */
    public static Mask.World of(Level level, boolean naturalOnly) {
        Mask.Heights heights = new Mask.Heights((x, z) -> {
            if (!level.hasChunk(x >> 4, z >> 4)) return Mask.NO_GROUND;
            // Terrain says Stroke.NONE when there is none, which is the same number
            return Terrain.ground(level, x, z, level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1, naturalOnly);
        });
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        return new Mask.World() {
            @Override
            public BlockState state(int x, int y, int z) {
                if (!level.hasChunk(x >> 4, z >> 4)) return Blocks.AIR.defaultBlockState();
                return level.getBlockState(at.set(x, y, z));
            }

            @Override
            public int ground(int x, int z) {
                return heights.ground(x, z);
            }
        };
    }
}
