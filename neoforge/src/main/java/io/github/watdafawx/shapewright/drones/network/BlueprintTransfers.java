package io.github.watdafawx.shapewright.drones.network;

import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.config.StationConfig;
import io.github.watdafawx.shapewright.drones.security.DroneSecurity;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.ChunkWatchEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Server side of schematic transfers, both directions, in small pieces so big files work on any server:
 * <ul>
 *   <li>Uploads: puts a player's {@link BlueprintUploadPacket} pieces back together (one upload per player, at most
 *       the configured size, dropped if it stalls), then hands the file to the station, which checks and parses it.</li>
 *   <li>Downloads: when a player's client starts seeing a station's chunk, or the schematic changes, the server first
 *       sends only its fingerprint ({@link BlueprintOfferPacket}). A client that already has that file (it saw it
 *       before, or uploaded it) uses its own copy; otherwise it asks ({@link BlueprintRequestPacket}) and the file
 *       follows as {@link BlueprintDataPacket} pieces. Each offer can be asked for once, so clients can't make the
 *       server send files over and over.</li>
 * </ul>
 * Server thread only.
 */
public final class BlueprintTransfers {

    private BlueprintTransfers() {}

    private static final class Upload {
        final ResourceKey<Level> dimension;
        final BlockPos stationPos;
        final int uploadId, chunkCount;
        final String fileName;
        final byte[] buffer;
        int nextIndex = 0, received = 0;
        int lastTick;

        Upload(ResourceKey<Level> dimension, BlockPos stationPos, int uploadId, int chunkCount, int totalBytes, String fileName, int now) {
            this.dimension = dimension;
            this.stationPos = stationPos;
            this.uploadId = uploadId;
            this.chunkCount = chunkCount;
            this.fileName = fileName;
            this.buffer = new byte[totalBytes];
            this.lastTick = now;
        }
    }

    private static final Map<UUID, Upload> UPLOADS = new HashMap<>();
    /** Most memory all unfinished uploads together may hold. */
    private static final long MAX_IN_FLIGHT_BYTES = 256L * 1024 * 1024;

    /** Which schematic revision each player was offered, per station. A request must match an offer. */
    private record OfferKey(ResourceKey<Level> dimension, BlockPos pos) {}
    private static final Map<UUID, Map<OfferKey, Integer>> OFFERS = new HashMap<>();
    /** Safety cap on outstanding offers per player (each loaded station is one). */
    private static final int MAX_OFFERS_PER_PLAYER = 1024;

    // ------------------------------------------------------------------ uploads

