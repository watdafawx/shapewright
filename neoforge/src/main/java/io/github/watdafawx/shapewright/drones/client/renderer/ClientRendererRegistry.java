package io.github.watdafawx.shapewright.drones.client.renderer;

import io.github.watdafawx.shapewright.drones.init.DroneBlockEntities;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/** Client: registers {@link DroneStationRenderer} for the Drone Station block entity. */
public class ClientRendererRegistry {

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(DroneBlockEntities.DRONE_STATION.get(), context -> {
            var renderer = new DroneStationRenderer(context);
            ArrayRenderer.flights = renderer;
            return renderer;
        });
    }
}
