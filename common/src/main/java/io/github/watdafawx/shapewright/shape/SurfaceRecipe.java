package io.github.watdafawx.shapewright.shape;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Everything the Surface Designer edits: the settings and seed of a floor, a wall and a ceiling, the five blocks with their
 * locks, and the cells painted by hand. {@link #generate()} turns it into a {@link Layout}; {@link #forEachPlacement} into
 * blocks. Pure data (no game classes), so it can be copied for undo, saved as JSON next to the schematic and unit tested.
 * <p>
 * Paint is kept per surface and measured from the design's middle (a wall's bottom middle), which is also where the schematic's
 * blocks are measured from. So it stays in place through a new size, style or palette; cells that end up outside the design are
 * kept and come back when it grows again ({@link #cropped}).
 */
public final class SurfaceRecipe {

    public enum Surface {
        FLOOR("floor"), WALL("wall"), CEILING("ceiling");

        public final String key;
        Surface(String key) { this.key = key; }
    }

    /** The four designs offered side by side, from calm to rich. */
    public enum Variant {
        QUIET("quiet"), FRAMED("framed"), PATTERNED("patterned"), ORNATE("ornate");

        public final String key;
        Variant(String key) { this.key = key; }
        public String getNameKey() { return "shapewright.surface_designer.variant." + key; }
    }

    public record Floor(FloorDesigner.Style style, FloorDesigner.ComposerConfig composer, FloorDesigner.Outline outline,
                        int width, int depth, int symmetry, int complexity, int seed, boolean border, boolean relief) {
        public Floor withStyle(FloorDesigner.Style v) { return new Floor(v, composer, outline, width, depth, symmetry, complexity, seed, border, relief); }
        public Floor withComposer(FloorDesigner.ComposerConfig v) { return new Floor(style, v, outline, width, depth, symmetry, complexity, seed, border, relief); }
        public Floor withOutline(FloorDesigner.Outline v) { return new Floor(style, composer, v, width, depth, symmetry, complexity, seed, border, relief); }
        public Floor withSize(int w, int d) { return new Floor(style, composer, outline, w, d, symmetry, complexity, seed, border, relief); }
        public Floor withSymmetry(int v) { return new Floor(style, composer, outline, width, depth, v, complexity, seed, border, relief); }
        public Floor withComplexity(int v) { return new Floor(style, composer, outline, width, depth, symmetry, v, seed, border, relief); }
        public Floor withSeed(int v) { return new Floor(style, composer, outline, width, depth, symmetry, complexity, v, border, relief); }
        public Floor withBorder(boolean v) { return new Floor(style, composer, outline, width, depth, symmetry, complexity, seed, v, relief); }
        public Floor withRelief(boolean v) { return new Floor(style, composer, outline, width, depth, symmetry, complexity, seed, border, v); }

        /** The generator's settings; a composed floor carries its layers. */
        public FloorDesigner.Config config() {
            return new FloorDesigner.Config(style, outline, width, depth, symmetry, complexity, seed, border)
                    .withComposer(style == FloorDesigner.Style.COMPOSED ? composer : null);
        }
    }

    public record Wall(WallDesigner.Style style, int width, int height, int bays, int depthLayers, boolean openWindow,
                       boolean doorway, boolean battlements, int seed) {
        public Wall withStyle(WallDesigner.Style v) { return new Wall(v, width, height, bays, depthLayers, openWindow, doorway, battlements, seed); }
        public Wall withSize(int w, int h) { return new Wall(style, w, h, bays, depthLayers, openWindow, doorway, battlements, seed); }
        public Wall withBays(int v) { return new Wall(style, width, height, v, depthLayers, openWindow, doorway, battlements, seed); }
        public Wall withDepthLayers(int v) { return new Wall(style, width, height, bays, v, openWindow, doorway, battlements, seed); }
        public Wall withOpenWindow(boolean v) { return new Wall(style, width, height, bays, depthLayers, v, doorway, battlements, seed); }
        public Wall withDoorway(boolean v) { return new Wall(style, width, height, bays, depthLayers, openWindow, v, battlements, seed); }
        public Wall withBattlements(boolean v) { return new Wall(style, width, height, bays, depthLayers, openWindow, doorway, v, seed); }
        public Wall withSeed(int v) { return new Wall(style, width, height, bays, depthLayers, openWindow, doorway, battlements, v); }

        public WallDesigner.Config config() {
            return new WallDesigner.Config(style, width, height, openWindow, battlements, seed, bays, doorway, depthLayers);
        }
    }

    public record Ceiling(CeilingDesigner.Style style, int width, int depth, int complexity, int depthLayers, int seed, boolean border) {
        public Ceiling withStyle(CeilingDesigner.Style v) { return new Ceiling(v, width, depth, complexity, depthLayers, seed, border); }
        public Ceiling withSize(int w, int d) { return new Ceiling(style, w, d, complexity, depthLayers, seed, border); }
        public Ceiling withComplexity(int v) { return new Ceiling(style, width, depth, v, depthLayers, seed, border); }
        public Ceiling withDepthLayers(int v) { return new Ceiling(style, width, depth, complexity, v, seed, border); }
        public Ceiling withSeed(int v) { return new Ceiling(style, width, depth, complexity, depthLayers, v, border); }
        public Ceiling withBorder(boolean v) { return new Ceiling(style, width, depth, complexity, depthLayers, seed, v); }

        public CeilingDesigner.Config config() {
            return new CeilingDesigner.Config(style, width, depth, complexity, depthLayers, seed, border);
        }
    }

    /** Smallest and biggest width, and depth (a wall's height), the surface's generator makes. */
    public record Limits(int minWidth, int maxWidth, int minDepth, int maxDepth) {}

    /**
     * A generated design, before paint: {@code grid[row][col]} is a slot or -1 for nothing, {@code relief[row][col]} how far
     * the cell stands out, {@code axes[row][col]} which way a floor plank lies ({@link FloorDesigner#AXIS_X}...; null off floors).
     */
    public record Layout(Surface surface, int[][] grid, int[][] relief, @Nullable int[][] axes) {
        public int width() { return grid[0].length; }
        public int height() { return grid.length; }
    }

    /** Receives one block of the design: its schematic cell, its slot and the grid cell it comes from. */
    @FunctionalInterface
    public interface PlacementSink {
        void place(int x, int y, int z, int slot, int col, int row);
    }

    public static final int SLOTS = 5;
    /** Kinds of cell a design can hold: the five slots and worn base ({@link FloorDesigner#WEAR}). */
    public static final int KINDS = SLOTS + 1;
    public static final int MAX_SEED = 9999;
    private static final int FORMAT = 1;
    /** Painted cells farther than this from the middle cannot come from the designer. */
    private static final int MAX_PAINT_OFFSET = 512;
    private static final Gson GSON = new GsonBuilder().create();

    public Surface surface = Surface.FLOOR;
    public Floor floor = new Floor(FloorDesigner.Style.COMPOSED, FloorDesigner.ComposerConfig.defaults(),
            FloorDesigner.Outline.QUATREFOIL, 33, 33, 8, 3, 1, true, false);
    public Wall wall = new Wall(WallDesigner.Style.MEDIEVAL_BAY, 13, 15, 2, 2, true, false, false, 1);
    public Ceiling ceiling = new Ceiling(CeilingDesigner.Style.COFFERED, 25, 25, 3, 2, 1, true);
    /** Block ids: base, primary, secondary, trim, accent. */
    public final String[] slots = new String[SLOTS];
    public final boolean[] slotLocked = new boolean[SLOTS];
    /** The block the player chose for worn base, and the base it was chosen for: another base goes back to the automatic one. */
    private String wear = "", wearBase = "";
    /** A locked layout (or palette) is left alone by every reroll. */
    public boolean layoutLocked, paletteLocked;
    /** The {@link FloorThemes} theme the blocks came from; null once they were changed. */
    public @Nullable String theme;
    /** Starred by the player; not part of the design itself, so {@link #equals} ignores it. */
    public boolean favorite;
    private final Map<Surface, Map<Long, Integer>> paint = new EnumMap<>(Surface.class);
    /** The seed the alternatives are made from, per surface. */
    private final Map<Surface, Integer> gallerySeed = new EnumMap<>(Surface.class);
    /** Alternatives the player pinned, with the seed that made them: they stay while the others are rerolled. */
    private final Map<Surface, Map<Variant, Integer>> pins = new EnumMap<>(Surface.class);

    public SurfaceRecipe(@Nullable String[] blocks) {
        for (Surface s : Surface.values()) {
            paint.put(s, new HashMap<>());
            gallerySeed.put(s, 1);
            pins.put(s, new EnumMap<>(Variant.class));
        }
        for (int i = 0; i < SLOTS; i++) slots[i] = blocks != null && i < blocks.length && blocks[i] != null ? blocks[i] : "";
    }

    /** The player's own block for worn base, or null for the automatic look-alike of the base. */
    public @Nullable String wear() {
        return wear.isEmpty() || !wearBase.equals(slots[FloorDesigner.BASE]) ? null : wear;
    }

    public void setWear(@Nullable String id) {
        wear = id == null ? "" : id;
        wearBase = wear.isEmpty() ? "" : slots[FloorDesigner.BASE];
    }

    public SurfaceRecipe copy() {
        SurfaceRecipe r = new SurfaceRecipe(slots);
        r.wear = wear;
        r.wearBase = wearBase;
        r.surface = surface;
        r.floor = floor;
        r.wall = wall;
        r.ceiling = ceiling;
        System.arraycopy(slotLocked, 0, r.slotLocked, 0, SLOTS);
        r.layoutLocked = layoutLocked;
        r.paletteLocked = paletteLocked;
        r.theme = theme;
        r.favorite = favorite;
        paint.forEach((s, cells) -> r.paint.get(s).putAll(cells));
        r.gallerySeed.putAll(gallerySeed);
        pins.forEach((s, of) -> r.pins.get(s).putAll(of));
        return r;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof SurfaceRecipe r && surface == r.surface && floor.equals(r.floor) && wall.equals(r.wall)
                && ceiling.equals(r.ceiling) && Arrays.equals(slots, r.slots) && Objects.equals(wear(), r.wear()) && Arrays.equals(slotLocked, r.slotLocked)
                && layoutLocked == r.layoutLocked && paletteLocked == r.paletteLocked
                && Objects.equals(theme, r.theme) && paint.equals(r.paint) && gallerySeed.equals(r.gallerySeed) && pins.equals(r.pins);
    }

    @Override
    public int hashCode() {
        return Objects.hash(surface, floor, wall, ceiling, Arrays.hashCode(slots), paint);
    }

    // ---- the design ----

    public Layout generate() {
        return switch (surface) {
            case FLOOR -> {
                FloorDesigner.Config cfg = floor.config();
                int[][] grid = FloorDesigner.generate(cfg);
                int[][] relief = new int[grid.length][grid[0].length];
                if (floor.relief()) {
                    for (int z = 0; z < grid.length; z++)
                        for (int x = 0; x < grid[0].length; x++)
                            relief[z][x] = grid[z][x] == FloorDesigner.TRIM || grid[z][x] == FloorDesigner.PRIMARY ? 1 : 0;
                }
                yield new Layout(surface, grid, relief, FloorDesigner.axisMap(cfg, grid));
            }
            case WALL -> {
                int[][] grid = WallDesigner.generate(wall.config());
                int[][] relief = new int[grid.length][grid[0].length];
                for (int y = 0; y < grid.length; y++)
                    for (int x = 0; x < grid[0].length; x++)
                        relief[y][x] = WallDesigner.reliefFor(grid[y][x], wall.depthLayers());
                yield new Layout(surface, grid, relief, null);
            }
            case CEILING -> {
                CeilingDesigner.Result res = CeilingDesigner.generate(ceiling.config());
                yield new Layout(surface, res.grid(), res.relief(), null);
            }
        };
    }

    /**
     * The frame a composed floor really gets at its size, asked of the generator: one that does not fit is left out (NONE), and
     * a Greek Key in a room too small for it becomes an Inset Border.
     */
    public FloorDesigner.FrameStyle frameDrawn() {
        FloorDesigner.FrameStyle asked = floor.composer().frame();
        if (asked == FloorDesigner.FrameStyle.NONE || floor.style() != FloorDesigner.Style.COMPOSED) return asked;
        int[][] grid = FloorDesigner.generate(floor.config());
        for (FloorDesigner.FrameStyle other : new FloorDesigner.FrameStyle[]{FloorDesigner.FrameStyle.NONE, FloorDesigner.FrameStyle.INSET_BORDER}) {
            if (other == FloorDesigner.FrameStyle.INSET_BORDER && asked != FloorDesigner.FrameStyle.GREEK_KEY) continue;
            if (Arrays.deepEquals(grid, FloorDesigner.generate(floor.withComposer(floor.composer().withFrame(other)).config()))) return other;
        }
        return asked;
    }

    /** What the surface's generator accepts, asked of the generator itself (it clamps what it is given). */
    public static Limits limits(Surface surface) {
        int big = 10_000;
        SurfaceRecipe r = new SurfaceRecipe(null);
        return switch (surface) {
            case FLOOR -> {
                FloorDesigner.Config lo = r.floor.withSize(1, 1).config(), hi = r.floor.withSize(big, big).config();
                yield new Limits(lo.width(), hi.width(), lo.depth(), hi.depth());
            }
            case WALL -> {
                WallDesigner.Config lo = r.wall.withSize(1, 1).config(), hi = r.wall.withSize(big, big).config();
                yield new Limits(lo.width(), hi.width(), lo.height(), hi.height());
            }
            case CEILING -> {
                CeilingDesigner.Config lo = r.ceiling.withSize(1, 1).config(), hi = r.ceiling.withSize(big, big).config();
                yield new Limits(lo.width(), hi.width(), lo.depth(), hi.depth());
            }
        };
    }

    public int width() {
        return switch (surface) {
            case FLOOR -> floor.width();
            case WALL -> wall.width();
            case CEILING -> ceiling.width();
        };
    }

    /** The depth, or a wall's height. */
    public int depth() {
        return switch (surface) {
            case FLOOR -> floor.depth();
            case WALL -> wall.height();
            case CEILING -> ceiling.depth();
        };
    }

    public void setSize(int w, int d) {
        switch (surface) {
            case FLOOR -> floor = floor.withSize(w, d);
            case WALL -> wall = wall.withSize(w, d);
            case CEILING -> ceiling = ceiling.withSize(w, d);
        }
    }

    public int seed() {
        return switch (surface) {
            case FLOOR -> floor.seed();
            case WALL -> wall.seed();
            case CEILING -> ceiling.seed();
        };
    }

    public void setSeed(int seed) {
        switch (surface) {
            case FLOOR -> floor = floor.withSeed(seed);
            case WALL -> wall = wall.withSeed(seed);
            case CEILING -> ceiling = ceiling.withSeed(seed);
        }
    }

    public String styleKey() {
        return switch (surface) {
            case FLOOR -> floor.style().key;
            case WALL -> wall.style().key;
            case CEILING -> ceiling.style().key;
        };
    }

    // ---- the four alternatives ----

    // One row per seed (repeating), one column per variant: every variant has more than one style to reroll to, and the four
    // of a row always differ.
    private static final WallDesigner.Style[][] WALL_VARIANTS = {
            {WallDesigner.Style.CASTLE_WALL, WallDesigner.Style.MEDIEVAL_BAY, WallDesigner.Style.GOTHIC_ARCH, WallDesigner.Style.CLASSICAL},
            {WallDesigner.Style.MEDIEVAL_BAY, WallDesigner.Style.TIMBER_FRAME, WallDesigner.Style.RANDOM, WallDesigner.Style.CLASSICAL},
            {WallDesigner.Style.CASTLE_WALL, WallDesigner.Style.TIMBER_FRAME, WallDesigner.Style.GOTHIC_ARCH, WallDesigner.Style.RANDOM},
            {WallDesigner.Style.MEDIEVAL_BAY, WallDesigner.Style.CLASSICAL, WallDesigner.Style.GOTHIC_ARCH, WallDesigner.Style.RANDOM}};
    private static final CeilingDesigner.Style[][] CEILING_VARIANTS = {
            {CeilingDesigner.Style.TIMBER_BEAMS, CeilingDesigner.Style.COFFERED, CeilingDesigner.Style.RIBBED_VAULT, CeilingDesigner.Style.CHANDELIER},
            {CeilingDesigner.Style.SKYLIGHT, CeilingDesigner.Style.TIMBER_BEAMS, CeilingDesigner.Style.COFFERED, CeilingDesigner.Style.DOME},
            {CeilingDesigner.Style.TIMBER_BEAMS, CeilingDesigner.Style.SKYLIGHT, CeilingDesigner.Style.COFFERED, CeilingDesigner.Style.CHANDELIER},
            {CeilingDesigner.Style.TIMBER_BEAMS, CeilingDesigner.Style.COFFERED, CeilingDesigner.Style.RIBBED_VAULT, CeilingDesigner.Style.DOME}};

    /** One of the alternatives for this design's size, options and blocks, without paint: its pinned version, else the gallery's. */
    public SurfaceRecipe alternative(Variant variant) {
        SurfaceRecipe r = new SurfaceRecipe(slots);
        r.surface = surface;
        r.floor = floor;
        r.wall = wall;
        r.ceiling = ceiling;
        Integer pinned = pins.get(surface).get(variant);
        r.setSeed(pinned != null ? pinned : gallerySeed.get(surface));
        r.apply(variant);
        return r;
    }

    /** Takes over the layout of an alternative. Only the pattern changes: size, detail, lights, openings, blocks and paint stay. */
    public void choose(Variant variant) {
        SurfaceRecipe r = alternative(variant);
        floor = r.floor;
        wall = r.wall;
        ceiling = r.ceiling;
    }

    public boolean pinned(Variant variant) {
        return pins.get(surface).containsKey(variant);
    }

    /** Pins the alternative as it is now, or lets it go again. */
    public void togglePin(Variant variant) {
        Map<Variant, Integer> of = pins.get(surface);
        if (of.remove(variant) == null) of.put(variant, gallerySeed.get(surface));
    }

    /** Sets the seed of the design and of the alternatives that are not pinned. */
    public void reseed(int seed) {
        Variant kind = variant();
        gallerySeed.put(surface, seed);
        if (kind != null && !pinned(kind)) choose(kind);
        else setSeed(seed);
    }

    /** The pattern of one of the alternatives for the current seed. */
    private void apply(Variant variant) {
        int v = variant.ordinal();
        int row = Math.floorMod(seed() - 1, WALL_VARIANTS.length);
        switch (surface) {
            case FLOOR -> {
                Random r = new Random(floor.seed() * 0x5DEECE66DL + 31L * v);
                r.nextInt();
                FloorDesigner.FieldStyle field;
                FloorDesigner.FrameStyle frame;
                FloorDesigner.FocalStyle focal = FloorDesigner.FocalStyle.NONE;
                switch (variant) {
                    case QUIET -> {
                        // Only fields of one material: a gradient dithers two blocks over the whole floor
                        field = pick(r, FloorDesigner.FieldStyle.WEATHERED, FloorDesigner.FieldStyle.WEATHERED, FloorDesigner.FieldStyle.PLAIN);
                        frame = FloorDesigner.FrameStyle.NONE;
                    }
                    case FRAMED -> {
                        field = pick(r, FloorDesigner.FieldStyle.PLAIN, FloorDesigner.FieldStyle.WEATHERED);
                        frame = pick(r, FloorDesigner.FrameStyle.INSET_BORDER, FloorDesigner.FrameStyle.DOUBLE_PINSTRIPE,
                                FloorDesigner.FrameStyle.CORNER_BOSSES);
                    }
                    case PATTERNED -> {
                        field = pick(r, FloorDesigner.FieldStyle.PARQUET, FloorDesigner.FieldStyle.HERRINGBONE,
                                FloorDesigner.FieldStyle.DIAGONAL_TILE, FloorDesigner.FieldStyle.TUMBLING_BLOCK, FloorDesigner.FieldStyle.OCTAGON_DOT);
                        frame = pick(r, FloorDesigner.FrameStyle.NONE, FloorDesigner.FrameStyle.INSET_BORDER);
                    }
                    default -> {
                        field = pick(r, FloorDesigner.FieldStyle.WEATHERED, FloorDesigner.FieldStyle.PLAIN, FloorDesigner.FieldStyle.DIAGONAL_TILE);
                        frame = pick(r, FloorDesigner.FrameStyle.INSET_BORDER, FloorDesigner.FrameStyle.GREEK_KEY, FloorDesigner.FrameStyle.CORNER_BOSSES);
                        focal = pick(r, FloorDesigner.FocalStyle.MEDALLION, FloorDesigner.FocalStyle.COMPASS, FloorDesigner.FocalStyle.OCTAGON,
                                FloorDesigner.FocalStyle.DIAMOND);
                    }
                }
                floor = floor.withStyle(FloorDesigner.Style.COMPOSED).withComposer(layers(field, frame, focal));
            }
            case WALL -> wall = wall.withStyle(WALL_VARIANTS[row][v]);
            case CEILING -> ceiling = ceiling.withStyle(CEILING_VARIANTS[row][v]);
        }
    }

    /** New composer layers that keep the lights as they are set. */
    private FloorDesigner.ComposerConfig layers(FloorDesigner.FieldStyle field, FloorDesigner.FrameStyle frame, FloorDesigner.FocalStyle focal) {
        return new FloorDesigner.ComposerConfig(field, frame, focal, floor.composer().hiddenLighting(), floor.composer().lightSpacing());
    }

    @SafeVarargs
    private static <T> T pick(Random r, T... options) {
        return options[r.nextInt(options.length)];
    }

    /** The alternative this layout is, or null when it was made from the layout settings. */
    public @Nullable Variant variant() {
        for (Variant v : Variant.values()) {
            SurfaceRecipe r = alternative(v);
            if (r.floor.equals(floor) && r.wall.equals(wall) && r.ceiling.equals(ceiling)) return v;
        }
        return null;
    }

    /**
     * New alternatives, and with them a new layout for the design, one that really looks different (some patterns ignore the
     * seed). A design that is one of the alternatives stays that alternative; a composed floor of the player's own gets new
     * layers; another style keeps its settings. Pinned alternatives stay as they are, also when the design is one of them. The
     * blocks, size and paint stay. A locked layout does not change.
     *
     * @return whether anything changed
     */
    public boolean rerollLayout(Random rng) {
        if (layoutLocked) return false;
        Variant kind = variant();
        boolean keep = kind != null && pinned(kind);
        if (keep && pins.get(surface).size() == Variant.values().length) return false;
        int[][][] before = keep ? galleryGrids() : new int[][][]{generate().grid()};
        Floor floor0 = floor;
        Wall wall0 = wall;
        Ceiling ceiling0 = ceiling;
        int gallery0 = gallerySeed.get(surface);
        for (int tries = 0; tries < 24; tries++) {
            floor = floor0;
            wall = wall0;
            ceiling = ceiling0;
            int seed = 1 + rng.nextInt(MAX_SEED);
            gallerySeed.put(surface, seed);
            if (!keep) {
                setSeed(seed);
                if (kind != null) {
                    choose(kind);
                } else if (surface == Surface.FLOOR && floor.style() == FloorDesigner.Style.COMPOSED) {
                    FloorDesigner.ComposerConfig next = FloorDesigner.ComposerConfig.fromSeed(seed);
                    floor = floor.withComposer(layers(next.field(), next.frame(), next.focal()));
                }
            }
            if (!Arrays.deepEquals(before, keep ? galleryGrids() : new int[][][]{generate().grid()})) return true;
        }
        // A pattern that never varies: the alternatives are still new
        return gallerySeed.get(surface) != gallery0;
    }

    private int[][][] galleryGrids() {
        Variant[] all = Variant.values();
        int[][][] out = new int[all.length][][];
        for (int i = 0; i < all.length; i++) out[i] = alternative(all[i]).generate().grid();
        return out;
    }

    // ---- paint ----

    private static long key(int x, int y) {
        return ((long) y << 32) | (x & 0xFFFFFFFFL);
    }

    private static long key(Layout l, int col, int row) {
        return key(col - l.width() / 2, l.surface() == Surface.WALL ? l.height() - 1 - row : row - l.height() / 2);
    }

    private static int col(Layout l, long key) {
        return (int) key + l.width() / 2;
    }

    private static int row(Layout l, long key) {
        int y = (int) (key >> 32);
        return l.surface() == Surface.WALL ? l.height() - 1 - y : y + l.height() / 2;
    }

    /** True where paint can show: inside the grid and, on a floor, inside its outline. */
    private static boolean paintable(Layout l, int col, int row) {
        return col >= 0 && row >= 0 && col < l.width() && row < l.height()
                && (l.surface() != Surface.FLOOR || l.grid()[row][col] != FloorDesigner.EMPTY);
    }

    /** The slot shown at a grid cell (-1 for nothing), paint included. */
    public int cellAt(Layout l, int col, int row) {
        Map<Long, Integer> cells = paint.get(l.surface());
        Integer over = cells.isEmpty() ? null : cells.get(key(l, col, row));
        return over != null && paintable(l, col, row) ? over : l.grid()[row][col];
    }

    /** Paints one grid cell with a slot (-1 for air); cells outside the design are ignored. */
    public void paint(Layout l, int col, int row, int slot) {
        if (paintable(l, col, row)) paint.get(l.surface()).put(key(l, col, row), slot);
    }

    /** Painted cells of the current surface, the ones outside the design included. */
    public int paintedCount() {
        return paint.get(surface).size();
    }

    public void clearPaint() {
        paint.get(surface).clear();
    }

    /** How many painted cells the design no longer reaches. They are kept, not built. */
    public int cropped(Layout l) {
        int n = 0;
        for (long k : paint.get(l.surface()).keySet()) if (!paintable(l, col(l, k), row(l, k))) n++;
        return n;
    }

    // ---- blocks ----

    /**
     * Every block the design places, paint included: floor cells (and their relief layer), wall cells with the base backing a
     * relief block, ceiling cells with the base above a coffer and the fill between.
     */
    public void forEachPlacement(Layout l, PlacementSink sink) {
        int h = l.height(), w = l.width();
        int halfW = w / 2, halfH = h / 2;
        for (int r = 0; r < h; r++) {
            for (int c = 0; c < w; c++) {
                int idx = cellAt(l, c, r);
                if (idx < 0 || idx >= KINDS) continue;
                int rel = l.relief()[r][c];
                switch (l.surface()) {
                    case FLOOR -> {
                        sink.place(c - halfW, 0, r - halfH, idx, c, r);
                        if (rel > 0) sink.place(c - halfW, 1, r - halfH, idx, c, r);
                    }
                    case WALL -> {
                        int wy = h - 1 - r;
                        sink.place(c - halfW, wy, rel, idx, c, r);
                        if (rel > 0) sink.place(c - halfW, wy, 0, WallDesigner.BASE, c, r);
                    }
                    case CEILING -> {
                        int cy = -rel;
                        sink.place(c - halfW, cy, r - halfH, idx, c, r);
                        if (rel > 0) {
                            sink.place(c - halfW, 0, r - halfH, CeilingDesigner.BASE, c, r);
                            for (int fillY = -1; fillY > cy; fillY--) sink.place(c - halfW, fillY, r - halfH, idx, c, r);
                        }
                    }
                }
            }
        }
    }

    /** How many blocks each slot places, then how many worn base blocks ({@link #KINDS} long). */
    public int[] needs(Layout l) {
        int[] need = new int[KINDS];
        forEachPlacement(l, (x, y, z, s, c, r) -> need[s]++);
        return need;
    }

    // ---- JSON ----

    public String toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("format", FORMAT);
        o.addProperty("surface", surface.key);

        JsonObject f = new JsonObject();
        f.addProperty("style", floor.style().key);
        f.addProperty("field", floor.composer().field().key);
        f.addProperty("frame", floor.composer().frame().key);
        f.addProperty("focal", floor.composer().focal().key);
        f.addProperty("insetLights", floor.composer().hiddenLighting());
        f.addProperty("lightSpacing", floor.composer().lightSpacing());
        f.addProperty("outline", floor.outline().key);
        f.addProperty("width", floor.width());
        f.addProperty("depth", floor.depth());
        f.addProperty("symmetry", floor.symmetry());
        f.addProperty("complexity", floor.complexity());
        f.addProperty("seed", floor.seed());
        f.addProperty("border", floor.border());
        f.addProperty("relief", floor.relief());
        o.add("floor", f);

        JsonObject w = new JsonObject();
        w.addProperty("style", wall.style().key);
        w.addProperty("width", wall.width());
        w.addProperty("height", wall.height());
        w.addProperty("bays", wall.bays());
        w.addProperty("depthLayers", wall.depthLayers());
        w.addProperty("openWindow", wall.openWindow());
        w.addProperty("doorway", wall.doorway());
        w.addProperty("battlements", wall.battlements());
        w.addProperty("seed", wall.seed());
        o.add("wall", w);

        JsonObject c = new JsonObject();
        c.addProperty("style", ceiling.style().key);
        c.addProperty("width", ceiling.width());
        c.addProperty("depth", ceiling.depth());
        c.addProperty("complexity", ceiling.complexity());
        c.addProperty("depthLayers", ceiling.depthLayers());
        c.addProperty("seed", ceiling.seed());
        c.addProperty("border", ceiling.border());
        o.add("ceiling", c);

        JsonArray blocks = new JsonArray(), locks = new JsonArray();
        for (int i = 0; i < SLOTS; i++) {
            blocks.add(slots[i]);
            locks.add(slotLocked[i]);
        }
        o.add("blocks", blocks);
        o.add("locked", locks);
        o.addProperty("layoutLocked", layoutLocked);
        o.addProperty("paletteLocked", paletteLocked);
        if (theme != null) o.addProperty("theme", theme);
        if (wear() != null) o.addProperty("wear", wear);
        o.addProperty("favorite", favorite);

        JsonObject gallery = new JsonObject(), pinned = new JsonObject();
        for (Surface s : Surface.values()) {
            gallery.addProperty(s.key, gallerySeed.get(s));
            JsonObject of = new JsonObject();
            pins.get(s).forEach((v, seed) -> of.addProperty(v.key, seed));
            if (of.size() > 0) pinned.add(s.key, of);
        }
        o.add("gallerySeed", gallery);
        o.add("pinned", pinned);

        JsonObject painted = new JsonObject();
        for (Surface s : Surface.values()) {
            if (paint.get(s).isEmpty()) continue;
            JsonArray cells = new JsonArray();
            // [x, y, slot], sorted, so the same design always gives the same file
            new TreeMap<>(paint.get(s)).forEach((k, slot) -> {
                JsonArray cell = new JsonArray();
                cell.add(k.intValue());
                cell.add((int) (k >> 32));
                cell.add(slot);
                cells.add(cell);
            });
            painted.add(s.key, cells);
        }
        o.add("paint", painted);
        return GSON.toJson(o);
    }

    /** Reads {@link #toJson()}; missing or unknown values keep their defaults. Throws when it is not a design at all. */
    public static SurfaceRecipe fromJson(String json) {
        try {
            JsonObject o = GSON.fromJson(json, JsonObject.class);
            if (o == null || !o.has("surface")) throw new JsonParseException("Not a surface design");
            if (integer(o, "format", FORMAT) > FORMAT) throw new JsonParseException("Made by a newer version");
            SurfaceRecipe r = new SurfaceRecipe(null);
            r.surface = byKey(Surface.values(), s -> s.key, o, "surface", r.surface);
            if (o.has("floor")) r.floor = readFloor(o.getAsJsonObject("floor"), r.floor);
            if (o.has("wall")) r.wall = readWall(o.getAsJsonObject("wall"), r.wall);
            if (o.has("ceiling")) r.ceiling = readCeiling(o.getAsJsonObject("ceiling"), r.ceiling);
            if (o.has("blocks")) {
                JsonArray blocks = o.getAsJsonArray("blocks");
                for (int i = 0; i < Math.min(SLOTS, blocks.size()); i++) r.slots[i] = blocks.get(i).getAsString();
            }
            if (o.has("locked")) {
                JsonArray locks = o.getAsJsonArray("locked");
                for (int i = 0; i < Math.min(SLOTS, locks.size()); i++) r.slotLocked[i] = locks.get(i).getAsBoolean();
            }
            r.layoutLocked = bool(o, "layoutLocked", false);
            r.paletteLocked = bool(o, "paletteLocked", false);
            r.theme = o.has("theme") ? o.get("theme").getAsString() : null;
            if (o.has("wear")) r.setWear(o.get("wear").getAsString());
            r.favorite = bool(o, "favorite", false);
            JsonObject gallery = o.has("gallerySeed") ? o.getAsJsonObject("gallerySeed") : new JsonObject();
            JsonObject pinned = o.has("pinned") ? o.getAsJsonObject("pinned") : new JsonObject();
            for (Surface s : Surface.values()) {
                r.gallerySeed.put(s, integer(gallery, s.key, 1));
                if (!pinned.has(s.key)) continue;
                JsonObject of = pinned.getAsJsonObject(s.key);
                for (Variant v : Variant.values()) if (of.has(v.key)) r.pins.get(s).put(v, of.get(v.key).getAsInt());
            }
            if (o.has("paint")) {
                JsonObject painted = o.getAsJsonObject("paint");
                for (Surface s : Surface.values()) {
                    if (!painted.has(s.key)) continue;
                    for (JsonElement el : painted.getAsJsonArray(s.key)) {
                        JsonArray cell = el.getAsJsonArray();
                        int x = cell.get(0).getAsInt(), y = cell.get(1).getAsInt(), slot = cell.get(2).getAsInt();
                        if (slot < -1 || slot >= SLOTS || Math.abs(x) > MAX_PAINT_OFFSET || Math.abs(y) > MAX_PAINT_OFFSET) continue;
                        r.paint.get(s).put(key(x, y), slot);
                    }
                }
            }
            return r;
        } catch (JsonParseException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new JsonParseException("Damaged surface design", e);
        }
    }

    private static Floor readFloor(JsonObject f, Floor d) {
        FloorDesigner.ComposerConfig dc = d.composer();
        FloorDesigner.ComposerConfig composer = new FloorDesigner.ComposerConfig(
                byKey(FloorDesigner.FieldStyle.values(), s -> s.key, f, "field", dc.field()),
                byKey(FloorDesigner.FrameStyle.values(), s -> s.key, f, "frame", dc.frame()),
                byKey(FloorDesigner.FocalStyle.values(), s -> s.key, f, "focal", dc.focal()),
                bool(f, "insetLights", dc.hiddenLighting()), integer(f, "lightSpacing", dc.lightSpacing()));
        return new Floor(byKey(FloorDesigner.Style.values(), s -> s.key, f, "style", d.style()), composer,
                byKey(FloorDesigner.Outline.values(), s -> s.key, f, "outline", d.outline()),
                integer(f, "width", d.width()), integer(f, "depth", d.depth()), integer(f, "symmetry", d.symmetry()),
                integer(f, "complexity", d.complexity()), integer(f, "seed", d.seed()), bool(f, "border", d.border()), bool(f, "relief", d.relief()));
    }

    private static Wall readWall(JsonObject w, Wall d) {
        return new Wall(byKey(WallDesigner.Style.values(), s -> s.key, w, "style", d.style()), integer(w, "width", d.width()),
                integer(w, "height", d.height()), integer(w, "bays", d.bays()), integer(w, "depthLayers", d.depthLayers()),
                bool(w, "openWindow", d.openWindow()), bool(w, "doorway", d.doorway()), bool(w, "battlements", d.battlements()),
                integer(w, "seed", d.seed()));
    }

    private static Ceiling readCeiling(JsonObject c, Ceiling d) {
        return new Ceiling(byKey(CeilingDesigner.Style.values(), s -> s.key, c, "style", d.style()), integer(c, "width", d.width()),
                integer(c, "depth", d.depth()), integer(c, "complexity", d.complexity()), integer(c, "depthLayers", d.depthLayers()),
                integer(c, "seed", d.seed()), bool(c, "border", d.border()));
    }

    private static int integer(JsonObject o, String name, int fallback) {
        return o.has(name) ? o.get(name).getAsInt() : fallback;
    }

    private static boolean bool(JsonObject o, String name, boolean fallback) {
        return o.has(name) ? o.get(name).getAsBoolean() : fallback;
    }

    private static <T> T byKey(T[] values, Function<T, String> key, JsonObject o, String name, T fallback) {
        if (!o.has(name)) return fallback;
        String wanted = o.get(name).getAsString();
        for (T v : values) if (key.apply(v).equals(wanted)) return v;
        return fallback;
    }
}
