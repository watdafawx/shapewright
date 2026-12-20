package io.github.watdafawx.shapewright.shape;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * The blocks schematics were saved with, placed where they end up in the finished shape (offsets
 * relative to the anchor, like {@link ShapeGenerator}'s cells), with any {@link ShapeParams#substitutions()}
 * applied while preserving matching blockstate properties. Only schematics set to use their saved
 * blocks count. Turned shapes keep them, with facings turned to match (see {@link StateTurns}).
 * <p>
 * A saved block this game doesn't have becomes its substitution, or else {@link #missing()}: it is shown as missing
 * and not built.
 */
public final class ShapeMaterials {

    public static final String USE_SAVED_BLOCKS = "schematic_blocks";

    private ShapeMaterials() {}

    /**
     * Stands in the map for a block this game doesn't have and nothing was picked for. Structure voids are read as
     * air from files, so no schematic block is ever one. A method, so loading this class needs no registries.
     */
    public static BlockState missing() {
        return Blocks.STRUCTURE_VOID.defaultBlockState();
    }

    public static boolean isMissing(BlockState state) {
        return state != null && state.is(Blocks.STRUCTURE_VOID);
    }

    /**
     * {@code states} plus a stand-in for every cell of {@code unknown} (cell → block state as written in the file).
     */
    public static Map<Cell, BlockState> withStandIns(Map<Cell, BlockState> states, Map<Cell, String> unknown,
                                                     Map<String, String> substitutions) {
        if (unknown.isEmpty()) return states;
        Map<Cell, BlockState> out = new HashMap<>(states);
        Map<String, BlockState> stand = new HashMap<>();
        unknown.forEach((c, written) -> out.put(c, stand.computeIfAbsent(written, w -> standIn(w, substitutions))));
        return out;
    }

    /** The block picked for a written state, with the properties it shares (facing, half...), or {@link #missing()}. */
    static BlockState standIn(String written, Map<String, String> substitutions) {
        String picked = substitutions == null ? null : substitutions.get(SchematicLibrary.blockId(written));
        Block block = picked == null ? null : blockOf(picked);
        if (block == null) return missing();
        BlockState state = block.defaultBlockState();
        int bracket = written.indexOf('['), end = written.lastIndexOf(']');
        if (bracket < 0 || end < bracket) return state;
        for (String pair : written.substring(bracket + 1, end).split(",")) {
            int eq = pair.indexOf('=');
            Property<?> property = eq <= 0 ? null : block.getStateDefinition().getProperty(pair.substring(0, eq).trim());
            if (property != null) state = parsed(state, property, pair.substring(eq + 1).trim());
        }
        return state;
    }

    private static <T extends Comparable<T>> BlockState parsed(BlockState state, Property<T> property, String value) {
        return property.getValue(value).map(v -> state.setValue(property, v)).orElse(state);
    }

    /** How many blocks of each unknown id the design's schematics hold (replaced ones included). */
    public static Map<String, Integer> unknownBlocks(ShapeParams p) {
        Map<String, Integer> out = new TreeMap<>();
        if (usesSavedBlocks(p)) count(p.schematic(), out);
        for (ShapeParams.Part part : p.parts()) {
            if (usesSavedBlocks(part.shape())) count(part.shape().schematic(), out);
        }
        return out;
    }

    private static void count(String schematic, Map<String, Integer> into) {
        for (String written : SchematicLibrary.unknown(schematic).values()) {
            into.merge(SchematicLibrary.blockId(written), 1, Integer::sum);
        }
    }

    /**
     * A wall sign, torch, banner or head is its own block with no item, so a player can only pick the standing one:
     * if the unknown block is the wall kind, use the picked block's wall kind where there is one.
     */
    public static Block wallForm(String unknown, Block picked) {
        if (!unknown.contains("wall_")) return picked;
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(picked);
        String path = id.getPath();
        if (path.contains("wall_")) return picked;
        String kind = path.endsWith("hanging_sign") ? "hanging_sign" : path.substring(path.lastIndexOf('_') + 1);
        String wall = path.substring(0, path.length() - kind.length()) + "wall_" + kind;
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.fromNamespaceAndPath(id.getNamespace(), wall)).orElse(picked);
    }

    private static Map<Cell, BlockState> saved(String schematic, Map<String, String> substitutions) {
        return withStandIns(SchematicLibrary.states(schematic), SchematicLibrary.unknown(schematic), substitutions);
    }

    public static Map<Cell, BlockState> of(ShapeParams p) {
        return applySubstitutions(placed(p, schematic -> saved(schematic, p.substitutions()), StateTurns::apply), p.substitutions());
    }

    /**
     * The block ids the saved Framed Blocks are covered with and the item ids of the saved AE2 cables, at the places
     * {@link #of} puts them. A substitution of the covering block counts here too.
     */
    public static Map<Cell, String> covers(ShapeParams p) {
        boolean any = usesSavedBlocks(p) && !SchematicLibrary.covers(p.schematic()).isEmpty();
        for (ShapeParams.Part part : p.parts()) {
            any |= usesSavedBlocks(part.shape()) && !SchematicLibrary.covers(part.shape().schematic()).isEmpty();
        }
        if (!any) return Map.of();
        Map<Cell, String> out = new HashMap<>();
        Map<String, String> swaps = p.substitutions() == null ? Map.of() : p.substitutions();
        placed(p, SchematicLibrary::covers, (ids, rx, ry, rz) -> ids).forEach((c, id) -> out.put(c, swaps.getOrDefault(id, id)));
        return out;
    }

    /** How the values carried per cell turn with a shape: block states do, ids do not. */
    private interface Turner<T> {
        Map<Cell, T> turn(Map<Cell, T> values, double rx, double ry, double rz);
    }

    /** What the design's schematics carry per cell ({@code carried}: by schematic name), where it ends up in the shape. */
    private static <T> Map<Cell, T> placed(ShapeParams p, Function<String, Map<Cell, T>> carried, Turner<T> turner) {
        Map<Cell, T> out = new HashMap<>();
        if (usesSavedBlocks(p)) out.putAll(carried.apply(p.schematic()));
        for (ShapeParams.Part part : p.parts()) {
            ShapeParams s = part.shape();
            if (!usesSavedBlocks(s)) continue;
            Map<Cell, T> states = carried.apply(s.schematic());
            // Each part turns on its own before it is placed at its offset
            if (rotated(s)) states = turned(ShapeGenerator.single(s, SchematicLibrary::cells), states, s, null, turner);
            states.forEach((c, state) -> out.put(new Cell(c.x() + part.x(), c.y() + part.y(), c.z() + part.z()), state));
        }
        if (out.isEmpty()) return out;
        // Then the whole combination is turned and anchored, taking the blocks with it
        return rotated(p) || anchored(p) || SchematicCrop.active(p)
                ? turned(ShapeGenerator.assemble(p, SchematicLibrary::cells).keySet(), out, p, p, turner) : out;
    }

    private static <T> Map<Cell, T> turned(Collection<Cell> cells, Map<Cell, T> states, ShapeParams turn,
                                           ShapeParams anchor, Turner<T> turner) {
        double rx = turn.get(ShapeType.ROTATE_X), ry = turn.get(ShapeType.ROTATE_Y), rz = turn.get(ShapeType.ROTATE_Z);
        return ShapeGenerator.follow(cells, turner.turn(states, rx, ry, rz), rx, ry, rz, anchor);
    }

    private static boolean anchored(ShapeParams p) {
        return p.getInt(ShapeType.ANCHOR) != 0 || p.getInt(ShapeType.ANCHOR_X) != 0
                || p.getInt(ShapeType.ANCHOR_Y) != 0 || p.getInt(ShapeType.ANCHOR_Z) != 0;
    }

    /**
     * Remaps block types in {@code blocks} according to {@code substitutions} ({@code oldBlockId -> newBlockId}),
     * copying every matching {@link Property} (facing, half, slab type, axis, waterlogged, etc.) to the target block.
     */
    public static Map<Cell, BlockState> applySubstitutions(Map<Cell, BlockState> blocks, Map<String, String> substitutions) {
        if (blocks.isEmpty() || substitutions == null || substitutions.isEmpty()) return blocks;
        Map<Block, Block> byBlock = new HashMap<>();
        for (var e : substitutions.entrySet()) {
            Block from = blockOf(e.getKey());
            Block to = blockOf(e.getValue());
            if (from != null && to != null && from != to) byBlock.put(from, to);
        }
        if (byBlock.isEmpty()) return blocks;
        Map<BlockState, BlockState> stateCache = new HashMap<>();
        Map<Cell, BlockState> out = new HashMap<>(blocks.size());
        for (var e : blocks.entrySet()) {
            BlockState orig = e.getValue();
            Block target = byBlock.get(orig.getBlock());
            if (target == null) {
                out.put(e.getKey(), orig);
            } else {
                out.put(e.getKey(), stateCache.computeIfAbsent(orig, s -> substitute(s, target)));
            }
        }
        return out;
    }

    /** Replaces {@code original}'s block with {@code target}, preserving every shared blockstate property. */
    public static BlockState substitute(BlockState original, Block target) {
        BlockState out = target.defaultBlockState();
        for (Property<?> prop : original.getProperties()) {
            out = copyProperty(original, out, prop);
        }
        return out;
    }

    private static <T extends Comparable<T>> BlockState copyProperty(BlockState from, BlockState to, Property<T> prop) {
        return to.hasProperty(prop) ? to.setValue(prop, from.getValue(prop)) : to;
    }

    private static Block blockOf(String id) {
        ResourceLocation rl = ResourceLocation.tryParse(id);
        if (rl == null) return null;
        Block b = BuiltInRegistries.BLOCK.get(rl);
        return b == Blocks.AIR ? null : b;
    }

    public static boolean usesSavedBlocks(ShapeParams p) {
        return p.type() == ShapeType.SCHEMATIC && p.getInt(USE_SAVED_BLOCKS) == 1;
    }

    private static boolean rotated(ShapeParams p) {
        return p.get(ShapeType.ROTATE_X) % 360 != 0 || p.get(ShapeType.ROTATE_Y) % 360 != 0 || p.get(ShapeType.ROTATE_Z) % 360 != 0;
    }
}
