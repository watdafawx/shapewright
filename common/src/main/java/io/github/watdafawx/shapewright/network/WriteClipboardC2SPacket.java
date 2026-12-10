package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.compat.create.CreateClipboard;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;

/** C2S packet: write the missing materials of the Materials screen onto a Create clipboard. */
public record WriteClipboardC2SPacket(List<CreateClipboard.Line> lines) implements CustomPacketPayload {

    public static final int MAX_LINES = 512;

    public static final Type<WriteClipboardC2SPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "write_clipboard"));

    public static final StreamCodec<FriendlyByteBuf, WriteClipboardC2SPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                int n = Math.min(p.lines.size(), MAX_LINES);
                buf.writeVarInt(n);
                for (int i = 0; i < n; i++) {
                    buf.writeResourceLocation(BuiltInRegistries.ITEM.getKey(p.lines.get(i).item()));
                    buf.writeVarInt(p.lines.get(i).count());
                }
            },
            buf -> {
                int n = Math.min(Math.max(0, buf.readVarInt()), MAX_LINES);
                List<CreateClipboard.Line> lines = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    Item item = BuiltInRegistries.ITEM.get(buf.readResourceLocation());
                    int count = Math.max(1, buf.readVarInt());
                    if (item != Items.AIR) lines.add(new CreateClipboard.Line(item, count));
                }
                return new WriteClipboardC2SPacket(List.copyOf(lines));
            }
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
