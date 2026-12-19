package io.github.watdafawx.shapewright.shape;

import java.util.List;

/**
 * Parametric shapes the Shape Generator can build. Sent over the network by ordinal:
 * only ever append new entries.
 * <p>
 * Every shape is described in a local frame: a face plane (u, v) and a depth axis w
 * (height for flat shapes, thickness for upright ones). {@link ShapeParams.Orientation}
 * maps that frame onto the world.
 */
public enum ShapeType {
    GEAR(10, true, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.count("teeth", 16, 3, 128),
            ParamSpec.length("tooth_length", 3, 1),
            ParamSpec.length("tooth_width", 3, 1),
            ParamSpec.ratio("tooth_rotation", 0.5, 0, 1),
            ParamSpec.length("rim_width", 3, 1),
            ParamSpec.length("frame_size", 7, 0),
            ParamSpec.length("frame_width", 2, 0),
            ParamSpec.length("inner_size", 4, 0),
            ParamSpec.length("inner_width", 1, 0),
            ParamSpec.length("hub_size", 1, 0),
            ParamSpec.choice("align", 0, "bottom", "center", "top"),
            ParamSpec.length("body_height", 2, 1),
            ParamSpec.offset("body_start"),
            ParamSpec.length("frame_height", 3, 0),
            ParamSpec.offset("frame_start"),
            ParamSpec.length("inner_height", 3, 0),
            ParamSpec.offset("inner_start"),
            ParamSpec.length("hub_height", 3, 0),
            ParamSpec.offset("hub_start"),
            ParamSpec.length("tooth_height", 2, 1),
            ParamSpec.offset("tooth_start"))),
    TORUS(10, true, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.length("tube_radius", 3, 1))),
    ARCH(8, false, ShapeParams.Orientation.UPRIGHT_NS, List.of(
            ParamSpec.ratio("height_ratio", 1, 0.2, 4),
            ParamSpec.length("thickness", 2, 1),
            ParamSpec.length("depth", 3, 1),
            ParamSpec.choice("style", 0, "round", "pointed"))),
    HELIX(6, false, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.length("pole_radius", 1, 0),
            ParamSpec.length("inner_radius", 2, 0),
            ParamSpec.length("height", 16, 1),
            ParamSpec.ratio("turns", 2, 0.25, 32),
            ParamSpec.length("thickness", 1, 1))),
    ELLIPSOID(8, true, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.length("radius_y", 6, 1),
            ParamSpec.length("radius_z", 8, 1))),
    PRISM(8, true, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.count("sides", 6, 3, 64),
            ParamSpec.length("height", 10, 1),
            ParamSpec.ratio("rotation", 0, 0, 1),
            ParamSpec.choice("caps", 0, "open", "closed"))),
    STAR(10, true, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.count("points", 5, 3, 64),
            ParamSpec.ratio("inner_ratio", 0.45, 0.1, 0.95),
            ParamSpec.length("height", 2, 1),
            ParamSpec.ratio("rotation", 0, 0, 1),
            ParamSpec.choice("caps", 0, "open", "closed"))),
    CONE(8, true, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.length("height", 12, 1),
            ParamSpec.count("sides", 0, 0, 64))),
    PYRAMID(8, true, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.length("height", 9, 1))),
    /** Paraboloid dish opening upward. */
    BOWL(8, false, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.length("depth", 4, 1),
            ParamSpec.length("thickness", 1, 1))),
    /** Rim, spokes and hub. */
    WHEEL(10, false, ShapeParams.Orientation.UPRIGHT_NS, List.of(
            ParamSpec.length("wheel_rim", 2, 1),
            ParamSpec.count("spokes", 6, 2, 32),
            ParamSpec.length("spoke_width", 1, 1),
            ParamSpec.length("hub_size", 2, 0),
            ParamSpec.length("thickness", 1, 1))),
    /** Round or polygonal tower wall topped with battlements. */
    TOWER(6, false, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.length("height", 14, 1),
            ParamSpec.count("sides", 0, 0, 64),
            ParamSpec.length("wall", 1, 1),
            ParamSpec.length("battlement", 1, 0),
            ParamSpec.choice("door", 0, "off", "on"),
            ParamSpec.count("windows", 0, 0, 16),
            ParamSpec.count("floors", 0, 0, 16),
            ParamSpec.choice("roof", 0, "off", "cone"))),
    /** Flat spiral with one or more arms, like a galaxy or a maze path. */
    SPIRAL(10, false, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.ratio("turns", 2, 0.25, 16),
            ParamSpec.count("arms", 2, 1, 12),
            ParamSpec.length("arm_width", 1, 1),
            ParamSpec.length("height", 1, 1))),
    /** Positions of a .schem file; no parameters and a fixed size. */
    SCHEMATIC(0, false, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.choice(ShapeMaterials.USE_SAVED_BLOCKS, 1, "held", "saved"),
            ParamSpec.choice(TerrainBlender.ENABLED, 0, "off", "on"),
            ParamSpec.count(TerrainBlender.MARGIN, 6, 1, 32),
            ParamSpec.choice(TerrainBlender.CLEAR, 0, "off", "on", "dig"),
            // Crop box: blocks cut off each side, set by dragging the box in the preview
            ParamSpec.count(SchematicCrop.KEYS[0], 0, 0, SchematicCrop.MAX), ParamSpec.count(SchematicCrop.KEYS[1], 0, 0, SchematicCrop.MAX),
            ParamSpec.count(SchematicCrop.KEYS[2], 0, 0, SchematicCrop.MAX), ParamSpec.count(SchematicCrop.KEYS[3], 0, 0, SchematicCrop.MAX),
            ParamSpec.count(SchematicCrop.KEYS[4], 0, 0, SchematicCrop.MAX), ParamSpec.count(SchematicCrop.KEYS[5], 0, 0, SchematicCrop.MAX))),
    /** Block letters in a 5x7 pixel font; the text is {@link ShapeParams#text()}, '|' starts a new line. */
    TEXT(1, false, ShapeParams.Orientation.UPRIGHT_NS, List.of(
            ParamSpec.count("scale", 1, 1, 8),
            ParamSpec.count("depth", 1, 1, 16),
            ParamSpec.count("letter_spacing", 1, 0, 4),
            ParamSpec.choice("bold", 0, "off", "on"))),
    /**
     * Flat floor with a footprint outline and a tile pattern. The pattern keeps some blocks and leaves the rest
     * open; add the same floor as a part with "invert" on and its own block for the other half.
     */
    FLOOR(10, false, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.length("length", 10, 1),
            ParamSpec.choice("outline", 0, "rectangle", "rounded", "ellipse", "diamond", "octagon", "hexagon", "plus",
                    "star", "heart", "triangle"),
            ParamSpec.choice("pattern", 0, "solid", "checker", "stripes", "rows", "diagonal", "border", "grid",
                    "bricks", "diamonds", "dots", "rings", "chevron", "basketweave", "wave", "spiral", "scatter"),
            ParamSpec.count("tile", 2, 1, 16),
            ParamSpec.choice("invert", 0, "off", "on"),
            ParamSpec.length("thickness", 1, 1))),
    /** Half an ellipsoid standing on its flat base (or hanging, flipped); hollow keeps a shell with an open base. */
    DOME(8, true, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.ratio("height_ratio", 1, 0.2, 4),
            ParamSpec.length("wall", 1, 1),
            ParamSpec.choice("flip", 0, "up", "down"))),
    /** Flight of steps, straight or turning at a landing. */
    STAIRS(3, false, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.length("steps", 8, 1),
            ParamSpec.count("rise", 1, 1, 4),
            ParamSpec.count("run", 1, 1, 4),
            ParamSpec.choice("turn", 0, "straight", "left", "right", "u_turn"),
            ParamSpec.choice("fill", 0, "solid", "steps"))),
    /** Tube with a wall, straight or with a 90 degree elbow. Stands upright by default. */
    PIPE(3, false, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.length("pipe_length", 10, 1),
            ParamSpec.length("wall", 1, 1),
            ParamSpec.choice("bend", 0, "straight", "elbow"),
            ParamSpec.length("bend_radius", 4, 1),
            ParamSpec.length("pipe_arm", 6, 1))),
    /** Cuboid: size is the half-width, so the width is 2 * size + 1 (likewise the length). */
    BOX(4, true, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.length("length", 4, 0),
            ParamSpec.length("height", 9, 1))),
    SPHERE(6, true, ShapeParams.Orientation.FLAT, List.of()),
    CYLINDER(4, true, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.length("height", 10, 1))),
    /** Ramp: full height on the -v side, sloping down to the +v side. */
    WEDGE(4, true, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.length("length", 6, 0),
            ParamSpec.length("height", 6, 1))),
    /** Cylinder with a half sphere on each end; the height includes both caps. */
    CAPSULE(4, true, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.length("height", 14, 1))),
    /** Two pyramids base to base. */
    OCTAHEDRON(6, true, ShapeParams.Orientation.FLAT, List.of()),
    /** Truncated cone or pyramid: bottom radius is the size, the top is {@code top_ratio} of it. */
    FRUSTUM(8, true, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.length("height", 10, 1),
            ParamSpec.count("sides", 0, 0, 64),
            ParamSpec.ratio("top_ratio", 0.5, 0, 1),
            ParamSpec.length("wall", 1, 1),
            ParamSpec.choice("caps", 0, "open", "closed"))),
    /**
     * Roof shell over a rectangular footprint (2 * size + 1 across, 2 * length + 1 long), ridge along v.
     * Its lowest edge is the wall top; the ridge rises {@code pitch * span / 2}.
     */
    ROOF(6, false, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.choice("roof_style", 0, "gable", "hip", "shed", "gambrel"),
            ParamSpec.length("length", 8, 0),
            ParamSpec.ratio("pitch", 1, 0.1, 4),
            ParamSpec.length("overhang", 0, 0),
            ParamSpec.length("thickness", 1, 1),
            ParamSpec.length("ridge_length", 0, 0),
            ParamSpec.choice("gable_ends", 0, "open", "closed"))),
    /** Hanging cable / rope / bridge catenary spanning 2 * size + 1 blocks with configurable sag and end height offset. */
    CATENARY(10, false, ShapeParams.Orientation.UPRIGHT_NS, List.of(
            ParamSpec.length("sag", 4, 0),
            ParamSpec.length("thickness", 1, 1),
            ParamSpec.offset("end_drop"))),
    /** Circle outline / washer / short pipe: outer radius is the size, {@code ring_width} thick, {@code height} tall. */
    RING(8, false, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.length("ring_width", 2, 1),
            ParamSpec.length("height", 1, 1))),
    /** Concave fillet / skate ramp: a wall on the -v side curving down to flat on the +v side. */
    QUARTER_PIPE(4, false, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.length("length", 6, 0),
            ParamSpec.length("height", 6, 1))),
    /** Ellipse in the face plane: size is the half-width, radius_z the half-length; filled or just an outline. */
    ELLIPSE(8, false, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.length("radius_z", 5, 1),
            ParamSpec.choice("ellipse_mode", 0, "filled", "outline"),
            ParamSpec.length("wall", 1, 1),
            ParamSpec.length("height", 1, 1))),
    /**
     * Round tube along a cubic Bezier curve. Starts at the origin, ends at (bz_end_x, bz_end_y, bz_end_z), pulled
     * toward the two control points; size is the tube radius. Idea from the curvegen mod (MIT, Neil-001).
     */
    BEZIER_TUBE(2, true, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.offset("bz1_x"), ParamSpec.offset("bz1_y"), new ParamSpec("bz1_z", 10, -256, 256, true, true, 1, List.of()),
            ParamSpec.offset("bz2_x"), ParamSpec.offset("bz2_y"), new ParamSpec("bz2_z", 10, -256, 256, true, true, 1, List.of()),
            new ParamSpec("bz_end_x", 10, -256, 256, true, true, 1, List.of()), ParamSpec.offset("bz_end_y"), ParamSpec.offset("bz_end_z"))),
    /**
     * A shape from a formula typed in the text box, like {@code y = 2sin(x)} or {@code x^2 + y^2 = 36} (curve, below,
     * above) or {@code z = sin(x) cos(y)} (surface, solid). x and y are the block position divided by eq_scale.
     * Idea from the curvegen mod (MIT, Neil-001).
     */
    EQUATION(10, false, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.length("length", 10, 0),
            ParamSpec.ratio("eq_scale", 1, 0.1, 64),
            ParamSpec.choice("eq_mode", 0, "curve", "below", "above", "surface", "solid", "volume"),
            ParamSpec.length("thickness", 1, 1),
            ParamSpec.length("height", 1, 1))),
    /**
     * A ring of floating crescent blades like the shards around the End dragon fight arena: {@code size} is the ring
     * radius, each shard is a crescent (one disc with a shifted disc cut out) tilted, swirled and scattered by seed.
     */
    SHARD_RING(24, false, ShapeParams.Orientation.FLAT, List.of(
            ParamSpec.count("shards", 12, 1, 64),
            ParamSpec.length("shard_size", 7, 2),
            ParamSpec.length("shard_thickness", 2, 1),
            ParamSpec.ratio("curl", 0.8, 0.1, 0.9),
            new ParamSpec("tilt", 25, 0, 90, false, true, 5, List.of()),
            new ParamSpec("swirl", 30, -90, 90, false, true, 5, List.of()),
            ParamSpec.length("scatter", 5, 0),
            ParamSpec.length("lift", 3, 0),
            ParamSpec.ratio("size_jitter", 0.4, 0, 0.9))),
    /**
     * A free voxel shape made in the web editor: its filled cells are {@link ShapeParams#sculpt()} (see
     * {@link SculptCodec}), placed as they are (no orientation, fixed size). Not offered in the shape pickers; it comes
     * in through designs and share codes.
     */
    SCULPT(1, false, ShapeParams.Orientation.FLAT, List.of());

    /** Size (main radius in blocks) the parameter defaults are designed for. */
    public final int defaultSize;
    public final boolean hollowable;
    public final ShapeParams.Orientation defaultOrientation;
    public final List<ParamSpec> params;

    ShapeType(int defaultSize, boolean hollowable, ShapeParams.Orientation defaultOrientation, List<ParamSpec> params) {
        this.defaultSize = defaultSize;
        this.hollowable = hollowable;
        this.defaultOrientation = defaultOrientation;
        // Every shape can be turned freely around each axis (applied after its orientation)
        List<ParamSpec> all = new java.util.ArrayList<>(params);
        all.add(ParamSpec.angle(ROTATE_X));
        all.add(ParamSpec.angle(ROTATE_Y));
        all.add(ParamSpec.angle(ROTATE_Z));
        // Twist: turns each layer a bit more than the one before, like Blender's twist deform
        all.add(ParamSpec.choice(ShapeModifiers.AXIS, 0, "depth", "x", "y", "z"));
        all.add(ParamSpec.choice(ShapeModifiers.ORIGIN, 0, "start", "center", "end"));
        all.add(ParamSpec.offset(ShapeModifiers.ORIGIN_X));
        all.add(ParamSpec.offset(ShapeModifiers.ORIGIN_Y));
        all.add(ParamSpec.offset(ShapeModifiers.ORIGIN_Z));
        all.add(new ParamSpec(ShapeModifiers.TWIST, 0, -720, 720, false, false, 15, List.of()));
        all.add(new ParamSpec(ShapeModifiers.TAPER, 0, -3, 0.95, false, false, 0.05, List.of()));
        all.add(new ParamSpec(ShapeModifiers.SHEAR, 0, -64, 64, true, false, 1, List.of()));
        all.add(new ParamSpec(ShapeModifiers.BEND, 0, -180, 180, false, false, 15, List.of()));
        all.add(new ParamSpec(ShapeModifiers.WAVE, 0, -32, 32, true, false, 1, List.of()));
        all.add(new ParamSpec(ShapeModifiers.WAVE_LENGTH, 12, 2, 128, true, false, 1, List.of()));
        all.add(new ParamSpec(ShapeModifiers.GROW, 0, -8, 8, false, true, 1, List.of()));
        all.add(new ParamSpec(ShapeModifiers.NOISE, 0, 0, 8, false, true, 1, List.of()));
        all.add(new ParamSpec(ShapeModifiers.DECIMATE, 0, 0, 95, false, true, 5, List.of()));
        all.add(new ParamSpec(ShapeModifiers.SEED, 0, 0, 9999, false, true, 1, List.of()));
        // Only used on the main shape, and only offered when Create is installed
        all.add(ParamSpec.choice(SUPER_GLUE, 0, "off", "on"));
        all.add(ParamSpec.choice(BEARING, 0, "off", "start", "end"));
        // Main shape only: follow the terrain, and path settings (shown when sizing is Path)
        all.add(ParamSpec.choice(FOLLOW_GROUND, 0, "off", "on"));
        all.add(ParamSpec.choice(SMOOTH, 0, "off", "stairs", "slabs", "slopes"));
        all.add(ParamSpec.choice(FIT, 0, "off", "slabs", "slabs_stairs"));
        all.add(ParamSpec.count(PATH_SPACING, 8, 1, 64));
        all.add(ParamSpec.choice(PATH_ALIGN, 1, "off", "on"));
        // Main shape only: which point of the shape sits on the placement point, and a shift from there
        all.add(ParamSpec.choice(ANCHOR, 0, "base_center", "center", "top_center", "corner"));
        all.add(ParamSpec.offset(ANCHOR_X));
        all.add(ParamSpec.offset(ANCHOR_Y));
        all.add(ParamSpec.offset(ANCHOR_Z));
        this.params = List.copyOf(all);
    }

    /**
     * Which point of the shape sits on the placement point: 0 the middle of its base (default), 1 its center,
     * 2 the middle of its top, 3 its lowest corner. {@link #ANCHOR_X} and friends then move that point, in blocks.
     */
    public static final String ANCHOR = "anchor", ANCHOR_X = "anchor_x", ANCHOR_Y = "anchor_y", ANCHOR_Z = "anchor_z";

    /** Move every column onto the terrain below it (1) or keep the shape level (0). */
    public static final String FOLLOW_GROUND = "follow_ground";
    /** Soften one-block steps on the top of the shape: 0 off, 1 stairs (slabs at corners), 2 slabs only, 3 Framed Blocks slopes (slabs at corners). */
    public static final String SMOOTH = "smooth";
    /**
     * Fit smooth shapes with slabs (1) or slabs and stairs (2) where a block is only partly covered, instead of
     * whole blocks. Only for plain shapes with a formula (sphere, ellipsoid, torus, ellipse, tube, equation ...).
     */
    public static final String FIT = "fit";
    /** Path sizing: blocks between copies, and whether copies turn to face along the path. */
    public static final String PATH_SPACING = "path_spacing", PATH_ALIGN = "path_align";

    /** Settings that belong to the whole build, never to a part. */
    public static boolean isBuildSetting(String key) {
        return key.equals(SUPER_GLUE) || key.equals(BEARING) || key.equals(FOLLOW_GROUND) || key.equals(SMOOTH) || key.equals(FIT)
                || key.equals(PATH_SPACING) || key.equals(PATH_ALIGN)
                || key.equals(ANCHOR) || key.equals(ANCHOR_X) || key.equals(ANCHOR_Y) || key.equals(ANCHOR_Z);
    }

    public static final String ROTATE_X = "rotate_x", ROTATE_Y = "rotate_y", ROTATE_Z = "rotate_z";
    /** Glue the built shape together with Create's super glue (1) or not (0). */
    public static final String SUPER_GLUE = "super_glue";
    /**
     * Put a Create mechanical bearing against one end of the center axle, facing the shape, so the glued
     * shape can spin: 0 off, 1 at the start of the axis (below / north / west), 2 at the end.
     */
    public static final String BEARING = "bearing";

    public String getNameKey() {
        return "shapewright.shape." + name().toLowerCase();
    }

    /** Whether the shape can be sized by clicking (everything but fixed-size schematics). */
    public boolean resizable() {
        return this != SCHEMATIC && this != TEXT && this != SCULPT;
    }

    /** Whether the shape pickers offer this type (a sculpt only comes from the web editor). */
    public boolean pickable() {
        return this != SCULPT;
    }

    public ParamSpec param(String key) {
        for (ParamSpec spec : params) if (spec.key().equals(key)) return spec;
        throw new IllegalArgumentException(this + " has no parameter " + key);
    }

    /**
     * @param scales whether the value is a length that grows with the shape's size
     * @param integer whether the value is a whole number
     */
    /**
     * @param options for a choice: the option names (the value is the chosen index); empty otherwise
     */
    public record ParamSpec(String key, double defaultValue, double min, double max, boolean scales, boolean integer,
                            double step, List<String> options) {
        static ParamSpec length(String key, double def, double min) {
            return new ParamSpec(key, def, min, 256, true, true, 1, List.of());
        }

        /** A shift in blocks, up or down (negative), that grows with the shape. */
        static ParamSpec offset(String key) {
            return new ParamSpec(key, 0, -256, 256, true, true, 1, List.of());
        }

        static ParamSpec count(String key, double def, double min, double max) {
            return new ParamSpec(key, def, min, max, false, true, 1, List.of());
        }

        static ParamSpec ratio(String key, double def, double min, double max) {
            return new ParamSpec(key, def, min, max, false, false, 0.05, List.of());
        }

        /** Degrees, -180 to 180, stepping 15 in the screen (any value can be typed). */
        static ParamSpec angle(String key) {
            return new ParamSpec(key, 0, -180, 180, false, false, 15, List.of());
        }

        /** One of a few named options, shown as a button that cycles through them. */
        static ParamSpec choice(String key, int def, String... options) {
            return new ParamSpec(key, def, 0, options.length - 1, false, true, 1, List.of(options));
        }

        public String getOptionKey(int index) {
            return getNameKey() + "." + options.get(Math.max(0, Math.min(options.size() - 1, index)));
        }

        public double clamp(double value) {
            double v = Math.max(min, Math.min(max, value));
            return integer ? Math.round(v) : v;
        }

        public String getNameKey() {
            return "shapewright.shape.param." + key;
        }
    }
}
