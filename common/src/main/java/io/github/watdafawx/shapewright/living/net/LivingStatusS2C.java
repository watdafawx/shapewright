package io.github.watdafawx.shapewright.living.net;

import io.github.watdafawx.shapewright.Constants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * How an edit went. On success {@code used} / {@code refunded} say what moved; when refused for lack of
 * materials {@code missing} says what to get ({@link LivingActionC2S.Action#CRAFT_MISSING} can craft it).
 *
 * @param id the build the edit was about
 */
public record LivingStatusS2C(boolean ok, UUID id, Component message, List<Amount> used, List<Amount> refunded,
                              List<Missing> missing) implements CustomPacketPayload {

    /** @param network how many of {@code count} came from, or went to, the ME network */
    public record Amount(Item item, int count, int network) {}

    public record Missing(Item item, int count, boolean craftable) {}

    private static final int MAX = 64;

    public static final Type<LivingStatusS2C> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "living_status"));

    public static final StreamCodec<RegistryFriendlyByteBuf, LivingStatusS2C> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeBoolean(p.ok);
                buf.writeUUID(p.id);
                ComponentSerialization.TRUSTED_STREAM_CODEC.encode(buf, p.message);
                writeAmounts(buf, p.used);
                writeAmounts(buf, p.refunded);
                buf.writeVarInt(Math.min(p.missing.size(), MAX));
                for (Missing m : p.missing.subList(0, Math.min(p.missing.size(), MAX))) {
                    buf.writeResourceLocation(BuiltInRegistries.ITEM.getKey(m.item));
                    buf.writeVarInt(m.count);
                    buf.writeBoolean(m.craftable);
                }
            },
            buf -> {
                boolean ok = buf.readBoolean();
                UUID id = buf.readUUID();
                Component message = ComponentSerialization.TRUSTED_STREAM_CODEC.decode(buf);
                List<Amount> used = readAmounts(buf), refunded = readAmounts(buf);
                int n = Math.min(buf.readVarInt(), MAX);
                List<Missing> missing = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    missing.add(new Missing(BuiltInRegistries.ITEM.get(buf.readResourceLocation()),
                            buf.readVarInt(), buf.readBoolean()));
                }
                return new LivingStatusS2C(ok, id, message, used, refunded, missing);
            });

    private static void writeAmounts(RegistryFriendlyByteBuf buf, List<Amount> list) {
        buf.writeVarInt(Math.min(list.size(), MAX));
        for (Amount a : list.subList(0, Math.min(list.size(), MAX))) {
            buf.writeResourceLocation(BuiltInRegistries.ITEM.getKey(a.item));
            buf.writeVarInt(a.count);
            buf.writeVarInt(a.network);
        }
    }

    private static List<Amount> readAmounts(RegistryFriendlyByteBuf buf) {
        int n = Math.min(buf.readVarInt(), MAX);
        List<Amount> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            out.add(new Amount(BuiltInRegistries.ITEM.get(buf.readResourceLocation()), buf.readVarInt(), buf.readVarInt()));
        }
        return out;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
