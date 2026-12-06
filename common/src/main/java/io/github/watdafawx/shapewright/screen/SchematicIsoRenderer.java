package io.github.watdafawx.shapewright.screen;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Software isometric voxel renderer for {@code .schem}, {@code .litematic} and vanilla {@code .nbt}
 * schematics, ported from {@code web/scripts/schematicThumbLib.mjs}. Runs purely on CPU (safe on
 * background threads, no OpenGL context required) and automatically downsamples huge builds into a
 * compact {@code <= 128^3} grid so even multi-million-block schematics render quickly with bounded RAM.
 */
final class SchematicIsoRenderer {

    /** Maximum voxel grid dimension along any axis (128^3 * 2B = 4 MB max). */
    private static final int MAX_GRID = 128;
    private static final long MAX_NBT_BYTES = 256L * 1024 * 1024;

    private static final Set<String> AIR = Set.of(
            "minecraft:air", "minecraft:cave_air", "minecraft:void_air",
            "minecraft:structure_void", "minecraft:__reserved__");

    private static final float SHADE_TOP = 1.0f;
    private static final float SHADE_LEFT = 0.74f;
    private static final float SHADE_RIGHT = 0.52f;
    private static final double ISO_K = 0.8660254; // cos(30 deg)

    private record ColorRule(Pattern pattern, int rgb) {}

    // First matching keyword wins (same order and palette as web/scripts/schematicThumbLib.mjs).
    private static final List<ColorRule> COLOR_RULES = List.of(
            rule("glass_pane|glass", 0xaed8e6),
            rule("water", 0x3a62d8),
            rule("lava|magma", 0xe0661c),
            rule("ice", 0x9cc4f2),
            rule("snow", 0xf4f8f8),
            rule("cherry", 0xe8b0c0),
            rule("mangrove", 0x8a3c3a),
            rule("crimson", 0x7a2c48),
            rule("warped", 0x2a7b78),
            rule("bamboo", 0xc8b040),
            rule("dark_oak", 0x45301a),
            rule("spruce", 0x6b4a2b),
            rule("birch", 0xd2c28a),
            rule("jungle", 0xa07048),
            rule("acacia", 0xb65f35),
            rule("oak|wood|plank|log|barrel|chest|bookshelf|stem|hyphae", 0xa57e4c),
            rule("leaves|azalea|vine|moss|fern|bush", 0x3d7a2c),
            rule("grass|clover", 0x5d9a3a),
            rule("lily|cactus|melon|slime", 0x59a24a),
            rule("pumpkin|orange|copper|honey", 0xd8812e),
            rule("sand|smooth_sandstone|sandstone|end_stone", 0xdccb8c),
            rule("red_sand|terracotta|clay|brick", 0xa4573d),
            rule("mud", 0x4e3d33),
            rule("dirt|podzol|farmland|path|coarse", 0x7a5535),
            rule("deepslate|blackstone|obsidian|basalt|coal|netherite|black|soul|bedrock", 0x2d2d33),
            rule("nether|crimson_nylium|red_nether", 0x6a2a2a),
            rule("prismarine|cyan|diamond|lapis", 0x2c9bb0),
            rule("blue", 0x3a56b8),
            rule("purple|amethyst|magenta|violet", 0x8a46b0),
            rule("pink", 0xe08bb5),
            rule("lime", 0x7acb2e),
            rule("yellow|gold|glowstone|lantern|torch|shroomlight|sea_lantern", 0xe8c840),
            rule("green|emerald", 0x3f7b30),
            rule("red|redstone|tnt", 0xb03030),
            rule("brown|rooted|dripstone", 0x6e4a2e),
            rule("quartz|white|calcite|wool|concrete_powder|iron|bone|diorite", 0xe6e6e6),
            rule("light_gray|gray|grey|andesite|stone|cobble|tuff|gravel|smooth|polished|cut|chiseled|slab|stair|wall|fence|door|trapdoor|button|plate|rail|lever", 0x8f8f8f)
    );
    private static final Pattern TRANSLUCENT = Pattern.compile("glass|water|ice");

    /** Packed block appearance: bits 0..23 = 0xRRGGBB, bit 24 = translucent (1) vs opaque (0). */
    private static final Map<String, Integer> COLOR_CACHE = new ConcurrentHashMap<>();

    private SchematicIsoRenderer() {}

