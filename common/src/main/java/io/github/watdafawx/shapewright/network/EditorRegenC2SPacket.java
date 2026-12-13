package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.Mask;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * C2S: have world gen make the selection again.
 *
 * @param wholeChunks the chunks the box touches, bottom to top, instead of the selection
 * @param newSeed     roll something else instead of what was there to begin with
 * @param gapsOnly    only where there is air now
 */
public record EditorRegenC2SPacket(BlockBox box, int selection, boolean wholeChunks, boolean newSeed, boolean gapsOnly,
                                   Mask mask) implements CustomPacketPayload {

    public static final Type<EditorRegenC2SPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "editor_regen"));

    public static final StreamCodec<FriendlyByteBuf, EditorRegenC2SPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeBlockPos(p.box.min());
                buf.writeBlockPos(p.box.max());
                buf.writeVarInt(p.selection);
                buf.writeBoolean(p.wholeChunks);
                buf.writeBoolean(p.newSeed);
                buf.writeBoolean(p.gapsOnly);
                p.mask.write(buf);
            },
            buf -> new EditorRegenC2SPacket(new BlockBox(buf.readBlockPos(), buf.readBlockPos()), buf.readVarInt(),
                    buf.readBoolean(), buf.readBoolean(), buf.readBoolean(), Mask.read(buf))
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
