package io.github.watdafawx.shapewright.editor;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Finds the matching slab and stairs of a block from registry names, so modded material families work too.
 * Choosing a slab or stair directly also finds its full block and counterpart.
 */
public record StepMaterial(Block full, @Nullable Block slab, @Nullable Block stairs) {

    private static final Map<Block, StepMaterial> CACHE = new ConcurrentHashMap<>();

    public boolean hasSlab() {
        return slab != null;
    }

    public boolean hasStairs() {
        return stairs != null;
    }

    public boolean hasAny() {
        return slab != null || stairs != null;
    }

    /** The block state for a step piece, falling back to the full block if a piece is absent. */
    public BlockState state(SurfaceSteps.Step step) {
        return switch (step.kind()) {
            case FULL -> fullState();
            case SLAB -> slab != null
                    ? slab.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM)
                    : fullState();
            case STAIR -> stairs != null
                    ? stairs.defaultBlockState()
                    .setValue(StairBlock.FACING, step.facing())
                    .setValue(StairBlock.HALF, Half.BOTTOM)
                    .setValue(StairBlock.SHAPE, step.shape())
                    : fullState();
        };
    }

    public BlockState fullState() {
        if (full instanceof SlabBlock) return full.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.DOUBLE);
        return full.defaultBlockState();
    }

    public static StepMaterial of(Block block) {
        return CACHE.computeIfAbsent(block, StepMaterial::find);
    }

    public static @Nullable StepMaterial of(@Nullable ResourceLocation id) {
        if (id == null || !BuiltInRegistries.BLOCK.containsKey(id)) return null;
        return of(BuiltInRegistries.BLOCK.get(id));
    }

    /**
     * Name stems to try with {@code _slab} and {@code _stairs}, most specific first.
     * Examples: {@code stone_bricks -> [stone_bricks, stone_brick]}, {@code oak_planks -> [oak_planks, oak]},
     * {@code quartz_block -> [quartz_block, quartz]}, {@code oak_stairs -> [oak]}.
     */
    public static List<String> candidateStems(String path) {
        Set<String> stems = new LinkedHashSet<>();
        if (path.endsWith("_stairs") && path.length() > 7) {
            stems.add(path.substring(0, path.length() - 7));
            return new ArrayList<>(stems);
        }
        if (path.endsWith("_slab") && path.length() > 5) {
            stems.add(path.substring(0, path.length() - 5));
            return new ArrayList<>(stems);
        }
        stems.add(path);
        for (String suffix : new String[]{"_planks", "_block"}) {
            if (path.endsWith(suffix) && path.length() > suffix.length()) {
                stems.add(path.substring(0, path.length() - suffix.length()));
            }
        }
        if (path.endsWith("s") && path.length() > 1) {
            stems.add(path.substring(0, path.length() - 1));
        }
        return new ArrayList<>(stems);
    }

    /** Full-block paths to try when the player picked a slab or stair directly. */
    public static List<String> fullBlockCandidates(String stem) {
        return List.of(stem, stem + "s", stem + "_planks", stem + "_block", stem + "_bricks", stem + "_tiles");
    }

    private static StepMaterial find(Block block) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        String ns = id.getNamespace(), path = id.getPath();
        List<String> stems = candidateStems(path);

        Block slab = block instanceof SlabBlock ? block : lookup(ns, stems, "_slab", SlabBlock.class);
        Block stairs = block instanceof StairBlock ? block : lookup(ns, stems, "_stairs", StairBlock.class);
        Block full = block;
        if (block instanceof SlabBlock || block instanceof StairBlock) {
            Block found = lookupFull(ns, stems.getFirst());
            if (found != null) full = found;
            else if (slab != null) full = slab;
        }
        return new StepMaterial(full, slab, stairs);
    }

    private static @Nullable Block lookup(String namespace, List<String> stems, String suffix, Class<? extends Block> type) {
        for (String stem : stems) {
            ResourceLocation candidate = ResourceLocation.tryBuild(namespace, stem + suffix);
            if (candidate == null || !BuiltInRegistries.BLOCK.containsKey(candidate)) continue;
            Block found = BuiltInRegistries.BLOCK.get(candidate);
            if (type.isInstance(found)) return found;
        }
        return null;
    }

    private static @Nullable Block lookupFull(String namespace, String stem) {
        for (String path : fullBlockCandidates(stem)) {
            ResourceLocation candidate = ResourceLocation.tryBuild(namespace, path);
            if (candidate == null || !BuiltInRegistries.BLOCK.containsKey(candidate)) continue;
            Block found = BuiltInRegistries.BLOCK.get(candidate);
            if (!(found instanceof SlabBlock) && !(found instanceof StairBlock)
                    && !EditRequest.isTwoBlocks(found.defaultBlockState())) {
                return found;
            }
        }
        return null;
    }
}
