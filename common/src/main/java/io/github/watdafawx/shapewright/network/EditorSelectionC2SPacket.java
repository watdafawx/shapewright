package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.editor.Voxels;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * C2S: a selection that is not a plain box, ahead of the edit that uses it. It can be too big for one packet,
 * so it comes in parts.
 */
public record EditorSelectionC2SPacket(int id, int part, int parts, long[] cubes, long[][] words) implements CustomPacketPayload {

    /** Cubes of 16 a packet holds: a client payload may be 32k. */
    public static final int CUBES = 48;
    /** Parts of one selection; enough for any a server's block limit lets through. */
    public static final int MAX_PARTS = 512;

    public static final Type<EditorSelectionC2SPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "editor_selection"));

    public static final StreamCodec<FriendlyByteBuf, EditorSelectionC2SPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeVarInt(p.id);
                buf.writeVarInt(p.part);
                buf.writeVarInt(p.parts);
                buf.writeVarInt(p.cubes.length);
                for (int i = 0; i < p.cubes.length; i++) {
                    buf.writeLong(p.cubes[i]);
                    for (long word : p.words[i]) buf.writeLong(word);
                }
            },
            buf -> {
                int id = buf.readVarInt(), part = buf.readVarInt(), parts = buf.readVarInt(), count = buf.readVarInt();
                if (parts < 1 || parts > MAX_PARTS || part < 0 || part >= parts || count < 0 || count > CUBES) {
                    throw new IllegalArgumentException("Bad editor selection part " + part + "/" + parts + " of " + count);
                }
                long[] cubes = new long[count];
                long[][] words = new long[count][Voxels.WORDS];
                for (int i = 0; i < count; i++) {
                    cubes[i] = buf.readLong();
                    for (int w = 0; w < Voxels.WORDS; w++) words[i][w] = buf.readLong();
                }
                return new EditorSelectionC2SPacket(id, part, parts, cubes, words);
            }
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
