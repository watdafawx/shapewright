package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.shape.FloorDesigner.ComposerConfig;
import io.github.watdafawx.shapewright.shape.FloorDesigner.Config;
import io.github.watdafawx.shapewright.shape.FloorDesigner.FieldStyle;
import io.github.watdafawx.shapewright.shape.FloorDesigner.FocalStyle;
import io.github.watdafawx.shapewright.shape.FloorDesigner.FrameStyle;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static io.github.watdafawx.shapewright.shape.FloorDesigner.ACCENT;
import static io.github.watdafawx.shapewright.shape.FloorDesigner.BASE;
import static io.github.watdafawx.shapewright.shape.FloorDesigner.EMPTY;
import static io.github.watdafawx.shapewright.shape.FloorDesigner.MAX_ACCENT;
import static io.github.watdafawx.shapewright.shape.FloorDesigner.MAX_FRAMING;
import static io.github.watdafawx.shapewright.shape.FloorDesigner.PRIMARY;
import static io.github.watdafawx.shapewright.shape.FloorDesigner.SECONDARY;
import static io.github.watdafawx.shapewright.shape.FloorDesigner.TRIM;
import static io.github.watdafawx.shapewright.shape.FloorDesigner.balance;
import static io.github.watdafawx.shapewright.shape.FloorDesigner.composedBalance;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Exact fit, determinism, symmetry, joins, lighting and balance of the Surface Designer generators (floor, wall,
 * ceiling) for every size they accept, even and odd.
 */
class SurfaceDesignerFitTest {

    /** Floor sizes (width x depth): the limits, corridors, odd and even, squares. */
    private static final int[][] FLOOR_SIZES = {
            {5, 5}, {5, 6}, {6, 6}, {5, 17}, {17, 5}, {7, 9}, {8, 11}, {12, 16}, {16, 12}, {11, 11}, {12, 12}, {15, 15}, {20, 21},
            {24, 24}, {27, 30}, {39, 39}, {40, 40}, {33, 21}, {13, 81}, {81, 12}, {5, 81}, {81, 5}, {81, 81}, {80, 80}};

    private static Config composed(int w, int d, ComposerConfig cc, boolean border) {
        return Config.composed(w, d, cc, 3, 7, border);
    }

    private static int[][] gen(int w, int d, ComposerConfig cc, boolean border) {
        return FloorDesigner.generate(composed(w, d, cc, border));
    }

    private static void assertMirror(int[][] g, String what) {
        int d = g.length, w = g[0].length;
        for (int z = 0; z < d; z++)
            for (int x = 0; x < w; x++) {
                assertEquals(g[z][x], g[z][w - 1 - x], "mirror x " + what + " at " + x + "," + z);
                assertEquals(g[z][x], g[d - 1 - z][x], "mirror z " + what + " at " + x + "," + z);
            }
    }

    private static int count(int[][] g, int v) {
        int n = 0;
        for (int[] row : g) for (int c : row) if (c == v) n++;
        return n;
    }

    // ---- Floor: limits and exact fit ----

    @Test
    void floorSizesAreHeldFiveToEightyOneAndKeepTheirParity() {
        assertEquals(5, new Config(FloorDesigner.Style.MANDALA, FloorDesigner.Outline.SQUARE, 1, 4, 8, 3, 1, true).width());
        assertEquals(5, new Config(FloorDesigner.Style.MANDALA, FloorDesigner.Outline.SQUARE, 1, 4, 8, 3, 1, true).depth());
        assertEquals(81, new Config(FloorDesigner.Style.MANDALA, FloorDesigner.Outline.SQUARE, 200, 90, 8, 3, 1, true).width());
        assertEquals(81, new Config(FloorDesigner.Style.MANDALA, FloorDesigner.Outline.SQUARE, 200, 90, 8, 3, 1, true).depth());
        for (int[] s : new int[][]{{5, 17}, {12, 16}, {39, 39}, {6, 80}}) {
            Config cfg = Config.composed(s[0], s[1], ComposerConfig.defaults(), 3, 1, true);
            assertEquals(s[0], cfg.width(), "an even width stays even");
            assertEquals(s[1], cfg.depth());
            int[][] g = FloorDesigner.generate(cfg);
            assertEquals(s[1], g.length);
            assertEquals(s[0], g[0].length);
        }
    }

    @Test
    void everyStyleFillsEverySizeWithValidCells() {
        for (FloorDesigner.Style style : FloorDesigner.Style.values()) {
            for (int[] s : FLOOR_SIZES) {
                for (boolean border : new boolean[]{false, true}) {
                    Config cfg = new Config(style, FloorDesigner.Outline.SQUARE, s[0], s[1], 8, 3, 11, border);
                    int[][] g = FloorDesigner.generate(cfg);
                    assertEquals(s[1], g.length, style + " " + s[0] + "x" + s[1]);
                    assertEquals(s[0], g[0].length, style + " " + s[0] + "x" + s[1]);
                    for (int[] row : g) for (int v : row) assertTrue(v >= EMPTY && v <= ACCENT, style + " value " + v);
                    if (style != FloorDesigner.Style.COMPOSED && style != FloorDesigner.Style.RUG_RUNNER) continue;
                    assertEquals(0, count(g, EMPTY), style + " " + s[0] + "x" + s[1] + " has no holes");
                }
            }
        }
    }

    @Test
    void centeredStylesMirrorOnEvenAndOddSizes() {
        // Radial styles are drawn from the true center, so they mirror whether it is on a block or between blocks
        FloorDesigner.Style[] radial = {FloorDesigner.Style.MANDALA, FloorDesigner.Style.SUNBURST,
                FloorDesigner.Style.ROSE_WINDOW, FloorDesigner.Style.RUG_RUNNER};
        for (FloorDesigner.Style style : radial) {
            for (int[] s : new int[][]{{12, 12}, {13, 13}, {24, 24}, {33, 33}}) {
                Config cfg = new Config(style, FloorDesigner.Outline.SQUARE, s[0], s[1], 8, 3, 5, false);
                int[][] g = FloorDesigner.generate(cfg);
                for (int z = 0; z < s[1]; z++)
                    for (int x = 0; x < s[0]; x++)
                        assertEquals(g[z][x], g[z][s[0] - 1 - x], style + " mirror x " + s[0] + " at " + x + "," + z);
            }
        }
    }

