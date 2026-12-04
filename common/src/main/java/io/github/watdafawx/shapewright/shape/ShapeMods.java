package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The modifier stack (Blender style): an ordered list of modifiers on a shape, each switchable and repeatable, run on
 * the finished shape after the built-in deform sliders ({@link ShapeModifiers}). A port of the web editor's
 * web/src/gen/mods.ts with the same kinds, parameter keys, defaults, clamps and work limits: a modifier whose output or
 * work would be too big is skipped (the shape goes on without it), exactly where the web editor skips it.
 */
public final class ShapeMods {

    public static final int MAX_MODS = 8;
    /** Largest bounding volume (voxels) a modifier may produce. */
    public static final double MOD_MAX_VOXELS = 1 << 26;
    /** Most cell writes / scans one modifier may do. */
    public static final double MOD_OP_BUDGET = 1 << 28;
    /** Most cell writes / scans one modifier stack may do in total. */
    public static final double MOD_STACK_BUDGET = 1 << 29;

    private ShapeMods() {}

    /** One parameter of a modifier kind. */
    public record Spec(String key, double defaultValue, double min, double max, boolean integer) {
        /** The web's clampTo: non-finite values take the default, integers round, others keep 4 decimals. */
        public double clamp(double x) {
            double c = Math.min(max, Math.max(min, Double.isFinite(x) ? x : defaultValue));
            return integer ? (double) Math.round(c) : Math.round(c * 10000) / 10000.0;
        }
    }

    private static Spec i(String key, double def, double min, double max) { return new Spec(key, def, min, max, true); }
    private static Spec f(String key, double def, double min, double max) { return new Spec(key, def, min, max, false); }

    /** Modifier kinds, by their web id. Sent over the network by ordinal: only append. */
    public enum Kind {
        MIRROR("mirror", i("x", 1, 0, 1), i("y", 0, 0, 1), i("z", 0, 0, 1), i("mode", 0, 0, 1)),
        ARRAY("array", i("count", 3, 1, 32), i("dx", 6, -128, 128), i("dy", 0, -128, 128), i("dz", 0, -128, 128)),
        RADIAL("radial", i("count", 6, 2, 32), i("radius", 8, 0, 128), i("axis", 1, 0, 2)),
        EXTRUDE("extrude", i("axis", 1, 0, 2), i("side", 0, 0, 2), i("length", 4, 1, 64), i("depth", 1, 1, 16), f("taper", 0, 0, 1)),
        HOLLOW("hollow", i("thickness", 1, 1, 8)),
        SMOOTH("smooth", i("passes", 1, 1, 4)),
        STRETCH("stretch", f("x", 1, 0.1, 4), f("y", 1, 0.1, 4), f("z", 1, 0.1, 4)),
        TAPER("taper", f("amount", 0.5, -3, 0.95), i("axis", 0, 0, 3), i("origin", 0, 0, 2)),
        TWIST("twist", f("degrees", 90, -720, 720), i("axis", 0, 0, 3), i("origin", 0, 0, 2)),
        BEND("bend", f("degrees", 45, -180, 180), i("axis", 0, 0, 3), i("origin", 0, 0, 2)),
        SHEAR("shear", f("amount", 4, -64, 64), i("axis", 0, 0, 3), i("origin", 0, 0, 2)),
        WAVE("wave", f("amount", 3, -32, 32), f("length", 12, 2, 128), i("axis", 0, 0, 3), i("origin", 0, 0, 2)),
        GROW("grow", i("amount", 1, -8, 8)),
        NOISE("noise", i("amount", 1, 0, 8), i("seed", 0, 0, 9999)),
        DECIMATE("decimate", i("percent", 20, 0, 95), i("seed", 0, 0, 9999));

        public final String id;
        public final List<Spec> params;

        Kind(String id, Spec... params) {
            this.id = id;
            this.params = List.of(params);
        }

