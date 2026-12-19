package io.github.watdafawx.shapewright.shape;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Procedural multi-color floor pattern generator: produces an {@code int[size][size]} grid of
 * palette indices ({@code -1} = empty, {@code 0} = base, {@code 1} = primary, {@code 2} = secondary,
 * {@code 3} = trim/outline, {@code 4} = accent/light, {@code 5} = worn base). Pure math, shared and unit-testable.
 */
public final class FloorDesigner {

    /** Smallest and largest floor side, in blocks. */
    public static final int MIN_SIZE = 5, MAX_SIZE = 81;

    public static final int EMPTY = -1;
    public static final int BASE = 0;
    public static final int PRIMARY = 1;
    public static final int SECONDARY = 2;
    public static final int TRIM = 3;
    public static final int ACCENT = 4;
    /** Worn base in a weathered field: built from a look-alike of the base block, not one of the five palette slots. */
    public static final int WEAR = 5;

    public enum Style {
        PROCEDURAL("procedural"),
        MANDALA("mandala"),
        FLORAL("floral"),
        SUNBURST("sunburst"),
        CRESCENT("crescent"),
        COMPASS("compass"),
        ORNATE_TILE("ornate_tile"),
        MEDALLION("medallion"),
        LABYRINTH("labyrinth"),
        ROSE_WINDOW("rose_window"),
        GRADIENT("gradient"),
        HERRINGBONE("herringbone"),
        PARQUET("parquet"),
        RUG_RUNNER("rug_runner"),
        /** A room floor stacked from {@link ComposerConfig} layers: field, frame, focal point, hidden lights. */
        COMPOSED("composed");

        public final String key;
        Style(String key) { this.key = key; }
        public String getNameKey() { return "shapewright.floor_designer.style." + key; }
    }

    public enum Outline {
        QUATREFOIL("quatrefoil"),
        CIRCLE("circle"),
        SQUARE("square"),
        OCTAGON("octagon"),
        DIAMOND("diamond"),
        SCALLOPED("scalloped");

        public final String key;
        Outline(String key) { this.key = key; }
        public String getNameKey() { return "shapewright.floor_designer.outline." + key; }
    }

    /**
     * The field that covers most of a composed floor: calm ones are BASE with SECONDARY, its close-value twin;
     * the tile patterns ({@link #TUMBLING_BLOCK}, {@link #OCTAGON_DOT}) also shade with PRIMARY and TRIM.
     */
    public enum FieldStyle {
        /** One block. */
        PLAIN("plain"),
        /** About one block in six is the secondary, scattered like wear. */
        WEATHERED("weathered"),
        /** Basketweave of 2x1 planks (complexity up to 2) or 3x1 planks. */
        PARQUET("parquet"),
        /** Zig-zag plank rows meeting in a V on the center line. */
        HERRINGBONE("herringbone"),
        /** Diamond (45 degree) checker. */
        DIAGONAL_TILE("diagonal_tile"),
        /** Secondary at the walls fading (dithered) to base at the center. */
        GRADIENT("gradient"),
        /**
         * Tumbling blocks: stacked isometric cubes, base top faces, secondary left faces and primary right faces.
         * Cubes are 12 blocks wide (16 from complexity 4).
         */
        TUMBLING_BLOCK("tumbling_block"),
        /**
         * Victorian octagon and dot: base octagons (5 x 5, corners cut) in secondary grout, with a dot where four
         * meet (a primary center with trim arms). Repeats every 6 blocks from an octagon on the room's center.
         */
        OCTAGON_DOT("octagon_dot");

        public final String key;
        FieldStyle(String key) { this.key = key; }
        public String getNameKey() { return "shapewright.floor_designer.field." + key; }
    }

    /** Lines and bands that frame a composed floor (TRIM and PRIMARY). */
    public enum FrameStyle {
        NONE("none"),
        /** A trim line inset from the walls, with a primary band inside it on bigger floors. */
        INSET_BORDER("inset_border"),
        /** A trim line and a primary line two blocks inside it. */
        DOUBLE_PINSTRIPE("double_pinstripe"),
        /** An inset trim line with square bosses (accent centers) on its corners. */
        CORNER_BOSSES("corner_bosses"),
        /** A carpet runner along the long axis, edged in trim, with primary lozenges. */
        RUNNER("runner"),
        /**
         * A 5 block Greek key (meander) band along the walls, mirrored at the middle of each wall, with a square
         * boss in each corner. Rooms under {@link #GREEK_KEY_MIN} on their short side get {@link #INSET_BORDER}.
         */
        GREEK_KEY("greek_key");

        public final String key;
        FrameStyle(String key) { this.key = key; }
        public String getNameKey() { return "shapewright.floor_designer.frame." + key; }
    }

    /** The centerpiece of a composed floor; long rooms get one per square bay. */
    public enum FocalStyle {
        NONE("none"),
        MEDALLION("medallion"),
        OCTAGON("octagon"),
        DIAMOND("diamond"),
        COMPASS("compass");

        public final String key;
        FocalStyle(String key) { this.key = key; }
        public String getNameKey() { return "shapewright.floor_designer.focal." + key; }
    }

    /**
     * The layers of a {@link Style#COMPOSED} floor. {@code lightSpacing} 0 picks 5 or 6 to suit the room;
     * otherwise 4..8 blocks between hidden lights.
     */
    public record ComposerConfig(FieldStyle field, FrameStyle frame, FocalStyle focal, boolean hiddenLighting, int lightSpacing) {
        public ComposerConfig {
            if (field == null) field = FieldStyle.PLAIN;
            if (frame == null) frame = FrameStyle.NONE;
            if (focal == null) focal = FocalStyle.NONE;
            lightSpacing = lightSpacing <= 0 ? 0 : Math.max(4, Math.min(8, lightSpacing));
        }

        public ComposerConfig(FieldStyle field, FrameStyle frame, FocalStyle focal, boolean hiddenLighting) {
            this(field, frame, focal, hiddenLighting, 0);
        }

        public static ComposerConfig defaults() {
            return new ComposerConfig(FieldStyle.WEATHERED, FrameStyle.INSET_BORDER, FocalStyle.MEDALLION, true);
        }

        /** Layers chosen from a seed (what Randomize gives when no layers were picked). Always lit. */
        public static ComposerConfig fromSeed(int seed) {
            Random r = new Random(seed * 0x5DEECE66DL + 0x2F0F);
            FieldStyle[] fields = FieldStyle.values();
            FrameStyle[] frames = {FrameStyle.INSET_BORDER, FrameStyle.DOUBLE_PINSTRIPE, FrameStyle.CORNER_BOSSES,
                    FrameStyle.RUNNER, FrameStyle.INSET_BORDER, FrameStyle.NONE, FrameStyle.GREEK_KEY};
            FocalStyle[] focals = {FocalStyle.MEDALLION, FocalStyle.OCTAGON, FocalStyle.DIAMOND, FocalStyle.COMPASS};
            return new ComposerConfig(fields[r.nextInt(fields.length)], frames[r.nextInt(frames.length)],
                    focals[r.nextInt(focals.length)], true);
        }

        public ComposerConfig withField(FieldStyle f) { return new ComposerConfig(f, frame, focal, hiddenLighting, lightSpacing); }
        public ComposerConfig withFrame(FrameStyle f) { return new ComposerConfig(field, f, focal, hiddenLighting, lightSpacing); }
        public ComposerConfig withFocal(FocalStyle f) { return new ComposerConfig(field, frame, f, hiddenLighting, lightSpacing); }
        public ComposerConfig withHiddenLighting(boolean on) { return new ComposerConfig(field, frame, focal, on, lightSpacing); }
    }

    /**
     * @param composer layers for {@link Style#COMPOSED}; null derives them from {@code seed}. Other styles ignore it.
     */
    public record Config(Style style, Outline outline, int width, int depth, int symmetry, int complexity, int seed, boolean border,
                         @Nullable ComposerConfig composer) {
        public Config {
            // Any size from 5 to 81, even or odd: an even side has its center between two blocks
            width = Math.max(MIN_SIZE, Math.min(MAX_SIZE, width));
            depth = Math.max(MIN_SIZE, Math.min(MAX_SIZE, depth));
            symmetry = Math.max(4, Math.min(12, symmetry));
            complexity = Math.max(1, Math.min(5, complexity));
        }

        public Config(Style style, Outline outline, int width, int depth, int symmetry, int complexity, int seed, boolean border) {
            this(style, outline, width, depth, symmetry, complexity, seed, border, null);
        }

        public Config(Style style, Outline outline, int size, int symmetry, int complexity, int seed, boolean border) {
            this(style, outline, size, size, symmetry, complexity, seed, border, null);
        }

        /** A composed room floor of {@code width x depth}. */
        public static Config composed(int width, int depth, ComposerConfig composer, int complexity, int seed, boolean border) {
            return new Config(Style.COMPOSED, Outline.SQUARE, width, depth, 8, complexity, seed, border, composer);
        }

        public Config withComposer(@Nullable ComposerConfig c) {
            return new Config(style, outline, width, depth, symmetry, complexity, seed, border, c);
        }

        /** The layers a composed floor uses: the given ones, or ones derived from the seed. */
        public ComposerConfig composerOrSeeded() {
            return composer != null ? composer : ComposerConfig.fromSeed(seed);
        }

        public int size() {
            return width;
        }

        public static Config defaults() {
            return new Config(Style.MANDALA, Outline.QUATREFOIL, 33, 33, 8, 3, 1, true);
        }
    }

    private FloorDesigner() {}

