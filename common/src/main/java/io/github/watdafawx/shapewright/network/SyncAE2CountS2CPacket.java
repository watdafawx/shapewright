package io.github.watdafawx.shapewright.network;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import io.github.watdafawx.shapewright.Constants;

/**
 * S2C packet: server responds with how many of {@code item} the player has
 * on their AE2 ME network, whether an autocrafting pattern exists, and how many are currently crafting.
 */
public record SyncAE2CountS2CPacket(Item item, int count, boolean craftable, int crafting) implements CustomPacketPayload {

    public SyncAE2CountS2CPacket(Item item, int count) {
        this(item, count, false, 0);
    }

    public static final Type<SyncAE2CountS2CPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "sync_ae2_count"));

    public static final StreamCodec<FriendlyByteBuf, SyncAE2CountS2CPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeResourceLocation(BuiltInRegistries.ITEM.getKey(p.item));
                buf.writeVarInt(p.count);
                buf.writeBoolean(p.craftable);
                buf.writeVarInt(p.crafting);
            },
            buf -> {
                Item item = BuiltInRegistries.ITEM.get(buf.readResourceLocation());
                int count = buf.readVarInt();
                boolean craftable = buf.readBoolean();
                int crafting = buf.readVarInt();
                return new SyncAE2CountS2CPacket(item, count, craftable, crafting);
            }
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
