package io.github.watdafawx.shapewright.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import io.github.watdafawx.shapewright.Constants;

/**
 * C2S packet requesting the server to undo the player's last operations.
 *
 * @param steps  how many operations at once (the history screen can go back several)
 * @param editor whether the world editor's history is meant, rather than the building one
 */
public record UndoPacket(int steps, boolean editor) implements CustomPacketPayload {

    public UndoPacket() {
        this(1, false);
    }

    public UndoPacket(int steps) {
        this(steps, false);
    }

    public static final Type<UndoPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "undo"));

    public static final StreamCodec<FriendlyByteBuf, UndoPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> buf.writeVarInt(p.steps).writeBoolean(p.editor),
            buf -> new UndoPacket(buf.readVarInt(), buf.readBoolean())
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
