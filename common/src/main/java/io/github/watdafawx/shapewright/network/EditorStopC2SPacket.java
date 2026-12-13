package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** C2S: stop the running editor edit and take back what it did. */
public record EditorStopC2SPacket() implements CustomPacketPayload {

    public static final Type<EditorStopC2SPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "editor_stop"));

    public static final StreamCodec<FriendlyByteBuf, EditorStopC2SPacket> STREAM_CODEC =
            StreamCodec.unit(new EditorStopC2SPacket());

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
