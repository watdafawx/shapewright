package io.github.watdafawx.shapewright.living;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.SlabType;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/** What one block of a build costs in survival. {@code count} 0 = free (a door's upper half). */
public record Cost(Item item, int count) {

    public static final Cost FREE = new Cost(Items.AIR, 0);

    public static Cost of(BlockState state) {
        Item item = state.getBlock().asItem();
        if (item == Items.AIR) return FREE;
        if (state.getBlock() instanceof DoorBlock && state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER) return FREE;
        if (state.getBlock() instanceof SlabBlock && state.getValue(SlabBlock.TYPE) == SlabType.DOUBLE) return new Cost(item, 2);
        return new Cost(item, 1);
    }

    /** Items needed to place all of these from nothing. */
    public static Map<Item, Integer> total(Collection<BlockState> states) {
        Map<Item, Integer> out = new LinkedHashMap<>();
        for (BlockState state : states) {
            Cost c = of(state);
            if (c.count() > 0) out.merge(c.item(), c.count(), Integer::sum);
        }
        return out;
    }
}
