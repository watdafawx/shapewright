package io.github.watdafawx.shapewright.drones.network;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Server -> Client: "this station's schematic is {@code totalBytes} long and has this fingerprint (SHA-256)".
 * A client that already has a file with that fingerprint uses its copy; otherwise it answers with a
 * {@link BlueprintRequestPacket} and the file follows as {@link BlueprintDataPacket} pieces.
 * {@code totalBytes == 0} means "this station has no schematic".
 */
public record BlueprintOfferPacket(BlockPos stationPos, int revision, int totalBytes, byte[] hash) implements CustomPacketPayload {

    public static final int HASH_BYTES = 32;

    public static final CustomPacketPayload.Type<BlueprintOfferPacket> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("shapewright", "blueprint_offer"));

    public static final StreamCodec<FriendlyByteBuf, BlueprintOfferPacket> CODEC = StreamCodec.of(
        (buf, p) -> {
            buf.writeBlockPos(p.stationPos());
            buf.writeInt(p.revision());
            buf.writeVarInt(p.totalBytes());
            buf.writeByteArray(p.hash());
        },
        buf -> new BlueprintOfferPacket(buf.readBlockPos(), buf.readInt(), buf.readVarInt(), buf.readByteArray(HASH_BYTES))
    );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    // Uses only common classes, so it is safe to register on a dedicated server.
    public static void handle(final BlueprintOfferPacket packet, final IPayloadContext context) {
        context.enqueueWork(() -> {
            if (BlueprintDownloads.receiveOffer(context.player().level(), packet)) {
                context.reply(new BlueprintRequestPacket(packet.stationPos(), packet.revision()));
            }
        });
    }
}
