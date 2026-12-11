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
 * One line of news for the mod's HUD. The vanilla action bar is drawn right where the HUD is, so the
 * server sends its messages here instead.
 */
public record HudMessageS2CPacket(Component message, Tone tone) implements CustomPacketPayload {

    /** How the line is coloured; the client maps these to its HUD tones. */
    public enum Tone { PLAIN, GOOD, BAD, QUIET }

    public static final Type<HudMessageS2CPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "hud_message"));

    public static final StreamCodec<FriendlyByteBuf, HudMessageS2CPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeUtf(Component.Serializer.toJson(p.message, RegistryAccess.EMPTY));
                buf.writeEnum(p.tone);
            },
            buf -> new HudMessageS2CPacket(Component.Serializer.fromJson(buf.readUtf(), RegistryAccess.EMPTY),
                    buf.readEnum(Tone.class))
    );

    public static void send(ServerPlayer player, Component message, Tone tone) {
        Services.NETWORK.sendPayloadToClient(player, new HudMessageS2CPacket(message, tone));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
