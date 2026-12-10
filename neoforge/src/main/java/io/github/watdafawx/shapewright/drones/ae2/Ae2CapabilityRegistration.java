package io.github.watdafawx.shapewright.drones.ae2;

import appeng.api.AECapabilities;
import io.github.watdafawx.shapewright.drones.init.DroneBlockEntities;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

/** Lets ME cables find and connect to the Drone Station. */
public final class Ae2CapabilityRegistration {

    private Ae2CapabilityRegistration() {}

    @SubscribeEvent
    public static void registerCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(AECapabilities.IN_WORLD_GRID_NODE_HOST,
            DroneBlockEntities.DRONE_STATION.get(), (station, context) -> station);
    }
}
