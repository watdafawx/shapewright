package io.github.watdafawx.shapewright.drones.network;

import io.github.watdafawx.shapewright.drones.construction.ObstacleMode;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client -> Server: start a build, or resume a paused one (a resumed build keeps its own settings).
 *
 * @param obstacles  what to do about blocks in the way
 * @param opOverride build from nothing (no ME network or items). The server only honours it for
 *                   creative-mode players and operators.
 */
public record StartBuildPacket(BlockPos stationPos, ObstacleMode obstacles, boolean opOverride, boolean drainFluids,
                               boolean moveMobs, int edgeWidth) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<StartBuildPacket> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("shapewright", "start_build"));

    public static final StreamCodec<FriendlyByteBuf, StartBuildPacket> CODEC = StreamCodec.of(
        (buf, packet) -> {
            buf.writeBlockPos(packet.stationPos());
            buf.writeVarInt(packet.obstacles().ordinal());
            buf.writeBoolean(packet.opOverride());
            buf.writeBoolean(packet.drainFluids());
            buf.writeBoolean(packet.moveMobs());
            buf.writeVarInt(packet.edgeWidth());
        },
        buf -> new StartBuildPacket(buf.readBlockPos(), ObstacleMode.byOrdinal(buf.readVarInt()), buf.readBoolean(),
            buf.readBoolean(), buf.readBoolean(), buf.readVarInt())
    );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
