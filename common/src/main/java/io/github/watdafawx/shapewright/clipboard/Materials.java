package io.github.watdafawx.shapewright.clipboard;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.StandingAndWallBlockItem;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.block.state.properties.SlabType;
import org.jetbrains.annotations.Nullable;

import java.util.Set;

/** What a pasted block costs in survival, and what of the copied block that pays for. */
public final class Materials {

    /** Properties that only turn or shape a block. Anything else (age, power, contents) starts over. */
    private static final Set<String> KEPT = Set.of("facing", "axis", "half", "shape", "type", "hinge", "open", "face",
            "rotation", "north", "south", "east", "west", "up", "down", "part", "layers", "candles", "pickles", "eggs",
            "flower_amount", "attachment", "hanging", "mode", "delay", "orientation", "in_wall", "vertical_direction",
            "thickness");
    private static final Set<String> COUNTED = Set.of("layers", "candles", "pickles", "eggs", "flower_amount");

    private Materials() {}

    /**
     * The state survival gets for a copied block: turned the same way, otherwise as new. Null when no item
     * places it (water, fire, flower pots with a plant in them) or it cannot be broken (bedrock, portals).
     */
    public static @Nullable BlockState survivalState(BlockState state) {
        Item item = state.getBlock().asItem();
        if (!(item instanceof BlockItem blockItem)) return null;
        if (blockItem.getBlock() != state.getBlock() && !(item instanceof StandingAndWallBlockItem)) return null;
        if (state.getBlock().defaultBlockState().getDestroySpeed(EmptyBlockGetter.INSTANCE, BlockPos.ZERO) < 0) return null;
        BlockState out = state.getBlock().defaultBlockState();
        for (Property<?> property : state.getProperties()) {
            if (KEPT.contains(property.getName())) out = copy(state, out, property);
        }
        if (out.hasProperty(BlockStateProperties.WATERLOGGED)) out = out.setValue(BlockStateProperties.WATERLOGGED, false);
        // Placed leaves stay; copied ones would otherwise wither away from their log
        if (out.hasProperty(BlockStateProperties.PERSISTENT)) out = out.setValue(BlockStateProperties.PERSISTENT, true);
        return out;
    }

    private static <T extends Comparable<T>> BlockState copy(BlockState from, BlockState to, Property<T> property) {
        return to.setValue(property, from.getValue(property));
    }

    /** Whether a pasted or moved block is still the one put there: the same block, worth the same, no further grown. */
    public static boolean same(BlockState now, BlockState then) {
        if (now.getBlock() != then.getBlock() || cost(now) != cost(then)) return false;
        for (Property<?> property : then.getProperties()) {
            if (property.getName().equals("age") && !now.getValue(property).equals(then.getValue(property))) return false;
        }
        return true;
    }

    /** How many of its item the block takes; 0 for the second half of a door or bed. */
    public static int cost(BlockState state) {
        if (state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
                && state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER) return 0;
        if (state.hasProperty(BlockStateProperties.BED_PART)
                && state.getValue(BlockStateProperties.BED_PART) == BedPart.HEAD) return 0;
        if (state.hasProperty(BlockStateProperties.SLAB_TYPE)
                && state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.DOUBLE) return 2;
        for (Property<?> property : state.getProperties()) {
            if (COUNTED.contains(property.getName()) && state.getValue(property) instanceof Integer n) return n;
        }
        return 1;
    }
}
