package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashMap;
import java.util.Comparator;

/**
 * Dumps the shape table and golden cell outputs for the web port (web/fixtures/*.json), so the TypeScript
 * generators can be checked cell for cell against this code. Does nothing unless WEB_FIXTURES_DIR is set:
 * {@code WEB_FIXTURES_DIR=web/fixtures gradlew :common:test --tests '*WebFixtures*'}.
 */
class WebFixtures {

    @Test
    void dumpFit() throws Exception {
        String dir = System.getenv("WEB_FIXTURES_DIR");
        if (dir == null || dir.isEmpty()) return;
        Path out = Path.of(dir);
        if (!out.isAbsolute()) out = Path.of("..").resolve(out);
        Files.createDirectories(out);
        List<String> cases = new ArrayList<>();
        ShapeType[] types = {ShapeType.SPHERE, ShapeType.ELLIPSOID, ShapeType.CONE, ShapeType.DOME,
                ShapeType.TORUS, ShapeType.CYLINDER, ShapeType.BEZIER_TUBE, ShapeType.EQUATION};
        for (ShapeType type : types) for (int size : new int[]{2, 3, 5}) {
            for (ShapeParams.Orientation orientation : ShapeParams.Orientation.values()) {
                ShapeParams p = small(type, size).withOrientation(orientation)
                        .with("radius_z", size + 1).with("radius_y", size - 1).with("tube_radius", 1)
                        .with("bz1_x", 2).with("bz1_y", 3).with("bz1_z", -2)
                        .with("bz2_x", -2).with("bz2_y", 5).with("bz2_z", 3)
                        .with("bz_end_x", 3).with("bz_end_y", 6).with("bz_end_z", 1);
                if (type == ShapeType.EQUATION) {
                    int mode = orientation == ShapeParams.Orientation.FLAT ? 0
                            : orientation == ShapeParams.Orientation.UPRIGHT_NS ? 3 : 4;
                    p = p.with("eq_mode", mode).withSchematic(mode >= 3 ? "z = sin(x) + y/2" : "y = 2sin(x)");
                }
                for (boolean stairs : new boolean[]{false, true}) cases.add(fitted(p, stairs));
            }
        }
        for (ShapeType type : types) for (boolean stairs : new boolean[]{false, true})
            cases.add(fitted(small(type, 3).with("radius_z", 2).with("radius_y", 4)
                    .with("tube_radius", 1).withHollow(true), stairs));
        // Settings without a continuous field must retain normal generation.
        cases.add(fitted(small(ShapeType.SPHERE, 3).with("rotate_y", 45), true));
        cases.add(fitted(small(ShapeType.BOX, 3), true));
        cases.add(fitted(small(ShapeType.SPHERE, 3).with("anchor_x", 2), false));
        cases.add(fitted(small(ShapeType.SPHERE, 3).with("twist", 20), true));
        cases.add(fitted(small(ShapeType.CONE, 3).with("sides", 5), true));
        cases.add(fitted(small(ShapeType.DOME, 3).with("flip", 1), true));
        for (int mode : new int[]{1, 2, 5}) cases.add(fitted(small(ShapeType.EQUATION, 3).with("eq_mode", mode), true));
        Files.writeString(out.resolve("fit.json"), "[\n" + String.join(",\n", cases) + "\n]\n");
    }