    /** Generates the full {@code depth x width} palette-index grid. */
    public static int[][] generate(Config cfg) {
        int w = cfg.width();
        int d = cfg.depth();
        int halfW = w / 2;
        int halfD = d / 2;
        // The true center: on a block for an odd side, between two blocks for an even one
        double midX = (w - 1) / 2.0, midZ = (d - 1) / 2.0;
        int[][] grid = new int[d][w];
        Random rng = new Random(cfg.seed() * 0x9E3779B97F4A7C15L + cfg.style().ordinal() * 31L + cfg.complexity());

        // Seed-driven shape parameters so Randomize produces genuinely distinct designs
        double freq1 = 1.0 + rng.nextDouble() * 1.5;
        double freq2 = 2.0 + rng.nextDouble() * 2.5;
        double phase = rng.nextDouble() * Math.PI * 2;
        double ringPos = 0.42 + rng.nextDouble() * 0.22;
        double petalSharp = 0.6 + rng.nextDouble() * 0.9;
        int subVariant = rng.nextInt(3);

        if (cfg.style() == Style.COMPOSED) {
            return compose(cfg, cfg.composerOrSeeded());
        }

        if (cfg.style() == Style.PROCEDURAL) {
            generateProcedural(grid, cfg, rng);
            if (cfg.border()) applyBorder(grid);
            return grid;
        }

        for (int z = 0; z < d; z++) {
            for (int x = 0; x < w; x++) {
                double dx = (x - midX) / (midX + 0.5);
                double dz = (z - midZ) / (midZ + 0.5);
                if (!inOutline(cfg.outline(), dx, dz, cfg.symmetry())) {
                    grid[z][x] = EMPTY;
                    continue;
                }
                grid[z][x] = switch (cfg.style()) {
                    case MANDALA -> mandala(dx, dz, cfg, freq1, freq2, phase, ringPos, petalSharp);
                    case PROCEDURAL, COMPOSED -> BASE;
                    case FLORAL -> floral(dx, dz, ringIndex(x - midX), ringIndex(z - midZ), Math.min(halfW, halfD), cfg, freq1, phase, subVariant);
                    case SUNBURST -> sunburst(dx, dz, cfg, petalSharp, phase);
                    case CRESCENT -> crescent(dx, dz, cfg, subVariant);
                    case COMPASS -> compass(dx, dz, cfg);
                    case ORNATE_TILE -> ornateTile(x, z, cfg, subVariant);
                    case MEDALLION -> medallion(dx, dz, x, z, cfg);
                    case LABYRINTH -> labyrinth(dx, dz, ringIndex(x - midX), ringIndex(z - midZ), Math.min(halfW, halfD), cfg);
                    case ROSE_WINDOW -> roseWindow(dx, dz, cfg, freq1);
                    case GRADIENT -> gradient(dx, dz, x, z, cfg, subVariant);
                    case HERRINGBONE -> herringbone(x, z, cfg);
                    case PARQUET -> parquet(x, z, cfg);
                    case RUG_RUNNER -> rugRunner(dx, dz, x, z, w, d, cfg);
                };
            }
        }

        if (cfg.border()) {
            applyBorder(grid);
        }
        return grid;
    }

    /**
     * A signed block index from the center: the distance from the center rounded up, so an odd side gives
     * ..., -1, 0, 1, ... and an even side (center between blocks) ..., -2, -1, 1, 2, ... and stays mirror symmetric.
     */
    private static int ringIndex(double fromCenter) {
        return (int) (Math.signum(fromCenter) * Math.ceil(Math.abs(fromCenter)));
    }

    private static boolean inOutline(Outline outline, double dx, double dz, int symmetry) {
        double ax = Math.abs(dx), az = Math.abs(dz);
        double r = Math.hypot(dx, dz);
        return switch (outline) {
            case SQUARE -> ax <= 1.0 && az <= 1.0;
            case CIRCLE -> r <= 1.0;
            case OCTAGON -> ax <= 1.0 && az <= 1.0 && (ax + az) <= 1.42;
            case DIAMOND -> (ax + az) <= 1.02;
            case QUATREFOIL -> {
                // Four overlapping lobes along the cardinal axes + central diamond (classic palace/cathedral medallion)
                double lobe = 0.50;
                double rad = 0.52;
                boolean inLobe = Math.hypot(dx - lobe, dz) <= rad || Math.hypot(dx + lobe, dz) <= rad
                        || Math.hypot(dx, dz - lobe) <= rad || Math.hypot(dx, dz + lobe) <= rad;
                yield inLobe || (ax + az) <= 0.78;
            }
            case SCALLOPED -> {
                double ang = Math.atan2(dz, dx);
                int lobes = Math.max(4, symmetry);
                double maxR = 0.84 + 0.16 * Math.abs(Math.cos(lobes * ang / 2.0));
                yield r <= maxR;
            }
        };
    }

    /** Fold angle into a symmetric dihedral wedge [0, pi / sym]. */
    private static double foldAngle(double dx, double dz, int sym) {
        double a = Math.atan2(dz, dx);
        if (a < 0) a += Math.PI * 2;
        double sector = (Math.PI * 2) / sym;
        double mod = a % sector;
        return mod > sector / 2.0 ? sector - mod : mod;
    }

    /** 1. Mandala / Filigree: radial petals, concentric rings, scroll curls, center rosette. */
    private static int mandala(double dx, double dz, Config cfg,
                               double freq1, double freq2, double phase, double ringPos, double petalSharp) {
        double r = Math.hypot(dx, dz);
        int sym = cfg.symmetry();
        double wa = foldAngle(dx, dz, sym);
        double normA = wa / (Math.PI / sym); // 0 along axis, 1 along diagonal

        // Center jewel / rosette
        if (r < 0.08) return ACCENT;
        if (r < 0.14) return TRIM;

        // Inner lotus petals
        double innerPetal = 0.16 + 0.24 * Math.pow(Math.cos(normA * Math.PI * 0.5), petalSharp);
        if (r < innerPetal) {
            if (Math.abs(r - innerPetal) < 0.045) return TRIM;
            return normA < 0.35 ? PRIMARY : SECONDARY;
        }

        // Filigree scroll / wave ring
        double wave = Math.sin(r * (6.0 + cfg.complexity() * 2.5) * freq1 + normA * Math.PI * freq2 + phase);
        double ringDist = Math.abs(r - ringPos);
        if (ringDist < 0.055) return TRIM;
        if (ringDist < 0.11 + 0.04 * cfg.complexity()) {
            if (wave > 0.35) return PRIMARY;
            if (wave < -0.35) return SECONDARY;
            return BASE;
        }

        // Outer scroll curls / medallions along axes & diagonals
        double scroll = Math.cos(normA * Math.PI * (1.0 + cfg.complexity() * 0.5)) * Math.sin((r - ringPos) * 10.0 * freq1);
        if (r > ringPos + 0.10) {
            if (Math.abs(normA - 0.5) < 0.10 && Math.abs(r - 0.72) < 0.08) return ACCENT;
            if (scroll > 0.42) return PRIMARY;
            if (scroll > 0.18) return SECONDARY;
            if (scroll < -0.55) return TRIM;
        }
        return BASE;
    }

    /** 2. Floral Mosaic: center blossom, diagonal foliage/petals, framed border, corner accents. */
    private static int floral(double dx, double dz, int gx, int gz, int half, Config cfg,
                              double freq1, double phase, int variant) {
        double ax = Math.abs(dx), az = Math.abs(dz);
        double r = Math.hypot(dx, dz);
        double u = Math.max(ax, az), v = Math.min(ax, az); // 8-way fold

        // Outer decorative frame band (for square/octagon floors)
        if (u > 0.86) return TRIM;
        if (u > 0.78 && v > 0.55) return ACCENT;
        if (u > 0.76) return (Math.floorDiv(gx + gz, 2) & 1) == 0 ? SECONDARY : BASE;

        // Center flower (4- or 8-petal)
        double wa = foldAngle(dx, dz, cfg.symmetry());
        double normA = wa / (Math.PI / cfg.symmetry());
        double flowerR = 0.22 + 0.16 * Math.cos(normA * Math.PI);
        if (r < 0.07) return ACCENT;
        if (r < flowerR) {
            if (r > flowerR - 0.045) return TRIM;
            return r < flowerR * 0.55 ? PRIMARY : SECONDARY;
        }

        // Diagonal leaf/vine clusters in the mid-field
        double diag = Math.abs(ax - az);
        double leafWave = Math.sin((ax + az) * (5.0 + cfg.complexity() * 2.0) * freq1 + phase);
        if (diag < 0.18 + 0.05 * cfg.complexity() && r > 0.32 && r < 0.78) {
            if (diag < 0.045) return TRIM;
            return leafWave > 0 ? PRIMARY : SECONDARY;
        }

        // Corner blossoms / cardinal motifs
        double cornerDist = Math.hypot(ax - 0.62, az - 0.62);
        if (cornerDist < 0.14) return cornerDist < 0.06 ? ACCENT : PRIMARY;
        if (variant == 1 && v < 0.08 && u > 0.40 && u < 0.72) return SECONDARY;
        return BASE;
    }

    /** 3. Sunburst / Star: layered N-point stars with stepped gradient rings + glowing center. */
    private static int sunburst(double dx, double dz, Config cfg, double sharp, double phase) {
        double r = Math.hypot(dx, dz);
        if (r < 0.09) return ACCENT;
        int points = cfg.symmetry();
        double wa = foldAngle(dx, dz, points);
        double normA = wa / (Math.PI / points);
        double starFactor = 0.58 + 0.42 * Math.pow(1.0 - normA, sharp);
        double scaled = r / starFactor;

        if (scaled < 0.22) return ACCENT;
        if (scaled < 0.40) return PRIMARY;
        if (scaled < 0.46) return TRIM;
        if (scaled < 0.66) return SECONDARY;
        if (scaled < 0.72) return TRIM;
        if (scaled < 0.90) {
            // Secondary alternating rays in outer band
            double ray = Math.sin(normA * Math.PI * (1 + cfg.complexity()) + phase);
            return ray > 0.2 ? PRIMARY : BASE;
        }
        return BASE;
    }

