package io.github.watdafawx.shapewright.editor;

import io.github.watdafawx.shapewright.clipboard.Clip;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RegionTest {

    private static BlockBox box(int x0, int y0, int z0, int x1, int y1, int z1) {
        return new BlockBox(new BlockPos(x0, y0, z0), new BlockPos(x1, y1, z1));
    }

    private static Set<BlockPos> blocks(Region region) {
        Set<BlockPos> out = new HashSet<>();
        region.forEach((x, y, z) -> assertTrue(out.add(new BlockPos(x, y, z)), "visited twice"));
        assertEquals(region.size(), out.size());
        return out;
    }

    @Test
    void voxelsKeepWhatWasPutInAcrossCubesAndBelowZero() {
        Voxels voxels = new Voxels();
        for (int[] at : new int[][]{{-1, -64, 15}, {16, 319, -17}, {0, 0, 0}, {0, 0, 0}}) voxels.add(at[0], at[1], at[2]);
        assertEquals(3, voxels.size());
        assertTrue(voxels.contains(-1, -64, 15));
        assertFalse(voxels.contains(1, -64, 15));
        assertEquals(box(-1, -64, -17, 16, 319, 15), voxels.bounds());
        voxels.remove(16, 319, -17);
        voxels.remove(16, 319, -17);
        assertEquals(2, voxels.size());
        assertEquals(box(-1, -64, 0, 0, 0, 15), voxels.bounds());
        voxels.remove(0, 0, 0);
        voxels.remove(-1, -64, 15);
        assertNull(voxels.bounds());
        assertEquals(0, voxels.cubeKeys().length);
    }

    @Test
    void cubesCarryTheWholeSet() {
        Voxels voxels = Voxels.of(box(-3, 60, -3, 20, 62, 4));
        Voxels sent = new Voxels();
        for (long key : voxels.cubeKeys()) sent.addCube(key, voxels.cubeWords(key));
        assertEquals(voxels.size(), sent.size());
        assertEquals(blocks(Region.of(voxels)), blocks(Region.of(sent)));
    }

    @Test
    void boxesJoinAndComeApart() {
        Region first = Region.of(box(0, 0, 0, 3, 0, 0)), second = Region.of(box(2, 0, 0, 5, 0, 0));
        Region both = Region.combine(first, second, Region.Combine.ADD);
        assertTrue(both.isBox(), "two touching boxes make one");
        assertEquals(box(0, 0, 0, 5, 0, 0), both.box());

        Region left = Region.combine(both, Region.of(box(2, 0, 0, 3, 0, 0)), Region.Combine.SUBTRACT);
        assertFalse(left.isBox());
        assertEquals(4, left.size());
        assertFalse(left.contains(2, 0, 0));
        assertEquals(box(0, 0, 0, 5, 0, 0), left.box());

        assertEquals(box(2, 0, 0, 3, 0, 0), Region.combine(first, second, Region.Combine.INTERSECT).box());
        assertNull(Region.combine(first, first, Region.Combine.SUBTRACT));
        assertNull(Region.combine(null, first, Region.Combine.SUBTRACT));
        assertNull(Region.combine(null, first, Region.Combine.INTERSECT));
        assertSame(first, Region.combine(null, first, Region.Combine.ADD));
        assertSame(first, Region.combine(first, null, Region.Combine.ADD));
        assertNull(Region.combine(first, null, Region.Combine.REPLACE));
        // The pieces joined are not changed
        assertEquals(4, first.size());
    }

    @Test
    void wandFollowsWhatTouches() {
        // Two runs along x with a one block gap, and a block on a corner of the first
        Set<BlockPos> world = new HashSet<>();
        for (int x : new int[]{0, 1, 2, 4, 5}) world.add(new BlockPos(x, 0, 0));
        world.add(new BlockPos(-1, 1, 1));
        Wand.Matcher there = (x, y, z) -> world.contains(new BlockPos(x, y, z));
        assertEquals(3, Wand.flood(0, 0, 0, Wand.Reach.FACES, there, 100).voxels().size());
        assertEquals(4, Wand.flood(0, 0, 0, Wand.Reach.CORNERS, there, 100).voxels().size());
        assertEquals(6, Wand.flood(0, 0, 0, Wand.Reach.GAP, there, 100).voxels().size());

        Wand.Result cut = Wand.flood(0, 0, 0, Wand.Reach.GAP, there, 4);
        assertTrue(cut.limited());
        assertEquals(4, cut.voxels().size());
        assertFalse(Wand.flood(0, 0, 0, Wand.Reach.FACES, there, 3).limited());
        assertEquals(0, Wand.flood(9, 9, 9, Wand.Reach.FACES, there, 100).voxels().size());
    }

    @Test
    void loopsAreEvenOdd() {
        double[] xs = {0, 10, 10, 0}, ys = {0, 0, 10, 10};
        assertTrue(EditorMath.inPolygon(5, 5, xs, ys, 4));
        assertFalse(EditorMath.inPolygon(15, 5, xs, ys, 4));
        // A bow tie: inside its wings, not beside its middle
        double[] bx = {0, 10, 10, 0}, by = {0, 10, 0, 10};
        assertTrue(EditorMath.inPolygon(2, 5, bx, by, 4));
        assertFalse(EditorMath.inPolygon(5, 2, bx, by, 4));
        assertEquals(3, EditorMath.toSegment(5, 3, 0, 0, 10, 0), 1e-9);
        assertEquals(5, EditorMath.toSegment(13, 4, 0, 0, 10, 0), 1e-9);
    }

    @Test
    void turningInPlaceComesBackExactly() {
        BlockBox box = box(10, 0, 20, 14, 2, 21); // 5 by 3 by 2: both ways odd against even
        Clip.Transform turned = Clip.Transform.NONE;
        for (int i = 1; i <= 4; i++) {
            turned = turned.turn(1);
            BlockPos corner = MoveRequest.corner(box, turned, 0, 0, 0);
            MoveRequest move = new MoveRequest(box, 0, turned, corner, false, false);
            assertEquals(turned.turns() % 2 == 0 ? 5 : 2, move.destination().sizeX());
            if (i == 4) assertEquals(box, move.destination());
        }
    }

    @Test
    void movedSelectionLandsInsideItsDestination() {
        BlockBox box = box(0, 0, 0, 2, 0, 1);
        Region shape = Region.combine(Region.of(box), Region.of(box(2, 0, 1, 2, 0, 1)), Region.Combine.SUBTRACT);
        Clip.Transform turned = Clip.Transform.NONE.turn(1).flip(Direction.Axis.X);
        MoveRequest move = new MoveRequest(box, 0, turned, new BlockPos(100, 5, -100), false, false);
        Region there = move.moved(shape);
        assertEquals(shape.size(), there.size());
        BlockBox lands = move.destination();
        blocks(there).forEach(pos -> assertTrue(lands.contains(pos), pos + " outside " + lands));
    }
}