    private static String fitted(ShapeParams p, boolean stairs) {
        Map<Cell, ShapeFit.Piece> pieces = ShapeGenerator.generateFitted(p, 10_000, stairs);
        List<Cell> cells = pieces == null ? ShapeGenerator.generate(p, 10_000) : new ArrayList<>(pieces.keySet());
        StringBuilder result = new StringBuilder("{\"mode\":").append(q(stairs ? "slabs+stairs" : "slabs")).append(',');
        params(result, p);
        result.append(",\"cells\":[");
        boolean first = true;
        for (Cell cell : cells) {
            result.append(first ? "" : ",").append(cell.x()).append(',').append(cell.y()).append(',').append(cell.z());
            first = false;
        }
        result.append("],\"states\":[");
        first = true;
        for (Cell cell : cells) {
            ShapeFit.Piece piece = pieces == null ? ShapeFit.Piece.FULL : pieces.get(cell);
            String state = switch (piece.kind()) {
                case FULL -> "minecraft:stone_bricks";
                case SLAB_BOTTOM -> "minecraft:stone_brick_slab[type=bottom]";
                case SLAB_TOP -> "minecraft:stone_brick_slab[type=top]";
                case STAIR -> "minecraft:stone_brick_stairs[facing="
                        + new String[]{"north", "east", "south", "west"}[piece.facing()]
                        + ",half=" + (piece.top() ? "top" : "bottom") + ",shape=straight]";
            };
            result.append(first ? "" : ",").append(q(state));
            first = false;
        }
        return result.append("]}").toString();
    }

    /** Config values the designer fixtures take (raw, so the tests also verify the Java constructors' clamping). */
    private static final int[] SYMMETRIES = {4, 7, 12}, COMPLEXITIES = {1, 5, 10}, SEEDS = {1, -987654321};

    /**
     * Floor sizes of the classic styles: odd, even, square and long, below the 5 minimum (clamped up) and above the 81
     * maximum (clamped down). An even side has its center between two blocks.
     */
    private static final int[][] FLOOR_SIZES = {{11, 11}, {16, 12}, {23, 18}, {5, 5}, {6, 9}, {12, 12}, {9, 6}, {14, 31},
            {40, 13}, {4, 4}, {82, 6}};

    /**
     * Composed floor sizes: narrow corridors (5 and 6 wide), small and big, odd and even, square and long (more than one
     * bay), up to the 81 limit.
     */
    private static final int[][] COMPOSED_SIZES = {{5, 5}, {5, 9}, {6, 6}, {6, 14}, {7, 7}, {8, 13}, {9, 9}, {10, 10}, {11, 11},
            {12, 20}, {13, 30}, {16, 16}, {17, 17}, {19, 19}, {20, 30}, {23, 23}, {24, 24}, {26, 26}, {27, 27}, {28, 40},
            {33, 33}, {40, 41}, {41, 41}, {25, 60}, {81, 9}, {5, 81}, {81, 81}, {3, 100}};

