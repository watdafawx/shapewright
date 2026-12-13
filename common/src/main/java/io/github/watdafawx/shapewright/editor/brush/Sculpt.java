package io.github.watdafawx.shapewright.editor.brush;

import io.github.watdafawx.shapewright.palette.PalettePattern;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;

/**
 * Pure 3D brush math: falloff curves, exact 3D Euclidean distance transform with nearest-seed tracking,
 * seeded surface roughening noise, floating-block cleanup, and protrusion scoring for Melt.
 */
public final class Sculpt {

    /** Squared distance representing "no seed reached". */
    public static final int INF = 1_000_000_000;

    private Sculpt() {}

    /**
     * Falloff for 3D Raise: 1 at the surface adjacent to the clicked block (distance {@code <= 1}), smoothly
     * reaching 0 at {@code radius + 0.5} so holding cannot run out past the brush sphere.
     */
    public static float raiseFalloff(double distance, int radius) {
        double reach = radius + 0.5;
        if (distance > reach) return 0f;
        if (distance <= 1.0) return 1f;
        double t = (reach - distance) / Math.max(0.5, reach - 1.0);
        return (float) (t * t * (3 - 2 * t));
    }

    /** Falloff for 3D Lower: 1 at the center, smoothly reaching 0 at {@code radius + 0.5}. */
    public static float lowerFalloff(double distance, int radius) {
        double reach = radius + 0.5;
        if (distance > reach) return 0f;
        double t = 1.0 - distance / reach;
        return (float) (t * t * (3 - 2 * t));
    }

    /** Falloff for 3D Roughen and Melt: flat core when {@code natural} is low, softened rim when high. */
    public static float smoothFalloff(double distance, int radius, int natural) {
        double reach = radius + 0.5;
        if (distance > reach) return 0f;
        double full = reach * (1.0 - 0.75 * natural / 100.0);
        if (distance <= full) return 1f;
        double t = (reach - distance) / (reach - full);
        return (float) (t * t * (3 - 2 * t));
    }

    /** Packs local grid coordinates {@code (x, y, z)} (each 0..255) into one int. */
    public static int packLocal(int x, int y, int z) {
        return (x << 16) | (y << 8) | z;
    }

    public static int localX(int packed) {
        return (packed >>> 16) & 0xFF;
    }

    public static int localY(int packed) {
        return (packed >>> 8) & 0xFF;
    }

    public static int localZ(int packed) {
        return packed & 0xFF;
    }

    /** Flat array index for a {@code dim x dim x dim} local grid. */
    public static int index(int dim, int x, int y, int z) {
        return (y * dim + z) * dim + x;
    }

    /** Reusable scratch buffers for {@link #edt1d} and the 3D passes. */
    public static final class EdtScratch {
        final int[] f, src, v, outDist, outArg;
        final double[] z;

        public EdtScratch(int dim) {
            f = new int[dim];
            src = new int[dim];
            v = new int[dim];
            z = new double[dim + 1];
            outDist = new int[dim];
            outArg = new int[dim];
        }
    }

    /**
     * 1D squared Euclidean distance transform (lower envelope of parabolas): for each {@code q} in {@code [0, n)},
     * finds {@code p} minimizing {@code (q - p)^2 + f[p]} and stores the minimum in {@code outDist[q]} and the
     * winning {@code p} in {@code outArg[q]} (or {@code -1} when every input is {@link #INF}).
     */
    static void edt1d(int[] f, int n, int[] v, double[] z, int[] outDist, int[] outArg) {
        int k = -1;
        for (int q = 0; q < n; q++) {
            if (f[q] >= INF) continue;
            if (k < 0) {
                k = 0;
                v[0] = q;
                z[0] = Double.NEGATIVE_INFINITY;
                z[1] = Double.POSITIVE_INFINITY;
                continue;
            }
            double s;
            while (true) {
                int p = v[k];
                s = ((f[q] + (long) q * q) - (f[p] + (long) p * p)) / (2.0 * (q - p));
                if (s > z[k]) break;
                if (--k < 0) break;
            }
            k++;
            v[k] = q;
            z[k] = k == 0 ? Double.NEGATIVE_INFINITY : s;
            z[k + 1] = Double.POSITIVE_INFINITY;
        }
        if (k < 0) {
            for (int q = 0; q < n; q++) {
                outDist[q] = INF;
                outArg[q] = -1;
            }
            return;
        }
        int idx = 0;
        for (int q = 0; q < n; q++) {
            while (z[idx + 1] < q) idx++;
            int p = v[idx];
            int d = q - p;
            outDist[q] = d * d + f[p];
            outArg[q] = p;
        }
    }

