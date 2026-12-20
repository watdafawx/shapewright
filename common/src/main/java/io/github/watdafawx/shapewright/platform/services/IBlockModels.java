package io.github.watdafawx.shapewright.platform.services;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/**
 * Draws a block's model the way the loader's own chunk builder does, so models that look at their neighbours
 * (connected textures) join up in previews too. Client only: kept apart from {@link IPlatformHelper}, which servers load.
 */
public interface IBlockModels {

    /** The chunk layers this block has something to draw in, at this place. */
    default List<RenderType> layers(BlockState state, BlockPos pos, BlockAndTintGetter level) {
        return List.of(ItemBlockRenderTypes.getChunkRenderType(state));
    }

    /** Draws what the block has in one of its {@link #layers}. */
    default void render(BlockState state, BlockPos pos, BlockAndTintGetter level, PoseStack pose, VertexConsumer to,
                        boolean culls, RandomSource random, RenderType layer) {
        Minecraft.getInstance().getBlockRenderer().renderBatched(state, pos, level, pose, to, culls, random);
    }
}
