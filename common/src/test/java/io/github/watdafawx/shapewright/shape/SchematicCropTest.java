package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SchematicCropTest {

    /** Two 4 x 3 x 4 buildings, 2 blocks apart along x, placed like a loaded schematic (x from -5, y from 0, z from -2). */
    private static List<Cell> twoBuildings() {
        List<Cell> cells = new ArrayList<>();
        for (int x = -5; x <= 4; x++) {
            if (x >= -1 && x <= 0) continue; // the gap between the buildings
            for (int y = 0; y < 3; y++) for (int z = -2; z <= 1; z++) cells.add(new Cell(x, y, z));
        }
        return cells;
    }

    private static List<Cell> build(ShapeParams p) {
        return ShapeGenerator.generate(p, 1000, name -> twoBuildings());
    }

    private static ShapeParams schematic() {
        return ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic("two");
    }

    private static int[] lo(List<Cell> cells) {
        int[] v = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        for (Cell c : cells) { v[0] = Math.min(v[0], c.x()); v[1] = Math.min(v[1], c.y()); v[2] = Math.min(v[2], c.z()); }
        return v;
    }

    private static int[] hi(List<Cell> cells) {
        int[] v = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (Cell c : cells) { v[0] = Math.max(v[0], c.x()); v[1] = Math.max(v[1], c.y()); v[2] = Math.max(v[2], c.z()); }
        return v;
    }

    @Test
    void noCropChangesNothing() {
        assertFalse(SchematicCrop.active(schematic()));
        assertEquals(twoBuildings().size(), build(schematic()).size());
    }

    @Test
    void cropKeepsOneBuildAndCentersIt() {
        // Cut the right-hand building: what is left runs x -5..-2 (4 wide), centered it sits at -2..1
        List<Cell> one = build(schematic().with("crop_x1", 5));
        assertEquals(4 * 3 * 4, one.size());
        assertArrayEquals(new int[]{-2, 0, -2}, lo(one));
        assertArrayEquals(new int[]{1, 2, 1}, hi(one));
    }

    @Test
    void cropFromTheLowSideKeepsTheOtherBuilding() {
        List<Cell> one = build(schematic().with("crop_x0", 6));
        assertEquals(4 * 3 * 4, one.size());
        assertArrayEquals(new int[]{-2, 0, -2}, lo(one));
    }

    @Test
    void cuttingTheBottomKeepsTheBase() {
        List<Cell> top = build(schematic().with("crop_y0", 2));
        assertEquals(8 * 4, top.size());
        assertEquals(0, lo(top)[1], "what is left stands on the old base");
        // x and z were not cut, so they keep their place
        assertEquals(-5, lo(top)[0]);
        assertEquals(-2, lo(top)[2]);
    }

    @Test
    void cuttingEverythingLeavesNothing() {
        assertTrue(build(schematic().with("crop_x0", 11)).isEmpty());
    }

    @Test
    void clearedHasNoCrop() {
        ShapeParams cut = schematic().with("crop_x0", 3).with("crop_z1", 1);
        assertTrue(SchematicCrop.active(cut));
        assertFalse(SchematicCrop.active(SchematicCrop.cleared(cut)));
        assertEquals(schematic(), SchematicCrop.cleared(cut));
    }

    @Test
    void otherShapesIgnoreCropValues() {
        ShapeParams box = ShapeParams.defaults(ShapeType.BOX);
        assertFalse(SchematicCrop.active(box));
        assertEquals(0, SchematicCrop.trim(box, 0, false));
    }
}
