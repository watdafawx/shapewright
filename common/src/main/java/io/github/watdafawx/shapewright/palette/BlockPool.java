package io.github.watdafawx.shapewright.palette;

import io.github.watdafawx.shapewright.palette.PaletteSuggester.Swatch;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Fallable;
import net.minecraft.world.level.block.InfestedBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

/**
 * Which blocks a palette may use, in any modpack. A block is "architectural" when its default state is a plain
 * solid building block: full collision cube, drawn as a model, no block entity, breakable, not falling, not air,
 * fluid, leaves, ore or a hazard (TNT, infested). Works from block properties, so modded blocks need no list;
 * a short name list only catches functional and terrain blocks that look like building blocks.
 * <p>
 * The rules themselves ({@link #accepts}) are pure and work on {@link Traits}, so they are unit tested without
 * a game. The adapters read traits from the block registry, recipes from the level and counts from the player.
 */
public final class BlockPool {

    /** Where the palette's blocks may come from. */
    public enum Source {
        /** Every architectural block in the game. */
        ALL_ARCHITECTURAL,
        /** Blocks some recipe makes (crafting, smelting, stonecutting, ...), read from the level's recipes. */
        CRAFTABLE,
        /** Blocks the player has right now (inventory, plus whatever {@link #registerAvailability} adds, e.g. ME). */
        AVAILABLE;

        public String getNameKey() {
            return "shapewright.palette.source." + name().toLowerCase(Locale.ROOT);
        }
    }

    /** Light level from which a full block counts as a light for the accent slot. */
    public static final int EMISSIVE_LIGHT = 12;

    /** What the filter needs to know about a block; read from its default state, or written by hand in tests. */
    public record Traits(String id, boolean fullCube, boolean modelShape, boolean blockEntity, float destroyTime,
                         boolean falling, boolean air, boolean fluid, boolean leaves, boolean ore, boolean hazard,
                         int lightEmission) {

        /** A plain solid building block (tests). */
        public static Traits solid(String id) {
            return solid(id, 0);
        }

        /** A plain solid block giving off light (tests). */
        public static Traits solid(String id, int light) {
            return new Traits(id, true, true, false, 1.5f, false, false, false, false, false, false, light);
        }
    }

    /** Adds what a player has somewhere (an ME network, a backpack mod) to the {@link Source#AVAILABLE} counts. */
    @FunctionalInterface
    public interface AvailabilityProvider {
        void collect(Player player, Map<Item, Integer> counts);
    }

    /** Whole name parts of functional, hazardous or technical blocks that look like building blocks. */
    private static final Set<String> EXCLUDED_TOKENS = Set.of(
            "tnt", "infested", "spawner", "barrier", "jigsaw", "command", "structure", "ore", "ores",
            "slime", "honey", "sponge", "magma", "budding", "coral", "sculk", "observer", "dispenser", "dropper",
            "piston", "target", "jukebox", "furnace", "smoker", "crafter", "crafting", "loom", "lectern",
            "composter", "hive", "nest", "vault", "spawning", "reinforced", "debug", "test");
    /** Vanilla terrain and storage blocks: building blocks by shape, but not what a builder means by one. */
    private static final Set<String> EXCLUDED_PATHS = Set.of(
            "dirt", "coarse_dirt", "rooted_dirt", "grass_block", "podzol", "mycelium", "farmland", "dirt_path",
            "snow_block", "clay", "mud", "ice", "frosted_ice", "melon", "pumpkin", "carved_pumpkin", "note_block",
            "cartography_table", "fletching_table", "smithing_table", "redstone_block", "redstone_lamp",
            "diamond_block", "emerald_block", "lapis_block", "gold_block", "netherite_block", "coal_block",
            "raw_iron_block", "raw_gold_block", "raw_copper_block", "ancient_debris", "dried_kelp_block",
            "bedrock", "end_portal_frame", "reinforced_deepslate");

    private static final List<AvailabilityProvider> PROVIDERS = new CopyOnWriteArrayList<>();
    private static final Map<Item, Traits> TRAITS = new ConcurrentHashMap<>();

    private static WeakReference<RecipeManager> craftableFor = new WeakReference<>(null);
    private static int craftableRecipeCount = -1;
    private static Set<Item> craftable = Set.of();

    private BlockPool() {}

    // -------------------------------------------------------------------------
    // Rules (pure)
    // -------------------------------------------------------------------------

