package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.clipboard.Clip;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.MoveRequest;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** C2S: move, turn or copy the editor's selection. */
public record EditorMoveC2SPacket(MoveRequest request) implements CustomPacketPayload {

    public static final Type<EditorMoveC2SPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "editor_move"));

    public static final StreamCodec<FriendlyByteBuf, EditorMoveC2SPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                MoveRequest r = p.request;
                buf.writeBlockPos(r.box().min());
                buf.writeBlockPos(r.box().max());
                buf.writeVarInt(r.selection());
                buf.writeVarInt(r.transform().turns());
                buf.writeBoolean(r.transform().mirrored());
                buf.writeBoolean(r.transform().upsideDown());
                buf.writeBlockPos(r.to());
                buf.writeBoolean(r.copy());
                buf.writeBoolean(r.air());
                buf.writeVarInt(r.copies());
                buf.writeBoolean(r.entities());
            },
            buf -> {
                BlockBox box = new BlockBox(buf.readBlockPos(), buf.readBlockPos());
                int selection = buf.readVarInt();
                Clip.Transform transform = new Clip.Transform(Math.floorMod(buf.readVarInt(), 4), buf.readBoolean(),
                        buf.readBoolean());
                return new EditorMoveC2SPacket(new MoveRequest(box, selection, transform, buf.readBlockPos(),
                        buf.readBoolean(), buf.readBoolean(), buf.readVarInt(), buf.readBoolean()));
            }
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
