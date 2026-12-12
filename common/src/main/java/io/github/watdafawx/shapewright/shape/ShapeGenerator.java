package io.github.watdafawx.shapewright.shape;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * Turns {@link ShapeParams} into block positions. Pure math, shared by the client preview and the server,
 * so both always agree on the result.
 * <p>
 * Output positions are relative to the placement anchor: x/z centered on the shape's center,
 * y = 0 at the shape's lowest block (the shape stands on the clicked block).
 */
public final class ShapeGenerator {

    /** A block position relative to the anchor. */
    public record Cell(int x, int y, int z) {}

    private ShapeGenerator() {}

    /** Math shapes only; schematic shapes and parts come out empty. */
    public static List<Cell> generate(ShapeParams p, int maxAxis) {
        return generate(p, maxAxis, name -> List.of());
    }

    /**
     * Generates the shape and combines its parts into it, in order.
     *
     * @param maxAxis    blocks further than this from the anchor along any axis are dropped (server size limit)
     * @param schematics cells of a schematic by name, anchored like every other shape (see {@code SchematicLibrary})
     * @return cells sorted bottom layer first
     */
    public static List<Cell> generate(ShapeParams p, int maxAxis, Function<String, List<Cell>> schematics) {
        return new ArrayList<>(generateLabeled(p, maxAxis, schematics).keySet());
    }

    /** Label of cells that come from the main shape (parts are labelled with their index). */
    public static final int MAIN = -1;

    /**
     * Like {@link #generate}, also telling which shape each cell comes from: {@link #MAIN} or the index of
     * the part that put it there (a part that joins on owns the blocks it covers, so it can have its own block).
     */
    public static LinkedHashMap<Cell, Integer> generateLabeled(ShapeParams p, int maxAxis, Function<String, List<Cell>> schematics) {
        // The main shape's rotation turns the whole combination
        Map<Cell, Integer> result = assemble(p, schematics);
        return clip(moveAnchor(SchematicCrop.apply(rotateLabeled(result, p.get(ShapeType.ROTATE_X), p.get(ShapeType.ROTATE_Y), p.get(ShapeType.ROTATE_Z)), p), p), maxAxis);
    }

    /** The shape and its parts combined, before the whole is turned and anchored. */
    static Map<Cell, Integer> assemble(ShapeParams p, Function<String, List<Cell>> schematics) {
        Collection<Cell> main = single(p, schematics);
        Map<Cell, Integer> result = new HashMap<>();
        // A hidden shape adds no blocks; a mirrored one is joined by its reflections
        if (!p.hidden()) for (Cell c : reflect(main, p.mirror())) result.put(c, MAIN);
        int axis = depthAxis(p.orientation());
        // The repeat pivot comes from the main shape's own cells, hidden or mirrored or not
        double[] pivot = center(main);
        Set<String> groupsDone = new HashSet<>();
        for (int i = 0; i < p.parts().size(); i++) {
            ShapeParams.Part part = p.parts().get(i);
            ShapeParams.Group group = p.group(part.group());
            if (group != null) {
                // A group goes in once, at its first member, with the group's operation
                if (!groupsDone.add(group.id()) || group.hidden()) continue;
                combine(result, GroupLayout.build(p, group, schematics, axis, pivot), group.operation());
                continue;
            }
            if (part.shape().hidden()) continue;
            Set<Cell> other = placedPart(part, schematics, axis, pivot);
            switch (part.operation()) {
                case UNITE -> { for (Cell c : other) result.put(c, i); }
                case SUBTRACT -> result.keySet().removeAll(other);
                case INTERSECT -> result.keySet().retainAll(other);
                case EXCLUDE -> {
                    for (Cell c : other) {
                        if (result.remove(c) == null) result.put(c, i);
                    }
                }
            }
        }
        return result;
    }

    /**
     * Where values attached to some of the cells end up when the cells are turned, and anchored like
     * {@code anchor} unless that is null.
     *
     * @param cells  every cell that is turned together; they decide the pivot and the resting height
     * @param values what some of those cells carry
     */
    static <T> Map<Cell, T> follow(Collection<Cell> cells, Map<Cell, T> values, double rx, double ry, double rz,
                                   ShapeParams anchor) {
        List<Cell> source = new ArrayList<>(cells);
        Map<Cell, Integer> index = new HashMap<>(source.size() * 2);
        for (int i = 0; i < source.size(); i++) index.put(source.get(i), i);
        Map<Cell, Integer> placed = rotateLabeled(index, rx, ry, rz);
        if (anchor != null) placed = moveAnchor(SchematicCrop.apply(placed, anchor), anchor);
        Map<Cell, T> out = new HashMap<>(values.size() * 2);
        placed.forEach((cell, i) -> {
            T value = values.get(source.get(i));
            if (value != null) out.put(cell, value);
        });
        return out;
    }

    /** Which way a direction (as a unit step) points after the turn. */
    static double[] turnedStep(double rx, double ry, double rz, int x, int y, int z) {
        return transform(rotationMatrix(rx, ry, rz), x, y, z, false);
    }

    /**
     * One part as it goes into the build (or into its group): its own shape turned on its own, placed at its offset,
     * mirrored, then repeated around the main shape's axis.
     */
    static Set<Cell> placedPart(ShapeParams.Part part, Function<String, List<Cell>> schematics, int axis, double[] pivot) {
        Set<Cell> placed = new HashSet<>();
        // Each part turns on its own before it is placed at its offset
        for (Cell c : rotate(single(part.shape(), schematics), part.shape())) {
            placed.add(new Cell(c.x() + part.x(), c.y() + part.y(), c.z() + part.z()));
        }
        // Mirroring comes after the turn and offset, before the repeat
        placed = reflect(placed, part.shape().mirror());
        return repeatAround(placed, part.repeat(), axis, pivot);
    }

    /**
     * Combines a labelled item (a group) into the result by its operation; cells keep their own labels.
     */
    private static void combine(Map<Cell, Integer> result, Map<Cell, Integer> item, ShapeParams.Operation op) {
        if (op == null) return;
        switch (op) {
            case UNITE -> result.putAll(item);
            case SUBTRACT -> result.keySet().removeAll(item.keySet());
            case INTERSECT -> result.keySet().retainAll(item.keySet());
            case EXCLUDE -> {
                for (Map.Entry<Cell, Integer> e : item.entrySet()) {
                    if (result.remove(e.getKey()) == null) result.put(e.getKey(), e.getValue());
                }
            }
        }
    }

    /**
     * The cells plus their reflection across each plane of the mirror in turn (x, then y, then z, so later
     * axes also reflect earlier reflections). A plane value is twice the plane position: c goes to value - 1 - c.
     * A reflection whose box would be over the modifier size limit is left out, like in the web editor.
     */
    static Set<Cell> reflect(Collection<Cell> cells, ShapeParams.Mirror mirror) {
        return ShapeMods.reflectPlanes(cells, mirror);
    }

    /** The axis a shape's face looks along: up for flat shapes, through the face for upright ones (0 x, 1 y, 2 z). */
    static int depthAxis(ShapeParams.Orientation orientation) {
        return switch (orientation) { case FLAT -> 1; case UPRIGHT_NS -> 2; case UPRIGHT_EW -> 0; };
    }

