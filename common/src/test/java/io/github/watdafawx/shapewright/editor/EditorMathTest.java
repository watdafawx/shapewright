package io.github.watdafawx.shapewright.editor;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class EditorMathTest {

    private static final BlockBox BOX = new BlockBox(new BlockPos(0, 0, 0), new BlockPos(3, 1, 3));

    @Test
    void cornersAreSortedAndCounted() {
        BlockBox box = new BlockBox(new BlockPos(5, -2, 9), new BlockPos(1, 4, 7));
        assertEquals(new BlockPos(1, -2, 7), box.min());
        assertEquals(new BlockPos(5, 4, 9), box.max());
        assertEquals(5 * 7 * 3, box.volume());
    }

    @Test
    void facesMoveAndNeverCross() {
        assertEquals(new BlockPos(3, 4, 3), BOX.withFace(Direction.UP, 3).max());
        assertEquals(new BlockPos(-2, 0, 0), BOX.withFace(Direction.WEST, 2).min());
        // Pushed far past the other side: one block thick, on the side that did not move
        BlockBox flat = BOX.withFace(Direction.UP, -20);
        assertEquals(new BlockPos(3, 0, 3), flat.max());
        assertEquals(1, flat.sizeY());
        BlockBox thin = BOX.withFace(Direction.WEST, -20);
        assertEquals(3, thin.min().getX());
        assertEquals(1, thin.sizeX());
    }

    @Test
    void projectUndoesRay() {
        Vec3 camera = new Vec3(10, 70, -4);
        float yaw = 37, pitch = 21;
        double tan = Math.tan(Math.toRadians(35)), aspect = 16 / 9.0;
        for (double[] ndc : new double[][]{{0, 0}, {0.8, -0.3}, {-1, 1}}) {
            Vec3 point = camera.add(EditorMath.ray(yaw, pitch, tan, aspect, ndc[0], ndc[1]).scale(25));
            double[] back = EditorMath.project(camera, yaw, pitch, tan, aspect, point);
            assertNotNull(back);
            assertArrayEquals(ndc, back, 1e-9);
        }
        assertNull(EditorMath.project(camera, yaw, pitch, tan, aspect, camera.subtract(EditorMath.forward(yaw, pitch))));
    }

    @Test
    void screenAxesPointTheWayTheyLook() {
        // Facing south (+Z), the screen's right is west and its up is up
        assertEquals(-1, EditorMath.right(0).x, 1e-9);
        assertEquals(1, EditorMath.up(0, 0).y, 1e-9);
        assertEquals(1, EditorMath.forward(0, 0).z, 1e-9);
        assertEquals(-1, EditorMath.forward(0, 90).y, 1e-9);
    }

    @Test
    void rayFindsTheNearFaceOutsideAndTheFarFaceInside() {
        EditorMath.Hit top = EditorMath.hitBox(new Vec3(2, 10, 2), new Vec3(0, -1, 0), BOX);
        assertEquals(Direction.UP, top.face());
        assertEquals(8, top.distance(), 1e-9);
        EditorMath.Hit west = EditorMath.hitBox(new Vec3(-5, 1, 2), new Vec3(1, 0, 0), BOX);
        assertEquals(Direction.WEST, west.face());
        EditorMath.Hit inside = EditorMath.hitBox(new Vec3(2, 1, 2), new Vec3(1, 0, 0), BOX);
        assertEquals(Direction.EAST, inside.face());
        assertEquals(2, inside.distance(), 1e-9);
        assertNull(EditorMath.hitBox(new Vec3(2, 10, 2), new Vec3(0, 1, 0), BOX));
        assertNull(EditorMath.hitBox(new Vec3(20, 10, 2), new Vec3(0, -1, 0), BOX));
    }

    @Test
    void draggingAFaceFollowsTheMouseRay() {
        Vec3 camera = new Vec3(2, 2, -10);
        Vec3 anchor = new Vec3(2, 2, 2); // on the top face
        var drag = new EditorMath.FaceDrag(BOX, Direction.UP, anchor, false);
        // Looking three blocks above the anchor pulls the top three blocks up
        BlockBox pulled = drag.drag(camera, anchor.add(0, 3, 0).subtract(camera).normalize());
        assertEquals(4, pulled.max().getY());
        assertEquals(0, pulled.min().getY());
        BlockBox moved = new EditorMath.FaceDrag(BOX, Direction.UP, anchor, true)
                .drag(camera, anchor.add(0, -2, 0).subtract(camera).normalize());
        assertEquals(-2, moved.min().getY());
        assertEquals(-1, moved.max().getY());
        // Looking straight down the axis says nothing
        assertNull(drag.drag(new Vec3(2, 20, 2), new Vec3(0, -1, 0)));
    }

    @Test
    void slicesCoverEveryBlockOnceWithinOneChunk() {
        BlockBox box = new BlockBox(new BlockPos(-20, -3, 14), new BlockPos(19, 1, 33));
        for (boolean topDown : new boolean[]{false, true}) {
            Slices slices = new Slices(box, topDown);
            Set<BlockPos> seen = new HashSet<>();
            int lastY = topDown ? box.max().getY() : box.min().getY();
            for (long i = 0; i < slices.count(); i++) {
                Slices.Slice s = slices.get(i);
                assertEquals(s.x0() >> 4, s.x1() >> 4);
                assertEquals(s.z0() >> 4, s.z1() >> 4);
                assertTrue(topDown ? s.y() <= lastY : s.y() >= lastY, "layers in order");
                lastY = s.y();
                for (int x = s.x0(); x <= s.x1(); x++) {
                    for (int z = s.z0(); z <= s.z1(); z++) {
                        BlockPos pos = new BlockPos(x, s.y(), z);
                        assertTrue(box.contains(pos));
                        assertTrue(seen.add(pos), "twice: " + pos);
                    }
                }
            }
            assertEquals(box.volume(), seen.size());
        }
    }
}
