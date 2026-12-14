package io.github.watdafawx.shapewright.editor;

import io.github.watdafawx.shapewright.palette.PalettePattern;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PaletteFillTest {

    private static final BlockBox BOX = new BlockBox(new BlockPos(-7, 60, 3), new BlockPos(3, 63, 13));

    private static int at(PalettePattern pattern, int count, int x, int y, int z) {
        return PaletteFill.index(pattern, count, 1, BOX, x, y, z);
    }

    @Test
    void layersAndGradientStartAtTheBottomOfTheBox() {
        assertEquals(0, at(PalettePattern.LAYERS, 3, 0, 60, 5));
        assertEquals(1, at(PalettePattern.LAYERS, 3, 0, 61, 5));
        assertEquals(0, at(PalettePattern.GRADIENT, 4, 0, 60, 5));
        assertEquals(3, at(PalettePattern.GRADIENT, 4, 0, 63, 5));
    }

    @Test
    void checkerStartsAtTheLowestCorner() {
        assertEquals(0, at(PalettePattern.CHECKER, 2, -7, 60, 3));
        assertEquals(1, at(PalettePattern.CHECKER, 2, -6, 60, 3));
    }

    @Test
    void ringsGoRoundTheMiddle() {
        // The middle is at -2, 8
        assertEquals(0, at(PalettePattern.RINGS, 8, -2, 60, 8));
        assertEquals(3, at(PalettePattern.RINGS, 8, 1, 60, 8));
        assertEquals(3, at(PalettePattern.RINGS, 8, -5, 60, 8));
    }
}
