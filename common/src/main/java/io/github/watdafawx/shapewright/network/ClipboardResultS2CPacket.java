package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** S2C answer to {@link ClipboardC2SPacket}: whether the copy or paste happened. */
public record ClipboardResultS2CPacket(boolean paste, boolean cut, boolean ok) implements CustomPacketPayload {

    public static final Type<ClipboardResultS2CPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "clipboard_result"));

    public static final StreamCodec<FriendlyByteBuf, ClipboardResultS2CPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeBoolean(p.paste);
                buf.writeBoolean(p.cut);
                buf.writeBoolean(p.ok);
            },
            buf -> new ClipboardResultS2CPacket(buf.readBoolean(), buf.readBoolean(), buf.readBoolean())
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