    private static ColorRule rule(String regex, int rgb) {
        return new ColorRule(Pattern.compile(regex), rgb);
    }

    /** Compact palette-indexed voxel grid ready for isometric rendering. */
    static final class Grid {
        final int sx, sy, sz;
        final short[] voxels;
        final byte[] kinds;  // 0 = empty, 1 = opaque, 2 = translucent
        final int[] rgb;     // 0xRRGGBB per palette index

        Grid(int sx, int sy, int sz, short[] voxels, byte[] kinds, int[] rgb) {
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
            this.voxels = voxels;
            this.kinds = kinds;
            this.rgb = rgb;
        }
    }

    /** Deduplicated color palette built while reading a schematic (index 0 is always empty). */
    private static final class ColorPalette {
        private final Map<Integer, Short> byAppearance = new HashMap<>();
        private final List<Byte> kinds = new ArrayList<>();
        private final List<Integer> rgbs = new ArrayList<>();

        ColorPalette() {
            kinds.add((byte) 0);
            rgbs.add(0);
        }

        short indexOf(String blockState) {
            if (blockState == null || isAir(blockState)) return 0;
            int packed = blockAppearance(blockState);
            Short existing = byAppearance.get(packed);
            if (existing != null) return existing;
            if (kinds.size() >= Short.MAX_VALUE) return 1;
            short id = (short) kinds.size();
            kinds.add((byte) ((packed >>> 24) != 0 ? 2 : 1));
            rgbs.add(packed & 0xFFFFFF);
            byAppearance.put(packed, id);
            return id;
        }

        byte[] kindsArray() {
            byte[] a = new byte[kinds.size()];
            for (int i = 0; i < a.length; i++) a[i] = kinds.get(i);
            return a;
        }

        int[] rgbArray() {
            int[] a = new int[rgbs.size()];
            for (int i = 0; i < a.length; i++) a[i] = rgbs.get(i);
            return a;
        }
    }

    /** Renders a schematic file to an ARGB {@link BufferedImage} of {@code width x height}, or {@code null} if empty. */
    static BufferedImage render(Path file, int width, int height) throws IOException {
        Grid grid = readGrid(file);
        if (grid == null) return null;
        return renderGrid(grid, width, height);
    }

