package io.github.watdafawx.shapewright.drones.network;

import io.github.watdafawx.shapewright.drones.security.DroneSecurity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Server -> Client: one piece of a station's schematic. Sent when a player starts seeing the station's chunk and
 * whenever the schematic changes. {@code totalBytes == 0} means "this station has no schematic".
 * The schematic deliberately never rides in the block entity's own sync data: that goes out inside chunk packets,
 * which can't be split, and a big file there would disconnect players.
 */
public record BlueprintDataPacket(BlockPos stationPos, int transferId, int chunkIndex, int chunkCount, int totalBytes, byte[] data)
        implements CustomPacketPayload {

    public static final int MAX_CHUNKS = (DroneSecurity.MAX_BLUEPRINT_BYTES + DroneSecurity.DOWNLOAD_CHUNK_BYTES - 1) / DroneSecurity.DOWNLOAD_CHUNK_BYTES;

    public static final CustomPacketPayload.Type<BlueprintDataPacket> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("shapewright", "blueprint_data"));

    public static final StreamCodec<FriendlyByteBuf, BlueprintDataPacket> CODEC = StreamCodec.of(
        (buf, p) -> {
            buf.writeBlockPos(p.stationPos());
            buf.writeInt(p.transferId());
            buf.writeVarInt(p.chunkIndex());
            buf.writeVarInt(p.chunkCount());
            buf.writeVarInt(p.totalBytes());
            buf.writeByteArray(p.data());
        },
        buf -> new BlueprintDataPacket(buf.readBlockPos(), buf.readInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
            buf.readByteArray(DroneSecurity.DOWNLOAD_CHUNK_BYTES))
    );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    // Uses only common classes, so it is safe to register on a dedicated server.
    public static void handle(final BlueprintDataPacket packet, final IPayloadContext context) {
        context.enqueueWork(() -> BlueprintDownloads.receive(context.player().level(), packet));
    }
}
