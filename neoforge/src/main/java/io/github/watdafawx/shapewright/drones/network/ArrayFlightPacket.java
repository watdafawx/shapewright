package io.github.watdafawx.shapewright.drones.network;

import io.github.watdafawx.shapewright.drones.PersonalArray;
import io.github.watdafawx.shapewright.drones.init.DroneItems;
import io.github.watdafawx.shapewright.network.BuildAnimationS2CPacket;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** One small, sampled batch per builder per tick. The normal build packet still controls landing. */
public record ArrayFlightPacket(int playerId, BuildAnimationS2CPacket batch) implements CustomPacketPayload {
    static final Type<ArrayFlightPacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("shapewright", "array_flight"));
    static final StreamCodec<FriendlyByteBuf, ArrayFlightPacket> CODEC = StreamCodec.of(
        (buf, p) -> {
            buf.writeVarInt(p.playerId);
            BuildAnimationS2CPacket.STREAM_CODEC.encode(buf, p.batch);
        }, buf -> new ArrayFlightPacket(buf.readVarInt(), BuildAnimationS2CPacket.STREAM_CODEC.decode(buf)));

    public Type<ArrayFlightPacket> type() { return TYPE; }

    public static void launch(ServerPlayer player, BuildAnimationS2CPacket batch) {
        if (!PersonalArray.worn(player, true)) return;
        int size = Math.min(6, batch.positions().length);
        long[] positions = new long[size];
        int[] states = new int[size];
        for (int i = 0; i < size; i++) {
            int index = i * batch.positions().length / size;
            positions[i] = batch.positions()[index];
            states[i] = batch.states()[index];
        }
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(player, new ArrayFlightPacket(player.getId(),
            new BuildAnimationS2CPacket(positions, states, batch.ticks())));
    }

    static void handle(ArrayFlightPacket packet, IPayloadContext context) {
        if (DroneItems.ARRAY != null) context.enqueueWork(() ->
            io.github.watdafawx.shapewright.drones.client.renderer.ArrayRenderer.launch(packet));
    }
}
