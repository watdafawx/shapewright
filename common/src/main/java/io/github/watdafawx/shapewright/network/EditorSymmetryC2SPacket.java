package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.editor.Symmetry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** C2S: where else this player's editor edits are to be made from now on. */
public record EditorSymmetryC2SPacket(Symmetry symmetry) implements CustomPacketPayload {

    public static final Type<EditorSymmetryC2SPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "editor_symmetry"));

    public static final StreamCodec<FriendlyByteBuf, EditorSymmetryC2SPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeEnum(p.symmetry.mode());
                buf.writeInt(p.symmetry.x2());
                buf.writeInt(p.symmetry.z2());
            },
            buf -> new EditorSymmetryC2SPacket(new Symmetry(buf.readEnum(Symmetry.Mode.class), buf.readInt(), buf.readInt()))
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