    @Test
    void dumpDesigners() throws Exception {
        String dir = System.getenv("WEB_FIXTURES_DIR");
        if (dir == null || dir.isEmpty()) return;
        Path out = Path.of(dir);
        if (!out.isAbsolute()) out = Path.of("..").resolve(out);
        Files.createDirectories(out);
        List<String> cases = new ArrayList<>();

        // Classic floor styles: 4 of the 36 symmetry x complexity x seed x border combinations per (style, outline, size),
        // rotated so every value of each setting is covered with every other over the whole table.
        var classic = new ArrayList<FloorDesigner.Style>(List.of(FloorDesigner.Style.values()));
        classic.remove(FloorDesigner.Style.COMPOSED);
        for (var style : classic) {
            for (var outline : FloorDesigner.Outline.values()) {
                for (int s = 0; s < FLOOR_SIZES.length; s++) {
                    int[] size = FLOOR_SIZES[s];
                    int rot = style.ordinal() + outline.ordinal() + s;
                    for (int i = 0; i < 4; i++) {
                        int symmetry = SYMMETRIES[(i + rot) % 3], complexity = COMPLEXITIES[(i / 2 + rot / 2 + i) % 3];
                        int seed = SEEDS[(i + rot / 3) % 2];
                        boolean border = ((i / 2) + rot / 2) % 2 == 1;
                        addFloor(cases, style, outline, size[0], size[1], symmetry, complexity, seed, border, null);
                    }
                }
            }
            // The size limit: 81 x 81
            addFloor(cases, style, FloorDesigner.Outline.CIRCLE, 81, 81, 8, 5, 7, true, null);
        }

        // Composed floors: every field, frame and focal on a sample of sizes (never the full cross product)
        var fields = FloorDesigner.FieldStyle.values();
        var frames = FloorDesigner.FrameStyle.values();
        var focals = FloorDesigner.FocalStyle.values();
        // fields x frames on four key sizes (odd, even, mixed, long), the focal and complexity rotating
        for (int[] size : new int[][]{{9, 9}, {12, 12}, {25, 25}, {30, 24}}) {
            int n = 0;
            for (var field : fields) for (var frame : frames) {
                n++;
                addComposed(cases, size[0], size[1], new FloorDesigner.ComposerConfig(field, frame, focals[n % focals.length], n % 7 != 3),
                        new int[]{2, 3, 5}[n % 3], SEEDS[n % 2], n % 4 != 0);
            }
        }
        // fields x focals on four more key sizes, the frame rotating
        for (int[] size : new int[][]{{11, 11}, {24, 24}, {31, 31}, {40, 41}}) {
            int n = 0;
            for (var field : fields) for (var focal : focals) {
                n++;
                addComposed(cases, size[0], size[1], new FloorDesigner.ComposerConfig(field, frames[n % frames.length], focal, n % 6 != 1),
                        new int[]{1, 4, 3}[n % 3], SEEDS[(n + 1) % 2], n % 5 != 0);
            }
        }
        // a rotating sample of layers on every size, narrow and long rooms included
        int n = 0;
        for (int[] size : COMPOSED_SIZES) {
            for (int i = 0; i < (size[0] * size[1] > 1500 ? 4 : 10); i++) {
                n++;
                var cc = new FloorDesigner.ComposerConfig(fields[(n * 3 + i) % fields.length], frames[(n + i * 5) % frames.length],
                        focals[(n * 2 + i) % focals.length], (n + i) % 5 != 0);
                addComposed(cases, size[0], size[1], cc, 1 + (n + i) % 5, i % 3 == 0 ? -987654321 : i * 17 + 1, (n + i) % 4 != 1);
            }
        }
        // explicit light spacing and lights off
        for (int spacing : new int[]{4, 5, 6, 7, 8, 12, -3}) for (int[] size : new int[][]{{25, 25}, {24, 31}, {20, 12}}) {
            addComposed(cases, size[0], size[1],
                    new FloorDesigner.ComposerConfig(fields[spacing & 7], FloorDesigner.FrameStyle.INSET_BORDER, FloorDesigner.FocalStyle.OCTAGON, true, spacing),
                    3, 5, true);
        }
        // no layers given: derived from the seed
        for (int seed : new int[]{0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 99999, -987654321, 2147483647, -2147483648}) {
            for (int[] size : new int[][]{{11, 11}, {16, 22}, {33, 33}}) addComposed(cases, size[0], size[1], null, 3, seed, true);
        }

        for (var style : WallDesigner.Style.values()) {
            for (int[] size : new int[][]{{11, 11}, {16, 12}, {23, 18}}) for (int bays : new int[]{1, 2, 5}) for (int layers : new int[]{1, 2, 3}) {
                for (int seed : new int[]{1, -987654321}) {
                    boolean open = seed == 1, battlements = bays != 2, doorway = layers != 2;
                    addWall(cases, style, size[0], size[1], open, battlements, seed, bays, doorway, layers);
                }
            }
            // Any bay width 5..35 (even bays too), the door in the middle bay (two middle bays of an even count): every bay
            // count on the narrow bays, a few on the wide ones
            int k = 0;
            for (int[] size : new int[][]{{5, 7}, {6, 7}, {7, 9}, {8, 10}, {10, 14}, {12, 20}, {14, 35}, {18, 12}, {21, 25}, {34, 16}, {35, 35},
                    {4, 6}, {40, 40}}) {
                for (int bays = 1; bays <= 5; bays++) {
                    if (size[0] > 14 && bays != 1 && bays != 2 && bays != 5 - k % 2) continue;
                    for (int seed : new int[]{1, -987654321}) {
                        k++;
                        addWall(cases, style, size[0], size[1], k % 3 != 0, k % 2 == 0, seed, bays, (k + bays) % 2 == 0, 1 + k % 3);
                    }
                }
            }
        }

        for (var style : CeilingDesigner.Style.values()) {
            for (int[] size : new int[][]{{11, 11}, {16, 12}, {23, 18}}) for (int complexity : new int[]{1, 5, 10}) for (int layers : new int[]{1, 2, 3}) {
                for (int seed : new int[]{1, -987654321}) for (boolean border : new boolean[]{false, true}) {
                    addCeiling(cases, style, size[0], size[1], complexity, layers, seed, border);
                }
            }
            // Any size 5..81, odd or even, narrow and long, below the minimum and above the maximum
            int k = 0;
            for (int[] size : new int[][]{{5, 5}, {5, 6}, {6, 6}, {7, 9}, {8, 8}, {10, 25}, {12, 12}, {20, 41}, {31, 31}, {40, 25},
                    {60, 61}, {81, 81}, {3, 4}, {64, 6}}) {
                for (int i = 0; i < (size[0] * size[1] > 2500 ? 2 : 4); i++) {
                    k++;
                    addCeiling(cases, style, size[0], size[1], COMPLEXITIES[(k + i) % 3], 1 + (k + i) % 3, SEEDS[i % 2], (k + i) % 4 != 0);
                }
            }
        }
        Files.writeString(out.resolve("designers.json"), "[\n" + String.join(",\n", cases) + "\n]\n");
    }

