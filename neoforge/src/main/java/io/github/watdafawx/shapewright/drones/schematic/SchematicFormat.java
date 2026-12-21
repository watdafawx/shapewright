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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
 * do; blocks this game doesn't have (a mod that isn't installed, a newer Minecraft) are listed, and left out as air
 * unless the station names a block to build instead.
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

    /** Recognises the format and reads it, building {@code replacements} in place of blocks this game doesn't have. */
    public static Blueprint read(CompoundTag root, Map<String, Block> replacements) throws IOException {
        if (root.contains("Regions", Tag.TAG_COMPOUND)) return readLitematic(root, replacements);
        if (root.contains("Schematic", Tag.TAG_COMPOUND)) return readSponge(root.getCompound("Schematic"), replacements); // v3
        if (root.contains("BlockData", Tag.TAG_BYTE_ARRAY) && root.contains("Palette", Tag.TAG_COMPOUND)) return readSponge(root, replacements); // v1/v2
        if (root.contains("Blocks", Tag.TAG_COMPOUND) && root.contains("Width")) return readSponge(root, replacements); // v3 without its wrapper
        if (root.contains("Blocks", Tag.TAG_BYTE_ARRAY) && root.contains("Data", Tag.TAG_BYTE_ARRAY)) return readMcedit(root, replacements);
        if (root.contains("size", Tag.TAG_LIST) && root.contains("blocks", Tag.TAG_LIST)
                && (root.contains("palette", Tag.TAG_LIST) || root.contains("palettes", Tag.TAG_LIST))) {
            return readStructure(root, replacements);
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
    /** Most different unknown blocks tracked per schematic (so they can be replaced). */
    private static final int MAX_MISSING = 1024;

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
        final Map<CompoundTag, Slot> tagCache = new HashMap<>();
        final Map<String, Missing> missing = new LinkedHashMap<>();
        final Map<String, Block> replacements;
        final Map<Integer, String> covers = new HashMap<>();
        /** Cells left out because their block is unknown; made with the first one. */
        private SparseCells.Builder leftOut;
        private final int sx, sy, sz;

        Assembler(int sx, int sy, int sz, int dataVersion, Map<String, Block> replacements) {
            this.replacements = replacements;
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
            this.cells = new SparseCells.Builder(sx, sy, sz);
            this.upgradeFrom = dataVersion > 0 && dataVersion < CURRENT_VERSION ? dataVersion : -1;
            this.paletteIndex.defaultReturnValue(SparseCells.AIR);
        }

        /** What a {Name, Properties} tag becomes: a merged palette index, and the unknown block it named, if any. */
        Slot slot(CompoundTag stateTag) throws IOException {
            Slot cached = this.tagCache.get(stateTag);
            if (cached != null) return cached;
            String[] unknown = {null};
            short index = indexOf(readState(stateTag, this.upgradeFrom, this.replacements, unknown));
            Slot slot = new Slot(index, unknown[0] == null ? null : missing(unknown[0]));
            if (this.tagCache.size() < 1 << 20) this.tagCache.put(stateTag, slot);
            return slot;
        }

        /** A cell that got no block: remembered if that is because its block is unknown. */
        void empty(Slot slot, int x, int y, int z) {
            if (slot.missing() == null) return;
            if (this.leftOut == null) this.leftOut = new SparseCells.Builder(this.sx, this.sy, this.sz);
            this.leftOut.set(x, y, z, (short) 0);
        }

        Missing missing(String name) {
            Missing found = this.missing.get(name);
            if (found == null && this.missing.size() < MAX_MISSING) this.missing.put(name, found = new Missing());
            return found;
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
            if (blocks == 0 && this.missing.isEmpty()) throw new IOException("The schematic is empty");
            List<String> leftOut = new ArrayList<>();
            Map<String, Integer> cellsPerMissing = new LinkedHashMap<>();
            int leftOutCells = 0;
            for (Map.Entry<String, Missing> e : this.missing.entrySet()) {
                cellsPerMissing.put(e.getKey(), e.getValue().cells);
                if (this.replacements.containsKey(e.getKey())) continue;
                leftOutCells += e.getValue().cells;
                if (leftOut.size() < MAX_UNKNOWN_LISTED) leftOut.add(e.getKey());
            }
            return new Blueprint(paletteArray, built, new BlockPos(built.sizeX(), built.sizeY(), built.sizeZ()), counts, blocks,
                format, List.copyOf(leftOut), leftOutCells, java.util.Collections.unmodifiableMap(cellsPerMissing),
                this.leftOut == null ? null : this.leftOut.build(), Map.copyOf(this.covers));
        }
    }

    private static final class Missing {
        int cells;
    }

    private record Slot(short index, Missing missing) {
        static final Slot AIR = new Slot(SparseCells.AIR, null);

        /** Counts one cell using this slot; returns the palette index to put there (negative: leave it empty). */
        short use() {
            if (this.missing != null) this.missing.cells++;
            return this.index;
        }
    }

    /**
     * One {Name, Properties} tag to a block state, upgraded from {@code upgradeFrom} if that's set. An unknown block
     * puts its id into {@code unknown[0]} and becomes its replacement, or null without one; properties the block
     * doesn't have are ignored, so a replacement keeps the facing, half and so on that it shares.
     */
    static BlockState readState(CompoundTag stateTag, int upgradeFrom, Map<String, Block> replacements, String[] unknown) {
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
            unknown[0] = name;
            block = replacements.get(name);
            if (block == null) return null;
        } else {
            Block swapped = replacements.get(name);
            if (swapped != null) block = swapped;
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
    private static Blueprint readLitematic(CompoundTag root, Map<String, Block> replacements) throws IOException {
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
        Assembler out = new Assembler((int) ex, (int) ey, (int) ez, dataVersion, replacements);
        for (Region region : regions) {
            ListTag paletteTag = region.tag().getList("BlockStatePalette", Tag.TAG_COMPOUND);
            if (paletteTag.isEmpty()) continue;
            if (paletteTag.size() > MAX_PALETTE) throw new IOException("Schematic palette too large");
            Slot[] slots = new Slot[paletteTag.size()];
            for (int i = 0; i < paletteTag.size(); i++) slots[i] = out.slot(paletteTag.getCompound(i));
            unpackLitematic(region, region.tag().getLongArray("BlockStates"), slots, out,
                (int) (region.minX() - minX), (int) (region.minY() - minY), (int) (region.minZ() - minZ));
        }
        return out.finish(LITEMATIC);
    }

    /** Litematica packs each region y-major (y, then z, then x) at a fixed number of bits per block; entries may straddle two longs. */
    private static void unpackLitematic(Region region, long[] packed, Slot[] slots, Assembler out,
                                        int offX, int offY, int offZ) {
        int paletteSize = slots.length;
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
            Slot slot = slots[(int) index];
            short merged = slot.use();
            if (merged < 0 && slot.missing() == null) continue; // air never erases another region's block
            int lx = (int) (i % rx), lz = (int) ((i / rx) % rz), ly = (int) (i / ((long) rx * rz));
            if (merged < 0) out.empty(slot, lx + offX, ly + offY, lz + offZ);
            else out.cells.set(lx + offX, ly + offY, lz + offZ, merged);
        }
    }

    // ================================================================== Sponge (.schem v1-3)

    private static Blueprint readSponge(CompoundTag schematic, Map<String, Block> replacements) throws IOException {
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

        Assembler out = new Assembler(sx, sy, sz, dataVersion, replacements);
        // The palette maps "minecraft:oak_stairs[facing=north,...]" to the number used in the block data.
        int maxId = -1;
        Map<Integer, String> names = new HashMap<>();
        for (String key : paletteTag.getAllKeys()) {
            int id = paletteTag.getInt(key);
            if (id < 0 || id >= MAX_PALETTE * 4) throw new IOException("Bad palette id " + id);
            names.put(id, key);
            maxId = Math.max(maxId, id);
        }
        Slot[] slots = new Slot[maxId + 1];
        java.util.Arrays.fill(slots, Slot.AIR);
        for (Map.Entry<Integer, String> e : names.entrySet()) slots[e.getKey()] = out.slot(parseStateString(e.getValue()));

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
            short merged = slots[value].use();
            int x = cell % sx, rest = cell / sx;
            if (merged < 0) out.empty(slots[value], x, rest / sz, rest % sz);
            else out.cells.set(x, rest / sz, rest % sz, merged);
        }
        // Read FramedBlocks camo and AE2 cable covers from BlockEntities (Sponge v2 & v3).
        ListTag bes = (version >= 3 || schematic.contains("Blocks", Tag.TAG_COMPOUND))
            ? schematic.getCompound("Blocks").getList("BlockEntities", Tag.TAG_COMPOUND)
            : schematic.getList("BlockEntities", Tag.TAG_COMPOUND);
        for (int i = 0; i < bes.size(); i++) {
            CompoundTag be = bes.getCompound(i);
            int[] bePos = be.getIntArray("Pos");
            if (bePos.length != 3) continue;
            int bx = bePos[0], by = bePos[1], bz = bePos[2];
            if (bx < 0 || by < 0 || bz < 0 || bx >= sx || by >= sy || bz >= sz) continue;
            String id = be.getString("Id");
            if (id.isEmpty()) id = be.getString("id");
            String cover = null;
            if ("framedblocks:framed_tile".equals(id)) {
                cover = be.getCompound("camo").getCompound("state").getString("Name");
            } else if ("ae2:cable_bus".equals(id)) {
                cover = be.getCompound("cable").getString("id");
            }
            if (cover != null && !cover.isEmpty()) {
                out.covers.put((by * sz + bz) * sx + bx, cover);
            }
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

    private static Blueprint readStructure(CompoundTag root, Map<String, Block> replacements) throws IOException {
        ListTag size = root.getList("size", Tag.TAG_INT);
        if (size.size() != 3) throw new IOException("Bad structure size");
        int sx = size.getInt(0), sy = size.getInt(1), sz = size.getInt(2);
        checkSize(sx, sy, sz);

        ListTag paletteTag = root.contains("palettes", Tag.TAG_LIST)
            ? root.getList("palettes", Tag.TAG_LIST).getList(0) // several variants (shipwrecks...): the first one
            : root.getList("palette", Tag.TAG_COMPOUND);
        if (paletteTag.size() > MAX_PALETTE) throw new IOException("Schematic palette too large");
        int dataVersion = root.contains("DataVersion") ? root.getInt("DataVersion") : -1;
        Assembler out = new Assembler(sx, sy, sz, dataVersion, replacements);
        Slot[] slots = new Slot[paletteTag.size()];
        for (int i = 0; i < paletteTag.size(); i++) slots[i] = out.slot(paletteTag.getCompound(i));

        ListTag blocks = root.getList("blocks", Tag.TAG_COMPOUND);
        for (int i = 0; i < blocks.size(); i++) {
            CompoundTag block = blocks.getCompound(i);
            ListTag pos = block.getList("pos", Tag.TAG_INT);
            if (pos.size() != 3) continue;
            int x = pos.getInt(0), y = pos.getInt(1), z = pos.getInt(2);
            if (x < 0 || y < 0 || z < 0 || x >= sx || y >= sy || z >= sz) continue;
            int state = block.getInt("state");
            if (state < 0 || state >= slots.length) continue;
            short merged = slots[state].use();
            if (merged < 0) out.empty(slots[state], x, y, z);
            else out.cells.set(x, y, z, merged);
        }
        return out.finish(STRUCTURE);
    }

    // ================================================================== MCEdit (.schematic, before 1.13)

    private static Blueprint readMcedit(CompoundTag root, Map<String, Block> replacements) throws IOException {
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

        Assembler out = new Assembler(sx, sy, sz, FLATTENING_VERSION, replacements);
        // id << 4 | meta, each read once. Vanilla's table only knows ids below 256 (anything above is a mod's).
        Slot[] byLegacy = new Slot[4096 * 16];
        for (int cell = 0; cell < volume; cell++) {
            int id = ids[cell] & 0xFF;
            if (add != null && (cell >> 1) < add.length) {
                int nibble = (cell & 1) == 0 ? (add[cell >> 1] >> 4) & 0xF : add[cell >> 1] & 0xF;
                id |= nibble << 8;
            }
            if (id == 0) continue;
            int key = id << 4 | (meta[cell] & 0xF);
            if (byLegacy[key] == null) {
                if (id < 256) {
                    byLegacy[key] = out.slot((CompoundTag) BlockStateData.getTag(key).getValue());
                } else {
                    String name = "legacy id " + id;
                    Block stand = replacements.get(name);
                    byLegacy[key] = new Slot(out.indexOf(stand == null ? null : stand.defaultBlockState()), out.missing(name));
                }
            }
            short merged = byLegacy[key].use();
            int x = cell % sx, rest = cell / sx;
            if (merged < 0) out.empty(byLegacy[key], x, rest / sz, rest % sz);
            else out.cells.set(x, rest / sz, rest % sz, merged);
        }
        return out.finish(MCEDIT);
    }
}
