package io.github.watdafawx.shapewright.living.gen;

import io.github.watdafawx.shapewright.living.Kind;
import io.github.watdafawx.shapewright.living.Part;
import io.github.watdafawx.shapewright.living.Piece;
import io.github.watdafawx.shapewright.living.Plan;
import io.github.watdafawx.shapewright.living.Spec;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bridges: the deck's walking surface follows the path's y (in half blocks, so a sloped deck is a slab ramp),
 * railings stand on both edges, and height says how far arches or supports reach below the deck.
 */
public final class Bridges {

    private Bridges() {}

    public static Plan generate(Spec spec) {
        Kind kind = Kind.BRIDGE;
        int h = Math.clamp(spec.height(), kind.minHeight, kind.maxHeight);
        int w = Math.clamp(spec.width(), kind.minWidth, kind.maxWidth);
        int omin = -((w - 1) / 2), omax = omin + w - 1;
        Track t = new Track(spec.points(), Math.max(-omin, omax) + 3);
        String style = kind.style(spec.style());
        boolean rope = style.equals("rope");
        double length = t.horizontalLength();
        double sag = rope ? Math.min(h, length / 8) : 0;

        Map<Long, Cell> rail = new LinkedHashMap<>();
        List<List<Cell>> rails = new ArrayList<>();
        for (int o : new int[]{omin - 1, omax + 1}) {
            List<Cell> line = new ArrayList<>();
            for (Cell cell : t.raster(o)) if (rail.putIfAbsent(cell.key(), cell) == null) line.add(cell);
            rails.add(line);
        }
        Map<Long, Cell> walk = new LinkedHashMap<>();
        for (Cell cell : t.strip(omin, omax)) if (!rail.containsKey(cell.key())) walk.putIfAbsent(cell.key(), cell);
        for (Cell cell : t.band(omin - 0.5, omax + 0.5)) if (!rail.containsKey(cell.key())) walk.putIfAbsent(cell.key(), cell);

        Canvas c = new Canvas();
        Map<Long, Integer> halfAt = new HashMap<>();
        Map<Long, Integer> bottomAt = new HashMap<>();
        List<Cell> deck = new ArrayList<>(walk.values());
        deck.addAll(rail.values());
        for (Cell cell : deck) {
            double drop = sag > 0 ? sag * 4 * (cell.hs() / length) * (1 - cell.hs() / length) : 0;
            int half = (int) Math.round(2 * (cell.y() - drop));
            halfAt.put(cell.key(), half);
            int x = cell.x(), z = cell.z();
            boolean edge = rail.containsKey(cell.key());
            int top;
            if (rope) {
                top = Math.floorDiv(half - 1, 2);
                if (!edge) c.set(x, top, z, Piece.slab(half % 2 != 0 ? false : true));
                bottomAt.put(cell.key(), top);
            } else if (edge) {
                top = Math.ceilDiv(half, 2) - 1; // a curb: the railing stands on a full block
                c.set(x, top, z, Piece.BASE);
                if (half % 2 != 0) c.set(x, top - 1, z, Piece.slab(true));
                bottomAt.put(cell.key(), half % 2 != 0 ? top - 1 : top);
            } else if (half % 2 == 0) {
                top = half / 2 - 1;
                c.set(x, top, z, Piece.BASE);
                bottomAt.put(cell.key(), top);
            } else {
                top = (half - 1) / 2;
                c.set(x, top, z, Piece.slab(false));
                c.set(x, top - 1, z, Piece.slab(true));
                bottomAt.put(cell.key(), top - 1);
            }
            if (!edge) for (int y = top + 1; y <= top + 3; y++) c.clear(x, y, z);
        }

        switch (style) {
            case "trestle" -> trestle(c, t, walk, rail, rails, bottomAt, halfAt, h, length);
            case "rope" -> rope(c, rails, halfAt);
            default -> arched(c, t, deck, rails, bottomAt, halfAt, h, length);
        }
        return c.plan();
    }

    /** Railing base: the layer just above the deck at that cell. */
    private static int railBase(int half) {
        return Math.ceilDiv(half, 2);
    }

    private static void railing(Canvas c, List<Cell> line, Map<Long, Integer> halfAt, Piece piece,
                                java.util.function.Predicate<Cell> post, Piece postPiece, Piece cap) {
        for (Cell cell : line) {
            int x = cell.x(), z = cell.z(), y = railBase(halfAt.get(cell.key()));
            int top = y;
            for (int[] d : Columns.SIDES) {
                Integer o = halfAt.get(Cell.key(x + d[0], z + d[1]));
                if (o != null && line.stream().anyMatch(l -> l.x() == x + d[0] && l.z() == z + d[1])) {
                    top = Math.max(top, railBase(o));
                }
            }
            if (post.test(cell)) {
                c.column(x, z, y, top, postPiece);
                if (cap != null) c.set(x, top + 1, z, cap);
            } else {
                c.column(x, z, y, top, piece);
            }
        }
    }

