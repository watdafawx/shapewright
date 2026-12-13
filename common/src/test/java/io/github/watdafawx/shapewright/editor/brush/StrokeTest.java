package io.github.watdafawx.shapewright.editor.brush;

import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.Mix;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.junit.jupiter.api.Test;


import static org.junit.jupiter.api.Assertions.*;

class StrokeTest {

    private static BrushSettings settings(BrushTool tool, int radius, int flat, int smooth, int natural, int strength) {
        return new BrushSettings(tool, radius, flat, smooth, natural, strength, 64, 1, Mix.NONE, true, true, null,
                Mask.NONE);
    }

    /** A step: low ground left of x = 0, high ground from there. */
    private static final Stroke.Ground STEP = (x, z) -> x < 0 ? 60 : 70;

    private static Stroke dabbed(Stroke stroke, int times) {
        for (int i = 0; i < times; i++) stroke.dab(0, 0, new LongOpenHashSet());
        return stroke;
    }

    @Test
    void flattenLevelsToTheTarget() {
        Stroke stroke = dabbed(new Stroke(settings(BrushTool.FLATTEN, 4, 100, 0, 0, 50), STEP), 1);
        assertEquals(64, stroke.target(-2, 0));
        assertEquals(64, stroke.target(2, 1));
        assertEquals(70, stroke.target(20, 0), "outside the brush nothing moves");
    }

    @Test
    void aSlopeRunsFromOneEndToTheOtherAndLevelsOffBeyond() {
        BrushSettings.Slope slope = new BrushSettings.Slope(-10, 80, 0, 10, 60, 0);
        assertEquals(70, slope.height(0, 5), "beside the middle");
        assertEquals(75, slope.height(-5, 0));
        assertEquals(80, slope.height(-30, 0));
        assertEquals(60, slope.height(30, 0));
        assertEquals(80, new BrushSettings.Slope(1, 80, 1, 1, 60, 1).height(9, 9), "no length, no ramp");
        Stroke stroke = dabbed(new Stroke(new BrushSettings(BrushTool.FLATTEN, 12, 100, 0, 0, 50, 64, 1, Mix.NONE,
                true, true, null, Mask.NONE, slope), STEP), 1);
        assertEquals(75, stroke.target(-5, 0));
        assertEquals(65, stroke.target(5, 2));
    }

    @Test
    void goingOverTheSameGroundDoesNotPileUp() {
        Stroke stroke = dabbed(new Stroke(settings(BrushTool.FLATTEN, 4, 50, 0, 0, 50), STEP), 20);
        assertEquals(62, stroke.target(-2, 0), "half way, however often");
        assertEquals(67, stroke.target(2, 0));
    }

    @Test
    void raisingAddsUpWhileHeld() {
        Stroke stroke = dabbed(new Stroke(settings(BrushTool.RAISE, 4, 0, 0, 0, 50), STEP), 6);
        assertEquals(73, stroke.target(0, 0));
        assertTrue(stroke.target(3, 0) < 73, "a hill, not a block");
        Stroke lower = dabbed(new Stroke(settings(BrushTool.LOWER, 4, 0, 0, 0, 100), STEP), 4);
        assertEquals(66, lower.target(0, 0));
    }

    @Test
    void naturalSoftensTheEdge() {
        Stroke stroke = new Stroke(settings(BrushTool.FLATTEN, 10, 100, 0, 100, 50), STEP);
        assertEquals(1f, stroke.falloff(0));
        assertTrue(stroke.falloff(8) > 0 && stroke.falloff(8) < 1);
        assertEquals(0f, stroke.falloff(11));
        assertEquals(1f, new Stroke(settings(BrushTool.FLATTEN, 10, 100, 0, 0, 50), STEP).falloff(10.4));
    }

    @Test
    void smoothingTakesTheSharpnessOutOfAStep() {
        Stroke stroke = dabbed(new Stroke(settings(BrushTool.SMOOTH, 6, 0, 0, 0, 100), STEP), 1);
        int low = stroke.target(-1, 0), high = stroke.target(0, 0);
        assertTrue(low > 60 && high < 70 && low <= high, low + " then " + high);
        assertEquals(60, stroke.target(-6, 0), "level ground stays");
    }

    @Test
    void columnsWithoutGroundAreLeftOut() {
        Stroke stroke = dabbed(new Stroke(settings(BrushTool.FLATTEN, 4, 100, 100, 0, 50),
                (x, z) -> x == 1 ? Stroke.NONE : 60), 1);
        assertEquals(Stroke.NONE, stroke.target(1, 0));
        assertEquals(64, stroke.target(-1, 0), "the gap does not drag its neighbours down");
    }

    @Test
    void columnsSurviveThePacking() {
        long column = Stroke.column(-30_000_000, 12_345);
        assertEquals(-30_000_000, Stroke.x(column));
        assertEquals(12_345, Stroke.z(column));
    }
}
