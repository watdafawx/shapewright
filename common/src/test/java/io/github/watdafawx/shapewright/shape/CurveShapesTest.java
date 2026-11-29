package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CurveShapesTest {

    private static double eval(String src, double x, double y) throws Exception {
        return Expr.parse(src, false).rhs().eval(x, y, 0);
    }

    private static List<Cell> cells(ShapeParams p) {
        return ShapeGenerator.generate(p, 256);
    }

    @Test
    void parserHandlesPrecedenceImplicitMultiplicationAndFunctions() throws Exception {
        assertEquals(7, eval("1+2*3", 0, 0), 1e-9);
        assertEquals(-9, eval("-3^2", 0, 0), 1e-9);
        assertEquals(512, eval("2^3^2", 0, 0), 1e-9);
        assertEquals(6, eval("2x", 3, 0), 1e-9);
        assertEquals(12, eval("xy", 3, 4), 1e-9);
        assertEquals(2 * Math.sin(1), eval("2sin(x)", 1, 0), 1e-9);
        assertEquals(Math.PI, eval("pi", 0, 0), 1e-9);
        assertEquals(5, eval("|x|", -5, 0), 1e-9);
        assertEquals(3, eval("sqrt 9", 0, 0), 1e-9);
        assertThrows(Expr.ParseException.class, () -> Expr.parse("2 +", false));
        assertThrows(Expr.ParseException.class, () -> Expr.parse("foo(x)", false));
    }

    @Test
    void relationsSplitIntoDifferenceAndRightSide() throws Exception {
        Expr.Parsed circle = Expr.parse("x^2 + y^2 = 16", false);
        assertEquals("=", circle.relation());
        assertEquals(0, circle.diff().eval(4, 0, 0), 1e-9);
        assertTrue(circle.diff().eval(5, 0, 0) > 0);
        Expr.Parsed bare = Expr.parse("x + 1", false);
        assertEquals("", bare.relation());
        assertEquals(0, bare.diff().eval(2, 3, 0), 1e-9); // y - (x + 1)
    }

    @Test
    void ellipseOutlineIsHollowAndFilledIsNot() {
        ShapeParams e = ShapeParams.defaults(ShapeType.ELLIPSE).withSize(8).with("radius_z", 4);
        List<Cell> filled = cells(e);
        List<Cell> outline = cells(e.with("ellipse_mode", 1));
        assertTrue(filled.contains(new Cell(0, 0, 0)));
        assertFalse(outline.contains(new Cell(0, 0, 0)));
        assertTrue(outline.size() < filled.size());
        assertTrue(outline.contains(new Cell(8, 0, 0)));
    }

    @Test
    void bezierTubeConnectsItsEndsAndHollowsOut() {
        ShapeParams t = ShapeParams.defaults(ShapeType.BEZIER_TUBE).withSize(2);
        List<Cell> solid = cells(t);
        Set<Cell> set = Set.copyOf(solid);
        assertFalse(solid.isEmpty());
        // Walk along y = 0 (the bottom) in x: the start and end of the default arch are both on the ground
        assertTrue(solid.stream().anyMatch(c -> c.y() == 0 && c.x() <= 0));
        assertTrue(solid.stream().anyMatch(c -> c.y() == 0 && c.x() >= 10));
        assertTrue(solid.stream().anyMatch(c -> c.y() >= 6));
        assertTrue(cells(t.withHollow(true)).size() < solid.size());
        assertTrue(set.size() == solid.size());
    }

    @Test
    void equationCurveFollowsTheFormula() {
        ShapeParams q = ShapeParams.defaults(ShapeType.EQUATION).withSchematic("y = x^2 / 4").withSize(8).with("length", 12);
        List<Cell> curve = cells(q);
        assertFalse(curve.isEmpty());
        // FLAT: world (x, y = height, z = v); the curve sits in x/z, v = x^2/4
        for (Cell c : curve) {
            // every block lies within a block of the parabola
            assertEquals(c.x() * c.x() / 4.0, c.z(), 1.6, "block " + c);
        }
        assertTrue(curve.stream().anyMatch(c -> c.x() == 0 && c.z() == 0));
        assertTrue(curve.stream().anyMatch(c -> c.x() == 6 && c.z() == 9));
    }

    @Test
    void equationBelowFillsAndBadTextBuildsNothing() {
        ShapeParams q = ShapeParams.defaults(ShapeType.EQUATION).withSchematic("y < 3").withSize(5).with("length", 5).with("eq_mode", 1);
        assertTrue(cells(q).size() > cells(q.withSchematic("y = 3").with("eq_mode", 0)).size());
        assertTrue(cells(q.withSchematic("sin((")).isEmpty());
    }

    @Test
    void equationSurfaceBuildsAHeightMap() {
        ShapeParams q = ShapeParams.defaults(ShapeType.EQUATION).withSchematic("z = x / 2").withSize(6).with("length", 3).with("eq_mode", 3);
        List<Cell> sheet = cells(q);
        int top = sheet.stream().mapToInt(Cell::y).max().orElse(0);
        assertTrue(top >= 5);
        assertTrue(cells(q.with("eq_mode", 4)).size() > sheet.size());
    }

    @Test
    void equationPresetsAllParseAndGenerateBlocks() throws Exception {
        ShapeParams base = ShapeParams.defaults(ShapeType.EQUATION);
        assertTrue(EquationPresets.ALL.size() >= 10);
        for (EquationPresets.Preset preset : EquationPresets.ALL) {
            Expr.parse(preset.formula(), preset.isSurface());
            ShapeParams applied = preset.applyTo(base);
            assertEquals(preset, EquationPresets.match(applied).orElseThrow(), "match failed for " + preset.id());
            List<Cell> built = cells(applied);
            assertTrue(built.size() >= 20, "preset " + preset.id() + " built too few blocks: " + built.size());
            if (preset.paramA() != null) {
                Expr.parse(preset.formula(preset.paramA().min(), preset.defaultB()), preset.isSurface());
                Expr.parse(preset.formula(preset.paramA().max(), preset.defaultB()), preset.isSurface());
            }
            if (preset.paramB() != null) {
                Expr.parse(preset.formula(preset.defaultA(), preset.paramB().min()), preset.isSurface());
                Expr.parse(preset.formula(preset.defaultA(), preset.paramB().max()), preset.isSurface());
            }
        }
    }
}
