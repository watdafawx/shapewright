package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Picks, for every block a smooth shape touches, the piece that matches it best: a full block, a bottom or
 * top slab, or a stair facing one of four ways. Each block is sampled on an 8 x 8 x 8 grid; every piece has
 * the same grid of "filled" sub-blocks, and the piece with the fewest mismatches wins (ties go to the plainer
 * piece). Pure math, shared by the client preview and the server.
 * <p>
 * The idea comes from the MIT-licensed curvegen mod (Neil-001), which fits 16 x 16 x 16 sub-blocks and a much
 * larger piece set (corner stairs, fences, panes, walls). Corner stairs are left to the game, which joins
 * neighboring stairs by itself when they are placed.
 */
public final class ShapeFit {

    /** What goes in a block. For stairs {@code facing} is the way they climb: 0 north (-z), 1 east, 2 south, 3 west. */
    public enum Kind { FULL, SLAB_BOTTOM, SLAB_TOP, STAIR }

    public record Piece(Kind kind, int facing, boolean top) {
        public static final Piece FULL = new Piece(Kind.FULL, 0, false);
        public static final Piece BOTTOM = new Piece(Kind.SLAB_BOTTOM, 0, false);
        public static final Piece TOP = new Piece(Kind.SLAB_TOP, 0, true);
    }

    static final int N = 8, HALF = N / 2;

    private static final List<Piece> PIECES;
    private static final List<boolean[]> MASKS;
    private static final int FIRST_STAIR;

    static {
        List<Piece> pieces = new ArrayList<>(List.of(Piece.FULL, Piece.BOTTOM, Piece.TOP));
        FIRST_STAIR = pieces.size();
        for (int half = 0; half < 2; half++)
            for (int facing = 0; facing < 4; facing++) pieces.add(new Piece(Kind.STAIR, facing, half == 1));
        PIECES = List.copyOf(pieces);
        List<boolean[]> masks = new ArrayList<>();
        for (Piece piece : PIECES) masks.add(mask(piece));
        MASKS = List.copyOf(masks);
    }

    private ShapeFit() {}

    /** Whether the sub-block (x, y, z), each 0 to 7, belongs to the piece. */
    private static boolean filled(Piece piece, int x, int y, int z) {
        boolean lower = y < HALF;
        switch (piece.kind()) {
            case FULL -> { return true; }
            case SLAB_BOTTOM -> { return lower; }
            case SLAB_TOP -> { return !lower; }
            default -> {
                // The slab half is always there; the other half only on the climbing side
                if (piece.top() != lower) return true;
                return switch (piece.facing()) {
                    case 0 -> z < HALF;
                    case 1 -> x >= HALF;
                    case 2 -> z >= HALF;
                    default -> x < HALF;
                };
            }
        }
    }

    private static boolean[] mask(Piece piece) {
        boolean[] m = new boolean[N * N * N];
        for (int y = 0; y < N; y++)
            for (int z = 0; z < N; z++)
                for (int x = 0; x < N; x++) m[index(x, y, z)] = filled(piece, x, y, z);
        return m;
    }

    private static int index(int x, int y, int z) {
        return (y * N + z) * N + x;
    }

    /** A block's volume the piece fills: 1, or 0.5 for a slab, 0.75 for a stair. */
    public static double volume(Piece piece) {
        boolean[] m = MASKS.get(PIECES.indexOf(piece));
        int n = 0;
        for (boolean b : m) if (b) n++;
        return n / (double) m.length;
    }

    /**
     * Fits every block from {@code lo - 1} to {@code hi + 1} (cell centers, inclusive) against the field.
     *
     * @param stairs whether stairs may be used besides slabs
     * @return the non-empty blocks, in bottom-up order
     */
    static LinkedHashMap<Cell, Piece> fit(Cell lo, Cell hi, ShapeFields.Sampler field, boolean stairs) {
        Map<Cell, Piece> found = new HashMap<>();
        int candidates = stairs ? PIECES.size() : FIRST_STAIR;
        boolean[] sample = new boolean[N * N * N];
        for (int y = lo.y() - 1; y <= hi.y() + 1; y++)
            for (int z = lo.z() - 1; z <= hi.z() + 1; z++)
                for (int x = lo.x() - 1; x <= hi.x() + 1; x++) {
                    ShapeFields.Sampler here = field.around(x, y, z);
                    int inside = 0;
                    // 27 points: all in is a full block, none in is empty, otherwise look closer
                    for (int dy = -1; dy <= 1; dy++)
                        for (int dz = -1; dz <= 1; dz++)
                            for (int dx = -1; dx <= 1; dx++)
                                if (here.in(x + dx * 0.4, y + dy * 0.4, z + dz * 0.4)) inside++;
                    if (inside == 0) continue;
                    if (inside == 27) { found.put(new Cell(x, y, z), Piece.FULL); continue; }
                    int filledCount = 0;
                    for (int sy = 0; sy < N; sy++)
                        for (int sz = 0; sz < N; sz++)
                            for (int sx = 0; sx < N; sx++) {
                                boolean in = here.in(x + (sx + 0.5) / N - 0.5, y + (sy + 0.5) / N - 0.5, z + (sz + 0.5) / N - 0.5);
                                sample[index(sx, sy, sz)] = in;
                                if (in) filledCount++;
                            }
                    Piece best = null;
                    int bestError = filledCount; // an empty block's error: everything the shape covers is missing
                    for (int c = 0; c < candidates; c++) {
                        boolean[] m = MASKS.get(c);
                        int error = 0;
                        for (int i = 0; i < m.length && error < bestError + 1; i++) if (m[i] != sample[i]) error++;
                        if (error < bestError) { bestError = error; best = PIECES.get(c); }
                    }
                    if (best != null) found.put(new Cell(x, y, z), best);
                }
        List<Cell> order = new ArrayList<>(found.keySet());
        order.sort(java.util.Comparator.comparingInt(Cell::y).thenComparingInt(Cell::z).thenComparingInt(Cell::x));
        LinkedHashMap<Cell, Piece> out = new LinkedHashMap<>();
        for (Cell c : order) out.put(c, found.get(c));
        return out;
    }

    /** Removes full blocks that all six neighbors are full around: what a hollow shape keeps is its surface. */
    static void hollow(Map<Cell, Piece> pieces) {
        List<Cell> inside = new ArrayList<>();
        for (Map.Entry<Cell, Piece> e : pieces.entrySet()) {
            if (e.getValue().kind() != Kind.FULL) continue;
            Cell c = e.getKey();
            if (full(pieces, c.x() + 1, c.y(), c.z()) && full(pieces, c.x() - 1, c.y(), c.z())
                    && full(pieces, c.x(), c.y() + 1, c.z()) && full(pieces, c.x(), c.y() - 1, c.z())
                    && full(pieces, c.x(), c.y(), c.z() + 1) && full(pieces, c.x(), c.y(), c.z() - 1)) inside.add(c);
        }
        for (Cell c : inside) pieces.remove(c);
    }

    private static boolean full(Map<Cell, Piece> pieces, int x, int y, int z) {
        Piece p = pieces.get(new Cell(x, y, z));
        return p != null && p.kind() == Kind.FULL;
    }
}
