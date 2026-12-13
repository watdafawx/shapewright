package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.Mix;
import io.github.watdafawx.shapewright.editor.path.PathPlan;
import io.github.watdafawx.shapewright.editor.path.PathSettings;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/** C2S: build along a path. Only its points and settings, never the blocks. */
public record EditorPathC2SPacket(List<BlockPos> points, PathSettings settings, Mix mix, Mask mask)
        implements CustomPacketPayload {

    public static final Type<EditorPathC2SPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "editor_path"));

    public static final StreamCodec<FriendlyByteBuf, EditorPathC2SPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeVarInt(p.points.size());
                p.points.forEach(buf::writeBlockPos);
                p.settings.write(buf);
                p.mix.write(buf);
                p.mask.write(buf);
            },
            buf -> {
                int count = buf.readVarInt();
                if (count < 0 || count > PathPlan.MAX_POINTS) throw new IllegalArgumentException("Path of " + count + " points");
                List<BlockPos> points = new ArrayList<>(count);
                for (int i = 0; i < count; i++) points.add(buf.readBlockPos());
                return new EditorPathC2SPacket(points, PathSettings.read(buf), Mix.read(buf), Mask.read(buf));
            }
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
