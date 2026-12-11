package io.github.watdafawx.shapewright.living.gen;

import io.github.watdafawx.shapewright.living.LivingPath;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A build's path as flat arrays, plus a dense grid of the cells around it that knows which path sample each
 * cell is nearest to. Everything a generator needs about "where along the path" and "how far to the side"
 * comes from here.
 */
public final class Track {

    /** Samples of the path. */
    public final int n;
    final double[] x, y, z;
    /** Distance along {@link LivingPath} (3D, what openings use) and horizontal distance. */
    final double[] ps, hs;
    /** Horizontal unit tangent. The left normal is {@code (-tz, tx)}. */
    final double[] tx, tz;

    private final int minX, minZ, sizeX, sizeZ;
    private final float[] best;
    private final int[] nearest;

    /** @param radius how far to the side of the path cells are tracked */
    public Track(List<net.minecraft.core.BlockPos> points, double radius) {
        LivingPath path = LivingPath.of(points);
        List<Vec3> samples = path.samples();
        n = samples.size();
        x = new double[n];
        y = new double[n];
        z = new double[n];
        ps = new double[n];
        hs = new double[n];
        tx = new double[n];
        tz = new double[n];
        for (int i = 0; i < n; i++) {
            Vec3 v = samples.get(i);
            x[i] = v.x;
            y[i] = v.y;
            z[i] = v.z;
            ps[i] = path.distanceAt(i);
            hs[i] = i == 0 ? 0 : hs[i - 1] + Math.hypot(x[i] - x[i - 1], z[i] - z[i - 1]);
        }
        double fx = x[n - 1] - x[0], fz = z[n - 1] - z[0], fl = Math.hypot(fx, fz);
        if (fl < 1e-6) {
            fx = 1;
            fz = 0;
        } else {
            fx /= fl;
            fz /= fl;
        }
        for (int i = 0; i < n; i++) {
            int j0 = Math.max(0, i - 4), j1 = Math.min(n - 1, i + 4);
            double dx = x[j1] - x[j0], dz = z[j1] - z[j0], len = Math.hypot(dx, dz);
            if (len < 1e-6) {
                tx[i] = i > 0 ? tx[i - 1] : fx;
                tz[i] = i > 0 ? tz[i - 1] : fz;
            } else {
                tx[i] = dx / len;
                tz[i] = dz / len;
            }
        }

        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE, loZ = Double.MAX_VALUE, hiZ = -Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            lo = Math.min(lo, x[i]);
            hi = Math.max(hi, x[i]);
            loZ = Math.min(loZ, z[i]);
            hiZ = Math.max(hiZ, z[i]);
        }
        int r = (int) Math.ceil(radius) + 2;
        minX = (int) Math.floor(lo) - r;
        minZ = (int) Math.floor(loZ) - r;
        sizeX = (int) Math.floor(hi) + r - minX + 1;
        sizeZ = (int) Math.floor(hiZ) + r - minZ + 1;
        best = new float[sizeX * sizeZ];
        nearest = new int[sizeX * sizeZ];
        Arrays.fill(best, Float.MAX_VALUE);
        Arrays.fill(nearest, -1);
        double reach = radius + 1, reach2 = reach * reach;
        for (int i = 0; i < n; i++) {
            int x0 = (int) Math.floor(x[i] - reach), x1 = (int) Math.floor(x[i] + reach);
            int z0 = (int) Math.floor(z[i] - reach), z1 = (int) Math.floor(z[i] + reach);
            for (int cx = x0; cx <= x1; cx++) {
                for (int cz = z0; cz <= z1; cz++) {
                    double dx = cx + 0.5 - x[i], dz = cz + 0.5 - z[i], d2 = dx * dx + dz * dz;
                    if (d2 > reach2) continue;
                    int k = (cx - minX) * sizeZ + (cz - minZ);
                    if (d2 < best[k]) {
                        best[k] = (float) d2;
                        nearest[k] = i;
                    }
                }
            }
        }
    }

    public double length() {
        return ps[n - 1];
    }

    public double horizontalLength() {
        return hs[n - 1];
    }

    /** What is known about cell (cx, cz), or null when it is not near the path. */
    public Cell cell(int cx, int cz) {
        int gx = cx - minX, gz = cz - minZ;
        int i = gx < 0 || gz < 0 || gx >= sizeX || gz >= sizeZ ? -1 : nearest[gx * sizeZ + gz];
        if (i < 0) i = bruteNearest(cx, cz);
        double vx = cx + 0.5 - x[i], vz = cz + 0.5 - z[i];
        return new Cell(cx, cz, i, ps[i], hs[i], y[i], -tz[i] * vx + tx[i] * vz, tx[i] * vx + tz[i] * vz);
    }

    private int bruteNearest(int cx, int cz) {
        double bestD = Double.MAX_VALUE;
        int bestI = 0;
        for (int i = 0; i < n; i++) {
            double dx = cx + 0.5 - x[i], dz = cz + 0.5 - z[i], d = dx * dx + dz * dz;
            if (d < bestD) {
                bestD = d;
                bestI = i;
            }
        }
        return bestI;
    }

    /** Cells whose side offset lies in [lo, hi], with square ends at the path's ends. */
    public List<Cell> band(double lo, double hi) {
        List<Cell> out = new ArrayList<>();
        for (int gx = 0; gx < sizeX; gx++) {
            for (int gz = 0; gz < sizeZ; gz++) {
                if (nearest[gx * sizeZ + gz] < 0) continue;
                Cell c = cell(gx + minX, gz + minZ);
                if (c.d() < lo || c.d() > hi) continue;
                if (c.i() == 0 && c.a() < -0.5) continue;
                if (c.i() == n - 1 && c.a() > 0.5) continue;
                out.add(c);
            }
        }
        return out;
    }

    /**
     * The cells a line parallel to the path (at side {@code offset}) passes through, in order, every one
     * sharing a face with the one before: no diagonal pinholes.
     */
    public List<Cell> raster(double offset) {
        List<long[]> cells = new ArrayList<>();
        double px = x[0] - tz[0] * offset, pz = z[0] + tx[0] * offset;
        int cx = (int) Math.floor(px), cz = (int) Math.floor(pz);
        push(cells, cx, cz);
        for (int i = 1; i < n; i++) {
            double qx = x[i] - tz[i] * offset, qz = z[i] + tx[i] * offset;
            int ex = (int) Math.floor(qx), ez = (int) Math.floor(qz);
            int guard = 0;
            while ((cx != ex || cz != ez) && guard++ < 64) {
                int sx = Integer.signum(ex - cx), sz = Integer.signum(ez - cz);
                if (sx != 0 && sz != 0) {
                    double dX = segDist(cx + sx + 0.5, cz + 0.5, px, pz, qx, qz);
                    double dZ = segDist(cx + 0.5, cz + sz + 0.5, px, pz, qx, qz);
                    if (dX <= dZ) sz = 0;
                    else sx = 0;
                }
                cx += sx;
                cz += sz;
                push(cells, cx, cz);
            }
            px = qx;
            pz = qz;
        }
        List<Cell> out = new ArrayList<>(cells.size());
        for (long[] c : cells) out.add(cell((int) c[0], (int) c[1]));
        return out;
    }

    /**
     * A strip {@code omin..omax} offsets wide (whole blocks, 0 = the path): the parallel lines themselves,
     * each watertight, plus whatever lies between them.
     */
    public List<Cell> strip(int omin, int omax) {
        java.util.Map<Long, Cell> out = new java.util.LinkedHashMap<>();
        for (int o = omin; o <= omax; o++) for (Cell c : raster(o)) out.putIfAbsent(c.key(), c);
        if (omax > omin) for (Cell c : band(omin - 0.3, omax + 0.3)) out.putIfAbsent(c.key(), c);
        return new ArrayList<>(out.values());
    }

    private static void push(List<long[]> cells, int cx, int cz) {
        int size = cells.size();
        if (size > 0 && cells.get(size - 1)[0] == cx && cells.get(size - 1)[1] == cz) return;
        if (size > 1 && cells.get(size - 2)[0] == cx && cells.get(size - 2)[1] == cz) {
            cells.remove(size - 1); // a spike there and back
            return;
        }
        cells.add(new long[]{cx, cz});
    }

    private static double segDist(double x0, double z0, double ax, double az, double bx, double bz) {
        double dx = bx - ax, dz = bz - az, l2 = dx * dx + dz * dz;
        double u = l2 < 1e-12 ? 0 : Math.clamp(((x0 - ax) * dx + (z0 - az) * dz) / l2, 0, 1);
        double ex = ax + dx * u - x0, ez = az + dz * u - z0;
        return ex * ex + ez * ez;
    }

    /** The horizontal direction of travel at a cell. */
    public Direction along(Cell c) {
        return snap(tx[c.i()], tz[c.i()]);
    }

    /** {@code +1}: towards the left side (positive offsets); {@code -1}: the right side. */
    public Direction across(Cell c, int side) {
        return snap(-tz[c.i()] * side, tx[c.i()] * side);
    }

    /** Along the path, forwards ({@code sign > 0}) or backwards. */
    public Direction along(Cell c, double sign) {
        return sign >= 0 ? along(c) : along(c).getOpposite();
    }

    double tangentX(Cell c) {
        return tx[c.i()];
    }

    double tangentZ(Cell c) {
        return tz[c.i()];
    }

    public static Direction snap(double dx, double dz) {
        if (Math.abs(dx) >= Math.abs(dz)) return dx >= 0 ? Direction.EAST : Direction.WEST;
        return dz >= 0 ? Direction.SOUTH : Direction.NORTH;
    }

    /** A horizontal log lying along this direction's axis. */
    public static Direction axis(Direction d) {
        return d.getAxis() == Direction.Axis.X ? Direction.EAST : Direction.SOUTH;
    }
}