        /** The kind with this web id, or null. */
        public static Kind byId(String id) {
            for (Kind k : values()) if (k.id.equals(id)) return k;
            return null;
        }

        public String getNameKey() {
            return "shapewright.shape.mod." + id;
        }
    }

    /**
     * One entry of a modifier stack. Values are clamped and completed on creation (missing keys take the default,
     * unknown keys are dropped), in the kind's parameter order.
     */
    public record Modifier(Kind kind, boolean on, Map<String, Double> values) {
        public Modifier {
            if (kind == null) throw new IllegalArgumentException("modifier kind");
            Map<String, Double> clean = new LinkedHashMap<>();
            for (Spec s : kind.params) {
                Double v = values == null ? null : values.get(s.key());
                clean.put(s.key(), s.clamp(v == null ? s.defaultValue() : v));
            }
            values = Collections.unmodifiableMap(clean);
        }

        public static Modifier defaults(Kind kind) {
            return new Modifier(kind, true, Map.of());
        }

        public double get(String key) {
            Double v = values.get(key);
            return v == null ? 0 : v;
        }

        public int getInt(String key) {
            return (int) Math.round(get(key));
        }

        public Modifier withOn(boolean on) { return new Modifier(kind, on, values); }

        public Modifier with(String key, double value) {
            Map<String, Double> copy = new HashMap<>(values);
            copy.put(key, value);
            return new Modifier(kind, on, copy);
        }
    }

    /** At most {@link #MAX_MODS} modifiers, nulls dropped (unknown kinds are dropped when read). */
    public static List<Modifier> normalize(List<Modifier> list) {
        if (list == null || list.isEmpty()) return List.of();
        List<Modifier> out = new ArrayList<>();
        for (Modifier m : list) {
            if (out.size() >= MAX_MODS) break;
            if (m != null) out.add(m);
        }
        return List.copyOf(out);
    }

    /** A modifier that was skipped because its output or work would be too big. */
    public record Skip(int index, Kind kind, String reason) {}

    /** Thrown when a modifier would go over a limit (the web's ModLimit and RangeError). */
    static final class Limit extends RuntimeException {
        Limit(String message) {
            super(message, null, false, false);
        }
    }

    private static final class Budget {
        double used;

        void charge(double work, String what) {
            if (work > MOD_OP_BUDGET) throw new Limit(what + ": too much work (" + Math.round(work / 1e6) + "M cells)");
            if (used + work > MOD_STACK_BUDGET) throw new Limit("the modifier stack as a whole is too heavy");
            used += work;
        }
    }

    private static void needVoxels(double n, String what) {
        if (!(n <= MOD_MAX_VOXELS)) {
            throw new Limit(what + ": the result would cover " + Math.round(n / 1e6) + "M blocks (limit "
                    + Math.round(MOD_MAX_VOXELS / 1e6) + "M)");
        }
    }

    private static double volume(int[] lo, int[] hi) {
        return (double) (hi[0] - lo[0] + 1) * (hi[1] - lo[1] + 1) * (hi[2] - lo[2] + 1);
    }

    // -- public entry points --------------------------------------------------------------------------------------

    /** The result of a stack: the cells and the modifiers it had to skip. */
    public record Result(List<Cell> cells, List<Skip> skipped) {}

    /**
     * Runs the enabled modifiers in order on the cells. {@code p} is the shape the stack belongs to (the main shape for
     * a group's stack): the deform kinds read its values and orientation.
     */
    public static Result apply(List<Cell> cells, ShapeParams p, List<Modifier> mods) {
        if (mods == null || mods.isEmpty() || cells.isEmpty()) return new Result(cells, List.of());
        List<Skip> skipped = new ArrayList<>();
        VoxelGrid g = apply(VoxelGrid.fromCells(cells), p, mods, skipped);
        return new Result(g.toCells(), skipped);
    }

