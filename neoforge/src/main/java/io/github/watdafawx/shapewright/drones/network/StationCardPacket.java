package io.github.watdafawx.shapewright.drones.network;

import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.construction.AccelCards;
import io.github.watdafawx.shapewright.drones.security.DroneSecurity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Client -> Server: the card slots beside the station screen.
 *
 * @param install put a card from the player's inventory in, or take one out of the station
 * @param slot    the inventory slot to install from, or the card slot to empty
 * @param all     install as many of that stack as fit
 */
public record StationCardPacket(BlockPos stationPos, boolean install, int slot, boolean all) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<StationCardPacket> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("shapewright", "station_card"));

    public static final StreamCodec<FriendlyByteBuf, StationCardPacket> CODEC = StreamCodec.of(
        (buf, p) -> {
            buf.writeBlockPos(p.stationPos());
            buf.writeBoolean(p.install());
            buf.writeVarInt(p.slot());
            buf.writeBoolean(p.all());
        },
        buf -> new StationCardPacket(buf.readBlockPos(), buf.readBoolean(), buf.readVarInt(), buf.readBoolean())
    );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(final StationCardPacket packet, final IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            DroneStationBlockEntity station = DroneSecurity.authorize(player, packet.stationPos(), false);
            if (station == null) return;
            if (!packet.install()) {
                station.ejectCard(packet.slot(), player);
                return;
            }
            var inventory = player.getInventory();
            if (packet.slot() < 0 || packet.slot() >= inventory.getContainerSize()) return;
            ItemStack stack = inventory.getItem(packet.slot());
            if (!AccelCards.isCard(stack.getItem())) return;
            int offered = packet.all() ? stack.getCount() : 1;
            int left = station.getUpgrades().addItems(stack.copyWithCount(offered)).getCount();
            stack.shrink(offered - left);
            inventory.setChanged();
        });
    }
}