    private static void addFloor(List<String> cases, FloorDesigner.Style style, FloorDesigner.Outline outline, int width, int depth,
                                 int symmetry, int complexity, int seed, boolean border, FloorDesigner.ComposerConfig composer) {
        var cfg = new FloorDesigner.Config(style, outline, width, depth, symmetry, complexity, seed, border, composer);
        int[][] grid = FloorDesigner.generate(cfg);
        int[][] relief = new int[grid.length][grid[0].length];
        for (int y = 0; y < grid.length; y++) for (int x = 0; x < grid[0].length; x++)
            relief[y][x] = grid[y][x] == FloorDesigner.TRIM || grid[y][x] == FloorDesigner.PRIMARY ? 1 : 0;
        // Keep raw inputs: tests also verify Java constructor clamping (sizes outside 5..81, complexity 10).
        StringBuilder config = new StringBuilder("{\"style\":").append(q(style.name())).append(",\"outline\":").append(q(outline.name()))
                .append(",\"width\":").append(width).append(",\"depth\":").append(depth).append(",\"symmetry\":").append(symmetry)
                .append(",\"complexity\":").append(complexity).append(",\"seed\":").append(seed).append(",\"border\":").append(border)
                .append(",\"relief\":true");
        if (composer != null) {
            config.append(",\"composer\":{\"field\":").append(q(composer.field().name())).append(",\"frame\":").append(q(composer.frame().name()))
                    .append(",\"focal\":").append(q(composer.focal().name())).append(",\"hiddenLighting\":").append(composer.hiddenLighting())
                    .append(",\"lightSpacing\":").append(composer.lightSpacing()).append('}');
        }
        cases.add(designerCase("floor", config.append('}').toString(), grid, relief, 2));
    }

    /** A composed floor; null layers are derived from the seed (the config then has no composer). */
    private static void addComposed(List<String> cases, int width, int depth, FloorDesigner.ComposerConfig composer, int complexity, int seed,
                                    boolean border) {
        addFloor(cases, FloorDesigner.Style.COMPOSED, FloorDesigner.Outline.SQUARE, width, depth, 8, complexity, seed, border, composer);
    }