    /**
     * {@link #apply} on cells held in the box lo..hi (inclusive, must hold every cell): the size checks see that box,
     * like the web editor's group grid.
     */
    static List<Cell> applyInBox(java.util.Collection<Cell> cells, int[] lo, int[] hi, ShapeParams p, List<Modifier> mods,
                                 List<Skip> skipped) {
        VoxelGrid g = VoxelGrid.box(lo, hi);
        for (Cell c : cells) g.set(c.x(), c.y(), c.z(), 1);
        return apply(g, p, mods, skipped).toCells();
    }

    /** The modifiers this stack would skip on these cells. */
    public static List<Skip> skipped(List<Cell> cells, ShapeParams p, List<Modifier> mods) {
        return apply(cells, p, mods).skipped();
    }

    static VoxelGrid apply(VoxelGrid g, ShapeParams p, List<Modifier> mods, List<Skip> skipped) {
        if (mods == null || mods.isEmpty()) return g;
        VoxelGrid cur = g;
        Budget budget = new Budget();
        for (int index = 0; index < mods.size(); index++) {
            Modifier m = mods.get(index);
            if (!m.on()) continue;
            if (cur.tight() == null) break;
            try {
                cur = switch (m.kind()) {
                    case EXTRUDE -> extrude(cur, m, budget);
                    case MIRROR -> mirror(cur, m, budget);
                    case ARRAY -> array(cur, m, budget);
                    case RADIAL -> radial(cur, m, budget);
                    case HOLLOW -> {
                        needVoxels(cur.length() + 2.0 * (cur.sx + cur.sy + cur.sz) * 4, "Hollow");
                        budget.charge((double) cur.length() * (m.get("thickness") + 2), "Hollow");
                        yield hollow(cur, m);
                    }
                    case SMOOTH -> {
                        int passes = m.getInt("passes");
                        needVoxels((double) (cur.sx + 2 * passes) * (cur.sy + 2 * passes) * (cur.sz + 2 * passes), "Smooth");
                        budget.charge((double) cur.length() * passes * 8, "Smooth");
                        yield smooth(cur, m);
                    }
                    case STRETCH -> {
                        int[][] tb = cur.tight();
                        double[] f = {m.get("x"), m.get("y"), m.get("z")};
                        double vol = 1;
                        for (int a = 0; a < 3; a++) vol *= Math.max(1, Math.round((tb[1][a] - tb[0][a] + 1) * f[a]));
                        needVoxels(vol, "Stretch");
                        budget.charge(vol, "Stretch");
                        yield stretch(cur, m);
                    }
                    default -> {
                        budget.charge(cur.length() * 2.0, m.kind().id);
                        yield deformKind(cur, m, p);
                    }
                };
            } catch (Limit e) {
                if (skipped != null) skipped.add(new Skip(index, m.kind(), e.getMessage()));
            }
        }
        return cur;
    }

    /**
     * The cells plus their reflection across each given plane (x, then y, then z; value = twice the plane position: a
     * cell c goes to value - 1 - c). A reflection over the size or work limit is left out, with the later ones.
     */
    public static Set<Cell> reflectPlanes(java.util.Collection<Cell> cells, ShapeParams.Mirror mirror) {
        if (mirror == null || mirror.isEmpty() || cells.isEmpty()) return new HashSet<>(cells);
        VoxelGrid cur = VoxelGrid.fromCells(cells);
        Budget budget = new Budget();
        try {
            for (int axis = 0; axis < 3; axis++) {
                Integer t = mirror.get(axis);
                if (t == null) continue;
                int sum = t - 1;
                VoxelGrid next = reflectAxis(cur, axis, (lo, hi) -> sum, budget, "Mirror");
                if (next != null) cur = next;
            }
        } catch (Limit e) {
            // keep the reflections made so far
        }
        return new HashSet<>(cur.toCells());
    }

