package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.shape.FloorDesigner.ComposerConfig;
import io.github.watdafawx.shapewright.shape.FloorDesigner.Config;
import io.github.watdafawx.shapewright.shape.FloorDesigner.FieldStyle;
import io.github.watdafawx.shapewright.shape.FloorDesigner.FocalStyle;
import io.github.watdafawx.shapewright.shape.FloorDesigner.FrameStyle;
import io.github.watdafawx.shapewright.shape.FloorDesigner.Style;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.List;

import static io.github.watdafawx.shapewright.shape.FloorDesigner.*;
import static org.junit.jupiter.api.Assertions.*;

class FloorComposerTest {

    private static final int[][] ROOMS = {{11, 11}, {15, 15}, {21, 21}, {33, 33}, {41, 41}, {81, 81},
            {11, 41}, {41, 11}, {15, 33}, {33, 21}, {13, 81}};

    private static int[][] composed(int w, int d, ComposerConfig cc, boolean border) {
        return FloorDesigner.generate(Config.composed(w, d, cc, 3, 7, border));
    }

    /** Fields and frames that draw a pattern layer, which the balance counts as field. */
    private static boolean patterned(ComposerConfig cc, int shortSide) {
        return cc.field() == FieldStyle.TUMBLING_BLOCK || cc.field() == FieldStyle.OCTAGON_DOT
                || (cc.frame() == FrameStyle.GREEK_KEY && shortSide >= GREEK_KEY_MIN);
    }

