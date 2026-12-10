package io.github.watdafawx.shapewright.drones.init;

import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.DeferredBlock;

import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.Block;

import io.github.watdafawx.shapewright.drones.block.DroneStationBlock;
import io.github.watdafawx.shapewright.drones.Drones;

/** The mod's blocks: just the Drone Station. */
public class DroneBlocks {
	public static final DeferredRegister.Blocks REGISTRY = DeferredRegister.createBlocks(Drones.MODID);
	public static final DeferredBlock<Block> DRONE_STATION = REGISTRY.register("drone_station", () -> new DroneStationBlock(BlockBehaviour.Properties.of()));
}
