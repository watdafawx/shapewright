package io.github.watdafawx.shapewright.living.gen;

import io.github.watdafawx.shapewright.living.Kind;
import io.github.watdafawx.shapewright.living.Part;
import io.github.watdafawx.shapewright.living.Piece;
import io.github.watdafawx.shapewright.living.Plan;
import io.github.watdafawx.shapewright.living.Spec;
import io.github.watdafawx.shapewright.living.gen.Columns.Col;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Railings and fences: height = railing height, one block thick. */
public final class Fences {

    private Fences() {}

    public static Plan generate(Spec spec) {
        Kind kind = Kind.FENCE;
        int h = Math.clamp(spec.height(), kind.minHeight, kind.maxHeight);
        Track t = new Track(spec.points(), 2);
        List<Cell> line = t.raster(0);
        Columns cols = new Columns(line, h, 0);
        List<Col> order = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (Cell cell : line) if (seen.add(cell.key())) order.add(cols.get(cell.x(), cell.z()));
        Canvas c = new Canvas();
        String style = kind.style(spec.style());
        int spacing = switch (style) {
            case "log_fence" -> 3;
            case "lamp_rail" -> 5;
            case "balustrade" -> 6;
            default -> 4;
        };
        Set<Col> posts = posts(order, t.length(), spacing);
        for (Col col : order) {
            int x = col.x(), z = col.z();
            boolean post = posts.contains(col);
            switch (style) {
                case "stone_rail" -> {
                    c.column(x, z, col.base, col.top, post ? Piece.BASE : Piece.of(Part.WALL));
                    if (post) c.set(x, col.top + 1, z, Piece.slab(false));
                }
                case "log_fence" -> {
                    if (post) c.column(x, z, col.base, col.top + 1, Piece.of(Part.LOG));
                    else c.column(x, z, col.base, col.top, Piece.of(Part.FENCE));
                }
                case "lamp_rail" -> {
                    c.column(x, z, col.base, col.top, Piece.of(post ? Part.WALL : Part.FENCE));
                    if (post) c.set(x, col.top + 1, z, Piece.of(Part.LAMP));
                }
                case "balustrade" -> {
                    if (post) {
                        c.column(x, z, col.base, col.top + 1, Piece.BASE);
                        c.set(x, col.top + 2, z, Piece.slab(false));
                    } else {
                        c.column(x, z, col.base, col.top, Piece.of(Part.WALL));
                        c.set(x, col.top + 1, z, Piece.slab(false));
                    }
                }
                default -> {
                    c.column(x, z, col.base, col.top, Piece.of(Part.FENCE));
                    if (post) c.set(x, col.top + 1, z, Piece.slab(false));
                }
            }
        }
        if (style.equals("post_rail")) gate(order, posts, t, c);
        return c.plan();
    }

    /** One column at each end and about every {@code spacing} blocks between. */
    static Set<Col> posts(List<Col> order, double length, int spacing) {
        Set<Col> out = new HashSet<>();
        if (order.isEmpty()) return out;
        int count = Math.max(1, (int) Math.round(length / spacing));
        for (int k = 0; k <= count; k++) {
            double s = length * k / count;
            Col best = order.getFirst();
            for (Col col : order) if (Math.abs(col.cell.s() - s) < Math.abs(best.cell.s() - s)) best = col;
            out.add(best);
        }
        return out;
    }

    /** A gate near the middle, on a straight stretch so it lines up with the rails either side. */
    private static void gate(List<Col> order, Set<Col> posts, Track t, Canvas c) {
        if (order.size() < 5) return;
        int mid = order.size() / 2;
        for (int k = 0; k < order.size() / 2 - 1; k++) {
            for (int i : new int[]{mid + k, mid - k}) {
                if (i < 1 || i >= order.size() - 1 || posts.contains(order.get(i))) continue;
                Col prev = order.get(i - 1), col = order.get(i), next = order.get(i + 1);
                if (prev.x() - col.x() != col.x() - next.x() || prev.z() - col.z() != col.z() - next.z()) continue;
                if (prev.base != col.base || next.base != col.base) continue;
                c.set(col.x(), col.base, col.z(), new Piece(Part.GATE, t.across(col.cell, 1), false));
                return;
            }
        }
    }
}
