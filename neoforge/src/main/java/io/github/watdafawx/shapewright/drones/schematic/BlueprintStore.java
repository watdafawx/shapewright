package io.github.watdafawx.shapewright.drones.schematic;

import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HexFormat;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Server: schematic files live in {@code <world>/data/shapewright/schematics/<sha-256>.bin}, not in the Drone
 * Station's block entity data. A station only saves the fingerprint, so a 30 MB schematic doesn't ride along in its
 * chunk (which made big files impossible: every chunk save rewrote it, and the region file had to hold it).
 * <p>
 * Content-addressed: the same file loaded on several stations is stored once, and a file is never changed after it's
 * written. Files are never deleted automatically (a station in a chunk nobody has visited for a year still needs
 * its own); delete the folder's contents by hand to reclaim space if you know no station uses them.
 * Disk work runs on one background thread.
 */
public final class BlueprintStore {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ExecutorService IO_THREAD = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Shapewright Drones schematic store");
        thread.setDaemon(true);
        return thread;
    });

    private BlueprintStore() {}

    @Nullable
    private static Path folder() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) return null;
        return server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("shapewright").resolve("schematics");
    }

    /** True for a 64-character lower-case hex string, so a fingerprint from a save file can never name another path. */
    public static boolean isValidHash(String hash) {
        if (hash == null || hash.length() != 64) return false;
        for (int i = 0; i < 64; i++) {
            char c = hash.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
        }
        return true;
    }

    public static String hex(byte[] hash) {
        return HexFormat.of().formatHex(hash);
    }

    /** Writes a file (if it isn't there already) in the background. */
    public static CompletableFuture<Void> saveAsync(String hash, byte[] data) {
        Path dir = folder();
        if (dir == null || !isValidHash(hash) || data.length == 0) return CompletableFuture.completedFuture(null);
        return CompletableFuture.runAsync(() -> {
            try {
                write(dir, hash, data);
            } catch (IOException e) {
                LOGGER.error("Couldn't save schematic {} to {}", hash, dir, e);
            }
        }, IO_THREAD);
    }

    /** Same as {@link #saveAsync}, but waits (for world saves, where the station's data must not point at nothing). */
    public static void saveNow(String hash, byte[] data) {
        Path dir = folder();
        if (dir == null || !isValidHash(hash) || data.length == 0) return;
        try {
            write(dir, hash, data);
        } catch (IOException e) {
            LOGGER.error("Couldn't save schematic {} to {}", hash, dir, e);
        }
    }

    private static void write(Path dir, String hash, byte[] data) throws IOException {
        Path target = dir.resolve(hash + ".bin");
        if (Files.isRegularFile(target) && Files.size(target) == data.length) return;
        Files.createDirectories(dir);
        Path temp = Files.createTempFile(dir, hash, ".tmp");
        try {
            Files.write(temp, data);
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** Reads a file in the background. Fails if it's missing. */
    public static CompletableFuture<byte[]> loadAsync(String hash) {
        Path dir = folder();
        if (dir == null || !isValidHash(hash)) {
            return CompletableFuture.failedFuture(new IOException("No schematic store for " + hash));
        }
        return CompletableFuture.supplyAsync(() -> {
            try {
                return Files.readAllBytes(dir.resolve(hash + ".bin"));
            } catch (IOException e) {
                throw new java.util.concurrent.CompletionException(new IOException("The schematic file is missing from the world's "
                    + "data/shapewright/schematics folder", e));
            }
        }, IO_THREAD);
    }
}
