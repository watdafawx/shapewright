package io.github.watdafawx.shapewright.palette;

import io.github.watdafawx.shapewright.palette.PaletteSuggester.Role;
import io.github.watdafawx.shapewright.palette.PaletteSuggester.Swatch;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/**
 * Generates harmonious 5-slot architectural palettes ({@code [base, primary, secondary, trim, accent]})
 * either completely at random or matched to any locked anchor slots (e.g. Base and Primary, or any subset).
 * <p>
 * Uses {@link PaletteSuggester}'s CIELAB roles (70/20/10: calm base, close-value secondary, crisp trim,
 * matched accent) on the blocks {@link BlockPool} allows, so it works with any modpack, only craftable blocks or
 * only what the player has. The accent prefers one of the pack's lights. Client-side (reads the color scan).
 */
public final class SurfacePaletteGenerator {

    public static final int SLOTS = 5;
    private static final int BASE = 0, PRIMARY = 1, SECONDARY = 2, TRIM = 3, ACCENT = 4;
    /** How often the accent is a light (when the pool has one). */
    private static final float LIGHT_ACCENT_CHANCE = 0.75f;
    /** Hue turns for the primary: same family, neighbors, opposite. */
    private static final double[] HARMONY_SHIFTS = {0, 0, 28, -28, 180, 150, -150};

    private SurfacePaletteGenerator() {}

    /**
     * Generates a 5-slot palette from every architectural block. Any slot with {@code locked[i] == true} is
     * preserved verbatim; unlocked slots are chosen to harmonize with the locked anchors (or a random calm base
     * if none are locked).
     */
    public static String[] generate(String[] current, boolean[] locked, Random rng) {
        return generate(current, locked, BlockPool.Source.ALL_ARCHITECTURAL, null, rng);
    }

    /**
     * Like {@link #generate(String[], boolean[], Random)}, from the blocks of {@code source} (for the local
     * player) and, when {@code modFilter} is set, of that mod only (e.g. {@code "create"}).
     */
    public static String[] generate(String[] current, boolean[] locked, BlockPool.Source source,
                                    @Nullable String modFilter, Random rng) {
        return generate(current, locked, BlockPool.allowed(source, localPlayer()), modFilter, rng);
    }

    /**
     * Like {@link #generate(String[], boolean[], Random)}, from the blocks {@code allowed} accepts (null for
     * any), e.g. {@link BlockPool#available(Map, int)} with counts from an ME network.
     */
    public static String[] generate(String[] current, boolean[] locked, @Nullable Predicate<Item> allowed,
                                    @Nullable String modFilter, Random rng) {
        Map<Item, Integer> colors = BlockColorCache.distinctColors();
        List<Swatch> pool = BlockPool.swatches(BlockPool.filter(colors, modFilter, allowed, false));
        List<Swatch> lights = BlockPool.swatches(BlockPool.filter(colors, modFilter, allowed, true));
        return compose(current, locked, pool, lights, SurfacePaletteGenerator::rgbOf, rng);
    }