    /** A plain solid building block, by properties first and a short name list second. */
    public static boolean isArchitectural(Traits t) {
        if (t == null || t.air() || t.fluid() || t.leaves() || t.ore() || t.hazard() || t.falling()) return false;
        if (!t.fullCube() || !t.modelShape() || t.blockEntity() || t.destroyTime() < 0) return false;
        return !nameExcluded(t.id());
    }

    /** A full building block bright enough to light a room ({@link #EMISSIVE_LIGHT} or more). */
    public static boolean isEmissive(Traits t) {
        return isArchitectural(t) && t.lightEmission() >= EMISSIVE_LIGHT;
    }

    /**
     * True for the functional, terrain and storage blocks the property checks cannot tell apart, and for glazed
     * terracotta, whose busy arrow faces fight any floor pattern.
     */
    public static boolean nameExcluded(String id) {
        String path = path(id);
        if (path.contains("infested") || path.contains("glazed_terracotta")
                || (EXCLUDED_PATHS.contains(path) && "minecraft".equals(namespace(id)))) return true;
        for (String token : path.split("_")) if (EXCLUDED_TOKENS.contains(token)) return true;
        return false;
    }

    /** True when there is no mod filter, or the id's namespace is that mod. */
    public static boolean matchesMod(String id, @Nullable String modFilter) {
        return modFilter == null || modFilter.isBlank() || namespace(id).equalsIgnoreCase(modFilter.trim());
    }

    /**
     * The whole rule for one block.
     *
     * @param emissive true to accept only lights (for the accent slot), false to accept only non-lights
     * @param allowed  the source's rule on the block's id (craftable, available), null for any
     */
    public static boolean accepts(Traits t, @Nullable String modFilter, @Nullable Predicate<String> allowed, boolean emissive) {
        if (!isArchitectural(t) || !matchesMod(t.id(), modFilter)) return false;
        if ((t.lightEmission() >= EMISSIVE_LIGHT) != emissive) return false;
        return allowed == null || allowed.test(t.id());
    }

    public static String namespace(String id) {
        return PaletteSuggester.namespace(id);
    }

    public static String path(String id) {
        return PaletteSuggester.path(id);
    }

    // -------------------------------------------------------------------------
    // Game adapters
    // -------------------------------------------------------------------------

    /** The traits of a block item's default state (cached; the registry does not change in a session). */
    public static Traits traitsOf(Item item) {
        return TRAITS.computeIfAbsent(item, i -> {
            String id = BuiltInRegistries.ITEM.getKey(i).toString();
            if (!(i instanceof BlockItem bi)) return new Traits(id, false, false, false, -1, false, true, false, false, false, false, 0);
            return traitsOf(bi.getBlock(), id);
        });
    }