    /**
     * {@link #reflectPlanes} keeping labels: a reflected cell takes the label of the cell it mirrors (a cell already
     * there keeps its own).
     */
    static Map<Cell, Integer> reflectPlanesLabeled(Map<Cell, Integer> cells, ShapeParams.Mirror mirror) {
        if (mirror == null || mirror.isEmpty() || cells.isEmpty()) return cells;
        Set<Cell> all = reflectPlanes(cells.keySet(), mirror);
        if (all.size() == cells.size()) return cells;
        Map<Cell, Integer> cur = new HashMap<>(cells);
        for (int axis = 0; axis < 3; axis++) {
            Integer t = mirror.get(axis);
            if (t == null) continue;
            Map<Cell, Integer> next = new HashMap<>(cur);
            for (Map.Entry<Cell, Integer> e : cur.entrySet()) {
                Cell c = e.getKey();
                Cell r = switch (axis) {
                    case 0 -> new Cell(t - 1 - c.x(), c.y(), c.z());
                    case 1 -> new Cell(c.x(), t - 1 - c.y(), c.z());
                    default -> new Cell(c.x(), c.y(), t - 1 - c.z());
                };
                if (all.contains(r)) next.putIfAbsent(r, e.getValue());
            }
            cur = next;
        }
        cur.keySet().retainAll(all);
        return cur;
    }

    // -- grid helpers --------------------------------------------------------------------------------------------

    /** Value 1 in {@code src}'s cells moved by (dx,dy,dz), painted into {@code out}. */
    private static void paintShifted(VoxelGrid out, VoxelGrid src, int dx, int dy, int dz) {
        int ox = src.x0 + dx - out.x0, oy = src.y0 + dy - out.y0, oz = src.z0 + dz - out.z0;
        for (int j = 0; j < src.sy; j++)
            for (int k = 0; k < src.sz; k++) {
                int row = (j * src.sz + k) * src.sx, to = ((j + oy) * out.sz + (k + oz)) * out.sx + ox;
                for (int i = 0; i < src.sx; i++) if (src.d[row + i] != 0) out.d[to + i] = 1;
            }
    }

    private interface Sum {
        int of(int lo, int hi);
    }

    /** {@code g} plus its reflection across one axis, c -> sum - c. Null when {@code g} is empty. */
    private static VoxelGrid reflectAxis(VoxelGrid g, int axis, Sum sum, Budget budget, String what) {
        int[][] b = g.tight();
        if (b == null) return null;
        int s = sum.of(b[0][axis], b[1][axis]);
        int[] lo = b[0].clone(), hi = b[1].clone();
        lo[axis] = Math.min(b[0][axis], s - b[1][axis]);
        hi[axis] = Math.max(b[1][axis], s - b[0][axis]);
        needVoxels(volume(lo, hi), what);
        budget.charge(g.length() * 2.0, what);
        VoxelGrid out = VoxelGrid.box(lo, hi);
        paintShifted(out, g, 0, 0, 0);
        int[] c = new int[3];
        for (int j = 0; j < g.sy; j++)
            for (int k = 0; k < g.sz; k++)
                for (int i = 0; i < g.sx; i++) {
                    if (g.d[(j * g.sz + k) * g.sx + i] == 0) continue;
                    c[0] = g.x0 + i;
                    c[1] = g.y0 + j;
                    c[2] = g.z0 + k;
                    c[axis] = s - c[axis];
                    out.set(c[0], c[1], c[2], 1);
                }
        return out;
    }

    private static VoxelGrid mirror(VoxelGrid g, Modifier m, Budget budget) {
        VoxelGrid cur = g;
        boolean symmetric = m.getInt("mode") == 1;
        String[] keys = {"x", "y", "z"};
        for (int axis = 0; axis < 3; axis++) {
            if (m.get(keys[axis]) == 0) continue;
            VoxelGrid next = reflectAxis(cur, axis, (lo, hi) -> symmetric ? lo + hi : 2 * lo - 1, budget, "Mirror");
            if (next == null) return cur;
            cur = next;
        }
        return cur;
    }