    /** Middle of the cells' bounding box (half-block values for even spans). */
    private static double[] center(Collection<Cell> cells) {
        if (cells.isEmpty()) return new double[3];
        int[] lo = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] hi = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (Cell c : cells) {
            int[] v = {c.x(), c.y(), c.z()};
            for (int a = 0; a < 3; a++) { lo[a] = Math.min(lo[a], v[a]); hi[a] = Math.max(hi[a], v[a]); }
        }
        return new double[]{(lo[0] + hi[0]) / 2.0, (lo[1] + hi[1]) / 2.0, (lo[2] + hi[2]) / 2.0};
    }

    /**
     * The offset that puts part {@code index} (its own turn applied, before the offset) in the middle of the main
     * shape's bounding box on every axis. An even span has no middle block, so it rounds up. Null for a bad index.
     */
    public static int[] centeredOffset(ShapeParams p, int index, Function<String, List<Cell>> schematics) {
        if (index < 0 || index >= p.parts().size()) return null;
        ShapeParams.Part part = p.parts().get(index);
        double[] main = center(single(p, schematics));
        double[] mine = center(rotate(single(part.shape(), schematics), part.shape()));
        return new int[]{(int) Math.round(main[0] - mine[0]), (int) Math.round(main[1] - mine[1]), (int) Math.round(main[2] - mine[2])};
    }

    /**
     * The cells plus {@code count - 1} copies turned evenly around the given axis through the pivot
     * (a part repeated around the main shape: spokes, pillars, teeth). Copies are found by inverse
     * mapping, like {@link #rotate}, so turned copies stay solid.
     */
    /** {@link #repeatAround} keeping labels: each copy takes the label of the cell it maps back to. */
    static Map<Cell, Integer> repeatAroundLabeled(Map<Cell, Integer> cells, int count, int axis, double[] pivot) {
        if (count <= 1 || cells.isEmpty()) return cells;
        int a = (axis + 1) % 3, b = (axis + 2) % 3;
        Map<Cell, Integer> out = new HashMap<>(cells);
        for (int k = 1; k < count; k++) {
            double angle = Math.toRadians(360.0 * k / count);
            double cos = Math.cos(angle), sin = Math.sin(angle);
            if (Math.abs(cos) < 1e-9) cos = 0;
            if (Math.abs(sin) < 1e-9) sin = 0;
            Set<Cell> candidates = new HashSet<>();
            for (Cell c : cells.keySet()) {
                int[] v = {c.x(), c.y(), c.z()};
                double da = v[a] - pivot[a], db = v[b] - pivot[b];
                int ta = (int) Math.round(pivot[a] + da * cos - db * sin), tb = (int) Math.round(pivot[b] + da * sin + db * cos);
                for (int ea = -1; ea <= 1; ea++)
                    for (int eb = -1; eb <= 1; eb++) {
                        int[] t = v.clone();
                        t[a] = ta + ea;
                        t[b] = tb + eb;
                        candidates.add(new Cell(t[0], t[1], t[2]));
                    }
            }
            for (Cell t : candidates) {
                int[] v = {t.x(), t.y(), t.z()};
                double da = v[a] - pivot[a], db = v[b] - pivot[b];
                int[] src = v.clone();
                src[a] = (int) Math.round(pivot[a] + da * cos + db * sin); // turned back
                src[b] = (int) Math.round(pivot[b] - da * sin + db * cos);
                Integer label = cells.get(new Cell(src[0], src[1], src[2]));
                if (label != null) out.putIfAbsent(t, label);
            }
        }
        return out;
    }

    static Set<Cell> repeatAround(Set<Cell> cells, int count, int axis, double[] pivot) {
        if (count <= 1 || cells.isEmpty()) return cells;
        int a = (axis + 1) % 3, b = (axis + 2) % 3;
        Set<Cell> out = new HashSet<>(cells);
        for (int k = 1; k < count; k++) {
            double angle = Math.toRadians(360.0 * k / count);
            double cos = Math.cos(angle), sin = Math.sin(angle);
            if (Math.abs(cos) < 1e-9) cos = 0;
            if (Math.abs(sin) < 1e-9) sin = 0;
            Set<Cell> candidates = new HashSet<>();
            for (Cell c : cells) {
                int[] v = {c.x(), c.y(), c.z()};
                double da = v[a] - pivot[a], db = v[b] - pivot[b];
                int ta = (int) Math.round(pivot[a] + da * cos - db * sin), tb = (int) Math.round(pivot[b] + da * sin + db * cos);
                for (int ea = -1; ea <= 1; ea++)
                    for (int eb = -1; eb <= 1; eb++) {
                        int[] t = v.clone();
                        t[a] = ta + ea;
                        t[b] = tb + eb;
                        candidates.add(new Cell(t[0], t[1], t[2]));
                    }
            }
            for (Cell t : candidates) {
                int[] v = {t.x(), t.y(), t.z()};
                double da = v[a] - pivot[a], db = v[b] - pivot[b];
                int[] src = v.clone();
                src[a] = (int) Math.round(pivot[a] + da * cos + db * sin); // turned back
                src[b] = (int) Math.round(pivot[b] - da * sin + db * cos);
                if (cells.contains(new Cell(src[0], src[1], src[2]))) out.add(t);
            }
        }
        return out;
    }

    /**
     * A center axle through the finished shape, along its depth axis (up for flat shapes, through the face
     * for upright ones) and as long as the shape is deep. One block thick, or 2 by 2 when the shape has an
     * even width, so it stays centered. Filled even where the shape is open, like a hollow gear's middle.
     */
    public static List<Cell> centerAxis(ShapeParams.Orientation orientation, Collection<Cell> cells) {
        if (cells.isEmpty()) return List.of();
        int axis = depthAxis(orientation);
        int[] lo = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] hi = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (Cell c : cells) {
            int[] v = {c.x(), c.y(), c.z()};
            for (int a = 0; a < 3; a++) { lo[a] = Math.min(lo[a], v[a]); hi[a] = Math.max(hi[a], v[a]); }
        }
        int a = (axis + 1) % 3, b = (axis + 2) % 3;
        List<Cell> out = new ArrayList<>();
        for (int va : middle(lo[a], hi[a]))
            for (int vb : middle(lo[b], hi[b]))
                for (int t = lo[axis]; t <= hi[axis]; t++) {
                    int[] v = new int[3];
                    v[axis] = t;
                    v[a] = va;
                    v[b] = vb;
                    out.add(new Cell(v[0], v[1], v[2]));
                }
        return out;
    }

    /** The middle block of a span, or the two middle blocks when the span is even. */
    private static int[] middle(int lo, int hi) {
        int sum = lo + hi;
        return sum % 2 == 0 ? new int[]{sum / 2} : new int[]{Math.floorDiv(sum, 2), Math.floorDiv(sum, 2) + 1};
    }

    private static Collection<Cell> rotate(Collection<Cell> cells, ShapeParams p) {
        return rotate(cells, p.get(ShapeType.ROTATE_X), p.get(ShapeType.ROTATE_Y), p.get(ShapeType.ROTATE_Z));
    }

    /**
     * Turns cells around their bounding-box center by the given degrees (X, then Y, then Z), keeping
     * the lowest layer where it was so the shape still stands on its anchor.
     * <p>
     * Every block of the result is looked up in the original shape (inverse mapping), so rotated shapes
     * stay solid instead of getting holes. Quarter turns are exact; other angles also count a block when
     * enough of its corners fall inside the original, which keeps thin walls closed.
     */
    static Collection<Cell> rotate(Collection<Cell> cells, double rx, double ry, double rz) {
        if (cells.isEmpty() || (rx % 360 == 0 && ry % 360 == 0 && rz % 360 == 0)) return cells;
        Map<Cell, Integer> labeled = new HashMap<>();
        for (Cell c : cells) labeled.put(c, MAIN);
        return rotateLabeled(labeled, rx, ry, rz).keySet();
    }

    /** {@link #rotate} keeping each cell's label (taken from the original block it maps back to). */
    static Map<Cell, Integer> rotateLabeled(Map<Cell, Integer> cells, double rx, double ry, double rz) {
        if (cells.isEmpty() || (rx % 360 == 0 && ry % 360 == 0 && rz % 360 == 0)) return cells;
        double[][] m = rotationMatrix(rx, ry, rz);
        boolean exact = rx % 90 == 0 && ry % 90 == 0 && rz % 90 == 0;

        int[] lo = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] hi = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (Cell c : cells.keySet()) {
            int[] v = {c.x(), c.y(), c.z()};
            for (int a = 0; a < 3; a++) { lo[a] = Math.min(lo[a], v[a]); hi[a] = Math.max(hi[a], v[a]); }
        }
        // A whole-block pivot keeps quarter turns exact (no half-block rounding)
        double[] center = {Math.floorDiv(lo[0] + hi[0], 2), Math.floorDiv(lo[1] + hi[1], 2), Math.floorDiv(lo[2] + hi[2], 2)};
        Map<Cell, Integer> source = cells;

        // Only blocks near where some original block lands can be part of the result
        int reach = exact ? 0 : 1;
        Set<Cell> candidates = new HashSet<>();
        for (Cell c : cells.keySet()) {
            double[] q = transform(m, c.x() - center[0], c.y() - center[1], c.z() - center[2], false);
            int x = (int) Math.round(q[0] + center[0]), y = (int) Math.round(q[1] + center[1]), z = (int) Math.round(q[2] + center[2]);
            for (int dx = -reach; dx <= reach; dx++)
                for (int dy = -reach; dy <= reach; dy++)
                    for (int dz = -reach; dz <= reach; dz++) candidates.add(new Cell(x + dx, y + dy, z + dz));
        }

        Map<Cell, Integer> out = new HashMap<>();
        for (Cell t : candidates) {
            Integer label = labelAt(source, m, center, t.x(), t.y(), t.z());
            if (label != null) {
                out.put(t, label);
            } else if (!exact) {
                int hits = 0;
                Integer first = null;
                for (int corner = 0; corner < 8; corner++) {
                    double ox = (corner & 1) == 0 ? -0.3 : 0.3, oy = (corner & 2) == 0 ? -0.3 : 0.3, oz = (corner & 4) == 0 ? -0.3 : 0.3;
                    Integer l = labelAt(source, m, center, t.x() + ox, t.y() + oy, t.z() + oz);
                    if (l != null) {
                        hits++;
                        if (first == null) first = l;
                    }
                }
                if (hits >= 3) out.put(t, first);
            }
        }
        if (out.isEmpty()) return out;

        int minY = Integer.MAX_VALUE;
        for (Cell c : out.keySet()) minY = Math.min(minY, c.y());
        int shift = lo[1] - minY;
        Map<Cell, Integer> shifted = new HashMap<>(out.size() * 2);
        out.forEach((c, l) -> shifted.put(new Cell(c.x(), c.y() + shift, c.z()), l));
        return shifted;
    }

    /** The label of the original block the point falls in when turned back into the original frame, or null. */
    private static Integer labelAt(Map<Cell, Integer> source, double[][] m, double[] center, double x, double y, double z) {
        double[] s = transform(m, x - center[0], y - center[1], z - center[2], true);
        return source.get(new Cell((int) Math.round(s[0] + center[0]), (int) Math.round(s[1] + center[1]),
                (int) Math.round(s[2] + center[2])));
    }

    /** R = Rz * Ry * Rx for angles in degrees. */
    private static double[][] rotationMatrix(double rx, double ry, double rz) {
        double[][] x = {{1, 0, 0}, {0, cos(rx), -sin(rx)}, {0, sin(rx), cos(rx)}};
        double[][] y = {{cos(ry), 0, sin(ry)}, {0, 1, 0}, {-sin(ry), 0, cos(ry)}};
        double[][] z = {{cos(rz), -sin(rz), 0}, {sin(rz), cos(rz), 0}, {0, 0, 1}};
        return multiply(z, multiply(y, x));
    }

    /** m * v, or the inverse (the transpose, since m is a rotation). */
    private static double[] transform(double[][] m, double x, double y, double z, boolean inverse) {
        double[] v = {x, y, z}, out = new double[3];
        for (int i = 0; i < 3; i++)
            for (int j = 0; j < 3; j++) out[i] += (inverse ? m[j][i] : m[i][j]) * v[j];
        return out;
    }

    private static double[][] multiply(double[][] a, double[][] b) {
        double[][] out = new double[3][3];
        for (int i = 0; i < 3; i++)
            for (int j = 0; j < 3; j++)
                for (int k = 0; k < 3; k++) out[i][j] += a[i][k] * b[k][j];
        return out;
    }

    // Exact values at quarter turns keep 90 degree rotations free of rounding error
    private static double cos(double degrees) {
        double d = ((degrees % 360) + 360) % 360;
        if (d == 0) return 1;
        if (d == 90 || d == 270) return 0;
        if (d == 180) return -1;
        return Math.cos(Math.toRadians(degrees));
    }

    private static double sin(double degrees) {
        double d = ((degrees % 360) + 360) % 360;
        if (d == 0 || d == 180) return 0;
        if (d == 90) return 1;
        if (d == 270) return -1;
        return Math.sin(Math.toRadians(degrees));
    }

    /** One shape (its parts ignored), oriented and anchored, its deform sliders and modifier stack applied, not clipped. */
    static Collection<Cell> single(ShapeParams p, Function<String, List<Cell>> schematics) {
        Collection<Cell> base = oriented(p, schematics);
        if (base.isEmpty()) return base;
        Collection<Cell> classic = ShapeModifiers.active(p)
                ? ShapeModifiers.apply(base instanceof List<Cell> list ? list : new ArrayList<>(base), p) : base;
        if (p.mods().isEmpty()) return classic;
        return ShapeMods.apply(classic instanceof List<Cell> list ? list : new ArrayList<>(classic), p, p.mods()).cells();
    }

    /** The modifiers of each shape's stack that are skipped for being too big: main shape first, then each part. */
    public static List<List<ShapeMods.Skip>> skippedMods(ShapeParams p, Function<String, List<Cell>> schematics) {
        List<List<ShapeMods.Skip>> out = new ArrayList<>();
        out.add(skippedOf(p, schematics));
        for (ShapeParams.Part part : p.parts()) out.add(skippedOf(part.shape(), schematics));
        return out;
    }

    private static List<ShapeMods.Skip> skippedOf(ShapeParams p, Function<String, List<Cell>> schematics) {
        if (p.mods().isEmpty()) return List.of();
        Collection<Cell> base = oriented(p, schematics);
        if (base.isEmpty()) return List.of();
        List<Cell> list = base instanceof List<Cell> l ? l : new ArrayList<>(base);
        if (ShapeModifiers.active(p)) list = ShapeModifiers.apply(list, p);
        return ShapeMods.skipped(list, p, p.mods());
    }

    /**
     * Where the modifiers' origin (see {@link ShapeModifiers#origin}) ends up in the finished shape, in cell
     * indices (a block's center), or null when it cannot be followed: with parts or a tilt the shape is moved
     * by more than the anchor, and without modifiers there is no origin to show.
     */
    public static double[] modifierOrigin(ShapeParams p, Function<String, List<Cell>> schematics) {
        if (!p.parts().isEmpty() || p.hidden() || !p.mirror().isEmpty() || !ShapeModifiers.active(p) || p.type() == ShapeType.SCHEMATIC
                || !p.mods().isEmpty()
                || p.get(ShapeType.ROTATE_X) % 360 != 0 || p.get(ShapeType.ROTATE_Y) % 360 != 0 || p.get(ShapeType.ROTATE_Z) % 360 != 0) return null;
        Collection<Cell> base = oriented(p, schematics);
        if (base.isEmpty()) return null;
        List<Cell> list = base instanceof List<Cell> l ? l : new ArrayList<>(base);
        double[] o = ShapeModifiers.origin(list, p);
        List<Cell> deformed = ShapeModifiers.deform(list, p);
        o[1] += ShapeModifiers.lift(list, deformed);
        List<Cell> finished = ShapeModifiers.apply(list, p);
        if (finished.isEmpty()) return null;
        // The anchor setting moves every block by one amount: the difference of the bounding-box minimums
        Map<Cell, Integer> labeled = new HashMap<>();
        for (Cell c : finished) labeled.put(c, MAIN);
        Map<Cell, Integer> moved = moveAnchor(labeled, p);
        int[] lo = minCorner(labeled.keySet()), lo2 = minCorner(moved.keySet());
        o[0] += lo2[0] - lo[0];
        o[1] += lo2[1] - lo[1];
        o[2] += lo2[2] - lo[2];
        return o;
    }

    /**
     * The shape with block pieces: full blocks, slabs and (optionally) stairs wherever a smooth shape only half
     * covers a block. Null when the shape cannot be fitted: it has no formula field, or has parts, a tilt,
     * modifiers or a moved anchor, which all change the blocks after the formula.
     * Pieces are anchored like {@link #generate}; the cells come out bottom layer first.
     */
    public static LinkedHashMap<Cell, ShapeFit.Piece> generateFitted(ShapeParams p, int maxAxis, boolean stairs) {
        if (!p.parts().isEmpty() || p.hidden() || !p.mirror().isEmpty() || p.type() == ShapeType.SCHEMATIC || ShapeModifiers.active(p)
                || !p.mods().isEmpty() || p.type() == ShapeType.SCULPT
                || p.get(ShapeType.ROTATE_X) % 360 != 0 || p.get(ShapeType.ROTATE_Y) % 360 != 0 || p.get(ShapeType.ROTATE_Z) % 360 != 0
                || p.getInt(ShapeType.ANCHOR) != 0 || p.getInt(ShapeType.ANCHOR_X) != 0
                || p.getInt(ShapeType.ANCHOR_Y) != 0 || p.getInt(ShapeType.ANCHOR_Z) != 0) return null;
        if (p.hollow() && !shellIn3D(p.type())) return null;
        ShapeFields.Sampler field = ShapeFields.of(p);
        if (field == null) return null;
        Set<Cell> local = localCells(p);
        if (local.isEmpty()) return null;

        // Which local axis each world axis is (the inverse of orient), and the shifts orient applied
        int minV = Integer.MAX_VALUE, minW = Integer.MAX_VALUE, maxW = Integer.MIN_VALUE;
        for (Cell c : local) {
            minV = Math.min(minV, c.y());
            minW = Math.min(minW, c.z());
            maxW = Math.max(maxW, c.z());
        }
        int midW = Math.floorDiv(minW + maxW, 2);
        ShapeParams.Orientation orientation = p.orientation();
        // local (u, v, w) as world (x, y, z) picks, plus offsets
        int pu, pv, pw;
        double ou, ov, ow;
        switch (orientation) {
            case FLAT -> { pu = 0; pv = 2; pw = 1; ou = 0; ov = 0; ow = minW; }
            case UPRIGHT_NS -> { pu = 0; pv = 1; pw = 2; ou = 0; ov = minV; ow = midW; }
            default -> { pu = 2; pv = 1; pw = 0; ou = 0; ov = minV; ow = midW; }
        }
        final int fu = pu, fv = pv, fw = pw;
        final double fou = ou, fov = ov, fow = ow;
        ShapeFields.Sampler world = new ShapeFields.Sampler() {
            @Override
            public boolean in(double x, double y, double z) {
                return field.in(pick(fu, x, y, z) + fou, pick(fv, x, y, z) + fov, pick(fw, x, y, z) + fow);
            }

            @Override
            public ShapeFields.Sampler around(double x, double y, double z) {
                ShapeFields.Sampler near = field.around(pick(fu, x, y, z) + fou, pick(fv, x, y, z) + fov, pick(fw, x, y, z) + fow);
                return (a, b, c) -> near.in(pick(fu, a, b, c) + fou, pick(fv, a, b, c) + fov, pick(fw, a, b, c) + fow);
            }
        };

        List<Cell> cells = orient(local, orientation);
        int[] lo = minCorner(cells), hi = new int[]{Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (Cell c : cells) { hi[0] = Math.max(hi[0], c.x()); hi[1] = Math.max(hi[1], c.y()); hi[2] = Math.max(hi[2], c.z()); }
        LinkedHashMap<Cell, ShapeFit.Piece> pieces = ShapeFit.fit(new Cell(lo[0], lo[1], lo[2]), new Cell(hi[0], hi[1], hi[2]), world, stairs);
        if (p.hollow()) ShapeFit.hollow(pieces);

        // Like every shape, stand on the anchor: a fitted shape can reach a half block lower than the cells did
        int lowest = Integer.MAX_VALUE;
        for (Cell c : pieces.keySet()) lowest = Math.min(lowest, c.y());
        int lift = lowest == Integer.MAX_VALUE ? 0 : -lowest;

        int half = (maxAxis - 1) / 2;
        LinkedHashMap<Cell, ShapeFit.Piece> out = new LinkedHashMap<>();
        for (Map.Entry<Cell, ShapeFit.Piece> e : pieces.entrySet()) {
            Cell c = new Cell(e.getKey().x(), e.getKey().y() + lift, e.getKey().z());
            if (Math.abs(c.x()) <= half && c.y() >= -half && c.y() < maxAxis && Math.abs(c.z()) <= half) out.put(c, e.getValue());
        }
        return out;
    }

    private static double pick(int axis, double x, double y, double z) {
        return axis == 0 ? x : axis == 1 ? y : z;
    }

    private static Collection<Cell> oriented(ShapeParams p, Function<String, List<Cell>> schematics) {
        if (p.type() == ShapeType.SCHEMATIC) return schematics.apply(p.schematic());
        // A sculpt's cells are stored as they are placed
        if (p.type() == ShapeType.SCULPT) return SculptCodec.decode(p.sculpt());
        return orient(localCells(p), p.orientation());
    }

    /** The shape in its own frame (u, v face plane, w depth), before {@link #orient}. */
    private static Set<Cell> localCells(ShapeParams p) {
        Set<Cell> local = new HashSet<>();
        switch (p.type()) {
            case GEAR -> gear(p, local);
            case TORUS -> torus(p, local);
            case ARCH -> arch(p, local);
            case HELIX -> helix(p, local);
            case ELLIPSOID -> ellipsoid(p, local);
            case PRISM -> extrudedPolygon(regularPolygon(p.getInt("sides"), p.size(), p.get("rotation")), p.getInt("height"), p.hollow(),
                    p.getInt("caps") == 1, local);
            case STAR -> extrudedPolygon(star(p), p.getInt("height"), p.hollow(), p.getInt("caps") == 1, local);
            case CONE -> cone(p, local);
            case PYRAMID -> pyramid(p, local);
            case BOWL -> bowl(p, local);
            case WHEEL -> wheel(p, local);
            case TOWER -> tower(p, local);
            case SPIRAL -> spiral(p, local);
            case TEXT -> text(p, local);
            case FLOOR -> floor(p, local);
            case DOME -> dome(p, local);
            case STAIRS -> stairs(p, local);
            case PIPE -> pipe(p, local);
            case BOX -> box(p, local);
            case SPHERE -> sphere(p, local);
            case CYLINDER -> cylinder(p, local);
            case WEDGE -> wedge(p, local);
            case CAPSULE -> capsule(p, local);
            case OCTAHEDRON -> octahedron(p, local);
            case FRUSTUM -> frustum(p, local);
            case ROOF -> roof(p, local);
            case CATENARY -> catenary(p, local);
            case RING -> ring(p, local);
            case QUARTER_PIPE -> quarterPipe(p, local);
            case ELLIPSE -> ellipse(p, local);
            case BEZIER_TUBE -> bezierTube(p, local);
            case EQUATION -> equation(p, local);
            case SHARD_RING -> shardRing(p, local);
            case SCHEMATIC, SCULPT -> { }
        }
        if (p.hollow() && shellIn3D(p.type())) local = shell(local);
        return local;
    }

    private static int[] minCorner(Collection<Cell> cells) {
        int[] lo = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        for (Cell c : cells) { lo[0] = Math.min(lo[0], c.x()); lo[1] = Math.min(lo[1], c.y()); lo[2] = Math.min(lo[2], c.z()); }
        return lo;
    }

    // -------------------------------------------------------------------------
    // Shapes, in the local frame: (u, v) face plane, w depth
    // -------------------------------------------------------------------------

    /**
     * Create-style cogwheel: round body with radial teeth, a square frame, an inner square ring
     * and a hub, each with its own height. Hollow keeps only a rim of the body plus the teeth.
     */
    private static void gear(ShapeParams p, Set<Cell> out) {
        int r = p.size();
        int teeth = p.getInt("teeth"), toothLength = p.getInt("tooth_length");
        double toothWidth = p.get("tooth_width"), rotation = p.get("tooth_rotation");
        int rimWidth = p.getInt("rim_width");
        int frameSize = p.getInt("frame_size"), frameWidth = p.getInt("frame_width");
        int innerSize = p.getInt("inner_size"), innerWidth = p.getInt("inner_width");
        int hubSize = p.getInt("hub_size");
        // Each part covers layers [start, end): its height, aligned against the tallest part
        // (bottom, center or top), then shifted by its own start offset
        int bodyH = p.getInt("body_height"), frameH = p.getInt("frame_height");
        int innerH = p.getInt("inner_height"), hubH = p.getInt("hub_height"), toothH = p.getInt("tooth_height");
        int tallest = Math.max(Math.max(bodyH, frameH), Math.max(Math.max(innerH, hubH), toothH));
        int align = p.getInt("align");
        int[] body = layers(bodyH, p.getInt("body_start"), tallest, align);
        int[] frame = layers(frameH, p.getInt("frame_start"), tallest, align);
        int[] inner = layers(innerH, p.getInt("inner_start"), tallest, align);
        int[] hub = layers(hubH, p.getInt("hub_start"), tallest, align);
        int[] tooth = layers(toothH, p.getInt("tooth_start"), tallest, align);

        double[][] dirs = new double[teeth][];
        for (int t = 0; t < teeth; t++) {
            double a = 2 * Math.PI * (t + rotation) / teeth - Math.PI / 2;
            dirs[t] = new double[]{Math.cos(a), Math.sin(a)};
        }

        int reach = Math.max(Math.max(r + toothLength, frameSize), Math.max(innerSize, hubSize)) + 1;
        for (int u = -reach; u <= reach; u++) {
            for (int v = -reach; v <= reach; v++) {
                double d = Math.hypot(u, v);
                int k = Math.max(Math.abs(u), Math.abs(v)); // square ring index
                boolean inBody = d < r + 0.5 && (!p.hollow() || d >= r + 0.5 - rimWidth);
                boolean solid = inBody && !p.hollow();

                if (solid && k <= hubSize) addLayers(out, u, v, hub);
                if (solid && k <= innerSize && k > innerSize - innerWidth) addLayers(out, u, v, inner);
                if (solid && k <= frameSize && k > frameSize - frameWidth) addLayers(out, u, v, frame);
                if (inBody) addLayers(out, u, v, body);
                if (inTooth(u, v, dirs, r, toothLength, toothWidth)) addLayers(out, u, v, tooth);
            }
        }
    }

    /** Layers [start, end) of a part: aligned to the bottom (0), center (1) or top (2) of the tallest part, then offset. */
    private static int[] layers(int height, int offset, int tallest, int align) {
        int base = switch (align) {
            case 1 -> Math.floorDiv(tallest - height, 2);
            case 2 -> tallest - height;
            default -> 0;
        };
        return new int[]{base + offset, base + offset + height};
    }

    private static void addLayers(Set<Cell> out, int u, int v, int[] range) {
        for (int w = range[0]; w < range[1]; w++) out.add(new Cell(u, v, w));
    }

    private static boolean inTooth(int u, int v, double[][] dirs, int r, int length, double width) {
        for (double[] dir : dirs) {
            double along = u * dir[0] + v * dir[1];
            double across = Math.abs(-u * dir[1] + v * dir[0]);
            if (along >= r - 1 && along <= r + length && across < width / 2) return true;
        }
        return false;
    }

    private static void torus(ShapeParams p, Set<Cell> out) {
        int major = p.size(), tube = p.getInt("tube_radius");
        int reach = major + tube + 1;
        for (int u = -reach; u <= reach; u++)
            for (int v = -reach; v <= reach; v++)
                for (int w = -tube - 1; w <= tube + 1; w++) {
                    double ring = Math.hypot(u, v) - major;
                    if (Math.hypot(ring, w) < tube + 0.5) out.add(new Cell(u, v, w));
                }
    }

    /** Half an elliptical ring standing on v = 0, extruded along w. */
    private static void arch(ShapeParams p, Set<Cell> out) {
        double rx = p.size() + 0.5, ry = p.size() * p.get("height_ratio") + 0.5;
        int thickness = p.getInt("thickness"), depth = p.getInt("depth");
        boolean pointed = p.getInt("style") == 1;
        double ratio = p.get("height_ratio");
        double ix = rx - thickness, iy = ry - thickness;
        // A pointed arch is two circular arcs, each centered on the opposite springing point
        int height = (int) Math.ceil(pointed ? Math.sqrt(3) * rx * ratio + 1 : ry);
        for (int u = -p.size(); u <= p.size(); u++)
            for (int v = 0; v <= height; v++) {
                if (pointed) {
                    if (!inPointedArch(u, v, rx, ratio)) continue;
                    if (ix > 0 && inPointedArch(u, v, ix, ratio)) continue;
                } else {
                    if (!inEllipse(u, v, rx, ry)) continue;
                    if (ix > 0 && iy > 0 && inEllipse(u, v, ix, iy)) continue;
                }
                for (int w = 0; w < depth; w++) out.add(new Cell(u, v, w));
            }
    }

    /** Inside both circles of radius 2a centered on (+a, 0) and (-a, 0): the equilateral pointed arch, stretched by {@code ratio}. */
    private static boolean inPointedArch(double u, double v, double a, double ratio) {
        double vv = v / ratio, r2 = 4 * a * a;
        return (u - a) * (u - a) + vv * vv <= r2 && (u + a) * (u + a) + vv * vv <= r2;
    }

    private static boolean inEllipse(double u, double v, double rx, double ry) {
        return (u * u) / (rx * rx) + (v * v) / (ry * ry) <= 1;
    }

    /** Spiral staircase: a ribbon between the inner and outer radius climbing {@code turns} times, around an optional pole. */
    private static void helix(ShapeParams p, Set<Cell> out) {
        int outer = p.size(), inner = p.getInt("inner_radius"), height = p.getInt("height");
        int thickness = p.getInt("thickness");
        double turns = p.get("turns");
        double risePerTurn = height / turns;
        int pole = p.getInt("pole_radius");
        for (int u = -outer; u <= outer; u++)
            for (int v = -outer; v <= outer; v++) {
                double d = Math.hypot(u, v);
                // Center pole the full height (pole radius 0 = none)
                if (pole > 0 && d < pole + 0.5) {
                    for (int w = 0; w < height; w++) out.add(new Cell(u, v, w));
                    continue;
                }
                if (d > outer + 0.5 || d < inner - 0.5) continue;
                double turn = (Math.atan2(v, u) + Math.PI) / (2 * Math.PI); // 0..1 around the axis
                for (int k = 0; k < Math.ceil(turns); k++) {
                    int step = (int) Math.floor((turn + k) * risePerTurn);
                    if (step >= height) break;
                    for (int w = step; w < Math.min(height, step + thickness); w++) out.add(new Cell(u, v, w));
                }
            }
    }

    private static void ellipsoid(ShapeParams p, Set<Cell> out) {
        double rx = p.size() + 0.5, rv = p.get("radius_z") + 0.5, rw = p.get("radius_y") + 0.5;
        for (int u = -p.size(); u <= p.size(); u++)
            for (int v = (int) -rv; v <= rv; v++)
                for (int w = (int) -rw; w <= rw; w++)
                    if (u * u / (rx * rx) + v * v / (rv * rv) + w * w / (rw * rw) <= 1) out.add(new Cell(u, v, w));
    }

    /** Round (sides = 0) or polygonal cone narrowing to a point at the top. */
    private static void cone(ShapeParams p, Set<Cell> out) {
        int r = p.size(), height = p.getInt("height"), sides = p.getInt("sides");
        for (int w = 0; w < height; w++) {
            double layerRadius = r * (height - w) / (double) height;
            if (sides >= 3) {
                double[][] poly = regularPolygon(sides, layerRadius, 0);
                for (int u = -r; u <= r; u++)
                    for (int v = -r; v <= r; v++)
                        if (inPolygon(u, v, poly)) out.add(new Cell(u, v, w));
            } else {
                for (int u = -r; u <= r; u++)
                    for (int v = -r; v <= r; v++)
                        if (Math.hypot(u, v) < layerRadius + 0.5) out.add(new Cell(u, v, w));
            }
        }
    }

    /** Square pyramid: each layer's half-width shrinks evenly from the base to a point. */
    private static void pyramid(ShapeParams p, Set<Cell> out) {
        int half = p.size(), height = p.getInt("height");
        for (int w = 0; w < height; w++) {
            int h = (int) Math.round(half * (height - 1 - w) / (double) Math.max(1, height - 1));
            for (int u = -h; u <= h; u++)
                for (int v = -h; v <= h; v++) out.add(new Cell(u, v, w));
        }
    }

    /** Paraboloid dish: a shell {@code thickness} blocks thick, {@code depth} deep at the rim. */
    private static void bowl(ShapeParams p, Set<Cell> out) {
        int r = p.size(), depth = p.getInt("depth"), thickness = p.getInt("thickness");
        for (int u = -r; u <= r; u++)
            for (int v = -r; v <= r; v++) {
                if (Math.hypot(u, v) > r + 0.5) continue;
                int surface = bowlSurface(u, v, r, depth);
                // On the steep rim, reach up to the highest neighbor so the wall has no holes
                int top = surface + thickness;
                for (int[] n : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    int nu = u + n[0], nv = v + n[1];
                    if (Math.hypot(nu, nv) <= r + 0.5) top = Math.max(top, bowlSurface(nu, nv, r, depth));
                }
                for (int w = surface; w < top; w++) out.add(new Cell(u, v, w));
            }
    }

    private static int bowlSurface(int u, int v, int r, int depth) {
        double t = Math.hypot(u, v) / r;
        return (int) Math.round(depth * t * t);
    }

    /** Wheel: a rim, evenly spaced spokes and a square hub. */
    private static void wheel(ShapeParams p, Set<Cell> out) {
        int r = p.size(), rim = p.getInt("wheel_rim"), spokes = p.getInt("spokes");
        double spokeWidth = p.get("spoke_width");
        int hub = p.getInt("hub_size"), thickness = p.getInt("thickness");
        for (int u = -r; u <= r; u++)
            for (int v = -r; v <= r; v++) {
                double d = Math.hypot(u, v);
                if (d > r + 0.5) continue;
                boolean filled = d >= r + 0.5 - rim || Math.max(Math.abs(u), Math.abs(v)) <= hub;
                for (int s = 0; s < spokes && !filled; s++) {
                    double a = 2 * Math.PI * s / spokes - Math.PI / 2;
                    double along = u * Math.cos(a) + v * Math.sin(a);
                    double across = Math.abs(-u * Math.sin(a) + v * Math.cos(a));
                    filled = along >= 0 && across < spokeWidth / 2 + 0.25;
                }
                if (filled) for (int w = 0; w < thickness; w++) out.add(new Cell(u, v, w));
            }
    }

    /**
     * Tower wall with alternating merlons on top, or a cone roof; round when sides = 0. Optionally a door
     * on the -v side, windows spread around the wall and interior floors.
     */
    private static void tower(ShapeParams p, Set<Cell> out) {
        int r = p.size(), height = p.getInt("height"), sides = p.getInt("sides");
        int wall = p.getInt("wall"), battlement = p.getInt("battlement");
        boolean door = p.getInt("door") == 1, roof = p.getInt("roof") == 1;
        int windows = p.getInt("windows"), floors = p.getInt("floors");
        double[][] outer = sides >= 3 ? regularPolygon(sides, r, 0.5) : null;
        double[][] inner = sides >= 3 && r - wall >= 0 ? regularPolygon(sides, r - wall, 0.5) : null;
        // Merlon + gap about two blocks each along the outside, an even count so it stays symmetric
        int merlons = Math.max(4, 2 * (int) Math.round(Math.PI * r / 2));
        int doorHalf = r >= 5 ? 1 : 0, doorHeight = height >= 5 ? 3 : 2;
        int windowBase = Math.max(2, height / 2);
        boolean hasWindows = windows > 0 && windowBase + 2 <= height - 1;
        int[] floorLayers = new int[floors];
        for (int f = 0; f < floors; f++) floorLayers[f] = Math.max(1, Math.round((f + 1) * height / (float) (floors + 1)));

        for (int u = -r - 1; u <= r + 1; u++)
            for (int v = -r - 1; v <= r + 1; v++) {
                boolean inOuter = sides >= 3 ? inPolygon(u, v, outer) : Math.hypot(u, v) < r + 0.5;
                boolean inWall = sides >= 3
                        ? inOuter && (inner == null || !inPolygon(u, v, inner))
                        : inOuter && Math.hypot(u, v) >= r + 0.5 - wall;
                if (!inOuter) continue;
                if (!inWall) {
                    for (int layer : floorLayers) out.add(new Cell(u, v, layer));
                    continue;
                }
                double turn = (Math.atan2(v, u) + Math.PI) / (2 * Math.PI);
                boolean merlon = ((int) Math.floor(turn * merlons)) % 2 == 0;
                int top = height + (!roof && merlon ? battlement : 0);
                boolean doorColumn = door && v < 0 && Math.abs(u) <= doorHalf;
                boolean windowColumn = false;
                if (hasWindows) {
                    // Windows sit between the door (at a quarter turn) and each other
                    for (int k = 0; k < windows && !windowColumn; k++) {
                        double centre = 0.25 + (k + 0.5) / windows;
                        double apart = Math.abs(((turn - centre) % 1 + 1.5) % 1 - 0.5);
                        // Within three quarters of a block of the window's centre line: one column, or two on a diagonal
                        windowColumn = Math.hypot(u, v) * Math.sin(apart * 2 * Math.PI) <= 0.75 && apart < 0.25;
                    }
                }
                for (int w = 0; w < top; w++) {
                    if (doorColumn && w < doorHeight) continue;
                    if (windowColumn && w >= windowBase && w < windowBase + 2) continue;
                    out.add(new Cell(u, v, w));
                }
            }

        if (roof) {
            // Cone cap, one block wider than the wall all round so it overhangs
            int roofHeight = Math.max(2, r + 1);
            for (int k = 0; k < roofHeight; k++) {
                double radius = (r + 1) * (roofHeight - k) / (double) roofHeight;
                double[][] poly = sides >= 3 ? regularPolygon(sides, radius, 0.5) : null;
                for (int u = -r - 1; u <= r + 1; u++)
                    for (int v = -r - 1; v <= r + 1; v++) {
                        boolean in = poly != null ? inPolygon(u, v, poly) : Math.hypot(u, v) < radius + 0.5;
                        if (in) out.add(new Cell(u, v, height + k));
                    }
            }
        }
    }

    /** Rectangle-ish floor: an outline picks the footprint, a tile pattern picks which blocks of it stay. */
    private static void floor(ShapeParams p, Set<Cell> out) {
        int rx = p.size(), ry = p.getInt("length"), thickness = p.getInt("thickness");
        int outline = p.getInt("outline"), pattern = p.getInt("pattern"), tile = p.getInt("tile");
        boolean invert = p.getInt("invert") == 1;
        for (int u = -rx; u <= rx; u++)
            for (int v = -ry; v <= ry; v++) {
                if (!inOutline(outline, u, v, rx, ry)) continue;
                if (floorPattern(pattern, outline, u, v, rx, ry, tile) == invert) continue;
                for (int w = 0; w < thickness; w++) out.add(new Cell(u, v, w));
            }
    }

    /** Whether (u, v) is inside the outline of half-extents rx, ry (outline index as in {@code ShapeType.FLOOR}). */
    private static boolean inOutline(int outline, int u, int v, double rx, double ry) {
        if (rx < 0 || ry < 0 || Math.abs(u) > rx || Math.abs(v) > ry) return false;
        double nu = Math.abs(u) / (rx + 0.5), nv = Math.abs(v) / (ry + 0.5);
        return switch (outline) {
            case 1 -> Math.pow(nu, 4) + Math.pow(nv, 4) <= 1;        // rounded
            case 2 -> nu * nu + nv * nv <= 1;                         // ellipse
            case 3 -> nu + nv <= 1;                                   // diamond
            case 4 -> nu + nv <= 1.5;                                 // octagon
            case 5 -> nv <= 1 && nu + nv * 0.5 <= 1;                  // hexagon
            case 6 -> nu <= 0.34 || nv <= 0.34;                       // plus
            case 7 -> {                                               // star, five tips
                double rho = Math.hypot(u / (rx + 0.5), v / (ry + 0.5)), phi = Math.atan2(v / (ry + 0.5), u / (rx + 0.5));
                double tip = (1 + Math.cos(5 * (phi - Math.PI / 2))) / 2; // 1 at the five tips, 0 between them
                yield rho <= 0.4 + 0.6 * Math.pow(tip, 1.5);
            }
            case 8 -> {                                               // heart, point down
                double hx = u / (rx + 0.5) * 1.14, hy = v / (ry + 0.5) * 1.135 + 0.135;
                double t = hx * hx + hy * hy - 1;
                yield t * t * t - hx * hx * hy * hy * hy <= 0;
            }
            case 9 -> nu <= (1 - v / (ry + 0.5)) / 2 + 0.02;          // triangle, point up
            default -> true;                                          // rectangle
        };
    }

    /** True for the blocks the pattern keeps. Tiles are counted from the floor's corner so both sides match. */
    private static boolean floorPattern(int pattern, int outline, int u, int v, int rx, int ry, int tile) {
        int a = u + rx, b = v + ry; // from the corner, never negative
        return switch (pattern) {
            case 1 -> (Math.floorDiv(a, tile) + Math.floorDiv(b, tile)) % 2 == 0;           // checker
            case 2 -> Math.floorDiv(a, tile) % 2 == 0;                                       // stripes
            case 3 -> Math.floorDiv(b, tile) % 2 == 0;                                       // rows
            case 4 -> Math.floorDiv(a + b, tile) % 2 == 0;                                   // diagonal
            case 5 -> !inOutline(outline, u, v, rx - tile, ry - tile);                       // border
            case 6 -> a % (tile + 1) == 0 || b % (tile + 1) == 0;                            // grid lines
            case 7 -> {                                                                      // bricks, running bond
                int row = Math.floorDiv(b, tile);
                yield (Math.floorDiv(a + (row % 2) * tile, tile * 2) + row) % 2 == 0;
            }
            case 8 -> (Math.floorDiv(a + b, tile) + Math.floorDiv(a - b, tile)) % 2 == 0;    // diamonds
            case 9 -> a % (tile * 2) < tile && b % (tile * 2) < tile;                        // dots
            case 10 -> (int) Math.floor(Math.hypot(u, v) / tile) % 2 == 0;                   // rings
            case 11 -> {                                                                     // chevron: diagonal bands that flip every two rows
                int ca = Math.floorDiv(a, tile), cb = Math.floorDiv(b, tile);
                int lean = Math.floorMod(Math.floorDiv(cb, 2), 2) == 0 ? cb : -cb;
                yield Math.floorMod(ca + lean, 4) < 2;
            }
            case 12 -> {                                                                     // basketweave: 2 x 2 groups of alternating direction
                int ca = Math.floorDiv(a, tile), cb = Math.floorDiv(b, tile);
                boolean horizontal = Math.floorMod(Math.floorDiv(ca, 2) + Math.floorDiv(cb, 2), 2) == 0;
                yield horizontal ? Math.floorMod(cb, 2) == 0 : Math.floorMod(ca, 2) == 0;
            }
            case 13 -> Math.floorMod(Math.floorDiv(b + (int) Math.round(Math.sin(a / (tile * 2.0)) * tile), tile), 2) == 0; // wave
            case 14 -> Math.floorMod((int) Math.floor(Math.hypot(u, v) / tile - Math.atan2(v, u) / (2 * Math.PI)), 2) == 0; // spiral
            case 15 -> {                                                                     // scatter: about three tiles in four, hashed so it never changes
                int h = Math.floorDiv(a, tile) * 374761393 + Math.floorDiv(b, tile) * 668265263;
                h = (h ^ (h >>> 13)) * 1274126177;
                h ^= h >>> 16;
                yield ((h >>> 4) & 3) != 0;
            }
            default -> true;                                                                 // solid
        };
    }

    /** Half an ellipsoid: base radius {@code size}, height {@code size * height_ratio}; hollow is a shell {@code wall} thick with an open base. */
    private static void dome(ShapeParams p, Set<Cell> out) {
        int r = p.size(), wall = p.getInt("wall");
        double rx = r + 0.5, rh = r * p.get("height_ratio") + 0.5;
        boolean flip = p.getInt("flip") == 1;
        double ix = rx - wall, ih = rh - wall;
        for (int u = -r; u <= r; u++)
            for (int v = -r; v <= r; v++)
                for (int w = 0; w <= (int) rh; w++) {
                    double d2 = u * u + v * v;
                    if (d2 / (rx * rx) + w * w / (rh * rh) > 1) continue;
                    if (p.hollow() && ix > 0 && ih > 0 && d2 / (ix * ix) + w * w / (ih * ih) <= 1) continue;
                    out.add(new Cell(u, v, flip ? -w : w));
                }
    }

    /**
     * A flight of steps climbing along +v, {@code rise} up and {@code run} forward per step, as wide as the
     * shape. Turning flights split the steps in two around a landing and leave it left, right or back beside
     * the first flight. Solid steps fill down to the ground; the other kind is a single block per step.
     */
    private static void stairs(ShapeParams p, Set<Cell> out) {
        int a = p.size(), width = 2 * a + 1;
        int steps = p.getInt("steps"), rise = p.getInt("rise"), run = p.getInt("run");
        int turn = p.getInt("turn");
        boolean solid = p.getInt("fill") == 0;
        int first = turn == 0 ? steps : Math.max(1, steps / 2);
        for (int i = 0; i < first; i++) stairBox(out, -a, a, i * run, (i + 1) * run - 1, (i + 1) * rise, solid);
        if (turn == 0) return;

        int landV0 = first * run, landV1 = landV0 + width - 1;
        stairBox(out, -a, turn == 3 ? a + width : a, landV0, landV1, first * rise, solid);
        for (int j = 0; j < steps - first; j++) {
            int top = (first + 1 + j) * rise;
            switch (turn) {
                case 1 -> stairBox(out, -a - (j + 1) * run, -a - 1 - j * run, landV0, landV1, top, solid);
                case 2 -> stairBox(out, a + 1 + j * run, a + (j + 1) * run, landV0, landV1, top, solid);
                default -> stairBox(out, a + 1, a + width, landV0 - (j + 1) * run, landV0 - 1 - j * run, top, solid);
            }
        }
    }

    private static void stairBox(Set<Cell> out, int u0, int u1, int v0, int v1, int top, boolean solid) {
        for (int u = u0; u <= u1; u++)
            for (int v = v0; v <= v1; v++)
                for (int w = solid ? 0 : top - 1; w < top; w++) out.add(new Cell(u, v, w));
    }

    /**
     * A tube of outer radius {@code size} with a wall, {@code pipe_length} long along w. The elbow turns it
     * 90 degrees toward +u on a bend of {@code bend_radius} (at least the tube radius + 1) into an arm
     * {@code pipe_arm} long. Both ends are open.
     */
    private static void pipe(ShapeParams p, Set<Cell> out) {
        int r = p.size(), wall = p.getInt("wall"), length = p.getInt("pipe_length");
        boolean elbow = p.getInt("bend") == 1;
        int bend = Math.max(p.getInt("bend_radius"), r + 1), arm = p.getInt("pipe_arm");
        double outer = r + 0.5, inner = r + 0.5 - wall;
        int maxU = elbow ? bend + arm : 0, maxW = length + (elbow ? bend : 0);
        for (int u = -r - 1; u <= maxU + r + 1; u++)
            for (int v = -r - 1; v <= r + 1; v++)
                for (int w = 0; w <= maxW + r + 1; w++) {
                    double t;
                    if (w < length) {
                        t = Math.hypot(u, v);                                   // first leg, up the w axis
                    } else if (!elbow) {
                        continue;
                    } else if (u < bend) {
                        double ring = Math.hypot(u - bend, w - length) - bend;  // quarter turn around (bend, length)
                        t = Math.hypot(ring, v);
                    } else if (u < bend + arm) {
                        t = Math.hypot(v, w - length - bend);                   // arm, along +u
                    } else {
                        continue;
                    }
                    if (t < outer && t >= inner) out.add(new Cell(u, v, w));
                }
    }

    /** Archimedean spiral arms from the center out to the size, traced so each arm is unbroken. */
    private static void spiral(ShapeParams p, Set<Cell> out) {
        int r = p.size(), arms = p.getInt("arms"), height = p.getInt("height");
        double turns = p.get("turns"), reach = p.get("arm_width") / 2;
        Set<Cell> face = new HashSet<>();
        for (int k = 0; k < arms; k++) {
            // Small steps along the curve; stamp every block within half the arm width of it
            for (double t = 0; t <= r; t += 0.05) {
                double a = 2 * Math.PI * (turns * t / r + (double) k / arms);
                double cu = t * Math.cos(a), cv = t * Math.sin(a);
                for (int u = (int) Math.floor(cu - reach); u <= Math.ceil(cu + reach); u++)
                    for (int v = (int) Math.floor(cv - reach); v <= Math.ceil(cv + reach); v++)
                        if (Math.hypot(u - cu, v - cv) <= Math.max(reach, 0.5)) face.add(new Cell(u, v, 0));
            }
        }
        for (Cell c : face) for (int w = 0; w < height; w++) out.add(new Cell(c.x(), c.y(), w));
    }

    /** A polygon extruded {@code height} blocks; hollow keeps only its outline (open top and bottom unless {@code closedCaps}). */
    private static void extrudedPolygon(double[][] poly, int height, boolean hollow, boolean closedCaps, Set<Cell> out) {
        int reach = 1;
        for (double[] pt : poly) reach = Math.max(reach, (int) Math.ceil(Math.max(Math.abs(pt[0]), Math.abs(pt[1]))) + 1);
        Set<Cell> face = new HashSet<>();
        for (int u = -reach; u <= reach; u++)
            for (int v = -reach; v <= reach; v++)
                if (inPolygon(u, v, poly)) face.add(new Cell(u, v, 0));
        for (Cell c : face) {
            boolean interior = hollow && face.contains(new Cell(c.x() + 1, c.y(), 0)) && face.contains(new Cell(c.x() - 1, c.y(), 0))
                    && face.contains(new Cell(c.x(), c.y() + 1, 0)) && face.contains(new Cell(c.x(), c.y() - 1, 0));
            for (int w = 0; w < height; w++) {
                // The inside of a hollow prism stays empty except for the floor and ceiling of a closed one
                if (interior && !(closedCaps && (w == 0 || w == height - 1))) continue;
                out.add(new Cell(c.x(), c.y(), w));
            }
        }
    }

    // -------------------------------------------------------------------------
    // Geometry helpers
    // -------------------------------------------------------------------------

    /** Vertices of a regular polygon; {@code rotation} is a fraction of one side's angle. */
    static double[][] regularPolygon(int sides, double radius, double rotation) {
        double[][] pts = new double[sides][];
        for (int i = 0; i < sides; i++) {
            double a = 2 * Math.PI * (i + rotation) / sides - Math.PI / 2;
            // + 0.5 so edge blocks whose centers sit on the boundary are included
            pts[i] = new double[]{(radius + 0.5) * Math.cos(a), (radius + 0.5) * Math.sin(a)};
        }
        return pts;
    }

    private static double[][] star(ShapeParams p) {
        int points = p.getInt("points");
        double outer = p.size() + 0.5, inner = outer * p.get("inner_ratio");
        double[][] pts = new double[points * 2][];
        for (int i = 0; i < points * 2; i++) {
            double a = Math.PI * (i + 2 * p.get("rotation")) / points - Math.PI / 2;
            double r = i % 2 == 0 ? outer : inner;
            pts[i] = new double[]{r * Math.cos(a), r * Math.sin(a)};
        }
        return pts;
    }

    /** Even-odd ray cast against the block's center. */
    static boolean inPolygon(double x, double y, double[][] poly) {
        boolean inside = false;
        for (int i = 0, j = poly.length - 1; i < poly.length; j = i++) {
            double xi = poly[i][0], yi = poly[i][1], xj = poly[j][0], yj = poly[j][1];
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside;
        }
        return inside;
    }

    /**
     * Block letters from {@link PixelFont}: each pixel a scale x scale square, depth blocks thick, lines
     * split at '|' and each line centered. Bold widens every stroke by a pixel.
     */
    private static void text(ShapeParams p, Set<Cell> out) {
        int scale = p.getInt("scale"), depth = p.getInt("depth"), spacing = p.getInt("letter_spacing");
        boolean bold = p.getInt("bold") == 1;
        String[] lines = p.text().split("\\|", -1);
        int lineHeight = PixelFont.HEIGHT + 2;
        for (int line = 0; line < lines.length; line++) {
            String text = lines[line].length() > 64 ? lines[line].substring(0, 64) : lines[line];
            // Pixels of this line: (column, row from the bottom)
            List<int[]> pixels = new ArrayList<>();
            int cursor = 0;
            for (int i = 0; i < text.length(); i++) {
                char ch = text.charAt(i);
                if (ch == ' ') { cursor += PixelFont.SPACE + spacing; continue; }
                String[] rows = PixelFont.glyph(ch);
                for (int r = 0; r < rows.length; r++)
                    for (int col = 0; col < rows[r].length(); col++) {
                        if (rows[r].charAt(col) != '1') continue;
                        pixels.add(new int[]{cursor + col, PixelFont.HEIGHT - 1 - r});
                        if (bold) pixels.add(new int[]{cursor + col + 1, PixelFont.HEIGHT - 1 - r});
                    }
                cursor += rows[0].length() + (bold ? 1 : 0) + spacing;
            }
            int width = Math.max(0, cursor - spacing);
            int base = (lines.length - 1 - line) * lineHeight; // first line on top
            for (int[] px : pixels) {
                int u0 = (px[0] - width / 2) * scale, v0 = (px[1] + base) * scale;
                for (int du = 0; du < scale; du++)
                    for (int dv = 0; dv < scale; dv++)
                        for (int w = 0; w < depth; w++) out.add(new Cell(u0 + du, v0 + dv, w));
            }
        }
    }

    /** Shapes whose hollow form is a 3D shell; the others handle hollow themselves. */
    private static boolean shellIn3D(ShapeType type) {
        return type == ShapeType.TORUS || type == ShapeType.ELLIPSOID || type == ShapeType.CONE
                || type == ShapeType.PYRAMID || type == ShapeType.BOX || type == ShapeType.SPHERE
                || type == ShapeType.CYLINDER || type == ShapeType.WEDGE || type == ShapeType.CAPSULE
                || type == ShapeType.OCTAHEDRON || type == ShapeType.BEZIER_TUBE;
    }

    /** Keeps the cells with at least one empty face neighbor. */
    static Set<Cell> shell(Set<Cell> solid) {
        Set<Cell> out = new HashSet<>();
        for (Cell c : solid) {
            int x = c.x(), y = c.y(), z = c.z();
            if (!solid.contains(new Cell(x + 1, y, z)) || !solid.contains(new Cell(x - 1, y, z))
                    || !solid.contains(new Cell(x, y + 1, z)) || !solid.contains(new Cell(x, y - 1, z))
                    || !solid.contains(new Cell(x, y, z + 1)) || !solid.contains(new Cell(x, y, z - 1))) {
                out.add(c);
            }
        }
        return out;
    }

    /**
     * Maps local (u, v, w) cells to world offsets and anchors them: lowest block at y = 0, and
     * when the depth axis lies horizontally it is centered on the anchor.
     */
    static List<Cell> orient(Set<Cell> local, ShapeParams.Orientation orientation) {
        if (local.isEmpty()) return List.of();
        int minW = Integer.MAX_VALUE, maxW = Integer.MIN_VALUE;
        for (Cell c : local) {
            minW = Math.min(minW, c.z());
            maxW = Math.max(maxW, c.z());
        }
        int midW = Math.floorDiv(minW + maxW, 2);

        List<Cell> world = new ArrayList<>(local.size());
        for (Cell c : local) {
            int u = c.x(), v = c.y(), w = c.z();
            world.add(switch (orientation) {
                case FLAT -> new Cell(u, w, v);
                // Upright: the face plane stands up, v pointing up
                case UPRIGHT_NS -> new Cell(u, v, w - midW);
                case UPRIGHT_EW -> new Cell(w - midW, v, u);
            });
        }
        int minY = Integer.MAX_VALUE;
        for (Cell c : world) minY = Math.min(minY, c.y());

        List<Cell> anchored = new ArrayList<>(world.size());
        for (Cell c : world) anchored.add(new Cell(c.x(), c.y() - minY, c.z()));
        return anchored;
    }

    /**
     * Moves the finished shape so the chosen anchor point (see {@link ShapeType#ANCHOR}), shifted by the anchor
     * offsets, lands on the placement point. The default (base center, no offset) leaves it as it is.
     */
    static Map<Cell, Integer> moveAnchor(Map<Cell, Integer> cells, ShapeParams p) {
        int mode = p.getInt(ShapeType.ANCHOR);
        int ox = p.getInt(ShapeType.ANCHOR_X), oy = p.getInt(ShapeType.ANCHOR_Y), oz = p.getInt(ShapeType.ANCHOR_Z);
        if ((mode == 0 && ox == 0 && oy == 0 && oz == 0) || cells.isEmpty()) return cells;
        int[] lo = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] hi = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (Cell c : cells.keySet()) {
            int[] v = {c.x(), c.y(), c.z()};
            for (int a = 0; a < 3; a++) { lo[a] = Math.min(lo[a], v[a]); hi[a] = Math.max(hi[a], v[a]); }
        }
        // The anchor point in the shape's own frame (x and z are centered already, y = 0 is the base)
        int ax = 0, ay = 0, az = 0;
        switch (mode) {
            case 1 -> { ax = Math.floorDiv(lo[0] + hi[0], 2); ay = Math.floorDiv(lo[1] + hi[1], 2); az = Math.floorDiv(lo[2] + hi[2], 2); }
            case 2 -> { ax = Math.floorDiv(lo[0] + hi[0], 2); ay = hi[1]; az = Math.floorDiv(lo[2] + hi[2], 2); }
            case 3 -> { ax = lo[0]; ay = lo[1]; az = lo[2]; }
            default -> { }
        }
        int dx = -(ax + ox), dy = -(ay + oy), dz = -(az + oz);
        Map<Cell, Integer> moved = new HashMap<>(cells.size() * 2);
        for (Map.Entry<Cell, Integer> e : cells.entrySet()) {
            Cell c = e.getKey();
            moved.put(new Cell(c.x() + dx, c.y() + dy, c.z() + dz), e.getValue());
        }
        return moved;
    }

    // -------------------------------------------------------------------------
    // Basic solids
    // -------------------------------------------------------------------------

    /** Cuboid, 2 * size + 1 wide and 2 * length + 1 long. */
    private static void box(ShapeParams p, Set<Cell> out) {
        int rx = p.size(), rv = p.getInt("length"), height = p.getInt("height");
        for (int u = -rx; u <= rx; u++)
            for (int v = -rv; v <= rv; v++)
                for (int w = 0; w < height; w++) out.add(new Cell(u, v, w));
    }

    private static void sphere(ShapeParams p, Set<Cell> out) {
        int r = p.size();
        for (int u = -r; u <= r; u++)
            for (int v = -r; v <= r; v++)
                for (int w = -r; w <= r; w++)
                    if (Math.sqrt(u * u + v * v + w * w) < r + 0.5) out.add(new Cell(u, v, w));
    }

    private static void cylinder(ShapeParams p, Set<Cell> out) {
        int r = p.size(), height = p.getInt("height");
        for (int u = -r; u <= r; u++)
            for (int v = -r; v <= r; v++)
                if (Math.hypot(u, v) < r + 0.5)
                    for (int w = 0; w < height; w++) out.add(new Cell(u, v, w));
    }

    /** Ramp: every column is as tall as the slope from the full height on the -v side down to the +v side. */
    private static void wedge(ShapeParams p, Set<Cell> out) {
        int rx = p.size(), rv = p.getInt("length"), height = p.getInt("height");
        double span = 2.0 * rv + 1;
        for (int v = -rv; v <= rv; v++) {
            int columnHeight = Math.max(1, (int) Math.ceil(height * (1 - (v + rv) / span)));
            for (int u = -rx; u <= rx; u++)
                for (int w = 0; w < columnHeight; w++) out.add(new Cell(u, v, w));
        }
    }

    /** Cylinder with a half sphere on each end; {@code height} is the whole length. */
    private static void capsule(ShapeParams p, Set<Cell> out) {
        int r = p.size(), height = Math.max(p.getInt("height"), 1);
        int low = r, high = height - 1 - r; // the straight part is between these layers
        for (int u = -r; u <= r; u++)
            for (int v = -r; v <= r; v++)
                for (int w = 0; w < height; w++) {
                    int along = high >= low ? Math.max(low, Math.min(high, w)) : (low + high) / 2;
                    if (Math.sqrt(u * u + v * v + (w - along) * (w - along)) < r + 0.5) out.add(new Cell(u, v, w));
                }
    }

    /** Circle outline: blocks between the outer radius {@code size} and {@code ring_width} inside it, {@code height} tall. */
    private static void ring(ShapeParams p, Set<Cell> out) {
        int r = p.size(), width = p.getInt("ring_width"), height = p.getInt("height");
        for (int u = -r; u <= r; u++)
            for (int v = -r; v <= r; v++) {
                double d = Math.hypot(u, v);
                if (d < r + 0.5 && d >= r + 0.5 - width)
                    for (int w = 0; w < height; w++) out.add(new Cell(u, v, w));
            }
    }

    /** Ellipse of half-width {@code size} and half-length {@code radius_z}; outline keeps {@code wall} blocks inside the edge. */
    private static void ellipse(ShapeParams p, Set<Cell> out) {
        int a = p.size(), b = p.getInt("radius_z"), wall = p.getInt("wall"), height = p.getInt("height");
        boolean outline = p.getInt("ellipse_mode") == 1;
        double rx = a + 0.5, ry = b + 0.5, ix = rx - wall, iy = ry - wall;
        for (int u = -a; u <= a; u++)
            for (int v = -b; v <= b; v++) {
                if (!inEllipse(u, v, rx, ry)) continue;
                if (outline && ix > 0 && iy > 0 && inEllipse(u, v, ix, iy)) continue;
                for (int w = 0; w < height; w++) out.add(new Cell(u, v, w));
            }
    }

    /**
     * Round tube along a cubic Bezier from the origin to the end point, bent toward the two control points.
     * Balls of radius {@code size} are stamped along the curve at sub-block spacing, so the tube is solid.
     */
    private static void bezierTube(ShapeParams p, Set<Cell> out) {
        double[][] pt = {{0, 0, 0},
                {p.get("bz1_x"), p.get("bz1_y"), p.get("bz1_z")},
                {p.get("bz2_x"), p.get("bz2_y"), p.get("bz2_z")},
                {p.get("bz_end_x"), p.get("bz_end_y"), p.get("bz_end_z")}};
        double r = Math.max(0, p.size() - 0.5) + 0.5;
        double polygon = 0;
        for (int i = 0; i < 3; i++) polygon += Math.sqrt(Math.pow(pt[i + 1][0] - pt[i][0], 2) + Math.pow(pt[i + 1][1] - pt[i][1], 2) + Math.pow(pt[i + 1][2] - pt[i][2], 2));
        int steps = (int) Math.min(4000, Math.max(16, Math.ceil(polygon * 3)));
        int reach = (int) Math.ceil(r);
        for (int s = 0; s <= steps; s++) {
            double t = s / (double) steps, m = 1 - t;
            double[] c = new double[3];
            for (int a = 0; a < 3; a++)
                c[a] = m * m * m * pt[0][a] + 3 * m * m * t * pt[1][a] + 3 * m * t * t * pt[2][a] + t * t * t * pt[3][a];
            int cu = (int) Math.round(c[0]), cv = (int) Math.round(c[1]), cw = (int) Math.round(c[2]);
            for (int du = -reach; du <= reach; du++)
                for (int dv = -reach; dv <= reach; dv++)
                    for (int dw = -reach; dw <= reach; dw++) {
                        int u = cu + du, v = cv + dv, w = cw + dw;
                        double d2 = (u - c[0]) * (u - c[0]) + (v - c[1]) * (v - c[1]) + (w - c[2]) * (w - c[2]);
                        if (d2 < r * r) out.add(new Cell(u, v, w));
                    }
        }
    }

    /**
     * Formula shape (see {@link ShapeType#EQUATION}). Curve modes treat the text as a relation in x, y (block position
     * over {@code eq_scale}) and extrude it {@code height} blocks; surface modes read it as z = f(x, y).
     * Unparseable text builds nothing.
     */
    private static void equation(ShapeParams p, Set<Cell> out) {
        int mode = p.getInt("eq_mode");
        boolean volume = mode == 5;
        boolean surface = mode >= 3 && !volume;
        Expr.Parsed parsed;
        try {
            parsed = Expr.parse(p.text(), surface || volume);
        } catch (Expr.ParseException e) {
            return;
        }
        int rx = p.size(), rv = p.getInt("length"), height = p.getInt("height"), thick = p.getInt("thickness");
        double scale = p.get("eq_scale");
        if (volume) {
            equationVolume(parsed, rx, rv, height, thick, scale, out);
            return;
        }
        if (surface) {
            int[][] top = new int[2 * rx + 3][2 * rv + 3];
            boolean[][] ok = new boolean[2 * rx + 3][2 * rv + 3];
            for (int u = -rx - 1; u <= rx + 1; u++)
                for (int v = -rv - 1; v <= rv + 1; v++) {
                    double h = parsed.rhs().eval(u / scale, v / scale, 0) * scale;
                    if (Double.isNaN(h) || Double.isInfinite(h)) continue;
                    ok[u + rx + 1][v + rv + 1] = true;
                    top[u + rx + 1][v + rv + 1] = (int) Math.round(Math.max(-256, Math.min(256, h)));
                }
            int[][] around = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            for (int u = -rx; u <= rx; u++)
                for (int v = -rv; v <= rv; v++) {
                    if (!ok[u + rx + 1][v + rv + 1]) continue;
                    int tp = top[u + rx + 1][v + rv + 1];
                    // Solid fills down to the lowest point of the formula; surface is a shell thick blocks deep
                    int bottom = mode == 4 ? -256 : tp - thick + 1;
                    if (mode == 3) {
                        // Reach down to lower neighbours so steep slopes have no gaps
                        for (int[] d : around) {
                            int nu = u + d[0] + rx + 1, nv = v + d[1] + rv + 1;
                            if (ok[nu][nv]) bottom = Math.min(bottom, top[nu][nv] + 1);
                        }
                        bottom = Math.min(bottom, tp);
                    } else {
                        bottom = lowest(top, ok);
                    }
                    for (int w = bottom; w <= tp; w++) out.add(new Cell(u, v, w));
                }
            return;
        }
        double half = Math.max(0.5, thick / 2.0);
        for (int u = -rx; u <= rx; u++)
            for (int v = -rv; v <= rv; v++) {
                double g = parsed.diff().eval(u / scale, v / scale, 0);
                if (Double.isNaN(g)) continue;
                boolean in;
                if (mode == 1 && !parsed.relation().equals(">")) in = g <= 0;
                else if (mode == 2 || (mode == 1 && parsed.relation().equals(">"))) in = g >= 0;
                else if (parsed.relation().equals("<") && mode == 0) in = g <= 0;
                else if (parsed.relation().equals(">") && mode == 0) in = g >= 0;
                else {
                    // Distance to the curve in blocks: |g| over the slope of g measured in block steps
                    double gx = (parsed.diff().eval((u + 0.5) / scale, v / scale, 0) - parsed.diff().eval((u - 0.5) / scale, v / scale, 0));
                    double gy = (parsed.diff().eval(u / scale, (v + 0.5) / scale, 0) - parsed.diff().eval(u / scale, (v - 0.5) / scale, 0));
                    double slope = Math.hypot(gx, gy);
                    in = !Double.isNaN(slope) && (slope < 1e-12 ? Math.abs(g) < 1e-9 : Math.abs(g) / slope <= half);
                }
                if (in) for (int w = 0; w < height; w++) out.add(new Cell(u, v, w));
            }
    }

    /**
     * Volume mode: {@code f(x, y, z)} over a box of half-extents (size, length, height). {@code <} / {@code >} fill that
     * side of the relation; {@code =} (or no relation) keeps a shell about {@code thick} blocks thick around the surface.
     */
    private static void equationVolume(Expr.Parsed parsed, int rx, int rv, int rz, int thick, double scale, Set<Cell> out) {
        Expr.Fn f = parsed.diff();
        String rel = parsed.relation();
        double half = Math.max(0.6, thick / 2.0);
        for (int u = -rx; u <= rx; u++)
            for (int v = -rv; v <= rv; v++)
                for (int w = -rz; w <= rz; w++) {
                    double x = u / scale, y = v / scale, z = w / scale;
                    double g = f.eval(x, y, z);
                    if (Double.isNaN(g)) continue;
                    boolean in;
                    if (rel.equals("<")) in = g <= 0;
                    else if (rel.equals(">")) in = g >= 0;
                    else {
                        // Distance to the surface in blocks: |g| over the gradient measured in block steps
                        double gx = f.eval((u + 0.5) / scale, y, z) - f.eval((u - 0.5) / scale, y, z);
                        double gy = f.eval(x, (v + 0.5) / scale, z) - f.eval(x, (v - 0.5) / scale, z);
                        double gz = f.eval(x, y, (w + 0.5) / scale) - f.eval(x, y, (w - 0.5) / scale);
                        double slope = Math.sqrt(gx * gx + gy * gy + gz * gz);
                        in = !Double.isNaN(slope) && (slope < 1e-12 ? Math.abs(g) < 1e-9 : Math.abs(g) / slope <= half);
                    }
                    if (in) out.add(new Cell(u, v, w));
                }
    }

    /**
     * Floating crescent blades spaced around a ring (see {@link ShapeType#SHARD_RING}). Each shard gets its own random
     * size, yaw, tilt and position from the seed; a shard is the part of a stretched disc outside a shifted disc,
     * thick in the middle and thin at the horns.
     */
    private static void shardRing(ShapeParams p, Set<Cell> out) {
        int count = p.getInt("shards");
        double ringR = p.size(), baseSize = p.getInt("shard_size"), thick = p.getInt("shard_thickness");
        double curl = p.get("curl"), jitter = p.get("size_jitter");
        double tilt = Math.toRadians(p.get("tilt")), swirl = Math.toRadians(p.get("swirl"));
        double scatter = p.getInt("scatter"), lift = p.getInt("lift");
        long seed = p.getInt(ShapeModifiers.SEED);
        final double stretch = 1.9;
        for (int i = 0; i < count; i++) {
            java.util.Random rng = new java.util.Random(seed * 1_000_003L + i * 7_919L + 17);
            double ang = 2 * Math.PI * (i + (rng.nextDouble() - 0.5) * 0.6) / count;
            double rad = ringR + (rng.nextDouble() * 2 - 1) * scatter;
            double cx = rad * Math.cos(ang), cy = rad * Math.sin(ang), cz = (rng.nextDouble() * 2 - 1) * lift;
            double s = Math.max(2, baseSize * (1 + (rng.nextDouble() * 2 - 1) * jitter));
            double yaw = ang + Math.PI / 2 + swirl + (rng.nextDouble() - 0.5) * 0.5;
            double pitch = tilt * (rng.nextDouble() * 2 - 1);
            double roll = tilt * 0.6 * (rng.nextDouble() * 2 - 1);
            double flip = rng.nextBoolean() ? 1 : -1;
            // Local axes (a along the blade, b across, n normal) in world coordinates: R = Rz(yaw) Ry(pitch) Rx(roll)
            double cyw = Math.cos(yaw), syw = Math.sin(yaw), cp = Math.cos(pitch), sp = Math.sin(pitch);
            double cr = Math.cos(roll), sr = Math.sin(roll);
            double[] ax = {cyw * cp, syw * cp, -sp};
            double[] ay = {cyw * sp * sr - syw * cr, syw * sp * sr + cyw * cr, cp * sr};
            double[] az = {cyw * sp * cr + syw * sr, syw * sp * cr - cyw * sr, cp * cr};
            // A cut disc bigger than the outer one makes the horns sharp; centre thickness stays curl * s
            double cutR = s * 1.45, cut = curl * s + cutR - s;
            Set<Cell> shard = new HashSet<>();
            int reach = (int) Math.ceil(s * stretch) + 2;
            int ox = (int) Math.round(cx), oy = (int) Math.round(cy), oz = (int) Math.round(cz);
            for (int dx = -reach; dx <= reach; dx++)
                for (int dy = -reach; dy <= reach; dy++)
                    for (int dz = -reach; dz <= reach; dz++) {
                        double px = ox + dx - cx, py = oy + dy - cy, pz = oz + dz - cz;
                        double a = (px * ax[0] + py * ax[1] + pz * ax[2]) / stretch;
                        double b = flip * (px * ay[0] + py * ay[1] + pz * ay[2]);
                        double n = px * az[0] + py * az[1] + pz * az[2];
                        double inner = s - Math.hypot(a, b);
                        double outer = Math.hypot(a, b - cut) - cutR;
                        double depth = Math.min(inner, outer);
                        if (depth < 0) continue;
                        double half = Math.max(0.9, thick * 0.5 * Math.min(1, depth / Math.max(1, curl * s * 0.5)));
                        if (Math.abs(n) <= half) shard.add(new Cell(ox + dx, oy + dy, oz + dz));
                    }
            // Drop stray single blocks where a thin tip aliased apart
            for (Cell c : shard) {
                int nb = 0;
                for (int[] d : new int[][]{{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}})
                    if (shard.contains(new Cell(c.x() + d[0], c.y() + d[1], c.z() + d[2]))) nb++;
                if (nb >= 2) out.add(c);
            }
        }
    }

    private static int lowest(int[][] top, boolean[][] ok) {
        int low = Integer.MAX_VALUE;
        for (int i = 0; i < top.length; i++)
            for (int j = 0; j < top[i].length; j++) if (ok[i][j]) low = Math.min(low, top[i][j]);
        return low == Integer.MAX_VALUE ? 0 : low;
    }

    /** Concave quarter round: full height against the -v end, easing down to one block at the +v end. */
    private static void quarterPipe(ShapeParams p, Set<Cell> out) {
        int rx = p.size(), rv = p.getInt("length"), height = p.getInt("height");
        double span = Math.max(1, 2.0 * rv);
        for (int v = -rv; v <= rv; v++) {
            double x = (v + rv) / span; // 0 at the wall (full height), 1 at the flat end
            double rise = 1 - Math.sqrt(Math.max(0, 1 - (1 - x) * (1 - x)));
            int columnHeight = Math.max(1, (int) Math.ceil(height * rise - 1e-9));
            for (int u = -rx; u <= rx; u++)
                for (int w = 0; w < columnHeight; w++) out.add(new Cell(u, v, w));
        }
    }

    /** Two pyramids base to base: every block within {@code size} steps (taxicab) of the middle. */
    private static void octahedron(ShapeParams p, Set<Cell> out) {
        int r = p.size();
        for (int u = -r; u <= r; u++)
            for (int v = -r; v <= r; v++)
                for (int w = -r; w <= r; w++)
                    if (Math.abs(u) + Math.abs(v) + Math.abs(w) <= r) out.add(new Cell(u, v, w));
    }

    /**
     * Truncated cone (sides = 0) or pyramid: the radius shrinks from {@code size} at the bottom layer to
     * {@code size * top_ratio} at the top one. Hollow keeps a wall of {@code wall} blocks, the top of every step,
     * and a floor and ceiling when the caps are closed.
     */
    private static void frustum(ShapeParams p, Set<Cell> out) {
        int r = p.size(), height = p.getInt("height"), sides = p.getInt("sides"), wall = p.getInt("wall");
        double ratio = p.get("top_ratio");
        boolean hollow = p.hollow(), closed = p.getInt("caps") == 1;
        for (int w = 0; w < height; w++) {
            double radius = frustumRadius(r, ratio, w, height);
            double[][] poly = sides >= 3 ? regularPolygon(sides, radius, 0) : null;
            double[][] inner = sides >= 3 && radius - wall >= 0 ? regularPolygon(sides, radius - wall, 0) : null;
            double aboveRadius = w < height - 1 ? frustumRadius(r, ratio, w + 1, height) : -1;
            double[][] above = sides >= 3 && w < height - 1 ? regularPolygon(sides, aboveRadius, 0) : null;
            boolean cap = closed && (w == 0 || w == height - 1);
            for (int u = -r - 1; u <= r + 1; u++)
                for (int v = -r - 1; v <= r + 1; v++) {
                    if (!inFrustumLayer(u, v, poly, radius)) continue;
                    if (hollow && !cap) {
                        boolean ring = poly != null ? inner == null || !inPolygon(u, v, inner)
                                : Math.hypot(u, v) >= radius + 0.5 - wall;
                        // The top of a step stays covered; the very top layer is the (open) cap
                        boolean stepTop = w < height - 1 && !inFrustumLayer(u, v, above, aboveRadius);
                        if (!ring && !stepTop) continue;
                    }
                    out.add(new Cell(u, v, w));
                }
        }
    }

    private static double frustumRadius(int r, double ratio, int w, int height) {
        return r * (1 - (1 - ratio) * (height <= 1 ? 0 : w / (double) (height - 1)));
    }

    private static boolean inFrustumLayer(int u, int v, double[][] poly, double radius) {
        return poly != null ? inPolygon(u, v, poly) : Math.hypot(u, v) < radius + 0.5;
    }

    /**
     * Roof shell: a surface over |u| &lt;= size (+ overhang), |v| &lt;= length (+ overhang), {@code thickness}
     * blocks deep. Style 0 gable (ridge along v), 1 hip, 2 shed (high on -u), 3 gambrel. The eave sits at w = 0.
     * Closed gable ends fill the end walls under the roof (gable, shed, gambrel).
     */
    private static void roof(ShapeParams p, Set<Cell> out) {
        int a = p.size(), len = p.getInt("length"), oh = p.getInt("overhang"), t = p.getInt("thickness");
        int style = p.getInt("roof_style");
        boolean closedEnds = p.getInt("gable_ends") == 1 && style != 1;
        int ru = a + oh, rv = len + oh;
        int[][] top = new int[2 * ru + 3][2 * rv + 3]; // one extra ring so neighbours are always defined
        for (int u = -ru - 1; u <= ru + 1; u++)
            for (int v = -rv - 1; v <= rv + 1; v++) {
                int cu = Math.max(-ru, Math.min(ru, u)), cv = Math.max(-rv, Math.min(rv, v));
                int cell = (int) Math.ceil(roofHeight(p, style, a, len, cu, cv) - 1e-9) - 1;
                if (Math.abs(cu) <= a && Math.abs(cv) <= len) cell = Math.max(0, cell);
                top[u + ru + 1][v + rv + 1] = cell;
            }
        int[][] around = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int u = -ru; u <= ru; u++)
            for (int v = -rv; v <= rv; v++) {
                int tp = top[u + ru + 1][v + rv + 1];
                int bottom = tp - t + 1;
                // Reach down to the lower neighbours so a steep slope has no gaps
                for (int[] d : around) bottom = Math.min(bottom, top[u + d[0] + ru + 1][v + d[1] + rv + 1] + 1);
                for (int w = Math.min(bottom, tp); w <= tp; w++) out.add(new Cell(u, v, w));
                if (closedEnds && Math.abs(u) <= a && Math.abs(v) <= len && len - Math.abs(v) < t)
                    for (int w = 0; w <= tp; w++) out.add(new Cell(u, v, w));
            }
    }

    /** Roof surface height above the eave line at (u, v); negative past the eave (overhang). */
    private static double roofHeight(ShapeParams p, int style, int a, int len, int u, int v) {
        double pitch = p.get("pitch"), run = a + 0.5;
        double side = run - Math.abs(u); // distance in from the eave
        switch (style) {
            case 1 -> {
                double endIn = len + 0.5 - Math.abs(v);
                int ridge = p.getInt("ridge_length");
                if (ridge <= 0) return pitch * Math.min(side, endIn);
                // Ridge as long as asked: the end slopes rise from the end of the building to the ridge's end
                double rh = Math.min(ridge / 2.0, len), ridgeHeight = pitch * run;
                double end = Math.abs(v) <= rh ? ridgeHeight : ridgeHeight * endIn / (len + 0.5 - rh);
                return Math.min(pitch * side, end);
            }
            case 2 -> { return pitch * (run - u); } // high on the -u side
            case 3 -> {
                // Steep lower slope over the outer 40% of the run (75% of the rise), shallow slope above it
                double ridgeHeight = pitch * run, bend = 0.4 * run;
                return side <= bend ? ridgeHeight * 0.75 * side / bend
                        : ridgeHeight * (0.75 + 0.25 * (side - bend) / (run - bend));
            }
            default -> { return pitch * side; }
        }
    }

    /** Hanging cable / catenary spanning [-size, +size] along u, sagging {@code sag} blocks in the middle. */
    private static void catenary(ShapeParams p, Set<Cell> out) {
        int half = Math.max(1, p.size());
        int sag = p.getInt("sag");
        int thick = Math.max(1, p.getInt("thickness"));
        int endDrop = p.getInt("end_drop");
        double rad = (thick - 1) * 0.5;
        int steps = Math.max(half * 8, 32);
        for (int i = 0; i <= steps; i++) {
            double t = -1.0 + 2.0 * i / steps; // -1..1
            double cu = t * half;
            double cv = sag * t * t + endDrop * (t + 1.0) * 0.5;
            int u0 = (int) Math.floor(cu - rad), u1 = (int) Math.ceil(cu + rad);
            int v0 = (int) Math.floor(cv - rad), v1 = (int) Math.ceil(cv + rad);
            int w0 = (int) Math.floor(-rad), w1 = (int) Math.ceil(rad);
            for (int u = u0; u <= u1; u++)
                for (int v = v0; v <= v1; v++)
                    for (int w = w0; w <= w1; w++)
                        if (Math.sqrt((u - cu) * (u - cu) + (v - cv) * (v - cv) + w * w) <= rad + 0.55) {
                            out.add(new Cell(u, v, w));
                        }
        }
    }

    /** Whether a cell is inside the size limit: a span of at most maxAxis blocks, centered on the anchor. */
    public static boolean within(Cell c, int maxAxis) {
        int half = (maxAxis - 1) / 2;
        return Math.abs(c.x()) <= half && c.y() >= -half && c.y() < maxAxis && Math.abs(c.z()) <= half;
    }

    /** Drops cells outside the size limit (a span of at most maxAxis blocks, centered on the anchor) and sorts bottom up. */
    private static LinkedHashMap<Cell, Integer> clip(Map<Cell, Integer> cells, int maxAxis) {
        List<Cell> kept = new ArrayList<>(cells.size());
        for (Cell c : cells.keySet()) {
            if (within(c, maxAxis)) kept.add(c);
        }
        kept.sort(Comparator.comparingInt(Cell::y).thenComparingInt(Cell::z).thenComparingInt(Cell::x));
        LinkedHashMap<Cell, Integer> out = new LinkedHashMap<>(kept.size() * 2);
        for (Cell c : kept) out.put(c, cells.get(c));
        return out;
    }
}