    public static void handleUpload(final BlueprintUploadPacket packet, final IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            receiveUploadChunk(player, packet);
        });
    }

    private static void receiveUploadChunk(ServerPlayer player, BlueprintUploadPacket packet) {
        UUID id = player.getUUID();
        int now = player.level().getServer().getTickCount();

        if (packet.chunkIndex() == 0) {
            UPLOADS.remove(id); // a new upload replaces any unfinished one
            int total = packet.totalBytes();
            int expectedChunks = (total + DroneSecurity.UPLOAD_CHUNK_BYTES - 1) / DroneSecurity.UPLOAD_CHUNK_BYTES;
            int max = StationConfig.maxSchematicBytes();
            if (total <= 0 || total > max || packet.chunkCount() != expectedChunks) {
                player.sendSystemMessage(Component.literal("Schematic file is too large (max "
                    + DroneSecurity.formatSize(max) + ").").withStyle(ChatFormatting.RED));
                return;
            }
            // Check permission before accepting a single byte.
            DroneStationBlockEntity station = DroneSecurity.authorize(player, packet.stationPos());
            if (station == null) return;
            // Each upload reserves its whole size up front: cap what all players together may have in flight.
            long inFlight = 0;
            for (Upload other : UPLOADS.values()) inFlight += other.buffer.length;
            if (inFlight + total > MAX_IN_FLIGHT_BYTES) {
                player.sendSystemMessage(Component.literal("The server is busy receiving other schematics - try again in a moment.")
                    .withStyle(ChatFormatting.RED));
                return;
            }
            UPLOADS.put(id, new Upload(player.level().dimension(), packet.stationPos(), packet.uploadId(), packet.chunkCount(),
                total, packet.fileName(), now));
        }

        Upload upload = UPLOADS.get(id);
        if (upload == null) return; // pieces of an upload we never accepted
        boolean consistent = upload.uploadId == packet.uploadId() && upload.stationPos.equals(packet.stationPos())
            && upload.dimension == player.level().dimension() && upload.nextIndex == packet.chunkIndex()
            && upload.received + packet.data().length <= upload.buffer.length
            && (packet.chunkIndex() == upload.chunkCount - 1 || packet.data().length == DroneSecurity.UPLOAD_CHUNK_BYTES);
        if (!consistent) {
            UPLOADS.remove(id);
            return;
        }
        System.arraycopy(packet.data(), 0, upload.buffer, upload.received, packet.data().length);
        upload.received += packet.data().length;
        upload.nextIndex++;
        upload.lastTick = now;
        if (upload.nextIndex < upload.chunkCount) return;

        UPLOADS.remove(id);
        if (upload.received != upload.buffer.length) return;
        DroneStationBlockEntity station = DroneSecurity.authorize(player, upload.stationPos); // still allowed?
        if (station == null) return;
        String error = station.setBlueprintData(player, upload.fileName, upload.buffer);
        if (error != null) {
            player.sendSystemMessage(Component.literal(error).withStyle(ChatFormatting.RED));
            sendTo(player, station); // undo the uploader's optimistic local copy (only to them; their cache has the old file)
        }
    }

    // ------------------------------------------------------------------ downloads

    /** Tells one player which schematic the station has (or "none"); they ask for the file if they don't have it. */
    public static void sendTo(ServerPlayer player, DroneStationBlockEntity station) {
        int size = station.getBlueprintSize();
        BlockPos pos = station.getBlockPos();
        int revision = station.getBlueprintRevision();
        if (size > 0) {
            Map<OfferKey, Integer> offers = OFFERS.computeIfAbsent(player.getUUID(), id -> new HashMap<>());
            if (offers.size() >= MAX_OFFERS_PER_PLAYER) offers.clear();
            offers.put(new OfferKey(player.level().dimension(), pos), revision);
        }
        PacketDistributor.sendToPlayer(player, new BlueprintOfferPacket(pos, revision, size, station.getBlueprintHash()));
    }

    /** Tells everyone whose client has the station's chunk about its (new) schematic. */
    public static void sendToTracking(DroneStationBlockEntity station) {
        if (!(station.getLevel() instanceof ServerLevel level)) return;
        BlockPos pos = station.getBlockPos();
        ChunkPos chunk = new ChunkPos(pos.getX() >> 4, pos.getZ() >> 4);
        for (ServerPlayer player : level.getChunkSource().chunkMap.getPlayers(chunk, false)) sendTo(player, station);
    }

    /** A client asked for a schematic it was offered: send it, in pieces. */
    static void handleRequest(IPayloadContext context, BlueprintRequestPacket packet) {
        if (!(context.player() instanceof ServerPlayer player)) return;
        Map<OfferKey, Integer> offers = OFFERS.get(player.getUUID());
        // Only a request for the current offer uses it up. A late request for an older one must not remove a newer
        // offer, or the client's request for that newer one would be dropped and it would never get the file.
        if (offers == null || !offers.remove(new OfferKey(player.level().dimension(), packet.stationPos()), packet.revision())) {
            return; // never offered, already sent, or out of date
        }
        if (!player.level().isLoaded(packet.stationPos())) return;
        if (!(player.level().getBlockEntity(packet.stationPos()) instanceof DroneStationBlockEntity station)) return;
        if (station.getBlueprintRevision() != packet.revision()) return; // changed since: a new offer is on its way
        // The file may only be in the world's schematic store right now: read it in the background, send on the server thread.
        int revision = packet.revision();
        var server = player.getServer();
        station.rawDataAsync().thenAcceptAsync(data -> {
            if (player.hasDisconnected() || station.isRemoved() || station.getBlueprintRevision() != revision) return;
            for (BlueprintDataPacket piece : packetsFor(station, data)) PacketDistributor.sendToPlayer(player, piece);
        }, server).exceptionally(error -> null);
    }

    private static BlueprintDataPacket[] packetsFor(DroneStationBlockEntity station, byte[] data) {
        BlockPos pos = station.getBlockPos();
        int transferId = station.getBlueprintRevision();
        if (data.length == 0) return new BlueprintDataPacket[]{ new BlueprintDataPacket(pos, transferId, 0, 1, 0, new byte[0]) };
        int size = DroneSecurity.DOWNLOAD_CHUNK_BYTES;
        int count = (data.length + size - 1) / size;
        BlueprintDataPacket[] packets = new BlueprintDataPacket[count];
        for (int i = 0; i < count; i++) {
            packets[i] = new BlueprintDataPacket(pos, transferId, i, count, data.length,
                Arrays.copyOfRange(data, i * size, Math.min(data.length, (i + 1) * size)));
        }
        return packets;
    }

    /** A player's client just received a chunk: send it the schematics of any stations in it. */
    @SubscribeEvent
    public static void onChunkSent(ChunkWatchEvent.Sent event) {
        for (BlockEntity blockEntity : event.getChunk().getBlockEntities().values()) {
            if (blockEntity instanceof DroneStationBlockEntity station && station.getBlueprintSize() > 0) {
                sendTo(event.getPlayer(), station);
            }
        }
    }

    // ------------------------------------------------------------------ housekeeping

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        int now = event.getServer().getTickCount();
        if (now % 100 != 0 || UPLOADS.isEmpty()) return;
        UPLOADS.values().removeIf(upload -> now - upload.lastTick > DroneSecurity.UPLOAD_TIMEOUT_TICKS);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UPLOADS.remove(event.getEntity().getUUID());
        OFFERS.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        UPLOADS.clear();
        OFFERS.clear();
    }
}