    private static VoxelGrid array(VoxelGrid g, Modifier m, Budget budget) {
        int count = m.getInt("count");
        int[] d = {m.getInt("dx"), m.getInt("dy"), m.getInt("dz")};
        if (count <= 1 || (d[0] == 0 && d[1] == 0 && d[2] == 0)) return g;
        int[][] b = g.tight();
        if (b == null) return g;
        int last = count - 1;
        int[] lo = new int[3], hi = new int[3];
        for (int a = 0; a < 3; a++) {
            lo[a] = b[0][a] + Math.min(0, d[a] * last);
            hi[a] = b[1][a] + Math.max(0, d[a] * last);
        }
        needVoxels(volume(lo, hi), "Array");
        // every copy is painted into one grid; the cost is one pass over the source per copy
        budget.charge((double) g.count() * count, "Array");
        VoxelGrid out = VoxelGrid.box(lo, hi);
        for (int n = 0; n < count; n++) paintShifted(out, g, d[0] * n, d[1] * n, d[2] * n);
        return out;
    }

    private static VoxelGrid radial(VoxelGrid g, Modifier m, Budget budget) {
        if (g.tight() == null) return g;
        int count = m.getInt("count");
        budget.charge((double) g.count() * count, "Radial array");
        needVoxels((double) g.length() * Math.min(count, 8), "Radial array");
        int axis = m.getInt("axis");
        double[] pivot = g.center();
        int a = (axis + 1) % 3;
        VoxelGrid moved = g.copy();
        int[] shift = new int[3];
        shift[a] = m.getInt("radius");
        moved.translate(shift[0], shift[1], shift[2]);
        return repeatAround(moved, count, axis, pivot);
    }

    /**
     * The cells plus {@code count - 1} copies turned evenly around the axis through the pivot, found by inverse
     * mapping (web transform.ts repeatAround; the same cells as {@link ShapeGenerator#repeatAround}).
     */
    static VoxelGrid repeatAround(VoxelGrid g, int count, int axis, double[] pivot) {
        if (count <= 1) return g;
        int[][] tb = g.tight();
        if (tb == null) return g;
        int a = (axis + 1) % 3, b = (axis + 2) % 3;
        double pa = pivot[a], pb = pivot[b];
        // Everything stays within R of the axis, so one region fits the original and every copy
        double r = 0;
        for (int corner = 0; corner < 4; corner++) {
            double da = ((corner & 1) != 0 ? tb[1][a] : tb[0][a]) - pa, db = ((corner & 2) != 0 ? tb[1][b] : tb[0][b]) - pb;
            r = Math.max(r, Math.sqrt(da * da + db * db));
        }
        r = Math.ceil(r) + 3;
        int[] lo = new int[3], hi = new int[3];
        lo[axis] = tb[0][axis];
        hi[axis] = tb[1][axis];
        lo[a] = (int) Math.floor(pa - r);
        hi[a] = (int) Math.ceil(pa + r);
        lo[b] = (int) Math.floor(pb - r);
        hi[b] = (int) Math.ceil(pb + r);
        VoxelGrid out = VoxelGrid.box(lo, hi);
        VoxelGrid marks = VoxelGrid.box(lo, hi);
        byte[] od = out.d, md = marks.d;
        int sx = out.sx, sz = out.sz, sy = out.sy;

        for (int j = 0; j < g.sy; j++)
            for (int k = 0; k < g.sz; k++) {
                int row = (j * g.sz + k) * g.sx;
                for (int i = 0; i < g.sx; i++) if (g.d[row + i] != 0) od[out.index(g.x0 + i, g.y0 + j, g.z0 + k)] = 1;
            }

        int[] v = new int[3], t = new int[3];
        for (int kk = 1; kk < count; kk++) {
            double angle = Math.toRadians(360.0 * kk / count);
            double cos = Math.cos(angle), sin = Math.sin(angle);
            if (Math.abs(cos) < 1e-9) cos = 0;
            if (Math.abs(sin) < 1e-9) sin = 0;
            java.util.Arrays.fill(md, (byte) 0);
            for (int j = 0; j < g.sy; j++)
                for (int k = 0; k < g.sz; k++) {
                    int row = (j * g.sz + k) * g.sx;
                    for (int i = 0; i < g.sx; i++) {
                        if (g.d[row + i] == 0) continue;
                        v[0] = g.x0 + i; v[1] = g.y0 + j; v[2] = g.z0 + k;
                        double da = v[a] - pa, db = v[b] - pb;
                        t[0] = v[0]; t[1] = v[1]; t[2] = v[2];
                        t[a] = (int) Math.round(pa + da * cos - db * sin);
                        t[b] = (int) Math.round(pb + da * sin + db * cos);
                        md[marks.index(t[0], t[1], t[2])] = 1;
                    }
                }
            marks.dilateAxis(a, 1);
            marks.dilateAxis(b, 1);
            for (int j = 0; j < sy; j++)
                for (int k = 0; k < sz; k++) {
                    int row = (j * sz + k) * sx;
                    for (int i = 0; i < sx; i++) {
                        if (md[row + i] == 0) continue;
                        v[0] = lo[0] + i; v[1] = lo[1] + j; v[2] = lo[2] + k;
                        double da = v[a] - pa, db = v[b] - pb;
                        t[0] = v[0]; t[1] = v[1]; t[2] = v[2];
                        t[a] = (int) Math.round(pa + da * cos + db * sin); // turned back
                        t[b] = (int) Math.round(pb - da * sin + db * cos);
                        if (g.get(t[0], t[1], t[2]) != 0) od[row + i] = 1;
                    }
                }
        }
        return out.cropped();
    }

