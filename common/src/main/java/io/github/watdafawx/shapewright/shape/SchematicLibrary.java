package io.github.watdafawx.shapewright.shape;

import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import io.github.watdafawx.shapewright.compat.ae2.CableCompat;
import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.function.Supplier;

/**
 * Reads Sponge {@code .schem} files (WorldEdit's format, versions 2 and 3), vanilla structure
 * {@code .nbt} files (saved by structure blocks) and Litematica {@code .litematic} files as shapes.
 * Only the positions of non-air blocks are used; the player's held block is placed at each.
 * <p>
 * Client and server each read their own folders (relative to the game or server directory), so in
 * multiplayer a schematic must exist on both: the client for the preview, the server for placing.
 */
public final class SchematicLibrary {

    /** Where the export menu saves: the game's own folder, which Create and Litematica read too. */
    public static final Path EXPORT_FOLDER = Path.of("schematics");

    /** A name found in several folders means the file changed last; the earlier folder on a tie. */
    public static final List<Path> FOLDERS = List.of(
            Path.of("config", Constants.MOD_ID, "schematics"),
            EXPORT_FOLDER,
            Path.of("config", "worldedit", "schematics"),
            // Where structure blocks save on a server with the default world name
            Path.of("world", "generated", "minecraft", "structures"));

    private static final String SCHEM = ".schem", NBT = ".nbt", LITEMATIC = ".litematic";
    private static final Set<String> AIR = Set.of("minecraft:air", "minecraft:cave_air", "minecraft:void_air",
            "minecraft:structure_void",
            // some exported .schem files fill their box with this placeholder
            "minecraft:__reserved__");

    /** Biggest build that is read block by block; bigger files only get a coarse picture ({@link Oversize}). */
    public static final long MAX_BLOCKS = 2_000_000;
    /** Unpacked size a file may have; the biggest city builds are around 300 MB. */
    private static final long MAX_NBT_BYTES = 768L * 1024 * 1024;
    /** Cells of the grid a too-big build is shrunk into. */
    private static final long COARSE_VOXELS = 600_000;
    /** Blocks kept in memory across files before the least recently used one is dropped. */
    private static final long CACHE_BLOCKS = 4_000_000;

    /**
     * A build over {@link #MAX_BLOCKS}: it can be looked at but not built. Each voxel stands for a
     * {@code step}-sized cube of blocks (voxel times step is its offset, as in {@link #cells(String)}).
     */
    public record Oversize(long blocks, int width, int height, int length, int step, Map<Cell, String> voxels) {}

    /** A read file: each non-air block's offset and its block state as written in the file. */
    private static final class Loaded {
        final long modified;
        final Map<Cell, String> blocks;
        final List<Cell> cells;
        /** Set instead of the blocks when there are too many of them. */
        final Oversize oversize;
        /** The file could not be read (remembered so it is not read again on every call). */
        final boolean failed;
        Map<Cell, BlockState> states; // parsed on first use
        Map<Cell, String> unknown; // found on first use
        /** What a block needs its block entity for, by offset: see {@link SchematicLibrary#covers}. */
        Map<Cell, String> covers = Map.of();

        private Loaded(long modified, Map<Cell, String> blocks, Oversize oversize, boolean failed) {
            this.modified = modified;
            this.blocks = blocks;
            this.cells = List.copyOf(blocks.keySet());
            this.oversize = oversize;
            this.failed = failed;
        }

        Loaded(long modified, Map<Cell, String> blocks) {
            this(modified, blocks, null, false);
        }

        Loaded withCovers(Map<Cell, String> covers) {
            this.covers = covers;
            return this;
        }

        long weight() {
            return oversize != null ? oversize.voxels.size() : cells.size();
        }
    }

    /** Files by path and the jar's rooms by name, least recently used first. Guarded by itself. */
    private static final LinkedHashMap<Object, Loaded> cache = new LinkedHashMap<>(16, 0.75f, true);
    /** One lock per file or room, so reading a big one does not hold up the others. */
    private static final Map<Object, Object> fileLocks = new ConcurrentHashMap<>();
    /** Uploaded schematics, parsed: "player/name" → the upload they came from. */
    private static final Map<String, Loaded> uploadCache = new ConcurrentHashMap<>();

    /** On the server while handling a player's build: whose uploads to look in. */
    private static final ThreadLocal<UUID> scope = new ThreadLocal<>();

    /** Runs a player's build so schematic lookups see what that player uploaded. */
    public static void runAs(UUID player, Runnable build) {
        UUID before = scope.get();
        scope.set(player);
        try {
            build.run();
        } finally {
            scope.set(before);
        }
    }

    /** The schematic names a design uses (main shape and parts). */
    public static List<String> namesIn(ShapeParams p) {
        List<String> names = new ArrayList<>();
        if (p.type() == ShapeType.SCHEMATIC && !p.schematic().isEmpty()) names.add(p.schematic());
        for (ShapeParams.Part part : p.parts()) {
            ShapeParams s = part.shape();
            if (s.type() == ShapeType.SCHEMATIC && !s.schematic().isEmpty() && !names.contains(s.schematic())) names.add(s.schematic());
        }
        return names;
    }

