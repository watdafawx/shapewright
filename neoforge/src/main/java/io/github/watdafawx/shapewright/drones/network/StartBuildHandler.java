package io.github.watdafawx.shapewright.drones.network;

import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.construction.ObstacleMode;
import io.github.watdafawx.shapewright.drones.config.StationConfig;
import io.github.watdafawx.shapewright.drones.security.DroneSecurity;
import io.github.watdafawx.shapewright.drones.security.StationAccess;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Server handler for {@link StartBuildPacket}: checks the player may use the station, that the server config allows
 * what they asked for (OP override, "Clear them"), and that they may use OP override at all, then asks the station to
 * start or resume the build. The station fires the cancellable BuildStarted event before it actually starts.
 */
public class StartBuildHandler {
    public static void handle(final StartBuildPacket packet, final IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            DroneStationBlockEntity station = DroneSecurity.authorize(player, packet.stationPos());
            if (station == null) return;

            boolean resuming = station.isPaused();
            // A resumed build keeps its own mode, so resuming an OP override build needs the same permission.
            boolean override = resuming ? station.isCreativeBuild() : packet.opOverride();

            if (station.isBuilding) {
                player.sendSystemMessage(Component.literal("This station is already building.").withStyle(ChatFormatting.RED));
            } else if (!station.hasBlueprint()) {
                player.sendSystemMessage(Component.literal("No schematic loaded!").withStyle(ChatFormatting.RED));
            } else if (override && !StationConfig.allowOpOverride()) {
                player.sendSystemMessage(Component.literal("OP override is turned off on this server.").withStyle(ChatFormatting.RED));
            } else if (!resuming && packet.obstacles() == ObstacleMode.CLEAR && !StationConfig.allowClearMode()) {
                player.sendSystemMessage(Component.literal("\"Clear them\" is turned off on this server. Pick another \"Blocks in the way\" setting.")
                    .withStyle(ChatFormatting.RED));
            } else if (override && !StationAccess.mayOverride(player)) {
                player.sendSystemMessage(Component.literal(resuming
                        ? "This is an OP override build: only operators and players in creative mode can resume it."
                        : "OP override is only for operators and players in creative mode.")
                    .withStyle(ChatFormatting.RED));
            } else {
                // The drones act as this player for the whole build (claims/protection apply to them).
                // The station surveys the area first and reports back (deployed / resumed / what's in the way) when done.
                // If the station let go of its parsed schematic while idle, it reads it again and starts right after.
                if (!resuming) station.setBuildOptions(packet.drainFluids(), packet.moveMobs(), packet.edgeWidth());
                station.requestBuild(player, packet.obstacles(), override);
            }
        });
    }
}
