package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.EditOp;
import io.github.watdafawx.shapewright.editor.EditRequest;
import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.Mix;
import io.github.watdafawx.shapewright.editor.Palette;
import io.github.watdafawx.shapewright.palette.BlockPalette;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** C2S: an edit of the editor's selection. Only the region and the blocks, never the positions. */
public record EditorEditC2SPacket(EditRequest request) implements CustomPacketPayload {

    /** What kind of region follows; only boxes so far. */
    private static final int BOX = 0;

    public static final Type<EditorEditC2SPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "editor_edit"));

    public static final StreamCodec<FriendlyByteBuf, EditorEditC2SPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                EditRequest r = p.request;
                buf.writeByte(BOX);
                buf.writeBlockPos(r.box().min());
                buf.writeBlockPos(r.box().max());
                buf.writeEnum(r.op());
                buf.writeVarInt(r.state());
                buf.writeNullable(r.from(), (b, id) -> b.writeResourceLocation(id));
                buf.writeBoolean(r.airOnly());
                buf.writeBoolean(r.keepShape());
                buf.writeVarInt(r.selection());
                r.mix().write(buf);
                r.mask().write(buf);
                r.palette().write(buf);
                BlockPalette.write(buf, r.pattern());
            },
            buf -> {
                int region = buf.readByte();
                if (region != BOX) throw new IllegalArgumentException("Unknown editor region " + region);
                BlockBox box = new BlockBox(buf.readBlockPos(), buf.readBlockPos());
                return new EditorEditC2SPacket(new EditRequest(box, buf.readEnum(EditOp.class), buf.readVarInt(),
                        buf.readNullable(b -> b.readResourceLocation()), buf.readBoolean(), buf.readBoolean(), buf.readVarInt(),
                        Mix.read(buf), Mask.read(buf), Palette.read(buf),
                        BlockPalette.read(buf)));
            }
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
