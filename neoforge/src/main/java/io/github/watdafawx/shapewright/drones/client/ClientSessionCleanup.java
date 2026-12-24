package io.github.watdafawx.shapewright.drones.client;

import io.github.watdafawx.shapewright.drones.network.BlueprintDownloads;
import io.github.watdafawx.shapewright.drones.network.MaterialsPacket;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

/**
 * Leaving a world or server forgets per-world client data, so a station at the same coordinates in the next world
 * never briefly shows the last world's schematic or materials list.
 */
public final class ClientSessionCleanup {

    private ClientSessionCleanup() {}

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        BlueprintDownloads.clearSession();
        io.github.watdafawx.shapewright.drones.client.renderer.HologramMesh.clear();
        MaterialsPacket.CLIENT_CACHE.clear();
        io.github.watdafawx.shapewright.drones.client.renderer.StationGhosts.clear();
    }
}