    @Test
    void generationIsDeterministic() {
        for (int[] s : FLOOR_SIZES) {
            for (FieldStyle field : FieldStyle.values()) {
                ComposerConfig cc = new ComposerConfig(field, FrameStyle.INSET_BORDER, FocalStyle.MEDALLION, true);
                assertArrayEquals(gen(s[0], s[1], cc, true), gen(s[0], s[1], cc, true), field + " " + s[0] + "x" + s[1]);
            }
        }
        // A different seed is a different floor (weathering patches included)
        ComposerConfig worn = new ComposerConfig(FieldStyle.WEATHERED, FrameStyle.NONE, FocalStyle.NONE, false);
        int[][] a = FloorDesigner.generate(Config.composed(33, 33, worn, 3, 1, false));
        int[][] b = FloorDesigner.generate(Config.composed(33, 33, worn, 3, 2, false));
        assertFalse(Arrays.deepEquals(a, b));
    }

    // ---- Floor: symmetry and motifs ----

    @Test
    void symmetricLayersMirrorOnEverySize() {
        FieldStyle[] fields = {FieldStyle.PLAIN, FieldStyle.GRADIENT, FieldStyle.HERRINGBONE, FieldStyle.OCTAGON_DOT};
        FocalStyle[] focals = {FocalStyle.NONE, FocalStyle.MEDALLION, FocalStyle.OCTAGON, FocalStyle.DIAMOND};
        for (int[] s : FLOOR_SIZES) {
            for (FieldStyle field : fields)
                for (FrameStyle frame : FrameStyle.values())
                    for (FocalStyle focal : focals)
                        for (boolean lit : new boolean[]{false, true}) {
                            ComposerConfig cc = new ComposerConfig(field, frame, focal, lit);
                            assertMirror(gen(s[0], s[1], cc, true), s[0] + "x" + s[1] + " " + cc);
                        }
        }
    }

    @Test
    void motifsSitOnTheCenterOnABlockOrBetweenBlocks() {
        // Odd: one block; even: the 2 x 2 blocks around the center point
        for (int[] s : new int[][]{{33, 33}, {39, 39}, {12, 12}, {40, 40}, {12, 16}, {33, 20}}) {
            int w = s[0], d = s[1];
            int[][] g = gen(w, d, new ComposerConfig(FieldStyle.PLAIN, FrameStyle.NONE, FocalStyle.MEDALLION, false), true);
            int x0 = (w - 1) / 2, x1 = w / 2, z0 = (d - 1) / 2, z1 = d / 2;
            for (int z = z0; z <= z1; z++)
                for (int x = x0; x <= x1; x++) assertEquals(ACCENT, g[z][x], "jewel at the center of " + w + "x" + d);
            assertEquals((w & 1) == 0 ? 1 : 0, x1 - x0, "an even side has two center blocks");
            assertMirror(g, w + "x" + d);
        }
    }

    @Test
    void longRoomsGetMirroredFocalPointsThatNeverOverlap() {
        for (int[] s : new int[][]{{5, 17}, {17, 5}, {13, 81}, {12, 40}, {40, 12}, {81, 12}, {16, 64}, {10, 81}, {6, 35}}) {
            int w = s[0], d = s[1];
            List<double[]> pts = FloorDesigner.focalPoints(w, d);
            int short_ = Math.min(w, d);
            for (int i = 0; i < pts.size(); i++) {
                double[] p = pts.get(i), mirror = pts.get(pts.size() - 1 - i);
                assertEquals(w - 1, p[0] + mirror[0], 1e-9, "focal points mirror in x " + w + "x" + d);
                assertEquals(d - 1, p[1] + mirror[1], 1e-9, "focal points mirror in z " + w + "x" + d);
                // On the grid, or half a block off it: a motif centered on a block or between blocks
                assertEquals(0, ((p[0] * 2) % 1 + 1) % 1, 1e-9);
                assertEquals(0, ((p[1] * 2) % 1 + 1) % 1, 1e-9);
                if (i > 0) {
                    double[] q = pts.get(i - 1);
                    assertTrue(Math.hypot(p[0] - q[0], p[1] - q[1]) >= short_, "bays one square apart at least " + w + "x" + d);
                }
            }
            ComposerConfig cc = new ComposerConfig(FieldStyle.PLAIN, FrameStyle.NONE, FocalStyle.MEDALLION, false);
            int[][] g = gen(w, d, cc, true);
            assertMirror(g, w + "x" + d);
            for (double[] p : pts) {
                for (int z = (int) Math.floor(p[1]); z <= (int) Math.ceil(p[1]); z++)
                    for (int x = (int) Math.floor(p[0]); x <= (int) Math.ceil(p[0]); x++)
                        assertEquals(ACCENT, g[z][x], "bay jewel at " + p[0] + "," + p[1] + " in " + w + "x" + d);
            }
        }
    }

    @Test
    void corridorsKeepFramesOffTheSkirtingAndMotifsInsideIt() {
        for (int[] s : new int[][]{{5, 17}, {17, 5}, {6, 40}, {5, 81}}) {
            int w = s[0], d = s[1];
            for (FrameStyle frame : FrameStyle.values()) {
                ComposerConfig cc = new ComposerConfig(FieldStyle.PLAIN, frame, FocalStyle.MEDALLION, true);
                int[][] with = gen(w, d, cc, true);
                int[][] bare = gen(w, d, new ComposerConfig(FieldStyle.PLAIN, FrameStyle.NONE, FocalStyle.MEDALLION, true), true);
                // Too narrow for any frame line without crowding the skirting: it is left out entirely
                assertArrayEquals(bare, with, "no room for " + frame + " in " + w + "x" + d);
            }
            // The skirting stays one unbroken ring of trim
            int[][] g = gen(w, d, ComposerConfig.defaults(), true);
            for (int z = 0; z < d; z++)
                for (int x = 0; x < w; x++)
                    if (x == 0 || z == 0 || x == w - 1 || z == d - 1) assertEquals(TRIM, g[z][x], "skirting at " + x + "," + z);
        }
    }

