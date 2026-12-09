package io.github.watdafawx.shapewright.render;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BigGhostMeshTest {

    private static final double SLOW = 1e9 / 30, QUICK = 1e9 / 144;

    @Test
    void slowFramesShrinkTheBudgetDownToTheFloor() {
        double budget = 200_000;
        for (int i = 0; i < 400; i++) budget = BigGhostMesh.adjust(budget, SLOW, 200_000, 200_000, 30_000);
        assertEquals(30_000, budget, 1e-6);
    }

    @Test
    void shrinksFromWhatIsInViewNotFromWhatIsNotDrawn() {
        // 200k blocks exist but only 20k are in view: a slow frame must cut into those 20k at once
        double budget = BigGhostMesh.adjust(200_000, SLOW, 20_000, 200_000, 1_000);
        assertTrue(budget <= 20_000 * 0.94 + 1e-6, "budget " + budget);
    }

    @Test
    void quickFramesGrowItBackUpToEverything() {
        double budget = 30_000;
        for (int i = 0; i < 400; i++) budget = BigGhostMesh.adjust(budget, QUICK, 100_000, 100_000, 30_000);
        assertEquals(100_000, budget, 1e-6);
    }

    @Test
    void frameTimesBetweenTheLimitsLeaveItAlone() {
        double between = 1e9 / 50;
        assertEquals(60_000, BigGhostMesh.adjust(60_000, between, 100_000, 100_000, 30_000), 1e-6);
    }

    @Test
    void theFloorNeverExceedsWhatExists() {
        assertEquals(5_000, BigGhostMesh.adjust(5_000, SLOW, 5_000, 5_000, 30_000), 1e-6);
    }
}
