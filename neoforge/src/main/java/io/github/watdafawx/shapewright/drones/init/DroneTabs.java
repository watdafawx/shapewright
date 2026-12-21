package io.github.watdafawx.shapewright.drones.init;

import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.DeferredHolder;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.network.chat.Component;
import net.minecraft.core.registries.Registries;

import io.github.watdafawx.shapewright.drones.Drones;

/** The mod's creative tab, holding the Drone Station and the Architect's Wand. */
public class DroneTabs {
	public static final DeferredRegister<CreativeModeTab> REGISTRY = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, Drones.MODID);
	public static final DeferredHolder<CreativeModeTab, CreativeModeTab> TAB = REGISTRY.register("drones",
			() -> CreativeModeTab.builder().title(Component.translatable("item_group.shapewright.drones")).icon(() -> new ItemStack(DroneBlocks.DRONE_STATION.get())).displayItems((parameters, tabData) -> {
				tabData.accept(DroneBlocks.DRONE_STATION.get().asItem());
				tabData.accept(DroneItems.ARCHITECTS_WAND.get());
				if (DroneItems.ARRAY != null) tabData.accept(DroneItems.ARRAY.get());
			}).build());
}