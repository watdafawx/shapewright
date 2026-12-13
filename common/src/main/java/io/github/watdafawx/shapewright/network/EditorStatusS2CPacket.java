package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.platform.Services;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/**
 * S2C: a line for the editor's status bar, with how far a running edit is.
 *
 * @param total blocks the running edit has to look at, or 0 when nothing is running any more
 */
public record EditorStatusS2CPacket(Component message, HudMessageS2CPacket.Tone tone, long done, long total)
        implements CustomPacketPayload {

    public static final Type<EditorStatusS2CPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "editor_status"));

    public static final StreamCodec<FriendlyByteBuf, EditorStatusS2CPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeUtf(Component.Serializer.toJson(p.message, RegistryAccess.EMPTY));
                buf.writeEnum(p.tone);
                buf.writeVarLong(p.done);
                buf.writeVarLong(p.total);
            },
            buf -> new EditorStatusS2CPacket(Component.Serializer.fromJson(buf.readUtf(), RegistryAccess.EMPTY),
                    buf.readEnum(HudMessageS2CPacket.Tone.class), buf.readVarLong(), buf.readVarLong())
    );

    public static void send(ServerPlayer player, Component message, HudMessageS2CPacket.Tone tone, long done, long total) {
        Services.NETWORK.sendPayloadToClient(player, new EditorStatusS2CPacket(message, tone, done, total));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
