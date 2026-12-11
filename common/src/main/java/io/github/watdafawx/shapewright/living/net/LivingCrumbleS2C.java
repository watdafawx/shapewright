package io.github.watdafawx.shapewright.living.net;

import io.github.watdafawx.shapewright.Constants;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * These blocks were just taken out of a build; draw them tumbling away.
 *
 * @param positions {@code BlockPos.asLong()} values
 * @param states    {@code Block.getId(state)} of what stood there
 */
public record LivingCrumbleS2C(long[] positions, int[] states) implements CustomPacketPayload {

    public static final int MAX_BLOCKS = 1024;

    public static final Type<LivingCrumbleS2C> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "living_crumble"));

    public static final StreamCodec<FriendlyByteBuf, LivingCrumbleS2C> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                int n = Math.min(p.positions.length, MAX_BLOCKS);
                buf.writeVarInt(n);
                for (int i = 0; i < n; i++) {
                    buf.writeLong(p.positions[i]);
                    buf.writeVarInt(p.states[i]);
                }
            },
            buf -> {
                int n = Math.min(buf.readVarInt(), MAX_BLOCKS);
                long[] positions = new long[n];
                int[] states = new int[n];
                for (int i = 0; i < n; i++) {
                    positions[i] = buf.readLong();
                    states[i] = buf.readVarInt();
                }
                return new LivingCrumbleS2C(positions, states);
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
