package io.github.watdafawx.shapewright.living.gen;

import io.github.watdafawx.shapewright.living.Kind;
import io.github.watdafawx.shapewright.living.Part;
import io.github.watdafawx.shapewright.living.Piece;
import io.github.watdafawx.shapewright.living.Plan;
import io.github.watdafawx.shapewright.living.Spec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Staircases from the lower end's foot level to the higher end's. Each column of the centre line gets a walking
 * height in half blocks: half steps (slabs, stairs) on gentle runs, whole stair steps with landings on steeper
 * ones, 1:1 when the path is too short. The top step's surface is the high end's y, so it meets a ledge flush.
 */
public final class Stairs {

    private Stairs() {}

    /** One step of the centre line. */
    record Step(Cell cell, int half, boolean rising, Direction up) {}

    public static Plan generate(Spec spec) {
        Kind kind = Kind.STAIRS;
        int w = Math.clamp(spec.width(), kind.minWidth, kind.maxWidth);
        List<BlockPos> points = new ArrayList<>(spec.points());
        if (points.getFirst().getY() > points.getLast().getY()) points = points.reversed();
        int foot = points.getFirst().getY(), rise = points.getLast().getY() - foot;
        int omin = -((w - 1) / 2), omax = omin + w - 1;
        Track t = new Track(points, Math.max(-omin, omax) + 3);

        List<Step> steps = steps(t, rise);
        double[] stepHs = new double[steps.size()];
        Integer[] byHs = new Integer[steps.size()];
        for (int k = 0; k < steps.size(); k++) {
            stepHs[k] = steps.get(k).cell().hs();
            byHs[k] = k;
        }
        Arrays.sort(byHs, (a, b) -> Double.compare(stepHs[a], stepHs[b]));
        Map<Long, Step> own = new HashMap<>();
        for (Step st : steps) own.putIfAbsent(st.cell().key(), st);

        String style = kind.style(spec.style());
        Map<Long, Cell> tread = new LinkedHashMap<>();
        for (Cell cell : w == 1 ? t.raster(0) : t.strip(omin, omax)) tread.putIfAbsent(cell.key(), cell);
        boolean sides = !style.equals("solid") && !style.equals("floating");
        Map<Long, Cell> side = new LinkedHashMap<>();
        if (sides) {
            for (int o : new int[]{omin - 1, omax + 1}) {
                for (Cell cell : t.raster(o)) if (!tread.containsKey(cell.key())) side.putIfAbsent(cell.key(), cell);
            }
        }

        Canvas c = new Canvas();
        boolean runner = style.equals("runner");
        boolean fill = style.equals("solid") || runner || style.equals("grand");
        boolean soffit = style.equals("floating") || style.equals("railed");
        Map<Long, Step> at = new HashMap<>();
        for (Cell cell : tread.values()) {
            Step st = own.getOrDefault(cell.key(), steps.get(match(byHs, stepHs, cell.hs())));
            at.put(cell.key(), st);
            boolean lane = runner && (w <= 2 || (cell.d() > omin + 0.5 && cell.d() < omax - 0.5));
            int top = tread(c, cell, foot, st, lane);
            if (fill) for (int y = foot; y < top; y++) c.set(cell.x(), y, cell.z(), Piece.BASE);
            if (soffit && st.rising() && st.half() % 2 == 0 && top - 1 >= foot) {
                c.set(cell.x(), top - 1, cell.z(), Piece.stairs(st.up().getOpposite(), true));
            }
            for (int y = top + 1; y <= top + 3; y++) c.clear(cell.x(), y, cell.z());
        }

        if (sides) {
            Map<Long, Integer> stringer = new HashMap<>();
            for (Cell cell : side.values()) {
                Step st = own.getOrDefault(cell.key(), steps.get(match(byHs, stepHs, cell.hs())));
                stringer.put(cell.key(), foot + Math.max(st.half() - 1, 0) / 2 - (st.half() == 0 ? 1 : 0));
                at.put(cell.key(), st);
            }
            Set<Long> newels = new HashSet<>();
            if (style.equals("grand")) {
                for (int o : new int[]{omin - 1, omax + 1}) {
                    List<Cell> line = t.raster(o);
                    line.removeIf(cell -> !side.containsKey(cell.key()));
                    if (line.isEmpty()) continue;
                    newels.add(line.getFirst().key());
                    newels.add(line.getLast().key());
                }
            }
            for (Cell cell : side.values()) {
                int x = cell.x(), z = cell.z();
                Step st = at.get(cell.key());
                int y = stringer.get(cell.key());
                if (runner) {
                    int top = tread(c, cell, foot, st, false);
                    for (int yy = foot; yy < top; yy++) c.set(x, yy, z, Piece.BASE);
                    for (int yy = top + 1; yy <= top + 3; yy++) c.clear(x, yy, z);
                    continue;
                }
                // A full stringer block level with the step, the railing on top of it
                if (style.equals("grand")) c.column(x, z, Math.min(foot, y), y, Piece.BASE);
                else {
                    c.set(x, y, z, Piece.BASE);
                    if (st.rising() && st.half() % 2 == 0 && y - 1 >= foot) {
                        c.set(x, y - 1, z, Piece.stairs(st.up().getOpposite(), true));
                    }
                }
                int railTop = y + 1;
                for (int[] d : Columns.SIDES) {
                    Integer o = stringer.get(Cell.key(x + d[0], z + d[1]));
                    if (o != null) railTop = Math.max(railTop, o + 1);
                }
                if (newels.contains(cell.key())) {
                    c.column(x, z, y + 1, Math.max(railTop, y + 2), Piece.of(Part.LOG));
                    c.set(x, Math.max(railTop, y + 2) + 1, z, Piece.of(Part.LAMP));
                } else {
                    c.column(x, z, y + 1, railTop, Piece.of(style.equals("grand") ? Part.WALL : Part.FENCE));
                }
            }
        }
        return c.plan();
    }

