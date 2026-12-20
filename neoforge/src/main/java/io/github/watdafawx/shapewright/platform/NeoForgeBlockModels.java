package io.github.watdafawx.shapewright.platform;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.watdafawx.shapewright.platform.services.IBlockModels;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.data.ModelData;

import java.util.List;

/** NeoForge models learn about their neighbours through {@link ModelData}, which plain drawing leaves empty. */
public class NeoForgeBlockModels implements IBlockModels {

    @Override
    public List<RenderType> layers(BlockState state, BlockPos pos, BlockAndTintGetter level) {
        try {
            var model = Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
            ModelData data = model.getModelData(level, pos, state, ModelData.EMPTY);
            return model.getRenderTypes(state, RandomSource.create(state.getSeed(pos)), data).asList();
        } catch (RuntimeException e) {
            return IBlockModels.super.layers(state, pos, level); // a model that needs the real world
        }
    }

    @Override
    public void render(BlockState state, BlockPos pos, BlockAndTintGetter level, PoseStack pose, VertexConsumer to,
                       boolean culls, RandomSource random, RenderType layer) {
        var blocks = Minecraft.getInstance().getBlockRenderer();
        var model = blocks.getBlockModel(state);
        ModelData data = model.getModelData(level, pos, state, ModelData.EMPTY);
        blocks.getModelRenderer().tesselateBlock(level, model, state, pos, pose, to, culls, random, state.getSeed(pos),
                OverlayTexture.NO_OVERLAY, data, layer);
    }
}