    /** 4. Crescent / Emblem: bold geometric crescent moon inside a framed medallion. */
    private static int crescent(double dx, double dz, Config cfg, int variant) {
        double r = Math.hypot(dx, dz);
        // Outer double ring
        if (r > 0.88) return TRIM;
        if (r > 0.78) return SECONDARY;
        if (r > 0.72) return TRIM;

        // Crescent moon: inside outer disk, outside offset inner disk
        double ox = variant == 0 ? 0.18 : (variant == 1 ? -0.18 : 0.14);
        double oz = variant == 2 ? 0.14 : 0.0;
        boolean inOuter = r <= 0.62;
        boolean inInner = Math.hypot(dx - ox, dz - oz) <= 0.46;
        if (inOuter && !inInner) return PRIMARY;
        if (inInner) {
            // Subtle textured inner medallion
            double innerR = Math.hypot(dx - ox, dz - oz);
            if (innerR < 0.12 && cfg.complexity() >= 3) return ACCENT;
            return BASE;
        }
        return SECONDARY;
    }

    /** 5. Compass Rose: 8-point nautical star with split light/dark needles and concentric degree ring. */
    private static int compass(double dx, double dz, Config cfg) {
        double r = Math.hypot(dx, dz);
        if (r < 0.08) return ACCENT;
        if (r < 0.14) return TRIM;

        // Outer compass ring with degree ticks
        double ang = Math.atan2(dz, dx);
        if (r > 0.78 && r < 0.88) {
            int sector = (int) Math.floor((ang + Math.PI) / (Math.PI / (cfg.symmetry() * 2)));
            return (sector & 1) == 0 ? TRIM : SECONDARY;
        }

        // 4 primary cardinal needles (long) + 4 diagonal needles (medium), split left/right for 3D bevel look
        double ax = Math.abs(dx), az = Math.abs(dz);
        boolean onCardinal = (ax < 0.24 * (1.0 - r * 0.85) && r < 0.90) || (az < 0.24 * (1.0 - r * 0.85) && r < 0.90);
        if (onCardinal) {
            boolean halfSide = ax < az ? dx >= 0 : dz >= 0;
            return halfSide ? PRIMARY : SECONDARY;
        }
        // Diagonal 45-degree needles
        double u = (dx + dz) * 0.7071, v = (dx - dz) * 0.7071;
        double au = Math.abs(u), av = Math.abs(v);
        boolean onDiag = (au < 0.20 * (1.0 - r * 1.1) && r < 0.68) || (av < 0.20 * (1.0 - r * 1.1) && r < 0.68);
        if (onDiag) {
            boolean halfSide = au < av ? u >= 0 : v >= 0;
            return halfSide ? SECONDARY : TRIM;
        }
        return BASE;
    }

    /** 6. Ornate Tile: repeating framed palace/cathedral tiles with inner diamond and corner jewels. */
    private static int ornateTile(int x, int z, Config cfg, int variant) {
        int period = 5 + cfg.complexity() * 2; // 7, 9, 11, 13, 15 (odd for crisp center)
        int lx = Math.floorMod(x, period), lz = Math.floorMod(z, period);
        int h = period / 2;
        int dx = Math.abs(lx - h), dz = Math.abs(lz - h);

        // Tile frame
        if (lx == 0 || lz == 0) return (lx == 0 && lz == 0) ? ACCENT : TRIM;
        // Center jewel + diamond
        if (dx + dz == 0) return ACCENT;
        if (dx + dz <= h - 2) return (dx + dz == h - 2) ? TRIM : PRIMARY;
        if (variant == 1 && (dx == h - 1 || dz == h - 1)) return SECONDARY;
        return ((dx + dz) == h - 1) ? SECONDARY : BASE;
    }

    /** 7. Royal Medallion: classic diagonal checkerboard hall with a framed central medallion. */
    private static int medallion(double dx, double dz, int x, int z, Config cfg) {
        double r = Math.hypot(dx, dz);
        if (r < 0.09) return ACCENT;
        if (r < 0.28) {
            double wa = foldAngle(dx, dz, cfg.symmetry());
            return wa < (Math.PI / (cfg.symmetry() * 2.0)) ? PRIMARY : SECONDARY;
        }
        if (r < 0.35) return TRIM;
        if (r < 0.44) return PRIMARY;
        if (r < 0.50) return TRIM;
        // Classic diagonal checkerboard outside the medallion
        int tile = Math.max(2, 5 - cfg.complexity() / 2);
        return ((Math.floorDiv(x + z, tile) + Math.floorDiv(x - z, tile)) & 1) == 0 ? BASE : SECONDARY;
    }

    /** 8. Labyrinth / Greek Key: concentric stepped rings with alternating doorways and glowing center. */
    private static int labyrinth(double dx, double dz, int gx, int gz, int half, Config cfg) {
        int ringStep = Math.max(2, 5 - cfg.complexity() / 2);
        int cheb = Math.max(Math.abs(gx), Math.abs(gz));
        if (cheb <= 1) return ACCENT;
        if (cheb == 2) return TRIM;
        int ringIdx = cheb / ringStep;
        boolean onWall = (cheb % ringStep) == 0;
        if (onWall) {
            // Leave symmetric openings on alternating axes per ring
            boolean open = (ringIdx & 1) == 0 ? Math.abs(gx) <= 1 : Math.abs(gz) <= 1;
            if (open) return PRIMARY;
            return TRIM;
        }
        return (ringIdx & 1) == 0 ? BASE : SECONDARY;
    }

    /** 9. Rose Window: gothic stained-glass radial spokes, arched petal compartments, bright accents. */
    private static int roseWindow(double dx, double dz, Config cfg, double freq1) {
        double r = Math.hypot(dx, dz);
        int spokes = cfg.symmetry();
        double wa = foldAngle(dx, dz, spokes);
        double normA = wa / (Math.PI / spokes);

        if (r < 0.10) return ACCENT;
        if (r < 0.16) return TRIM;
        // Stone tracery rings
        if (Math.abs(r - 0.48) < 0.045 || Math.abs(r - 0.82) < 0.045) return TRIM;
        // Radial stone spokes
        if (normA < 0.12 && r < 0.85) return TRIM;
        // Arched stained-glass compartments
        if (r < 0.48) {
            return normA > 0.45 ? PRIMARY : SECONDARY;
        }
        if (r < 0.82) {
            double arch = 0.65 + 0.14 * Math.sin(normA * Math.PI);
            if (Math.abs(r - arch) < 0.045) return TRIM;
            if (r < arch) return normA > 0.35 && normA < 0.65 && Math.abs(r - 0.62) < 0.07 ? ACCENT : PRIMARY;
            return SECONDARY;
        }
        return (Math.sin(normA * Math.PI * freq1) > 0) ? SECONDARY : BASE;
    }

    /** 7. Gradient Fade: organic stepped multi-block dithered blend (moss -> cobble -> stone style). */
    private static int gradient(double dx, double dz, int x, int z, Config cfg, int variant) {
        double t = variant == 0
                ? Math.hypot(dx, dz)                          // radial from center
                : (variant == 1 ? (dx + 1.0) * 0.5            // left to right
                : (dx + dz + 2.0) * 0.25);                    // diagonal
        // Deterministic spatial hash for organic dithered transitions
        int h = (x * 374761393 + z * 668265263 + cfg.seed() * 1442695041);
        h = (h ^ (h >>> 13)) * 1274126177;
        double jitter = (((h ^ (h >>> 16)) & 0xFF) / 255.0 - 0.5) * (0.12 + cfg.complexity() * 0.04);
        double v = Math.max(0.0, Math.min(0.999, t + jitter));
        if (v < 0.20) return ACCENT;
        if (v < 0.42) return PRIMARY;
        if (v < 0.65) return SECONDARY;
        if (v < 0.85) return BASE;
        return TRIM;
    }

    /** 10. Herringbone: classic angled interlocking plank chevron pattern. */
    private static int herringbone(int x, int z, Config cfg) {
        int len = 2 + cfg.complexity(); // 3..7
        int u = Math.floorMod(x + z, len * 2);
        int v = Math.floorMod(x - z, len * 2);
        boolean horiz = u < len;
        if (horiz) {
            return (v % 2 == 0) ? PRIMARY : BASE;
        }
        return (u % 2 == 0) ? SECONDARY : BASE;
    }

    // -------------------------------------------------------------------------
    // Plank orientation (blocks with an axis: logs, stripped logs, basalt, pillars, bamboo blocks)
    // -------------------------------------------------------------------------

    /** {@link #axisMap} value: the block keeps its default (upright) axis. */
    public static final int AXIS_DEFAULT = 0;
    /** {@link #axisMap} value: the plank runs along X (east-west). */
    public static final int AXIS_X = 1;
    /** {@link #axisMap} value: the plank runs along Z (north-south). */
    public static final int AXIS_Z = 2;

