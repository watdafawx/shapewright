package io.github.watdafawx.shapewright.drones.network;

import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.security.DroneSecurity;
import io.github.watdafawx.shapewright.drones.security.StationAccess;
import io.github.watdafawx.shapewright.drones.security.StationSessions;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Client -> Server: simple station buttons that carry no data beyond which station. */
public record StationActionPacket(BlockPos stationPos, Action action) implements CustomPacketPayload {

    public enum Action {
        /** Stop the running build; in-flight materials return to the network. */
        STOP_BUILD,
        /** Owner/operator only: Private -> Team -> Public -> Private. */
        CYCLE_ACCESS,
        /** Ask for the materials list (answered with a {@link MaterialsPacket}). */
        REQUEST_MATERIALS,
        /** Low -> Medium -> High -> Low, also while building. */
        CYCLE_LOAD;

        private static final Action[] VALUES = values();
    }

    public static final CustomPacketPayload.Type<StationActionPacket> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("shapewright", "station_action"));

    public static final StreamCodec<FriendlyByteBuf, StationActionPacket> CODEC = StreamCodec.of(
        (buf, p) -> {
            buf.writeBlockPos(p.stationPos());
            buf.writeVarInt(p.action().ordinal());
        },
        buf -> {
            BlockPos pos = buf.readBlockPos();
            int ordinal = buf.readVarInt();
            if (ordinal < 0 || ordinal >= Action.VALUES.length) throw new IllegalArgumentException("Invalid station action");
            return new StationActionPacket(pos, Action.VALUES[ordinal]);
        }
    );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(final StationActionPacket packet, final IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;

            if (packet.action() == Action.CYCLE_ACCESS) {
                // Managing access is owner/op only, so it doesn't go through the normal "can use" gate.
                if (!DroneSecurity.canUseStation(player, packet.stationPos())) return;
                if (!StationSessions.has(player, packet.stationPos())) return;
                if (!(player.level().getBlockEntity(packet.stationPos()) instanceof DroneStationBlockEntity station)) return;
                if (!StationAccess.canManage(player, station)) {
                    player.sendSystemMessage(Component.literal("Only the station's owner can change who may use it.").withStyle(ChatFormatting.RED));
                    return;
                }
                if (station.getStationOwnerId() == null) station.claimOwnership(player);
                station.setAccessMode(station.getAccessMode().next());
                return;
            }

            // The materials list is polled every second while the GUI is open: don't spam denial messages.
            boolean quiet = packet.action() == Action.REQUEST_MATERIALS;
            DroneStationBlockEntity station = DroneSecurity.authorize(player, packet.stationPos(), quiet);
            if (station == null) return;
            switch (packet.action()) {
                case STOP_BUILD -> {
                    boolean wasPaused = station.isPaused();
                    if (station.stopBuild()) {
                        player.sendSystemMessage(Component.literal(wasPaused
                                ? "Paused build cancelled."
                                : "Build stopped. Materials in flight were returned to the network.")
                            .withStyle(ChatFormatting.YELLOW));
                    }
                }
                case REQUEST_MATERIALS -> {
                    // While the schematic is still being read (right after a world loads) there is no list yet:
                    // don't answer, so the screen keeps showing "Loading..." and asks again shortly.
                    station.getBlueprint(); // starts or collects the background read
                    if (station.isBuilding || !station.isBlueprintLoading())
                        PacketDistributor.sendToPlayer(player, new MaterialsPacket(packet.stationPos(), station.getMaterialsSnapshot()));
                }
                case CYCLE_LOAD -> station.setServerLoad(station.getServerLoad().next());
                default -> {}
            }
        });
    }
}