    /** Pass 1 of 3D EDT: one X line at fixed {@code (y, z)}. {@code seedBit} selects seeds in {@code flags}. */
    public static void edtLineX(byte[] flags, int seedBit, int[] distSq, int[] nearest, int dim, int y, int z,
                                EdtScratch s) {
        int base = (y * dim + z) * dim;
        for (int x = 0; x < dim; x++) s.f[x] = (flags[base + x] & seedBit) != 0 ? 0 : INF;
        edt1d(s.f, dim, s.v, s.z, s.outDist, s.outArg);
        for (int x = 0; x < dim; x++) {
            distSq[base + x] = s.outDist[x];
            nearest[base + x] = s.outArg[x];
        }
    }

    /** Pass 2 of 3D EDT: one Y line at fixed {@code (x, z)}. Encodes {@code (sx << 8) | sy} into {@code nearest}. */
    public static void edtLineY(int[] distSq, int[] nearest, int dim, int x, int z, EdtScratch s) {
        int stride = dim * dim, base = z * dim + x;
        for (int y = 0; y < dim; y++) {
            int i = y * stride + base;
            s.f[y] = distSq[i];
            s.src[y] = nearest[i];
        }
        edt1d(s.f, dim, s.v, s.z, s.outDist, s.outArg);
        for (int y = 0; y < dim; y++) {
            int i = y * stride + base;
            distSq[i] = s.outDist[y];
            int arg = s.outArg[y];
            nearest[i] = arg < 0 ? -1 : (s.src[arg] << 8) | arg;
        }
    }

    /** Pass 3 of 3D EDT: one Z line at fixed {@code (x, y)}. Encodes {@link #packLocal} into {@code nearest}. */
    public static void edtLineZ(int[] distSq, int[] nearest, int dim, int x, int y, EdtScratch s) {
        int base = y * dim * dim + x;
        for (int z = 0; z < dim; z++) {
            int i = base + z * dim;
            s.f[z] = distSq[i];
            s.src[z] = nearest[i];
        }
        edt1d(s.f, dim, s.v, s.z, s.outDist, s.outArg);
        for (int z = 0; z < dim; z++) {
            int i = base + z * dim;
            distSq[i] = s.outDist[z];
            int arg = s.outArg[z];
            nearest[i] = arg < 0 ? -1 : (s.src[arg] << 8) | arg;
        }
    }

    /** Runs all three EDT passes on a {@code dim^3} grid (helper for tests and small grids). */
    public static void edt3d(byte[] flags, int seedBit, int[] distSq, int[] nearest, int dim) {
        EdtScratch s = new EdtScratch(dim);
        for (int y = 0; y < dim; y++) {
            for (int z = 0; z < dim; z++) edtLineX(flags, seedBit, distSq, nearest, dim, y, z, s);
        }
        for (int z = 0; z < dim; z++) {
            for (int x = 0; x < dim; x++) edtLineY(distSq, nearest, dim, x, z, s);
        }
        for (int y = 0; y < dim; y++) {
            for (int x = 0; x < dim; x++) edtLineZ(distSq, nearest, dim, x, y, s);
        }
    }

    /** Smooth seeded 3D noise in {@code [-1, 1]}, scaled so bumps and crevices cover the full range. */
    public static double roughenNoise(int x, int y, int z, long seed) {
        int ox = (int) (mix(seed ^ 0x9E3779B97F4A7C15L) & 0xFFFF) - 32768;
        int oy = (int) (mix(seed ^ 0xC2B2AE3D27D4EB4FL) & 0xFFFF) - 32768;
        int oz = (int) (mix(seed ^ 0x165667B19E3779F9L) & 0xFFFF) - 32768;
        double coarse = PalettePattern.valueNoise(x + ox, y + oy, z + oz, 3.5) - 0.5;
        double detail = PalettePattern.valueNoise(x + ox + 193, y + oy + 71, z + oz + 347, 1.75) - 0.5;
        return Math.clamp((coarse * 0.72 + detail * 0.28) * 4.0, -1.0, 1.0);
    }

    /** Maximum surface displacement in blocks for Roughen at {@code radius} and {@code strength} (1..100). */
    public static double roughenAmplitude(int radius, int strength) {
        return Math.min(4.0, Math.max(1.8, radius * 0.45)) * (strength / 100.0);
    }

