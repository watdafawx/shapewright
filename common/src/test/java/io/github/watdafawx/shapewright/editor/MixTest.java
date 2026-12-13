package io.github.watdafawx.shapewright.editor;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MixTest {

    /** How much of a wide patch of ground each block of the mix gets. */
    private static double[] shares(Mix mix) {
        int[] counts = new int[mix.states().size()];
        int side = 400;
        for (int x = 0; x < side; x++) {
            for (int z = 0; z < side; z++) counts[mix.states().indexOf(mix.pick(x, 64, z, x, z, 0.5))]++;
        }
        double[] out = new double[counts.length];
        for (int i = 0; i < counts.length; i++) out[i] = counts[i] / (double) (side * side);
        return out;
    }

    @Test
    void eachBlockGetsItsShareWhateverTheNoise() {
        // Smooth noise bunches around the middle; uncorrected, the middle block would take most of the ground
        for (Noise noise : new Noise[]{Noise.SPECKLE, Noise.PATCHES, Noise.FRACTAL, Noise.CELLS}) {
            double[] got = shares(new Mix(List.of(1, 2, 3), List.of(20, 60, 20), noise, 3));
            assertEquals(0.2, got[0], 0.08, noise + " first");
            assertEquals(0.6, got[1], 0.08, noise + " second");
            assertEquals(0.2, got[2], 0.08, noise + " third");
        }
    }

    @Test
    void patchesHoldTogetherAndSpeckleDoesNot() {
        assertTrue(changes(Noise.PATCHES) < changes(Noise.SPECKLE) / 3);
    }

    private static int changes(Noise noise) {
        Mix mix = new Mix(List.of(1, 2), List.of(50, 50), noise, 4);
        int changes = 0, last = mix.pick(0, 64, 0, 0, 0, 0.5);
        for (int x = 1; x < 2000; x++) {
            int next = mix.pick(x, 64, 0, x, 0, 0.5);
            if (next != last) changes++;
            last = next;
        }
        return changes;
    }

    @Test
    void gradientRunsFromTheFirstBlockToTheLast() {
        Mix mix = new Mix(List.of(1, 2), List.of(50, 50), Noise.GRADIENT, 2);
        assertEquals(1, mix.pick(0, 0, 0, 0, 0, 0));
        assertEquals(2, mix.pick(0, 9, 0, 0, 0, 0.99));
    }

    @Test
    void sharesAndSizeAreKeptInBounds() {
        Mix mix = new Mix(List.of(1, 2), List.of(0, 5000), Noise.CHECKER, 500);
        assertEquals(List.of(1, Mix.MAX_SHARE), mix.shares());
        assertEquals(Mix.MAX_SCALE, mix.scale());
        assertTrue(Mix.NONE.isEmpty());
    }
}