    /**
     * Which way each plank of a wood floor runs, so blocks with an axis (logs, basalt, pillars) lie with their grain
     * woven: {@link #AXIS_X} or {@link #AXIS_Z} on the plank cells of {@link Style#PARQUET} and {@link Style#HERRINGBONE},
     * and of a {@link Style#COMPOSED} floor's parquet or herringbone field; {@link #AXIS_DEFAULT} everywhere else (grout,
     * trim, frames, focal points, lights, empty cells). Basketweave squares alternate X and Z like a checkerboard;
     * herringbone planks alternate with their neighbors, as the arms of each L do.
     *
     * @param grid the floor {@link #generate} made for {@code cfg} ({@code depth x width})
     * @return a {@code depth x width} grid of axis values
     */
    public static int[][] axisMap(Config cfg, int[][] grid) {
        int d = grid.length, w = d == 0 ? 0 : grid[0].length;
        int[][] axes = new int[d][w];
        if (d == 0 || w == 0) return axes;
        switch (cfg.style()) {
            case PARQUET -> {
                int tile = 3 + cfg.complexity();
                for (int z = 0; z < d; z++)
                    for (int x = 0; x < w; x++) {
                        int v = grid[z][x];
                        if (v != PRIMARY && v != SECONDARY) continue;
                        int lx = Math.floorMod(x, tile), lz = Math.floorMod(z, tile);
                        if (lx == 0 || lz == 0) continue; // tile grout
                        // A flipped square's stripes change along x: its planks run along z
                        boolean flip = ((Math.floorDiv(x, tile) + Math.floorDiv(z, tile)) & 1) == 0;
                        axes[z][x] = flip ? AXIS_Z : AXIS_X;
                    }
            }
            case HERRINGBONE -> {
                int len = 2 + cfg.complexity();
                for (int z = 0; z < d; z++)
                    for (int x = 0; x < w; x++) {
                        int v = grid[z][x];
                        if (v == EMPTY || v == TRIM || v == ACCENT) continue;
                        axes[z][x] = Math.floorMod(x + z, len * 2) < len ? AXIS_X : AXIS_Z;
                    }
            }
            case COMPOSED -> {
                ComposerConfig cc = cfg.composerOrSeeded();
                if (cc.field() != FieldStyle.PARQUET && cc.field() != FieldStyle.HERRINGBONE) break;
                if (d != cfg.depth() || w != cfg.width()) break;
                boolean[][] pattern = layered(cfg, cc).pattern();
                int cx = w / 2, cz = d / 2;
                boolean evenX = (w & 1) == 0, evenZ = (d & 1) == 0;
                for (int z = 0; z < d; z++)
                    for (int x = 0; x < w; x++) {
                        int v = grid[z][x];
                        if (!pattern[z][x] || (v != BASE && v != SECONDARY)) continue;
                        axes[z][x] = composedFieldAxis(cc.field(), x - cx, z - cz, cfg.complexity(), evenX, evenZ);
                    }
            }
            default -> { }
        }
        return axes;
    }

    /** The plank axis of a composed parquet or herringbone field cell at (lx, lz) from the room's center. */
    private static int composedFieldAxis(FieldStyle field, int lx, int lz, int complexity, boolean evenX, boolean evenZ) {
        if (field == FieldStyle.PARQUET) {
            int t = complexity <= 2 ? 2 : 3;
            // "across" squares stack their planks in rows (the plank index changes along z): they run along x
            return parquetCell(lx, lz, t, evenX, evenZ)[0] == 1 ? AXIS_X : AXIS_Z;
        }
        int len = complexity <= 2 ? 2 : 3;
        // Neighboring herringbone planks are square to each other: even planks run along x, odd along z
        return (herringbonePlank(lx, lz, len, evenX, evenZ) & 1) == 0 ? AXIS_X : AXIS_Z;
    }

    /** 11. Parquet: alternating horizontal & vertical basketweave wood/stone squares. */
    private static int parquet(int x, int z, Config cfg) {
        int tile = 3 + cfg.complexity(); // 4..8
        int tx = Math.floorDiv(x, tile), tz = Math.floorDiv(z, tile);
        int lx = Math.floorMod(x, tile), lz = Math.floorMod(z, tile);
        if (lx == 0 && lz == 0) return ACCENT;
        if (lx == 0 || lz == 0) return TRIM;
        boolean flip = ((tx + tz) & 1) == 0;
        int stripe = flip ? lx : lz;
        return (stripe & 1) == 0 ? PRIMARY : SECONDARY;
    }

    /** 12. Rug / Runner: framed palace carpet with inner border, corner motifs & center medallion. */
    private static int rugRunner(double dx, double dz, int x, int z, int w, int d, Config cfg) {
        int edge = Math.min(Math.min(x, w - 1 - x), Math.min(z, d - 1 - z));
        if (edge == 0) return BASE;
        if (edge == 1) return TRIM;
        if (edge == 2) return ((Math.min(x, w - 1 - x) + Math.min(z, d - 1 - z)) & 1) == 0 ? ACCENT : SECONDARY; // folded, so it mirrors
        if (edge == 3) return TRIM;
        double r = Math.hypot(dx, dz);
        if (r < 0.10) return ACCENT;
        if (r < 0.24) return TRIM;
        if (r < 0.42) {
            double wa = foldAngle(dx, dz, cfg.symmetry());
            return wa < (Math.PI / (cfg.symmetry() * 2.0)) ? SECONDARY : PRIMARY;
        }
        return PRIMARY;
    }

    /**
     * Procedural architectural floor composer: stacks seed-driven symmetric geometric layers
     * (field, outer band, petals/stars/arches/filigree/jewels, centerpiece) with automatic
     * trim outlining so every seed produces a crisp, unique, intentional mosaic.
     */
    private static void generateProcedural(int[][] grid, Config cfg, Random rng) {
        int d = grid.length;
        int w = grid[0].length;
        double halfW = (w - 1) / 2.0;
        double halfD = (d - 1) / 2.0;
        int sym = cfg.symmetry();

        // 1. Background field (0 = solid, 1 = subtle checker, 2 = diagonal checker, 3 = radial rays)
        int fieldType = rng.nextInt(4);
        int fieldScale = 2 + rng.nextInt(3);

        // 2. Choose 2..4 radial layers based on complexity
        int layerCount = Math.min(4, 1 + cfg.complexity());
        int[] layerKind = new int[layerCount];     // 0=petal, 1=star, 2=arch_band, 3=filigree, 4=spokes, 5=ring
        double[] rMin = new double[layerCount];
        double[] rMax = new double[layerCount];
        double[] pSharp = new double[layerCount];
        int[] pColor = new int[layerCount];
        int[] pAltColor = new int[layerCount];
        boolean[] pBevel = new boolean[layerCount];
        int[] pSym = new int[layerCount];

        double cursor = 0.88;
        for (int i = 0; i < layerCount; i++) {
            layerKind[i] = rng.nextInt(6);
            double band = 0.16 + rng.nextDouble() * 0.16;
            rMax[i] = cursor;
            rMin[i] = Math.max(0.16, cursor - band);
            cursor = rMin[i] - (0.02 + rng.nextDouble() * 0.05);
            pSharp[i] = 0.6 + rng.nextDouble() * 1.4;
            pColor[i] = (i & 1) == 0 ? PRIMARY : SECONDARY;
            pAltColor[i] = (i & 1) == 0 ? SECONDARY : PRIMARY;
            pBevel[i] = rng.nextBoolean();
            pSym[i] = rng.nextBoolean() ? sym : Math.max(4, sym / 2);
            if (cursor < 0.22) {
                layerCount = i + 1;
                break;
            }
        }

        // 3. Optional symmetric jewel accents
        boolean hasJewels = rng.nextBoolean();
        double jewelR = 0.55 + rng.nextDouble() * 0.22;
        boolean jewelOnDiag = rng.nextBoolean();

        // 4. Centerpiece style (0 = diamond jewel, 1 = mini star, 2 = ringed core)
        int centerStyle = rng.nextInt(3);
        boolean autoOutline = rng.nextInt(3) != 0; // 2/3 chance of crisp trim outlines between primary & base

        for (int z = 0; z < d; z++) {
            for (int x = 0; x < w; x++) {
                double dx = (x - halfW) / (halfW + 0.5);
                double dz = (z - halfD) / (halfD + 0.5);
                if (!inOutline(cfg.outline(), dx, dz, sym)) {
                    grid[z][x] = EMPTY;
                    continue;
                }
                double r = Math.hypot(dx, dz);
                double wa = foldAngle(dx, dz, sym);
                double normA = wa / (Math.PI / sym);

                // Background field
                int val = switch (fieldType) {
                    case 1 -> ((Math.floorDiv(x, fieldScale) + Math.floorDiv(z, fieldScale)) & 1) == 0 ? BASE : SECONDARY;
                    case 2 -> ((Math.floorDiv(x + z, fieldScale) + Math.floorDiv(x - z, fieldScale)) & 1) == 0 ? BASE : SECONDARY;
                    case 3 -> (normA < 0.25 && r > 0.35) ? SECONDARY : BASE;
                    default -> BASE;
                };

                // Apply layers from outer to inner
                for (int i = 0; i < layerCount; i++) {
                    double lwa = foldAngle(dx, dz, pSym[i]);
                    double lNorm = lwa / (Math.PI / pSym[i]);
                    double lo = rMin[i], hi = rMax[i], mid = (lo + hi) * 0.5;

                    switch (layerKind[i]) {
                        case 0 -> { // Petal / lotus
                            double edge = lo + (hi - lo) * Math.pow(Math.cos(lNorm * Math.PI * 0.5), pSharp[i]);
                            if (r <= edge && r >= lo * 0.75) {
                                if (Math.abs(r - edge) < 0.045) val = TRIM;
                                else val = pBevel[i] && lNorm < 0.4 ? pAltColor[i] : pColor[i];
                            }
                        }
                        case 1 -> { // Star points
                            double edge = lo + (hi - lo) * Math.pow(1.0 - lNorm, pSharp[i]);
                            if (r <= edge && r >= lo * 0.7) {
                                val = pBevel[i] && lNorm < 0.45 ? pColor[i] : pAltColor[i];
                            }
                        }
                        case 2 -> { // Arched / scalloped band
                            double arch = mid + (hi - lo) * 0.45 * Math.sin(lNorm * Math.PI);
                            if (r >= lo && r <= arch) {
                                if (Math.abs(r - arch) < 0.045 || Math.abs(r - lo) < 0.04) val = TRIM;
                                else val = pColor[i];
                            }
                        }
                        case 3 -> { // Filigree wave band
                            if (r >= lo && r <= hi) {
                                double wave = Math.cos((r - lo) / (hi - lo) * Math.PI * 2.0) * Math.cos(lNorm * Math.PI * 2.0);
                                if (wave > 0.25) val = pColor[i];
                                else if (wave < -0.45) val = TRIM;
                            }
                        }
                        case 4 -> { // Radial spokes + rim
                            if (r >= lo && r <= hi) {
                                if (Math.abs(r - hi) < 0.04 || Math.abs(r - lo) < 0.04) val = TRIM;
                                else if (lNorm < 0.14) val = TRIM;
                                else if (lNorm > 0.4 && lNorm < 0.6) val = pColor[i];
                            }
                        }
                        default -> { // Framed ring
                            if (r >= lo && r <= hi) {
                                if (Math.abs(r - hi) < 0.04 || Math.abs(r - lo) < 0.04) val = TRIM;
                                else val = (lNorm < 0.5) ? pColor[i] : pAltColor[i];
                            }
                        }
                    }
                }

                // Symmetric jewels
                if (hasJewels) {
                    double targetA = jewelOnDiag ? 1.0 : 0.0;
                    double dJewel = Math.hypot(r - jewelR, (normA - targetA) * jewelR * (Math.PI / sym));
                    if (dJewel < 0.055) val = ACCENT;
                    else if (dJewel < 0.095) val = TRIM;
                }

                // Centerpiece
                switch (centerStyle) {
                    case 0 -> {
                        if (Math.abs(dx) + Math.abs(dz) < 0.11) val = ACCENT;
                        else if (Math.abs(dx) + Math.abs(dz) < 0.17) val = TRIM;
                    }
                    case 1 -> {
                        double cStar = 0.18 * (0.55 + 0.45 * (1.0 - normA));
                        if (r < 0.07) val = ACCENT;
                        else if (r < cStar) val = PRIMARY;
                    }
                    default -> {
                        if (r < 0.08) val = ACCENT;
                        else if (r < 0.15) val = TRIM;
                    }
                }

                grid[z][x] = val;
            }
        }

        // Auto-outline pass: crisp 1-block trim where PRIMARY meets BASE
        if (autoOutline) {
            boolean[][] outlineCells = new boolean[d][w];
            for (int z = 1; z < d - 1; z++) {
                for (int x = 1; x < w - 1; x++) {
                    if (grid[z][x] != BASE) continue;
                    if (grid[z - 1][x] == PRIMARY || grid[z + 1][x] == PRIMARY
                            || grid[z][x - 1] == PRIMARY || grid[z][x + 1] == PRIMARY) {
                        outlineCells[z][x] = true;
                    }
                }
            }
            for (int z = 1; z < d - 1; z++)
                for (int x = 1; x < w - 1; x++)
                    if (outlineCells[z][x]) grid[z][x] = TRIM;
        }
    }

