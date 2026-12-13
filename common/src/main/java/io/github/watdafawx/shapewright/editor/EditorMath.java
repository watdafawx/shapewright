package io.github.watdafawx.shapewright.editor;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** The editor's camera and picking geometry: plain math, so it can be tested without a game. */
public final class EditorMath {

    private EditorMath() {}

    /** Where a ray meets a box: the face, and how far along the ray. */
    public record Hit(Direction face, double distance) {}

    public static Vec3 forward(float yaw, float pitch) {
        double y = Math.toRadians(yaw), p = Math.toRadians(pitch);
        return new Vec3(-Math.sin(y) * Math.cos(p), -Math.sin(p), Math.cos(y) * Math.cos(p));
    }

    public static Vec3 right(float yaw) {
        double y = Math.toRadians(yaw);
        return new Vec3(-Math.cos(y), 0, -Math.sin(y));
    }

    public static Vec3 up(float yaw, float pitch) {
        return right(yaw).cross(forward(yaw, pitch));
    }

    /**
     * The direction into the world under a point of the screen.
     *
     * @param ndcX -1 at the left edge to 1 at the right
     * @param ndcY -1 at the bottom to 1 at the top
     */
    public static Vec3 ray(float yaw, float pitch, double tanHalfY, double aspect, double ndcX, double ndcY) {
        return forward(yaw, pitch)
                .add(right(yaw).scale(ndcX * tanHalfY * aspect))
                .add(up(yaw, pitch).scale(ndcY * tanHalfY))
                .normalize();
    }

    /** The reverse of {@link #ray}: where a point shows on screen as {ndcX, ndcY}, or null behind the camera. */
    public static double @Nullable [] project(Vec3 camera, float yaw, float pitch, double tanHalfY, double aspect,
                                              Vec3 point) {
        Vec3 to = point.subtract(camera);
        double depth = to.dot(forward(yaw, pitch));
        if (depth < 0.05) return null;
        return new double[]{to.dot(right(yaw)) / (depth * tanHalfY * aspect), to.dot(up(yaw, pitch)) / (depth * tanHalfY)};
    }

    public static boolean inside(Vec3 point, BlockBox box) {
        return point.x > box.min().getX() && point.x < box.max().getX() + 1
                && point.y > box.min().getY() && point.y < box.max().getY() + 1
                && point.z > box.min().getZ() && point.z < box.max().getZ() + 1;
    }

    /**
     * The face of the box the ray meets first; from inside the box, the face it leaves by, so faces can be
     * pulled from either side.
     */
    public static @Nullable Hit hitBox(Vec3 from, Vec3 dir, BlockBox box) {
        double near = Double.NEGATIVE_INFINITY, far = Double.POSITIVE_INFINITY;
        Direction nearFace = null, farFace = null;
        for (Direction.Axis axis : Direction.Axis.values()) {
            double origin = from.get(axis), step = dir.get(axis);
            double low = box.min().get(axis), high = box.max().get(axis) + 1;
            if (Math.abs(step) < 1e-9) {
                if (origin < low || origin > high) return null;
                continue;
            }
            double toLow = (low - origin) / step, toHigh = (high - origin) / step;
            Direction lowFace = Direction.fromAxisAndDirection(axis, Direction.AxisDirection.NEGATIVE);
            Direction highFace = lowFace.getOpposite();
            boolean lowFirst = toLow < toHigh;
            double enter = lowFirst ? toLow : toHigh, leave = lowFirst ? toHigh : toLow;
            if (enter > near) {
                near = enter;
                nearFace = lowFirst ? lowFace : highFace;
            }
            if (leave < far) {
                far = leave;
                farFace = lowFirst ? highFace : lowFace;
            }
        }
        if (near > far || far < 0) return null;
        return near > 0 ? new Hit(nearFace, near) : new Hit(farFace, far);
    }

    /**
     * How far along {@code axis} from {@code anchor} the point of that line closest to the ray lies: where a
     * face dragged by the mouse now is. NaN when the ray runs too close to the axis to tell.
     */
    public static double alongAxis(Vec3 from, Vec3 dir, Vec3 anchor, Direction.Axis axis) {
        Vec3 line = switch (axis) {
            case X -> new Vec3(1, 0, 0);
            case Y -> new Vec3(0, 1, 0);
            case Z -> new Vec3(0, 0, 1);
        };
        Vec3 ray = dir.normalize();
        Vec3 offset = anchor.subtract(from);
        double b = line.dot(ray);
        double denom = 1 - b * b;
        if (denom < 0.02) return Double.NaN;
        return (b * ray.dot(offset) - line.dot(offset)) / denom;
    }

    /** Whether a point lies inside a polygon drawn freehand (even-odd, so a loop crossing itself has holes). */
    public static boolean inPolygon(double x, double y, double[] xs, double[] ys, int count) {
        boolean inside = false;
        for (int i = 0, j = count - 1; i < count; j = i++) {
            if (ys[i] > y != ys[j] > y && x < xs[i] + (y - ys[i]) / (ys[j] - ys[i]) * (xs[j] - xs[i])) inside = !inside;
        }
        return inside;
    }

    /** How far a point is from a line segment, on screen. */
    public static double toSegment(double x, double y, double ax, double ay, double bx, double by) {
        double dx = bx - ax, dy = by - ay;
        double length = dx * dx + dy * dy;
        double t = length == 0 ? 0 : Math.clamp(((x - ax) * dx + (y - ay) * dy) / length, 0, 1);
        return Math.hypot(x - ax - t * dx, y - ay - t * dy);
    }

    /**
     * A face of the box being dragged.
     *
     * @param anchor where on the face it was taken hold of
     * @param whole  move the box instead of the face
     */
    public record FaceDrag(BlockBox start, Direction face, Vec3 anchor, boolean whole) {

        /** Blocks a single drag can cover: past this the pointer is near the axis' vanishing point. */
        private static final int FARTHEST = 512;

        /** The box with the mouse ray where it is now, or null to keep the last one. */
        public @Nullable BlockBox drag(Vec3 from, Vec3 dir) {
            double along = alongAxis(from, dir, anchor, face.getAxis());
            if (Double.isNaN(along) || Math.abs(along) > FARTHEST) return null;
            int blocks = (int) Math.round(along);
            if (whole) {
                Direction.Axis axis = face.getAxis();
                return start.move(axis == Direction.Axis.X ? blocks : 0, axis == Direction.Axis.Y ? blocks : 0,
                        axis == Direction.Axis.Z ? blocks : 0);
            }
            return start.withFace(face, blocks * face.getAxisDirection().getStep());
        }
    }
}
