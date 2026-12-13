package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.Constants;
import net.minecraft.Util;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.progress.ChunkProgressListener;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.DerivedLevelData;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/**
 * A dimension that exists only to have world gen run in it: the real one's generator and height, a folder of
 * its own that is thrown away, never ticked and unknown to the server.
 */
final class RegenWorld {

    private static final ResourceKey<Level> KEY = ResourceKey.create(Registries.DIMENSION,
            ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "regen"));

    private final Path folder;
    private final LevelStorageSource.LevelStorageAccess access;
    private final ServerLevel level;

    private RegenWorld(Path folder, LevelStorageSource.LevelStorageAccess access, ServerLevel level) {
        this.folder = folder;
        this.access = access;
        this.level = level;
    }

    /** Must be called on the server thread, which then is the only one to drive it. */
    static RegenWorld open(ServerLevel real, long seed) throws IOException {
        MinecraftServer server = real.getServer();
        Path folder = Files.createTempDirectory(Constants.MOD_ID + "-regen");
        LevelStorageSource.LevelStorageAccess access = null;
        try {
            access = LevelStorageSource.createDefault(folder).createAccess("regen");
            ServerLevel level = new ServerLevel(server, Util.backgroundExecutor(), access,
                    new DerivedLevelData(server.getWorldData(), server.getWorldData().overworldData()), KEY,
                    new LevelStem(real.dimensionTypeRegistration(), real.getChunkSource().getGenerator()),
                    new Silent(), real.isDebug(), BiomeManager.obfuscateSeed(seed), List.of(), false, null) {
                @Override
                public long getSeed() {
                    return seed;
                }
            };
            return new RegenWorld(folder, access, level);
        } catch (IOException | RuntimeException e) {
            if (access != null) access.close();
            delete(folder);
            throw e;
        }
    }

    /** Has a chunk generated in the background. The result is null when world gen gave none. */
    CompletableFuture<LevelChunk> request(ChunkPos pos) {
        ServerChunkCache chunks = level.getChunkSource();
        // Asked from the server thread it would be waited for there and then
        return CompletableFuture.supplyAsync(() -> chunks.getChunkFuture(pos.x, pos.z, ChunkStatus.FULL, true),
                        Util.backgroundExecutor())
                .thenCompose(future -> future)
                .thenApply(result -> {
                    ChunkAccess chunk = result.orElse(null);
                    if (chunk instanceof ImposterProtoChunk proto) return proto.getWrapped();
                    return chunk instanceof LevelChunk full ? full : null;
                });
    }

    /** Does one of the steps generating needs from the server thread. @return false when there was none */
    boolean poll() {
        return level.getChunkSource().pollTask();
    }

    /**
     * Lets go of what was generated so far: written to the temporary folder and out of memory, to be read back
     * if asked for again. Only when nothing is being generated.
     */
    void release() {
        // A request holds its chunk for one tick of the chunk source's own count, and unloading takes another
        level.getChunkSource().tick(() -> true, false);
        level.getChunkSource().tick(() -> true, false);
    }

    /** Chunks in memory, finished or not. */
    int held() {
        return level.getChunkSource().getLoadedChunksCount();
    }

    /** Only when nothing is being generated any more: closing waits for it otherwise. */
    void close() {
        try {
            level.close();
            access.close();
        } catch (IOException | RuntimeException e) {
            Constants.LOG.warn("Could not close the regeneration world", e);
        }
        delete(folder);
    }

    private static void delete(@Nullable Path folder) {
        if (folder == null) return;
        try (Stream<Path> files = Files.walk(folder)) {
            files.sorted(Comparator.reverseOrder()).forEach(file -> file.toFile().delete());
        } catch (IOException e) {
            Constants.LOG.warn("Could not delete {}", folder, e);
        }
    }

    private static final class Silent implements ChunkProgressListener {
        @Override
        public void updateSpawnPos(ChunkPos center) {}

        @Override
        public void onStatusChange(ChunkPos pos, @Nullable ChunkStatus status) {}

        @Override
        public void start() {}

        @Override
        public void stop() {}
    }
}
