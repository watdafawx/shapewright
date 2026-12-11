package io.github.watdafawx.shapewright.living.gen;

import io.github.watdafawx.shapewright.living.Kind;
import io.github.watdafawx.shapewright.living.Opening;
import io.github.watdafawx.shapewright.living.Part;
import io.github.watdafawx.shapewright.living.Piece;
import io.github.watdafawx.shapewright.living.Plan;
import io.github.watdafawx.shapewright.living.Spec;
import io.github.watdafawx.shapewright.living.gen.Columns.Col;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Walls: height = wall height, width = thickness. */
public final class Walls {

    private Walls() {}

    public static Plan generate(Spec spec) {
        Kind kind = Kind.WALL;
        int h = Math.clamp(spec.height(), kind.minHeight, kind.maxHeight);
        int w = Math.clamp(spec.width(), kind.minWidth, kind.maxWidth);
        int omin = -((w - 1) / 2), omax = omin + w - 1;
        Track t = new Track(spec.points(), Math.max(-omin, omax) + 2);
        List<Cell> centre = t.raster(0);
        Columns body = new Columns(w == 1 ? centre : t.strip(omin, omax), h, 0);
        Canvas c = new Canvas();
        List<Opening> openings = spec.openings();
        switch (kind.style(spec.style())) {
            case "battlements" -> battlements(c, t, body, h, omin, omax);
            case "rubble" -> rubble(c, body);
            case "colonnade" -> openings = colonnade(c, t, body, h, openings);
            case "timber" -> timber(c, t, body, h);
            default -> brick(c, body, h);
        }
        Openings.cut(openings, t, centre, body, h, w, c);
        return c.plan();
    }

    static Direction toward(Col from, Col to) {
        return Track.snap(to.x() - from.x(), to.z() - from.z());
    }

    /** Solid courses, a plinth, and a slab coping that turns into stairs where the wall steps up a slope. */
    private static void brick(Canvas c, Columns body, int h) {
        for (Col col : body.all()) {
            c.column(col.x(), col.z(), col.base, col.top, Piece.BASE);
            Col higher = null;
            for (Col o : body.neighbours(col)) {
                if (o.top > col.top && (higher == null || o.top > higher.top)) higher = o;
            }
            c.set(col.x(), col.top + 1, col.z(), higher != null ? Piece.stairs(toward(col, higher), false) : Piece.slab(false));
        }
        if (h >= 4) plinth(c, body);
    }

    /** A half-block footing course along both faces. */
    private static void plinth(Canvas c, Columns body) {
        for (Col col : body.all()) {
            for (int[] d : Columns.SIDES) {
                int x = col.x() + d[0], z = col.z() + d[1];
                if (body.has(x, z)) continue;
                c.add(x, col.base, z, Piece.slab(false));
            }
        }
    }

    /** Corbelled parapets on both faces with crenellations; low walls just get merlons on top. */
    private static void battlements(Canvas c, Track t, Columns body, int h, int omin, int omax) {
        for (Col col : body.all()) c.column(col.x(), col.z(), col.base, col.top, Piece.BASE);
        if (h < 3) {
            for (Col col : body.all()) if (merlon(col.cell.s())) c.set(col.x(), col.top + 1, col.z(), Piece.BASE);
            return;
        }
        for (int side : new int[]{-1, 1}) {
            List<Cell> line = t.raster(side < 0 ? omin - 1 : omax + 1);
            line.removeIf(cell -> body.has(cell.x(), cell.z()));
            Columns parapet = new Columns(line, 1, h - 1);
            for (Col p : parapet.all()) {
                c.set(p.x(), p.base - 1, p.z(), Piece.stairs(t.across(p.cell, -side), true));
                c.column(p.x(), p.z(), p.base, p.top, Piece.BASE);
                if (merlon(p.cell.s())) c.set(p.x(), p.top + 1, p.z(), Piece.BASE);
            }
        }
    }

    private static boolean merlon(double s) {
        return Math.floorMod((int) Math.floor(s + 0.5), 2) == 0;
    }

