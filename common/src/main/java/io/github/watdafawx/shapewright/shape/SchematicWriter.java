package io.github.watdafawx.shapewright.shape;

import net.minecraft.SharedConstants;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Saves blocks as a schematic: Sponge {@code .schem} (version 2, WorldEdit / this mod),
 * Litematica {@code .litematic} (version 6), or a vanilla structure {@code .nbt}
 * (structure blocks, Create's schematicannon).
 */
public final class SchematicWriter {

    private SchematicWriter() {}

    /** Writes {@code .nbt}, {@code .litematic}, or {@code .schem} based on the file extension. */
    public static void write(Path file, Map<Cell, BlockState> blocks) throws IOException {
        write(file, blocks, Map.of());
    }

    /** Writes a schematic, preserving FramedBlocks camo and AE2 cable covers in Sponge {@code .schem} files. */
    public static void write(Path file, Map<Cell, BlockState> blocks, Map<Cell, String> covers) throws IOException {
        if (blocks.isEmpty()) throw new IOException("Nothing to save");
        Files.createDirectories(file.getParent());
        NbtIo.writeCompressed(tag(file, blocks, covers), file);
        SchematicLibrary.refresh();
    }

    /**
     * Saves as {@code name} without ever replacing a different build: a file that already holds these blocks
     * is kept as it is, any other file of that name moves the save on to {@code name_2}, {@code name_3}...
     *
     * @return the file that holds the blocks
     */
    public static Path writeNew(Path folder, String name, String extension, Map<Cell, BlockState> blocks) throws IOException {
        if (blocks.isEmpty()) throw new IOException("Nothing to save");
        for (int n = 1; ; n++) {
            Path file = folder.resolve((n == 1 ? name : name + "_" + n) + extension);
            if (!Files.exists(file)) {
                write(file, blocks);
                return file;
            }
            if (holds(file, blocks)) return file;
        }
    }

    private static boolean holds(Path file, Map<Cell, BlockState> blocks) {
        try {
            return withoutTimes(NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()))
                    .equals(withoutTimes(tag(file, blocks)));
        } catch (IOException | RuntimeException e) {
            return false; // unreadable: not ours to replace
        }
    }

    /** Litematica files carry the time they were saved, which says nothing about the build. */
    private static CompoundTag withoutTimes(CompoundTag root) {
        CompoundTag meta = root.getCompound("Metadata");
        meta.remove("TimeCreated");
        meta.remove("TimeModified");
        return root;
    }

    private static CompoundTag tag(Path file, Map<Cell, BlockState> blocks) {
        return tag(file, blocks, Map.of());
    }

    private static CompoundTag tag(Path file, Map<Cell, BlockState> blocks, Map<Cell, String> covers) {
        String fn = file.getFileName().toString();
        String lower = fn.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".nbt")) return structure(blocks);
        if (lower.endsWith(".litematic")) return litematic(blocks, fn.substring(0, fn.length() - ".litematic".length()));
        return sponge(blocks, covers);
    }

    /** The name to suggest when saving a loaded schematic: no folder, no extension. */
    public static String baseName(String schematic) {
        return schematic.substring(schematic.lastIndexOf('/') + 1).replaceFirst("(?i)\\.(schem|nbt|litematic)$", "");
    }

    private static int dataVersion() {
        return SharedConstants.getCurrentVersion().getDataVersion().getVersion();
    }

    private static int[] bounds(Map<Cell, BlockState> blocks) {
        int[] b = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (Cell c : blocks.keySet()) {
            b[0] = Math.min(b[0], c.x()); b[1] = Math.min(b[1], c.y()); b[2] = Math.min(b[2], c.z());
            b[3] = Math.max(b[3], c.x()); b[4] = Math.max(b[4], c.y()); b[5] = Math.max(b[5], c.z());
        }
        return b;
    }

    private static CompoundTag sponge(Map<Cell, BlockState> blocks, Map<Cell, String> covers) {
        int[] b = bounds(blocks);
        int width = b[3] - b[0] + 1, height = b[4] - b[1] + 1, length = b[5] - b[2] + 1;
        Map<String, Integer> palette = new LinkedHashMap<>();
        palette.put("minecraft:air", 0);
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        for (int y = 0; y < height; y++)
            for (int z = 0; z < length; z++)
                for (int x = 0; x < width; x++) {
                    BlockState state = blocks.get(new Cell(x + b[0], y + b[1], z + b[2]));
                    int index = state == null ? 0 : palette.computeIfAbsent(BlockStateParser.serialize(state), k -> palette.size());
                    // Palette indices are varints
                    while ((index & ~0x7F) != 0) { data.write((index & 0x7F) | 0x80); index >>>= 7; }
                    data.write(index);
                }
        CompoundTag paletteTag = new CompoundTag();
        palette.forEach(paletteTag::putInt);

        ListTag blockEntities = new ListTag();
        if (covers != null && !covers.isEmpty()) {
            for (Map.Entry<Cell, String> e : covers.entrySet()) {
                Cell c = e.getKey();
                String cover = e.getValue();
                BlockState state = blocks.get(c);
                if (state == null || cover == null || cover.isEmpty()) continue;
                String blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                int rx = c.x() - b[0], ry = c.y() - b[1], rz = c.z() - b[2];
                if (blockId.startsWith("framedblocks:")) {
                    CompoundTag be = new CompoundTag();
                    be.putString("Id", "framedblocks:framed_tile");
                    be.putIntArray("Pos", new int[]{rx, ry, rz});
                    CompoundTag camo = new CompoundTag();
                    camo.putString("type", "framedblocks:block");
                    CompoundTag st = new CompoundTag();
                    st.putString("Name", cover);
                    camo.put("state", st);
                    be.put("camo", camo);
                    blockEntities.add(be);
                } else if (blockId.startsWith("ae2:cable_bus")) {
                    CompoundTag be = new CompoundTag();
                    be.putString("Id", "ae2:cable_bus");
                    be.putIntArray("Pos", new int[]{rx, ry, rz});
                    CompoundTag cable = new CompoundTag();
                    cable.putString("id", cover);
                    be.put("cable", cable);
                    blockEntities.add(be);
                }
            }
        }

        CompoundTag root = new CompoundTag();
        root.putInt("Version", 2);
        root.putInt("DataVersion", dataVersion());
        root.putShort("Width", (short) width);
        root.putShort("Height", (short) height);
        root.putShort("Length", (short) length);
        root.putIntArray("Offset", new int[]{0, 0, 0});
        root.put("Palette", paletteTag);
        root.putInt("PaletteMax", palette.size());
        root.putByteArray("BlockData", data.toByteArray());
        root.put("BlockEntities", blockEntities);
        // Paste centered on the player, bottom at their feet (like this mod places it)
        CompoundTag meta = new CompoundTag();
        meta.putInt("WEOffsetX", b[0]);
        meta.putInt("WEOffsetY", 0);
        meta.putInt("WEOffsetZ", b[2]);
        root.put("Metadata", meta);
        return root;
    }

    private static CompoundTag structure(Map<Cell, BlockState> blocks) {
        int[] b = bounds(blocks);
        List<BlockState> palette = new ArrayList<>();
        Map<BlockState, Integer> index = new HashMap<>();
        ListTag blockList = new ListTag();
        List<Map.Entry<Cell, BlockState>> sorted = new ArrayList<>(blocks.entrySet());
        sorted.sort(Comparator.comparing((Map.Entry<Cell, BlockState> e) -> e.getKey().y())
                .thenComparing(e -> e.getKey().z()).thenComparing(e -> e.getKey().x()));
        for (var e : sorted) {
            int i = index.computeIfAbsent(e.getValue(), s -> { palette.add(s); return palette.size() - 1; });
            CompoundTag block = new CompoundTag();
            block.put("pos", ints(e.getKey().x() - b[0], e.getKey().y() - b[1], e.getKey().z() - b[2]));
            block.putInt("state", i);
            blockList.add(block);
        }
        ListTag paletteTag = new ListTag();
        for (BlockState state : palette) paletteTag.add(stateTag(state));

        CompoundTag root = new CompoundTag();
        root.put("size", ints(b[3] - b[0] + 1, b[4] - b[1] + 1, b[5] - b[2] + 1));
        root.put("palette", paletteTag);
        root.put("blocks", blockList);
        root.put("entities", new ListTag());
        root.putInt("DataVersion", dataVersion());
        return root;
    }

    private static CompoundTag litematic(Map<Cell, BlockState> blocks, String name) {
        int[] b = bounds(blocks);
        int width = b[3] - b[0] + 1, height = b[4] - b[1] + 1, length = b[5] - b[2] + 1;
        List<BlockState> palette = new ArrayList<>();
        Map<BlockState, Integer> index = new HashMap<>();
        palette.add(net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
        index.put(palette.getFirst(), 0);
        for (BlockState state : blocks.values()) {
            index.computeIfAbsent(state, s -> { palette.add(s); return palette.size() - 1; });
        }

        int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(Math.max(1, palette.size() - 1)));
        long volume = (long) width * height * length;
        long[] words = new long[(int) ((volume * bits + 63) / 64)];
        long i = 0;
        for (int y = 0; y < height; y++) {
            for (int z = 0; z < length; z++) {
                for (int x = 0; x < width; x++, i++) {
                    BlockState state = blocks.get(new Cell(x + b[0], y + b[1], z + b[2]));
                    if (state == null) continue;
                    long v = index.getOrDefault(state, 0);
                    if (v == 0) continue;
                    long bit = i * bits;
                    int w = (int) (bit >>> 6), s = (int) (bit & 63);
                    words[w] |= v << s;
                    if (s + bits > 64) words[w + 1] |= v >>> (64 - s);
                }
            }
        }

        ListTag paletteTag = new ListTag();
        for (BlockState state : palette) paletteTag.add(stateTag(state));

        CompoundTag region = new CompoundTag();
        region.put("Position", xyz(0, 0, 0));
        region.put("Size", xyz(width, height, length));
        region.put("BlockStatePalette", paletteTag);
        region.putLongArray("BlockStates", words);
        region.put("Entities", new ListTag());
        region.put("TileEntities", new ListTag());
        region.put("PendingBlockTicks", new ListTag());
        region.put("PendingFluidTicks", new ListTag());

        CompoundTag regions = new CompoundTag();
        regions.put("Main", region);

        long now = System.currentTimeMillis();
        CompoundTag meta = new CompoundTag();
        meta.putString("Name", name.isEmpty() ? "Shapewright" : name);
        meta.putString("Author", "Shapewright");
        meta.putString("Description", "");
        meta.putInt("RegionCount", 1);
        meta.putInt("TotalBlocks", blocks.size());
        meta.putInt("TotalVolume", (int) Math.min(Integer.MAX_VALUE, volume));
        meta.put("EnclosingSize", xyz(width, height, length));
        meta.putLong("TimeCreated", now);
        meta.putLong("TimeModified", now);

        CompoundTag root = new CompoundTag();
        root.putInt("Version", 6);
        root.putInt("SubVersion", 1);
        root.putInt("MinecraftDataVersion", dataVersion());
        root.put("Metadata", meta);
        root.put("Regions", regions);
        return root;
    }

    private static CompoundTag xyz(int x, int y, int z) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("x", x);
        tag.putInt("y", y);
        tag.putInt("z", z);
        return tag;
    }

    private static CompoundTag stateTag(BlockState state) {
        CompoundTag tag = new CompoundTag();
        tag.putString("Name", BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
        if (!state.getValues().isEmpty()) {
            CompoundTag props = new CompoundTag();
            for (Property<?> p : state.getProperties()) props.putString(p.getName(), valueName(state, p));
            tag.put("Properties", props);
        }
        return tag;
    }

    private static <T extends Comparable<T>> String valueName(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }

    private static ListTag ints(int... values) {
        ListTag list = new ListTag();
        for (int v : values) list.add(IntTag.valueOf(v));
        return list;
    }

    /** A file name made safe: letters, digits, dash, underscore and dot only. */
    public static String safeName(String name) {
        String s = name.trim().replaceAll("[^A-Za-z0-9._-]+", "_");
        return s.isEmpty() ? "shape" : s;
    }
}