    // -------------------------------------------------------------------------
    // Layered composer (Style.COMPOSED)
    // -------------------------------------------------------------------------

    /**
     * Most of a composed floor that may be framing (TRIM + PRIMARY) before details are dropped. The aim is
     * about 20%; wall skirting alone is a quarter of a 15 x 15 room, hence the headroom. Pattern layers the
     * player picked (a tile field's own shading and dots, the Greek key band) count as field here: the cap
     * trims optional detail, never the pattern itself. See {@link #composedBalance}.
     */
    public static final double MAX_FRAMING = 0.32;
    /** Most of a composed floor that may be accent. */
    public static final double MAX_ACCENT = 0.12;
    /**
     * Detail levels: 4 everything; 3 no primary bands, focal at 80%; 2 focal at 60%; 1 focal reduced to a
     * jewel; 0 no frame either.
     */
    private static final int TOP_LEVEL = 4;
    /** Returned by a focal shape for a cell it leaves to the layers below. */
    private static final int KEEP = -2;
    private static final int[][] BAYER4 = {{0, 8, 2, 10}, {12, 4, 14, 6}, {3, 11, 1, 9}, {15, 7, 13, 5}};
    /** Smallest short side that fits a Greek key band (one full key each side of every wall's middle). */
    public static final int GREEK_KEY_MIN = 23;
    /** Width of the Greek key band, wall ring included, and the length of one key along it. */
    private static final int KEY_BAND = 5, KEY_PERIOD = 6;
    /** Octagon-and-dot repeat; hidden lights use it too so they sit in octagon centers. */
    private static final int OCTAGON_PERIOD = 6;

    /** A composed floor and which of its cells a pattern layer drew. */
    private record Layers(int[][] grid, boolean[][] pattern) {}

    /**
     * Shares of a floor's filled cells, by the 70/20/10 rule: {@code {field, framing, accent}} where field is
     * BASE + SECONDARY + WEAR, framing is PRIMARY + TRIM and accent is ACCENT. All 0 for an empty grid.
     */
    public static double[] balance(int[][] grid) {
        return balance(grid, null);
    }

    /** {@link #balance(int[][])}, counting PRIMARY and TRIM cells marked in {@code pattern} as field. */
    public static double[] balance(int[][] grid, @Nullable boolean[][] pattern) {
        int field = 0, framing = 0, accent = 0;
        for (int z = 0; z < grid.length; z++) {
            for (int x = 0; x < grid[z].length; x++) {
                switch (grid[z][x]) {
                    case BASE, SECONDARY, WEAR -> field++;
                    case PRIMARY, TRIM -> {
                        if (pattern != null && pattern[z][x]) field++;
                        else framing++;
                    }
                    case ACCENT -> accent++;
                    default -> { }
                }
            }
        }
        double total = field + framing + accent;
        if (total == 0) return new double[3];
        return new double[]{field / total, framing / total, accent / total};
    }

    /**
     * A composed room floor: always the full {@code width x depth} rectangle (the outline is not used).
     * Layers, bottom to top: field, frame, focal point(s), skirting ({@code border}), hidden lights. Detail is
     * dropped a level at a time (primary bands, then focal size, then the frame) until framing is at most
     * {@link #MAX_FRAMING} and accent at most {@link #MAX_ACCENT}, so small rooms stay calm too.
     */
    public static int[][] compose(Config cfg, ComposerConfig cc) {
        return layered(cfg, cc).grid();
    }

    /**
     * The shares {@link #compose} holds to {@link #MAX_FRAMING} and {@link #MAX_ACCENT}: {@link #balance(int[][])}
     * of the composed floor with pattern-layer cells counted as field.
     */
    public static double[] composedBalance(Config cfg) {
        Layers l = layered(cfg, cfg.composerOrSeeded());
        return balance(l.grid(), l.pattern());
    }

    private static Layers layered(Config cfg, ComposerConfig cc) {
        Layers l = null;
        for (int level = TOP_LEVEL; level >= 0; level--) {
            l = composeAt(cfg, cc, level);
            double[] b = balance(l.grid(), l.pattern());
            if (b[1] <= MAX_FRAMING && b[2] <= MAX_ACCENT) break;
        }
        return l;
    }

    private static Layers composeAt(Config cfg, ComposerConfig cc, int level) {
        int w = cfg.width(), d = cfg.depth();
        int cx = w / 2, cz = d / 2;
        int shortSide = Math.min(w, d);
        boolean alongX = w > d;
        int[][] grid = new int[d][w];
        boolean[][] focalMask = new boolean[d][w];
        // Cells a pattern layer (field, Greek key) drew last; the balance counts them as field
        boolean[][] pattern = new boolean[d][w];

        // 1. The field
        // An even side has its center between two blocks: lx is 0 on the first block past it, and fx is the
        // true offset (half a block off), which the fields that mirror use
        boolean evenX = (w & 1) == 0, evenZ = (d & 1) == 0;
        int maxEdge = (shortSide - 1) / 2;
        for (int z = 0; z < d; z++)
            for (int x = 0; x < w; x++) {
                grid[z][x] = field(cc.field(), x - cx, z - cz, x - (w - 1) / 2.0, evenX, evenZ, edge(x, z, w, d), maxEdge, cfg);
                pattern[z][x] = true;
            }

        // 2. Frame
        int inset = shortSide >= 27 ? 3 : 2;
        if (level >= 1) frame(grid, pattern, cc.frame(), inset, level, alongX);

        // 3. Focal point(s), one per square bay
        if (cc.focal() != FocalStyle.NONE) {
            int radius = focalRadius(shortSide, cfg.complexity(), level);
            for (double[] c : focalPoints(w, d)) {
                for (int z = Math.max(0, (int) Math.floor(c[1] - radius - 1)); z <= Math.min(d - 1, (int) Math.ceil(c[1] + radius + 1)); z++) {
                    for (int x = Math.max(0, (int) Math.floor(c[0] - radius - 1)); x <= Math.min(w - 1, (int) Math.ceil(c[0] + radius + 1)); x++) {
                        focalMask[z][x] = true;
                        int v = focal(cc.focal(), x - c[0], z - c[1], radius);
                        if (v != KEEP) {
                            grid[z][x] = v;
                            pattern[z][x] = false;
                        }
                    }
                }
            }
        }

        // 4. Skirting along the walls
        if (cfg.border()) {
            applyBorder(grid);
            for (int z = 0; z < d; z++)
                for (int x = 0; x < w; x++)
                    if (edge(x, z, w, d) == 0) pattern[z][x] = false;
        }

        // 5. Hidden lights on a symmetric grid (in the octagon centers of an octagon-and-dot field)
        boolean octagons = cc.field() == FieldStyle.OCTAGON_DOT;
        int spacing = cc.lightSpacing() == 0 && octagons ? OCTAGON_PERIOD : cc.lightSpacing();
        if (cc.hiddenLighting()) placeLights(grid, focalMask, spacing, octagons);

        // 6. Wear: coherent patches of worn base, clear of every line, motif and light
        if (cc.field() == FieldStyle.WEATHERED) weather(grid, pattern, cfg.seed());
        return new Layers(grid, pattern);
    }

