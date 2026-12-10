package io.github.watdafawx.shapewright.drones.init;

import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.DeferredHolder;

import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.core.registries.BuiltInRegistries;

import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.Drones;

/** The mod's block entity types: just the Drone Station's. */
public class DroneBlockEntities {
	public static final DeferredRegister<BlockEntityType<?>> REGISTRY = DeferredRegister.create(BuiltInRegistries.BLOCK_ENTITY_TYPE, Drones.MODID);
	@SuppressWarnings("DataFlowIssue")
	public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<DroneStationBlockEntity>> DRONE_STATION = REGISTRY.register("drone_station",
			() -> BlockEntityType.Builder.of(DroneStationBlockEntity::new, DroneBlocks.DRONE_STATION.get()).build(null));
	// The station has no inventory, so (unlike the MCreator-generated code) no item capability is registered for it.
}