    @Test
    void framesFitWhereTheyAreDrawnAndNeverTouchTheSkirting() {
        for (int[] s : new int[][]{{7, 12}, {8, 20}, {10, 10}, {11, 11}, {12, 12}, {16, 30}, {24, 24}}) {
            int w = s[0], d = s[1];
            for (FrameStyle frame : new FrameStyle[]{FrameStyle.INSET_BORDER, FrameStyle.DOUBLE_PINSTRIPE, FrameStyle.CORNER_BOSSES, FrameStyle.RUNNER}) {
                int[][] g = gen(w, d, new ComposerConfig(FieldStyle.PLAIN, frame, FocalStyle.NONE, false), true);
                // The ring beside the skirting is field: a frame is always at least one block in from the skirting
                for (int z = 1; z < d - 1; z++)
                    for (int x = 1; x < w - 1; x++)
                        if (Math.min(Math.min(x, w - 1 - x), Math.min(z, d - 1 - z)) == 1)
                            assertEquals(BASE, g[z][x], frame + " touches the skirting at " + x + "," + z + " in " + w + "x" + d);
                assertMirror(g, frame + " " + w + "x" + d);
            }
        }
    }

    @Test
    void runnerSpreadsWholeLozengesAndMirrors() {
        for (int[] s : new int[][]{{31, 81}, {30, 80}, {81, 40}, {41, 21}, {24, 63}}) {
            ComposerConfig cc = new ComposerConfig(FieldStyle.PLAIN, FrameStyle.RUNNER, FocalStyle.NONE, false);
            int[][] g = gen(s[0], s[1], cc, true);
            assertMirror(g, "runner " + s[0] + "x" + s[1]);
            assertTrue(count(g, PRIMARY) > 0, "lozenges drawn in " + s[0] + "x" + s[1]);
            assertTrue(count(g, SECONDARY) > 0, "runner pile drawn");
        }
    }

    @Test
    void greekKeyFitsEvenRoomsAndMirrors() {
        for (int[] s : new int[][]{{24, 24}, {30, 40}, {44, 26}, {40, 40}, {80, 32}}) {
            int w = s[0], d = s[1];
            int[][] g = gen(w, d, new ComposerConfig(FieldStyle.PLAIN, FrameStyle.GREEK_KEY, FocalStyle.NONE, false), true);
            String what = w + "x" + d;
            assertMirror(g, "greek key " + what);
            assertEquals(PRIMARY, g[2][2], what);
            assertEquals(TRIM, g[4][4], what);
            // The key line is drawn all round: the wall's first blocks past the corner boss carry it
            assertTrue(count(g, TRIM) > 2 * (w + d), "meander drawn in " + what);
            for (int z = 5; z < d - 5; z++)
                for (int x = 5; x < w - 5; x++) assertEquals(BASE, g[z][x], what + " field at " + x + "," + z);
        }
        // An even room under the minimum gets the inset border instead
        int[][] key = gen(22, 22, new ComposerConfig(FieldStyle.PLAIN, FrameStyle.GREEK_KEY, FocalStyle.MEDALLION, true), true);
        int[][] inset = gen(22, 22, new ComposerConfig(FieldStyle.PLAIN, FrameStyle.INSET_BORDER, FocalStyle.MEDALLION, true), true);
        assertArrayEquals(inset, key);
    }

    @Test
    void octagonDotFieldTilesFromTheCenterOnEvenRooms() {
        int[][] g = gen(30, 30, new ComposerConfig(FieldStyle.OCTAGON_DOT, FrameStyle.NONE, FocalStyle.NONE, false), false);
        assertMirror(g, "even octagon dot");
        for (int z = 0; z < 30; z++)
            for (int x = 0; x < 30; x++) {
                assertEquals(g[z][x], g[x][z], "square symmetric at " + x + "," + z);
                if (x + 6 < 30) assertEquals(g[z][x], g[z][x + 6], "repeats every 6 at " + x + "," + z);
            }
        // An even octagon (4 wide) around the center point, 2 wide grout, and a 2 x 2 dot where four meet
        assertEquals(BASE, g[14][14]);
        assertEquals(BASE, g[15][15]);
        assertEquals(SECONDARY, g[16][16], "cut corner");
        assertEquals(SECONDARY, g[14][17], "grout between octagons");
        assertEquals(PRIMARY, g[17][17], "dot");
        assertEquals(PRIMARY, g[18][18], "dot");
        // Lights fall on the dots, one per dot, mirrored
        int[][] lit = gen(30, 30, new ComposerConfig(FieldStyle.OCTAGON_DOT, FrameStyle.NONE, FocalStyle.NONE, true), true);
        assertMirror(lit, "lit even octagon dot");
        int lights = 0;
        for (int z = 0; z < 30; z++)
            for (int x = 0; x < 30; x++)
                if (lit[z][x] == ACCENT) {
                    lights++;
                    assertEquals(PRIMARY, g[z][x], "a light replaces a dot at " + x + "," + z);
                }
        assertTrue(lights >= 4, "lights " + lights);
    }

    // ---- Floor: lighting ----