    /** Share of the field clear of every other layer that the wear patches aim to cover (small patches are then dropped). */
    private static final double WEAR_SHARE = 0.20;
    /** Sides shorter than this get wear mirrored across their center line. */
    private static final int WEAR_FOLD = 12;
    /** The smallest wear patch kept, in blocks (a lone speckle reads as noise, not wear). */
    private static final int WEAR_MIN_PATCH = 4;

    /**
     * Subtle seeded wear for a weathered field: BASE cells turn {@link #WEAR} where smooth two-scale noise is highest
     * (about {@link #WEAR_SHARE} of the field), in connected patches of at least {@link #WEAR_MIN_PATCH} blocks, and
     * never on or touching a trim line, primary band, accent or any other layer. The same seed always gives the same
     * patches. They are not mirrored, except across a side under {@link #WEAR_FOLD} blocks: in a corridor a patch on
     * one side only looks like a mistake.
     */
    private static void weather(int[][] g, boolean[][] pattern, int seed) {
        int d = g.length, w = g[0].length;
        double midX = (w - 1) / 2.0, midZ = (d - 1) / 2.0;
        double[][] noise = new double[d][w];
        boolean[][] clear = new boolean[d][w];
        List<Double> values = new ArrayList<>();
        for (int z = 0; z < d; z++)
            for (int x = 0; x < w; x++) {
                double fx = w < WEAR_FOLD ? Math.abs(x - midX) : x - midX, fz = d < WEAR_FOLD ? Math.abs(z - midZ) : z - midZ;
                noise[z][x] = 0.7 * smoothNoise(fx / 5.5, fz / 5.5, seed) + 0.3 * smoothNoise(fx / 2.7 + 17.3, fz / 2.7 + 9.1, seed + 1013);
                if (g[z][x] != BASE || !pattern[z][x]) continue;
                // Clear: nothing but field in the 3 x 3 around it
                boolean ok = true;
                for (int zz = Math.max(0, z - 1); zz <= Math.min(d - 1, z + 1) && ok; zz++)
                    for (int xx = Math.max(0, x - 1); xx <= Math.min(w - 1, x + 1); xx++)
                        if (g[zz][xx] != BASE) { ok = false; break; }
                clear[z][x] = ok;
                if (ok) values.add(noise[z][x]);
            }
        if (values.isEmpty()) return;
        values.sort(null);
        double threshold = values.get(Math.min(values.size() - 1, (int) Math.floor(values.size() * (1 - WEAR_SHARE))));

        boolean[][] wear = new boolean[d][w];
        for (int z = 0; z < d; z++)
            for (int x = 0; x < w; x++) wear[z][x] = clear[z][x] && noise[z][x] >= threshold;

        // Drop patches too small to read as wear
        boolean[][] seen = new boolean[d][w];
        for (int z = 0; z < d; z++)
            for (int x = 0; x < w; x++) {
                if (!wear[z][x] || seen[z][x]) continue;
                List<int[]> patch = new ArrayList<>();
                List<int[]> open = new ArrayList<>();
                open.add(new int[]{x, z});
                seen[z][x] = true;
                while (!open.isEmpty()) {
                    int[] c = open.remove(open.size() - 1);
                    patch.add(c);
                    int[][] near = {{c[0] + 1, c[1]}, {c[0] - 1, c[1]}, {c[0], c[1] + 1}, {c[0], c[1] - 1}};
                    for (int[] n : near)
                        if (n[0] >= 0 && n[1] >= 0 && n[0] < w && n[1] < d && wear[n[1]][n[0]] && !seen[n[1]][n[0]]) {
                            seen[n[1]][n[0]] = true;
                            open.add(n);
                        }
                }
                if (patch.size() >= WEAR_MIN_PATCH) for (int[] c : patch) g[c[1]][c[0]] = WEAR;
            }
    }

    /** Smooth value noise in 0..1 (smoothstep between hashed lattice points). */
    private static double smoothNoise(double x, double z, int seed) {
        int x0 = (int) Math.floor(x), z0 = (int) Math.floor(z);
        double tx = x - x0, tz = z - z0;
        tx = tx * tx * (3 - 2 * tx);
        tz = tz * tz * (3 - 2 * tz);
        double a = hash01(x0, z0, seed), b = hash01(x0 + 1, z0, seed);
        double c = hash01(x0, z0 + 1, seed), e = hash01(x0 + 1, z0 + 1, seed);
        return (a + (b - a) * tx) * (1 - tz) + (c + (e - c) * tx) * tz;
    }

    /** Blocks from (x, z) to the nearest wall (0 on the outer ring). */
    private static int edge(int x, int z, int w, int d) {
        return Math.min(Math.min(x, w - 1 - x), Math.min(z, d - 1 - z));
    }

    /**
     * The field value at (lx, lz) from the room's center. {@code fx} is the true x offset (half a block off on an
     * even side), {@code evenX} / {@code evenZ} say which sides have their center between two blocks (their
     * {@code lx} / {@code lz} then count from the first block past it, so a mirror is {@code -1 - l}).
     */
    private static int field(FieldStyle style, int lx, int lz, double fx, boolean evenX, boolean evenZ,
                             int edge, int maxEdge, Config cfg) {
        return switch (style) {
            case PLAIN, WEATHERED -> BASE; // wear is a pass over the finished floor, see weather
            case PARQUET -> {
                int t = cfg.complexity() <= 2 ? 2 : 3;
                int[] cell = parquetCell(lx, lz, t, evenX, evenZ);
                yield (cell[1] & 1) == 1 ? SECONDARY : BASE;
            }
            case HERRINGBONE -> {
                int len = cfg.complexity() <= 2 ? 2 : 3;
                yield (herringbonePlank(lx, lz, len, evenX, evenZ) & 1) == 0 ? BASE : SECONDARY;
            }
            case DIAGONAL_TILE -> {
                int t = cfg.complexity() <= 2 ? 2 : 3;
                double fz = evenZ ? lz + 0.5 : lz;
                yield ((int) (Math.floor((fx + fz) / t) + Math.floor((fx - fz) / t)) & 1) == 0 ? BASE : SECONDARY;
            }
            case GRADIENT -> {
                double t = maxEdge <= 0 ? 1 : Math.min(1.0, (double) edge / maxEdge);
                // Dithered on the folded coordinates so the fade mirrors across both center lines
                double threshold = (BAYER4[foldIndex(lz, evenZ) & 3][foldIndex(lx, evenX) & 3] + 0.5) / 16.0;
                yield threshold < (1 - t) * 0.7 ? SECONDARY : BASE;
            }
            case TUMBLING_BLOCK -> tumblingBlock(fx, lz, cfg.complexity() >= 4 ? 4 : 3);
            case OCTAGON_DOT -> octagonDot(lx, lz, evenX, evenZ);
        };
    }

    /** Distance index from the center line: |l| on an odd side, the block count past it on an even side (0, 0, 1, 1...). */
    private static int foldIndex(int l, boolean even) {
        return even ? (l < 0 ? -l - 1 : l) : Math.abs(l);
    }

    /** Offset of the parquet tiling: a tile centered on the room, or a tile edge on the center line of an even side. */
    private static int tileOffset(int t, boolean even) {
        return even && (t & 1) == 1 ? 0 : t / 2;
    }

    /**
     * Parquet cell: {@code {across (1/0), plank index}}. Squares of {@code t x t} alternate, and the tiling is centered:
     * a tile sits on the center of an odd side, and an even side has a tile edge on its center line (or a tile
     * straddling it when {@code t} is even).
     */
    private static int[] parquetCell(int lx, int lz, int t, boolean evenX, boolean evenZ) {
        int ox = lx + tileOffset(t, evenX), oz = lz + tileOffset(t, evenZ);
        boolean across = ((Math.floorDiv(ox, t) + Math.floorDiv(oz, t)) & 1) == 0;
        int plank = across ? Math.floorMod(oz, t) : Math.floorMod(ox, t);
        return new int[]{across ? 1 : 0, plank};
    }

    /** Which plank of a herringbone field a cell is on (its parity is the colour and the grain). Mirrors on both center lines. */
    private static int herringbonePlank(int lx, int lz, int len, boolean evenX, boolean evenZ) {
        int zig = Math.abs(Math.floorMod(foldIndex(lz, evenZ), 2 * len) - len);
        return Math.floorDiv(foldIndex(lx, evenX) + zig, len);
    }

    /**
     * One cell of a tumbling-block field of cubes {@code 4s} wide, drawn with 2:1 isometric slopes. Each cube is a
     * hexagon around a lattice point, (4s, 0) and (2s, 3s) apart: its top face is the rhombus above the point, its
     * left and right faces the parallelograms below. Cells are sampled half a block down so the rhombus rows run
     * 1, 5, 9, 9, 5, 1 (s = 3); cells on a face boundary go to a side face, which keeps the tops crisp. {@code fx} is
     * the cell's x offset from the room's center: a lattice point is on the center line, so on an even side (half a
     * block off) the top faces are even wide and still mirror.
     */
    private static int tumblingBlock(double fx, int lz, int s) {
        double zc = lz + 0.5;
        int j0 = (int) Math.floor(zc / (3.0 * s));
        int side = -1;
        for (int j = j0 - 2; j <= j0 + 2; j++) {
            double x1 = fx - 2.0 * s * j;
            double z = zc - 3.0 * s * j;
            int i0 = (int) Math.floor(x1 / (4 * s));
            for (int i = i0 - 1; i <= i0 + 2; i++) {
                double x = x1 - 4.0 * s * i;
                if (Math.abs(x) / 2.0 + Math.abs(z + s) < s) return BASE;
                if (side >= 0) continue;
                if (x >= -2 * s && x < 0 && x / 2.0 <= z && z <= x / 2.0 + 2 * s) side = SECONDARY;
                else if (x >= 0 && x < 2 * s && -x / 2.0 <= z && z <= -x / 2.0 + 2 * s) side = PRIMARY;
            }
        }
        return side < 0 ? BASE : side;
    }

