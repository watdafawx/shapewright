package io.github.watdafawx.shapewright.drones.network;

import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Server -> Client: a drone just left a station. Clients animate the whole flight locally
 * from (startTick, travelTicks), so nothing else is ever sent for that drone.
 * It also carries build progress (launched/total) and the next queued block for the status display.
 *
 * @param nextStateId block state id of the next queued block, or -1 if this was the last drone
 */
public record DroneLaunchPacket(BlockPos stationPos, BlockPos targetPos, int stateId, long startTick, int travelTicks, boolean destruction,
                                int launched, int total, int nextStateId, boolean nextIsDestruction)
        implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<DroneLaunchPacket> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("shapewright", "drone_launch"));

    public static final StreamCodec<FriendlyByteBuf, DroneLaunchPacket> CODEC = StreamCodec.of(
        (buf, p) -> {
            buf.writeBlockPos(p.stationPos());
            buf.writeBlockPos(p.targetPos());
            buf.writeVarInt(p.stateId());
            buf.writeVarLong(p.startTick());
            buf.writeVarInt(p.travelTicks());
            buf.writeBoolean(p.destruction());
            buf.writeVarInt(p.launched());
            buf.writeVarInt(p.total());
            buf.writeVarInt(p.nextStateId() + 1); // shift so -1 encodes as a 1-byte varint
            buf.writeBoolean(p.nextIsDestruction());
        },
        buf -> new DroneLaunchPacket(buf.readBlockPos(), buf.readBlockPos(), buf.readVarInt(), buf.readVarLong(), buf.readVarInt(), buf.readBoolean(),
            buf.readVarInt(), buf.readVarInt(), buf.readVarInt() - 1, buf.readBoolean())
    );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    // Uses only common classes, so it is safe to register on a dedicated server.
    public static void handle(final DroneLaunchPacket packet, final IPayloadContext context) {
        context.enqueueWork(() -> {
            Level level = context.player().level();
            if (level.getBlockEntity(packet.stationPos()) instanceof DroneStationBlockEntity station) {
                station.addClientDrone(new DroneStationBlockEntity.ClientDrone(
                    packet.targetPos(),
                    Block.stateById(packet.stateId()),
                    packet.startTick(),
                    packet.travelTicks(),
                    packet.destruction()
                ));
                station.updateClientProgress(
                    packet.launched(),
                    packet.total(),
                    packet.nextStateId() < 0 ? null : Block.stateById(packet.nextStateId()),
                    packet.nextIsDestruction()
                );
            }
        });
    }
}