    /**
     * Pulls the shape's end layer(s) out along an axis: the silhouette of the outer {@code depth} layers is repeated
     * {@code length} times, shrinking by {@code taper} per layer.
     */
    private static VoxelGrid extrude(VoxelGrid g, Modifier m, Budget budget) {
        int[][] tb = g.tight();
        if (tb == null) return g;
        int a = m.getInt("axis"), p = (a + 1) % 3, q = (a + 2) % 3;
        int side = m.getInt("side"), length = m.getInt("length"), depth = m.getInt("depth");
        double taper = m.get("taper");
        int[] sides = side == 2 ? new int[]{1, -1} : new int[]{side == 1 ? -1 : 1};
        boolean plus = side != 1, minus = side != 0;
        int[] lo = tb[0].clone(), hi = tb[1].clone();
        if (plus) hi[a] += length;
        if (minus) lo[a] -= length;
        needVoxels(volume(lo, hi), "Extrude");
        budget.charge(g.length() + (double) (tb[1][p] - tb[0][p] + 1) * (tb[1][q] - tb[0][q] + 1) * length * sides.length, "Extrude");
        VoxelGrid out = VoxelGrid.box(lo, hi);
        paintShifted(out, g, 0, 0, 0);
        int[] c = new int[3];
        for (int dir : sides) {
            int end = dir > 0 ? tb[1][a] : tb[0][a];
            // silhouette of the outer layers, as p,q pairs
            Set<Integer> prof = new HashSet<>();
            for (int t = Math.max(tb[0][a], end - (depth - 1)); t <= Math.min(tb[1][a], end + (depth - 1)); t++) {
                for (int v = tb[0][q]; v <= tb[1][q]; v++)
                    for (int u = tb[0][p]; u <= tb[1][p]; u++) {
                        c[a] = t; c[p] = u; c[q] = v;
                        if (g.get(c[0], c[1], c[2]) != 0) prof.add(key(u, v));
                    }
            }
            for (int t = 1; t <= length && !prof.isEmpty(); t++) {
                if (Math.floor(t * taper) > Math.floor((t - 1) * taper) || taper >= 1) {
                    Set<Integer> next = new HashSet<>();
                    for (int k : prof)
                        if (prof.contains(k + 8192) && prof.contains(k - 8192) && prof.contains(k + 1) && prof.contains(k - 1)) next.add(k);
                    prof = next;
                }
                for (int k : prof) {
                    c[a] = end + dir * t;
                    c[p] = Math.floorDiv(k, 8192) - 4096;
                    c[q] = (k % 8192) - 4096;
                    out.set(c[0], c[1], c[2], 1);
                }
            }
        }
        return out;
    }