    /** Places a tread; returns the y of its topmost block. */
    private static int tread(Canvas c, Cell cell, int foot, Step st, boolean lane) {
        int x = cell.x(), z = cell.z(), half = st.half();
        if (half == 0) {
            c.set(x, foot - 1, z, Piece.of(lane ? Part.RUNNER : Part.BASE));
            return foot - 1;
        }
        if (half % 2 == 1) {
            int y = foot + (half - 1) / 2;
            c.set(x, y, z, lane ? new Piece(Part.RUNNER_SLAB, Direction.NORTH, false) : Piece.slab(false));
            return y;
        }
        int y = foot + half / 2 - 1;
        Piece p = st.rising()
                ? (lane ? new Piece(Part.RUNNER_STAIRS, st.up(), false) : Piece.stairs(st.up(), false))
                : Piece.of(lane ? Part.RUNNER : Part.BASE);
        c.set(x, y, z, p);
        return y;
    }

    /** Walking heights in half blocks along the centre line, from the foot (0) to the top (2 * rise). */
    static List<Step> steps(Track t, int rise) {
        List<Cell> line = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (Cell cell : t.raster(0)) if (seen.add(cell.key())) line.add(cell);
        int n = line.size();
        List<Step> out = new ArrayList<>(n);
        int prev = 0;
        for (int k = 0; k < n; k++) {
            int half;
            long num = (long) rise * (k + 1);
            if (2L * rise <= n) half = (int) ((4 * num + n) / (2L * n));         // half steps
            else if (rise <= n) half = 2 * (int) ((2 * num + n) / (2L * n));     // whole steps, landings
            else half = 2 * (k + 1);                                           // as steep as stairs go
            Direction up;
            if (k > 0) up = Track.snap(line.get(k).x() - line.get(k - 1).x(), line.get(k).z() - line.get(k - 1).z());
            else if (n > 1) up = Track.snap(line.get(1).x() - line.get(0).x(), line.get(1).z() - line.get(0).z());
            else up = t.along(line.getFirst());
            out.add(new Step(line.get(k), half, half > prev, up));
            prev = half;
        }
        return out;
    }

    private static int match(Integer[] byHs, double[] hs, double target) {
        int lo = 0, hi = byHs.length - 1;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (hs[byHs[mid]] < target) lo = mid + 1;
            else hi = mid;
        }
        int best = byHs[lo];
        if (lo > 0 && Math.abs(hs[byHs[lo - 1]] - target) <= Math.abs(hs[best] - target)) best = byHs[lo - 1];
        return best;
    }
}
