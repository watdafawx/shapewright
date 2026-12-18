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
                            double[] b = balance(composed(room[0], room[1], cc, border));
                            String what = room[0] + "x" + room[1] + " " + cc + " border=" + border;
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
            int[][] g = composed(33, 33, new ComposerConfig(field, FrameStyle.NONE, FocalStyle.NONE, false), false);
            assertEquals(33 * 33, count(g, BASE) + count(g, SECONDARY), field + " is only base and secondary");
            double secondary = count(g, SECONDARY) / (33.0 * 33);
            if (field == FieldStyle.PLAIN) assertEquals(0, secondary);
            else assertTrue(secondary > 0.05 && secondary <= 0.55, field + " secondary share " + secondary);
            if (field == FieldStyle.WEATHERED) assertEquals(0.17, secondary, 0.05, "weathering is subtle");
        }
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

    @Test
    void everyStyleStillGenerates() {
        for (Style style : Style.values()) {
            int[][] g = FloorDesigner.generate(new Config(style, Outline.SQUARE, 21, 17, 8, 3, 5, true));
            assertEquals(17, g.length, style.name());
            assertEquals(21, g[0].length, style.name());
        }
    }
}
