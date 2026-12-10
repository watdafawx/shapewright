package io.github.watdafawx.shapewright.drones.ae2;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * What a drone has to take out of the ME network to place one block state.
 * Two-part blocks (doors, beds...) are costed on their primary half only; the other half is free.
 */
public final class MaterialCost {

    private MaterialCost() {}

    /** Properties whose value is "how many items make up this block". */
    private static final IntegerProperty[] COUNT_PROPERTIES = {
        BlockStateProperties.CANDLES,
        BlockStateProperties.PICKLES,
        BlockStateProperties.EGGS,
        BlockStateProperties.FLOWER_AMOUNT,

        BlockStateProperties.LAYERS,
    };

    /** States the drones never place at all: air and flowing (non-source) liquid. */
    public static boolean isSkipped(BlockState state) {
        if (state.isAir()) return true;
        return state.getBlock() instanceof LiquidBlock && !state.getFluidState().isSource();
    }

    /**
     * The items/fluids needed to place {@code state}, or {@code null} if it can't be obtained in survival
     * (no item form, e.g. fire or portal blocks). Returns an empty list for air.
     */
    @Nullable
    public static List<GenericStack> of(BlockState state) {
        if (state.isAir()) return List.of();

        // Liquid source blocks cost one bucket's worth of fluid from the network.
        if (state.getBlock() instanceof LiquidBlock) {
            FluidState fluid = state.getFluidState();
            if (fluid.isEmpty() || !fluid.isSource()) return null;
            return List.of(new GenericStack(AEFluidKey.of(fluid.getType()), AEFluidKey.AMOUNT_BLOCK));
        }

        Item item = itemFor(state);
        if (item == Items.AIR) return null;

        List<GenericStack> cost = new ArrayList<>(2);
        cost.add(new GenericStack(AEItemKey.of(item), itemCount(state)));

        // A waterlogged block also needs the water.
        if (state.hasProperty(BlockStateProperties.WATERLOGGED) && state.getValue(BlockStateProperties.WATERLOGGED)) {
            cost.add(new GenericStack(AEFluidKey.of(Fluids.WATER), AEFluidKey.AMOUNT_BUCKET));
        }
        return cost;
    }

    private static Item itemFor(BlockState state) {
        Block block = state.getBlock();
        // Blocks that only exist via tools in survival: pay with the block they're made from.
        if (block == Blocks.FARMLAND || block == Blocks.DIRT_PATH) return Items.DIRT;
        return block.asItem();
    }

    private static long itemCount(BlockState state) {
        if (state.hasProperty(BlockStateProperties.SLAB_TYPE) && state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.DOUBLE) {
            return 2;
        }
        for (IntegerProperty property : COUNT_PROPERTIES) {
            if (state.hasProperty(property)) return Math.max(1, state.getValue(property));
        }
        return 1;
    }
}
