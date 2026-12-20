package io.github.watdafawx.shapewright.render;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import org.jetbrains.annotations.Nullable;

import java.util.function.Function;

/**
 * A preview's blocks as a little world of their own, so they cull, shade and connect to each other. Fully lit, and
 * tinted like the place they are in.
 *
 * @param level the world around; null (in a screen without one) leaves blocks untinted
 * @param at    the block at a position, or null for none
 */
public record PreviewLevel(@Nullable ClientLevel level, Function<BlockPos, @Nullable BlockState> at) implements BlockAndTintGetter {

    @Override
    public BlockState getBlockState(BlockPos pos) {
        BlockState state = at.apply(pos);
        return state != null ? state : Blocks.AIR.defaultBlockState();
    }

    @Override
    public FluidState getFluidState(BlockPos pos) {
        return getBlockState(pos).getFluidState();
    }

    @Override
    public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
        return null;
    }

    @Override
    public float getShade(Direction direction, boolean shade) {
        return level != null ? level.getShade(direction, shade) : 1;
    }

    @Override
    public LevelLightEngine getLightEngine() {
        if (level == null) throw new IllegalStateException("No world to take the light from");
        return level.getLightEngine();
    }

    @Override
    public int getBrightness(LightLayer layer, BlockPos pos) {
        return 15;
    }

    @Override
    public int getRawBrightness(BlockPos pos, int darkening) {
        return 15;
    }

    @Override
    public int getBlockTint(BlockPos pos, ColorResolver resolver) {
        return level != null ? level.getBlockTint(pos, resolver) : -1;
    }

    @Override
    public int getHeight() {
        return level != null ? level.getHeight() : 384;
    }

    @Override
    public int getMinBuildHeight() {
        return level != null ? level.getMinBuildHeight() : -64;
    }
}
