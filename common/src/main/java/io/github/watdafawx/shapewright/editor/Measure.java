package io.github.watdafawx.shapewright.editor;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;

/** The ruler's arithmetic: from each clicked block to the next, middle to middle. */
public final class Measure {

    private Measure() {}

    /** One stretch: how far along each axis, and in a straight line. */
    public record Leg(int dx, int dy, int dz, double length) {

        public static Leg between(BlockPos from, BlockPos to) {
            int x = to.getX() - from.getX(), y = to.getY() - from.getY(), z = to.getZ() - from.getZ();
            return new Leg(x, y, z, Math.sqrt((double) x * x + (double) y * y + (double) z * z));
        }
    }

    public static List<Leg> legs(List<BlockPos> points) {
        List<Leg> legs = new ArrayList<>();
        for (int i = 1; i < points.size(); i++) legs.add(Leg.between(points.get(i - 1), points.get(i)));
        return legs;
    }

    /**
     * The whole line: its length is that of its legs added up, the offsets are from the first point to the last.
     * All zero with fewer than two points.
     */
    public static Leg total(List<BlockPos> points) {
        if (points.size() < 2) return new Leg(0, 0, 0, 0);
        Leg across = Leg.between(points.getFirst(), points.getLast());
        double length = 0;
        for (Leg leg : legs(points)) length += leg.length();
        return new Leg(across.dx(), across.dy(), across.dz(), length);
    }
}
