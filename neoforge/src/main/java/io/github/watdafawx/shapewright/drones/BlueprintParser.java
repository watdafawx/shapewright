package io.github.watdafawx.shapewright.drones;

import io.github.watdafawx.shapewright.drones.config.StationConfig;
import io.github.watdafawx.shapewright.drones.schematic.SchematicFormat;
import io.github.watdafawx.shapewright.drones.schematic.SparseCells;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;

/**
 * Reads schematic files: Litematica ({@code .litematic}), WorldEdit / Sponge ({@code .schem}, versions 1-3),
 * vanilla structure blocks and Create ({@code .nbt}) and old MCEdit / WorldEdit ({@code .schematic}). The format is
 * recognised from the file's content, not its name (see {@link SchematicFormat}).
 * <p>
 * Untrusted input: every size is bounded before anything is allocated, and files are parsed on a background thread
 * so neither the server tick nor the client's render thread ever stalls on one.
 */
public class BlueprintParser {

    /**
     * A parsed schematic. {@code cells} maps each cell to an index into {@code palette}, or {@link #AIR}. Cell order is
     * y-major: {@code i = (y * sizeZ + z) * sizeX + x}, so walking the cells in order goes bottom-up, layer by layer.
     * Storage is sparse ({@link SparseCells}): memory follows the blocks, not the bounding box.
     *
     * @param paletteCounts how many cells use each palette entry (for the materials list without a full scan)
     * @param blockCount    non-air cells
     * @param format        the file format it was read from
     * @param unknownBlocks block ids this game doesn't have (other mods, newer Minecraft), left out as air; a few, for messages
     * @param unknownCount  cells left out because their block is unknown
     * @param missing       every block id this game doesn't have and how many cells use it, replaced ones included
     * @param leftOut       where the cells left out are (any value), for the preview; null when there are none
     */
    public record Blueprint(BlockState[] palette, SparseCells cells, BlockPos dimensions, int[] paletteCounts, int blockCount,
                            SchematicFormat format, List<String> unknownBlocks, int unknownCount,
                            Map<String, Integer> missing, @Nullable SparseCells leftOut, Map<Integer, String> covers) {
        public static final short AIR = SparseCells.AIR;

        public Blueprint(BlockState[] palette, SparseCells cells, BlockPos dimensions, int[] paletteCounts, int blockCount,
                         SchematicFormat format, List<String> unknownBlocks, int unknownCount,
                         Map<String, Integer> missing, @Nullable SparseCells leftOut) {
            this(palette, cells, dimensions, paletteCounts, blockCount, format, unknownBlocks, unknownCount, missing, leftOut, Map.of());
        }

        /** Optional FramedBlocks camo or AE2 cable id stored in the schematic's BlockEntities for this cell. */
        @Nullable
        public String coverAt(int cell) { return this.covers.get(cell); }

        public int volume() { return this.cells.volume(); }
        public int sizeX() { return this.dimensions.getX(); }
        public int sizeY() { return this.dimensions.getY(); }
        public int sizeZ() { return this.dimensions.getZ(); }

        /** Palette index of a cell, or {@link #AIR}. */
        public short get(int cell) { return this.cells.get(cell); }

        /** The first cell at or after {@code from} with a block in it, or -1. Skips empty space quickly. */
        public int nextBlock(int from) { return this.cells.nextBlock(from); }

        /** The block in this cell, or null for air. */
        @Nullable
        public BlockState stateAt(int cell) {
            short index = this.cells.get(cell);
            return index < 0 ? null : this.palette[index];
        }

        public int xOf(int cell) { return cell % sizeX(); }
        public int zOf(int cell) { return (cell / sizeX()) % sizeZ(); }
        public int yOf(int cell) { return cell / (sizeX() * sizeZ()); }

        /** The cell at local (x, y, z), or -1 if that's outside the schematic. */
        public int cellOf(int x, int y, int z) {
            if (x < 0 || y < 0 || z < 0 || x >= sizeX() || y >= sizeY() || z >= sizeZ()) return -1;
            return (y * sizeZ() + z) * sizeX() + x;
        }
    }

    /** One background thread for all parsing (client and server share it in singleplayer); work queues up, never piles up threads. */
    private static final ExecutorService PARSER_THREAD = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Shapewright Drones schematic parser");
        thread.setDaemon(true);
        return thread;
    });

    /** Parses on the background thread. The future fails with the IOException's message if the file is rejected. */
    public static CompletableFuture<Blueprint> parseAsync(byte[] data) {
        return parseAsync(data, Map.of());
    }

    /** {@code replacements}: what to build instead of a block this game doesn't have, by its id. */
    public static CompletableFuture<Blueprint> parseAsync(byte[] data, Map<String, Block> replacements) {
        Map<String, Block> copy = Map.copyOf(replacements);
        return CompletableFuture.supplyAsync(() -> {
            try {
                return parse(data, copy);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, PARSER_THREAD);
    }

    /** The human-readable reason a parse future failed. */
    public static String failureMessage(Throwable error) {
        Throwable cause = error;
        while ((cause instanceof CompletionException || cause instanceof java.util.concurrent.ExecutionException) && cause.getCause() != null) {
            cause = cause.getCause();
        }
        String message = cause.getMessage();
        return message == null || message.isEmpty() ? cause.getClass().getSimpleName() : message;
    }

    public static Blueprint parse(Path filePath) throws IOException {
        return parse(Files.readAllBytes(filePath));
    }

    /** @deprecated any supported format works; use {@link #parse(Path)} */
    @Deprecated
    public static Blueprint parseLitematic(Path filePath) throws IOException {
        return parse(filePath);
    }

    /** @deprecated any supported format works; use {@link #parse(byte[])} */
    @Deprecated
    public static Blueprint parseLitematic(byte[] data) throws IOException {
        return parse(data);
    }

    /**
     * Parses untrusted bytes. Every failure (oversized, corrupt, malicious) surfaces as an IOException
     * so callers never see a runtime exception.
     */
    public static Blueprint parse(byte[] data) throws IOException {
        return parse(data, Map.of());
    }

    /** {@link #parse(byte[])} with stand-ins for blocks this game doesn't have. */
    public static Blueprint parse(byte[] data, Map<String, Block> replacements) throws IOException {
        if (data.length > StationConfig.maxSchematicBytes()) throw new IOException("Schematic file too large");
        try {
            CompoundTag root = readNbt(data);
            return SchematicFormat.read(root, replacements);
        } catch (IOException e) {
            throw e;
        } catch (RuntimeException | OutOfMemoryError e) {
            throw new IOException("Invalid schematic: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()), e);
        }
    }

    /**
     * Every supported format is NBT; most are gzipped, a few tools write it plain. The accounter caps decompressed
     * NBT memory, so a tiny "zip bomb" file can't exhaust the heap.
     */
    private static CompoundTag readNbt(byte[] data) throws IOException {
        NbtAccounter accounter = NbtAccounter.create(StationConfig.maxDecodedBytes());
        boolean gzip = data.length >= 2 && (data[0] & 0xFF) == 0x1F && (data[1] & 0xFF) == 0x8B;
        try (InputStream in = gzip
                ? new BufferedInputStream(new GZIPInputStream(new ByteArrayInputStream(data), 64 * 1024), 64 * 1024)
                : new ByteArrayInputStream(data)) {
            return NbtIo.read(new java.io.DataInputStream(in), accounter);
        } catch (net.minecraft.nbt.NbtAccounterException e) {
            throw new IOException("Schematic too large to read (over " + (StationConfig.maxDecodedBytes() >> 20) + " MB unpacked)", e);
        }
    }
}
