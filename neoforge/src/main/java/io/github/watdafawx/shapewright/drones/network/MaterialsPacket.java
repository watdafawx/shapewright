package io.github.watdafawx.shapewright.drones.network;

import appeng.api.stacks.AEKey;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Server -> Client: the materials list for a station's GUI (sent in reply to a
 * {@link StationActionPacket.Action#REQUEST_MATERIALS} request).
 */
public record MaterialsPacket(BlockPos stationPos, List<Entry> entries) implements CustomPacketPayload {

    public static final int MAX_ENTRIES = 512;

    /**
     * @param total     how many the whole build needs
     * @param remaining how many are still to be placed
     * @param stored    how many the ME network holds right now
     * @param craftable the network has a pattern for it
     * @param crafting  this station has a crafting job for it running or being planned
     * @param skipped   how many were left out of the build because the player skipped this material
     * @param skipping  the player skipped this material for the current build
     */
    public record Entry(AEKey key, long total, long remaining, long stored, boolean craftable, boolean crafting,
                        long skipped, boolean skipping) {
        /** How many have been sent out to be placed. */
        public long placed() { return Math.max(0, this.total - this.remaining - this.skipped); }
    }

    public static final CustomPacketPayload.Type<MaterialsPacket> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("shapewright", "materials"));

    public static final StreamCodec<RegistryFriendlyByteBuf, MaterialsPacket> CODEC = StreamCodec.of(
        (buf, packet) -> {
            buf.writeBlockPos(packet.stationPos());
            int count = Math.min(packet.entries().size(), MAX_ENTRIES);
            buf.writeVarInt(count);
            for (int i = 0; i < count; i++) {
                Entry e = packet.entries().get(i);
                AEKey.writeKey(buf, e.key());
                buf.writeVarLong(e.total());
                buf.writeVarLong(e.remaining());
                buf.writeVarLong(e.stored());
                buf.writeVarLong(e.skipped());
                buf.writeByte((e.craftable() ? 1 : 0) | (e.crafting() ? 2 : 0) | (e.skipping() ? 4 : 0));
            }
        },
        buf -> {
            BlockPos pos = buf.readBlockPos();
            int count = Math.min(buf.readVarInt(), MAX_ENTRIES);
            List<Entry> entries = new ArrayList<>(Math.max(0, count));
            for (int i = 0; i < count; i++) {
                AEKey key = AEKey.readKey(buf);
                long total = buf.readVarLong();
                long remaining = buf.readVarLong();
                long stored = buf.readVarLong();
                long skipped = buf.readVarLong();
                byte flags = buf.readByte();
                if (key != null) entries.add(new Entry(key, total, remaining, stored, (flags & 1) != 0, (flags & 2) != 0,
                    skipped, (flags & 4) != 0));
            }
            return new MaterialsPacket(pos, entries);
        }
    );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** Latest list per station, read by the open GUI. Client thread only. */
    public static final Map<BlockPos, List<Entry>> CLIENT_CACHE = new HashMap<>();

    public static void handle(final MaterialsPacket packet, final IPayloadContext context) {
        context.enqueueWork(() -> {
            CLIENT_CACHE.clear(); // only the station whose GUI is open matters
            CLIENT_CACHE.put(packet.stationPos(), packet.entries());
        });
    }
}
