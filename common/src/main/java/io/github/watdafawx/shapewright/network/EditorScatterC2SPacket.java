package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.Scatter;
import io.github.watdafawx.shapewright.editor.brush.BrushSettings;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * C2S: more of a stroke of the scatter brush, which sprinkles what the server holds as the player's copy. The
 * first packet with a new id starts it, {@code end} finishes it.
 *
 * @param spacing     empty blocks kept between copies
 * @param turn        give each copy a random quarter turn
 * @param mirror      mirror about half of them
 * @param naturalOnly only stand on ground with nothing built on it
 * @param within      only copies wholly inside this box's sides, or null
 * @param mask        which ground a copy may stand on
 * @param dabs        {@code BlockPos.asLong} of each block the brush was on
 */
public record EditorScatterC2SPacket(int id, int radius, int spacing, boolean turn, boolean mirror, boolean naturalOnly,
                                     @Nullable BlockBox within, Mask mask, long[] dabs, boolean end)
        implements CustomPacketPayload {

    public EditorScatterC2SPacket {
        radius = Math.clamp(radius, 1, BrushSettings.MAX_RADIUS);
        spacing = Math.clamp(spacing, 0, Scatter.MAX_SPACING);
    }

    public static final Type<EditorScatterC2SPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "editor_scatter"));

    public static final StreamCodec<FriendlyByteBuf, EditorScatterC2SPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeVarInt(p.id);
                buf.writeVarInt(p.radius);
                buf.writeVarInt(p.spacing);
                buf.writeBoolean(p.turn);
                buf.writeBoolean(p.mirror);
                buf.writeBoolean(p.naturalOnly);
                EditorBiomeStrokeC2SPacket.writeBox(buf, p.within);
                p.mask.write(buf);
                EditorBiomeStrokeC2SPacket.writeDabs(buf, p.dabs);
                buf.writeBoolean(p.end);
            },
            buf -> new EditorScatterC2SPacket(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readBoolean(),
                    buf.readBoolean(), buf.readBoolean(), EditorBiomeStrokeC2SPacket.readBox(buf), Mask.read(buf),
                    EditorBiomeStrokeC2SPacket.readDabs(buf), buf.readBoolean())
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
