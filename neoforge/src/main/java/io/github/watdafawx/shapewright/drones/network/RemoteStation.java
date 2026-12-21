package io.github.watdafawx.shapewright.drones.network;

import io.github.watdafawx.shapewright.drones.config.StationConfig;
import io.github.watdafawx.shapewright.drones.security.DroneSecurity;
import io.github.watdafawx.shapewright.drones.security.StationSessions;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record RemoteStation(BlockPos pos, int revision) implements CustomPacketPayload {
    static final Type<RemoteStation> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("shapewright", "remote_station"));
    static final StreamCodec<FriendlyByteBuf, RemoteStation> CODEC = StreamCodec.of(
        (b,p) -> { b.writeBlockPos(p.pos); b.writeInt(p.revision); },
        b -> new RemoteStation(b.readBlockPos(), b.readInt()));
    public Type<RemoteStation> type() { return TYPE; }

    // Block ticking lets the station initialise its AE node. Expiry covers disconnects and lost close packets.
    private static final TicketType<BlockPos> VIEW = TicketType.create("shapewright_view", BlockPos::compareTo, 60);
    private static final java.util.Map<ServerPlayer, Integer> LAST = new java.util.WeakHashMap<>();

    static void handle(RemoteStation request, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player)) return;
            if (player.tickCount - LAST.getOrDefault(player, -10) < 8) return;
            LAST.put(player, player.tickCount);
            var level = player.serverLevel();
            BlockPos pos = request.pos;
            double range = StationConfig.maxWandDistance();
            if (player.isSpectator() || !player.getAbilities().mayBuild || DroneSecurity.wandHand(player, pos) == null
                    || player.distanceToSqr(Vec3.atCenterOf(pos)) > range * range || !level.mayInteract(player, pos)) return;
            if (!level.isLoaded(pos) && !StationSessions.has(player, pos)) {
                player.displayClientMessage(Component.literal("Visit the station and link your wand again to restore remote access."), true);
                return;
            }
            if (!level.isLoaded(pos)) {
                level.getChunkSource().addRegionTicket(VIEW, new ChunkPos(pos), 1, pos);
                return;
            }
            var station = DroneSecurity.authorize(player, pos, false);
            if (station == null) return;
            level.getChunkSource().addRegionTicket(VIEW, new ChunkPos(pos), 1, pos);
            int revision = station.getBlueprintRevision();
            PacketDistributor.sendToPlayer(player, new View(pos, revision, station.getUpdateTag(level.registryAccess())));
            if (revision != request.revision) BlueprintTransfers.sendTo(player, station);
        });
    }

    public record View(BlockPos pos, int revision, CompoundTag tag) implements CustomPacketPayload {
        static final Type<View> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("shapewright", "remote_view"));
        static final StreamCodec<FriendlyByteBuf, View> CODEC = StreamCodec.of(
            (b,p) -> { b.writeBlockPos(p.pos); b.writeInt(p.revision); b.writeNbt(p.tag); },
            b -> new View(b.readBlockPos(), b.readInt(), b.readNbt()));
        public Type<View> type() { return TYPE; }
        static void handle(View view, IPayloadContext ctx) {
            ctx.enqueueWork(() -> io.github.watdafawx.shapewright.drones.client.gui.DroneStationScreen.receive(view));
        }
    }
}
