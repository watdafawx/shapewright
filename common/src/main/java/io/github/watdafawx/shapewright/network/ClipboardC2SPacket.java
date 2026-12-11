package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.buildmode.BuildSettings;
import io.github.watdafawx.shapewright.clipboard.Clip;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * C2S packet of the Copy mode: either copy the box between {@code a} and {@code b}, or paste (or, with
 * {@code cut}, move) the copy with its low corner at {@code a}.
 */
public record ClipboardC2SPacket(boolean paste, BlockPos a, BlockPos b, Clip.Transform transform, boolean cut,
                                 BuildSettings.ReplaceMode replaceMode) implements CustomPacketPayload {

    public static final Type<ClipboardC2SPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "clipboard"));

    public static final StreamCodec<FriendlyByteBuf, ClipboardC2SPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeBoolean(p.paste);
                buf.writeBlockPos(p.a);
                buf.writeBlockPos(p.b);
                buf.writeByte(p.transform.turns());
                buf.writeBoolean(p.transform.mirrored());
                buf.writeBoolean(p.transform.upsideDown());
                buf.writeBoolean(p.cut);
                buf.writeEnum(p.replaceMode);
            },
            buf -> new ClipboardC2SPacket(buf.readBoolean(), buf.readBlockPos(), buf.readBlockPos(),
                    new Clip.Transform(Math.floorMod(buf.readByte(), 4), buf.readBoolean(), buf.readBoolean()),
                    buf.readBoolean(), buf.readEnum(BuildSettings.ReplaceMode.class))
    );

    public static ClipboardC2SPacket copy(BlockPos a, BlockPos b) {
        return new ClipboardC2SPacket(false, a, b, Clip.Transform.NONE, false, BuildSettings.ReplaceMode.ONLY_AIR);
    }

    public static ClipboardC2SPacket paste(BlockPos origin, Clip.Transform transform, boolean cut,
                                           BuildSettings.ReplaceMode replaceMode) {
        return new ClipboardC2SPacket(true, origin, origin, transform, cut, replaceMode);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
