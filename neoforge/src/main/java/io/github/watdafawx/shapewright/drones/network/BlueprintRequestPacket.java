package io.github.watdafawx.shapewright.drones.network;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Client -> Server: "I don't have the schematic you just offered, please send it." Only honoured once per offer. */
public record BlueprintRequestPacket(BlockPos stationPos, int revision) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<BlueprintRequestPacket> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("shapewright", "blueprint_request"));

    public static final StreamCodec<FriendlyByteBuf, BlueprintRequestPacket> CODEC = StreamCodec.of(
        (buf, p) -> {
            buf.writeBlockPos(p.stationPos());
            buf.writeInt(p.revision());
        },
        buf -> new BlueprintRequestPacket(buf.readBlockPos(), buf.readInt())
    );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(final BlueprintRequestPacket packet, final IPayloadContext context) {
        context.enqueueWork(() -> BlueprintTransfers.handleRequest(context, packet));
    }
}
