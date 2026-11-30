package io.github.watdafawx.shapewright.shape;

import java.util.ArrayList;
import java.util.List;

/**
 * Continuous versions of the shapes whose outline is a smooth formula. Where {@link ShapeGenerator} says
 * "this block is in", a field says "this point is in", so {@link ShapeFit} can ask many points per block and
 * choose a slab or stair where a block is only partly covered. Coordinates are the shape's local frame
 * (u, v face plane, w depth) with block centers on whole numbers, so a block covers +-0.5 around its center,
 * and every field agrees with its generator at block centers.
 * <p>
 * The approach (sample sub-blocks, pick the piece that mismatches least) follows the MIT-licensed curvegen mod
 * (Neil-001); the code is new.
 */
final class ShapeFields {

    private ShapeFields() {}

    /** A yes/no answer for a point. {@link #around} may return a faster sampler valid near one point. */
    interface Sampler {
        boolean in(double x, double y, double z);

        /** A sampler that gives the same answers within about one block of the point, but may be cheaper. */
        default Sampler around(double x, double y, double z) {
            return this;
        }
    }

    /** The field of a shape in its local frame, or null when the shape (or its settings) has no field. */
    static Sampler of(ShapeParams p) {
        int r = p.size();
        switch (p.type()) {
            case SPHERE -> {
                return (u, v, w) -> Math.sqrt(u * u + v * v + w * w) < r + 0.5;
            }
            case ELLIPSOID -> {
                double rx = r + 0.5, rv = p.get("radius_z") + 0.5, rw = p.get("radius_y") + 0.5;
                return (u, v, w) -> u * u / (rx * rx) + v * v / (rv * rv) + w * w / (rw * rw) <= 1;
            }
            case CYLINDER -> {
                double top = p.getInt("height") - 0.5;
                return (u, v, w) -> w >= -0.5 && w <= top && Math.hypot(u, v) < r + 0.5;
            }
            case ELLIPSE -> {
                double rx = r + 0.5, rv = p.getInt("radius_z") + 0.5, wall = p.getInt("wall");
                double ix = rx - wall, iv = rv - wall, top = p.getInt("height") - 0.5;
                boolean outline = p.getInt("ellipse_mode") == 1;
                return (u, v, w) -> w >= -0.5 && w <= top && inEllipse(u, v, rx, rv)
                        && !(outline && ix > 0 && iv > 0 && inEllipse(u, v, ix, iv));
            }
            case TORUS -> {
                double tube = p.getInt("tube_radius") + 0.5;
                return (u, v, w) -> Math.hypot(Math.hypot(u, v) - r, w) < tube;
            }
            case CONE -> {
                if (p.getInt("sides") >= 3) return null;
                int height = p.getInt("height");
                return (u, v, w) -> w >= -0.5 && w <= height - 0.5
                        && Math.hypot(u, v) < r * (height - Math.max(0, w)) / height + 0.5;
            }
            case DOME -> {
                if (p.hollow()) return null;
                double rx = r + 0.5, rh = r * p.get("height_ratio") + 0.5;
                boolean flip = p.getInt("flip") == 1;
                return (u, v, w0) -> {
                    double w = flip ? -w0 : w0;
                    return w >= -0.5 && (u * u + v * v) / (rx * rx) + w * w / (rh * rh) <= 1;
                };
            }
            case CAPSULE -> {
                int height = Math.max(p.getInt("height"), 1);
                int low = r, high = height - 1 - r;
                return (u, v, w) -> {
                    if (w < -0.5 || w > height - 0.5) return false;
                    double along = high >= low ? Math.max(low, Math.min(high, w)) : (low + high) / 2.0;
                    return Math.sqrt(u * u + v * v + (w - along) * (w - along)) < r + 0.5;
                };
            }
            case WEDGE -> {
                int rv = p.getInt("length"), height = p.getInt("height");
                double span = 2.0 * rv + 1;
                return (u, v, w) -> w >= -0.5 && Math.abs(u) <= r + 0.5 && Math.abs(v) <= rv + 0.5
                        && w <= Math.max(0, height * (1 - (v + rv + 0.5) / span) - 0.5);
            }
            case QUARTER_PIPE -> {
                int rv = p.getInt("length"), height = p.getInt("height");
                double span = Math.max(1, 2.0 * rv);
                return (u, v, w) -> {
                    if (w < -0.5 || Math.abs(u) > r + 0.5 || Math.abs(v) > rv + 0.5) return false;
                    double x = Math.max(0, Math.min(1, (v + rv) / span));
                    double rise = 1 - Math.sqrt(Math.max(0, 1 - (1 - x) * (1 - x)));
                    return w <= Math.max(0, height * rise - 0.5);
                };
            }
            case BEZIER_TUBE -> {
                return tube(p);
            }
            case EQUATION -> {
                return equation(p);
            }
            default -> {
                return null;
            }
        }
    }

    private static boolean inEllipse(double u, double v, double rx, double ry) {
        return u * u / (rx * rx) + v * v / (ry * ry) <= 1;
    }