    private static void addWall(List<String> cases, WallDesigner.Style style, int width, int height, boolean open, boolean battlements,
                                int seed, int bays, boolean doorway, int layers) {
        var cfg = new WallDesigner.Config(style, width, height, open, battlements, seed, bays, doorway, layers);
        int[][] grid = WallDesigner.generate(cfg), relief = new int[grid.length][grid[0].length];
        for (int y = 0; y < grid.length; y++) for (int x = 0; x < grid[0].length; x++)
            relief[y][x] = WallDesigner.reliefFor(grid[y][x], cfg.depthLayers());
        String config = "{\"style\":" + q(style.name()) + ",\"width\":" + width + ",\"height\":" + height
                + ",\"bays\":" + bays + ",\"depthLayers\":" + layers + ",\"seed\":" + seed
                + ",\"openWindow\":" + open + ",\"battlements\":" + battlements + ",\"doorway\":" + doorway + "}";
        cases.add(designerCase("wall", config, grid, relief, cfg.depthLayers()));
    }

    private static void addCeiling(List<String> cases, CeilingDesigner.Style style, int width, int depth, int complexity, int layers,
                                   int seed, boolean border) {
        var cfg = new CeilingDesigner.Config(style, width, depth, complexity, layers, seed, border);
        var result = CeilingDesigner.generate(cfg);
        String config = "{\"style\":" + q(style.name()) + ",\"width\":" + width + ",\"depth\":" + depth
                + ",\"complexity\":" + complexity + ",\"depthLayers\":" + layers + ",\"seed\":" + seed + ",\"border\":" + border + "}";
        cases.add(designerCase("ceiling", config, result.grid(), result.relief(), cfg.depthLayers()));
    }

    private static String designerCase(String kind, String config, int[][] grid, int[][] relief, int layers) {
        StringBuilder result = new StringBuilder("{\"kind\":").append(q(kind)).append(",\"config\":").append(config)
                .append(",\"width\":").append(grid[0].length).append(",\"height\":").append(grid.length)
                .append(",\"depthLayers\":").append(layers).append(",\"slots\":");
        flatGrid(result, grid);
        result.append(",\"relief\":");
        flatGrid(result, relief);
        return result.append('}').toString();
    }

    private static void flatGrid(StringBuilder out, int[][] grid) {
        out.append('[');
        boolean first = true;
        for (int[] row : grid) for (int value : row) {
            if (!first) out.append(',');
            out.append(value);
            first = false;
        }
        out.append(']');
    }

