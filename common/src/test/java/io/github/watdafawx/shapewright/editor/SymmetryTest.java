package io.github.watdafawx.shapewright.editor;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SymmetryTest {

    private static List<BlockPos> images(Symmetry symmetry, BlockPos pos) {
        return symmetry.images().stream().map(image -> image.at(pos)).toList();
    }

    @Test
    void mirrorsThroughABlockOrAlongItsEdge() {
        // Through the middle of x = 10
        Symmetry through = new Symmetry(Symmetry.Mode.EAST_WEST, 21, 0);
        assertEquals(List.of(new BlockPos(8, 5, 3)), images(through, new BlockPos(12, 5, 3)));
        assertEquals(List.of(new BlockPos(10, 5, 3)), images(through, new BlockPos(10, 5, 3)));
        // Along its west edge
        Symmetry edge = new Symmetry(Symmetry.Mode.EAST_WEST, 20, 0);
        assertEquals(List.of(new BlockPos(9, 5, 3)), images(edge, new BlockPos(10, 5, 3)));
        assertEquals(List.of(new BlockPos(3, 5, -4)), images(new Symmetry(Symmetry.Mode.NORTH_SOUTH, 0, 0),
                new BlockPos(3, 5, 3)));
    }

    @Test
    void turnsAboutTheLine() {
        Symmetry quarters = new Symmetry(Symmetry.Mode.QUARTER_TURNS, 1, 1);
        // East of the middle block goes south, west and north
        assertEquals(List.of(new BlockPos(0, 0, 2), new BlockPos(-2, 0, 0), new BlockPos(0, 0, -2)),
                images(quarters, new BlockPos(2, 0, 0)));
        assertEquals(List.of(new BlockPos(-3, 0, -4)), images(new Symmetry(Symmetry.Mode.HALF_TURN, 0, 0),
                new BlockPos(2, 0, 3)));
        assertEquals(3, images(new Symmetry(Symmetry.Mode.BOTH, 1, 1), new BlockPos(2, 0, 3)).size());
    }

    @Test
    void quarterTurnsAlwaysLandOnBlocks() {
        Symmetry odd = new Symmetry(Symmetry.Mode.QUARTER_TURNS, 7, 4);
        assertEquals(5, odd.z2());
        BlockPos start = new BlockPos(9, 0, -2);
        Set<BlockPos> all = new HashSet<>(images(odd, start));
        all.add(start);
        assertEquals(4, all.size());
        // Turning the turned positions gives the same four
        for (BlockPos pos : all) {
            for (BlockPos image : images(odd, pos)) assertTrue(all.contains(image), pos + " to " + image);
        }
    }
}
