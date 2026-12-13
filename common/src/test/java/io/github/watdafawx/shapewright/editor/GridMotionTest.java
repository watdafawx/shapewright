package io.github.watdafawx.shapewright.editor;

import io.github.watdafawx.shapewright.clipboard.Clip;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class GridMotionTest {

    private static final BlockBox BOX = new BlockBox(new BlockPos(10, 64, -3), new BlockPos(14, 66, -1));

    /** Every turn, with and without mirror and flip. */
    private static List<Clip.Transform> all() {
        List<Clip.Transform> out = new ArrayList<>();
        for (int turns = 0; turns < 4; turns++) {
            for (boolean mirrored : new boolean[]{false, true}) {
                for (boolean upsideDown : new boolean[]{false, true}) out.add(new Clip.Transform(turns, mirrored, upsideDown));
            }
        }
        return out;
    }

    private static MoveRequest move(Clip.Transform transform) {
        return new MoveRequest(BOX, 0, transform, new BlockPos(40, 70, 5), false, false);
    }

    @Test
    void takesBlocksWhereTheMoveDoes() {
        for (Clip.Transform transform : all()) {
            MoveRequest move = move(transform);
            GridMotion motion = move.motion();
            for (BlockPos pos : BlockPos.betweenClosed(BOX.min(), BOX.max())) {
                assertEquals(move.moved(pos.getX(), pos.getY(), pos.getZ()), motion.block(pos), transform + " at " + pos);
            }
        }
    }

    @Test
    void goesBackExactly() {
        for (Clip.Transform transform : all()) {
            GridMotion motion = move(transform).motion(), back = motion.inverse();
            BlockPos pos = new BlockPos(12, 65, -2);
            assertEquals(pos, back.block(motion.block(pos)), transform.toString());
            Vec3 point = new Vec3(12.3, 65.75, -2.125);
            assertTrue(point.distanceTo(back.point(motion.point(point))) < 1e-9, transform.toString());
        }
    }

    @Test
    void pointsStayInTheirBlock() {
        for (Clip.Transform transform : all()) {
            GridMotion motion = move(transform).motion();
            BlockPos pos = new BlockPos(11, 64, -3);
            Vec3 middle = motion.point(Vec3.atCenterOf(pos));
            assertEquals(Vec3.atCenterOf(motion.block(pos)), middle, transform.toString());
            // A frame in front of a face still is, the face turned
            for (Direction face : Direction.values()) {
                assertEquals(motion.block(pos.relative(face)), motion.block(pos).relative(motion.direction(face)),
                        transform + " " + face);
            }
        }
    }

    @Test
    void headingsTurnWithTheBuild() {
        for (Clip.Transform transform : all()) {
            GridMotion motion = move(transform).motion();
            for (float yaw : new float[]{0, 30, 90, 135, -100}) {
                Vec3 looks = Vec3.directionFromRotation(0, yaw);
                Vec3 turned = motion.vector(looks);
                Vec3 got = Vec3.directionFromRotation(0, motion.yaw(yaw));
                // The game works headings out from a sine table, good to about 1e-4
                assertTrue(turned.distanceTo(got) < 1e-3, transform + " yaw " + yaw + ": " + turned + " vs " + got);
            }
            assertEquals(transform.upsideDown(), motion.upsideDown());
        }
    }

    @Test
    void stacksStepOn() {
        MoveRequest move = new MoveRequest(BOX, 0, Clip.Transform.NONE, BOX.min().east(5), true, false, 3);
        GridMotion third = move.motion().then(move.further(BlockPos.ZERO, 2));
        assertEquals(BOX.min().east(15), third.block(BOX.min()));
    }

    /** The blocks a picture covers, worked out as the game does it from the block it hangs at. */
    private static Set<BlockPos> covered(BlockPos pos, Direction facing, int width, int height) {
        Vec3 middle = Vec3.atCenterOf(pos).relative(facing, -0.46875)
                .relative(facing.getCounterClockWise(), width % 2 == 0 ? 0.5 : 0)
                .relative(Direction.UP, height % 2 == 0 ? 0.5 : 0);
        Set<BlockPos> out = new HashSet<>();
        for (int i = 0; i < width; i++) {
            for (int j = 0; j < height; j++) {
                Vec3 at = middle.relative(facing.getCounterClockWise(), i - (width - 1) / 2.0)
                        .relative(Direction.UP, j - (height - 1) / 2.0);
                out.add(BlockPos.containing(at));
            }
        }
        return out;
    }

    @Test
    void picturesCoverTheSameBlocks() {
        int[][] sizes = {{1, 1}, {2, 1}, {1, 2}, {2, 2}, {3, 4}, {4, 3}};
        for (Clip.Transform transform : all()) {
            GridMotion motion = move(transform).motion();
            for (Direction facing : Direction.Plane.HORIZONTAL) {
                for (int[] size : sizes) {
                    BlockPos pos = new BlockPos(12, 65, -2);
                    Set<BlockPos> expected = new HashSet<>();
                    for (BlockPos p : covered(pos, facing, size[0], size[1])) expected.add(motion.block(p));
                    BlockPos lands = motion.hanging(pos, facing, size[0], size[1]);
                    assertEquals(expected, covered(lands, motion.direction(facing), size[0], size[1]),
                            transform + " " + facing + " " + size[0] + "x" + size[1]);
                }
            }
        }
    }
}
