package io.github.watdafawx.shapewright.living.gen;

import io.github.watdafawx.shapewright.living.Opening;
import io.github.watdafawx.shapewright.living.Part;
import io.github.watdafawx.shapewright.living.Piece;
import io.github.watdafawx.shapewright.living.gen.Columns.Col;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Doors, windows and archways cut through a wall. An opening covers a run of the wall's centre line around
 * its distance, made long enough to pass right through even where the line zigzags, and every cell of the
 * wall's thickness beside that run. The top course is never cut.
 */
public final class Openings {

    private Openings() {}

    static void cut(List<Opening> openings, Track t, List<Cell> centre, Columns body, int h, int w, Canvas c) {
        if (openings.isEmpty() || centre.isEmpty()) return;
        for (Opening o : openings) one(o, t, centre, body, h, w, c);
    }

    /** The centre-line cells an opening covers, as indices {@code [from, to]}. */
    static int[] run(List<Cell> centre, double at, int width) {
        int nearest = 0;
        for (int i = 1; i < centre.size(); i++) {
            if (Math.abs(centre.get(i).s() - at) < Math.abs(centre.get(nearest).s() - at)) nearest = i;
        }
        // Centred on a whole cell, so a 3-wide opening is 3 cells on a straight wall wherever it is dragged
        double mid = centre.get(nearest).s(), half = width / 2.0 - 1e-6;
        int i0 = nearest, i1 = nearest;
        while (i0 > 0 && Math.abs(centre.get(i0 - 1).s() - mid) < half) i0--;
        while (i1 < centre.size() - 1 && Math.abs(centre.get(i1 + 1).s() - mid) < half) i1++;
        // Where the line turns a corner, one cell is only a notch: widen until the cells either side are apart
        while (i0 > 0 && i1 < centre.size() - 1 && touches(centre.get(i0 - 1), centre.get(i1 + 1))) {
            if (mid - centre.get(i0 - 1).s() <= centre.get(i1 + 1).s() - mid) i0--;
            else i1++;
        }
        return new int[]{i0, i1, nearest};
    }

    private static boolean touches(Cell a, Cell b) {
        return Math.max(Math.abs(a.x() - b.x()), Math.abs(a.z() - b.z())) < 2;
    }

