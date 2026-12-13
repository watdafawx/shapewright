package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.editor.BlockBox;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** C2S: keep a copy of the editor's selection to paste. */
public record EditorCopyC2SPacket(BlockBox box, int selection) implements CustomPacketPayload {

    public static final Type<EditorCopyC2SPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "editor_copy"));

    public static final StreamCodec<FriendlyByteBuf, EditorCopyC2SPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeBlockPos(p.box.min());
                buf.writeBlockPos(p.box.max());
                buf.writeVarInt(p.selection);
            },
            buf -> new EditorCopyC2SPacket(new BlockBox(buf.readBlockPos(), buf.readBlockPos()), buf.readVarInt())
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