    @Test
    void hiddenLightsAreSymmetricInsideTheSkirtingAndCoverEveryRoom() {
        for (int[] s : FLOOR_SIZES) {
            int w = s[0], d = s[1];
            ComposerConfig cc = new ComposerConfig(FieldStyle.PLAIN, FrameStyle.NONE, FocalStyle.NONE, true);
            int[][] g = gen(w, d, cc, true);
            String what = w + "x" + d;
            assertMirror(g, "lights " + what);
            List<int[]> lights = new ArrayList<>();
            for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) if (g[z][x] == ACCENT) lights.add(new int[]{x, z});
            assertFalse(lights.isEmpty(), what);
            for (int[] l : lights) {
                assertTrue(l[0] > 0 && l[1] > 0 && l[0] < w - 1 && l[1] < d - 1, "never on the skirting " + what);
            }
            for (int i = 0; i < lights.size(); i++)
                for (int j = i + 1; j < lights.size(); j++) {
                    int dist = Math.max(Math.abs(lights.get(i)[0] - lights.get(j)[0]), Math.abs(lights.get(i)[1] - lights.get(j)[1]));
                    boolean centerFallback = Math.min(w, d) < 10 && dist >= 1; // a tiny room's center pair
                    assertTrue(dist >= 3 || centerFallback, "lights stay apart " + what + " " + dist);
                }
            // Mob-proof: every cell is within light reach (block light 15 drops 1 per block)
            for (int z = 0; z < d; z++)
                for (int x = 0; x < w; x++) {
                    int nearest = Integer.MAX_VALUE;
                    for (int[] l : lights) nearest = Math.min(nearest, Math.abs(l[0] - x) + Math.abs(l[1] - z));
                    assertTrue(nearest <= 12, "cell " + x + "," + z + " of " + what + " is " + nearest + " from a light");
                }
        }
    }

    @Test
    void lightsProtectFocalPointsAndTrimLinesOnEverySize() {
        for (int[] s : FLOOR_SIZES) {
            int w = s[0], d = s[1];
            for (FrameStyle frame : new FrameStyle[]{FrameStyle.INSET_BORDER, FrameStyle.DOUBLE_PINSTRIPE, FrameStyle.RUNNER}) {
                ComposerConfig lit = new ComposerConfig(FieldStyle.PLAIN, frame, FocalStyle.MEDALLION, true);
                ComposerConfig unlit = lit.withHiddenLighting(false);
                int[][] a = gen(w, d, lit, true), b = gen(w, d, unlit, true);
                for (int z = 0; z < d; z++)
                    for (int x = 0; x < w; x++)
                        if (a[z][x] != b[z][x]) {
                            assertEquals(ACCENT, a[z][x], "lighting only adds accents");
                            assertTrue(b[z][x] == BASE || b[z][x] == SECONDARY || b[z][x] == PRIMARY,
                                    "a light replaced " + b[z][x] + " at " + x + "," + z + " in " + w + "x" + d + " " + frame);
                        }
                // The focal points are exactly as they are unlit
                for (double[] p : FloorDesigner.focalPoints(w, d))
                    for (int z = (int) Math.floor(p[1]) - 1; z <= (int) Math.ceil(p[1]) + 1; z++)
                        for (int x = (int) Math.floor(p[0]) - 1; x <= (int) Math.ceil(p[0]) + 1; x++)
                            if (x >= 0 && z >= 0 && x < w && z < d) assertEquals(b[z][x], a[z][x], "focal point untouched at " + x + "," + z);
            }
        }
    }

    @Test
    void lightLinesAreSymmetricAscendingAndInsideTheWalls() {
        for (int n = 5; n <= 81; n++)
            for (int s = 4; s <= 8; s++)
                for (boolean octagons : new boolean[]{false, true}) {
                    int[] line = FloorDesigner.lightLine(n, s, octagons);
                    assertTrue(line.length > 0, n + " " + s);
                    for (int i = 0; i < line.length; i++) {
                        assertTrue(line[i] >= 1 && line[i] <= n - 2, "inside the walls " + n + " " + s);
                        assertEquals(n - 1, line[i] + line[line.length - 1 - i], "mirror " + n + " " + s);
                        if (i > 0) assertTrue(line[i] > line[i - 1], "ascending");
                    }
                }
    }

    // ---- Floor: wear ----

    @Test
    void weatheringIsASubtleCoherentSeededPatchworkClearOfTrimAndMotifs() {
        for (int[] s : new int[][]{{33, 33}, {40, 40}, {21, 31}, {39, 39}, {12, 16}}) {
            for (int seed : new int[]{1, 2, 3, 7, 11}) {
                int w = s[0], d = s[1];
                ComposerConfig worn = new ComposerConfig(FieldStyle.WEATHERED, FrameStyle.INSET_BORDER, FocalStyle.MEDALLION, true);
                ComposerConfig plain = worn.withField(FieldStyle.PLAIN);
                int[][] a = FloorDesigner.generate(Config.composed(w, d, worn, 3, seed, true));
                int[][] b = FloorDesigner.generate(Config.composed(w, d, plain, 3, seed, true));
                boolean[][] wear = new boolean[d][w];
                int wearCells = 0, field = 0;
                for (int z = 0; z < d; z++)
                    for (int x = 0; x < w; x++) {
                        if (b[z][x] == BASE) field++;
                        if (a[z][x] == b[z][x]) continue;
                        assertEquals(BASE, b[z][x], "wear only turns plain field");
                        assertEquals(FloorDesigner.WEAR, a[z][x]);
                        wear[z][x] = true;
                        wearCells++;
                        // Clear of every trim line, band, motif and light
                        for (int zz = Math.max(0, z - 1); zz <= Math.min(d - 1, z + 1); zz++)
                            for (int xx = Math.max(0, x - 1); xx <= Math.min(w - 1, x + 1); xx++)
                                assertTrue(b[zz][xx] == BASE, "wear at " + x + "," + z + " touches " + b[zz][xx] + " in " + w + "x" + d);
                    }
                String what = w + "x" + d + " seed " + seed;
                double share = wearCells / (double) field;
                if (Math.min(w, d) >= 20) assertTrue(share > 0.04 && share < 0.22, "subtle: " + share + " " + what);
                else assertTrue(share < 0.22, "subtle: " + share + " " + what);
                // No lone speckles: every patch is at least 4 blocks
                boolean[][] seen = new boolean[d][w];
                for (int z = 0; z < d; z++)
                    for (int x = 0; x < w; x++) {
                        if (!wear[z][x] || seen[z][x]) continue;
                        int size = 0;
                        ArrayDeque<int[]> open = new ArrayDeque<>();
                        open.add(new int[]{x, z});
                        seen[z][x] = true;
                        while (!open.isEmpty()) {
                            int[] c = open.poll();
                            size++;
                            for (int[] n : new int[][]{{c[0] + 1, c[1]}, {c[0] - 1, c[1]}, {c[0], c[1] + 1}, {c[0], c[1] - 1}})
                                if (n[0] >= 0 && n[1] >= 0 && n[0] < w && n[1] < d && wear[n[1]][n[0]] && !seen[n[1]][n[0]]) {
                                    seen[n[1]][n[0]] = true;
                                    open.add(n);
                                }
                        }
                        assertTrue(size >= 4, "patch of " + size + " at " + x + "," + z + " " + what);
                    }
            }
        }
    }

    @Test
    void wearMirrorsAcrossACorridor() {
        ComposerConfig worn = new ComposerConfig(FieldStyle.WEATHERED, FrameStyle.INSET_BORDER, FocalStyle.COMPASS, true);
        int cells = 0;
        for (int seed = 1; seed <= 20; seed++) for (int width : new int[]{5, 6, 9, 11}) {
            int[][] g = FloorDesigner.generate(Config.composed(width, 25, worn, 3, seed, true));
            for (int[] row : g) for (int x = 0; x < width; x++) {
                if (row[x] == FloorDesigner.WEAR) cells++;
                assertEquals(row[x] == FloorDesigner.WEAR, row[width - 1 - x] == FloorDesigner.WEAR, width + " wide, seed " + seed);
            }
        }
        assertTrue(cells > 0);
    }

    @Test
    void weatheringPatchesAreCoherentNotIndependentSpeckle() {
        // Independent speckle at the same share would put most wear next to unworn blocks only; patches clump
        int w = 41, d = 41;
        ComposerConfig worn = new ComposerConfig(FieldStyle.WEATHERED, FrameStyle.NONE, FocalStyle.NONE, false);
        int[][] g = FloorDesigner.generate(Config.composed(w, d, worn, 3, 5, false));
        int wear = 0, wearWithWearNeighbor = 0;
        for (int z = 1; z < d - 1; z++)
            for (int x = 1; x < w - 1; x++) {
                if (g[z][x] != FloorDesigner.WEAR) continue;
                wear++;
                int near = 0;
                for (int[] n : new int[][]{{x + 1, z}, {x - 1, z}, {x, z + 1}, {x, z - 1}}) if (g[n[1]][n[0]] == FloorDesigner.WEAR) near++;
                if (near >= 2) wearWithWearNeighbor++;
            }
        assertTrue(wear > 0);
        assertTrue(wearWithWearNeighbor > wear * 0.6, "wear clumps: " + wearWithWearNeighbor + " of " + wear + " have two wear neighbors");
    }

    // ---- Floor: balance ----

    @Test
    void everyLayerComboStaysBalancedAtEvenAndOddSizes() {
        int[][] rooms = {{12, 16}, {16, 12}, {20, 20}, {24, 24}, {39, 39}, {40, 40}, {30, 81}, {81, 22}, {9, 9}, {8, 31}, {5, 17}, {6, 6}};
        for (int[] room : rooms) {
            for (FieldStyle field : FieldStyle.values())
                for (FrameStyle frame : FrameStyle.values())
                    for (FocalStyle focal : FocalStyle.values())
                        for (boolean lit : new boolean[]{false, true}) {
                            ComposerConfig cc = new ComposerConfig(field, frame, focal, lit);
                            boolean border = Math.min(room[0], room[1]) >= 15;
                            Config cfg = Config.composed(room[0], room[1], cc, 3, 7, border);
                            double[] b = composedBalance(cfg);
                            String what = room[0] + "x" + room[1] + " " + cc + " border=" + border;
                            if (!(field == FieldStyle.TUMBLING_BLOCK || field == FieldStyle.OCTAGON_DOT
                                    || (frame == FrameStyle.GREEK_KEY && Math.min(room[0], room[1]) >= FloorDesigner.GREEK_KEY_MIN)))
                                assertArrayEquals(balance(FloorDesigner.generate(cfg)), b, 1e-9, "no pattern layer: " + what);
                            assertTrue(b[0] >= 0.56, "field " + b[0] + " " + what);
                            assertTrue(b[1] <= MAX_FRAMING, "framing " + b[1] + " " + what);
                            assertTrue(b[2] <= MAX_ACCENT, "accent " + b[2] + " " + what);
                        }
        }
    }

    @Test
    void plankAxesFollowTheirPlanksOnEvenFloors() {
        for (FieldStyle field : new FieldStyle[]{FieldStyle.PARQUET, FieldStyle.HERRINGBONE}) {
            for (int[] s : new int[][]{{32, 32}, {30, 24}, {33, 32}}) {
                Config cfg = Config.composed(s[0], s[1], new ComposerConfig(field, FrameStyle.NONE, FocalStyle.NONE, false), 3, 7, false);
                int[][] g = FloorDesigner.generate(cfg);
                int[][] axes = FloorDesigner.axisMap(cfg, g);
                for (int z = 0; z < s[1]; z++)
                    for (int x = 0; x < s[0]; x++)
                        assertNotEquals(FloorDesigner.AXIS_DEFAULT, axes[z][x], field + " is all planks at " + x + "," + z);
            }
        }
        // Herringbone planks alternate with their neighbors, and the V mirrors on an even floor too
        Config cfg = Config.composed(30, 24, new ComposerConfig(FieldStyle.HERRINGBONE, FrameStyle.NONE, FocalStyle.NONE, false), 3, 7, false);
        int[][] g = FloorDesigner.generate(cfg);
        int[][] axes = FloorDesigner.axisMap(cfg, g);
        assertMirror(g, "even herringbone");
        assertMirror(axes, "even herringbone axes");
        for (int z = 0; z < 24; z++)
            for (int x = 0; x < 30; x++)
                assertEquals(g[z][x] == BASE ? FloorDesigner.AXIS_X : FloorDesigner.AXIS_Z, axes[z][x]);
    }

    // ---- Wall ----

    private static boolean columnsEqual(int[][] g, int a, int b) {
        for (int[] row : g) if (row[a] != row[b]) return false;
        return true;
    }

    private static int emptyRegions(int[][] g, int x0, int x1) {
        boolean[][] seen = new boolean[g.length][g[0].length];
        int regions = 0;
        for (int y = 1; y < g.length; y++) // the top row is the crenels, not an opening
            for (int x = x0; x <= x1; x++) {
                if (g[y][x] != WallDesigner.EMPTY || seen[y][x]) continue;
                regions++;
                ArrayDeque<int[]> open = new ArrayDeque<>();
                open.add(new int[]{x, y});
                seen[y][x] = true;
                while (!open.isEmpty()) {
                    int[] c = open.poll();
                    for (int[] n : new int[][]{{c[0] + 1, c[1]}, {c[0] - 1, c[1]}, {c[0], c[1] + 1}, {c[0], c[1] - 1}})
                        if (n[0] >= x0 && n[0] <= x1 && n[1] >= 1 && n[1] < g.length && g[n[1]][n[0]] == WallDesigner.EMPTY && !seen[n[1]][n[0]]) {
                            seen[n[1]][n[0]] = true;
                            open.add(n);
                        }
                }
            }
        return regions;
    }

    @Test
    void everyWallBayMirrorsAndJoinsAtItsPilasterAtEveryWidth() {
        for (WallDesigner.Style style : WallDesigner.Style.values())
            for (int w = WallDesigner.MIN_BAY; w <= WallDesigner.MAX_BAY; w++)
                for (int h : new int[]{7, 8, 12, 21, 35})
                    for (boolean open : new boolean[]{true, false})
                        for (boolean battlements : new boolean[]{false, true})
                            for (boolean door : new boolean[]{false, true}) {
                                var cfg = new WallDesigner.Config(style, w, h, open, battlements, 3, 1, door, 2);
                                int[][] g = WallDesigner.generate(cfg);
                                String what = style + " " + w + "x" + h + " open=" + open + " bat=" + battlements + " door=" + door;
                                assertEquals(h, g.length, what);
                                assertEquals(w, g[0].length, what);
                                for (int y = 0; y < h; y++)
                                    for (int x = 0; x < w; x++)
                                        assertEquals(g[y][x], g[y][w - 1 - x], "mirror " + what + " at " + x + "," + y);
                                assertTrue(columnsEqual(g, 0, w - 1), "the bay starts and ends on the same pilaster " + what);
                            }
    }

    @Test
    void wallBaysJoinSeamlesslyAndTheDoorIsInTheMiddleBay() {
        for (WallDesigner.Style style : WallDesigner.Style.values())
            for (int w : new int[]{5, 6, 11, 12, 13, 14})
                for (int bays = 2; bays <= WallDesigner.MAX_BAYS; bays++) {
                    int h = 16;
                    var cfg = new WallDesigner.Config(style, w, h, true, true, 5, bays, true, 1);
                    int[][] g = WallDesigner.generate(cfg);
                    String what = style + " " + w + " x" + bays;
                    assertEquals(cfg.totalWidth(), g[0].length, what);
                    assertEquals((w - 1) * bays + 1, g[0].length, what);
                    // Joins: every shared pilaster column is the same pilaster either side
                    for (int b = 1; b < bays; b++) assertTrue(columnsEqual(g, b * (w - 1), (b - 1) * (w - 1)), "join " + b + " " + what);
                    // The whole wall mirrors
                    for (int y = 0; y < h; y++)
                        for (int x = 0; x < g[0].length; x++)
                            assertEquals(g[y][x], g[y][g[0].length - 1 - x], "wall mirror " + what + " at " + x + "," + y);
                    // One door at the ground in the middle bay (the middle two for an even count); windows elsewhere
                    for (int b = 0; b < bays; b++) {
                        boolean middle = bays % 2 == 1 ? b == bays / 2 : (b == bays / 2 - 1 || b == bays / 2);
                        boolean groundOpen = false;
                        for (int x = b * (w - 1); x <= (b + 1) * (w - 1); x++) groundOpen |= g[h - 1][x] == WallDesigner.EMPTY;
                        assertEquals(middle, groundOpen, "door in bay " + b + " " + what);
                        int openings = emptyRegions(g, b * (w - 1), (b + 1) * (w - 1));
                        if (middle) assertEquals(1, openings, "only the door in bay " + b + " " + what);
                        else assertTrue(openings >= 1, "a window in bay " + b + " " + what);
                    }
                }
    }

    @Test
    void doorsAndWindowsAreCenteredWithTheBaysParity() {
        for (int w = 5; w <= 35; w++) {
            var cfg = new WallDesigner.Config(WallDesigner.Style.MEDIEVAL_BAY, w, 18, true, false, 1, 1, true, 1);
            int[][] g = WallDesigner.generate(cfg);
            int open = 0;
            for (int x = 0; x < w; x++) if (g[17][x] == WallDesigner.EMPTY) open++;
            assertTrue(open >= 2, "a door at width " + w);
            assertEquals(w % 2, open % 2, "the door is as odd or even as the bay, so it is centered " + w);
            assertEquals(WallDesigner.EMPTY, g[17][(w - 1) / 2]);
            assertEquals(WallDesigner.EMPTY, g[17][w / 2]);
            // A window in the same bay without a door: same parity, and a wall margin of at least 2 each side
            var win = new WallDesigner.Config(WallDesigner.Style.MEDIEVAL_BAY, w, 18, true, false, 1, 1, false, 1);
            int[][] wg = WallDesigner.generate(win);
            int first = -1, count = 0;
            for (int y = 0; y < 18; y++)
                for (int x = 0; x < w; x++)
                    if (wg[y][x] == WallDesigner.EMPTY && y == 8) { if (first < 0) first = x; count++; }
            assertTrue(count > 0, "a window at width " + w);
            assertEquals(w % 2, count % 2, "window parity " + w);
            assertTrue(first >= (w >= 6 ? 2 : 1), "window keeps a margin " + w + " first=" + first);
        }
    }

    @Test
    void battlementsMirrorAndEndOnMerlons() {
        for (int w = 5; w <= 35; w++) {
            var cfg = new WallDesigner.Config(WallDesigner.Style.CASTLE_WALL, w, 12, true, true, 1, 1, false, 1);
            int[][] g = WallDesigner.generate(cfg);
            assertEquals(WallDesigner.PRIMARY, g[0][0]);
            assertEquals(WallDesigner.PRIMARY, g[0][w - 1]);
            int crenels = 0;
            for (int x = 0; x < w; x++) {
                assertEquals(g[0][x], g[0][w - 1 - x], "battlements mirror at " + x + " of " + w);
                if (g[0][x] == WallDesigner.EMPTY) crenels++;
            }
            if (w >= 7) assertTrue(crenels >= 2, "crenels at " + w);
            // Merlons at both ends are 1-3 blocks wide, so no end is cut short
            int lead = 0;
            while (lead < w && g[0][lead] != WallDesigner.EMPTY) lead++;
            if (crenels > 0) assertTrue(lead >= 1 && lead <= 3, "end merlon of " + lead + " at " + w);
        }
    }

    @Test
    void fitBaysCutsAnyWallWidthExactlyWhenItCan() {
        int exact = 0;
        for (int total = 5; total <= 171; total++) {
            WallDesigner.BayFit fit = WallDesigner.fitBays(total);
            assertTrue(fit.bays() >= 1 && fit.bays() <= WallDesigner.MAX_BAYS);
            assertTrue(fit.bayWidth() >= WallDesigner.MIN_BAY && fit.bayWidth() <= WallDesigner.MAX_BAY);
            if (fit.exact()) {
                exact++;
                assertEquals(total, fit.totalWidth(), "exact fit of " + total);
                var cfg = new WallDesigner.Config(WallDesigner.Style.MEDIEVAL_BAY, fit.bayWidth(), 12, true, false, 1, fit.bays(), false, 1);
                assertEquals(total, WallDesigner.generate(cfg)[0].length);
            } else {
                assertNotEquals(total, fit.totalWidth());
            }
        }
        assertTrue(exact > 90, "most widths fit exactly: " + exact);
        assertEquals(new WallDesigner.BayFit(1, 13, true), WallDesigner.fitBays(13));
        assertEquals(new WallDesigner.BayFit(4, 13, true), WallDesigner.fitBays(49));
        assertEquals(new WallDesigner.BayFit(3, 13, true), WallDesigner.fitBays(37));
        for (int total = 5; total <= 35; total++) assertTrue(WallDesigner.fitBays(total).exact(), "a single bay: " + total);
    }

    @Test
    void wallsAreDeterministic() {
        for (WallDesigner.Style style : WallDesigner.Style.values()) {
            var cfg = new WallDesigner.Config(style, 14, 20, true, true, 99, 3, true, 2);
            assertArrayEquals(WallDesigner.generate(cfg), WallDesigner.generate(cfg), style.name());
        }
    }

    // ---- Ceiling ----

    private static final int[][] CEILING_SIZES = {{5, 5}, {6, 6}, {5, 17}, {12, 16}, {16, 12}, {11, 11}, {25, 25}, {39, 39}, {40, 40}, {33, 21},
            {81, 81}, {80, 80}, {5, 81}, {81, 6}};

    @Test
    void ceilingSizesAreHeldFiveToEightyOneAndKeepTheirParity() {
        assertEquals(5, new CeilingDesigner.Config(CeilingDesigner.Style.COFFERED, 1, 2, 3, 2, 1, true).width());
        assertEquals(81, new CeilingDesigner.Config(CeilingDesigner.Style.COFFERED, 300, 200, 3, 2, 1, true).depth());
        assertEquals(12, new CeilingDesigner.Config(CeilingDesigner.Style.COFFERED, 12, 16, 3, 2, 1, true).width());
    }

    @Test
    void everyCeilingStyleFitsMirrorsAndIsDeterministic() {
        for (CeilingDesigner.Style style : CeilingDesigner.Style.values())
            for (int[] s : CEILING_SIZES)
                for (int layers = 1; layers <= 3; layers++)
                    for (boolean border : new boolean[]{false, true}) {
                        var cfg = new CeilingDesigner.Config(style, s[0], s[1], 3, layers, 4, border);
                        CeilingDesigner.Result r = CeilingDesigner.generate(cfg);
                        String what = style + " " + s[0] + "x" + s[1] + " layers=" + layers + " border=" + border;
                        assertEquals(s[1], r.grid().length, what);
                        assertEquals(s[0], r.grid()[0].length, what);
                        assertMirror(r.grid(), what);
                        assertMirror(r.relief(), "relief " + what);
                        for (int[] row : r.grid()) for (int v : row) assertTrue(v >= EMPTY && v <= ACCENT, what);
                        assertArrayEquals(r.grid(), CeilingDesigner.generate(cfg).grid(), what);
                        if (layers == 1) for (int[] row : r.relief()) for (int v : row) assertEquals(0, v, "flat " + what);
                        if (border) for (int x = 0; x < s[0]; x++) assertEquals(CeilingDesigner.TRIM, r.grid()[0][x], what);
                    }
    }

    @Test
    void beamLinesAreSpreadSoWholeCofferFitsBetweenTheWalls() {
        for (int last = 4; last <= 80; last++)
            for (int pitch = 3; pitch <= 8; pitch++) {
                int[] lines = CeilingDesigner.fitLines(last, pitch);
                int n = lines.length - 1;
                String what = "last=" + last + " pitch=" + pitch;
                assertEquals(0, lines[0], what);
                assertEquals(last, lines[n], what);
                int minGap = Integer.MAX_VALUE, maxGap = 0;
                for (int i = 0; i <= n; i++) {
                    assertEquals(last, lines[i] + lines[n - i], "mirror " + what);
                    if (i > 0) {
                        int gap = lines[i] - lines[i - 1];
                        assertTrue(gap >= 2, "a coffer between beams " + what);
                        minGap = Math.min(minGap, gap);
                        maxGap = Math.max(maxGap, gap);
                    }
                }
                assertTrue(maxGap - minGap <= 1, "coffers are equal to within a block " + what + " " + Arrays.toString(lines));
                if (last >= 2 * pitch) assertTrue(Math.abs(last / (double) n - pitch) <= pitch / 2.0 + 1, "near the pitch " + what + " n=" + n);
            }
    }

    @Test
    void cofferedCeilingLightsEveryCofferAndKeepsBeamsClear() {
        for (int[] s : new int[][]{{25, 25}, {24, 24}, {33, 21}, {40, 17}, {81, 81}, {12, 16}, {7, 7}}) {
            var cfg = new CeilingDesigner.Config(CeilingDesigner.Style.COFFERED, s[0], s[1], 3, 2, 1, false);
            int[][] g = CeilingDesigner.generate(cfg).grid();
            String what = s[0] + "x" + s[1];
            int pitch = 6;
            int[] lx = CeilingDesigner.fitLines(s[0] - 1, pitch), lz = CeilingDesigner.fitLines(s[1] - 1, pitch);
            // A light inside every coffer; beams (trim) run between them and meet in primary
            for (int i = 0; i + 1 < lx.length; i++)
                for (int j = 0; j + 1 < lz.length; j++) {
                    boolean lit = false;
                    for (int z = lz[j] + 1; z < lz[j + 1]; z++)
                        for (int x = lx[i] + 1; x < lx[i + 1]; x++) lit |= g[z][x] == CeilingDesigner.ACCENT;
                    assertTrue(lit, "coffer " + i + "," + j + " lit in " + what);
                }
            for (int x : lx) for (int z : lz) assertEquals(CeilingDesigner.PRIMARY, g[z][x], "beam crossing " + x + "," + z + " in " + what);
        }
    }

    @Test
    void timberBeamsHaveOneOnEachWallAndLanternsAtTheCrossings() {
        for (int[] s : new int[][]{{25, 25}, {24, 26}, {33, 12}, {81, 81}, {6, 6}, {5, 9}}) {
            var cfg = new CeilingDesigner.Config(CeilingDesigner.Style.TIMBER_BEAMS, s[0], s[1], 3, 2, 1, false);
            int[][] g = CeilingDesigner.generate(cfg).grid();
            String what = s[0] + "x" + s[1];
            int w = s[0], d = s[1];
            for (int x = 0; x < w; x++) {
                int top = g[0][x], bottom = g[d - 1][x];
                assertTrue(top == CeilingDesigner.PRIMARY || top == CeilingDesigner.ACCENT, "a rafter on the first wall " + what);
                assertEquals(top, bottom, "and the last " + what);
            }
            assertTrue(count(g, CeilingDesigner.ACCENT) >= 4, "lanterns at the crossings " + what);
        }
    }

    @Test
    void ceilingCentersAreLitOnEvenAndOddRooms() {
        for (CeilingDesigner.Style style : new CeilingDesigner.Style[]{CeilingDesigner.Style.DOME, CeilingDesigner.Style.CHANDELIER, CeilingDesigner.Style.RIBBED_VAULT}) {
            for (int[] s : new int[][]{{5, 5}, {6, 6}, {12, 16}, {25, 25}, {40, 40}, {5, 17}}) {
                var cfg = new CeilingDesigner.Config(style, s[0], s[1], 3, 2, 1, true);
                int[][] g = CeilingDesigner.generate(cfg).grid();
                for (int z = (s[1] - 1) / 2; z <= s[1] / 2; z++)
                    for (int x = (s[0] - 1) / 2; x <= s[0] / 2; x++)
                        assertEquals(CeilingDesigner.ACCENT, g[z][x], style + " center light in " + s[0] + "x" + s[1]);
            }
        }
        for (int[] s : new int[][]{{25, 25}, {24, 24}, {5, 5}, {6, 9}}) {
            int[][] g = CeilingDesigner.generate(new CeilingDesigner.Config(CeilingDesigner.Style.SKYLIGHT, s[0], s[1], 3, 2, 1, false)).grid();
            assertTrue(count(g, CeilingDesigner.EMPTY) > 0, "skylight open at " + s[0] + "x" + s[1]);
        }
    }

    @Test
    void differentSeedsOnlyChangeWhatTheyShould() {
        // Beams and coffers do not depend on the seed; the chandelier's arms do
        for (CeilingDesigner.Style style : new CeilingDesigner.Style[]{CeilingDesigner.Style.COFFERED, CeilingDesigner.Style.TIMBER_BEAMS, CeilingDesigner.Style.SKYLIGHT}) {
            var a = new CeilingDesigner.Config(style, 25, 25, 3, 2, 1, true);
            var b = new CeilingDesigner.Config(style, 25, 25, 3, 2, 2, true);
            assertArrayEquals(CeilingDesigner.generate(a).grid(), CeilingDesigner.generate(b).grid(), style.name());
        }
        Set<String> chandeliers = new HashSet<>();
        for (int seed = 0; seed < 8; seed++)
            chandeliers.add(Arrays.deepToString(CeilingDesigner.generate(new CeilingDesigner.Config(CeilingDesigner.Style.CHANDELIER, 25, 25, 3, 2, seed, true)).grid()));
        assertTrue(chandeliers.size() > 1);
    }
}