    /**
     * The palette rules on plain swatches (pure; what {@code generate} runs).
     *
     * @param pool   building blocks to choose from (no lights)
     * @param lights light blocks for the accent; may be empty
     * @param rgbOf  colors of locked blocks that may not be in the pools
     * @return a copy of {@code current} (at least 5 long) with every unlocked slot filled where a block fits;
     *         a slot nothing fits keeps its current block
     */
    public static String[] compose(String[] current, boolean[] locked, List<Swatch> pool, List<Swatch> lights,
                                   ToIntFunction<String> rgbOf, Random rng) {
        String[] out = Arrays.copyOf(current, Math.max(SLOTS, current.length));
        if (pool.isEmpty() && lights.isEmpty()) return out;

        Map<String, Integer> known = new HashMap<>();
        for (Swatch w : pool) known.put(w.id(), w.rgb());
        for (Swatch w : lights) known.put(w.id(), w.rgb());
        ToIntFunction<String> color = id -> known.containsKey(id) ? known.get(id) : rgbOf.applyAsInt(id);

        Swatch[] slot = new Swatch[SLOTS];
        List<Swatch> picked = new ArrayList<>();
        String anchor = null;
        for (int i = 0; i < SLOTS; i++) {
            if (isLocked(locked, i) && out[i] != null && !out[i].isEmpty()) {
                slot[i] = new Swatch(out[i], color.applyAsInt(out[i]));
                picked.add(slot[i]);
                if (anchor == null) anchor = out[i];
            }
        }

        // Base: locked, derived from the first locked block, or a random calm block
        if (slot[BASE] == null) {
            if (anchor != null) {
                double[] a = PaletteSuggester.lch(PaletteSuggester.lab(color.applyAsInt(anchor)));
                slot[BASE] = PaletteSuggester.pickRole(Role.BASE, PaletteSuggester.roleTarget(Role.BASE, a, 0), a[0], pool, picked, anchor, rng);
            } else {
                slot[BASE] = randomCalm(pool, rng);
            }
            if (slot[BASE] != null) {
                picked.add(slot[BASE]);
                if (anchor == null) anchor = slot[BASE].id();
            }
        }
        if (slot[BASE] == null) return out;
        double[] b = PaletteSuggester.lch(PaletteSuggester.lab(slot[BASE].rgb()));
        double shift = HARMONY_SHIFTS[rng.nextInt(HARMONY_SHIFTS.length)];

        if (slot[PRIMARY] == null) slot[PRIMARY] = pick(Role.PRIMARY, PaletteSuggester.roleTarget(Role.PRIMARY, b, shift), b[0], pool, picked, anchor, rng);
        if (slot[SECONDARY] == null) slot[SECONDARY] = pick(Role.SECONDARY, PaletteSuggester.roleTarget(Role.SECONDARY, b, 0), b[0], pool, picked, anchor, rng);
        // The trim contrasts with the base, the field it frames
        if (slot[TRIM] == null) slot[TRIM] = pick(Role.TRIM, PaletteSuggester.roleTarget(Role.TRIM, b, 0), b[0], pool, picked, anchor, rng);
        if (slot[ACCENT] == null) {
            double[] p = slot[PRIMARY] != null ? PaletteSuggester.lch(PaletteSuggester.lab(slot[PRIMARY].rgb())) : b;
            double accentHue = p[1] >= 6 ? p[2] : b[2];
            if (!lights.isEmpty() && (pool.isEmpty() || rng.nextFloat() < LIGHT_ACCENT_CHANCE)) {
                // Lights: the one nearest the palette's hue, bright
                slot[ACCENT] = pick(Role.ACCENT, new double[]{78, 40, accentHue}, b[0], lights, picked, anchor, rng);
            }
            if (slot[ACCENT] == null) {
                double[] t = PaletteSuggester.roleTarget(Role.ACCENT, new double[]{b[0], p[1], accentHue}, rng.nextBoolean() ? 0 : 180);
                slot[ACCENT] = pick(Role.ACCENT, t, b[0], pool, picked, anchor, rng);
            }
        }

        for (int i = 0; i < SLOTS; i++) if (!isLocked(locked, i) && slot[i] != null) out[i] = slot[i].id();
        return out;
    }

    // -------------------------------------------------------------------------
    // Survival stock
    // -------------------------------------------------------------------------

    /**
     * Swaps every slot the player is short of for the nearest block (CIELAB, preferring the slot's material family)
     * that they have enough of, from their inventory and any registered {@link BlockPool.AvailabilityProvider}.
     *
     * @param need blocks each slot places
     * @return see {@link #swapMissing(String[], int[], Map, List, List, ToIntFunction)}
     */
    public static String[] swapMissing(String[] current, int[] need, Player player) {
        Map<Item, Integer> counts = BlockPool.availableCounts(player);
        Map<String, Integer> have = new HashMap<>();
        counts.forEach((item, n) -> have.merge(BuiltInRegistries.ITEM.getKey(item).toString(), n, Integer::sum));
        Map<Item, Integer> colors = BlockColorCache.distinctColors();
        Predicate<Item> inStock = BlockPool.available(counts, 1);
        List<Swatch> pool = BlockPool.swatches(BlockPool.filter(colors, null, inStock, false));
        List<Swatch> lights = BlockPool.swatches(BlockPool.filter(colors, null, inStock, true));
        return swapMissing(current, need, have, pool, lights, SurfacePaletteGenerator::rgbOf);
    }

