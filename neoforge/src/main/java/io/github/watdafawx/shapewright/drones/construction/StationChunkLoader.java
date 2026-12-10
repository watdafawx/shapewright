package io.github.watdafawx.shapewright.drones.construction;

import io.github.watdafawx.shapewright.drones.Drones;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.world.chunk.RegisterTicketControllersEvent;
import net.neoforged.neoforge.common.world.chunk.TicketController;

/**
 * Chunk tickets for building stations (owned by the station's position). A build that was running when the server
 * stopped comes back paused, so every ticket left in the save is dropped when the world loads.
 */
public final class StationChunkLoader {

    private StationChunkLoader() {}

    public static final TicketController CONTROLLER = new TicketController(
        ResourceLocation.fromNamespaceAndPath(Drones.MODID, "drone_station"),
        (level, tickets) -> tickets.getBlockTickets().keySet().forEach(tickets::removeAllTickets));

    @SubscribeEvent
    public static void register(RegisterTicketControllersEvent event) {
        event.register(CONTROLLER);
    }

    /** Adds or removes the station's ticket on one chunk. Adding loads the chunk right away if it isn't loaded. */
    public static void force(ServerLevel level, BlockPos station, int chunkX, int chunkZ, boolean add) {
        try {
            CONTROLLER.forceChunk(level, station, chunkX, chunkZ, add, false);
        } catch (RuntimeException e) {
            Drones.LOGGER.warn("Shapewright Drones: couldn't {} chunk [{}, {}] for the Drone Station at {}",
                add ? "load" : "release", chunkX, chunkZ, station.toShortString(), e);
        }
    }
}
