package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.editor.BiomeBrush;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.brush.BrushSettings;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * C2S: more of a stroke of the biome brush. The first packet with a new id starts it, {@code end} finishes it.
 *
 * @param height blocks up and down from a dab, or 0 for the whole height
 * @param within only cubes touching this box's sides, or null
 * @param dabs   {@code BlockPos.asLong} of each block the brush was on
 */
public record EditorBiomeStrokeC2SPacket(int id, ResourceLocation biome, int radius, int height,
                                         @Nullable BlockBox within, long[] dabs, boolean end) implements CustomPacketPayload {

    public EditorBiomeStrokeC2SPacket {
        radius = Math.clamp(radius, 1, BrushSettings.MAX_RADIUS);
        height = height == 0 ? 0 : Math.clamp(height, BiomeBrush.MIN_HEIGHT, BiomeBrush.MAX_HEIGHT);
    }

    public static final Type<EditorBiomeStrokeC2SPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "editor_biome_stroke"));

    public static final StreamCodec<FriendlyByteBuf, EditorBiomeStrokeC2SPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeVarInt(p.id);
                buf.writeResourceLocation(p.biome);
                buf.writeVarInt(p.radius);
                buf.writeVarInt(p.height);
                writeBox(buf, p.within);
                writeDabs(buf, p.dabs);
                buf.writeBoolean(p.end);
            },
            buf -> new EditorBiomeStrokeC2SPacket(buf.readVarInt(), buf.readResourceLocation(), buf.readVarInt(),
                    buf.readVarInt(), readBox(buf), readDabs(buf), buf.readBoolean())
    );

    static void writeBox(FriendlyByteBuf buf, @Nullable BlockBox box) {
        buf.writeBoolean(box != null);
        if (box == null) return;
        buf.writeBlockPos(box.min());
        buf.writeBlockPos(box.max());
    }

    static @Nullable BlockBox readBox(FriendlyByteBuf buf) {
        return buf.readBoolean() ? new BlockBox(buf.readBlockPos(), buf.readBlockPos()) : null;
    }

    static void writeDabs(FriendlyByteBuf buf, long[] dabs) {
        buf.writeVarInt(dabs.length);
        for (long dab : dabs) buf.writeLong(dab);
    }

    static long[] readDabs(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > EditorStrokeC2SPacket.MAX_DABS) throw new IllegalArgumentException("Too many dabs: " + count);
        long[] dabs = new long[count];
        for (int i = 0; i < count; i++) dabs[i] = buf.readLong();
        return dabs;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
