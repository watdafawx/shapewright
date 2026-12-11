package io.github.watdafawx.shapewright.living.net;

import io.github.watdafawx.shapewright.Constants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;

import java.util.ArrayList;
import java.util.List;

/**
 * Building materials the player can use: every item in their inventory or ME network that is a valid
 * family block, plus the stairs/slabs/walls/fences/panes/lanterns that go with builds.
 *
 * @param aeLinked whether a wireless terminal reaching an ME network was found
 */
public record LivingStockS2C(boolean aeLinked, List<Stock> items) implements CustomPacketPayload {

    /** @param family whether this item can be picked as a build's material */
    public record Stock(Item item, int inventory, int network, boolean family) {
        public int total() {
            return (int) Math.min(Integer.MAX_VALUE, (long) inventory + network);
        }
    }

    public static final int MAX = 512;

    public static final Type<LivingStockS2C> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "living_stock"));

    public static final StreamCodec<FriendlyByteBuf, LivingStockS2C> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeBoolean(p.aeLinked);
                int n = Math.min(p.items.size(), MAX);
                buf.writeVarInt(n);
                for (Stock s : p.items.subList(0, n)) {
                    buf.writeResourceLocation(BuiltInRegistries.ITEM.getKey(s.item));
                    buf.writeVarInt(s.inventory);
                    buf.writeVarInt(s.network);
                    buf.writeBoolean(s.family);
                }
            },
            buf -> {
                boolean linked = buf.readBoolean();
                int n = Math.min(buf.readVarInt(), MAX);
                List<Stock> out = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    out.add(new Stock(BuiltInRegistries.ITEM.get(buf.readResourceLocation()),
                            buf.readVarInt(), buf.readVarInt(), buf.readBoolean()));
                }
                return new LivingStockS2C(linked, out);
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
