package io.github.watdafawx.shapewright.drones.network;

import appeng.api.stacks.AEKey;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.security.DroneSecurity;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Client -> Server: the "Skip" button on a materials row. The running build stops waiting for this
 * material: what the network has still gets used, blocks that would need more are left out.
 */
public record SkipMaterialPacket(BlockPos stationPos, AEKey key) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<SkipMaterialPacket> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("shapewright", "skip_material"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SkipMaterialPacket> CODEC = StreamCodec.of(
        (buf, p) -> {
            buf.writeBlockPos(p.stationPos());
            AEKey.writeKey(buf, p.key());
        },
        buf -> {
            BlockPos pos = buf.readBlockPos();
            AEKey key = AEKey.readKey(buf);
            if (key == null) throw new IllegalArgumentException("Invalid material");
            return new SkipMaterialPacket(pos, key);
        }
    );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(final SkipMaterialPacket packet, final IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            DroneStationBlockEntity station = DroneSecurity.authorize(player, packet.stationPos());
            if (station == null) return;
            // Only materials the running build actually uses can be skipped (checked inside), so junk keys do nothing.
            if (!station.skipMaterial(packet.key())) return;

            player.sendSystemMessage(Component.literal("Skipping ").append(packet.key().getDisplayName())
                .append(": blocks that need more than the network has will be left out.")
                .withStyle(ChatFormatting.YELLOW));
            // Refresh the list right away so the button turns into "skipping".
            PacketDistributor.sendToPlayer(player, new MaterialsPacket(packet.stationPos(), station.getMaterialsSnapshot()));
        });
    }
}
