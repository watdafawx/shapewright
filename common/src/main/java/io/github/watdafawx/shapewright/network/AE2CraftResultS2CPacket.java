package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.compat.ae2.AE2Integration.CraftOutcome;
import io.github.watdafawx.shapewright.compat.ae2.AE2Integration.CraftResult;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C packet: server reports the outcome of a {@link RequestAE2CraftC2SPacket} batch
 * back to the Materials screen.
 */
public record AE2CraftResultS2CPacket(List<CraftResult> results, boolean restock) implements CustomPacketPayload {

    public static final Type<AE2CraftResultS2CPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "ae2_craft_result"));

    public static final StreamCodec<FriendlyByteBuf, AE2CraftResultS2CPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeBoolean(p.restock);
                buf.writeVarInt(p.results.size());
                for (CraftResult r : p.results) {
                    buf.writeResourceLocation(BuiltInRegistries.ITEM.getKey(r.item()));
                    buf.writeVarInt(r.count());
                    buf.writeByte(r.outcome().ordinal());
                }
            },
            buf -> {
                boolean restock = buf.readBoolean();
                // a restock can order an item more than once
                int n = Math.max(0, buf.readVarInt());
                List<CraftResult> list = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    Item item = BuiltInRegistries.ITEM.get(buf.readResourceLocation());
                    int count = buf.readVarInt();
                    CraftOutcome outcome = CraftOutcome.byOrdinal(buf.readByte());
                    list.add(new CraftResult(item, count, outcome));
                }
                return new AE2CraftResultS2CPacket(List.copyOf(list), restock);
            }
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