    private static void assertMirrorSymmetric(int[][] g, String what) {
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

    @Test
    void composedFillsTheWholeRoomWithLayers() {
        int[][] g = composed(33, 21, ComposerConfig.defaults(), true);
        assertEquals(21, g.length);
        assertEquals(33, g[0].length);
        assertEquals(0, count(g, EMPTY), "a room floor has no holes");
        for (int v : new int[]{BASE, SECONDARY, PRIMARY, TRIM, ACCENT}) assertTrue(count(g, v) > 0, "uses palette slot " + v);
        // Skirting, then the field before the inset frame line
        assertEquals(TRIM, g[0][16]);
        assertEquals(TRIM, g[10][0]);
        assertNotEquals(TRIM, g[1][16]);
        assertEquals(TRIM, g[2][16], "inset frame line");
        // Medallion center is an accent
        assertEquals(ACCENT, g[10][16]);
    }

    @Test
    void defaultRoomIsSeventyTwentyTen() {
        double[] b = balance(composed(33, 33, ComposerConfig.defaults(), true));
        assertEquals(0.70, b[0], 0.10, "field ~70%");
        assertEquals(0.20, b[1], 0.10, "framing ~20%");
        assertTrue(b[2] > 0.01 && b[2] <= 0.10, "accent ~10% or less: " + b[2]);
    }

    @Test
    void everyLayerComboStaysBalancedAtEveryRoomSize() {
        for (int[] room : ROOMS) {
            for (FieldStyle field : FieldStyle.values()) {
                for (FrameStyle frame : FrameStyle.values()) {
                    for (FocalStyle focal : FocalStyle.values()) {
                        for (boolean lit : new boolean[]{false, true}) {
                            ComposerConfig cc = new ComposerConfig(field, frame, focal, lit);
                            // The skirting alone is a third of an 11 x 11 room, so it is only checked from 15 up
                            boolean border = Math.min(room[0], room[1]) >= 15;
                            Config cfg = Config.composed(room[0], room[1], cc, 3, 7, border);
                            double[] b = composedBalance(cfg);
                            String what = room[0] + "x" + room[1] + " " + cc + " border=" + border;
                            if (!patterned(cc, Math.min(room[0], room[1])))
                                assertArrayEquals(balance(FloorDesigner.generate(cfg)), b, 1e-9, "no pattern layer: " + what);
                            assertTrue(b[0] >= 0.56, "field " + b[0] + " " + what);
                            assertTrue(b[1] <= MAX_FRAMING, "framing " + b[1] + " " + what);
                            assertTrue(b[2] <= MAX_ACCENT, "accent " + b[2] + " " + what);
                        }
                    }
                }
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = FocalStyle.class, names = {"MEDALLION", "OCTAGON", "DIAMOND"})
    void symmetricLayersGiveMirrorSymmetricFloors(FocalStyle focal) {
        for (FrameStyle frame : FrameStyle.values()) {
            for (int[] room : ROOMS) {
                int[][] g = composed(room[0], room[1], new ComposerConfig(FieldStyle.PLAIN, frame, focal, true), true);
                int d = g.length, w = g[0].length;
                for (int z = 0; z < d; z++)
                    for (int x = 0; x < w; x++) {
                        assertEquals(g[z][x], g[z][w - 1 - x], "mirror x " + frame + " " + w + "x" + d + " at " + x + "," + z);
                        assertEquals(g[z][x], g[d - 1 - z][x], "mirror z " + frame + " " + w + "x" + d + " at " + x + "," + z);
                    }
            }
        }
    }

    @Test
    void longRoomsGetAFocalPointPerBay() {
        int[][] g = composed(13, 81, new ComposerConfig(FieldStyle.PLAIN, FrameStyle.NONE, FocalStyle.MEDALLION, false), false);
        List<int[]> centers = FloorDesigner.focalCenters(13, 81);
        assertEquals(4, centers.size(), "81 / 13 gives four square-ish bays (capped at 4)");
        for (int[] c : centers) assertEquals(ACCENT, g[c[1]][c[0]], "bay center lit at " + c[0] + "," + c[1]);
        assertEquals(1, FloorDesigner.focalCenters(33, 21).size(), "a near-square room has one");
    }

    @Test
    void hiddenLightsSitOnAnEvenGridAndCoverTheRoom() {
        for (int[] room : ROOMS) {
            int w = room[0], d = room[1];
            int[][] g = composed(w, d, new ComposerConfig(FieldStyle.PLAIN, FrameStyle.NONE, FocalStyle.NONE, true), true);
            List<int[]> lights = new ArrayList<>();
            for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) if (g[z][x] == ACCENT) lights.add(new int[]{x, z});
            assertFalse(lights.isEmpty(), w + "x" + d);
            int spacing = FloorDesigner.lightSpacing(w / 2, d / 2);
            assertTrue(spacing == 5 || spacing == 6);
            for (int[] l : lights) {
                assertEquals(0, Math.floorMod(l[0] - w / 2, spacing), "on the grid through the center");
                assertEquals(0, Math.floorMod(l[1] - d / 2, spacing), "on the grid through the center");
                assertNotEquals(0, l[0], "never on the skirting");
                assertNotEquals(w - 1, l[0], "never on the skirting");
                assertEquals(ACCENT, g[d - 1 - l[1]][w - 1 - l[0]], "symmetric grid");
            }
            for (int i = 0; i < lights.size(); i++)
                for (int j = i + 1; j < lights.size(); j++) {
                    int dist = Math.max(Math.abs(lights.get(i)[0] - lights.get(j)[0]), Math.abs(lights.get(i)[1] - lights.get(j)[1]));
                    assertTrue(dist >= 5, "lights at least 5 apart");
                }
            // Mob-proof: every floor cell is within light reach (block light 15 drops 1 per block)
            for (int z = 0; z < d; z++)
                for (int x = 0; x < w; x++) {
                    int nearest = Integer.MAX_VALUE;
                    for (int[] l : lights) nearest = Math.min(nearest, Math.abs(l[0] - x) + Math.abs(l[1] - z));
                    assertTrue(nearest <= 12, "cell " + x + "," + z + " of " + w + "x" + d + " is " + nearest + " from a light");
                }
        }
    }

    @Test
    void lightsAvoidFocalPointsAndTrimLines() {
        int[][] g = composed(33, 33, new ComposerConfig(FieldStyle.PLAIN, FrameStyle.INSET_BORDER, FocalStyle.MEDALLION, true), true);
        int[][] unlit = composed(33, 33, new ComposerConfig(FieldStyle.PLAIN, FrameStyle.INSET_BORDER, FocalStyle.MEDALLION, false), true);
        for (int z = 0; z < 33; z++)
            for (int x = 0; x < 33; x++)
                if (g[z][x] != unlit[z][x]) {
                    assertEquals(ACCENT, g[z][x], "lighting only adds accents");
                    assertTrue(unlit[z][x] == BASE || unlit[z][x] == SECONDARY || unlit[z][x] == PRIMARY,
                            "a light replaced " + unlit[z][x] + " at " + x + "," + z);
                    assertTrue(Math.hypot(x - 16, z - 16) > 5.5, "not inside the medallion");
                }
    }

    @Test
    void everyFieldStyleIsMostlyCalm() {
        for (FieldStyle field : FieldStyle.values()) {
            if (field == FieldStyle.TUMBLING_BLOCK || field == FieldStyle.OCTAGON_DOT) continue; // tile patterns, below
            int[][] g = composed(33, 33, new ComposerConfig(field, FrameStyle.NONE, FocalStyle.NONE, false), false);
            int second = field == FieldStyle.WEATHERED ? FloorDesigner.WEAR : SECONDARY;
            assertEquals(33 * 33, count(g, BASE) + count(g, second), field + " is only base and its second block");
            double secondary = count(g, second) / (33.0 * 33);
            if (field == FieldStyle.PLAIN) assertEquals(0, secondary);
            else assertTrue(secondary > 0.05 && secondary <= 0.55, field + " secondary share " + secondary);
            if (field == FieldStyle.WEATHERED) assertEquals(0.17, secondary, 0.05, "weathering is subtle");
        }
    }

    @Test
    void tumblingBlocksShadeThreeFacesOfEveryCube() {
        int[][] g = composed(33, 33, new ComposerConfig(FieldStyle.TUMBLING_BLOCK, FrameStyle.NONE, FocalStyle.NONE, false), false);
        int n = 33 * 33;
        assertEquals(n, count(g, BASE) + count(g, SECONDARY) + count(g, PRIMARY), "top, left and right faces only");
        for (int v : new int[]{BASE, SECONDARY, PRIMARY}) {
            double share = count(g, v) / (double) n;
            assertTrue(share > 0.25 && share < 0.40, "face " + v + " share " + share);
        }
        for (int z = 0; z < 33; z++)
            for (int x = 0; x < 33; x++) {
                // The cubes mirror across the room's middle; a mirror swaps the left and right faces
                assertEquals(g[z][x] == BASE, g[z][32 - x] == BASE, "top faces mirror at " + x + "," + z);
                // Cubes repeat every 12 blocks across and every (6, 9) down at complexity 3
                if (x + 12 < 33) assertEquals(g[z][x], g[z][x + 12], "repeat across at " + x + "," + z);
                if (x + 6 < 33 && z + 9 < 33) assertEquals(g[z][x], g[z + 9][x + 6], "repeat down at " + x + "," + z);
            }
        // Every top face (light) sits directly above its cube's two side faces
        assertEquals(BASE, g[16 - 3][16], "top face above the center vertex");
        assertEquals(SECONDARY, g[16 + 2][16 - 2], "left face below it");
        assertEquals(PRIMARY, g[16 + 2][16 + 2], "right face below it");
    }

    @Test
    void tumblingBlocksKeepTheirShadingUnderFramesAndFocals() {
        for (FrameStyle frame : FrameStyle.values()) {
            for (FocalStyle focal : FocalStyle.values()) {
                ComposerConfig cc = new ComposerConfig(FieldStyle.TUMBLING_BLOCK, frame, focal, true);
                int[][] g = composed(33, 33, cc, true);
                int[][] bare = composed(33, 33, new ComposerConfig(FieldStyle.TUMBLING_BLOCK, FrameStyle.NONE, FocalStyle.NONE, false), false);
                assertTrue(balance(g)[1] > MAX_FRAMING, cc + ": the cube shading alone is more than the framing cap");
                // Between the frame band and the focal point the cubes are untouched (bar hidden lights)
                for (int z = 7; z < 26; z++)
                    for (int x = 7; x < 26; x++) {
                        if (frame == FrameStyle.RUNNER || Math.hypot(x - 16, z - 16) <= 7) continue;
                        if (g[z][x] != ACCENT) assertEquals(bare[z][x], g[z][x], cc + " cube shading at " + x + "," + z);
                    }
                if (frame == FrameStyle.INSET_BORDER || frame == FrameStyle.DOUBLE_PINSTRIPE)
                    assertEquals(TRIM, g[3][16], cc + " keeps its frame line");
                if (focal != FocalStyle.NONE) assertEquals(ACCENT, g[16][16], cc + " keeps its focal point");
            }
        }
    }

    @Test
    void octagonDotTilesFromTheCenter() {
        int[][] g = composed(31, 31, new ComposerConfig(FieldStyle.OCTAGON_DOT, FrameStyle.NONE, FocalStyle.NONE, false), false);
        assertMirrorSymmetric(g, "octagon dot");
        for (int z = 0; z < 31; z++)
            for (int x = 0; x < 31; x++) {
                assertEquals(g[z][x], g[x][z], "octagon dot is square-symmetric at " + x + "," + z);
                if (x + 6 < 31) assertEquals(g[z][x], g[z][x + 6], "repeats every 6 at " + x + "," + z);
            }
        int c = 15;
        assertEquals(BASE, g[c][c], "an octagon on the center");
        assertEquals(SECONDARY, g[c + 2][c + 2], "octagon corners are cut");
        assertEquals(SECONDARY, g[c][c + 3], "grout between octagons");
        assertEquals(PRIMARY, g[c + 3][c + 3], "a dot where four octagons meet");
        for (int[] arm : new int[][]{{2, 3}, {4, 3}, {3, 2}, {3, 4}}) assertEquals(TRIM, g[c + arm[1]][c + arm[0]], "dot arm");
        double base = count(g, BASE) / (31.0 * 31);
        assertTrue(base > 0.5, "mostly octagons: " + base);
        assertTrue(count(g, PRIMARY) > 0 && count(g, TRIM) > 0 && count(g, SECONDARY) > 0);

        // Hidden lights sit in the octagon centers
        int[][] lit = composed(31, 31, new ComposerConfig(FieldStyle.OCTAGON_DOT, FrameStyle.DOUBLE_PINSTRIPE, FocalStyle.NONE, true), true);
        assertMirrorSymmetric(lit, "lit octagon dot");
        int lights = 0;
        for (int z = 0; z < 31; z++)
            for (int x = 0; x < 31; x++)
                if (lit[z][x] == ACCENT) {
                    lights++;
                    assertEquals(0, Math.floorMod(x - c, 6), "light in an octagon center at " + x + "," + z);
                    assertEquals(0, Math.floorMod(z - c, 6), "light in an octagon center at " + x + "," + z);
                }
        assertTrue(lights > 0);
    }

    @Test
    void greekKeyRunsAroundTheRoom() {
        for (int[] room : new int[][]{{35, 35}, {23, 23}, {45, 25}, {41, 41}, {81, 33}}) {
            int w = room[0], d = room[1];
            int[][] g = composed(w, d, new ComposerConfig(FieldStyle.PLAIN, FrameStyle.GREEK_KEY, FocalStyle.NONE, false), true);
            String what = w + "x" + d;
            assertMirrorSymmetric(g, "greek key " + what);
            // Corner bosses
            assertEquals(PRIMARY, g[2][2], what);
            assertEquals(TRIM, g[4][4], what);
            assertEquals(BASE, g[3][3], what);
            // The first key on each side of a wall's middle: up the inner column, hooked back toward the wall
            int cx = w / 2;
            for (int e = 0; e <= 4; e++) assertEquals(TRIM, g[e][cx + 1], what + " key stem e" + e);
            assertEquals(BASE, g[2][cx], what + " gap at the wall's middle");
            assertEquals(TRIM, g[4][cx + 5], what + " top bar");
            assertEquals(BASE, g[4][cx + 6], what + " gap after the top bar");
            assertEquals(TRIM, g[2][cx + 3], what + " hook");
            assertEquals(BASE, g[3][cx + 3], what + " inside the hook");
            // Nothing past the band
            for (int z = 5; z < d - 5; z++)
                for (int x = 5; x < w - 5; x++) assertEquals(BASE, g[z][x], what + " field at " + x + "," + z);
            if (w == d) {
                for (int z = 0; z < d; z++)
                    for (int x = 0; x < w; x++) assertEquals(g[z][x], g[x][z], what + " walls match at " + x + "," + z);
            }
        }
        // Too small for a key: the inset border instead
        for (int size : new int[]{11, 15, 21}) {
            int[][] key = composed(size, size, new ComposerConfig(FieldStyle.PLAIN, FrameStyle.GREEK_KEY, FocalStyle.MEDALLION, true), true);
            int[][] inset = composed(size, size, new ComposerConfig(FieldStyle.PLAIN, FrameStyle.INSET_BORDER, FocalStyle.MEDALLION, true), true);
            assertArrayEquals(inset, key, size + "x" + size);
        }
    }

    @Test
    void showcaseFloorsKeepEveryLayer() {
        int[][] cubes = composed(33, 33, new ComposerConfig(FieldStyle.TUMBLING_BLOCK, FrameStyle.INSET_BORDER, FocalStyle.NONE, false), true);
        assertTrue(count(cubes, PRIMARY) > 33 * 33 / 4, "cube shading kept");
        assertEquals(TRIM, cubes[3][16], "inset border kept");

        int[][] key = composed(35, 35, new ComposerConfig(FieldStyle.PLAIN, FrameStyle.GREEK_KEY, FocalStyle.MEDALLION, true), true);
        int[][] bareKey = composed(35, 35, new ComposerConfig(FieldStyle.PLAIN, FrameStyle.GREEK_KEY, FocalStyle.NONE, false), true);
        for (int z = 0; z < 35; z++)
            for (int x = 0; x < 35; x++)
                if (Math.min(Math.min(x, 34 - x), Math.min(z, 34 - z)) < 5 && bareKey[z][x] == TRIM)
                    assertEquals(TRIM, key[z][x], "key line kept at " + x + "," + z);
        assertEquals(ACCENT, key[17][17], "medallion kept");
        assertTrue(count(key, TRIM) > count(bareKey, TRIM), "medallion ring drawn");

        int[][] dots = composed(31, 31, new ComposerConfig(FieldStyle.OCTAGON_DOT, FrameStyle.DOUBLE_PINSTRIPE, FocalStyle.NONE, true), true);
        assertEquals(TRIM, dots[3][15], "pinstripe kept");
        assertEquals(PRIMARY, dots[18][18], "dots kept");
    }

    @Test
    void seededComposerVariesAndOldConstructorsStillWork() {
        Config legacy = new Config(Style.MANDALA, Outline.QUATREFOIL, 33, 8, 3, 1, true);
        assertNull(legacy.composer());
        assertEquals(33, FloorDesigner.generate(legacy).length);
        Config legacy8 = new Config(Style.HERRINGBONE, Outline.SQUARE, 21, 15, 8, 3, 1, false);
        assertEquals(15, FloorDesigner.generate(legacy8).length);

        java.util.Set<String> looks = new java.util.HashSet<>();
        for (int seed = 1; seed <= 12; seed++) {
            Config c = new Config(Style.COMPOSED, Outline.QUATREFOIL, 25, 25, 8, 3, seed, true);
            looks.add(c.composerOrSeeded().toString());
            int[][] g = FloorDesigner.generate(c);
            assertEquals(0, count(g, EMPTY), "composed ignores the outline");
        }
        assertTrue(looks.size() > 3, "Randomize gives different layer stacks");
    }

    // ---- Plank orientation ----

    /** Every oriented cell's grain runs along its plank: an X plank's row keeps one value in its tile, a Z plank's column does. */
    private static void assertGrainFollowsPlanks(int[][] g, int[][] axes, int tile, int ox, int oz) {
        int d = g.length, w = g[0].length;
        for (int z = 0; z < d; z++)
            for (int x = 0; x < w; x++) {
                if (axes[z][x] == AXIS_DEFAULT) continue;
                int tx = Math.floorDiv(x + ox, tile), tz = Math.floorDiv(z + oz, tile);
                for (int k = 0; k < tile; k++) {
                    int nx = axes[z][x] == AXIS_X ? tx * tile - ox + k : x;
                    int nz = axes[z][x] == AXIS_Z ? tz * tile - oz + k : z;
                    if (nx < 0 || nz < 0 || nx >= w || nz >= d || axes[nz][nx] == AXIS_DEFAULT) continue;
                    assertEquals(axes[z][x], axes[nz][nx], "one axis per square at " + x + "," + z);
                    assertEquals(g[z][x], g[nz][nx], "plank " + (axes[z][x] == AXIS_X ? "row" : "column") + " is one block at " + x + "," + z);
                }
            }
    }

    @Test
    void parquetAxisMapWeavesSquaresAlternately() {
        Config cfg = new Config(Style.PARQUET, FloorDesigner.Outline.SQUARE, 33, 33, 8, 3, 1, false);
        int[][] g = FloorDesigner.generate(cfg);
        int[][] axes = FloorDesigner.axisMap(cfg, g);
        int tile = 6; // 3 + complexity
        assertEquals(AXIS_DEFAULT, axes[0][0], "grout keeps its default axis");
        assertEquals(AXIS_DEFAULT, axes[6][9], "grout keeps its default axis");
        int x = 0, z = 0, both = 0;
        for (int tz = 0; tz < 5; tz++)
            for (int tx = 0; tx < 5; tx++) {
                int a = axes[tz * tile + 2][tx * tile + 2], right = axes[tz * tile + 2][(tx + 1) * tile + 2];
                int below = axes[(tz + 1) * tile + 2][tx * tile + 2];
                assertNotEquals(AXIS_DEFAULT, a);
                assertNotEquals(a, right, "neighboring squares turn 90 degrees");
                assertNotEquals(a, below, "neighboring squares turn 90 degrees");
                if (a == AXIS_X) x++; else z++;
                both++;
            }
        assertEquals(both, x + z);
        assertTrue(x > 0 && z > 0, "both X and Z planks");
        assertGrainFollowsPlanks(g, axes, tile, 0, 0);
    }

    @Test
    void herringboneAxisMapAlternatesTheArms() {
        Config cfg = new Config(Style.HERRINGBONE, FloorDesigner.Outline.SQUARE, 33, 33, 8, 3, 1, true);
        int[][] g = FloorDesigner.generate(cfg);
        int[][] axes = FloorDesigner.axisMap(cfg, g);
        int len = 5; // 2 + complexity
        int x0 = 0, zs = 0;
        for (int z = 1; z < 32; z++)
            for (int x = 1; x < 32; x++) {
                if (axes[z][x] == AXIS_DEFAULT) {
                    assertTrue(g[z][x] == TRIM || g[z][x] == ACCENT, "only trim keeps its axis");
                    continue;
                }
                if (axes[z][x] == AXIS_X) x0++; else zs++;
                if (x + len < 32 && axes[z][x + len] != AXIS_DEFAULT)
                    assertNotEquals(axes[z][x], axes[z][x + len], "the next arm turns at " + x + "," + z);
            }
        assertTrue(x0 > 0 && zs > 0, "both X and Z arms");
        for (int i = 0; i < 33; i++) assertEquals(AXIS_DEFAULT, axes[0][i], "the trim border keeps its axis");
    }

    @Test
    void composedParquetFieldWeavesAndFramingStaysUpright() {
        Config plain = Config.composed(33, 33, new ComposerConfig(FieldStyle.PARQUET, FrameStyle.NONE, FocalStyle.NONE, false), 2, 7, false);
        int[][] g = FloorDesigner.generate(plain);
        int[][] axes = FloorDesigner.axisMap(plain, g);
        for (int[] row : axes) for (int a : row) assertNotEquals(AXIS_DEFAULT, a, "a bare parquet field is all planks");
        // t = 2; squares start one block before the center (ox = lx + 1)
        int t = 2, off = 1 - 33 / 2;
        assertGrainFollowsPlanks(g, axes, t, off, off);
        assertNotEquals(axes[16][16], axes[16][18], "neighboring squares turn 90 degrees");
        assertNotEquals(axes[16][16], axes[18][16], "neighboring squares turn 90 degrees");

        Config framed = Config.composed(33, 33, new ComposerConfig(FieldStyle.PARQUET, FrameStyle.INSET_BORDER, FocalStyle.MEDALLION, true), 3, 7, true);
        int[][] fg = FloorDesigner.generate(framed);
        int[][] fa = FloorDesigner.axisMap(framed, fg);
        int oriented = 0;
        for (int z = 0; z < 33; z++)
            for (int x = 0; x < 33; x++) {
                if (fg[z][x] == TRIM || fg[z][x] == PRIMARY || fg[z][x] == ACCENT) assertEquals(AXIS_DEFAULT, fa[z][x], "framing at " + x + "," + z);
                if (fa[z][x] != AXIS_DEFAULT) oriented++;
            }
        assertEquals(AXIS_DEFAULT, fa[16][16], "the medallion keeps its axis");
        assertTrue(oriented > 33 * 33 / 3, "most of the field is planks: " + oriented);
    }

    @Test
    void composedHerringbonePlanksAlternateWithTheirNeighbors() {
        Config cfg = Config.composed(31, 25, new ComposerConfig(FieldStyle.HERRINGBONE, FrameStyle.NONE, FocalStyle.NONE, false), 3, 7, false);
        int[][] g = FloorDesigner.generate(cfg);
        int[][] axes = FloorDesigner.axisMap(cfg, g);
        int x = 0, z = 0;
        for (int r = 0; r < g.length; r++)
            for (int c = 0; c < g[0].length; c++) {
                // Each plank is one block, its neighbors the other: grain and colour alternate together
                assertEquals(g[r][c] == BASE ? AXIS_X : AXIS_Z, axes[r][c], "at " + c + "," + r);
                if (axes[r][c] == AXIS_X) x++; else z++;
            }
        assertTrue(x > 0 && z > 0, "both X and Z planks");
        assertMirrorSymmetric(axes, "herringbone axes meet in a V");
    }

    @Test
    void stylesWithoutPlanksKeepTheDefaultAxis() {
        Config[] cfgs = {
                new Config(Style.MANDALA, FloorDesigner.Outline.QUATREFOIL, 21, 21, 8, 3, 1, true),
                Config.composed(21, 21, new ComposerConfig(FieldStyle.WEATHERED, FrameStyle.INSET_BORDER, FocalStyle.MEDALLION, true), 3, 7, true),
                Config.composed(21, 21, new ComposerConfig(FieldStyle.OCTAGON_DOT, FrameStyle.NONE, FocalStyle.NONE, false), 3, 7, true)};
        for (Config cfg : cfgs) {
            int[][] axes = FloorDesigner.axisMap(cfg, FloorDesigner.generate(cfg));
            for (int[] row : axes) for (int a : row) assertEquals(AXIS_DEFAULT, a, cfg.style() + " " + cfg.composer());
        }
    }

    @Test
    void everyStyleStillGenerates() {
        for (Style style : Style.values()) {
            int[][] g = FloorDesigner.generate(new Config(style, Outline.SQUARE, 21, 17, 8, 3, 5, true));
            assertEquals(17, g.length, style.name());
            assertEquals(21, g[0].length, style.name());
        }
    }
}
