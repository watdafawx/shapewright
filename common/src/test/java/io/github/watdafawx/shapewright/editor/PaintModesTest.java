package io.github.watdafawx.shapewright.editor;

import io.github.watdafawx.shapewright.clipboard.Clip;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The layout math of the biome and scatter brushes. */
class PaintModesTest {

    private static List<BlockPos> cubes(int x, int y, int z, int radius, int height) {
        List<BlockPos> out = new ArrayList<>();
        BiomeBrush.cubes(x, y, z, radius, height, -64, 319, (cx, cy, cz) -> out.add(new BlockPos(cx, cy, cz)));
        return out;
    }

    @Test
    void aSmallDabStillTakesTheCubeItIsOn() {
        // A corner of its cube, further than the radius from the middle of it
        assertEquals(List.of(new BlockPos(-1, 0, -1), new BlockPos(-1, 1, -1), new BlockPos(-1, 2, -1)),
                cubes(-4, 4, -4, 1, 4));
    }

    @Test
    void theDabReachesWhatIsWithinItsRadiusAndHeight() {
        List<BlockPos> out = cubes(1, 65, 1, 6, 8);
        assertTrue(out.contains(new BlockPos(1, 16, 0)), "the cube next door");
        assertFalse(out.contains(new BlockPos(2, 16, 0)), "one too far");
        assertEquals(14, out.stream().mapToInt(Vec3i::getY).min().orElseThrow());
        assertEquals(18, out.stream().mapToInt(Vec3i::getY).max().orElseThrow());
    }

    @Test
    void theWholeHeightIsTheWorlds() {
        List<BlockPos> out = cubes(2, 70, 2, 1, 0);
        assertEquals(96, out.size());
        assertEquals(-16, out.getFirst().getY());
        assertEquals(79, out.getLast().getY());
    }

    @Test
    void aShapeDropsTheAirAroundTheCopy() {
        // 3 x 3 x 1 with blocks only at (1, 1) and (2, 1): state 1 is solid, 0 is air
        LongArrayList positions = new LongArrayList();
        IntArrayList states = new IntArrayList();
        for (int x = 0; x < 3; x++) {
            for (int y = 0; y < 3; y++) {
                positions.add(BlockPos.asLong(x, y, 0));
                states.add(y == 1 && x > 0 ? 1 : 0);
            }
        }
        EditorClip clip = new EditorClip(new Vec3i(3, 3, 1), positions, states);
        Scatter.Shape shape = Scatter.shape(clip, id -> id != 0, Clip.Transform.NONE);
        assertEquals(new Vec3i(2, 1, 1), shape.size());
        assertEquals(List.of(new BlockPos(0, 0, 0), new BlockPos(1, 0, 0)), shape.blocks());

        Scatter.Shape turned = Scatter.shape(clip, id -> id != 0, Clip.Transform.NONE.turn(1));
        assertEquals(new Vec3i(1, 1, 2), turned.size());
        assertTrue(turned.blocks().contains(new BlockPos(0, 0, 1)));
    }

    @Test
    void spacingIsTheEmptyBlocksBetween() {
        Scatter.Rect a = new Scatter.Rect(0, 0, 1, 1);
        assertTrue(a.tooClose(new Scatter.Rect(1, 1, 2, 2), 0), "overlapping");
        assertFalse(a.tooClose(new Scatter.Rect(2, 0, 3, 1), 0), "touching sides");
        assertTrue(a.tooClose(new Scatter.Rect(2, 0, 3, 1), 1));
        assertFalse(a.tooClose(new Scatter.Rect(3, 0, 4, 1), 1), "one block between");
        assertFalse(a.tooClose(new Scatter.Rect(0, -4, 1, -3), 2));
    }
}