    /**
     * Removes any disconnected newly-placed blocks and any isolated single solid blocks (0 face-connected
     * solid neighbours) inside the editable interior of {@code nextSolid}.
     */
    public static void removeFloating(byte[] origSolid, byte[] nextSolid, byte[] editable, int dim) {
        int total = dim * dim * dim;
        byte[] connected = new byte[total];
        IntArrayFIFOQueue queue = new IntArrayFIFOQueue();
        int strideY = dim * dim;

        // Seed BFS from every newly-placed block that touches a surviving original solid block by a face
        for (int y = 1; y < dim - 1; y++) {
            for (int z = 1; z < dim - 1; z++) {
                int base = (y * dim + z) * dim;
                for (int x = 1; x < dim - 1; x++) {
                    int i = base + x;
                    if (origSolid[i] != 0 || nextSolid[i] == 0) continue;
                    if (survives(origSolid, nextSolid, i - 1) || survives(origSolid, nextSolid, i + 1)
                            || survives(origSolid, nextSolid, i - dim) || survives(origSolid, nextSolid, i + dim)
                            || survives(origSolid, nextSolid, i - strideY) || survives(origSolid, nextSolid, i + strideY)) {
                        connected[i] = 1;
                        queue.enqueue(i);
                    }
                }
            }
        }
        // Flood through newly-placed solid blocks
        while (!queue.isEmpty()) {
            int i = queue.dequeueInt();
            int x = i % dim;
            int rem = i / dim;
            int z = rem % dim;
            int y = rem / dim;
            if (x > 1) visitAdded(origSolid, nextSolid, connected, queue, i - 1);
            if (x < dim - 2) visitAdded(origSolid, nextSolid, connected, queue, i + 1);
            if (z > 1) visitAdded(origSolid, nextSolid, connected, queue, i - dim);
            if (z < dim - 2) visitAdded(origSolid, nextSolid, connected, queue, i + dim);
            if (y > 1) visitAdded(origSolid, nextSolid, connected, queue, i - strideY);
            if (y < dim - 2) visitAdded(origSolid, nextSolid, connected, queue, i + strideY);
        }
        // Drop disconnected newly-placed blocks
        for (int i = 0; i < total; i++) {
            if (origSolid[i] == 0 && nextSolid[i] != 0 && connected[i] == 0) nextSolid[i] = 0;
        }
        // Drop any editable single block left with no face-connected solid neighbour
        for (int y = 1; y < dim - 1; y++) {
            for (int z = 1; z < dim - 1; z++) {
                int base = (y * dim + z) * dim;
                for (int x = 1; x < dim - 1; x++) {
                    int i = base + x;
                    if (nextSolid[i] == 0 || editable[i] == 0) continue;
                    if (nextSolid[i - 1] == 0 && nextSolid[i + 1] == 0
                            && nextSolid[i - dim] == 0 && nextSolid[i + dim] == 0
                            && nextSolid[i - strideY] == 0 && nextSolid[i + strideY] == 0) {
                        nextSolid[i] = 0;
                    }
                }
            }
        }
    }

    private static boolean survives(byte[] origSolid, byte[] nextSolid, int i) {
        return origSolid[i] != 0 && nextSolid[i] != 0;
    }

    private static void visitAdded(byte[] origSolid, byte[] nextSolid, byte[] connected, IntArrayFIFOQueue queue, int i) {
        if (origSolid[i] == 0 && nextSolid[i] != 0 && connected[i] == 0) {
            connected[i] = 1;
            queue.enqueue(i);
        }
    }

    /**
     * How sharply a solid block sticks out of the surface: 0 on flat planes, 45-degree slopes and concavities,
     * rising toward 1 on corners, bumps, spikes and isolated blocks. Reads the 26 neighbours around
     * {@code (x, y, z)} in a {@code dim^3} grid where {@code (flags[i] & solidBit) != 0} means solid
     * (requires {@code 1 <= x, y, z <= dim - 2}).
     */
    public static double meltProtrusion(byte[] flags, int solidBit, int dim, int x, int y, int z) {
        int sum = 0;
        for (int dy = -1; dy <= 1; dy++) {
            int yOff = (y + dy) * dim;
            for (int dz = -1; dz <= 1; dz++) {
                int yzOff = (yOff + z + dz) * dim;
                for (int dx = -1; dx <= 1; dx++) {
                    int manhattan = Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
                    if (manhattan == 0) continue;
                    if ((flags[yzOff + x + dx] & solidBit) != 0) {
                        sum += manhattan == 1 ? 4 : manhattan == 2 ? 2 : 1;
                    }
                }
            }
        }
        // Flat plane = 40, 45-degree slope = 36, 90-degree edge = 28, corner = 19, 1-block bump = 16, spire = 4
        return sum >= 36 ? 0.0 : (36 - sum) / 36.0;
    }

    public static double meltProtrusion(byte[] solid, int dim, int x, int y, int z) {
        return meltProtrusion(solid, 0xFF, dim, x, y, z);
    }

    private static long mix(long value) {
        value += 0x9E3779B97F4A7C15L;
        value = (value ^ (value >>> 30)) * 0xBF58476D1CE4E5B9L;
        value = (value ^ (value >>> 27)) * 0x94D049BB133111EBL;
        return value ^ (value >>> 31);
    }
}
