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

/**
 * The blocks schematics were saved with, placed where they end up in the finished shape (offsets
 * relative to the anchor, like {@link ShapeGenerator}'s cells), with any {@link ShapeParams#substitutions()}
 * applied while preserving matching blockstate properties. Only schematics set to use their saved
 * blocks count. Turned shapes keep them, with facings turned to match (see {@link StateTurns}).
 */
public final class ShapeMaterials {

    public static final String USE_SAVED_BLOCKS = "schematic_blocks";

    private ShapeMaterials() {}

    public static Map<Cell, BlockState> of(ShapeParams p) {
        Map<Cell, BlockState> out = new HashMap<>();
        if (usesSavedBlocks(p)) out.putAll(SchematicLibrary.states(p.schematic()));
        for (ShapeParams.Part part : p.parts()) {
            ShapeParams s = part.shape();
            if (!usesSavedBlocks(s)) continue;
            Map<Cell, BlockState> states = SchematicLibrary.states(s.schematic());
            // Each part turns on its own before it is placed at its offset
            if (rotated(s)) states = turned(ShapeGenerator.single(s, SchematicLibrary::cells), states, s, null);
            states.forEach((c, state) -> out.put(new Cell(c.x() + part.x(), c.y() + part.y(), c.z() + part.z()), state));
        }
        if (out.isEmpty()) return out;
        // Then the whole combination is turned and anchored, taking the blocks with it
        Map<Cell, BlockState> placed = rotated(p) || anchored(p) || SchematicCrop.active(p)
                ? turned(ShapeGenerator.assemble(p, SchematicLibrary::cells).keySet(), out, p, p) : out;
        return applySubstitutions(placed, p.substitutions());
    }

    private static Map<Cell, BlockState> turned(Collection<Cell> cells, Map<Cell, BlockState> states, ShapeParams turn,
                                                ShapeParams anchor) {
        double rx = turn.get(ShapeType.ROTATE_X), ry = turn.get(ShapeType.ROTATE_Y), rz = turn.get(ShapeType.ROTATE_Z);
        return ShapeGenerator.follow(cells, StateTurns.apply(states, rx, ry, rz), rx, ry, rz, anchor);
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
