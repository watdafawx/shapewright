package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** C2S: move me to where the editor's camera is. */
public record EditorGotoC2SPacket(double x, double y, double z, float yaw, float pitch) implements CustomPacketPayload {

    public static final Type<EditorGotoC2SPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "editor_goto"));

    public static final StreamCodec<FriendlyByteBuf, EditorGotoC2SPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeDouble(p.x);
                buf.writeDouble(p.y);
                buf.writeDouble(p.z);
                buf.writeFloat(p.yaw);
                buf.writeFloat(p.pitch);
            },
            buf -> new EditorGotoC2SPacket(buf.readDouble(), buf.readDouble(), buf.readDouble(),
                    buf.readFloat(), buf.readFloat())
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