    /** Reads {@code .schem}, {@code .litematic} or {@code .nbt} into a bounded {@link Grid}. */
    static Grid readGrid(Path file) throws IOException {
        CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.create(MAX_NBT_BYTES));
        String lower = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (lower.endsWith(".nbt")) return readStructure(root);
        if (lower.endsWith(".litematic")) return readLitematic(root);
        return readSponge(root);
    }

    private static int strideFor(int sx, int sy, int sz) {
        int max = Math.max(sx, Math.max(sy, sz));
        return Math.max(1, (max + MAX_GRID - 1) / MAX_GRID);
    }

    /** Writes a voxel into a (possibly strided) grid, preferring opaque over translucent/empty. */
    private static void putVoxel(short[] voxels, byte[] kinds, int idx, short id) {
        if (id == 0) return;
        short cur = voxels[idx];
        if (cur == 0 || (kinds[cur] == 2 && kinds[id] == 1)) {
            voxels[idx] = id;
        }
    }

    private static Grid readSponge(CompoundTag root) {
        if (root.contains("Schematic", Tag.TAG_COMPOUND)) root = root.getCompound("Schematic");
        int width = root.getShort("Width") & 0xFFFF;
        int height = root.getShort("Height") & 0xFFFF;
        int length = root.getShort("Length") & 0xFFFF;
        if (width <= 0 || height <= 0 || length <= 0) return null;

        CompoundTag blocks = root.contains("Blocks", Tag.TAG_COMPOUND) ? root.getCompound("Blocks") : root;
        CompoundTag paletteTag = blocks.getCompound("Palette");
        byte[] data = blocks.contains("Data") ? blocks.getByteArray("Data") : blocks.getByteArray("BlockData");
        if (data.length == 0) return null;

        ColorPalette cp = new ColorPalette();
        int maxPalette = 0;
        for (String key : paletteTag.getAllKeys()) {
            int p = paletteTag.getInt(key);
            if (p > maxPalette) maxPalette = p;
        }
        short[] map = new short[Math.min(maxPalette + 1, 1_000_000)];
        for (String key : paletteTag.getAllKeys()) {
            int p = paletteTag.getInt(key);
            if (p >= 0 && p < map.length) map[p] = cp.indexOf(key);
        }
        byte[] kinds = cp.kindsArray();

        int stride = strideFor(width, height, length);
        int gx = (width + stride - 1) / stride;
        int gy = (height + stride - 1) / stride;
        int gz = (length + stride - 1) / stride;
        short[] voxels = new short[gx * gy * gz];
        int gLayer = gx * gz;
        long total = (long) width * height * length;
        int layer = width * length;

        int pos = 0;
        long index = 0;
        while (pos < data.length && index < total) {
            int value = 0, shift = 0, b;
            do {
                b = data[pos++];
                value |= (b & 0x7F) << shift;
                shift += 7;
            } while ((b & 0x80) != 0 && pos < data.length);

            short id = (value >= 0 && value < map.length) ? map[value] : 0;
            if (id != 0) {
                int y = (int) (index / layer);
                int rest = (int) (index % layer);
                int z = rest / width;
                int x = rest % width;
                if (stride == 1) {
                    voxels[x + gx * z + gLayer * y] = id;
                } else {
                    putVoxel(voxels, kinds, (x / stride) + gx * (z / stride) + gLayer * (y / stride), id);
                }
            }
            index++;
        }
        return new Grid(gx, gy, gz, voxels, kinds, cp.rgbArray());
    }

    private static Grid readStructure(CompoundTag root) {
        ListTag size = root.getList("size", Tag.TAG_INT);
        if (size.size() < 3) return null;
        int width = size.getInt(0), height = size.getInt(1), length = size.getInt(2);
        if (width <= 0 || height <= 0 || length <= 0) return null;

        ListTag paletteTag = root.contains("palette", Tag.TAG_LIST)
                ? root.getList("palette", Tag.TAG_COMPOUND)
                : root.getList("palettes", Tag.TAG_LIST).getList(0);
        ColorPalette cp = new ColorPalette();
        short[] map = new short[paletteTag.size()];
        for (int i = 0; i < paletteTag.size(); i++) {
            map[i] = cp.indexOf(paletteTag.getCompound(i).getString("Name"));
        }
        byte[] kinds = cp.kindsArray();

        int stride = strideFor(width, height, length);
        int gx = (width + stride - 1) / stride;
        int gy = (height + stride - 1) / stride;
        int gz = (length + stride - 1) / stride;
        short[] voxels = new short[gx * gy * gz];
        int gLayer = gx * gz;

        ListTag blocks = root.getList("blocks", Tag.TAG_COMPOUND);
        for (int i = 0; i < blocks.size(); i++) {
            CompoundTag block = blocks.getCompound(i);
            int p = block.getInt("state");
            short id = (p >= 0 && p < map.length) ? map[p] : 0;
            if (id == 0) continue;
            ListTag pos = block.getList("pos", Tag.TAG_INT);
            int x = pos.getInt(0), y = pos.getInt(1), z = pos.getInt(2);
            if (x < 0 || y < 0 || z < 0 || x >= width || y >= height || z >= length) continue;
            putVoxel(voxels, kinds, (x / stride) + gx * (z / stride) + gLayer * (y / stride), id);
        }
        return new Grid(gx, gy, gz, voxels, kinds, cp.rgbArray());
    }

    private static Grid readLitematic(CompoundTag root) {
        CompoundTag regions = root.getCompound("Regions");
        record Region(CompoundTag tag, int[] min, int[] size) {}
        List<Region> list = new ArrayList<>();
        for (String key : regions.getAllKeys()) {
            CompoundTag r = regions.getCompound(key);
            int[] pos = xyz(r.getCompound("Position")), signed = xyz(r.getCompound("Size"));
            int[] size = new int[3], min = new int[3];
            for (int a = 0; a < 3; a++) {
                size[a] = Math.abs(signed[a]);
                min[a] = pos[a] + Math.min(0, signed[a] + 1);
            }
            if (size[0] > 0 && size[1] > 0 && size[2] > 0) list.add(new Region(r, min, size));
        }
        if (list.isEmpty()) return null;

        int[] lo = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] hi = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (Region r : list) {
            for (int a = 0; a < 3; a++) {
                lo[a] = Math.min(lo[a], r.min[a]);
                hi[a] = Math.max(hi[a], r.min[a] + r.size[a]);
            }
        }
        int width = hi[0] - lo[0], height = hi[1] - lo[1], length = hi[2] - lo[2];
        if (width <= 0 || height <= 0 || length <= 0) return null;

        ColorPalette cp = new ColorPalette();
        List<short[]> maps = new ArrayList<>(list.size());
        for (Region r : list) {
            ListTag paletteTag = r.tag.getList("BlockStatePalette", Tag.TAG_COMPOUND);
            short[] map = new short[paletteTag.size()];
            for (int i = 0; i < paletteTag.size(); i++) {
                map[i] = cp.indexOf(paletteTag.getCompound(i).getString("Name"));
            }
            maps.add(map);
        }
        byte[] kinds = cp.kindsArray();

        int stride = strideFor(width, height, length);
        int gx = (width + stride - 1) / stride;
        int gy = (height + stride - 1) / stride;
        int gz = (length + stride - 1) / stride;
        short[] voxels = new short[gx * gy * gz];
        int gLayer = gx * gz;

        for (int ri = 0; ri < list.size(); ri++) {
            Region r = list.get(ri);
            short[] map = maps.get(ri);
            if (map.length == 0) continue;
            int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(map.length - 1));
            long mask = (1L << bits) - 1;
            long[] words = r.tag.getLongArray("BlockStates");
            long count = (long) r.size[0] * r.size[1] * r.size[2];
            if (words.length < (count * bits + 63) / 64) continue;

            int ox = r.min[0] - lo[0], oy = r.min[1] - lo[1], oz = r.min[2] - lo[2];
            long i = 0;
            for (int y = 0; y < r.size[1]; y++) {
                int gyPos = (oy + y) / stride;
                int yOff = gLayer * gyPos;
                for (int z = 0; z < r.size[2]; z++) {
                    int gzPos = (oz + z) / stride;
                    int yzOff = yOff + gx * gzPos;
                    for (int x = 0; x < r.size[0]; x++, i++) {
                        long bit = i * bits;
                        int word = (int) (bit >>> 6), shift = (int) (bit & 63);
                        long value = words[word] >>> shift;
                        if (shift + bits > 64) value |= words[word + 1] << (64 - shift);
                        int p = (int) (value & mask);
                        short id = p < map.length ? map[p] : 0;
                        if (id != 0) {
                            putVoxel(voxels, kinds, yzOff + (ox + x) / stride, id);
                        }
                    }
                }
            }
        }
        return new Grid(gx, gy, gz, voxels, kinds, cp.rgbArray());
    }

    private static int[] xyz(CompoundTag t) {
        return new int[]{t.getInt("x"), t.getInt("y"), t.getInt("z")};
    }

    // ---- isometric rasterizer -------------------------------------------------------------------

    static BufferedImage renderGrid(Grid grid, int width, int height) {
        int sx = grid.sx, sy = grid.sy, sz = grid.sz;
        short[] vox = grid.voxels;
        byte[] kinds = grid.kinds;
        int[] rgb = grid.rgb;
        int layer = sx * sz;

        int x0 = sx, x1 = -1, y0 = sy, y1 = -1, z0 = sz, z1 = -1;
        for (int y = 0, i = 0; y < sy; y++) {
            for (int z = 0; z < sz; z++) {
                for (int x = 0; x < sx; x++, i++) {
                    if (kinds[vox[i]] == 0) continue;
                    if (x < x0) x0 = x;
                    if (x > x1) x1 = x;
                    if (y < y0) y0 = y;
                    if (y > y1) y1 = y;
                    if (z < z0) z0 = z;
                    if (z > z1) z1 = z;
                }
            }
        }
        if (x1 < 0) return null;

        int bw = x1 - x0 + 1, bh = y1 - y0 + 1, bd = z1 - z0 + 1;
        int ss = 2;
        int W = width * ss, H = height * ss, pad = 4 * ss;
        double projW = (bw + bd) * ISO_K;
        double projH = (bw + bd) * 0.5 + bh;
        double s = Math.min((W - 2.0 * pad) / projW, (H - 2.0 * pad) / projH);
        double ox = W / 2.0 + ((bd - bw) * ISO_K * s) / 2.0;
        double oy = (H - projH * s) / 2.0 + bh * s;
        double ks = ISO_K * s;

        byte[] buf = new byte[W * H * 4];
        double[] px = new double[4], py = new double[4];

        for (int y = y0; y <= y1; y++) {
            int yOff = y * layer;
            int cy = y - y0;
            for (int z = z0; z <= z1; z++) {
                int yzOff = yOff + z * sx;
                int cz = z - z0;
                for (int x = x0; x <= x1; x++) {
                    short id = vox[yzOff + x];
                    byte k = kinds[id];
                    if (k == 0) continue;

                    byte top = (y + 1 < sy) ? kinds[vox[yzOff + layer + x]] : 0;
                    byte left = (z + 1 < sz) ? kinds[vox[yzOff + sx + x]] : 0;
                    byte right = (x + 1 < sx) ? kinds[vox[yzOff + x + 1]] : 0;

                    boolean dTop = k == 1 ? top != 1 : top == 0;
                    boolean dLeft = k == 1 ? left != 1 : left == 0;
                    boolean dRight = k == 1 ? right != 1 : right == 0;
                    if (!dTop && !dLeft && !dRight) continue;

                    int cx = x - x0;
                    int c = rgb[id];
                    int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
                    float a = k == 2 ? 0.5f : 1.0f;
                    float j = 1.0f + ((((x * 73856093) ^ (y * 19349663) ^ (z * 83492791)) & 7) / 100.0f) - 0.035f;

                    if (dLeft) {
                        px[0] = ox + (cx - (cz + 1)) * ks;
                        py[0] = oy + ((cx + cz + 1) * 0.5 - cy) * s;
                        px[1] = ox + ((cx + 1) - (cz + 1)) * ks;
                        py[1] = oy + ((cx + 1 + cz + 1) * 0.5 - cy) * s;
                        px[2] = px[1];
                        py[2] = oy + ((cx + 1 + cz + 1) * 0.5 - (cy + 1)) * s;
                        px[3] = px[0];
                        py[3] = oy + ((cx + cz + 1) * 0.5 - (cy + 1)) * s;
                        float f = SHADE_LEFT * j;
                        fillQuad(buf, W, H, px, py, clampByte(r * f), clampByte(g * f), clampByte(b * f), a);
                    }
                    if (dRight) {
                        px[0] = ox + ((cx + 1) - cz) * ks;
                        py[0] = oy + ((cx + 1 + cz) * 0.5 - cy) * s;
                        px[1] = ox + ((cx + 1) - (cz + 1)) * ks;
                        py[1] = oy + ((cx + 1 + cz + 1) * 0.5 - cy) * s;
                        px[2] = px[1];
                        py[2] = oy + ((cx + 1 + cz + 1) * 0.5 - (cy + 1)) * s;
                        px[3] = px[0];
                        py[3] = oy + ((cx + 1 + cz) * 0.5 - (cy + 1)) * s;
                        float f = SHADE_RIGHT * j;
                        fillQuad(buf, W, H, px, py, clampByte(r * f), clampByte(g * f), clampByte(b * f), a);
                    }
                    if (dTop) {
                        px[0] = ox + (cx - cz) * ks;
                        py[0] = oy + ((cx + cz) * 0.5 - (cy + 1)) * s;
                        px[1] = ox + ((cx + 1) - cz) * ks;
                        py[1] = oy + ((cx + 1 + cz) * 0.5 - (cy + 1)) * s;
                        px[2] = ox + ((cx + 1) - (cz + 1)) * ks;
                        py[2] = oy + ((cx + 1 + cz + 1) * 0.5 - (cy + 1)) * s;
                        px[3] = ox + (cx - (cz + 1)) * ks;
                        py[3] = oy + ((cx + cz + 1) * 0.5 - (cy + 1)) * s;
                        float f = SHADE_TOP * j;
                        fillQuad(buf, W, H, px, py, clampByte(r * f), clampByte(g * f), clampByte(b * f), a);
                    }
                }
            }
        }
        return downscaleToImage(buf, W, H, ss);
    }

    private static int clampByte(float v) {
        return v <= 0 ? 0 : (v >= 255 ? 255 : (int) v);
    }

    private static void fillQuad(byte[] buf, int W, int H, double[] px, double[] py, int r, int g, int b, float a) {
        double minY = Math.min(Math.min(py[0], py[1]), Math.min(py[2], py[3]));
        double maxY = Math.max(Math.max(py[0], py[1]), Math.max(py[2], py[3]));
        int y0 = Math.max(0, (int) Math.ceil(minY - 0.5));
        int y1 = Math.min(H - 1, (int) Math.floor(maxY - 0.5));
        boolean opaque = a >= 1.0f;
        byte br = (byte) r, bg = (byte) g, bb = (byte) b;
        for (int y = y0; y <= y1; y++) {
            double yc = y + 0.5;
            double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < 4; i++) {
                int j = (i + 1) & 3;
                double ay = py[i], by = py[j];
                if ((ay <= yc && by > yc) || (by <= yc && ay > yc)) {
                    double x = px[i] + ((yc - ay) / (by - ay)) * (px[j] - px[i]);
                    if (x < lo) lo = x;
                    if (x > hi) hi = x;
                }
            }
            if (lo > hi) continue;
            int x0 = Math.max(0, (int) Math.round(lo));
            int rx1 = (int) Math.round(hi) - 1;
            int x1 = Math.min(W - 1, Math.max(x0, rx1));
            int row = y * W;
            for (int x = x0; x <= x1; x++) {
                int o = (row + x) << 2;
                if (opaque) {
                    buf[o] = br;
                    buf[o + 1] = bg;
                    buf[o + 2] = bb;
                    buf[o + 3] = (byte) 255;
                } else {
                    float da = (buf[o + 3] & 0xFF) / 255.0f;
                    float oa = a + da * (1.0f - a);
                    if (oa > 0) {
                        float k = da * (1.0f - a);
                        buf[o] = (byte) clampByte((r * a + (buf[o] & 0xFF) * k) / oa);
                        buf[o + 1] = (byte) clampByte((g * a + (buf[o + 1] & 0xFF) * k) / oa);
                        buf[o + 2] = (byte) clampByte((b * a + (buf[o + 2] & 0xFF) * k) / oa);
                        buf[o + 3] = (byte) clampByte(oa * 255.0f);
                    }
                }
            }
        }
    }

    private static BufferedImage downscaleToImage(byte[] src, int W, int H, int f) {
        int w = W / f, h = H / f, n = f * f;
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        int[] argb = ((DataBufferInt) out.getRaster().getDataBuffer()).getData();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int r = 0, g = 0, b = 0, a = 0;
                for (int j = 0; j < f; j++) {
                    int row = (y * f + j) * W;
                    for (int i = 0; i < f; i++) {
                        int o = (row + x * f + i) << 2;
                        int al = src[o + 3] & 0xFF;
                        r += (src[o] & 0xFF) * al;
                        g += (src[o + 1] & 0xFF) * al;
                        b += (src[o + 2] & 0xFF) * al;
                        a += al;
                    }
                }
                if (a > 0) {
                    argb[y * w + x] = ((a / n) << 24) | ((r / a) << 16) | ((g / a) << 8) | (b / a);
                }
            }
        }
        return out;
    }

    // ---- block colors ---------------------------------------------------------------------------

    private static boolean isAir(String state) {
        int br = state.indexOf('[');
        String id = (br >= 0 ? state.substring(0, br) : state).toLowerCase(Locale.ROOT);
        if (AIR.contains(id) || id.contains("__reserved__")) return true;
        return id.equals("air") || id.equals("cave_air") || id.equals("void_air");
    }

    static int blockAppearance(String state) {
        int br = state.indexOf('[');
        String id = br >= 0 ? state.substring(0, br) : state;
        int colon = id.indexOf(':');
        String name = (colon >= 0 ? id.substring(colon + 1) : id).toLowerCase(Locale.ROOT);
        return COLOR_CACHE.computeIfAbsent(name, n -> {
            int rgb = -1;
            for (ColorRule r : COLOR_RULES) {
                if (r.pattern.matcher(n).find()) {
                    rgb = r.rgb;
                    break;
                }
            }
            if (rgb < 0) {
                int h = 0x811c9dc5; // FNV-1a 32-bit
                for (int i = 0; i < n.length(); i++) {
                    h = (h ^ n.charAt(i)) * 16777619;
                }
                int rr = 90 + (h & 127), gg = 90 + ((h >>> 8) & 127), bb = 90 + ((h >>> 16) & 127);
                rgb = (rr << 16) | (gg << 8) | bb;
            }
            int trans = TRANSLUCENT.matcher(n).find() ? (1 << 24) : 0;
            return trans | rgb;
        });
    }
}