    /** Dry stone: mixed weathered blocks, a ragged top of slabs, stairs and odd tall stones, a few footing stones. */
    private static void rubble(Canvas c, Columns body) {
        for (Col col : body.all()) {
            int x = col.x(), z = col.z();
            for (int y = col.base; y <= col.top; y++) {
                c.set(x, y, z, Canvas.hash(x, y, z) % 100 < 60 ? Piece.BASE : Piece.of(Part.ACCENT));
            }
            int r = Canvas.hash(x, 911, z);
            switch (r % 10) {
                case 0, 1 -> {
                    if (col.top > col.base) c.set(x, col.top, z, Piece.slab(false));
                }
                case 2 -> c.set(x, col.top + 1, z, Piece.stairs(Canvas.horizontal(r >> 4), false));
                case 3 -> c.set(x, col.top + 1, z, (r >> 4) % 2 == 0 ? Piece.BASE : Piece.of(Part.ACCENT));
                case 4, 5 -> c.set(x, col.top + 1, z, Piece.slab(false));
                default -> {}
            }
            for (int[] d : Columns.SIDES) {
                int fx = x + d[0], fz = z + d[1];
                if (body.has(fx, fz) || Canvas.hash(fx, col.base, fz) % 4 != 0) continue;
                c.add(fx, col.base, fz, Canvas.hash(fz, fx, col.base) % 3 == 0
                        ? Piece.slab(false) : Piece.stairs(Track.snap(-d[0], -d[1]), false));
            }
        }
    }

    /**
     * Pillars every ~4 blocks carrying a beam, with round arches of upside-down stairs between them. A bay
     * with a door or window in it is walled up and the opening moved to its middle.
     */
    private static List<Opening> colonnade(Canvas c, Track t, Columns body, int h, List<Opening> openings) {
        double length = t.length();
        int bays = Math.max(1, (int) Math.round(length / 4));
        double span = length / bays;
        Set<Integer> infill = new HashSet<>();
        List<Opening> moved = new ArrayList<>();
        for (Opening o : openings) {
            int bay = Math.clamp((int) Math.floor(o.at() / span), 0, bays - 1);
            infill.add(bay);
            moved.add(new Opening(o.type(), (float) ((bay + 0.5) * span)));
        }
        for (Col col : body.all()) {
            int x = col.x(), z = col.z();
            double s = col.cell.s();
            boolean pillar = Math.abs(s - Math.round(s / span) * span) <= 0.5;
            if (h == 1) {
                c.set(x, col.base, z, pillar ? Piece.of(Part.LOG) : Piece.BASE);
                continue;
            }
            int beam = col.base + h - 1;
            c.column(x, z, beam, col.top, Piece.BASE);
            c.set(x, col.top + 1, z, Piece.slab(false));
            if (pillar) {
                c.column(x, z, col.base, beam - 1, Piece.of(Part.LOG));
                continue;
            }
            int bay = Math.clamp((int) Math.floor(s / span), 0, bays - 1);
            double a = bay * span + 0.5, b = (bay + 1) * span - 0.5;
            double r = (b - a) / 2, u = s - (a + b) / 2;
            double rise = Canvas.rise(r, h - 2);
            Direction pier = t.along(col.cell, u);
            for (int y = col.base; y < beam; y++) {
                c.set(x, y, z, infill.contains(bay) ? Piece.BASE : Canvas.arch(u, r, rise, beam, y, pier));
            }
        }
        return moved;
    }

    /** Upright log posts every ~3 blocks, log sill, plate and rails, filled in between. */
    private static void timber(Canvas c, Track t, Columns body, int h) {
        double length = t.length();
        int posts = Math.max(1, (int) Math.round(length / 3));
        double span = length / posts;
        for (Col col : body.all()) {
            int x = col.x(), z = col.z();
            double s = col.cell.s();
            boolean post = Math.abs(s - Math.round(s / span) * span) <= 0.5;
            Piece beam = new Piece(Part.LOG, Track.axis(t.along(col.cell)), false);
            for (int y = col.base; y <= col.top; y++) {
                int row = y - col.base;
                boolean rail = row == 0 || y == col.top || (h >= 6 && row % 4 == 0 && col.top - y >= 2);
                if (post) c.set(x, y, z, Piece.of(Part.LOG));
                else c.set(x, y, z, rail ? beam : Piece.BASE);
            }
            if (h >= 3) c.set(x, col.top + 1, z, post ? Piece.slab(false) : null);
        }
    }
}
