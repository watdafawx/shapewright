package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * What the Shape Generator's library, Basic mode, resize handles and variations need to know about shapes, without any
 * screen code (so it is unit tested): categories and search, starter designs, which settings are "basic", the lengths a
 * shape can be resized by dragging in the preview, and random variations of a design.
 */
public final class ShapeLibrary {

    private ShapeLibrary() {}

    // =========================================================================
    // Categories and search
    // =========================================================================

    /** The groups of the shape library, in the order they are listed. */
    public enum Category {
        SOLIDS, ROUND, BUILDINGS, CURVES, DECOR, SURFACES, IMPORT;

        public String titleKey() {
            return "shapewright.category." + name().toLowerCase(Locale.ROOT);
        }

        public String descriptionKey() {
            return titleKey() + ".description";
        }
    }

    /** Which library group a shape belongs to. */
    public static Category categoryOf(ShapeType type) {
        return switch (type) {
            case BOX, CYLINDER, WEDGE, PYRAMID, PRISM, CONE, FRUSTUM, CAPSULE, OCTAHEDRON, QUARTER_PIPE -> Category.SOLIDS;
            case SPHERE, ELLIPSOID, DOME, TORUS, BOWL, RING, ELLIPSE -> Category.ROUND;
            case TOWER, ARCH, ROOF, STAIRS, HELIX, PIPE -> Category.BUILDINGS;
            case CATENARY, BEZIER_TUBE, EQUATION, SPIRAL -> Category.CURVES;
            case GEAR, WHEEL, STAR, SHARD_RING, TEXT -> Category.DECOR;
            case FLOOR -> Category.SURFACES;
            case SCHEMATIC, SCULPT -> Category.IMPORT;
        };
    }

    /** The shapes the pickers offer in a group, in the order of the enum. */
    public static List<ShapeType> inCategory(Category category) {
        List<ShapeType> out = new ArrayList<>();
        for (ShapeType type : ShapeType.values()) {
            if (type.pickable() && categoryOf(type) == category) out.add(type);
        }
        return out;
    }

