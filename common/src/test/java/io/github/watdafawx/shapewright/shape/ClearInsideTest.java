package io.github.watdafawx.shapewright.shape;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClearInsideTest {

    private static Set<BlockPos> hollowOf(List<BlockPos> build) {
        Set<BlockPos> out = new HashSet<>();
        TerrainBlender.forEachHollow(build, p -> out.add(p.immutable()));
        return out;
    }

    /** A 7 x 5 x 7 room: floor at y 0, roof at y 4, walls between. */
    private static List<BlockPos> room() {
        List<BlockPos> build = new ArrayList<>();
        for (int x = 0; x < 7; x++) for (int z = 0; z < 7; z++) for (int y = 0; y < 5; y++) {
            boolean wall = x == 0 || x == 6 || z == 0 || z == 6;
            if (wall || y == 0 || y == 4) build.add(new BlockPos(x, y, z));
        }
        return build;
    }

    @Test
    void theInsideOfARoomIsHollowAndNothingElse() {
        Set<BlockPos> hollow = hollowOf(room());
        assertEquals(5 * 3 * 5, hollow.size());
        assertTrue(hollow.contains(new BlockPos(3, 2, 3)));
        assertFalse(hollow.contains(new BlockPos(3, 5, 3)), "above the roof is not inside");
        assertFalse(hollow.contains(new BlockPos(8, 2, 3)), "outside the footprint is not inside");
        assertFalse(hollow.contains(new BlockPos(0, 2, 0)), "a block of the build is not hollow");
    }

    @Test
    void aPillarInTheRoomIsNotCleared() {
        List<BlockPos> build = room();
        for (int y = 1; y < 4; y++) build.add(new BlockPos(3, y, 3));
        Set<BlockPos> hollow = hollowOf(build);
        assertEquals(5 * 3 * 5 - 3, hollow.size());
        assertFalse(hollow.contains(new BlockPos(3, 2, 3)));
    }

    @Test
    void anOpenTopHasNothingAboveItsHighestBlock() {
        List<BlockPos> build = new ArrayList<>();
        for (int y = 0; y < 3; y++) build.add(new BlockPos(0, y, 0)); // a pillar
        build.add(new BlockPos(1, 0, 0)); // a lone floor block beside it
        assertTrue(hollowOf(build).isEmpty());
    }

    @Test
    void anOverhangHollowsOutTheSpaceUnderIt() {
        List<BlockPos> build = List.of(new BlockPos(0, 0, 0), new BlockPos(0, 4, 0));
        assertEquals(3, hollowOf(build).size());
    }
}
