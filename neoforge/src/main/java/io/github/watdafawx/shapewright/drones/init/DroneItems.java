package io.github.watdafawx.shapewright.drones.init;

import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.DeferredItem;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.BlockItem;

import io.github.watdafawx.shapewright.drones.item.ArchitectsWandItem;
import io.github.watdafawx.shapewright.drones.Drones;

/**
 * The mod's items: the Drone Station's block item and the Architect's Wand. The guide book is Patchouli's own book
 * item with this mod's book id (see {@link io.github.watdafawx.shapewright.drones.guide.GuideBookRecipe}).
 */
public class DroneItems {
	public static final DeferredRegister.Items REGISTRY = DeferredRegister.createItems(Drones.MODID);
	public static final DeferredItem<Item> DRONE_STATION = REGISTRY.register("drone_station", () -> new BlockItem(DroneBlocks.DRONE_STATION.get(), new Item.Properties()));
	public static final DeferredItem<Item> ARCHITECTS_WAND = REGISTRY.register("architects_wand", () -> new ArchitectsWandItem(new Item.Properties()));
}
