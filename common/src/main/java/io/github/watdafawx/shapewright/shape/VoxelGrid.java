package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Dense voxel grid over a bounding box, one byte per voxel, indexed x fastest, then z, then y. A port of the web
 * editor's {@code Grid} (web/src/gen/grid.ts): the modifier stack ({@link ShapeMods}) works on these so its results
 * and its size checks match the web editor. Value 0 is empty; anything else is filled.
 */
final class VoxelGrid {

    /** Largest bounding box (in voxels) a grid may cover. */
    static final long MAX_VOXELS = 1_500_000_000L;

    int x0, y0, z0;
    final int sx, sy, sz;
    final byte[] d;

    VoxelGrid(int x0, int y0, int z0, int sx, int sy, int sz) {
        this(x0, y0, z0, sx, sy, sz, null);
    }

    VoxelGrid(int x0, int y0, int z0, int sx, int sy, int sz, byte[] data) {
        double n = (double) sx * sy * sz;
        if (n > MAX_VOXELS || sx < 0 || sy < 0 || sz < 0) {
            throw new ShapeMods.Limit("shape too large: bounding box " + sx + " x " + sy + " x " + sz);
        }
        this.x0 = x0;
        this.y0 = y0;
        this.z0 = z0;
        this.sx = sx;
        this.sy = sy;
        this.sz = sz;
        this.d = data != null ? data : new byte[(int) n];
    }

    static VoxelGrid empty() {
        return new VoxelGrid(0, 0, 0, 0, 0, 0);
    }

    /** Grid covering the inclusive box lo..hi. */
    static VoxelGrid box(int[] lo, int[] hi) {
        return new VoxelGrid(lo[0], lo[1], lo[2], hi[0] - lo[0] + 1, hi[1] - lo[1] + 1, hi[2] - lo[2] + 1);
    }

    int length() {
        return d.length;
    }

    int index(int x, int y, int z) {
        return ((y - y0) * sz + (z - z0)) * sx + (x - x0);
    }

    int get(int x, int y, int z) {
        int i = x - x0, j = y - y0, k = z - z0;
        if (i < 0 || i >= sx || j < 0 || j >= sy || k < 0 || k >= sz) return 0;
        return d[(j * sz + k) * sx + i] & 0xff;
    }

    /** Sets a voxel; ignored outside the box. */
    void set(int x, int y, int z, int v) {
        int i = x - x0, j = y - y0, k = z - z0;
        if (i < 0 || i >= sx || j < 0 || j >= sy || k < 0 || k >= sz) return;
        d[(j * sz + k) * sx + i] = (byte) v;
    }

    int count() {
        int n = 0;
        for (byte b : d) if (b != 0) n++;
        return n;
    }

    /** Bounding box of the occupied voxels as {lo, hi}, or null when there are none. */
    int[][] tight() {
        int minI = sx, maxI = -1, minJ = sy, maxJ = -1, minK = sz, maxK = -1;
        for (int j = 0; j < sy; j++) {
            for (int k = 0; k < sz; k++) {
                int row = (j * sz + k) * sx;
                int first = -1;
                for (int i = 0; i < sx; i++) if (d[row + i] != 0) { first = i; break; }
                if (first < 0) continue;
                int last = first;
                for (int i = sx - 1; i > first; i--) if (d[row + i] != 0) { last = i; break; }
                if (first < minI) minI = first;
                if (last > maxI) maxI = last;
                if (j < minJ) minJ = j;
                if (j > maxJ) maxJ = j;
                if (k < minK) minK = k;
                if (k > maxK) maxK = k;
            }
        }
        if (maxI < 0) return null;
        return new int[][]{{x0 + minI, y0 + minJ, z0 + minK}, {x0 + maxI, y0 + maxJ, z0 + maxK}};
    }

    /** Moves every cell by (dx, dy, dz) without touching the data. */
    VoxelGrid translate(int dx, int dy, int dz) {
        x0 += dx;
        y0 += dy;
        z0 += dz;
        return this;
    }

    VoxelGrid copy() {
        return new VoxelGrid(x0, y0, z0, sx, sy, sz, d.clone());
    }

    /** The same cells in a grid that just fits them (this grid when it already does, or is not worth copying). */
    VoxelGrid cropped() {
        int[][] b = tight();
        if (b == null) return empty();
        int nx = b[1][0] - b[0][0] + 1, ny = b[1][1] - b[0][1] + 1, nz = b[1][2] - b[0][2] + 1;
        double vol = (double) nx * ny * nz;
        if (vol * 2 > d.length || d.length < (1 << 16)) return this;
        VoxelGrid out = new VoxelGrid(b[0][0], b[0][1], b[0][2], nx, ny, nz);
        int ox = b[0][0] - x0;
        for (int j = 0; j < ny; j++) {
            for (int k = 0; k < nz; k++) {
                int src = ((b[0][1] - y0 + j) * sz + (b[0][2] - z0 + k)) * sx + ox;
                System.arraycopy(d, src, out.d, (j * nz + k) * nx, nx);
            }
        }
        return out;
    }

    /** All occupied cells, bottom layer first. */
    List<Cell> toCells() {
        List<Cell> out = new ArrayList<>(count());
        for (int j = 0; j < sy; j++)
            for (int k = 0; k < sz; k++) {
                int row = (j * sz + k) * sx;
                for (int i = 0; i < sx; i++) if (d[row + i] != 0) out.add(new Cell(x0 + i, y0 + j, z0 + k));
            }
        return out;
    }

    /** A grid over the cells' bounding box with every cell set to 1. */
    static VoxelGrid fromCells(Collection<Cell> cells) {
        if (cells.isEmpty()) return empty();
        int[] lo = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] hi = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (Cell c : cells) {
            lo[0] = Math.min(lo[0], c.x()); hi[0] = Math.max(hi[0], c.x());
            lo[1] = Math.min(lo[1], c.y()); hi[1] = Math.max(hi[1], c.y());
            lo[2] = Math.min(lo[2], c.z()); hi[2] = Math.max(hi[2], c.z());
        }
        VoxelGrid g = box(lo, hi);
        for (Cell c : cells) g.d[g.index(c.x(), c.y(), c.z())] = 1;
        return g;
    }

    /** Middle of the occupied cells' bounding box (half-block values for even spans), 0,0,0 when empty. */
    double[] center() {
        int[][] b = tight();
        if (b == null) return new double[3];
        return new double[]{(b[0][0] + b[1][0]) / 2.0, (b[0][1] + b[1][1]) / 2.0, (b[0][2] + b[1][2]) / 2.0};
    }

    /** Grows the marks of one axis by {@code r} in both directions (a line dilation), in place. */
    void dilateAxis(int axis, int r) {
        if (r <= 0 || d.length == 0) return;
        byte[] src = d.clone();
        int stride = axis == 0 ? 1 : axis == 1 ? sx * sz : sx;
        int extent = axis == 0 ? sx : axis == 1 ? sy : sz;
        for (int j = 0; j < sy; j++)
            for (int k = 0; k < sz; k++) {
                int row = (j * sz + k) * sx;
                for (int i = 0; i < sx; i++) {
                    int idx = row + i;
                    if (src[idx] == 0) continue;
                    int c = axis == 0 ? i : axis == 1 ? j : k;
                    int lo = Math.max(-r, -c), hi = Math.min(r, extent - 1 - c);
                    for (int e = lo; e <= hi; e++) d[idx + e * stride] = 1;
                }
            }
    }
}
