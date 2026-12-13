package io.github.watdafawx.shapewright.editor.brush;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.BambooStalkBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.CactusBlock;
import net.minecraft.world.level.block.HugeMushroomBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.SugarCaneBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;

/** What counts as ground, plant or something built. */
public final class Terrain {

    private Terrain() {}

    /** Plants that sit on the ground, without the trees. */
    public static boolean isPlant(BlockState state) {
        if (state.isAir() || state.getBlock() instanceof LiquidBlock) return false;
        return state.getBlock() instanceof BushBlock || state.getBlock() instanceof VineBlock
                || state.getBlock() instanceof BambooStalkBlock || state.getBlock() instanceof CactusBlock
                || state.getBlock() instanceof SugarCaneBlock || state.is(BlockTags.FLOWERS)
                || state.canBeReplaced();
    }

    /** Plants and the parts of trees. */
    public static boolean isVegetation(BlockState state) {
        return isPlant(state) || state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS)
                || state.getBlock() instanceof HugeMushroomBlock;
    }

    /** Ground as world generation leaves it. */
    public static boolean isNatural(BlockState state) {
        if (state.hasBlockEntity()) return false;
        return state.is(BlockTags.DIRT) || state.is(BlockTags.SAND) || state.is(BlockTags.BASE_STONE_OVERWORLD)
                || state.is(BlockTags.BASE_STONE_NETHER) || state.is(BlockTags.TERRACOTTA) || state.is(BlockTags.SNOW)
                || state.is(BlockTags.NYLIUM) || state.is(BlockTags.COAL_ORES) || state.is(BlockTags.IRON_ORES)
                || state.is(BlockTags.COPPER_ORES) || state.is(BlockTags.GOLD_ORES)
                || state.is(BlockTags.OVERWORLD_CARVER_REPLACEABLES) && !(state.getBlock() instanceof LiquidBlock)
                || state.is(BlockTags.NETHER_CARVER_REPLACEABLES) && !(state.getBlock() instanceof LiquidBlock)
                || state.is(Blocks.GRAVEL) || state.is(Blocks.CLAY) || state.is(Blocks.SANDSTONE)
                || state.is(Blocks.RED_SANDSTONE) || state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.DIRT_PATH)
                || state.is(Blocks.END_STONE) || state.is(Blocks.SOUL_SOIL);
    }

    /** Whether a brush may put ground here, or take what is here away. */
    public static boolean isOpen(BlockState state, boolean naturalOnly) {
        return state.isAir() || state.getBlock() instanceof LiquidBlock || isVegetation(state)
                || !naturalOnly || isNatural(state);
    }

    /**
     * The ground of a column, looking down from {@code top} through air, water, plants and trees.
     * {@link Stroke#NONE} when there is none, or when {@code naturalOnly} and something built is on top.
     */
    public static int ground(BlockGetter level, int x, int z, int top, boolean naturalOnly) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = top; y >= level.getMinBuildHeight(); y--) {
            BlockState state = level.getBlockState(pos.set(x, y, z));
            if (state.isAir() || state.getBlock() instanceof LiquidBlock || isVegetation(state)) continue;
            return !naturalOnly || isNatural(state) ? y : Stroke.NONE;
        }
        return Stroke.NONE;
    }
}
