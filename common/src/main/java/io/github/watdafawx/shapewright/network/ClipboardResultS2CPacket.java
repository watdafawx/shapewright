package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * S2C answer to {@link ClipboardC2SPacket}: whether the copy or paste happened. A packet with a message and
 * nothing else is just a line for the HUD (the vanilla action bar sits right where the HUD is).
 */
public record ClipboardResultS2CPacket(boolean paste, boolean cut, boolean ok, @Nullable Component message, boolean good)
        implements CustomPacketPayload {

    public static final Type<ClipboardResultS2CPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "clipboard_result"));

    public static final StreamCodec<FriendlyByteBuf, ClipboardResultS2CPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeBoolean(p.paste);
                buf.writeBoolean(p.cut);
                buf.writeBoolean(p.ok);
                buf.writeBoolean(p.good);
                buf.writeBoolean(p.message != null);
                if (p.message != null) buf.writeUtf(Component.Serializer.toJson(p.message, RegistryAccess.EMPTY));
            },
            buf -> {
                boolean paste = buf.readBoolean(), cut = buf.readBoolean(), ok = buf.readBoolean(), good = buf.readBoolean();
                Component message = buf.readBoolean() ? Component.Serializer.fromJson(buf.readUtf(), RegistryAccess.EMPTY) : null;
                return new ClipboardResultS2CPacket(paste, cut, ok, message, good);
            }
    );

    /** The answer to a copy or paste request. */
    public static ClipboardResultS2CPacket answer(boolean paste, boolean cut, boolean ok) {
        return new ClipboardResultS2CPacket(paste, cut, ok, null, false);
    }

    /** A line for the HUD and nothing else. */
    public static ClipboardResultS2CPacket say(Component message, boolean good) {
        return new ClipboardResultS2CPacket(false, false, true, message, good);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
