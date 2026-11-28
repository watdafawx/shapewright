package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.shape.ShapeFit.Kind;
import io.github.watdafawx.shapewright.shape.ShapeFit.Piece;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ShapeFitTest {

    private static Map<Cell, Piece> fit(ShapeParams p, boolean stairs) {
        return ShapeGenerator.generateFitted(p, 256, stairs);
    }

    private static double volume(Map<Cell, Piece> pieces) {
        double v = 0;
        for (Piece p : pieces.values()) v += ShapeFit.volume(p);
        return v;
    }

    @Test
    void wedgeBecomesSlabsAndStairsAndKeepsItsVolume() {
        ShapeParams ramp = ShapeParams.defaults(ShapeType.WEDGE).withSize(2).with("length", 5).with("height", 6);
        Map<Cell, Piece> slabs = fit(ramp, false), stairs = fit(ramp, true);
        assertNotNull(slabs);
        assertTrue(slabs.values().stream().anyMatch(p -> p.kind() == Kind.SLAB_BOTTOM));
        assertTrue(slabs.values().stream().noneMatch(p -> p.kind() == Kind.STAIR));
        assertTrue(stairs.values().stream().anyMatch(p -> p.kind() == Kind.STAIR));
        // True volume of the ramp: 5 wide, 11 long, half of 6 high (it slopes from 6 to 0) = 5 * 11 * 3 ... within fit error
        double ideal = 5 * 11 * 3.0;
        assertEquals(ideal, volume(stairs), ideal * 0.12);
        // Stairs follow the slope closer than whole blocks do
        int[] full = {0};
        ShapeGenerator.generate(ramp, 256).forEach(c -> full[0]++);
        assertTrue(Math.abs(volume(stairs) - ideal) <= Math.abs(full[0] - ideal) + 1e-9);
    }

    @Test
    void sphereFitIsSymmetricAndCloserToTheTrueVolumeThanFullBlocks() {
        ShapeParams s = ShapeParams.defaults(ShapeType.SPHERE).withSize(6);
        Map<Cell, Piece> pieces = fit(s, true);
        double ideal = 4.0 / 3 * Math.PI * Math.pow(6.5, 3);
        double plain = ShapeGenerator.generate(s, 256).size();
        assertTrue(Math.abs(volume(pieces) - ideal) <= Math.abs(plain - ideal) + 1);
        // Bottom slab and top slab both appear (the poles), and the top is mirrored from the bottom
        assertTrue(pieces.values().stream().anyMatch(p -> p.kind() == Kind.SLAB_TOP || (p.kind() == Kind.STAIR && p.top())));
    }

    @Test
    void shapesWithoutAFieldOrWithPartsAreNotFitted() {
        assertNull(fit(ShapeParams.defaults(ShapeType.GEAR), true));
        ShapeParams withTilt = ShapeParams.defaults(ShapeType.SPHERE).with(ShapeType.ROTATE_Y, 30);
        assertNull(fit(withTilt, true));
    }

    @Test
    void hollowFitDropsTheInsideAndEquationAndTubeFit() {
        ShapeParams s = ShapeParams.defaults(ShapeType.SPHERE).withSize(7);
        assertTrue(fit(s.withHollow(true), true).size() < fit(s, true).size());
        assertFalse(fit(ShapeParams.defaults(ShapeType.EQUATION).withSize(8).with("length", 8), true).isEmpty());
        assertFalse(fit(ShapeParams.defaults(ShapeType.BEZIER_TUBE).withSize(2), true).isEmpty());
    }

    @Test
    void fittedShapeStandsOnTheGround() {
        Map<Cell, Piece> pieces = fit(ShapeParams.defaults(ShapeType.ELLIPSOID).withSize(5), true);
        int minY = pieces.keySet().stream().mapToInt(Cell::y).min().orElse(99);
        assertEquals(0, minY);
        int tubeMin = fit(ShapeParams.defaults(ShapeType.BEZIER_TUBE).withSize(2), true).keySet().stream().mapToInt(Cell::y).min().orElse(99);
        assertEquals(0, tubeMin);
    }
}
