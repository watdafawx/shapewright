package io.github.watdafawx.shapewright.editor;

import io.github.watdafawx.shapewright.palette.PalettePattern;

import java.util.Arrays;

/**
 * How a mix of blocks is spread over the world. Each kind gives every position a value from 0 to 1, evened
 * out so that all values are as common as each other: then a block given a quarter of the mix really gets a
 * quarter of the ground. Sent by ordinal: only append.
 */
public enum Noise {
    /** Every block on its own. */
    SPECKLE,
    /** Soft round patches. */
    PATCHES,
    /** Patches with ragged, detailed edges. */
    FRACTAL,
    /** Sharp-edged cells, like cracked ground. */
    CELLS,
    /** Flat layers that wander, like rock. */
    STRATA,
    /** The first block at the bottom through to the last at the top. */
    GRADIENT,
    /** Rings around where the stroke or edit starts. */
    RINGS,
    /** A checkerboard; takes no notice of the shares. */
    CHECKER;

    private static final int SAMPLES = 1 << 13;
    /** For the kinds whose raw values bunch up: what they are, sorted, to be ranked against. */
    private static final float[][] SPREAD = new float[values().length][];

    /**
     * Where this position falls, 0 to under 1.
     *
     * @param scale how big the patches are, in blocks
     * @param dx    from where the stroke or edit starts, for RINGS
     * @param up    height within what is being covered, 0 at the bottom to 1 at the top, for GRADIENT
     */
    public double value(int x, int y, int z, int scale, int dx, int dz, double up) {
        scale = Math.max(1, scale);
        return switch (this) {
            case SPECKLE -> hash(x, y, z);
            case PATCHES, FRACTAL, STRATA -> ranked(raw(x, y, z, scale));
            case CELLS -> cell(x, y, z, scale + 1);
            case GRADIENT -> {
                double wobble = (PalettePattern.valueNoise(x, y, z, scale * 2.0) - 0.5) * 0.3;
                yield Math.max(0, Math.min(0.999999, up + wobble));
            }
            case RINGS -> {
                double turns = Math.hypot(dx, dz) / (scale * 4.0);
                yield Math.min(0.999999, turns - Math.floor(turns));
            }
            case CHECKER -> 0;
        };
    }

    private double raw(int x, int y, int z, int scale) {
        return switch (this) {
            case PATCHES -> PalettePattern.valueNoise(x, y, z, scale * 2.0);
            case FRACTAL -> 0.57 * PalettePattern.valueNoise(x, y, z, scale * 3.0)
                    + 0.29 * PalettePattern.valueNoise(x + 311, y, z + 97, scale * 1.5)
                    + 0.14 * PalettePattern.valueNoise(x + 53, y + 11, z + 229, Math.max(1, scale * 0.75));
            // Squashed along y: wide, thin layers
            default -> PalettePattern.valueNoise(Math.floorDiv(x, 4), y * 2, Math.floorDiv(z, 4), scale * 2.0);
        };
    }

    private double ranked(double raw) {
        float[] sorted = SPREAD[ordinal()];
        if (sorted == null) {
            sorted = new float[SAMPLES];
            for (int i = 0; i < SAMPLES; i++) {
                sorted[i] = (float) raw((int) (hash(i, 1, 0) * 100_000), (int) (hash(i, 2, 0) * 100_000),
                        (int) (hash(i, 3, 0) * 100_000), 4);
            }
            Arrays.sort(sorted);
            SPREAD[ordinal()] = sorted;
        }
        int at = Arrays.binarySearch(sorted, (float) raw);
        if (at < 0) at = -at - 1;
        return Math.min(SAMPLES - 1, at) / (double) SAMPLES;
    }

    /** The value of the nearest of the points scattered one to a cell. */
    private static double cell(int x, int y, int z, int scale) {
        int cx = Math.floorDiv(x, scale), cy = Math.floorDiv(y, scale), cz = Math.floorDiv(z, scale);
        double best = Double.MAX_VALUE, value = 0;
        for (int i = cx - 1; i <= cx + 1; i++) {
            for (int j = cy - 1; j <= cy + 1; j++) {
                for (int k = cz - 1; k <= cz + 1; k++) {
                    double px = (i + hash(i, j, k)) * scale - x, py = (j + hash(k, i, j)) * scale - y,
                            pz = (k + hash(j, k, i)) * scale - z;
                    double far = px * px + py * py + pz * pz;
                    if (far < best) {
                        best = far;
                        value = hash(i + 7919, j + 104729, k + 1299709);
                    }
                }
            }
        }
        return value;
    }

    /** A well spread number from 0 to under 1 for a position. */
    static double hash(int x, int y, int z) {
        long value = x * 0x9E3779B97F4A7C15L ^ y * 0xC2B2AE3D27D4EB4FL ^ z * 0x165667B19E3779F9L;
        value = (value ^ (value >>> 30)) * 0xBF58476D1CE4E5B9L;
        value = (value ^ (value >>> 27)) * 0x94D049BB133111EBL;
        return ((value ^ (value >>> 31)) >>> 11) * 0x1.0p-53;
    }
}
