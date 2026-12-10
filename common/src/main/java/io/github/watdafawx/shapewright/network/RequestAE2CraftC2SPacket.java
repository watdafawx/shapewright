package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.compat.ae2.AE2Integration.CraftRequest;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;

/**
 * C2S packet: client asks the server to submit one or more AE2 autocraft jobs
 * from the Materials screen so the crafted items become available on the ME network.
 * <p>With {@code restock}, each count is how many the network should end up holding, and the server
 * works out what to craft, including ingredients the other crafts use up.
 */
public record RequestAE2CraftC2SPacket(List<CraftRequest> requests, boolean restock) implements CustomPacketPayload {

    public static final int MAX_REQUESTS = 512;
    public static final int MAX_COUNT_PER_ITEM = 1_000_000;

    public static final Type<RequestAE2CraftC2SPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "request_ae2_craft"));

    public static final StreamCodec<FriendlyByteBuf, RequestAE2CraftC2SPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeBoolean(p.restock);
                int n = Math.min(p.requests.size(), MAX_REQUESTS);
                buf.writeVarInt(n);
                for (int i = 0; i < n; i++) {
                    CraftRequest r = p.requests.get(i);
                    buf.writeResourceLocation(BuiltInRegistries.ITEM.getKey(r.item()));
                    buf.writeVarInt(Math.max(1, Math.min(r.count(), MAX_COUNT_PER_ITEM)));
                }
            },
            buf -> {
                boolean restock = buf.readBoolean();
                int n = Math.min(Math.max(0, buf.readVarInt()), MAX_REQUESTS);
                List<CraftRequest> list = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    Item item = BuiltInRegistries.ITEM.get(buf.readResourceLocation());
                    int count = Math.max(1, Math.min(buf.readVarInt(), MAX_COUNT_PER_ITEM));
                    if (item != Items.AIR) list.add(new CraftRequest(item, count));
                }
                return new RequestAE2CraftC2SPacket(List.copyOf(list), restock);
            }
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