    /**
     * Whether every word of {@code query} is in one of the texts (case ignored); an empty query matches everything.
     * The texts are a shape's name, its group's name and its search words.
     */
    public static boolean matches(String query, String... texts) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return true;
        StringBuilder hay = new StringBuilder();
        for (String t : texts) if (t != null) hay.append(t.toLowerCase(Locale.ROOT)).append(' ');
        for (String word : q.split("\\s+")) if (!hay.toString().contains(word)) return false;
        return true;
    }

    // =========================================================================
    // Basic and advanced settings
    // =========================================================================

    /** The settings Basic mode shows for a shape (dimensions and the one or two choices that change how it looks). */
    private static final Map<ShapeType, List<String>> BASIC = Map.ofEntries(
            Map.entry(ShapeType.BOX, List.of("length", "height")),
            Map.entry(ShapeType.CYLINDER, List.of("height")),
            Map.entry(ShapeType.WEDGE, List.of("length", "height")),
            Map.entry(ShapeType.PYRAMID, List.of("height")),
            Map.entry(ShapeType.PRISM, List.of("sides", "height")),
            Map.entry(ShapeType.CONE, List.of("height", "sides")),
            Map.entry(ShapeType.FRUSTUM, List.of("height", "sides", "top_ratio")),
            Map.entry(ShapeType.CAPSULE, List.of("height")),
            Map.entry(ShapeType.OCTAHEDRON, List.<String>of()),
            Map.entry(ShapeType.QUARTER_PIPE, List.of("length", "height")),
            Map.entry(ShapeType.SPHERE, List.<String>of()),
            Map.entry(ShapeType.ELLIPSOID, List.of("radius_y", "radius_z")),
            Map.entry(ShapeType.DOME, List.of("height_ratio", "wall")),
            Map.entry(ShapeType.TORUS, List.of("tube_radius")),
            Map.entry(ShapeType.BOWL, List.of("depth", "thickness")),
            Map.entry(ShapeType.RING, List.of("ring_width", "height")),
            Map.entry(ShapeType.ELLIPSE, List.of("radius_z", "ellipse_mode")),
            Map.entry(ShapeType.TOWER, List.of("height", "sides", "roof", "door", "windows", "floors")),
            Map.entry(ShapeType.ARCH, List.of("height_ratio", "thickness", "depth", "style")),
            Map.entry(ShapeType.ROOF, List.of("roof_style", "length", "pitch", "overhang")),
            Map.entry(ShapeType.STAIRS, List.of("steps", "turn", "fill")),
            Map.entry(ShapeType.HELIX, List.of("height", "turns")),
            Map.entry(ShapeType.PIPE, List.of("pipe_length", "bend")),
            Map.entry(ShapeType.CATENARY, List.of("sag")),
            Map.entry(ShapeType.SPIRAL, List.of("turns", "arms")),
            Map.entry(ShapeType.GEAR, List.of("teeth")),
            Map.entry(ShapeType.WHEEL, List.of("spokes")),
            Map.entry(ShapeType.STAR, List.of("points", "height")),
            Map.entry(ShapeType.SHARD_RING, List.of("shards", "shard_size")),
            Map.entry(ShapeType.TEXT, List.of("scale", "depth")),
            Map.entry(ShapeType.FLOOR, List.of("length", "outline", "pattern")),
            Map.entry(ShapeType.EQUATION, List.of("eq_mode")),
            Map.entry(ShapeType.BEZIER_TUBE, List.<String>of()),
            Map.entry(ShapeType.SCHEMATIC, List.<String>of()),
            Map.entry(ShapeType.SCULPT, List.<String>of()));

    /** The parameter keys of a shape that Basic mode shows. */
    public static List<String> basicKeys(ShapeType type) {
        return BASIC.getOrDefault(type, List.of());
    }

    /** Whether Basic mode shows this parameter of the shape (everything else is for Advanced). */
    public static boolean isBasicParam(ShapeType type, String key) {
        return basicKeys(type).contains(key);
    }

    /** Whether a shape looks the same turned, so Basic mode need not ask for its orientation. */
    public static boolean orientationMatters(ShapeType type) {
        return switch (type) {
            case SPHERE, OCTAHEDRON, SCHEMATIC, SCULPT, BEZIER_TUBE -> false;
            default -> true;
        };
    }

    // =========================================================================
    // Starter designs
    // =========================================================================

    /** A ready-made design that looks good as it is and is a good place to start from. */
    public record Starter(String id, ShapeParams params) {
        public String nameKey() {
            return "shapewright.starter." + id;
        }

        public String descriptionKey() {
            return nameKey() + ".description";
        }
    }

    private static List<Starter> starters;

    /** The starters: tower, arch, dome, bridge and roof. */
    public static synchronized List<Starter> starters() {
        if (starters == null) {
            starters = List.of(
                    new Starter("tower", tower()),
                    new Starter("arch", arch()),
                    new Starter("dome", dome()),
                    new Starter("bridge", bridge()),
                    new Starter("roof", roof()));
        }
        return starters;
    }

    /** What the screen shows when the player has not designed anything yet. */
    public static ShapeParams initialDesign() {
        return starters().getFirst().params();
    }

    /** Whether the design is the one a fresh install starts with (the screen then opens on a starter instead). */
    public static boolean isFactoryDefault(ShapeParams params) {
        return params.equals(ShapeParams.defaults(ShapeType.GEAR));
    }

    private static ShapeParams tower() {
        return ShapeParams.defaults(ShapeType.TOWER).withSize(5).with("height", 22).with("sides", 0).with("wall", 1)
                .with("battlement", 0).with("door", 1).with("windows", 6).with("floors", 3).with("roof", 1);
    }

    private static ShapeParams arch() {
        return ShapeParams.defaults(ShapeType.ARCH).withSize(6).with("style", 1).with("height_ratio", 1.4)
                .with("thickness", 2).with("depth", 3);
    }

    private static ShapeParams dome() {
        // A drum with windows under a hollow dome, a lantern and a finial on top
        ShapeParams drum = ShapeParams.defaults(ShapeType.TOWER).withSize(8).with("height", 6).with("sides", 0).with("wall", 1)
                .with("battlement", 0).with("door", 1).with("windows", 8).with("floors", 0).with("roof", 0);
        ShapeParams cap = ShapeParams.defaults(ShapeType.DOME).withSize(8).withHollow(true).with("wall", 1);
        ShapeParams lantern = ShapeParams.defaults(ShapeType.CYLINDER).withSize(1).with("height", 3);
        ShapeParams finial = ShapeParams.defaults(ShapeType.SPHERE).withSize(1);
        return drum.withParts(List.of(
                new ShapeParams.Part(cap, ShapeParams.Operation.UNITE, 0, 6, 0),
                new ShapeParams.Part(lantern, ShapeParams.Operation.UNITE, 0, 13, 0),
                new ShapeParams.Part(finial, ShapeParams.Operation.UNITE, 0, 16, 0)));
    }

    private static ShapeParams bridge() {
        // A round arch with a deck on its crown, longer than the arch so there are approaches, and a rail on each side
        ShapeParams span = ShapeParams.defaults(ShapeType.ARCH).withSize(7).with("height_ratio", 0.7).with("thickness", 2)
                .with("depth", 5);
        int crown = 0;
        for (Cell c : ShapeGenerator.generate(span, 256)) crown = Math.max(crown, c.y());
        int deckY = crown + 1;
        ShapeParams deck = ShapeParams.defaults(ShapeType.BOX).withSize(11).with("length", 2).with("height", 1);
        ShapeParams rail = ShapeParams.defaults(ShapeType.BOX).withSize(11).with("length", 0).with("height", 1);
        return span.withParts(List.of(
                new ShapeParams.Part(deck, ShapeParams.Operation.UNITE, 0, deckY, 0),
                new ShapeParams.Part(rail, ShapeParams.Operation.UNITE, 0, deckY + 1, -2),
                new ShapeParams.Part(rail, ShapeParams.Operation.UNITE, 0, deckY + 1, 2)));
    }

    private static ShapeParams roof() {
        ShapeParams roof = ShapeParams.defaults(ShapeType.ROOF).withSize(6).with("length", 8).with("pitch", 1.0)
                .with("overhang", 1).with("thickness", 1).with("gable_ends", 1);
        ShapeParams chimney = ShapeParams.defaults(ShapeType.BOX).withSize(1).with("length", 1).with("height", 7);
        return roof.withParts(List.of(new ShapeParams.Part(chimney, ShapeParams.Operation.UNITE, 3, 0, 4)));
    }

    // =========================================================================
    // Resize handles
    // =========================================================================

    /** Which of a shape's own axes a length runs along (see {@link ShapeParams.Orientation}). */
    private enum Role { U, V, W, UV, ALL }

    /**
     * A length of a shape that can be resized.
     *
     * @param key   the parameter, or "size" for the main radius
     * @param role  the shape's own axis it runs along
     * @param half  whether it is measured from the middle (a radius or half-width) rather than the whole length
     * @param ratio whether the parameter is a ratio of the size (the height of a dome or an arch)
     */
    private record Dim(String key, Role role, boolean half, boolean ratio) {}

    private static Dim d(String key, Role role, boolean half) {
        return new Dim(key, role, half, false);
    }

    private static final Map<ShapeType, List<Dim>> DIMS = Map.ofEntries(
            Map.entry(ShapeType.SPHERE, List.of(d("size", Role.ALL, true))),
            Map.entry(ShapeType.OCTAHEDRON, List.of(d("size", Role.ALL, true))),
            Map.entry(ShapeType.CYLINDER, List.of(d("size", Role.UV, true), d("height", Role.W, false))),
            Map.entry(ShapeType.CONE, List.of(d("size", Role.UV, true), d("height", Role.W, false))),
            Map.entry(ShapeType.PYRAMID, List.of(d("size", Role.UV, true), d("height", Role.W, false))),
            Map.entry(ShapeType.PRISM, List.of(d("size", Role.UV, true), d("height", Role.W, false))),
            Map.entry(ShapeType.FRUSTUM, List.of(d("size", Role.UV, true), d("height", Role.W, false))),
            Map.entry(ShapeType.TOWER, List.of(d("size", Role.UV, true), d("height", Role.W, false))),
            Map.entry(ShapeType.CAPSULE, List.of(d("size", Role.UV, true), d("height", Role.W, false))),
            Map.entry(ShapeType.HELIX, List.of(d("size", Role.UV, true), d("height", Role.W, false))),
            Map.entry(ShapeType.BOX, List.of(d("size", Role.U, true), d("length", Role.V, true), d("height", Role.W, false))),
            Map.entry(ShapeType.WEDGE, List.of(d("size", Role.U, true), d("length", Role.V, true), d("height", Role.W, false))),
            Map.entry(ShapeType.FLOOR, List.of(d("size", Role.U, true), d("length", Role.V, true))),
            Map.entry(ShapeType.ELLIPSE, List.of(d("size", Role.U, true), d("radius_z", Role.V, true), d("height", Role.W, false))),
            Map.entry(ShapeType.DOME, List.of(d("size", Role.UV, true), new Dim("height_ratio", Role.W, false, true))),
            Map.entry(ShapeType.ARCH, List.of(d("size", Role.U, true), new Dim("height_ratio", Role.V, false, true),
                    d("depth", Role.W, false))));

    /**
     * A draggable handle on a face of the shape's bounding box. Dragging it {@code perBlock} parameter units per block of face
     * movement resizes the length {@code key}.
     *
     * @param axis  the world axis the handle moves along (0 x, 1 y, 2 z)
     * @param high  whether it is on the high side of that axis (else the low side)
     * @param ratio whether {@code key} is a ratio of the size
     */
    public record Handle(String key, int axis, boolean high, double perBlock, boolean ratio) {}

    /** The world axis a shape's own axis lies along. */
    static int worldAxis(Role role, ShapeParams.Orientation o) {
        return switch (role) {
            case U -> o == ShapeParams.Orientation.UPRIGHT_EW ? 2 : 0;
            case V -> o == ShapeParams.Orientation.FLAT ? 2 : 1;
            default -> o == ShapeParams.Orientation.FLAT ? 1 : o == ShapeParams.Orientation.UPRIGHT_NS ? 2 : 0;
        };
    }

    /** Whether the shape is centered on that axis (both its faces move when a half-length changes). */
    private static boolean centered(Role role, ShapeParams.Orientation o) {
        return switch (role) {
            case U -> true;
            case V -> o == ShapeParams.Orientation.FLAT;
            default -> o != ShapeParams.Orientation.FLAT;
        };
    }

    /** Whether the shape's blocks are in their plain places, so handles on the bounding box mean what they say. */
    public static boolean canResizeByHandles(ShapeParams shape) {
        if (!DIMS.containsKey(shape.type()) || !shape.parts().isEmpty() || !shape.mods().isEmpty() || shape.hidden()) return false;
        if (!shape.mirror().isEmpty() || !shape.centerBlock().isEmpty()) return false;
        for (String key : List.of(ShapeType.ROTATE_X, ShapeType.ROTATE_Y, ShapeType.ROTATE_Z, ShapeModifiers.TWIST,
                ShapeModifiers.TAPER, ShapeModifiers.SHEAR, ShapeModifiers.BEND, ShapeModifiers.WAVE, ShapeModifiers.GROW,
                ShapeModifiers.NOISE, ShapeModifiers.DECIMATE)) {
            if (Math.abs(shape.get(key)) > 1e-9) return false;
        }
        return shape.getInt(ShapeType.ANCHOR_X) == 0 && shape.getInt(ShapeType.ANCHOR_Y) == 0 && shape.getInt(ShapeType.ANCHOR_Z) == 0
                && shape.getInt(ShapeType.ANCHOR) == 0;
    }

    /** The handles a design offers on its bounding box (none when it cannot be resized that way). */
    public static List<Handle> handles(ShapeParams shape) {
        List<Handle> out = new ArrayList<>();
        if (!canResizeByHandles(shape)) return out;
        ShapeParams.Orientation o = shape.orientation();
        for (Dim dim : DIMS.get(shape.type())) {
            List<Role> roles = switch (dim.role()) {
                case UV -> List.of(Role.U, Role.V);
                case ALL -> List.of(Role.U, Role.V, Role.W);
                default -> List.of(dim.role());
            };
            for (Role role : roles) {
                int axis = worldAxis(role, o);
                boolean center = centered(role, o);
                // A half-length on an axis that rests on the ground grows the extent by two per unit
                double perBlock = dim.ratio() ? 1.0 / Math.max(1, shape.size()) : dim.half() && !center ? 0.5 : 1.0;
                if (dim.half() && center) out.add(new Handle(dim.key(), axis, false, perBlock, false));
                if (!hasHandle(out, dim.key(), axis, true)) out.add(new Handle(dim.key(), axis, true, perBlock, dim.ratio()));
            }
        }
        return out;
    }

    private static boolean hasHandle(List<Handle> list, String key, int axis, boolean high) {
        for (Handle h : list) if (h.key().equals(key) && h.axis() == axis && h.high() == high) return true;
        return false;
    }

    /** The current value of the length a handle resizes. */
    public static double valueOf(ShapeParams shape, Handle handle) {
        return handle.key().equals("size") ? shape.size() : shape.get(handle.key());
    }

    /** The design with the length a handle resizes set to {@code value} (clamped, whole when the length is a count). */
    public static ShapeParams resized(ShapeParams shape, Handle handle, double value) {
        if (handle.key().equals("size")) {
            int size = (int) Math.max(1, Math.min(ShapeParams.MAX_SIZE, Math.round(value)));
            return size == shape.size() ? shape : shape.withSize(size);
        }
        ShapeType.ParamSpec spec = shape.type().param(handle.key());
        double v = spec.integer() ? value : Math.round(value / spec.step()) * spec.step();
        return shape.with(handle.key(), spec.clamp(v));
    }

    // =========================================================================
    // Variations
    // =========================================================================

    private static boolean variable(ShapeType.ParamSpec spec) {
        String key = spec.key();
        return !(ShapeModifiers.isModifierKey(key) || ShapeType.isBuildSetting(key) || SchematicCrop.isKey(key)
                || key.equals(ShapeType.ROTATE_X) || key.equals(ShapeType.ROTATE_Y) || key.equals(ShapeType.ROTATE_Z)
                || key.equals(TerrainBlender.ENABLED) || key.equals(TerrainBlender.MARGIN) || key.equals(TerrainBlender.CLEAR)
                || key.equals(ShapeMaterials.USE_SAVED_BLOCKS) || key.startsWith("bz"));
    }

    /**
     * {@code count} different takes on a design: a little bigger or smaller, and some of its settings nudged or changed. The same
     * seed gives the same takes. Shapes that cannot be reshaped by numbers (schematics, text, equations) have none.
     */
    public static List<ShapeParams> variations(ShapeParams base, int count, long seed) {
        List<ShapeParams> out = new ArrayList<>();
        ShapeType type = base.type();
        if (!type.resizable() || type == ShapeType.TEXT || type == ShapeType.EQUATION || type == ShapeType.SCHEMATIC) return out;
        for (int i = 0; i < count; i++) {
            ShapeParams made = base;
            for (int attempt = 0; attempt < 8 && made.equals(base); attempt++) {
                Random random = new Random(seed * 7919L + i * 104729L + attempt * 31L);
                made = vary(base, random);
            }
            if (!made.equals(base) && !out.contains(made)) out.add(made);
        }
        return out;
    }

    private static ShapeParams vary(ShapeParams base, Random random) {
        ShapeParams p = base;
        // Size first: the whole design scales with it
        double factor = 0.7 + random.nextDouble() * 0.75;
        int size = (int) Math.max(1, Math.min(Math.min(ShapeParams.MAX_SIZE, Math.max(12, base.size() * 3 / 2)), Math.round(base.size() * factor)));
        if (size != base.size()) p = p.scaledTo(size);
        for (ShapeType.ParamSpec spec : base.type().params) {
            if (!variable(spec) || random.nextInt(3) != 0) continue;
            double now = p.get(spec.key());
            double next;
            if (!spec.options().isEmpty()) {
                next = random.nextInt(spec.options().size());
            } else if (spec.integer()) {
                next = Math.round(now * (0.7 + random.nextDouble() * 0.8)) + (random.nextBoolean() ? 1 : 0);
            } else {
                next = Math.round(now * (0.7 + random.nextDouble() * 0.8) / spec.step()) * spec.step();
            }
            p = p.with(spec.key(), spec.clamp(next));
        }
        if (base.type().hollowable && random.nextInt(4) == 0) p = p.withHollow(!p.hollow());
        return p;
    }

    // =========================================================================
    // Visual examples for hover help
    // =========================================================================

    /**
     * What one setting does, shown by the shape with the setting at a few values.
     *
     * @param tag    the value as text ("5"), or "option:2" for a choice's third option
     * @param shape  the design with the setting at that value
     */
    public record Example(String tag, ShapeParams shape) {}

    /**
     * Up to four takes on a design for one of its settings: every option of a choice, or less, the same and more of a number.
     * The key "hollow" and "orientation" stand for those two settings, "size" for the main radius.
     */
    public static List<Example> examples(ShapeParams shape, String key) {
        List<Example> out = new ArrayList<>();
        switch (key) {
            case "hollow" -> {
                out.add(new Example("option:0", shape.withHollow(false)));
                out.add(new Example("option:1", shape.withHollow(true)));
            }
            case "orientation" -> {
                for (ShapeParams.Orientation o : ShapeParams.Orientation.values()) {
                    out.add(new Example("option:" + o.ordinal(), shape.withOrientation(o)));
                }
            }
            case "size" -> {
                if (!shape.type().resizable()) break;
                int small = Math.max(1, shape.size() * 2 / 3), big = Math.min(ShapeParams.MAX_SIZE, shape.size() * 3 / 2 + 1);
                out.add(new Example(String.valueOf(small), shape.scaledTo(small)));
                out.add(new Example(String.valueOf(shape.size()), shape));
                out.add(new Example(String.valueOf(big), shape.scaledTo(big)));
            }
            default -> {
                ShapeType.ParamSpec spec = null;
                for (ShapeType.ParamSpec s : shape.type().params) if (s.key().equals(key)) spec = s;
                if (spec == null) break;
                if (!spec.options().isEmpty()) {
                    for (int i = 0; i < Math.min(4, spec.options().size()); i++) out.add(new Example("option:" + i, shape.with(key, i)));
                    break;
                }
                double now = shape.get(key);
                double low = spec.clamp(spec.integer() ? Math.floor(now * 0.5) : now * 0.5);
                double high = spec.clamp(spec.integer() ? Math.ceil(now * 1.6) + 1 : now * 1.6 + spec.step());
                for (double v : new double[]{low, now, high}) {
                    if (out.stream().anyMatch(e -> e.shape().get(key) == v)) continue;
                    out.add(new Example(spec.integer() ? String.valueOf((long) v) : String.valueOf(Math.round(v * 100) / 100.0),
                            v == now ? shape : shape.with(key, v)));
                }
            }
        }
        return out;
    }

    // =========================================================================
    // Small helpers
    // =========================================================================

    /** The bounds of a design's blocks as {minX, minY, minZ, maxX, maxY, maxZ}, or null when there are none. */
    public static int[] bounds(ShapeParams shape) {
        List<Cell> cells = ShapeGenerator.generate(shape, 256);
        if (cells.isEmpty()) return null;
        int[] b = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (Cell c : cells) {
            b[0] = Math.min(b[0], c.x());
            b[1] = Math.min(b[1], c.y());
            b[2] = Math.min(b[2], c.z());
            b[3] = Math.max(b[3], c.x());
            b[4] = Math.max(b[4], c.y());
            b[5] = Math.max(b[5], c.z());
        }
        return b;
    }

    /** Short text for a step in the edit history: the shape and its size, and how many parts it has. */
    public static String summary(ShapeParams shape, String typeName, String partsText) {
        String text = typeName + (shape.type().resizable() ? " " + shape.size() : "");
        return shape.parts().isEmpty() ? text : text + "  " + partsText;
    }
}
