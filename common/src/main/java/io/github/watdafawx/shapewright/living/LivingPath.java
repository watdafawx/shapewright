package io.github.watdafawx.shapewright.living;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * The smooth line through a build's control points: a straight segment for two points, a centripetal
 * Catmull-Rom curve for more. Positions are block-cell centres in x/z and the cell's floor in y
 * (point (3,64,5) is at 3.5, 64, 5.5). Distances ({@code s}) are in blocks from the first point.
 */
public final class LivingPath {

    /** Samples per block of path; fine enough that rasterising skips no column. */
    private static final int PER_BLOCK = 8;

    private final List<Vec3> samples = new ArrayList<>();
    private final double[] distance;
    /** Distance along the path of each control point. */
    private final double[] pointDistance;

    private LivingPath(List<BlockPos> points) {
        List<Vec3> p = new ArrayList<>(points.size());
        for (BlockPos pos : points) p.add(centre(pos));
        int[] pointSample = new int[p.size()];
        if (!p.isEmpty()) samples.add(p.getFirst());
        for (int i = 0; i + 1 < p.size(); i++) {
            Vec3 b = p.get(i), c = p.get(i + 1);
            // Mirrored end points keep the curve's ends straight
            Vec3 a = i > 0 ? p.get(i - 1) : b.scale(2).subtract(c);
            Vec3 d = i + 2 < p.size() ? p.get(i + 2) : c.scale(2).subtract(b);
            int n = Math.max(2, (int) Math.ceil(b.distanceTo(c) * PER_BLOCK));
            for (int k = 1; k <= n; k++) {
                samples.add(p.size() == 2 ? b.lerp(c, k / (double) n) : catmullRom(a, b, c, d, k / (double) n));
            }
            pointSample[i + 1] = samples.size() - 1;
        }
        distance = new double[samples.size()];
        for (int i = 1; i < samples.size(); i++) distance[i] = distance[i - 1] + samples.get(i).distanceTo(samples.get(i - 1));
        pointDistance = new double[p.size()];
        for (int i = 0; i < p.size(); i++) pointDistance[i] = distance.length == 0 ? 0 : distance[pointSample[i]];
    }

    public static LivingPath of(List<BlockPos> points) {
        return new LivingPath(points);
    }

    public static Vec3 centre(BlockPos pos) {
        return new Vec3(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
    }

    private static Vec3 catmullRom(Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3, double u) {
        double t0 = 0, t1 = t0 + knot(p0, p1), t2 = t1 + knot(p1, p2), t3 = t2 + knot(p2, p3);
        double t = t1 + (t2 - t1) * u;
        Vec3 a1 = mix(p0, p1, t0, t1, t), a2 = mix(p1, p2, t1, t2, t), a3 = mix(p2, p3, t2, t3, t);
        Vec3 b1 = mix(a1, a2, t0, t2, t), b2 = mix(a2, a3, t1, t3, t);
        return mix(b1, b2, t1, t2, t);
    }

    private static double knot(Vec3 a, Vec3 b) {
        return Math.max(1e-4, Math.sqrt(a.distanceTo(b)));
    }

    private static Vec3 mix(Vec3 a, Vec3 b, double ta, double tb, double t) {
        return a.lerp(b, (t - ta) / (tb - ta));
    }

    public double length() {
        return distance.length == 0 ? 0 : distance[distance.length - 1];
    }

    /** Dense points along the path, first to last. */
    public List<Vec3> samples() {
        return samples;
    }

    /** Distance of sample {@code i}. */
    public double distanceAt(int i) {
        return distance[i];
    }

    /** Distance along the path of control point {@code i}. */
    public double pointDistance(int i) {
        return pointDistance[i];
    }

    public Vec3 at(double s) {
        if (samples.isEmpty()) return Vec3.ZERO;
        int i = indexAt(s);
        if (i + 1 >= samples.size()) return samples.getLast();
        double span = distance[i + 1] - distance[i];
        return span <= 0 ? samples.get(i) : samples.get(i).lerp(samples.get(i + 1), Math.clamp((s - distance[i]) / span, 0, 1));
    }

    /** Unit direction of travel at {@code s}. */
    public Vec3 tangent(double s) {
        Vec3 d = at(Math.min(length(), s + 0.5)).subtract(at(Math.max(0, s - 0.5)));
        return d.lengthSqr() < 1e-9 ? new Vec3(1, 0, 0) : d.normalize();
    }

    /** The distance along the path closest to {@code p}, measured horizontally. */
    public double nearest(Vec3 p) {
        double best = Double.MAX_VALUE, s = 0;
        for (int i = 0; i < samples.size(); i++) {
            double dx = samples.get(i).x - p.x, dz = samples.get(i).z - p.z, d = dx * dx + dz * dz;
            if (d < best) {
                best = d;
                s = distance[i];
            }
        }
        return s;
    }

    private int indexAt(double s) {
        int lo = 0, hi = distance.length - 1;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (distance[mid] <= s) lo = mid;
            else hi = mid - 1;
        }
        return lo;
    }
}
