package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.editor.brush.BrushSettings;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * C2S: more of a brush stroke. The first packet with a new id starts it, {@code end} finishes it.
 *
 * @param dabs where the brush has been since the last packet: {@code Stroke.column(x, z)} for ground
 *             brushes, or {@code BlockPos.asLong(x, y, z)} for 3D brushes
 */
public record EditorStrokeC2SPacket(int id, BrushSettings settings, long[] dabs, boolean end) implements CustomPacketPayload {

    public static final int MAX_DABS = 64;

    public static final Type<EditorStrokeC2SPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "editor_stroke"));

    public static final StreamCodec<FriendlyByteBuf, EditorStrokeC2SPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeVarInt(p.id);
                p.settings.write(buf);
                buf.writeVarInt(p.dabs.length);
                for (long dab : p.dabs) buf.writeLong(dab);
                buf.writeBoolean(p.end);
            },
            buf -> {
                int id = buf.readVarInt();
                BrushSettings settings = BrushSettings.read(buf);
                int count = buf.readVarInt();
                if (count < 0 || count > MAX_DABS) throw new IllegalArgumentException("Too many dabs: " + count);
                long[] dabs = new long[count];
                for (int i = 0; i < count; i++) dabs[i] = buf.readLong();
                return new EditorStrokeC2SPacket(id, settings, dabs, buf.readBoolean());
            }
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
