package io.github.watdafawx.shapewright.drones.schematic;

import com.mojang.serialization.Dynamic;
import it.unimi.dsi.fastutil.objects.Object2ShortOpenHashMap;
import io.github.watdafawx.shapewright.drones.BlueprintParser.Blueprint;
import io.github.watdafawx.shapewright.drones.config.StationConfig;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.datafix.fixes.BlockStateData;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The schematic formats the Drone Station reads, recognised from the NBT itself (file names lie):
 * <ul>
 *   <li>{@link #LITEMATIC}: Litematica, one or more regions with their own palettes.</li>
 *   <li>{@link #SPONGE}: WorldEdit / FAWE {@code .schem} (Sponge schematic versions 1, 2 and 3).</li>
 *   <li>{@link #STRUCTURE}: vanilla structure blocks and Create's schematic table ({@code .nbt}).</li>
 *   <li>{@link #MCEDIT}: pre-1.13 MCEdit / WorldEdit {@code .schematic}, numeric block ids upgraded with vanilla's
 *       own flattening table.</li>
 * </ul>
 * All of them end up as one {@link Blueprint}. Older saves get their block names and states upgraded like old worlds
 * do; blocks this game doesn't have (a mod that isn't installed, a newer Minecraft) are left out as air and listed.
 */
public enum SchematicFormat {
    LITEMATIC("Litematica"),
    SPONGE("WorldEdit .schem"),
    STRUCTURE("Structure .nbt"),
    MCEDIT("MCEdit .schematic");

    private final String displayName;

    SchematicFormat(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() { return this.displayName; }

    /** File extensions the station's file list offers. */
    public static final List<String> EXTENSIONS = List.of(".litematic", ".schem", ".schematic", ".nbt");

    public static boolean hasSchematicExtension(String fileName) {
        String lower = fileName.toLowerCase(java.util.Locale.ROOT);
        for (String ext : EXTENSIONS) if (lower.endsWith(ext)) return true;
        return false;
    }

    /** The file name without a known schematic extension, for display. */
    public static String stripExtension(String fileName) {
        String lower = fileName.toLowerCase(java.util.Locale.ROOT);
        for (String ext : EXTENSIONS) if (lower.endsWith(ext)) return fileName.substring(0, fileName.length() - ext.length());
        return fileName;
    }

    // ================================================================== entry

    /** Recognises the format and reads it. */
    public static Blueprint read(CompoundTag root) throws IOException {
        if (root.contains("Regions", Tag.TAG_COMPOUND)) return readLitematic(root);
        if (root.contains("Schematic", Tag.TAG_COMPOUND)) return readSponge(root.getCompound("Schematic")); // v3
        if (root.contains("BlockData", Tag.TAG_BYTE_ARRAY) && root.contains("Palette", Tag.TAG_COMPOUND)) return readSponge(root); // v1/v2
        if (root.contains("Blocks", Tag.TAG_COMPOUND) && root.contains("Width")) return readSponge(root); // v3 without its wrapper
        if (root.contains("Blocks", Tag.TAG_BYTE_ARRAY) && root.contains("Data", Tag.TAG_BYTE_ARRAY)) return readMcedit(root);
        if (root.contains("size", Tag.TAG_LIST) && root.contains("blocks", Tag.TAG_LIST)
                && (root.contains("palette", Tag.TAG_LIST) || root.contains("palettes", Tag.TAG_LIST))) {
            return readStructure(root);
        }
        throw new IOException("Not a schematic this station can read (Litematica, WorldEdit .schem/.schematic or structure .nbt)");
    }

    // ================================================================== shared limits & assembly

    private static final int CURRENT_VERSION = SharedConstants.getCurrentVersion().getDataVersion().getVersion();
    /** Most palette entries one schematic may end up with (cells store them as shorts). */
    public static final int MAX_PALETTE = Short.MAX_VALUE;
    /** Data version of the 1.13 flattening, which is what vanilla's legacy id table produces. */
    private static final int FLATTENING_VERSION = 1451;
    /** Sponge v1 files carry no data version; they were written by 1.13 (1.13.2 = 1631). */
    private static final int SPONGE_V1_VERSION = 1631;
    private static final int MAX_UNKNOWN_LISTED = 8;

    /** Rejects sizes over the server's limits before anything is allocated. */
    private static void checkSize(long sx, long sy, long sz) throws IOException {
        if (sx <= 0 || sy <= 0 || sz <= 0) throw new IOException("The schematic is empty");
        int maxDim = StationConfig.maxSchematicSize();
        if (sx > maxDim || sy > maxDim || sz > maxDim) {
            throw new IOException("Schematic too large: " + sx + "x" + sy + "x" + sz + " (max " + maxDim + " per side)");
        }
        long maxVolume = StationConfig.maxSchematicVolume();
        if (sx * sy * sz > maxVolume) {
            throw new IOException("Schematic volume too large: " + (sx * sy * sz) + " blocks (max " + maxVolume + ")");
        }
    }

    /** Collects blocks into sparse cells and one merged palette, reading and upgrading each distinct state once. */
    private static final class Assembler {
        final SparseCells.Builder cells;
        final int upgradeFrom;
        final List<BlockState> palette = new ArrayList<>();
        final Object2ShortOpenHashMap<BlockState> paletteIndex = new Object2ShortOpenHashMap<>();
        final Map<CompoundTag, Short> tagCache = new HashMap<>();
        final Set<String> unknown = new LinkedHashSet<>();
        /** Palette indices (merged) that stand for an unknown block: cells set to them are counted, then left as air. */
        int unknownCells = 0;

        Assembler(int sx, int sy, int sz, int dataVersion) {
            this.cells = new SparseCells.Builder(sx, sy, sz);
            this.upgradeFrom = dataVersion > 0 && dataVersion < CURRENT_VERSION ? dataVersion : -1;
            this.paletteIndex.defaultReturnValue(SparseCells.AIR);
        }

        /** Merged palette index for a {Name, Properties} tag; {@link SparseCells#AIR} for air or an unknown block. */
        short index(CompoundTag stateTag) throws IOException {
            Short cached = this.tagCache.get(stateTag);
            if (cached != null) return cached;
            short index = indexOf(readState(stateTag, this.upgradeFrom, this.unknown));
            if (this.tagCache.size() < 1 << 20) this.tagCache.put(stateTag, index);
            return index;
        }

        short indexOf(BlockState state) throws IOException {
            if (state == null || state.isAir() || state.is(Blocks.STRUCTURE_VOID)) return SparseCells.AIR;
            short index = this.paletteIndex.getShort(state);
            if (index >= 0) return index;
            if (this.palette.size() >= MAX_PALETTE) throw new IOException("Schematic palette too large (max " + MAX_PALETTE + " block states)");
            index = (short) this.palette.size();
            this.palette.add(state);
            this.paletteIndex.put(state, index);
            return index;
        }

        Blueprint finish(SchematicFormat format) throws IOException {
            SparseCells built = this.cells.build();
            BlockState[] paletteArray = this.palette.toArray(new BlockState[0]);
            int[] counts = new int[paletteArray.length];
            int blocks = 0;
            int maxBlocks = StationConfig.maxSchematicBlocks();
            for (int cell = built.nextBlock(0); cell >= 0; cell = built.nextBlock(cell + 1)) {
                counts[built.get(cell)]++;
                if (++blocks > maxBlocks) throw new IOException("Schematic has too many blocks (max " + maxBlocks + ")");
            }
            if (blocks == 0 && this.unknown.isEmpty()) throw new IOException("The schematic is empty");
            List<String> unknownList = new ArrayList<>(this.unknown).subList(0, Math.min(this.unknown.size(), MAX_UNKNOWN_LISTED));
            return new Blueprint(paletteArray, built, new BlockPos(built.sizeX(), built.sizeY(), built.sizeZ()), counts, blocks,
                format, List.copyOf(unknownList), this.unknownCells);
        }
    }

    /**
     * One {Name, Properties} tag to a block state, upgraded from {@code upgradeFrom} if that's set. Unknown blocks
     * become null (and their id goes into {@code unknown}); unknown properties keep their default.
     */
    static BlockState readState(CompoundTag stateTag, int upgradeFrom, Set<String> unknown) {
        CompoundTag tag = stateTag;
        if (upgradeFrom > 0) {
            try {
                tag = (CompoundTag) DataFixers.getDataFixer()
                    .update(References.BLOCK_STATE, new Dynamic<>(NbtOps.INSTANCE, stateTag.copy()), upgradeFrom, CURRENT_VERSION)
                    .getValue();
            } catch (RuntimeException e) {
                tag = stateTag; // couldn't upgrade this one: read it as it is
            }
        }
        String name = tag.contains("Name") ? tag.getString("Name") : "minecraft:air";
        ResourceLocation id = ResourceLocation.tryParse(name);
        Block block = id == null ? null : BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
        if (block == null) {
            if (unknown.size() < 1024) unknown.add(name);
            return null;
        }
        BlockState state = block.defaultBlockState();
        if (tag.contains("Properties", Tag.TAG_COMPOUND)) {
            CompoundTag properties = tag.getCompound("Properties");
            for (String key : properties.getAllKeys()) {
                Property<?> property = block.getStateDefinition().getProperty(key);
                if (property != null) state = withValue(state, property, properties.getString(key));
            }
        }
        return state;
    }

    private static <T extends Comparable<T>> BlockState withValue(BlockState state, Property<T> property, String value) {
        return property.getValue(value).map(v -> state.setValue(property, v)).orElse(state);
    }

    // ================================================================== Litematica

    /** Most regions a Litematica schematic may have (selections with many boxes). */
    private static final int MAX_REGIONS = 256;

    private record Region(CompoundTag tag, long minX, long minY, long minZ, int sizeX, int sizeY, int sizeZ) {
        long volume() { return (long) this.sizeX * this.sizeY * this.sizeZ; }
    }

    /**
     * Litematica schematics are made of one or more regions (one per selection box), each with its own position,
     * size (negative sizes extend backwards from the position) and palette. All of them are merged into one grid
     * covering their combined bounding box. Where regions overlap, a later region's blocks win over earlier ones,
     * but its air never erases them.
     */
    private static Blueprint readLitematic(CompoundTag root) throws IOException {
        CompoundTag regionsTag = root.getCompound("Regions");
        if (regionsTag.getAllKeys().size() > MAX_REGIONS) throw new IOException("Schematic has too many regions (max " + MAX_REGIONS + ")");
        int maxDim = StationConfig.maxSchematicSize();

        List<Region> regions = new ArrayList<>();
        long minX = Long.MAX_VALUE, minY = Long.MAX_VALUE, minZ = Long.MAX_VALUE;
        long maxX = Long.MIN_VALUE, maxY = Long.MIN_VALUE, maxZ = Long.MIN_VALUE;
        for (String name : regionsTag.getAllKeys()) {
            if (!regionsTag.contains(name, Tag.TAG_COMPOUND)) continue;
            CompoundTag region = regionsTag.getCompound(name);
            CompoundTag posTag = region.getCompound("Position");
            CompoundTag sizeTag = region.getCompound("Size");
            // As longs: Math.abs(Integer.MIN_VALUE) is negative, and positions + sizes may overflow an int.
            long px = posTag.getInt("x"), py = posTag.getInt("y"), pz = posTag.getInt("z");
            long sx = sizeTag.getInt("x"), sy = sizeTag.getInt("y"), sz = sizeTag.getInt("z");
            if (sx == 0 || sy == 0 || sz == 0) continue; // empty region
            long ax = Math.abs(sx), ay = Math.abs(sy), az = Math.abs(sz);
            if (ax > maxDim || ay > maxDim || az > maxDim) {
                throw new IOException("Schematic too large: " + ax + "x" + ay + "x" + az + " (max " + maxDim + " per side)");
            }
            Region r = new Region(region, sx < 0 ? px + sx + 1 : px, sy < 0 ? py + sy + 1 : py, sz < 0 ? pz + sz + 1 : pz,
                (int) ax, (int) ay, (int) az);
            regions.add(r);
            minX = Math.min(minX, r.minX()); maxX = Math.max(maxX, r.minX() + r.sizeX() - 1);
            minY = Math.min(minY, r.minY()); maxY = Math.max(maxY, r.minY() + r.sizeY() - 1);
            minZ = Math.min(minZ, r.minZ()); maxZ = Math.max(maxZ, r.minZ() + r.sizeZ() - 1);
        }
        if (regions.isEmpty()) throw new IOException("The schematic is empty");
        long ex = maxX - minX + 1, ey = maxY - minY + 1, ez = maxZ - minZ + 1;
        checkSize(ex, ey, ez);

        int dataVersion = root.contains("MinecraftDataVersion") ? root.getInt("MinecraftDataVersion") : -1;
        Assembler out = new Assembler((int) ex, (int) ey, (int) ez, dataVersion);
        for (Region region : regions) {
            ListTag paletteTag = region.tag().getList("BlockStatePalette", Tag.TAG_COMPOUND);
            if (paletteTag.isEmpty()) continue;
            if (paletteTag.size() > MAX_PALETTE) throw new IOException("Schematic palette too large");
            short[] toMerged = new short[paletteTag.size()];
            boolean[] unknownEntry = new boolean[paletteTag.size()];
            for (int i = 0; i < paletteTag.size(); i++) {
                int before = out.unknown.size();
                CompoundTag entry = paletteTag.getCompound(i);
                toMerged[i] = out.index(entry);
                unknownEntry[i] = toMerged[i] < 0 && isUnknown(entry, out);
                if (out.unknown.size() > before) unknownEntry[i] = true;
            }
            unpackLitematic(region, region.tag().getLongArray("BlockStates"), toMerged, unknownEntry, out,
                (int) (region.minX() - minX), (int) (region.minY() - minY), (int) (region.minZ() - minZ));
        }
        return out.finish(LITEMATIC);
    }

    /** Whether a palette tag that came out as air names a block this game doesn't have (cached in the assembler). */
    private static boolean isUnknown(CompoundTag stateTag, Assembler out) {
        String name = stateTag.getString("Name");
        return out.unknown.contains(name);
    }

    /** Litematica packs each region y-major (y, then z, then x) at a fixed number of bits per block; entries may straddle two longs. */
    private static void unpackLitematic(Region region, long[] packed, short[] toMerged, boolean[] unknownEntry, Assembler out,
                                        int offX, int offY, int offZ) {
        int paletteSize = toMerged.length;
        int bitsPerEntry = Math.max(2, Integer.SIZE - Integer.numberOfLeadingZeros(paletteSize - 1));
        long mask = (1L << bitsPerEntry) - 1;
        int rx = region.sizeX(), rz = region.sizeZ();
        long regionVolume = region.volume();
        for (long i = 0; i < regionVolume; i++) {
            long startOffset = i * bitsPerEntry;
            int startArrIndex = (int) (startOffset >> 6);
            int endArrIndex = (int) ((startOffset + bitsPerEntry - 1) >> 6);
            int startBitOffset = (int) (startOffset & 0x3F);
            if (startArrIndex >= packed.length) break; // the rest of the region isn't stored

            long index;
            if (startArrIndex == endArrIndex) {
                index = (packed[startArrIndex] >>> startBitOffset) & mask;
            } else if (endArrIndex < packed.length) {
                index = ((packed[startArrIndex] >>> startBitOffset) | (packed[endArrIndex] << (64 - startBitOffset))) & mask;
            } else {
                break;
            }
            if (index >= paletteSize) continue;
            short merged = toMerged[(int) index];
            if (merged < 0) { // air never erases another region's block
                if (unknownEntry[(int) index]) out.unknownCells++;
                continue;
            }
            int lx = (int) (i % rx), lz = (int) ((i / rx) % rz), ly = (int) (i / ((long) rx * rz));
            out.cells.set(lx + offX, ly + offY, lz + offZ, merged);
        }
    }

    // ================================================================== Sponge (.schem v1-3)

    private static Blueprint readSponge(CompoundTag schematic) throws IOException {
        int version = schematic.getInt("Version");
        int sx = schematic.getShort("Width") & 0xFFFF, sy = schematic.getShort("Height") & 0xFFFF, sz = schematic.getShort("Length") & 0xFFFF;
        checkSize(sx, sy, sz);

        CompoundTag paletteTag;
        byte[] data;
        if (version >= 3 || schematic.contains("Blocks", Tag.TAG_COMPOUND)) {
            CompoundTag blocks = schematic.getCompound("Blocks");
            paletteTag = blocks.getCompound("Palette");
            data = blocks.getByteArray("Data");
        } else {
            paletteTag = schematic.getCompound("Palette");
            data = schematic.getByteArray("BlockData");
        }
        int dataVersion = schematic.contains("DataVersion") ? schematic.getInt("DataVersion") : SPONGE_V1_VERSION;
        if (paletteTag.size() > MAX_PALETTE) throw new IOException("Schematic palette too large");

        Assembler out = new Assembler(sx, sy, sz, dataVersion);
        // The palette maps "minecraft:oak_stairs[facing=north,...]" to the number used in the block data.
        int maxId = -1;
        Map<Integer, String> names = new HashMap<>();
        for (String key : paletteTag.getAllKeys()) {
            int id = paletteTag.getInt(key);
            if (id < 0 || id >= MAX_PALETTE * 4) throw new IOException("Bad palette id " + id);
            names.put(id, key);
            maxId = Math.max(maxId, id);
        }
        short[] toMerged = new short[maxId + 1];
        boolean[] unknownEntry = new boolean[maxId + 1];
        java.util.Arrays.fill(toMerged, SparseCells.AIR);
        for (Map.Entry<Integer, String> e : names.entrySet()) {
            CompoundTag stateTag = parseStateString(e.getValue());
            int before = out.unknown.size();
            toMerged[e.getKey()] = out.index(stateTag);
            unknownEntry[e.getKey()] = out.unknown.size() > before || (toMerged[e.getKey()] < 0 && isUnknown(stateTag, out));
        }

        // Block data: one varint per cell, cells in x, then z, then y order (the same y-major order as ours).
        int volume = sx * sy * sz;
        int pos = 0;
        for (int cell = 0; cell < volume; cell++) {
            int value = 0, shift = 0;
            while (true) {
                if (pos >= data.length) throw new IOException("Schematic block data is cut short");
                byte b = data[pos++];
                value |= (b & 0x7F) << shift;
                if ((b & 0x80) == 0) break;
                shift += 7;
                if (shift > 28) throw new IOException("Bad schematic block data");
            }
            if (value < 0 || value > maxId) continue;
            short merged = toMerged[value];
            if (merged < 0) {
                if (unknownEntry[value]) out.unknownCells++;
                continue;
            }
            int x = cell % sx, rest = cell / sx;
            out.cells.set(x, rest / sz, rest % sz, merged);
        }
        return out.finish(SPONGE);
    }

    /** "namespace:block[key=value,key=value]" to a {Name, Properties} tag. */
    static CompoundTag parseStateString(String text) {
        CompoundTag tag = new CompoundTag();
        int bracket = text.indexOf('[');
        String name = bracket < 0 ? text : text.substring(0, bracket);
        if (!name.contains(":")) name = "minecraft:" + name;
        tag.putString("Name", name);
        if (bracket >= 0) {
            int end = text.lastIndexOf(']');
            String body = text.substring(bracket + 1, end > bracket ? end : text.length());
            CompoundTag properties = new CompoundTag();
            for (String pair : body.split(",")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) continue;
                properties.putString(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
            }
            if (!properties.isEmpty()) tag.put("Properties", properties);
        }
        return tag;
    }

    // ================================================================== vanilla structure (.nbt)

    private static Blueprint readStructure(CompoundTag root) throws IOException {
        ListTag size = root.getList("size", Tag.TAG_INT);
        if (size.size() != 3) throw new IOException("Bad structure size");
        int sx = size.getInt(0), sy = size.getInt(1), sz = size.getInt(2);
        checkSize(sx, sy, sz);

        ListTag paletteTag = root.contains("palettes", Tag.TAG_LIST)
            ? root.getList("palettes", Tag.TAG_LIST).getList(0) // several variants (shipwrecks...): the first one
            : root.getList("palette", Tag.TAG_COMPOUND);
        if (paletteTag.size() > MAX_PALETTE) throw new IOException("Schematic palette too large");
        int dataVersion = root.contains("DataVersion") ? root.getInt("DataVersion") : -1;
        Assembler out = new Assembler(sx, sy, sz, dataVersion);
        short[] toMerged = new short[paletteTag.size()];
        boolean[] unknownEntry = new boolean[paletteTag.size()];
        for (int i = 0; i < paletteTag.size(); i++) {
            CompoundTag entry = paletteTag.getCompound(i);
            int before = out.unknown.size();
            toMerged[i] = out.index(entry);
            unknownEntry[i] = out.unknown.size() > before || (toMerged[i] < 0 && isUnknown(entry, out));
        }

        ListTag blocks = root.getList("blocks", Tag.TAG_COMPOUND);
        for (int i = 0; i < blocks.size(); i++) {
            CompoundTag block = blocks.getCompound(i);
            ListTag pos = block.getList("pos", Tag.TAG_INT);
            if (pos.size() != 3) continue;
            int x = pos.getInt(0), y = pos.getInt(1), z = pos.getInt(2);
            if (x < 0 || y < 0 || z < 0 || x >= sx || y >= sy || z >= sz) continue;
            int state = block.getInt("state");
            if (state < 0 || state >= toMerged.length) continue;
            short merged = toMerged[state];
            if (merged < 0) {
                if (unknownEntry[state]) out.unknownCells++;
                continue;
            }
            out.cells.set(x, y, z, merged);
        }
        return out.finish(STRUCTURE);
    }

    // ================================================================== MCEdit (.schematic, before 1.13)

    private static Blueprint readMcedit(CompoundTag root) throws IOException {
        if (root.contains("Materials") && !"Alpha".equals(root.getString("Materials"))) {
            throw new IOException("Unsupported .schematic materials: " + root.getString("Materials") + " (only Alpha)");
        }
        int sx = root.getShort("Width") & 0xFFFF, sy = root.getShort("Height") & 0xFFFF, sz = root.getShort("Length") & 0xFFFF;
        checkSize(sx, sy, sz);
        int volume = sx * sy * sz;
        byte[] ids = root.getByteArray("Blocks");
        byte[] meta = root.getByteArray("Data");
        byte[] add = root.contains("AddBlocks", Tag.TAG_BYTE_ARRAY) ? root.getByteArray("AddBlocks") : null;
        if (ids.length < volume || meta.length < volume) throw new IOException("Schematic block data is cut short");

        Assembler out = new Assembler(sx, sy, sz, FLATTENING_VERSION);
        // id << 4 | meta, each read once. Vanilla's table only knows ids below 256 (anything above is a mod's).
        short[] byLegacy = new short[4096 * 16];
        boolean[] seen = new boolean[byLegacy.length];
        boolean[] unknownLegacy = new boolean[byLegacy.length];
        for (int cell = 0; cell < volume; cell++) {
            int id = ids[cell] & 0xFF;
            if (add != null && (cell >> 1) < add.length) {
                int nibble = (cell & 1) == 0 ? (add[cell >> 1] >> 4) & 0xF : add[cell >> 1] & 0xF;
                id |= nibble << 8;
            }
            if (id == 0) continue;
            int key = id << 4 | (meta[cell] & 0xF);
            if (!seen[key]) {
                seen[key] = true;
                if (id < 256) {
                    CompoundTag tag = (CompoundTag) BlockStateData.getTag(key).getValue();
                    int before = out.unknown.size();
                    byLegacy[key] = out.index(tag);
                    unknownLegacy[key] = out.unknown.size() > before;
                } else {
                    byLegacy[key] = SparseCells.AIR;
                    unknownLegacy[key] = true;
                    if (out.unknown.size() < 1024) out.unknown.add("legacy id " + id);
                }
            }
            short merged = byLegacy[key];
            if (merged < 0) {
                if (unknownLegacy[key]) out.unknownCells++;
                continue;
            }
            int x = cell % sx, rest = cell / sx;
            out.cells.set(x, rest / sz, rest % sz, merged);
        }
        return out.finish(MCEDIT);
    }
}
