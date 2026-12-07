package io.github.watdafawx.shapewright.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import io.github.watdafawx.shapewright.Constants;

/**
 * S2C packet: these blocks will be placed in {@code ticks} ticks; draw them growing until then.
 *
 * @param positions {@code BlockPos.asLong()} values
 * @param states    {@code Block.getId(state)} values, matching {@code positions}
 */
public record BuildAnimationS2CPacket(long[] positions, int[] states, int ticks) implements CustomPacketPayload {

    private static final int MAX_BLOCKS = 4096;

    public static final Type<BuildAnimationS2CPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "build_animation"));

    public static final StreamCodec<FriendlyByteBuf, BuildAnimationS2CPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeVarInt(p.positions.length);
                for (int i = 0; i < p.positions.length; i++) {
                    buf.writeLong(p.positions[i]);
                    buf.writeVarInt(p.states[i]);
                }
                buf.writeVarInt(p.ticks);
            },
            buf -> {
                int n = Math.min(buf.readVarInt(), MAX_BLOCKS);
                long[] positions = new long[n];
                int[] states = new int[n];
                for (int i = 0; i < n; i++) {
                    positions[i] = buf.readLong();
                    states[i] = buf.readVarInt();
                }
                return new BuildAnimationS2CPacket(positions, states, buf.readVarInt());
            }
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
