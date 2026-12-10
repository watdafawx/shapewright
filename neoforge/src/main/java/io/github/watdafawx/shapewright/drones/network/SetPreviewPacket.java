package io.github.watdafawx.shapewright.drones.network;

import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.security.DroneSecurity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Client -> Server: turn a station's shared preview wireframe on or off.
 * Sends the desired value (not a toggle) so a double-click can't leave clients out of sync.
 */
public record SetPreviewPacket(BlockPos stationPos, boolean previewing) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<SetPreviewPacket> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("shapewright", "set_preview"));

    public static final StreamCodec<FriendlyByteBuf, SetPreviewPacket> CODEC = StreamCodec.of(
        (buf, p) -> {
            buf.writeBlockPos(p.stationPos());
            buf.writeBoolean(p.previewing());
        },
        buf -> new SetPreviewPacket(buf.readBlockPos(), buf.readBoolean())
    );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(final SetPreviewPacket packet, final IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            DroneStationBlockEntity station = DroneSecurity.authorize(player, packet.stationPos());
            if (station != null) station.setPreviewing(packet.previewing());
        });
    }
}