    /**
     * Changes whenever the named schematic's content may have changed (upload fingerprint, or file
     * time); -1 when there is none.
     */
    public static long version(String name) {
        UUID player = scope.get();
        SchematicUploads.Upload upload = player == null ? null : SchematicUploads.get(player, name);
        if (upload != null) return upload.hash();
        if (ThemedRooms.has(name)) return 0; // shipped in the jar: never changes while the game runs
        Path file = find(name);
        if (file == null) return -1;
        try {
            return Files.getLastModifiedTime(file).toMillis();
        } catch (IOException e) {
            return -1;
        }
    }

    /** Drops a player's parsed uploads (they logged out). */
    static void forget(UUID player) {
        uploadCache.keySet().removeIf(key -> key.startsWith(player + "/"));
    }

    /** The schematic's blocks as written in the file (for sending to a server), or null (missing or too big). */
    public static Map<Cell, String> blocks(String name) {
        Loaded loaded = load(name);
        return loaded == null || loaded.oversize != null ? null : loaded.blocks;
    }

    /** The coarse picture of a schematic that is too big to build, or null. */
    public static Oversize oversize(String name) {
        Loaded loaded = load(name);
        return loaded == null ? null : loaded.oversize;
    }

    private SchematicLibrary() {}

    /**
     * Schematic names available locally, sorted: {@code .schem} files without their extension,
     * {@code .nbt} structure and {@code .litematic} files with it (so the kinds can share a name). Files in subfolders
     * are listed by their path below the library folder, with {@code /} between the parts
     * (e.g. {@code houses/cabin}).
     */
    public static List<String> list() {
        return entries().stream().map(Entry::name).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    /**
     * One schematic file of the library.
     *
     * @param name    the name to pick it by (see {@link #list()})
     * @param folder  the first folder of its path below the library folder ({@code houses} for
     *                {@code houses/wood/cabin}), empty for a file directly in a library folder
     * @param file    the file on disk
     * @param ext     {@code schem}, {@code nbt} or {@code litematic}
     * @param bytes   file size
     * @param preview a picture of the build next to the file (same base name, or the only folder
     *                picture when the file sits in its own subfolder), or null
     */
    public record Entry(String name, String folder, Path file, String ext, long bytes, Path preview) {}

    /** How deep the library looks below each library folder. */
    private static final int MAX_DEPTH = 8;
    /** After this long the listing is walked again, in the background so screens never wait for it. */
    private static final long LIST_TTL_MS = 5_000;
    private static final List<String> IMAGES = List.of(".png", ".jpg", ".jpeg");
    /** Create's server-side copy of an upload, {@code schematics/uploaded/<player>/<name>.nbt}. */
    private static final java.util.regex.Pattern CREATE_UPLOAD = java.util.regex.Pattern.compile("uploaded/[^/]+/[^/]+\\.nbt");
    /** Folder at a library root holding pre-rendered thumbnails (never walked as schematics). */
    private static final String THUMBS_DIR = "thumbs";
    private static final java.util.regex.Pattern COVER_NAME =
            java.util.regex.Pattern.compile("^(cover|preview|thumb|thumbnail|main|banner)", java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern NON_ALNUM = java.util.regex.Pattern.compile("[^a-z0-9]+");
    private static final java.util.regex.Pattern FORMAT_WORDS =
            java.util.regex.Pattern.compile("litematica|worldedit|schematic|schem|litematic", java.util.regex.Pattern.CASE_INSENSITIVE);

    private static volatile List<Path> extraFolders = List.of();
    private static List<Entry> listed;
    private static long listedAt;
    private static boolean rescanning;
    /** Counts {@link #refresh()}es, so a background walk started before one is thrown away. */
    private static int generation;

    /**
     * Extra library folders (client config), after {@link #FOLDERS}. Absolute, or relative
     * to the game directory.
     */
    public static synchronized void setExtraFolders(List<Path> folders) {
        extraFolders = List.copyOf(folders);
        refresh();
    }

    /** {@link #FOLDERS} followed by the extra folders. */
    public static List<Path> folders() {
        List<Path> extra = extraFolders;
        if (extra.isEmpty()) return FOLDERS;
        List<Path> all = new ArrayList<>(FOLDERS);
        all.addAll(extra);
        return all;
    }

    /** Forget the cached listing (a file was written, or the player asked to reload). */
    public static synchronized void refresh() {
        listed = null;
        generation++;
    }

    /** Reads the library listing in the background, so the first screen that needs it need not wait. */
    public static void prewarm() {
        CompletableFuture.runAsync(SchematicLibrary::entries);
    }

    /**
     * Every schematic of the library, a name found in several folders once (the file changed last);
     * Create's upload copies are left out. Sorted by folder
     * (files directly in a library folder last), then name. Cached: only the first call (and the
     * first after {@link #refresh()}) waits for the disk; an old listing is returned as it is while
     * a new one is read in the background.
     */
    public static synchronized List<Entry> entries() {
        if (listed == null) {
            listed = entriesIn(folders());
            listedAt = System.currentTimeMillis();
        } else if (!rescanning && System.currentTimeMillis() - listedAt > LIST_TTL_MS) {
            rescanning = true;
            int started = generation;
            List<Path> folders = folders();
            CompletableFuture.supplyAsync(() -> entriesIn(folders))
                    .whenComplete((result, error) -> rescanned(started, result, error));
        }
        return listed;
    }

    private static synchronized void rescanned(int started, List<Entry> result, Throwable error) {
        rescanning = false;
        listedAt = System.currentTimeMillis();
        if (error != null) Constants.LOG.warn("[Shapewright] Cannot list schematics", error);
        else if (started == generation) listed = result;
    }

    static List<String> listIn(List<Path> folders) {
        return entriesIn(folders).stream().map(Entry::name).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    static List<Entry> entriesIn(List<Path> folders) {
        Map<String, Entry> byName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Map<String, FileTime> changed = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Path folder : folders) {
            if (!Files.isDirectory(folder)) continue;
            Path thumbsRoot = folder.resolve(THUMBS_DIR);
            Map<String, Path> renderedThumbs = listRenderedThumbs(thumbsRoot);
            Map<Path, BasicFileAttributes> found = new LinkedHashMap<>();
            boolean createFolder = String.valueOf(folder.getFileName()).equalsIgnoreCase("schematics");
            Map<Path, List<Path>> images = new HashMap<>(); // folder -> its pictures
            walk(folder, found, images);
            images.values().forEach(pictures -> pictures.sort(
                    (a, b) -> compareNatural(a.getFileName().toString(), b.getFileName().toString())));
            found.forEach((f, attrs) -> {
                String n = folder.relativize(f).toString().replace('\\', '/');
                if (!validName(n)) return;
                String lower = n.toLowerCase(Locale.ROOT);
                if (lower.startsWith(THUMBS_DIR + "/")) return;
                // The original is already listed; the copy stays loadable by its full name
                if (createFolder && CREATE_UPLOAD.matcher(lower).matches()) return;
                String name, ext;
                if (lower.endsWith(SCHEM)) { name = n.substring(0, n.length() - SCHEM.length()); ext = "schem"; }
                else if (lower.endsWith(NBT)) { name = n; ext = "nbt"; }
                else if (lower.endsWith(LITEMATIC)) { name = n; ext = "litematic"; }
                else return;
                FileTime other = changed.get(name);
                if (other != null && attrs.lastModifiedTime().compareTo(other) <= 0) return;
                changed.put(name, attrs.lastModifiedTime());
                int slash = n.indexOf('/');
                Path preview = previewOf(f, !f.getParent().equals(folder), images.getOrDefault(f.getParent(), List.of()));
                if (preview == null && !renderedThumbs.isEmpty()) {
                    preview = renderedThumbs.get(makeWebId(n));
                }
                byName.put(name, new Entry(name, slash < 0 ? "" : n.substring(0, slash), f, ext, attrs.size(), preview));
            });
        }
        List<Entry> out = new ArrayList<>(byName.values());
        // Duplicate formats of the same build (e.g. Bloodmoon.schem + Bloodmoon.litematic, or
        // WorldEdit_* + Litematica_*) share a preview/rendered thumb when only one format has one.
        Map<String, Path> siblingPreviews = new HashMap<>();
        for (Entry e : out) {
            if (e.preview() != null && "schem".equals(e.ext())) siblingPreviews.putIfAbsent(dupeKey(e), e.preview());
        }
        for (Entry e : out) {
            if (e.preview() != null) siblingPreviews.putIfAbsent(dupeKey(e), e.preview());
        }
        if (!siblingPreviews.isEmpty()) {
            for (int i = 0; i < out.size(); i++) {
                Entry e = out.get(i);
                if (e.preview() == null) {
                    Path shared = siblingPreviews.get(dupeKey(e));
                    if (shared != null) {
                        out.set(i, new Entry(e.name(), e.folder(), e.file(), e.ext(), e.bytes(), shared));
                    }
                }
            }
        }
        out.sort(Comparator.comparing((Entry e) -> e.folder().isEmpty())
                .thenComparing(Entry::folder, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Entry::name, String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(out);
    }

    /**
     * Collects the schematic files and pictures below a library folder. One walk using the attributes
     * the directory listing already gives, instead of asking the disk again about every file.
     */
    private static void walk(Path folder, Map<Path, BasicFileAttributes> schematics, Map<Path, List<Path>> images) {
        try {
            Files.walkFileTree(folder, Set.of(), MAX_DEPTH, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    if (attrs.isSymbolicLink()) attrs = Files.readAttributes(file, BasicFileAttributes.class);
                    if (!attrs.isRegularFile()) return FileVisitResult.CONTINUE;
                    String l = file.getFileName().toString().toLowerCase(Locale.ROOT);
                    if (IMAGES.stream().anyMatch(l::endsWith)) {
                        images.computeIfAbsent(file.getParent(), d -> new ArrayList<>()).add(file);
                    } else if (l.endsWith(SCHEM) || l.endsWith(NBT) || l.endsWith(LITEMATIC)) {
                        schematics.put(file, attrs);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException e) {
                    Constants.LOG.warn("[Shapewright] Cannot list {}: {}", file, e.toString());
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            Constants.LOG.warn("[Shapewright] Cannot list schematics in {}", folder, e);
        }
    }

    /** Same-build key across formats, matching {@code web/scripts/schematicIndexLib.mjs#dupeKey}. */
    private static String dupeKey(Entry e) {
        String name = e.name();
        int slash = name.lastIndexOf('/');
        String dir = slash < 0 ? "" : name.substring(0, slash).toLowerCase(Locale.ROOT);
        String leaf = stripExt(e.file().getFileName().toString());
        return dir + "/" + squash(FORMAT_WORDS.matcher(leaf).replaceAll(" "));
    }

    /** Pre-rendered {@code thumbs/<id>.png} files at a library root, keyed by id (lowercase). */
    private static Map<String, Path> listRenderedThumbs(Path thumbsRoot) {
        if (!Files.isDirectory(thumbsRoot)) return Map.of();
        Map<String, Path> out = new HashMap<>();
        try (Stream<Path> s = Files.list(thumbsRoot)) {
            s.forEach(p -> {
                String fn = p.getFileName().toString();
                String lower = fn.toLowerCase(Locale.ROOT);
                if (lower.endsWith(".png")) out.put(lower.substring(0, lower.length() - 4), p);
            });
        } catch (IOException | java.io.UncheckedIOException ignored) {}
        return out;
    }

    /**
     * Matches {@code web/scripts/schematicIndexLib.mjs#makeId(rel)} so pre-rendered
     * {@code thumbs/<id>.png} files are found identically on web and mod sides.
     */
    static String makeWebId(String rel) {
        int hsh = 5381;
        for (int i = 0; i < rel.length(); i++) hsh = (hsh * 33) ^ rel.charAt(i);
        String lower = rel.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        int slash = lower.lastIndexOf('/');
        String noExt = dot > slash ? lower.substring(0, dot) : lower;
        String slug = NON_ALNUM.matcher(noExt).replaceAll("-");
        int start = 0, end = slug.length();
        while (start < end && slug.charAt(start) == '-') start++;
        while (end > start && slug.charAt(end - 1) == '-') end--;
        slug = slug.substring(start, Math.min(end, start + 60));
        return slug + "-" + Integer.toUnsignedString(hsh, 36);
    }

    /**
     * Best preview picture next to {@code file}, matching the web editor's {@code pickPreview}:
     * squashed base-name match first; in a subfolder, falls back to cover/preview/thumb/main/banner
     * and then the first natural-sorted picture in the folder.
     */
    private static Path previewOf(Path file, boolean inSubfolder, List<Path> pictures) {
        if (pictures.isEmpty()) return null;
        String fileName = file.getFileName().toString();
        String want = squash(stripExt(fileName));
        if (!want.isEmpty()) {
            for (Path pic : pictures) {
                if (squash(stripExt(pic.getFileName().toString())).equals(want)) return pic;
            }
        }
        if (!inSubfolder) return null;
        for (Path pic : pictures) {
            if (COVER_NAME.matcher(pic.getFileName().toString()).find()) return pic;
        }
        return pictures.getFirst();
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(0, dot) : name;
    }

    private static String squash(String s) {
        return NON_ALNUM.matcher(s.toLowerCase(Locale.ROOT)).replaceAll("");
    }

    /** Case-insensitive natural filename comparator (matches JS {@code localeCompare(..., { numeric: true })}). */
    private static int compareNatural(String a, String b) {
        int ia = 0, ib = 0, la = a.length(), lb = b.length();
        while (ia < la && ib < lb) {
            char ca = a.charAt(ia), cb = b.charAt(ib);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int sa = ia, sb = ib;
                while (ia < la && Character.isDigit(a.charAt(ia))) ia++;
                while (ib < lb && Character.isDigit(b.charAt(ib))) ib++;
                // Skip leading zeros for numeric magnitude comparison
                int za = sa, zb = sb;
                while (za < ia - 1 && a.charAt(za) == '0') za++;
                while (zb < ib - 1 && b.charAt(zb) == '0') zb++;
                int lenCmp = Integer.compare(ia - za, ib - zb);
                if (lenCmp != 0) return lenCmp;
                for (int k = 0; k < ia - za; k++) {
                    int d = Character.compare(a.charAt(za + k), b.charAt(zb + k));
                    if (d != 0) return d;
                }
            } else {
                int c = Character.compare(Character.toLowerCase(ca), Character.toLowerCase(cb));
                if (c != 0) return c;
                ia++;
                ib++;
            }
        }
        return Integer.compare(la - ia, lb - ib);
    }

    /**
     * Block offsets of the named schematic: x/z centered on its footprint, y = 0 at its bottom,
     * sorted bottom layer first. Empty when the file is missing or unreadable.
     * The size limit is applied by {@link ShapeGenerator}.
     */
    public static List<Cell> cells(String name) {
        return cells(name, Integer.MAX_VALUE);
    }

    /** Like {@link #cells(String)}, dropping blocks further than {@code maxAxis} from the anchor along any axis. */
    public static List<Cell> cells(String name, int maxAxis) {
        Loaded loaded = load(name);
        if (loaded == null) return List.of();
        int half = (maxAxis - 1) / 2;
        return loaded.cells.stream()
                .filter(c -> Math.abs(c.x()) <= half && c.y() < maxAxis && Math.abs(c.z()) <= half)
                .toList();
    }

    /**
     * The blocks the schematic was saved with, by offset (same offsets as {@link #cells(String)}).
     * Blocks from mods that are not installed are left out. Empty when the file is missing.
     */
    public static Map<Cell, BlockState> states(String name) {
        Loaded loaded = load(name);
        if (loaded == null) return Map.of();
        synchronized (loaded) {
            // Not Map.copyOf: its probing table is quadratic on neighbouring Cell hashes (seconds for big builds)
            if (loaded.states == null) loaded.states = Collections.unmodifiableMap(parseStates(loaded.blocks));
            return loaded.states;
        }
    }

    /**
     * What the Framed Blocks of the schematic are covered with (block ids) and which cable its AE2 cables are (item ids),
     * by offset. Only Sponge files keep it.
     */
    public static Map<Cell, String> covers(String name) {
        Loaded loaded = load(name);
        return loaded == null ? Map.of() : loaded.covers;
    }

    /**
     * The covers of the Framed Blocks a Sponge schematic holds ({@code camo.state.Name} of their block entities) and its
     * AE2 cables ({@code cable.id}). The data sits in the list itself (version 2) or under "Data" (version 3).
     */
    static Map<Cell, String> coversIn(CompoundTag root) {
        if (root.contains("Schematic", Tag.TAG_COMPOUND)) root = root.getCompound("Schematic");
        CompoundTag blocks = root.contains("Blocks", Tag.TAG_COMPOUND) ? root.getCompound("Blocks") : root;
        ListTag list = blocks.getList("BlockEntities", Tag.TAG_COMPOUND);
        int offsetX = (root.getShort("Width") & 0xFFFF) / 2, offsetZ = (root.getShort("Length") & 0xFFFF) / 2;
        Map<Cell, String> out = new HashMap<>();
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompound(i);
            String kind = entry.getString("Id");
            boolean cable = kind.equals("ae2:cable_bus");
            if (!cable && !kind.startsWith("framedblocks:")) continue;
            CompoundTag data = entry.contains("Data", Tag.TAG_COMPOUND) ? entry.getCompound("Data") : entry;
            String cover = cable ? CableCompat.cableIn(data) : data.getCompound("camo").getCompound("state").getString("Name");
            int[] pos = entry.getIntArray("Pos");
            if (pos.length == 3 && cover != null && !cover.isEmpty()) out.put(new Cell(pos[0] - offsetX, pos[1], pos[2] - offsetZ), cover);
        }
        return out;
    }

    /**
     * The blocks of the schematic this game doesn't have (a mod that is not installed, a newer Minecraft), as written
     * in the file, by offset.
     */
    public static Map<Cell, String> unknown(String name) {
        Loaded loaded = load(name);
        if (loaded == null) return Map.of();
        synchronized (loaded) {
            if (loaded.unknown == null) loaded.unknown = Collections.unmodifiableMap(unknownIn(loaded.blocks));
            return loaded.unknown;
        }
    }

    /** The entries of {@code blocks} naming a block that is not registered. */
    public static Map<Cell, String> unknownIn(Map<Cell, String> blocks) {
        Map<String, Boolean> known = new HashMap<>();
        Map<Cell, String> out = new HashMap<>();
        for (var e : blocks.entrySet()) {
            if (!known.computeIfAbsent(e.getValue(), written -> {
                ResourceLocation id = ResourceLocation.tryParse(blockId(written));
                return id != null && BuiltInRegistries.BLOCK.containsKey(id);
            })) out.put(e.getKey(), e.getValue());
        }
        return out;
    }

    /** "mod:block[key=value]" → "mod:block" (with "minecraft:" added when the file left it out). */
    static String blockId(String written) {
        int bracket = written.indexOf('[');
        String id = bracket < 0 ? written : written.substring(0, bracket);
        return id.indexOf(':') < 0 ? "minecraft:" + id : id;
    }

    /** Parses written block states, leaving out blocks from mods that are not installed. */
    public static Map<Cell, BlockState> parseStates(Map<Cell, String> blocks) {
        Map<String, BlockState> parsed = new HashMap<>();
        Map<Cell, BlockState> states = new HashMap<>();
        for (var e : blocks.entrySet()) {
            BlockState state = parsed.computeIfAbsent(e.getValue(), SchematicLibrary::parse);
            if (state != null) states.put(e.getKey(), state);
        }
        return states;
    }

    private static BlockState parse(String state) {
        try {
            return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), state, false).blockState();
        } catch (Exception e) {
            return null; // block from a mod that is not installed, or a typo in the file
        }
    }

    private static Loaded load(String name) {
        // A player's upload is what their client previewed, so it wins over a server file of the same name
        UUID player = scope.get();
        SchematicUploads.Upload upload = player == null ? null : SchematicUploads.get(player, name);
        if (upload != null) {
            String key = player + "/" + name;
            Loaded loaded = uploadCache.get(key);
            if (loaded == null || loaded.modified != upload.hash()) {
                loaded = new Loaded(upload.hash(), upload.blocks());
                uploadCache.put(key, loaded);
            }
            return loaded;
        }
        if (ThemedRooms.has(name)) {
            Loaded loaded = loadOnce(name, 0, () -> readThemed(name));
            return loaded.failed ? null : loaded;
        }
        Path file = find(name);
        if (file == null) return null;
        long modified;
        try {
            modified = Files.getLastModifiedTime(file).toMillis();
        } catch (IOException e) {
            Constants.LOG.warn("[Shapewright] Cannot read schematic {}", file, e);
            return null;
        }
        Loaded loaded = loadOnce(file, modified, () -> readLoaded(file, modified, MAX_BLOCKS));
        return loaded.failed ? null : loaded;
    }

    private static Loaded loadOnce(Object key, long modified, Supplier<Loaded> read) {
        Loaded loaded = cached(key, modified);
        if (loaded != null) return loaded;
        synchronized (fileLocks.computeIfAbsent(key, k -> new Object())) {
            loaded = cached(key, modified); // another thread may have read it while we waited
            if (loaded == null) {
                loaded = read.get();
                remember(key, loaded);
            }
            return loaded;
        }
    }

    private static Loaded readThemed(String name) {
        try (InputStream in = ThemedRooms.open(name)) {
            CompoundTag root = NbtIo.readCompressed(in, NbtAccounter.create(MAX_NBT_BYTES));
            return new Loaded(0, sponge(root).blocks()).withCovers(coversIn(root));
        } catch (IOException | RuntimeException e) {
            Constants.LOG.warn("[Shapewright] Cannot read themed room {}", name, e);
            return new Loaded(0, Map.of(), null, true);
        }
    }

    private static Loaded cached(Object key, long modified) {
        synchronized (cache) {
            Loaded loaded = cache.get(key);
            return loaded != null && loaded.modified == modified ? loaded : null;
        }
    }

    private static void remember(Object key, Loaded loaded) {
        synchronized (cache) {
            cache.put(key, loaded);
            long total = 0;
            for (Loaded l : cache.values()) total += l.weight();
            for (Iterator<Map.Entry<Object, Loaded>> oldest = cache.entrySet().iterator(); total > CACHE_BLOCKS && oldest.hasNext(); ) {
                var entry = oldest.next();
                if (entry.getValue() == loaded) continue;
                total -= entry.getValue().weight();
                oldest.remove();
            }
        }
    }

    /** The coarse picture a file gets when more than {@code maxBlocks} blocks are too many, or null. */
    static Oversize readOversize(Path file, long maxBlocks) {
        return readLoaded(file, 0, maxBlocks).oversize;
    }

    private static Loaded readLoaded(Path file, long modified, long maxBlocks) {
        try {
            CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.create(MAX_NBT_BYTES));
            Source source = open(file, root);
            long[] count = {0};
            source.scan.accept((x, y, z, state) -> count[0]++);
            if (count[0] <= maxBlocks) return new Loaded(modified, source.blocks()).withCovers(coversIn(root));
            return new Loaded(modified, Map.of(), source.coarse(count[0], COARSE_VOXELS), false);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            Constants.LOG.warn("[Shapewright] Cannot read schematic {}", file, e);
            return new Loaded(modified, Map.of(), null, true);
        }
    }

    private static Path find(String name) {
        return findIn(folders(), name);
    }

    /**
     * Names come from the network: a relative path below a library folder with {@code /} between
     * the parts, never absolute, never a backslash, drive or {@code ..} part, never hidden parts.
     */
    static boolean validName(String name) {
        if (name.isEmpty() || name.length() > 255 || name.contains("\\") || name.contains(":")) return false;
        for (String part : name.split("/", -1)) {
            if (part.isEmpty() || part.startsWith(".")) return false;
        }
        return true;
    }

    static Path findIn(List<Path> folders, String name) {
        if (!validName(name)) return null;
        String lower = name.toLowerCase(Locale.ROOT);
        String fileName = lower.endsWith(NBT) || lower.endsWith(LITEMATIC) ? name : name + SCHEM;
        Path newest = null;
        FileTime changed = null;
        for (Path folder : folders) {
            Path root = folder.toAbsolutePath().normalize();
            Path file = root.resolve(fileName).normalize();
            if (!file.startsWith(root)) continue;
            try {
                BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
                if (!attrs.isRegularFile() || changed != null && attrs.lastModifiedTime().compareTo(changed) <= 0) continue;
                newest = file;
                changed = attrs.lastModifiedTime();
            } catch (IOException e) {
                // not in this folder
            }
        }
        return newest;
    }

    /** Every non-air block of a file, however many there are. */
    static Map<Cell, String> read(Path file) throws IOException {
        return open(file).blocks();
    }

    private interface Visitor {
        void block(int x, int y, int z, String state);
    }

    /**
     * An unpacked file: the size of its box and a walk over its non-air blocks, with x and z centered
     * on the box and y from its bottom.
     *
     * @param ordered whether the walk already goes bottom layer first
     */
    private record Source(int width, int height, int length, boolean ordered, Consumer<Visitor> scan) {

        Map<Cell, String> blocks() {
            if (ordered) {
                Map<Cell, String> cells = new LinkedHashMap<>();
                scan.accept((x, y, z, state) -> cells.put(new Cell(x, y, z), state));
                return cells;
            }
            List<Map.Entry<Cell, String>> found = new ArrayList<>();
            scan.accept((x, y, z, state) -> found.add(Map.entry(new Cell(x, y, z), state)));
            return bottomFirst(found);
        }

        /** The build shrunk until its box has at most {@code voxels} cells; a cell is filled when any block lands in it. */
        Oversize coarse(long count, long voxels) {
            int step = 2;
            while ((long) up(width, step) * up(height, step) * up(length, step) > voxels) step++;
            int s = step;
            int minX = Math.floorDiv(-(width / 2), s), minZ = Math.floorDiv(-(length / 2), s);
            int gx = Math.floorDiv(width - 1 - width / 2, s) - minX + 1;
            int gy = up(height, s);
            int gz = Math.floorDiv(length - 1 - length / 2, s) - minZ + 1;
            String[] grid = new String[gx * gy * gz];
            scan.accept((x, y, z, state) -> {
                int cx = Math.floorDiv(x, s) - minX, cy = Math.floorDiv(y, s), cz = Math.floorDiv(z, s) - minZ;
                if (cx >= 0 && cx < gx && cy >= 0 && cy < gy && cz >= 0 && cz < gz) grid[(cy * gz + cz) * gx + cx] = state;
            });
            Map<Cell, String> filled = new LinkedHashMap<>();
            for (int i = 0; i < grid.length; i++) {
                if (grid[i] != null) filled.put(new Cell(i % gx + minX, i / (gx * gz), i / gx % gz + minZ), grid[i]);
            }
            return new Oversize(count, width, height, length, s, filled);
        }

        private static int up(int size, int step) {
            return Math.max(1, (size + step - 1) / step);
        }
    }

    private static Source open(Path file) throws IOException {
        return open(file, NbtIo.readCompressed(file, NbtAccounter.create(MAX_NBT_BYTES)));
    }

    private static Source open(Path file, CompoundTag root) {
        String lower = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (lower.endsWith(NBT)) return structure(root);
        if (lower.endsWith(LITEMATIC)) return litematic(root);
        return sponge(root);
    }

    /** Sponge schematic, version 2 or 3. */
    private static Source sponge(CompoundTag root) {
        // Version 3 nests everything under "Schematic" and moves blocks into "Blocks"
        if (root.contains("Schematic", Tag.TAG_COMPOUND)) root = root.getCompound("Schematic");
        int width = root.getShort("Width") & 0xFFFF;
        int height = root.getShort("Height") & 0xFFFF;
        int length = root.getShort("Length") & 0xFFFF;
        CompoundTag blocks = root.contains("Blocks", Tag.TAG_COMPOUND) ? root.getCompound("Blocks") : root;
        CompoundTag palette = blocks.getCompound("Palette");
        byte[] data = blocks.contains("Data") ? blocks.getByteArray("Data") : blocks.getByteArray("BlockData");

        // Palette: block state string -> index
        Map<Integer, String> states = new HashMap<>();
        for (String key : palette.getAllKeys()) {
            String id = key.contains("[") ? key.substring(0, key.indexOf('[')) : key;
            if (!AIR.contains(id)) states.put(palette.getInt(key), key);
        }
        int max = states.keySet().stream().mapToInt(Integer::intValue).max().orElse(-1);
        String[] byIndex = new String[Math.min(max + 1, 1 << 20)];
        states.forEach((i, state) -> {
            if (i >= 0 && i < byIndex.length) byIndex[i] = state;
        });

        return new Source(width, height, length, true, visitor -> {
            long index = 0, total = (long) width * height * length, area = (long) width * length;
            int offsetX = width / 2, offsetZ = length / 2;
            for (int pos = 0; pos < data.length && index < total; index++) {
                // Palette indices are varints
                int value = 0, shift = 0, b;
                do {
                    b = data[pos++];
                    value |= (b & 0x7F) << shift;
                    shift += 7;
                } while ((b & 0x80) != 0 && pos < data.length);

                String state = value >= 0 && value < byIndex.length ? byIndex[value] : null;
                if (state != null) {
                    int rest = (int) (index % area);
                    visitor.block(rest % width - offsetX, (int) (index / area), rest / width - offsetZ, state);
                }
            }
        });
    }

    /** Vanilla structure file: a size, a block-state palette and a list of {pos, state} blocks. */
    private static Source structure(CompoundTag root) {
        ListTag size = root.getList("size", Tag.TAG_INT);
        int offsetX = size.getInt(0) / 2, offsetZ = size.getInt(2) / 2;
        // Structures with random variants (like shipwrecks) keep several palettes; use the first
        ListTag palette = root.contains("palette", Tag.TAG_LIST) ? root.getList("palette", Tag.TAG_COMPOUND)
                : root.getList("palettes", Tag.TAG_LIST).getList(0);
        // Palette entries are {Name, Properties{...}}; turn them into "name[key=value,...]" strings
        List<String> states = new ArrayList<>();
        for (int i = 0; i < palette.size(); i++) {
            states.add(stateOf(palette.getCompound(i)));
        }
        ListTag blocks = root.getList("blocks", Tag.TAG_COMPOUND);
        return new Source(size.getInt(0), size.getInt(1), size.getInt(2), false, visitor -> {
            for (int i = 0; i < blocks.size(); i++) {
                CompoundTag block = blocks.getCompound(i);
                int index = block.getInt("state");
                String state = index >= 0 && index < states.size() ? states.get(index) : null;
                if (state == null) continue;
                ListTag pos = block.getList("pos", Tag.TAG_INT);
                visitor.block(pos.getInt(0) - offsetX, pos.getInt(1), pos.getInt(2) - offsetZ, state);
            }
        });
    }

    /** A palette entry {Name, Properties{...}} as "name[key=value,...]"; null for air. */
    private static String stateOf(CompoundTag entry) {
        String name = entry.getString("Name");
        if (AIR.contains(name)) return null;
        CompoundTag props = entry.getCompound("Properties");
        if (props.isEmpty()) return name;
        StringJoiner joined = new StringJoiner(",", name + "[", "]");
        for (String key : props.getAllKeys()) joined.add(key + "=" + props.getString(key));
        return joined.toString();
    }

    private static Map<Cell, String> bottomFirst(List<Map.Entry<Cell, String>> found) {
        found.sort(Comparator.comparing((Map.Entry<Cell, String> e) -> e.getKey().y())
                .thenComparing(e -> e.getKey().z()).thenComparing(e -> e.getKey().x()));
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (var e : found) cells.put(e.getKey(), e.getValue());
        return cells;
    }

    /**
     * Litematica file: named regions, each with a position, a size (negative along an axis when
     * the region was drawn that way), a palette and its blocks packed into longs, x fastest, then
     * z, then y. Entries may span two longs.
     */
    private static Source litematic(CompoundTag root) {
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
            list.add(new Region(r, min, size));
        }
        if (list.isEmpty()) return new Source(0, 0, 0, true, visitor -> {});
        int[] lo = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] hi = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (Region r : list) {
            for (int a = 0; a < 3; a++) {
                lo[a] = Math.min(lo[a], r.min[a]);
                hi[a] = Math.max(hi[a], r.min[a] + r.size[a]);
            }
        }
        int offsetX = (hi[0] - lo[0]) / 2, offsetZ = (hi[2] - lo[2]) / 2;
        return new Source(hi[0] - lo[0], hi[1] - lo[1], hi[2] - lo[2], false, visitor -> {
            for (Region r : list) {
                ListTag palette = r.tag.getList("BlockStatePalette", Tag.TAG_COMPOUND);
                if (palette.isEmpty()) continue;
                String[] states = new String[palette.size()];
                for (int i = 0; i < states.length; i++) states[i] = stateOf(palette.getCompound(i));
                int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(palette.size() - 1));
                long mask = (1L << bits) - 1;
                long[] words = r.tag.getLongArray("BlockStates");
                long count = (long) r.size[0] * r.size[1] * r.size[2];
                if (words.length < (count * bits + 63) / 64) throw new IllegalArgumentException("truncated litematic region");
                long i = 0;
                for (int y = 0; y < r.size[1]; y++) {
                    for (int z = 0; z < r.size[2]; z++) {
                        for (int x = 0; x < r.size[0]; x++, i++) {
                            long bit = i * bits;
                            int word = (int) (bit >>> 6), shift = (int) (bit & 63);
                            long value = words[word] >>> shift;
                            if (shift + bits > 64) value |= words[word + 1] << (64 - shift);
                            int index = (int) (value & mask);
                            String state = index < states.length ? states[index] : null;
                            if (state == null) continue;
                            visitor.block(r.min[0] + x - lo[0] - offsetX, r.min[1] + y - lo[1],
                                    r.min[2] + z - lo[2] - offsetZ, state);
                        }
                    }
                }
            }
        });
    }

    private static int[] xyz(CompoundTag t) {
        return new int[]{t.getInt("x"), t.getInt("y"), t.getInt("z")};
    }
}