    private static int key(int u, int v) {
        return (u + 4096) * 8192 + (v + 4096);
    }

    private static final int[][] NEIGHBOURS6 = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private static VoxelGrid hollow(VoxelGrid g, Modifier m) {
        VoxelGrid inner = new VoxelGrid(g.x0 - 1, g.y0 - 1, g.z0 - 1, g.sx + 2, g.sy + 2, g.sz + 2);
        for (int j = 0; j < g.sy; j++)
            for (int k = 0; k < g.sz; k++)
                for (int i = 0; i < g.sx; i++)
                    if (g.d[(j * g.sz + k) * g.sx + i] != 0) inner.set(g.x0 + i, g.y0 + j, g.z0 + k, 1);
        byte[] shell = inner.d.clone();
        int thickness = m.getInt("thickness");
        for (int pass = 0; pass < thickness; pass++) {
            byte[] next = new byte[inner.d.length];
            for (int j = 0; j < inner.sy; j++)
                for (int k = 0; k < inner.sz; k++)
                    for (int i = 0; i < inner.sx; i++) {
                        int idx = (j * inner.sz + k) * inner.sx + i;
                        if (inner.d[idx] == 0) continue;
                        byte keep = 1;
                        for (int[] n : NEIGHBOURS6) {
                            if (inner.get(inner.x0 + i + n[0], inner.y0 + j + n[1], inner.z0 + k + n[2]) == 0) { keep = 0; break; }
                        }
                        next[idx] = keep;
                    }
            inner = new VoxelGrid(inner.x0, inner.y0, inner.z0, inner.sx, inner.sy, inner.sz, next);
        }
        VoxelGrid out = new VoxelGrid(inner.x0, inner.y0, inner.z0, inner.sx, inner.sy, inner.sz);
        for (int n = 0; n < out.d.length; n++) out.d[n] = (byte) (shell[n] != 0 && inner.d[n] == 0 ? 1 : 0);
        return out;
    }

    private static VoxelGrid smooth(VoxelGrid g, Modifier m) {
        VoxelGrid cur = g;
        int passes = m.getInt("passes");
        for (int pass = 0; pass < passes; pass++) {
            int[][] tb = cur.tight();
            if (tb == null) return cur;
            VoxelGrid out = VoxelGrid.box(new int[]{tb[0][0] - 1, tb[0][1] - 1, tb[0][2] - 1}, new int[]{tb[1][0] + 1, tb[1][1] + 1, tb[1][2] + 1});
            for (int y = tb[0][1] - 1; y <= tb[1][1] + 1; y++)
                for (int z = tb[0][2] - 1; z <= tb[1][2] + 1; z++)
                    for (int x = tb[0][0] - 1; x <= tb[1][0] + 1; x++) {
                        int n = 0;
                        for (int dy = -1; dy <= 1; dy++)
                            for (int dz = -1; dz <= 1; dz++)
                                for (int dx = -1; dx <= 1; dx++)
                                    if ((dx != 0 || dy != 0 || dz != 0) && cur.get(x + dx, y + dy, z + dz) != 0) n++;
                        boolean on = cur.get(x, y, z) != 0;
                        // a block survives with 9 or more of its 26 neighbours, an empty spot fills with 14 or more
                        if (on ? n >= 9 : n >= 14) out.set(x, y, z, 1);
                    }
            cur = out;
        }
        return cur;
    }

