package io.github.watdafawx.shapewright.editor;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SelectionShapesTest {

    private static Region box(int size) {
        return Region.of(new BlockBox(BlockPos.ZERO, new BlockPos(size - 1, size - 1, size - 1)));
    }

    @Test
    void partsOfABox() {
        Region cube = box(5);
        assertEquals(125 - 27, SelectionShapes.part(cube, SelectionShapes.Part.SHELL).size());
        assertEquals(16 * 5, SelectionShapes.part(cube, SelectionShapes.Part.WALLS).size());
        Region floor = SelectionShapes.part(cube, SelectionShapes.Part.FLOOR);
        assertTrue(floor.isBox(), "a box's floor is a box");
        assertEquals(25, floor.size());
        assertEquals(4, SelectionShapes.part(cube, SelectionShapes.Part.TOP).box().min().getY());
        // Twelve edges of three blocks between the eight corners
        assertEquals(8 + 12 * 3, SelectionShapes.part(cube, SelectionShapes.Part.EDGES).size());
    }

    @Test
    void growsAndShrinksABox() {
        Region grown = SelectionShapes.grow(box(3), -64, 319);
        assertTrue(grown.isBox());
        assertEquals(125, grown.size());
        assertEquals(27, SelectionShapes.shrink(grown).size());
        assertNull(SelectionShapes.shrink(box(2)));
        // Not past the world's floor
        assertEquals(0, SelectionShapes.grow(box(3), 0, 319).box().min().getY());
    }

    @Test
    void growsAndShrinksAShape() {
        Voxels one = new Voxels();
        one.add(0, 0, 0);
        one.add(4, 0, 0);
        Region grown = SelectionShapes.grow(Region.of(one), -64, 319);
        assertEquals(14, grown.size());
        Region back = SelectionShapes.shrink(grown);
        assertEquals(2, back.size());
        assertTrue(back.contains(4, 0, 0));
        assertEquals(2, one.size(), "the selection it came from is left alone");
    }
}
