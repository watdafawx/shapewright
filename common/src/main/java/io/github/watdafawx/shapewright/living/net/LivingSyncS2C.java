package io.github.watdafawx.shapewright.living.net;

import io.github.watdafawx.shapewright.Constants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Every living build near the player in their dimension. Replaces what the client knew. */
public record LivingSyncS2C(List<Entry> builds) implements CustomPacketPayload {

    /** @param editable whether this player may change it (their own, or they are an operator) */
    public record Entry(UUID id, CompoundTag spec, boolean editable) {}

    public static final int MAX_BUILDS = 256;

    public static final Type<LivingSyncS2C> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "living_sync"));

    public static final StreamCodec<FriendlyByteBuf, LivingSyncS2C> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeVarInt(p.builds.size());
                for (Entry e : p.builds) {
                    buf.writeUUID(e.id);
                    buf.writeNbt(e.spec);
                    buf.writeBoolean(e.editable);
                }
            },
            buf -> {
                int n = Math.min(buf.readVarInt(), MAX_BUILDS);
                List<Entry> out = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    UUID id = buf.readUUID();
                    CompoundTag spec = buf.readNbt();
                    out.add(new Entry(id, spec == null ? new CompoundTag() : spec, buf.readBoolean()));
                }
                return new LivingSyncS2C(out);
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
