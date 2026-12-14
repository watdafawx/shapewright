package io.github.watdafawx.shapewright.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import io.github.watdafawx.shapewright.Constants;

/** C2S packet asking for the player's undo/redo history; answered with {@link UndoHistoryS2CPacket}. */
public record UndoHistoryC2SPacket(boolean editor) implements CustomPacketPayload {

    public static final Type<UndoHistoryC2SPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "undo_history_request"));

    public static final StreamCodec<FriendlyByteBuf, UndoHistoryC2SPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> buf.writeBoolean(p.editor),
            buf -> new UndoHistoryC2SPacket(buf.readBoolean())
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