    /**
     * One cell of an octagon-and-dot field. Octagons repeat every {@link #OCTAGON_PERIOD} blocks with one on the room's
     * center: 5 wide on an odd side with a 1 wide grout, 4 wide on an even side (center between blocks) with a 2 wide
     * grout, so the field mirrors either way.
     */
    private static int octagonDot(int lx, int lz, boolean evenX, boolean evenZ) {
        int ax = octagonLevel(lx, evenX), az = octagonLevel(lz, evenZ);
        int gx = evenX ? 2 : 3, gz = evenZ ? 2 : 3; // grout level on each side
        if (ax == gx && az == gz) return PRIMARY;                                          // dot center
        if ((ax == gx && az == gz - 1) || (ax == gx - 1 && az == gz)) return TRIM;          // dot arms
        if (ax == gx || az == gz || (ax == gx - 1 && az == gz - 1)) return SECONDARY;      // grout, cut corners
        return BASE;
    }

    /** Distance level from the nearest octagon center: 0 at the center, up to the grout level (3 odd, 2 even). */
    private static int octagonLevel(int l, boolean even) {
        int m = Math.floorMod(l, OCTAGON_PERIOD);
        return even ? Math.min(m, OCTAGON_PERIOD - 1 - m) : Math.min(m, OCTAGON_PERIOD - m);
    }

