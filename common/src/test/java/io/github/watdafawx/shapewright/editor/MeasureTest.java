package io.github.watdafawx.shapewright.editor;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MeasureTest {

    @Test
    void aLegIsMeasuredMiddleToMiddle() {
        Measure.Leg leg = Measure.Leg.between(new BlockPos(1, 2, 3), new BlockPos(4, -2, 3));
        assertEquals(3, leg.dx());
        assertEquals(-4, leg.dy());
        assertEquals(0, leg.dz());
        assertEquals(5, leg.length(), 1e-9);
    }

    @Test
    void totalAddsTheLengthsButTakesTheOffsetsFromEndToEnd() {
        // There and back again: a long way walked, nowhere gone
        List<BlockPos> points = List.of(new BlockPos(0, 0, 0), new BlockPos(6, 0, 8), new BlockPos(0, 0, 0));
        assertEquals(2, Measure.legs(points).size());
        Measure.Leg total = Measure.total(points);
        assertEquals(20, total.length(), 1e-9);
        assertEquals(0, total.dx());
        assertEquals(0, total.dz());
    }

    @Test
    void onePointMeasuresNothing() {
        assertTrue(Measure.legs(List.of(BlockPos.ZERO)).isEmpty());
        assertEquals(0, Measure.total(List.of(BlockPos.ZERO)).length());
        assertEquals(0, Measure.total(List.of()).length());
    }

    @Test
    void farPointsDoNotOverflow() {
        double length = Measure.Leg.between(new BlockPos(-30_000_000, 0, 0), new BlockPos(30_000_000, 0, 0)).length();
        assertEquals(60_000_000, length, 1e-3);
    }
}