    private static VoxelGrid stretch(VoxelGrid g, Modifier m) {
        int[][] tb = g.tight();
        if (tb == null) return g;
        double[] f = {m.get("x"), m.get("y"), m.get("z")};
        int[] span = new int[3], outSpan = new int[3], lo = new int[3], hi = new int[3];
        for (int a = 0; a < 3; a++) {
            span[a] = tb[1][a] - tb[0][a] + 1;
            outSpan[a] = (int) Math.max(1, Math.round(span[a] * f[a]));
        }
        for (int a = 0; a < 3; a++) {
            lo[a] = a == 1 ? tb[0][1] : (int) Math.round((tb[0][a] + tb[1][a] + 1) / 2.0 - outSpan[a] / 2.0);
            hi[a] = lo[a] + outSpan[a] - 1;
        }
        VoxelGrid out = VoxelGrid.box(lo, hi);
        for (int j = 0; j < outSpan[1]; j++)
            for (int k = 0; k < outSpan[2]; k++)
                for (int i = 0; i < outSpan[0]; i++) {
                    int sx = tb[0][0] + Math.min(span[0] - 1, (int) Math.floor(i / f[0]));
                    int sy = tb[0][1] + Math.min(span[1] - 1, (int) Math.floor(j / f[1]));
                    int sz = tb[0][2] + Math.min(span[2] - 1, (int) Math.floor(k / f[2]));
                    if (g.get(sx, sy, sz) != 0) out.set(lo[0] + i, lo[1] + j, lo[2] + k, 1);
                }
        return out;
    }

    /**
     * The deform kinds reuse the built-in deform code ({@link ShapeModifiers}) with only this modifier's value set, on
     * top of the shape's other values. The modifier's own value is used as it is (its range can be wider than the
     * slider's).
     */
    private static VoxelGrid deformKind(VoxelGrid g, Modifier m, ShapeParams p) {
        Map<String, Double> v = new HashMap<>(p.values());
        for (String k : new String[]{ShapeModifiers.TWIST, ShapeModifiers.TAPER, ShapeModifiers.SHEAR, ShapeModifiers.WAVE,
                ShapeModifiers.BEND, ShapeModifiers.GROW, ShapeModifiers.NOISE, ShapeModifiers.DECIMATE,
                ShapeModifiers.ORIGIN_X, ShapeModifiers.ORIGIN_Y, ShapeModifiers.ORIGIN_Z}) v.put(k, 0.0);
        v.put(ShapeModifiers.AXIS, m.values().containsKey("axis") ? m.get("axis") : 0);
        v.put(ShapeModifiers.ORIGIN, m.values().containsKey("origin") ? m.get("origin") : 0);
        switch (m.kind()) {
            case TAPER -> v.put(ShapeModifiers.TAPER, m.get("amount"));
            case TWIST -> v.put(ShapeModifiers.TWIST, m.get("degrees"));
            case BEND -> v.put(ShapeModifiers.BEND, m.get("degrees"));
            case SHEAR -> v.put(ShapeModifiers.SHEAR, m.get("amount"));
            case WAVE -> { v.put(ShapeModifiers.WAVE, m.get("amount")); v.put(ShapeModifiers.WAVE_LENGTH, m.get("length")); }
            case GROW -> v.put(ShapeModifiers.GROW, m.get("amount"));
            case NOISE -> { v.put(ShapeModifiers.NOISE, m.get("amount")); v.put(ShapeModifiers.SEED, m.get("seed")); }
            case DECIMATE -> { v.put(ShapeModifiers.DECIMATE, m.get("percent")); v.put(ShapeModifiers.SEED, m.get("seed")); }
            default -> { return g; }
        }
        ShapeModifiers.Values values = key -> {
            Double x = v.get(key);
            return x == null ? 0 : x;
        };
        if (!ShapeModifiers.active(values)) return g;
        List<Cell> cells = g.toCells();
        List<Cell> out = ShapeModifiers.apply(cells, p.orientation(), values);
        return VoxelGrid.fromCells(out);
    }
}