    /** Deterministic 0..1 noise per cell and seed. */
    private static double hash01(int x, int z, int seed) {
        int h = x * 374761393 + z * 668265263 + seed * 1442695041;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFF) / 65536.0;
    }

    /**
     * Draws the frame layer: lines {@code inset} blocks from the walls (primary bands only at the top level), or
     * the Greek key band, which is a pattern layer and marked so in {@code pattern}. A frame that cannot fit its
     * room without touching the skirting or itself (a corridor 5 or 6 wide, a corner boss bigger than the floor
     * allows) is left out, so narrow rooms never get lines on top of each other.
     */
    private static void frame(int[][] g, boolean[][] pattern, FrameStyle style, int inset, int level, boolean alongX) {
        if (style == FrameStyle.NONE) return;
        int d = g.length, w = g[0].length, shortSide = Math.min(w, d);
        if (style == FrameStyle.GREEK_KEY) {
            if (shortSide < GREEK_KEY_MIN) {
                frame(g, pattern, FrameStyle.INSET_BORDER, inset, level, alongX);
                return;
            }
            greekKey(g, pattern);
            return;
        }
        double midX = (w - 1) / 2.0, midZ = (d - 1) / 2.0;
        boolean bands = level >= TOP_LEVEL && shortSide >= 19;
        int runnerHalf = Math.max(1, (int) Math.round(shortSide * 0.1));
        // Bosses sit far enough in to leave a field gap between them and the skirting
        int boss = bands ? 2 : 1;
        int bossLine = Math.max(inset, boss + 2);
        boolean fits = switch (style) {
            case INSET_BORDER, DOUBLE_PINSTRIPE -> shortSide >= 2 * inset + 3;
            case CORNER_BOSSES -> shortSide >= 2 * (bossLine + boss) + 3; // a gap between the two bosses of a wall
            case RUNNER -> shortSide >= 2 * (runnerHalf + 2) + 1;           // a gap each side between runner and skirting
            default -> true;
        };
        if (!fits) return;
        // The runner is centered: odd across a block, even across a block edge; whole lozenges are spread along it
        boolean evenAcross = ((alongX ? d : w) & 1) == 0;
        double runnerEdge = evenAcross ? runnerHalf + 0.5 : runnerHalf;
        int span = (alongX ? w : d) - 2 * (inset + 1);
        int lozenges = Math.max(1, span / (2 * runnerHalf + 2));
        double pitch = (double) span / lozenges;
        for (int z = 0; z < d; z++) {
            for (int x = 0; x < w; x++) {
                int e = edge(x, z, w, d);
                int v = KEEP;
                switch (style) {
                    case INSET_BORDER -> {
                        if (e == inset) v = TRIM;
                        else if (bands && e == inset + 1) v = PRIMARY;
                    }
                    case DOUBLE_PINSTRIPE -> {
                        if (e == inset) v = TRIM;
                        else if (level >= TOP_LEVEL && e == inset + 2) v = PRIMARY;
                    }
                    case CORNER_BOSSES -> {
                        if (e == bossLine) v = TRIM;
                    }
                    case RUNNER -> {
                        double across = Math.abs(alongX ? z - midZ : x - midX);
                        double along = alongX ? x - midX : z - midZ;
                        int toEnd = alongX ? Math.min(x, w - 1 - x) : Math.min(z, d - 1 - z);
                        if (across > runnerEdge || toEnd < inset) break;
                        if (across == runnerEdge || toEnd == inset) v = TRIM;
                        else if (level >= TOP_LEVEL && lozenge(across, along, runnerHalf, lozenges, pitch)) v = PRIMARY;
                        else v = SECONDARY;
                    }
                    default -> { }
                }
                if (v != KEEP) {
                    g[z][x] = v;
                    pattern[z][x] = false;
                }
            }
        }
        if (style == FrameStyle.CORNER_BOSSES) {
            int[] xs = {bossLine, w - 1 - bossLine}, zs = {bossLine, d - 1 - bossLine};
            for (int bx : xs) {
                for (int bz : zs) {
                    for (int z = bz - boss; z <= bz + boss; z++) {
                        for (int x = bx - boss; x <= bx + boss; x++) {
                            if (x < 0 || z < 0 || x >= w || z >= d) continue;
                            int c = Math.max(Math.abs(x - bx), Math.abs(z - bz));
                            g[z][x] = c == boss ? TRIM : c == 0 ? ACCENT : PRIMARY;
                            pattern[z][x] = false;
                        }
                    }
                }
            }
        }
    }

    /**
     * Whether a runner cell is inside one of its lozenges: {@code count} of them {@code pitch} apart along the runner,
     * mirrored about the room's middle, each a diamond of radius {@code runnerHalf - 0.5} (so whole lozenges fit
     * between the runner's ends whatever its length).
     */
    private static boolean lozenge(double across, double along, int runnerHalf, int count, double pitch) {
        double dist = Double.MAX_VALUE;
        for (int k = 0; k < count; k++) dist = Math.min(dist, Math.abs(along - (k - (count - 1) / 2.0) * pitch));
        return across + dist <= runnerHalf - 0.5;
    }

    /** How far block {@code i} of a side {@code n} long is from its center line: |i - n/2| odd, 0, 0, 1, 1... even. */
    private static int foldDistance(int i, int n) {
        return (n & 1) == 1 ? Math.abs(i - n / 2) : (i < n / 2 ? n / 2 - 1 - i : i - n / 2);
    }

    /**
     * The Greek key band: a running meander along each wall from its middle out to the corners (mirrored at the
     * middle, which is a block on an odd wall and the pair of blocks at the center of an even one), a square boss in
     * each corner, and plain rails where a wall's run is too short for another key.
     */
    private static void greekKey(int[][] g, boolean[][] pattern) {
        int d = g.length, w = g[0].length;
        int runX = foldDistance(KEY_BAND, w), runZ = foldDistance(KEY_BAND, d);
        for (int z = 0; z < d; z++) {
            for (int x = 0; x < w; x++) {
                int ex = Math.min(x, w - 1 - x), ez = Math.min(z, d - 1 - z);
                int v;
                if (ex < KEY_BAND && ez < KEY_BAND) {
                    int c = Math.max(Math.abs(ex - KEY_BAND / 2), Math.abs(ez - KEY_BAND / 2));
                    v = c == KEY_BAND / 2 ? TRIM : c == 0 ? PRIMARY : KEEP;
                } else if (ez < KEY_BAND) {
                    v = meander(foldDistance(x, w), ez, runX) ? TRIM : KEEP;
                } else if (ex < KEY_BAND) {
                    v = meander(foldDistance(z, d), ex, runZ) ? TRIM : KEEP;
                } else {
                    continue;
                }
                if (v != KEEP) {
                    g[z][x] = v;
                    pattern[z][x] = true;
                }
            }
        }
    }

    /**
     * Whether a cell of a wall's meander run is on the key line. {@code u} is the distance from the wall's
     * middle, {@code e} from the wall (0..4), {@code run} the last {@code u} before the corner boss. One key,
     * with {@code c} its column from the middle:
     * <pre>
     *   e0  #.####    the line runs along the wall,
     *   e1  #.#...    turns in at c2,
     *   e2  #.###.    hooks round,
     *   e3  #...#.
     *   e4  #####.    and comes back out down c0 to the next key.
     * </pre>
     */
    private static boolean meander(int u, int e, int run) {
        if (u == 0) return e == 0;
        int key = (u - 1) / KEY_PERIOD;
        if ((key + 1) * KEY_PERIOD > run) return e == 0 || e == KEY_BAND - 1; // rails to the corner boss
        int c = (u - 1) % KEY_PERIOD;
        return c == 0
                || (e == 4 && c <= 4)
                || (c == 4 && e >= 2)
                || (e == 2 && c >= 2 && c <= 4)
                || (c == 2 && e <= 2)
                || (e == 0 && c >= 2);
    }

    /**
     * Focal radius for a room's short side, by complexity, smaller at lower detail levels, and never so big that the
     * motif touches the skirting (a 5 wide corridor gets a jewel, not a medallion).
     */
    private static int focalRadius(int shortSide, int complexity, int level) {
        int r = (int) Math.max(2, Math.min(10, Math.round(shortSide * (0.12 + 0.01 * complexity))));
        int atLevel = switch (level) {
            case TOP_LEVEL -> r;
            case 3 -> Math.max(2, (int) Math.round(r * 0.8));
            case 2 -> Math.max(2, (int) Math.round(r * 0.6));
            default -> 1;
        };
        return Math.min(atLevel, Math.max(1, (shortSide - 1) / 2 - 2));
    }

    /**
     * Centers of the focal points, in blocks (a center on an even side is half a block off a block). One in the
     * middle of the room, or one per square bay along a long room; always mirrored, and a bay never overlaps the next.
     */
    static List<double[]> focalPoints(int w, int d) {
        double midX = (w - 1) / 2.0, midZ = (d - 1) / 2.0;
        boolean alongX = w > d;
        int longSide = Math.max(w, d), shortSide = Math.min(w, d);
        int bays = Math.max(1, Math.min(4, longSide / shortSide));
        List<double[]> out = new ArrayList<>();
        double step = (double) longSide / bays;
        for (int i = 0; i < bays; i++) {
            double off = (i - (bays - 1) / 2.0) * step;
            double o = Math.signum(off) * Math.round(Math.abs(off));
            out.add(alongX ? new double[]{midX + o, midZ} : new double[]{midX, midZ + o});
        }
        return out;
    }

    /** Centers of the focal points as the block each sits on (the lower one of the pair for a center between blocks). */
    static List<int[]> focalCenters(int w, int d) {
        List<int[]> out = new ArrayList<>();
        for (double[] p : focalPoints(w, d)) out.add(new int[]{(int) Math.floor(p[0]), (int) Math.floor(p[1])});
        return out;
    }

    /** 0.5 when {@code v} is half a block off a block, else 0. */
    private static double halfBlock(double v) {
        double f = Math.abs(v) - Math.floor(Math.abs(v));
        return f > 0.25 && f < 0.75 ? 0.5 : 0;
    }

    /** One focal shape of radius {@code r} at offset (dx, dz) from its center, or {@link #KEEP}. */
    private static int focal(FocalStyle style, double dx, double dz, int r) {
        double dist = Math.hypot(dx, dz);
        double adx = Math.abs(dx), adz = Math.abs(dz);
        double m = adx + adz, c = Math.max(adx, adz);
        double hx = halfBlock(dx), hz = halfBlock(dz);
        // The jewel always covers the block(s) nearest the center, even when the center is between blocks
        double core = Math.max(0.15 * r + 0.5, Math.hypot(hx, hz) + 0.01);
        double coreM = Math.max(0.15 * r + 0.5, hx + hz + 0.01);
        return switch (style) {
            case MEDALLION -> {
                if (dist > r + 0.5) yield KEEP;
                if (dist < core) yield ACCENT;
                if (dist > r - 0.5) yield TRIM;
                yield dist <= 0.55 * r ? PRIMARY : SECONDARY;
            }
            case OCTAGON -> {
                int k = (int) Math.round(r * 1.45);
                if (!inOctagon(dx, dz, r, k)) yield KEEP;
                if (m < coreM) yield ACCENT;
                if (!inOctagon(dx + 1, dz, r, k) || !inOctagon(dx - 1, dz, r, k)
                        || !inOctagon(dx, dz + 1, r, k) || !inOctagon(dx, dz - 1, r, k)) yield TRIM;
                yield m <= Math.max(1, r / 2) ? PRIMARY : SECONDARY;
            }
            case DIAMOND -> {
                if (m > r) yield KEEP;
                if (m < coreM) yield ACCENT;
                if (m > r - 1) yield TRIM;
                int inner = r / 2;
                if (r >= 4 && m > inner - 1 && m <= inner) yield TRIM;
                yield m < inner ? PRIMARY : SECONDARY;
            }
            case COMPASS -> {
                if (dist > r + 0.5) yield KEEP;
                if (dist < core) yield ACCENT;
                if (dist > r - 0.5) yield TRIM;
                double b = Math.min(adx, adz);
                if (b <= (r - 1 - c) * 0.4) {
                    // Cardinal needle, one half light and one dark (turns with the needle)
                    int side = adx >= adz ? (int) (Math.signum(dx) * Math.signum(dz)) : (int) (-Math.signum(dx) * Math.signum(dz));
                    yield side >= 0 ? PRIMARY : TRIM;
                }
                double u = Math.abs(dx + dz) / Math.sqrt(2), v = Math.abs(dx - dz) / Math.sqrt(2);
                if (Math.min(u, v) <= (0.7 * r - Math.max(u, v)) * 0.35) yield SECONDARY;
                yield KEEP;
            }
            case NONE -> KEEP;
        };
    }

    private static boolean inOctagon(double dx, double dz, int r, int k) {
        return Math.max(Math.abs(dx), Math.abs(dz)) <= r && Math.abs(dx) + Math.abs(dz) <= k;
    }

    /**
     * Accent lights on a symmetric grid through the room's center, {@code spacing} apart (0: 5 or 6, whichever leaves
     * the outermost lights 2-4 blocks from the walls), never on the wall ring, a trim line, a focal point or next to
     * another accent. The grid is a line of blocks on an odd side and mirrored pairs either side of the center line
     * on an even one, so lights always sit at the same intersections on every side of the room. Each site is judged
     * against the floor as it was before any light, so the result stays symmetric. Mobs need block light 0 to
     * spawn, so the floor stays dark-proof.
     */
    private static void placeLights(int[][] g, boolean[][] focalMask, int spacing, boolean octagons) {
        int d = g.length, w = g[0].length;
        int s = spacing > 0 ? spacing : lightSpacingFor(w, d);
        List<int[]> sites = new ArrayList<>();
        for (int z : lightLine(d, s, octagons)) {
            for (int x : lightLine(w, s, octagons)) {
                if (focalMask[z][x] || g[z][x] == TRIM || g[z][x] == ACCENT || accentNear(g, x, z, 2)) continue;
                sites.add(new int[]{x, z});
            }
        }
        for (int[] site : sites) g[site[1]][site[0]] = ACCENT;
    }

    /**
     * The blocks along one side {@code n} long where a light grid of spacing {@code s} puts lights, ascending, inside
     * the wall ring. Odd: the center block and every {@code s} from it. Even: pairs {@code b + k s} either side of
     * the center line (b is half a block off a block), the first pair at {@code s / 2} or next to it; of the
     * choices the one whose outermost lights come nearest 3 blocks from the walls wins. {@code octagons} keeps the
     * first pair 2.5 blocks out, which is where an even octagon-and-dot field has its dots.
     */
    static int[] lightLine(int n, int s, boolean octagons) {
        List<Integer> best = new ArrayList<>();
        if ((n & 1) == 1) {
            int c = n / 2;
            for (int p = c - (c - 1) / s * s; p <= n - 2; p += s) best.add(p);
        } else {
            double mid = (n - 1) / 2.0;
            double[] phases = s % 2 == 0
                    ? (octagons ? new double[]{s / 2.0 - 0.5} : new double[]{s / 2.0 - 0.5, s / 2.0 + 0.5})
                    : new double[]{s / 2.0};
            int bestBad = Integer.MAX_VALUE;
            for (double b : phases) {
                java.util.TreeSet<Integer> line = new java.util.TreeSet<>();
                for (double o = b; o <= mid; o += s) {
                    int lo = (int) Math.round(mid - o), hi = (int) Math.round(mid + o);
                    if (lo >= 1) line.add(lo);
                    if (hi <= n - 2) line.add(hi);
                }
                int bad = line.isEmpty() ? 99 : Math.abs(line.first() - 3);
                if (bad < bestBad) {
                    bestBad = bad;
                    best = new ArrayList<>(line);
                }
            }
            // Too small for the grid: the pair at the center
            if (best.isEmpty()) for (int p : new int[]{n / 2 - 1, n / 2}) if (p >= 1 && p <= n - 2) best.add(p);
        }
        return best.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Hidden light spacing (5 or 6) that keeps the outermost lights 2-4 blocks from the walls. */
    static int lightSpacing(int cx, int cz) {
        int best = 6, bestBad = Integer.MAX_VALUE;
        for (int s : new int[]{6, 5}) {
            int bad = Math.abs((cx - 1) % s + 1 - 3) + Math.abs((cz - 1) % s + 1 - 3);
            if (bad < bestBad) { best = s; bestBad = bad; }
        }
        return best;
    }

    /** {@link #lightSpacing} for a room of any size, even sides included. */
    static int lightSpacingFor(int w, int d) {
        int best = 6, bestBad = Integer.MAX_VALUE;
        for (int s : new int[]{6, 5}) {
            int bad = 0;
            for (int n : new int[]{w, d}) {
                int[] line = lightLine(n, s, false);
                bad += line.length == 0 ? 9 : Math.abs(line[0] - 3);
            }
            if (bad < bestBad) { best = s; bestBad = bad; }
        }
        return best;
    }

    private static boolean accentNear(int[][] g, int x, int z, int range) {
        for (int zz = Math.max(0, z - range); zz <= Math.min(g.length - 1, z + range); zz++)
            for (int xx = Math.max(0, x - range); xx <= Math.min(g[0].length - 1, x + range); xx++)
                if (g[zz][xx] == ACCENT) return true;
        return false;
    }

    /** Draws a crisp 1-block trim outline on any filled cell adjacent to an empty cell or grid edge. */
    private static void applyBorder(int[][] grid) {
        int d = grid.length;
        int w = grid[0].length;
        boolean[][] edge = new boolean[d][w];
        for (int z = 0; z < d; z++) {
            for (int x = 0; x < w; x++) {
                if (grid[z][x] == EMPTY) continue;
                if (x == 0 || z == 0 || x == w - 1 || z == d - 1
                        || grid[z - 1][x] == EMPTY || grid[z + 1][x] == EMPTY
                        || grid[z][x - 1] == EMPTY || grid[z][x + 1] == EMPTY) {
                    edge[z][x] = true;
                }
            }
        }
        for (int z = 0; z < d; z++) {
            for (int x = 0; x < w; x++) {
                if (edge[z][x]) grid[z][x] = TRIM;
            }
        }
    }
}
