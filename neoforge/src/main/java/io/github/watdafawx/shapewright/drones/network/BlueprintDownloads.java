package io.github.watdafawx.shapewright.drones.network;

import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.security.DroneSecurity;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Client side of schematic downloads. Client thread only. Uses only common classes (it's reached from packet handlers).
 * <ul>
 *   <li>Keeps recently seen schematics in memory by fingerprint (up to {@link #CACHE_MAX_BYTES}), so walking back to a
 *       station, a station re-sending after a chunk reload, or several stations with the same file cost no download.</li>
 *   <li>Puts {@link BlueprintDataPacket} pieces back together when a file does have to be downloaded.</li>
 * </ul>
 */
public final class BlueprintDownloads {

    private BlueprintDownloads() {}

    private record Key(ResourceKey<Level> dimension, BlockPos pos) {}

    private static final class Download {
        final int transferId, chunkCount;
        final byte[] buffer;
        int nextIndex = 0, received = 0;

        Download(int transferId, int chunkCount, int totalBytes) {
            this.transferId = transferId;
            this.chunkCount = chunkCount;
            this.buffer = new byte[totalBytes];
        }
    }

    /** A finished schematic whose station isn't loaded on this client yet (applied when it loads). */
    private record Finished(byte[] data, long receivedAtMillis) {}

    private static final int MAX_FINISHED = 32;
    private static final long FINISHED_KEEP_MILLIS = 60_000;
    /** Memory the fingerprint cache may use. Least recently used files go first. */
    private static final long CACHE_MAX_BYTES = 64L * 1024 * 1024;

    private static final Map<Key, Download> IN_PROGRESS = new HashMap<>();
    private static final Map<Key, Finished> FINISHED = new HashMap<>();
    /** Fingerprint (hex SHA-256) to file, in access order. Content-addressed, so it's never stale. */
    private static final LinkedHashMap<String, byte[]> CACHE = new LinkedHashMap<>(16, 0.75f, true);
    private static long cacheBytes = 0;

    // ------------------------------------------------------------------ offers

    /**
     * The server says which schematic a station has. Applies it straight from the cache when possible.
     *
     * @return true if the file has to be downloaded (the caller asks the server for it)
     */
    static boolean receiveOffer(Level level, BlueprintOfferPacket offer) {
        Key key = new Key(level.dimension(), offer.stationPos());
        if (offer.totalBytes() <= 0) { // the station has no schematic
            IN_PROGRESS.remove(key);
            deliver(level, key, new byte[0]);
            return false;
        }
        if (offer.totalBytes() > DroneSecurity.MAX_BLUEPRINT_BYTES) return false;
        byte[] cached = CACHE.get(HexFormat.of().formatHex(offer.hash()));
        if (cached != null && cached.length == offer.totalBytes()) {
            IN_PROGRESS.remove(key);
            deliver(level, key, cached);
            return false;
        }
        return true;
    }

    /** Remembers a file this client already has (one it just uploaded), so the server's offer for it is a cache hit. */
    public static void remember(byte[] data) {
        String hash = fingerprint(data);
        if (hash != null) cachePut(hash, data);
    }

    // ------------------------------------------------------------------ downloads

    static void receive(Level level, BlueprintDataPacket packet) {
        Key key = new Key(level.dimension(), packet.stationPos());

        if (packet.totalBytes() <= 0) { // the station has no schematic
            IN_PROGRESS.remove(key);
            deliver(level, key, new byte[0]);
            return;
        }
        if (packet.totalBytes() > DroneSecurity.MAX_BLUEPRINT_BYTES || packet.chunkCount() <= 0
                || packet.chunkCount() > BlueprintDataPacket.MAX_CHUNKS) {
            IN_PROGRESS.remove(key);
            return;
        }

        if (packet.chunkIndex() == 0) {
            IN_PROGRESS.put(key, new Download(packet.transferId(), packet.chunkCount(), packet.totalBytes()));
        }
        Download download = IN_PROGRESS.get(key);
        if (download == null || download.transferId != packet.transferId() || download.nextIndex != packet.chunkIndex()
                || download.received + packet.data().length > download.buffer.length) {
            IN_PROGRESS.remove(key); // out of order or inconsistent: wait for the next full transfer
            return;
        }
        System.arraycopy(packet.data(), 0, download.buffer, download.received, packet.data().length);
        download.received += packet.data().length;
        download.nextIndex++;

        if (download.nextIndex == download.chunkCount) {
            IN_PROGRESS.remove(key);
            if (download.received == download.buffer.length) {
                remember(download.buffer);
                deliver(level, key, download.buffer);
            }
        }
    }

    private static void deliver(Level level, Key key, byte[] data) {
        var remote = io.github.watdafawx.shapewright.drones.client.gui.DroneStationScreen.remoteAt(key.pos());
        if (remote != null && remote.getLevel() == level) remote.applyServerBlueprint(data);
        if (level.getBlockEntity(key.pos()) instanceof DroneStationBlockEntity station) {
            FINISHED.remove(key);
            station.applyServerBlueprint(data);
            return;
        }
        if (remote != null) return;
        // Normally the station is already there (its chunk arrives first); keep it briefly just in case.
        long now = System.currentTimeMillis();
        FINISHED.values().removeIf(f -> now - f.receivedAtMillis() > FINISHED_KEEP_MILLIS);
        if (FINISHED.size() >= MAX_FINISHED) {
            Iterator<Key> it = FINISHED.keySet().iterator();
            it.next();
            it.remove();
        }
        FINISHED.put(key, new Finished(data, now));
    }

    /** Called by a station when it loads on the client: picks up a schematic that arrived before it did. */
    public static void claimPending(DroneStationBlockEntity station) {
        Level level = station.getLevel();
        if (level == null) return;
        Finished finished = FINISHED.remove(new Key(level.dimension(), station.getBlockPos()));
        if (finished != null && System.currentTimeMillis() - finished.receivedAtMillis() <= FINISHED_KEEP_MILLIS) {
            station.applyServerBlueprint(finished.data());
        }
    }

    /**
     * Leaving a world or server: forget everything tied to it, so a station at the same spot in the next world never
     * shows this world's schematic. The fingerprint cache stays (a file is the same file wherever it came from).
     */
    public static void clearSession() {
        IN_PROGRESS.clear();
        FINISHED.clear();
    }

    // ------------------------------------------------------------------ cache

    private static void cachePut(String hash, byte[] data) {
        if (data.length == 0 || data.length > CACHE_MAX_BYTES) return;
        byte[] previous = CACHE.put(hash, data);
        if (previous != null) cacheBytes -= previous.length;
        cacheBytes += data.length;
        Iterator<Map.Entry<String, byte[]>> it = CACHE.entrySet().iterator();
        while (cacheBytes > CACHE_MAX_BYTES && it.hasNext()) {
            Map.Entry<String, byte[]> eldest = it.next();
            if (eldest.getKey().equals(hash)) continue;
            cacheBytes -= eldest.getValue().length;
            it.remove();
        }
    }

    /** Hex SHA-256 of a file (the same fingerprint the server sends). */
    @Nullable
    public static String fingerprint(byte[] data) {
        byte[] hash = sha256(data);
        return hash.length == 0 ? null : HexFormat.of().formatHex(hash);
    }

    /** SHA-256 of {@code data}, or an empty array if this Java has no SHA-256 (it always should). */
    public static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException e) {
            return new byte[0];
        }
    }
}