    private static void one(Opening o, Track t, List<Cell> centre, Columns body, int h, int w, Canvas c) {
        Opening.Type type = o.type();
        int sill = type.sill;
        int rows = Math.min(type.height, h - 1 - sill);
        if (rows <= 0 || (type == Opening.Type.DOOR && rows < 2)) return;
        int[] r = run(centre, o.at(), type.width);
        double at = centre.get(r[2]).s();

        List<Col> plane = new ArrayList<>();
        Set<Long> planeKeys = new HashSet<>();
        double sLo = Double.MAX_VALUE, sHi = -Double.MAX_VALUE;
        for (int i = r[0]; i <= r[1]; i++) {
            Col col = body.get(centre.get(i).x(), centre.get(i).z());
            if (col == null || !planeKeys.add(col.cell.key())) continue;
            plane.add(col);
            sLo = Math.min(sLo, col.cell.s());
            sHi = Math.max(sHi, col.cell.s());
        }
        if (plane.isEmpty()) return;
        List<Col> cut = new ArrayList<>(plane);
        Set<Long> cutKeys = new HashSet<>(planeKeys);
        if (w > 1) {
            for (Col col : body.all()) {
                double s = col.cell.s();
                if (s >= sLo - 0.35 && s <= sHi + 0.35 && cutKeys.add(col.cell.key())) cut.add(col);
            }
        }

        // What stood there before: frames only replace wall, so nothing floats in a colonnade's open bay
        Set<Long> solid = new HashSet<>();
        for (Col col : cut) {
            for (int row = sill; row < sill + rows; row++) {
                int y = col.base + row;
                if (c.get(col.x(), y, col.z()) != null) solid.add(key(col, y));
                c.remove(col.x(), y, col.z());
            }
        }

        int topRow = sill + rows - 1;
        for (Col col : cut) {
            boolean glass = planeKeys.contains(col.cell.key());
            double u = col.cell.s() - at;
            int side = type.width > 1 && Math.abs(u) > 0.5 ? (u > 0 ? 1 : -1) : 0;
            Direction out = t.along(col.cell, side);
            for (int row = sill; row <= topRow; row++) {
                int y = col.base + row;
                if (!solid.contains(key(col, y))) continue;
                Piece p = switch (type) {
                    case WINDOW -> glass ? Piece.of(Part.PANE) : null;
                    case ARCHED_WINDOW, ARCHWAY -> {
                        if (side != 0 && row == topRow && rows >= 2) yield Piece.stairs(out, true);
                        yield type == Opening.Type.ARCHWAY || !glass ? null : Piece.of(Part.PANE);
                    }
                    case ROUND_WINDOW -> {
                        if (side != 0 && row == topRow && rows >= 2) yield Piece.stairs(out, true);
                        if (side != 0 && row == sill && rows >= 3) yield Piece.stairs(out, false);
                        yield glass ? Piece.of(Part.PANE) : null;
                    }
                    case DOOR -> null;
                };
                c.set(col.x(), y, col.z(), p);
            }
            // Lintel or keystone over the opening, only where there is wall to carve it from
            int above = col.base + topRow + 1;
            if (c.get(col.x(), above, col.z()) != null && type != Opening.Type.ROUND_WINDOW) {
                boolean key = type == Opening.Type.ARCHED_WINDOW || type == Opening.Type.ARCHWAY;
                if (!key) c.set(col.x(), above, col.z(), new Piece(Part.LOG, Track.axis(t.along(col.cell)), false));
                else if (side == 0) c.set(col.x(), above, col.z(), Piece.of(Part.LOG));
            }
        }

        if (sill == 0) {
            // Keep the way in clear: footing stones may not stand in front of a doorway (half slabs can be walked over)
            for (Col col : cut) {
                for (int[] d : Columns.SIDES) {
                    int x = col.x() + d[0], z = col.z() + d[1];
                    if (body.has(x, z)) continue;
                    for (int y = col.base; y < col.base + rows; y++) {
                        Piece p = c.get(x, y, z);
                        if (p != null && p.part() != Part.SLAB) c.remove(x, y, z);
                    }
                }
            }
        }
        if (type == Opening.Type.DOOR) door(t, plane, cutKeys, body, sill, at, c);
        if (sill >= 1 && type != Opening.Type.ROUND_WINDOW) {
            for (Col col : plane) {
                double tx = t.tangentX(col.cell), tz = t.tangentZ(col.cell);
                for (int[] d : Columns.SIDES) {
                    int x = col.x() + d[0], z = col.z() + d[1];
                    if (body.has(x, z) || Math.abs(d[0] * tx + d[1] * tz) > 0.75) continue;
                    if (!solid.contains(key(col, col.base + sill))) continue;
                    c.set(x, col.base + sill - 1, z, Piece.slab(true));
                }
            }
        }
    }

    private static void door(Track t, List<Col> plane, Set<Long> cutKeys, Columns body, int sill, double at, Canvas c) {
        List<Col> order = new ArrayList<>(plane);
        order.sort((a, b) -> Double.compare(Math.abs(a.cell.s() - at), Math.abs(b.cell.s() - at)));
        for (Col col : order) {
            Direction across = t.across(col.cell, 1);
            for (Direction f : new Direction[]{across, across.getClockWise()}) {
                if (wall(body, cutKeys, col.x() + f.getStepX(), col.z() + f.getStepZ())
                        || wall(body, cutKeys, col.x() - f.getStepX(), col.z() - f.getStepZ())) continue;
                c.set(col.x(), col.base + sill, col.z(), new Piece(Part.DOOR, f, false));
                c.set(col.x(), col.base + sill + 1, col.z(), new Piece(Part.DOOR, f, true));
                return;
            }
        }
    }

    private static boolean wall(Columns body, Set<Long> cutKeys, int x, int z) {
        return body.has(x, z) && !cutKeys.contains(Cell.key(x, z));
    }

    private static long key(Col col, int y) {
        return net.minecraft.core.BlockPos.asLong(col.x(), y, col.z());
    }
}