    /** Points along the curve closer together than a fraction of a block; the tube is the ball of radius r around them. */
    private static Sampler tube(ShapeParams p) {
        double[][] pt = {{0, 0, 0},
                {p.get("bz1_x"), p.get("bz1_y"), p.get("bz1_z")},
                {p.get("bz2_x"), p.get("bz2_y"), p.get("bz2_z")},
                {p.get("bz_end_x"), p.get("bz_end_y"), p.get("bz_end_z")}};
        double reach = Math.max(0.5, p.size()); // same radius the generator stamps
        double polygon = 0;
        for (int i = 0; i < 3; i++)
            polygon += Math.sqrt(Math.pow(pt[i + 1][0] - pt[i][0], 2) + Math.pow(pt[i + 1][1] - pt[i][1], 2) + Math.pow(pt[i + 1][2] - pt[i][2], 2));
        int steps = (int) Math.min(4000, Math.max(16, Math.ceil(polygon * 4)));
        double[][] curve = new double[steps + 1][3];
        for (int s = 0; s <= steps; s++) {
            double t = s / (double) steps, m = 1 - t;
            for (int a = 0; a < 3; a++)
                curve[s][a] = m * m * m * pt[0][a] + 3 * m * m * t * pt[1][a] + 3 * m * t * t * pt[2][a] + t * t * t * pt[3][a];
        }
        return new Sampler() {
            private final double[][] all = curve;

            @Override
            public boolean in(double u, double v, double w) {
                return within(all, u, v, w);
            }

            @Override
            public Sampler around(double cu, double cv, double cw) {
                double limit = reach + 1.0;
                List<double[]> near = new ArrayList<>();
                for (double[] c : all) {
                    double du = c[0] - cu, dv = c[1] - cv, dw = c[2] - cw;
                    if (du * du + dv * dv + dw * dw <= limit * limit) near.add(c);
                }
                double[][] list = near.toArray(new double[0][]);
                return (u, v, w) -> within(list, u, v, w);
            }

            private boolean within(double[][] list, double u, double v, double w) {
                for (double[] c : list) {
                    double du = c[0] - u, dv = c[1] - v, dw = c[2] - w;
                    if (du * du + dv * dv + dw * dw < reach * reach) return true;
                }
                return false;
            }
        };
    }

    /** See {@link ShapeType#EQUATION}: curve modes in the u/v plane, surface modes a height map z = f(x, y). */
    private static Sampler equation(ShapeParams p) {
        int mode = p.getInt("eq_mode");
        if (mode == 5) return null;
        boolean surface = mode >= 3;
        Expr.Parsed parsed;
        try {
            parsed = Expr.parse(p.text(), surface);
        } catch (Expr.ParseException e) {
            return null;
        }
        int rx = p.size(), rv = p.getInt("length"), thick = p.getInt("thickness"), height = p.getInt("height");
        double scale = p.get("eq_scale");
        Expr.Fn diff = parsed.diff(), rhs = parsed.rhs();
        String relation = parsed.relation();
        if (surface) {
            double low = Double.POSITIVE_INFINITY;
            if (mode == 4) {
                for (int u = -rx; u <= rx; u++)
                    for (int v = -rv; v <= rv; v++) {
                        double h = rhs.eval(u / scale, v / scale, 0) * scale;
                        if (!Double.isNaN(h) && !Double.isInfinite(h)) low = Math.min(low, h);
                    }
            }
            double floor = low;
            return (u, v, w) -> {
                if (Math.abs(u) > rx + 0.5 || Math.abs(v) > rv + 0.5) return false;
                double h = rhs.eval(u / scale, v / scale, 0) * scale;
                if (Double.isNaN(h) || Double.isInfinite(h)) return false;
                double top = Math.max(-256, Math.min(256, h)) + 0.5;
                if (w > top) return false;
                if (mode == 4) return w >= floor - 0.5;
                // A steep sheet needs to be thicker straight up to be as thick along its normal
                double hx = rhs.eval((u + 0.5) / scale, v / scale, 0) - rhs.eval((u - 0.5) / scale, v / scale, 0);
                double hy = rhs.eval(u / scale, (v + 0.5) / scale, 0) - rhs.eval(u / scale, (v - 0.5) / scale, 0);
                double slope = Math.hypot(hx * scale, hy * scale);
                double slopeFactor = Double.isNaN(slope) ? 1 : Math.sqrt(1 + slope * slope);
                return w >= top - thick * slopeFactor;
            };
        }
        double half = Math.max(0.25, thick / 2.0);
        return (u, v, w) -> {
            if (w < -0.5 || w > height - 0.5 || Math.abs(u) > rx + 0.5 || Math.abs(v) > rv + 0.5) return false;
            double g = diff.eval(u / scale, v / scale, 0);
            if (Double.isNaN(g)) return false;
            boolean below = mode == 1 && !relation.equals(">") || mode == 0 && relation.equals("<");
            boolean above = mode == 2 || mode == 1 && relation.equals(">") || mode == 0 && relation.equals(">");
            if (below) return g <= 0;
            if (above) return g >= 0;
            double gx = diff.eval((u + 0.5) / scale, v / scale, 0) - diff.eval((u - 0.5) / scale, v / scale, 0);
            double gy = diff.eval(u / scale, (v + 0.5) / scale, 0) - diff.eval(u / scale, (v - 0.5) / scale, 0);
            double slope = Math.hypot(gx, gy);
            if (Double.isNaN(slope)) return false;
            return slope < 1e-12 ? Math.abs(g) < 1e-9 : Math.abs(g) / slope <= half;
        };
    }
}
