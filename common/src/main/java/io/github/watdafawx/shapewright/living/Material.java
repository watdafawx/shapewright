package io.github.watdafawx.shapewright.living;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * A block family built around one full block ("stone_bricks" brings its stairs, slab and wall). Found by
 * name, so modded families work too; anything a family lacks falls back to its closest member.
 */
public record Material(Block base, Block accent, Block stairs, Block slab, Block wall, Block fence, Block gate,
                       Block log, Block door) {

    private static final Map<Block, Material> CACHE = new ConcurrentHashMap<>();

    /** Offered in creative, and first in the list in survival when owned. */
    private static final String[] COMMON = {
            "stone_bricks", "cobblestone", "mossy_stone_bricks", "deepslate_bricks", "deepslate_tiles",
            "polished_blackstone_bricks", "bricks", "mud_bricks", "sandstone", "quartz_block", "prismarine_bricks",
            "tuff_bricks", "andesite", "oak_planks", "spruce_planks", "dark_oak_planks", "birch_planks",
            "mangrove_planks", "cherry_planks", "bamboo_planks"};

    public static List<Block> common() {
        List<Block> out = new ArrayList<>(COMMON.length);
        for (String name : COMMON) {
            Block b = BuiltInRegistries.BLOCK.get(ResourceLocation.withDefaultNamespace(name));
            if (b != Blocks.AIR) out.add(b);
        }
        return out;
    }

    /** Whether a build may be made of this: a plain full block that stays where it is put. */
    public static boolean isValidBase(Block block) {
        if (block.asItem() == Items.AIR || block instanceof EntityBlock || block instanceof Fallable) return false;
        BlockState state = block.defaultBlockState();
        return block.defaultDestroyTime() >= 0
                && state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
    }

    public static Material of(ResourceLocation id) {
        Block block = BuiltInRegistries.BLOCK.get(id);
        return of(isValidBase(block) ? block : Blocks.STONE_BRICKS);
    }

    public static Material of(Block base) {
        return CACHE.computeIfAbsent(base, Material::find);
    }

    private static Material find(Block base) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(base);
        String ns = id.getNamespace(), name = id.getPath();
        // stone_bricks -> stone_brick, oak_planks -> oak, quartz_block -> quartz
        List<String> stems = new ArrayList<>();
        stems.add(name);
        for (String suffix : new String[]{"_planks", "_block", "s"}) {
            if (name.endsWith(suffix)) stems.add(name.substring(0, name.length() - suffix.length()));
        }
        boolean wood = name.endsWith("_planks");

        Block stairs = member(ns, stems, "_stairs", b -> b instanceof StairBlock);
        Block slab = member(ns, stems, "_slab", b -> b instanceof SlabBlock);
        Block wall = member(ns, stems, "_wall", b -> b instanceof WallBlock);
        Block fence = member(ns, stems, "_fence", b -> b instanceof FenceBlock);
        Block gate = member(ns, stems, "_fence_gate", b -> b instanceof FenceGateBlock);
        Block door = member(ns, stems, "_door", b -> b instanceof DoorBlock);
        Block log = null;
        if (wood) {
            for (String suffix : new String[]{"_log", "_stem", "_block"}) {
                if (log == null) log = member(ns, stems, suffix, b -> b instanceof RotatedPillarBlock);
            }
        } else {
            for (String prefix : new String[]{"chiseled_", "polished_", "cut_"}) {
                if (log == null) log = prefixed(ns, prefix, stems);
            }
        }
        Block accent = prefixed(ns, "mossy_", stems);
        if (accent == null) accent = prefixed(ns, "cracked_", stems);

        if (stairs == null) stairs = base;
        if (slab == null) slab = base;
        // Wood has fences, stone has walls: each stands in for the other
        Block anyWall = wall != null ? wall : fence != null ? fence : base;
        Block anyFence = fence != null ? fence : wall != null ? wall : base;
        return new Material(base, accent != null ? accent : base, stairs, slab, anyWall, anyFence,
                gate != null ? gate : anyFence, log != null ? log : base, door != null ? door : Blocks.OAK_DOOR);
    }

    private static @Nullable Block member(String ns, List<String> stems, String suffix, Predicate<Block> type) {
        for (String stem : stems) {
            Block b = lookup(ns, stem + suffix);
            if (b != null && type.test(b)) return b;
        }
        return null;
    }

    private static @Nullable Block prefixed(String ns, String prefix, List<String> stems) {
        for (String stem : stems) {
            Block b = lookup(ns, prefix + stem);
            if (b == null) b = lookup(ns, prefix + stem + "s");
            if (b != null && isValidBase(b)) return b;
        }
        return null;
    }

    private static @Nullable Block lookup(String ns, String path) {
        ResourceLocation id = ResourceLocation.tryBuild(ns, path);
        return id != null && BuiltInRegistries.BLOCK.containsKey(id) ? BuiltInRegistries.BLOCK.get(id) : null;
    }

    public ResourceLocation id() {
        return BuiltInRegistries.BLOCK.getKey(base);
    }

    /** The block state for a generated cell (fence, wall and pane connections are filled in by {@link Blueprint}). */
    public BlockState state(Piece piece) {
        Direction facing = piece.facing().getAxis().isHorizontal() ? piece.facing() : Direction.NORTH;
        return switch (piece.part()) {
            case BASE -> base.defaultBlockState();
            case ACCENT -> accent.defaultBlockState();
            case STAIRS -> stairs(stairs, base, facing, piece.top());
            case SLAB -> slab(slab, base, piece.top());
            case WALL -> wall.defaultBlockState();
            case FENCE -> fence.defaultBlockState();
            case GATE -> gate instanceof FenceGateBlock
                    ? gate.defaultBlockState().setValue(FenceGateBlock.FACING, facing) : gate.defaultBlockState();
            case LOG -> log instanceof RotatedPillarBlock
                    ? log.defaultBlockState().setValue(RotatedPillarBlock.AXIS, piece.facing().getAxis()) : log.defaultBlockState();
            case PANE -> Blocks.GLASS_PANE.defaultBlockState();
            case DOOR -> door.defaultBlockState()
                    .setValue(DoorBlock.FACING, facing)
                    .setValue(DoorBlock.HINGE, DoorHingeSide.LEFT)
                    .setValue(DoorBlock.HALF, piece.top() ? DoubleBlockHalf.UPPER : DoubleBlockHalf.LOWER);
            case LAMP -> Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, piece.top());
            case RUNNER -> Blocks.RED_NETHER_BRICKS.defaultBlockState();
            case RUNNER_STAIRS -> stairs(Blocks.RED_NETHER_BRICK_STAIRS, Blocks.RED_NETHER_BRICKS, facing, piece.top());
            case RUNNER_SLAB -> slab(Blocks.RED_NETHER_BRICK_SLAB, Blocks.RED_NETHER_BRICKS, piece.top());
        };
    }

    private static BlockState stairs(Block block, Block fallback, Direction facing, boolean top) {
        if (!(block instanceof StairBlock)) return fallback.defaultBlockState();
        return block.defaultBlockState().setValue(StairBlock.FACING, facing)
                .setValue(StairBlock.HALF, top ? Half.TOP : Half.BOTTOM);
    }

    private static BlockState slab(Block block, Block fallback, boolean top) {
        if (!(block instanceof SlabBlock)) return fallback.defaultBlockState();
        return block.defaultBlockState().setValue(SlabBlock.TYPE, top ? SlabType.TOP : SlabType.BOTTOM);
    }
}
