package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.editor.BlockBox;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** C2S: give the editor's selection a biome. {@code selection} names an uploaded shape, 0 for the box. */
public record EditorBiomeC2SPacket(BlockBox box, int selection, ResourceLocation biome) implements CustomPacketPayload {

    public static final Type<EditorBiomeC2SPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "editor_biome"));

    public static final StreamCodec<FriendlyByteBuf, EditorBiomeC2SPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeBlockPos(p.box.min());
                buf.writeBlockPos(p.box.max());
                buf.writeVarInt(p.selection);
                buf.writeResourceLocation(p.biome);
            },
            buf -> new EditorBiomeC2SPacket(new BlockBox(buf.readBlockPos(), buf.readBlockPos()), buf.readVarInt(),
                    buf.readResourceLocation())
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
