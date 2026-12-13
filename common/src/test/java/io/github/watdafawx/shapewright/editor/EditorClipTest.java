package io.github.watdafawx.shapewright.editor;

import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class EditorClipTest {

    private static EditorClip of(Map<Cell, Integer> blocks) {
        return EditorClip.of(blocks, id -> id);
    }

    private static int at(EditorClip clip, int x, int y, int z) {
        int i = clip.positions().indexOf(BlockPos.asLong(x, y, z));
        return i < 0 ? -1 : clip.states().getInt(i);
    }

    @Test
    void aSchematicIsMeasuredFromItsLowestCornerBottomFirst() {
        // The library's offsets are centred on the box, so they go below zero
        EditorClip clip = of(Map.of(new Cell(-1, 3, 0), 7, new Cell(1, 2, 0), 8, new Cell(0, 2, -1), 9));
        assertEquals(new Vec3i(3, 2, 2), clip.size());
        assertEquals(7, at(clip, 0, 1, 1));
        assertEquals(8, at(clip, 2, 0, 1));
        assertEquals(9, at(clip, 1, 0, 0));
        assertEquals(1, BlockPos.getY(clip.positions().getLong(2)));
    }

    @Test
    void airFillsTheRestOfTheBox() {
        EditorClip clip = of(Map.of(new Cell(0, 0, 0), 5, new Cell(1, 1, 1), 6)).withAir();
        assertEquals(8, clip.volume());
        assertEquals(8, clip.positions().size());
        assertEquals(5, at(clip, 0, 0, 0));
        assertEquals(0, at(clip, 1, 0, 0));
        assertEquals(6, at(clip, 1, 1, 1));
    }

    @Test
    void nothingOrTooWideIsNoCopy() {
        assertNull(of(Map.of()));
        assertNull(of(Map.of(new Cell(0, 0, 0), 1, new Cell(0, EditorClip.MOST_SIDE, 0), 1)));
        assertNotNull(of(Map.of(new Cell(0, 0, 0), 1, new Cell(0, EditorClip.MOST_SIDE - 1, 0), 1)));
    }
}
