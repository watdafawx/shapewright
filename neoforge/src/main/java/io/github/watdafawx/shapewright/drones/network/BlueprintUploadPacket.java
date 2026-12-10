package io.github.watdafawx.shapewright.drones.network;

import io.github.watdafawx.shapewright.drones.security.DroneSecurity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client -> Server: one piece of a schematic upload. A file is sent as {@code chunkCount} pieces of
 * {@link DroneSecurity#UPLOAD_CHUNK_BYTES} (the last may be shorter), in order, all with the same {@code uploadId}.
 * The server reassembles them (see {@link BlueprintTransfers}) and only then checks and parses the file.
 */
public record BlueprintUploadPacket(BlockPos stationPos, int uploadId, int chunkIndex, int chunkCount, int totalBytes,
                                    String fileName, byte[] data) implements CustomPacketPayload {

    public static final int MAX_NAME_LENGTH = 256;
    /** Enough pieces for the largest allowed file. */
    public static final int MAX_CHUNKS = (DroneSecurity.MAX_BLUEPRINT_BYTES + DroneSecurity.UPLOAD_CHUNK_BYTES - 1) / DroneSecurity.UPLOAD_CHUNK_BYTES;

    public static final CustomPacketPayload.Type<BlueprintUploadPacket> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("shapewright", "blueprint_upload"));

    public static final StreamCodec<FriendlyByteBuf, BlueprintUploadPacket> CODEC = StreamCodec.of(
        (buf, p) -> {
            buf.writeBlockPos(p.stationPos());
            buf.writeInt(p.uploadId());
            buf.writeVarInt(p.chunkIndex());
            buf.writeVarInt(p.chunkCount());
            buf.writeVarInt(p.totalBytes());
            buf.writeUtf(p.fileName(), MAX_NAME_LENGTH);
            buf.writeByteArray(p.data());
        },
        // Every length is bounded on read, so a forged packet can't make the server allocate much.
        buf -> new BlueprintUploadPacket(buf.readBlockPos(), buf.readInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
            buf.readUtf(MAX_NAME_LENGTH), buf.readByteArray(DroneSecurity.UPLOAD_CHUNK_BYTES))
    );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
