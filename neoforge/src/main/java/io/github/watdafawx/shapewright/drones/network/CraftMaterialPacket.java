package io.github.watdafawx.shapewright.drones.network;

import appeng.api.stacks.AEKey;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.security.DroneSecurity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.jetbrains.annotations.Nullable;

/**
 * Client -> Server: start AE2 autocrafting on the station's ME network for one material ({@code key != null})
 * or all craftable missing materials ({@code key == null}).
 */
public record CraftMaterialPacket(BlockPos stationPos, @Nullable AEKey key, long amount) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<CraftMaterialPacket> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("shapewright", "craft_material"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CraftMaterialPacket> CODEC = StreamCodec.of(
        (buf, p) -> {
            buf.writeBlockPos(p.stationPos());
            buf.writeBoolean(p.key() != null);
            if (p.key() != null) AEKey.writeKey(buf, p.key());
            buf.writeVarLong(p.amount());
        },
        buf -> {
            BlockPos pos = buf.readBlockPos();
            AEKey key = buf.readBoolean() ? AEKey.readKey(buf) : null;
            return new CraftMaterialPacket(pos, key, buf.readVarLong());
        }
    );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(final CraftMaterialPacket packet, final IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            DroneStationBlockEntity station = DroneSecurity.authorize(player, packet.stationPos());
            if (station == null) return;
            station.requestManualCraft(player, packet.key(), packet.amount());
        });
    }
}