    /**
     * The pure rule behind {@link #swapMissing(String[], int[], Player)}. A slot is short when it places blocks
     * ({@code need[i] > 0}) and {@code have} holds fewer of its block. Each short slot, the biggest need first, takes
     * the block nearest its own color (CIELAB distance less {@link PaletteSuggester#familyBonus}) of which {@code have}
     * holds at least {@code need[i]} and that no other slot uses. Only the accent may become a light.
     *
     * @param pool   building blocks in stock (no lights)
     * @param lights lights in stock, for the accent
     * @param rgbOf  colors of the current blocks, which need not be in stock
     * @return a copy of {@code current}; a short slot nothing in stock covers keeps its block
     */
    public static String[] swapMissing(String[] current, int[] need, Map<String, Integer> have, List<Swatch> pool,
                                       List<Swatch> lights, ToIntFunction<String> rgbOf) {
        String[] out = Arrays.copyOf(current, current.length);
        List<Integer> shortSlots = new ArrayList<>();
        for (int i = 0; i < Math.min(out.length, need.length); i++) {
            if (isShort(out[i], need[i], have)) shortSlots.add(i);
        }
        shortSlots.sort((a, b) -> Integer.compare(need[b], need[a]));
        for (int i : shortSlots) {
            double[] target = out[i] != null && !out[i].isEmpty() ? PaletteSuggester.lab(rgbOf.applyAsInt(out[i])) : null;
            Swatch best = null;
            double bestScore = Double.MAX_VALUE;
            List<List<Swatch>> sources = i == ACCENT ? List.of(pool, lights) : List.of(pool);
            for (List<Swatch> from : sources) {
                for (Swatch w : from) {
                    if (have.getOrDefault(w.id(), 0) < need[i] || inUse(out, w.id())) continue;
                    double score = target == null ? 0
                            : PaletteSuggester.distance(target, PaletteSuggester.lab(w.rgb())) - PaletteSuggester.familyBonus(out[i], w.id());
                    if (score < bestScore) {
                        bestScore = score;
                        best = w;
                    }
                }
            }
            if (best != null) out[i] = best.id();
        }
        return out;
    }

    /** True when a slot places blocks and {@code have} holds fewer than {@code need} of its block. */
    public static boolean isShort(@Nullable String id, int need, Map<String, Integer> have) {
        if (need <= 0) return false;
        return id == null || id.isEmpty() || have.getOrDefault(id, 0) < need;
    }

    private static boolean inUse(String[] slots, String id) {
        for (String s : slots) if (id.equals(s)) return true;
        return false;
    }

    /**
     * The distinct values of {@code samples}, most common first (ties keep first-seen order), at most {@code limit};
     * nulls are skipped. E.g. the blocks a room's walls are built from.
     */
    public static <T> List<T> mostCommon(List<T> samples, int limit) {
        Map<T, Integer> counts = new java.util.LinkedHashMap<>();
        for (T s : samples) if (s != null) counts.merge(s, 1, Integer::sum);
        List<T> out = new ArrayList<>(counts.keySet());
        out.sort((a, b) -> Integer.compare(counts.get(b), counts.get(a)));
        return new ArrayList<>(out.subList(0, Math.min(Math.max(0, limit), out.size())));
    }

    private static Swatch pick(Role role, double[] target, double refL, List<Swatch> pool, List<Swatch> picked,
                               String anchor, Random rng) {
        Swatch w = PaletteSuggester.pickRole(role, target, refL, pool, picked, anchor, rng);
        if (w != null) picked.add(w);
        return w;
    }

    /** A random block calm enough for a base (low chroma, not too dark or bright), or any block if none is. */
    private static Swatch randomCalm(List<Swatch> pool, Random rng) {
        if (pool.isEmpty()) return null;
        List<Swatch> calm = new ArrayList<>();
        for (Swatch w : pool) {
            double[] c = PaletteSuggester.lch(PaletteSuggester.lab(w.rgb()));
            if (c[1] <= 20 && c[0] >= 28 && c[0] <= 85) calm.add(w);
        }
        List<Swatch> from = calm.isEmpty() ? pool : calm;
        return from.get(rng.nextInt(from.size()));
    }

    private static boolean isLocked(boolean[] locked, int i) {
        return locked != null && i < locked.length && locked[i];
    }

    private static int rgbOf(String id) {
        ResourceLocation loc = id == null ? null : ResourceLocation.tryParse(id);
        if (loc == null) return 0x808080;
        return BuiltInRegistries.ITEM.getOptional(loc).map(BlockColorCache::colorOf).orElse(0x808080);
    }

    private static @Nullable Player localPlayer() {
        return Minecraft.getInstance().player;
    }
}
