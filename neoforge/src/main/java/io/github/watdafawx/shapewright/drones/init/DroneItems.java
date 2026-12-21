package io.github.watdafawx.shapewright.drones.init;

import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.DeferredItem;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.TooltipFlag;
import java.util.List;
import net.minecraft.world.item.BlockItem;

import io.github.watdafawx.shapewright.drones.item.ArchitectsWandItem;
import io.github.watdafawx.shapewright.drones.Drones;

/**
 * The mod's items: the Drone Station's block item and the Architect's Wand. The guide book is Patchouli's own book
 * item with this mod's book id (see {@link io.github.watdafawx.shapewright.drones.guide.GuideBookRecipe}).
 */
public class DroneItems {
    public static DeferredItem<Item> ARRAY;

    public static void registerArray() {
        ARRAY = REGISTRY.register("personal_drone_array", () -> new Item(new Item.Properties().stacksTo(1)) {
            @Override
            public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
                lines.add(Component.translatable("shapewright.array.wear").withStyle(net.minecraft.ChatFormatting.AQUA));
                lines.add(Component.translatable("shapewright.array.wand").withStyle(net.minecraft.ChatFormatting.GRAY));
            }
        });
    }

	public static final DeferredRegister.Items REGISTRY = DeferredRegister.createItems(Drones.MODID);
	public static final DeferredItem<Item> DRONE_STATION = REGISTRY.register("drone_station", () -> new BlockItem(DroneBlocks.DRONE_STATION.get(), new Item.Properties()));
	public static final DeferredItem<Item> ARCHITECTS_WAND = REGISTRY.register("architects_wand", () -> new ArchitectsWandItem(new Item.Properties()));
}