    private static String q(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static String num(double d) {
        return d == Math.rint(d) && Math.abs(d) < 1e12 ? Long.toString((long) d) : String.format(Locale.ROOT, "%s", d);
    }

    @Test
    void dump() throws Exception {
        String dir = System.getenv("WEB_FIXTURES_DIR");
        if (dir == null || dir.isEmpty()) return;
        Path out = Path.of(dir);
        // Gradle runs common tests from common/, while the documented path is relative to the repo root.
        if (!out.isAbsolute()) out = Path.of("..").resolve(out);
        Files.createDirectories(out);

        // specs.json: every shape, its parameters (defaults, ranges, choices) and the shared modifier parameters
        StringBuilder specs = new StringBuilder("[\n");
        // SCULPT is the web's own type (SCULPT_SPEC in web/src/gen/params.ts), not part of its specs table
        ShapeType[] types = java.util.Arrays.stream(ShapeType.values()).filter(ShapeType::pickable).toArray(ShapeType[]::new);
        for (int i = 0; i < types.length; i++) {
            ShapeType t = types[i];
            specs.append("  {\"name\":").append(q(t.name())).append(",\"ordinal\":").append(t.ordinal())
                    .append(",\"defaultSize\":").append(t.defaultSize)
                    .append(",\"hollowable\":").append(t.hollowable)
                    .append(",\"orientation\":").append(q(t.defaultOrientation.name()))
                    .append(",\"params\":[");
            for (int j = 0; j < t.params.size(); j++) {
                ShapeType.ParamSpec s = t.params.get(j);
                specs.append(j == 0 ? "" : ",").append("\n    {\"key\":").append(q(s.key()))
                        .append(",\"default\":").append(num(s.defaultValue()))
                        .append(",\"min\":").append(num(s.min())).append(",\"max\":").append(num(s.max()))
                        .append(",\"scales\":").append(s.scales()).append(",\"integer\":").append(s.integer())
                        .append(",\"step\":").append(num(s.step())).append(",\"options\":[");
                for (int k = 0; k < s.options().size(); k++) specs.append(k == 0 ? "" : ",").append(q(s.options().get(k)));
                specs.append("]}");
            }
            specs.append("\n  ]}").append(i + 1 < types.length ? ",\n" : "\n");
        }
        specs.append("]\n");
        Files.writeString(out.resolve("specs.json"), specs.toString());

        // golden.json: cells (x,y,z flat, in generate() order) for each shape at defaults and some variations
        List<String> cases = new ArrayList<>();
        for (ShapeType t : types) {
            if (t == ShapeType.SCHEMATIC) continue;
            ShapeParams d = ShapeParams.defaults(t);
            cases.add(golden(t.name() + "/default", d));
            cases.add(golden(t.name() + "/size+4", d.withSize(d.size() + 4)));
            cases.add(golden(t.name() + "/size-3", d.withSize(Math.max(2, d.size() - 3))));
            if (t.hollowable) cases.add(golden(t.name() + "/hollow", d.withHollow(true)));
            cases.add(golden(t.name() + "/upright_ns", d.withOrientation(ShapeParams.Orientation.UPRIGHT_NS)));
            cases.add(golden(t.name() + "/upright_ew", d.withOrientation(ShapeParams.Orientation.UPRIGHT_EW)));
            // every parameter pushed to the middle of its range, one at a time
            for (ShapeType.ParamSpec s : t.params) {
                if (ShapeType.isBuildSetting(s.key()) || s.key().startsWith("rotate_")) continue;
                double mid = s.options().isEmpty() ? s.clamp(s.defaultValue() + (s.max() - s.min()) * 0.25)
                        : (s.defaultValue() == s.max() ? s.min() : s.max());
                if (mid == s.defaultValue()) continue;
                cases.add(golden(t.name() + "/param:" + s.key() + "=" + num(mid), d.with(s.key(), mid)));
            }
            // modifiers, applied to a mid-sized default
            for (String m : new String[]{ShapeModifiers.TWIST, ShapeModifiers.TAPER, ShapeModifiers.SHEAR, ShapeModifiers.BEND,
                    ShapeModifiers.WAVE, ShapeModifiers.GROW, ShapeModifiers.NOISE, ShapeModifiers.DECIMATE}) {
                ShapeType.ParamSpec s = t.params.stream().filter(p -> p.key().equals(m)).findFirst().orElse(null);
                if (s == null) continue;
                double v = m.equals(ShapeModifiers.DECIMATE) ? 30 : m.equals(ShapeModifiers.GROW) ? 1
                        : m.equals(ShapeModifiers.NOISE) ? 2 : m.equals(ShapeModifiers.WAVE) ? 3 : 25;
                cases.add(golden(t.name() + "/mod:" + m + "=" + num(v), d.with(m, v).with(ShapeModifiers.SEED, 7)));
            }
        }
        List<String> offsets = new ArrayList<>();
        ShapeType[] mains = {ShapeType.BOX, ShapeType.SPHERE, ShapeType.CYLINDER};
        ShapeType[] parts = {ShapeType.CYLINDER, ShapeType.BOX, ShapeType.WEDGE};
        for (ShapeParams.Operation op : ShapeParams.Operation.values()) {
            for (int pair = 0; pair < mains.length; pair++) {
                for (int repeat : new int[]{1, 3, 4, 5}) {
                    ShapeParams p = small(mains[pair], 3).withHollow(pair == 1)
                            .withOrientation(ShapeParams.Orientation.values()[pair])
                            .withParts(List.of(
                                    new ShapeParams.Part(small(parts[pair], 2)
                                            .withOrientation(ShapeParams.Orientation.values()[(pair + 1) % 3])
                                            .with("rotate_y", 30), op, -2, -1, 2, "", repeat),
                                    new ShapeParams.Part(small(ShapeType.SPHERE, 1), ShapeParams.Operation.UNITE, 3, 2, -2)));
                    String name = "parts/" + op + "/" + pair + "/repeat=" + repeat;
                    cases.add(golden(name, p));
                    for (int index = -1; index <= p.parts().size(); index++) {
                        int[] v = ShapeGenerator.centeredOffset(p, index, ignored -> List.of());
                        offsets.add("{\"case\":" + q(name) + ",\"index\":" + index + ",\"offset\":"
                                + (v == null ? "null" : "[" + v[0] + "," + v[1] + "," + v[2] + "]") + "}");
                    }
                }
            }
        }
        for (String axis : new String[]{"rotate_x", "rotate_y", "rotate_z"}) {
            for (int angle : new int[]{30, 45, 90, 135}) {
                cases.add(golden("rotation/" + axis + "=" + angle, small(ShapeType.WEDGE, 3).with(axis, angle)));
            }
        }
        for (int angle : new int[]{30, 45, 90, 135}) {
            cases.add(golden("rotation/combined=" + angle, small(ShapeType.BOX, 3)
                    .with("rotate_x", angle).with("rotate_y", 45).with("rotate_z", 30)
                    .withParts(List.of(new ShapeParams.Part(small(ShapeType.CYLINDER, 2), ShapeParams.Operation.UNITE, -3, 2, 1)))));
        }
        for (int anchor = 0; anchor < 4; anchor++) {
            for (int offset : new int[]{0, -3, 2}) {
                cases.add(golden("anchor/" + anchor + "/offset=" + offset, small(ShapeType.WEDGE, 3)
                        .with("rotate_y", 45).with("anchor", anchor)
                        .with("anchor_x", offset).with("anchor_y", -offset).with("anchor_z", offset + 1)));
            }
        }
        for (ShapeType type : new ShapeType[]{ShapeType.BOX, ShapeType.WEDGE, ShapeType.CYLINDER}) {
            for (int count : new int[]{3, 4, 6}) {
                List<Cell> path = List.of(new Cell(5, 1, 2), new Cell(9, -2, -3), new Cell(3, 3, -7),
                        new Cell(-3, 2, -5), new Cell(-6, -1, 1), new Cell(-2, 0, 7)).subList(0, count);
                for (int align : new int[]{0, 1}) {
                    cases.add(golden("path/" + type + "/points=" + count + "/align=" + align,
                            small(type, 1).withSizing(ShapeParams.Sizing.PATH).withPath(path)
                                    .with("path_spacing", count - 1).with("path_align", align)
                                    .with("rotate_y", 30).withCenterBlock("minecraft:stone")
                                    .withParts(List.of(new ShapeParams.Part(small(ShapeType.BOX, 1),
                                            ShapeParams.Operation.UNITE, -2, 1, 0)))));
                }
            }
        }
        Files.writeString(out.resolve("golden.json"), "[\n" + String.join(",\n", cases) + "\n]\n");
        Files.writeString(out.resolve("centeredOffsets.json"), "[\n" + String.join(",\n", offsets) + "\n]\n");
    }

    private static ShapeParams small(ShapeType type, int size) {
        return ShapeParams.defaults(type).withSize(size).with("height", 4).with("length", 2);
    }

    // PATH placement lives in ShapeMode. The web API treats the final path point as its end click.
    private static Map<Cell, Integer> labeled(ShapeParams p) {
        if (p.sizing() != ShapeParams.Sizing.PATH)
            return ShapeGenerator.generateLabeled(p, 10_000, ignored -> List.of());
        List<double[]> points = new ArrayList<>();
        points.add(new double[]{0, 0, 0});
        for (Cell c : p.path()) points.add(new double[]{c.x(), c.y(), c.z()});
        Map<Cell, Integer> result = new HashMap<>();
        ShapeParams plain = p.withPath(List.of());
        for (double[] stop : PathCurve.stops(points, Math.max(1, p.getInt("path_spacing")))) {
            ShapeParams copy = plain;
            if (p.getInt("path_align") == 1 && (stop[3] != 0 || stop[4] != 0))
                copy = plain.with("rotate_y", Math.round(plain.get("rotate_y") + Math.toDegrees(Math.atan2(stop[3], stop[4]))));
            int x = (int) Math.round(stop[0]), y = (int) Math.round(stop[1]), z = (int) Math.round(stop[2]);
            ShapeGenerator.generateLabeled(copy, 10_000, ignored -> List.of()).forEach((c, label) ->
                    result.put(new Cell(c.x() + x, c.y() + y, c.z() + z), label));
        }
        return result;
    }

    private static String golden(String name, ShapeParams p) {
        List<Cell> cells;
        Map<Cell, Integer> labels = Map.of();
        String err = null;
        try {
            labels = labeled(p);
            cells = new ArrayList<>(labels.keySet());
            cells.sort(Comparator.comparingInt(Cell::y).thenComparingInt(Cell::z).thenComparingInt(Cell::x));
        } catch (RuntimeException e) {
            cells = List.of();
            err = e.toString();
        }
        StringBuilder sb = new StringBuilder("{\"case\":").append(q(name)).append(',');
        params(sb, p);
        if (err != null) sb.append(",\"error\":").append(q(err));
        sb.append(",\"cells\":[");
        for (int i = 0; i < cells.size(); i++) {
            Cell c = cells.get(i);
            sb.append(i == 0 ? "" : ",").append(c.x()).append(',').append(c.y()).append(',').append(c.z());
        }
        sb.append("],\"labels\":[");
        for (int i = 0; i < cells.size(); i++) sb.append(i == 0 ? "" : ",").append(labels.get(cells.get(i)));
        return sb.append("]}").toString();
    }

    private static void params(StringBuilder sb, ShapeParams p) {
        sb.append("\"type\":").append(q(p.type().name())).append(",\"size\":").append(p.size())
                .append(",\"orientation\":").append(q(p.orientation().name())).append(",\"hollow\":").append(p.hollow())
                .append(",\"values\":{");
        boolean first = true;
        for (var e : p.values().entrySet()) {
            sb.append(first ? "" : ",").append(q(e.getKey())).append(":").append(num(e.getValue()));
            first = false;
        }
        sb.append("},\"text\":").append(q(p.schematic()));
        sb.append(",\"centerBlock\":").append(q(p.centerBlock())).append(",\"sizing\":").append(q(p.sizing().name()));
        sb.append(",\"path\":[");
        for (int i = 0; i < p.path().size(); i++) {
            Cell c = p.path().get(i);
            sb.append(i == 0 ? "" : ",").append(c.x()).append(',').append(c.y()).append(',').append(c.z());
        }
        sb.append("],\"parts\":[");
        for (int i = 0; i < p.parts().size(); i++) {
            ShapeParams.Part part = p.parts().get(i);
            sb.append(i == 0 ? "" : ",").append("{\"shape\":{");
            params(sb, part.shape());
            sb.append("},\"operation\":").append(q(part.operation().name())).append(",\"x\":").append(part.x())
                    .append(",\"y\":").append(part.y()).append(",\"z\":").append(part.z())
                    .append(",\"repeat\":").append(part.repeat()).append('}');
        }
        sb.append(']');
    }
}