    /** Cells along a line nearest each of {@code count + 1} evenly spaced stations, ends included. */
    private static java.util.Set<Cell> stations(List<Cell> line, double length, int count) {
        java.util.Set<Cell> out = new java.util.HashSet<>();
        if (line.isEmpty()) return out;
        for (int k = 0; k <= count; k++) {
            double s = length * k / count;
            Cell best = line.getFirst();
            for (Cell cell : line) if (Math.abs(cell.hs() - s) < Math.abs(best.hs() - s)) best = cell;
            out.add(best);
        }
        return out;
    }

    /** Stone: semicircular arches springing from piers every ~7 blocks, solid spandrels, lamp posts over the piers. */
    private static void arched(Canvas c, Track t, List<Cell> deck, List<List<Cell>> rails, Map<Long, Integer> bottomAt,
                               Map<Long, Integer> halfAt, int h, double length) {
        int bays = Math.max(1, (int) Math.round(length / 7));
        double span = length / bays;
        double pier = h >= 6 && span >= 6 ? 1.0 : 0.5;
        for (Cell cell : deck) {
            int x = cell.x(), z = cell.z(), under = bottomAt.get(cell.key()) - 1;
            int bottom = under - h + 1;
            double s = cell.hs();
            double near = Math.round(s / span) * span;
            if (Math.abs(s - near) <= pier) {
                c.column(x, z, bottom, under, Piece.BASE);
                continue;
            }
            int bay = Math.clamp((int) Math.floor(s / span), 0, bays - 1);
            double a = bay * span + pier, b = (bay + 1) * span - pier;
            double r = (b - a) / 2, u = s - (a + b) / 2;
            double rise = Canvas.rise(r, h - 1);
            Direction toward = t.along(cell, u);
            for (int y = bottom; y <= under; y++) c.set(x, y, z, Canvas.arch(u, r, rise, under, y, toward));
        }
        int count = bays;
        for (List<Cell> line : rails) {
            java.util.Set<Cell> posts = stations(line, length, count);
            railing(c, line, halfAt, Piece.of(Part.WALL), posts::contains, Piece.BASE, Piece.of(Part.LAMP));
        }
    }

    /** Timber: bents of log legs every ~4 blocks with cap beams, knee braces and fence girts. */
    private static void trestle(Canvas c, Track t, Map<Long, Cell> walk, Map<Long, Cell> rail, List<List<Cell>> rails,
                                Map<Long, Integer> bottomAt, Map<Long, Integer> halfAt, int h, double length) {
        int count = Math.max(1, (int) Math.round(length / 4));
        double span = length / count;
        // Stringers under both edges
        for (Cell cell : rail.values()) {
            int under = bottomAt.get(cell.key()) - 1;
            c.add(cell.x(), under, cell.z(), new Piece(Part.LOG, Track.axis(t.along(cell)), false));
        }
        for (List<Cell> line : rails) {
            for (Cell leg : stations(line, length, count)) {
                int under = bottomAt.get(leg.key()) - 1;
                c.column(leg.x(), leg.z(), under - h + 1, under, Piece.of(Part.LOG));
            }
        }
        for (Cell cell : walk.values()) {
            double s = cell.hs();
            if (Math.abs(s - Math.round(s / span) * span) > 0.5) continue;
            int x = cell.x(), z = cell.z(), under = bottomAt.get(cell.key()) - 1;
            Direction across = Track.axis(t.across(cell, 1));
            c.set(x, under, z, new Piece(Part.LOG, across, false));
            for (int y = under - 3; y > under - h + 1; y -= 3) c.set(x, y, z, Piece.of(Part.FENCE));
            // Knee braces against the legs
            for (int[] d : Columns.SIDES) {
                Cell o = rail.get(Cell.key(x + d[0], z + d[1]));
                if (o == null || h < 3 || c.get(o.x(), under - 1, o.z()) == null) continue;
                c.add(x, under - 1, z, Piece.stairs(Track.snap(d[0], d[1]), true));
            }
        }
        for (List<Cell> line : rails) {
            java.util.Set<Cell> posts = stations(line, length, count);
            railing(c, line, halfAt, Piece.of(Part.FENCE), posts::contains, Piece.of(Part.LOG), null);
        }
    }

    /** Rope: a thin sagging slab deck between tall posts, with fence "ropes" along both edges. */
    private static void rope(Canvas c, List<List<Cell>> rails, Map<Long, Integer> halfAt) {
        for (List<Cell> line : rails) {
            for (int k = 0; k < line.size(); k++) {
                Cell cell = line.get(k);
                int x = cell.x(), z = cell.z(), y = Math.floorDiv(halfAt.get(cell.key()), 2);
                int top = y;
                for (int[] d : Columns.SIDES) {
                    Integer o = halfAt.get(Cell.key(x + d[0], z + d[1]));
                    int ox = x + d[0], oz = z + d[1];
                    if (o != null && line.stream().anyMatch(l -> l.x() == ox && l.z() == oz)) top = Math.max(top, Math.floorDiv(o, 2));
                }
                boolean end = k == 0 || k == line.size() - 1;
                if (end) {
                    c.column(x, z, y - 1, y + 2, Piece.of(Part.LOG));
                    c.set(x, y + 3, z, Piece.of(Part.LAMP));
                } else {
                    c.column(x, z, y, top, Piece.of(Part.FENCE));
                }
            }
        }
    }
}