    private static Traits traitsOf(Block block, String id) {
        BlockState state = block.defaultBlockState();
        try {
            return new Traits(id,
                    state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO),
                    state.getRenderShape() == RenderShape.MODEL,
                    state.hasBlockEntity(),
                    state.getDestroySpeed(EmptyBlockGetter.INSTANCE, BlockPos.ZERO),
                    block instanceof Fallable,
                    state.isAir(),
                    block instanceof LiquidBlock || !state.getFluidState().isEmpty(),
                    block instanceof LeavesBlock || state.is(BlockTags.LEAVES),
                    state.is(Tags.ORES),
                    block instanceof TntBlock || block instanceof InfestedBlock,
                    state.getLightEmission());
        } catch (RuntimeException e) {
            // A block whose shape needs a real level: leave it out
            return new Traits(id, false, false, true, -1, false, false, false, false, false, true, 0);
        }
    }

    /** Lets compat code (e.g. AE2) add stored counts to {@link Source#AVAILABLE}. */
    public static void registerAvailability(AvailabilityProvider provider) {
        PROVIDERS.add(provider);
    }

    /** What the player has: their inventory plus every registered provider. */
    public static Map<Item, Integer> availableCounts(Player player) {
        Map<Item, Integer> counts = new HashMap<>();
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty()) counts.merge(stack.getItem(), stack.getCount(), Integer::sum);
        }
        for (AvailabilityProvider p : PROVIDERS) {
            try {
                p.collect(player, counts);
            } catch (RuntimeException ignored) {
                // A provider that fails (network gone) adds nothing
            }
        }
        return counts;
    }

    /**
     * Every item some recipe in the level makes. Cached per recipe manager (one per world/connection) and
     * recipe count, so a reload is noticed.
     */
    public static synchronized Set<Item> craftable(RecipeManager recipes, HolderLookup.Provider registries) {
        var all = recipes.getRecipes();
        if (craftableFor.get() == recipes && craftableRecipeCount == all.size()) return craftable;
        Set<Item> out = new HashSet<>();
        for (RecipeHolder<?> holder : all) {
            try {
                ItemStack result = holder.value().getResultItem(registries);
                if (result != null && !result.isEmpty()) out.add(result.getItem());
            } catch (RuntimeException ignored) {
                // Some modded recipes compute their result from inputs
            }
        }
        craftable = Collections.unmodifiableSet(out);
        craftableFor = new WeakReference<>(recipes);
        craftableRecipeCount = all.size();
        return craftable;
    }

    /** Forgets the craftable cache (e.g. on leaving a world). */
    public static synchronized void invalidate() {
        craftableFor = new WeakReference<>(null);
        craftableRecipeCount = -1;
        craftable = Set.of();
    }

    /**
     * The rule a source puts on items. {@code null} means no rule. Without a player, {@link Source#AVAILABLE}
     * allows nothing and {@link Source#CRAFTABLE} cannot be checked, so it allows everything.
     */
    public static @Nullable Predicate<Item> allowed(Source source, @Nullable Player player) {
        return switch (source) {
            case ALL_ARCHITECTURAL -> null;
            case CRAFTABLE -> {
                if (player == null) yield null;
                Level level = player.level();
                Set<Item> set = craftable(level.getRecipeManager(), level.registryAccess());
                yield set::contains;
            }
            case AVAILABLE -> player == null ? i -> false : available(availableCounts(player), 1);
        };
    }

    /** Hook for {@link Source#AVAILABLE} from a known set of items (e.g. what an ME network lists). */
    public static Predicate<Item> available(Set<Item> items) {
        return items::contains;
    }

    /** Hook for {@link Source#AVAILABLE} from counts: an item needs at least {@code minCount}. */
    public static Predicate<Item> available(Map<Item, Integer> counts, int minCount) {
        return item -> counts.getOrDefault(item, 0) >= Math.max(1, minCount);
    }

    /**
     * The colored blocks that pass the rules.
     *
     * @param colors   item to 0xRRGGBB, usually {@link BlockColorCache#distinctColors()}
     * @param allowed  the source's rule, from {@link #allowed} or {@link #available}; null for any
     * @param emissive true for lights only, false for everything but lights
     */
    public static Map<Item, Integer> filter(Map<Item, Integer> colors, @Nullable String modFilter,
                                            @Nullable Predicate<Item> allowed, boolean emissive) {
        Map<Item, Integer> out = new LinkedHashMap<>();
        for (var e : colors.entrySet()) {
            Item item = e.getKey();
            if (allowed != null && !allowed.test(item)) continue;
            if (accepts(traitsOf(item), modFilter, null, emissive)) out.put(item, e.getValue());
        }
        return out;
    }

    /** {@link #filter} with the rule of a source for this player. */
    public static Map<Item, Integer> colors(Map<Item, Integer> colors, Source source, @Nullable String modFilter,
                                            @Nullable Player player, boolean emissive) {
        return filter(colors, modFilter, allowed(source, player), emissive);
    }

    /**
     * Every light in the game (any mod), whether or not its color is known. For the accent slot when the color
     * scan has not seen a modded light yet.
     */
    public static List<Item> discoverEmissive(@Nullable String modFilter) {
        List<Item> out = new ArrayList<>();
        for (Item item : BuiltInRegistries.ITEM) {
            if (item instanceof BlockItem && accepts(traitsOf(item), modFilter, null, true)) out.add(item);
        }
        return out;
    }

    /** Swatches for {@link PaletteSuggester} from an item → color map. */
    public static List<Swatch> swatches(Map<Item, Integer> colors) {
        List<Swatch> out = new ArrayList<>(colors.size());
        colors.forEach((item, rgb) -> out.add(new Swatch(BuiltInRegistries.ITEM.getKey(item).toString(), rgb)));
        return out;
    }

    /** Block tags, created on first use so the pure rules never touch the registries. */
    private static final class Tags {
        static final TagKey<Block> ORES = TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath("c", "ores"));
    }
}
