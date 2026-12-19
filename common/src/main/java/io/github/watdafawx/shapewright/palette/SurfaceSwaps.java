package io.github.watdafawx.shapewright.palette;

import io.github.watdafawx.shapewright.palette.PaletteSuggester.Swatch;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;

/** Blocks that could take the place of one slot of a surface palette. */
public final class SurfaceSwaps {

    private SurfaceSwaps() {}

    /**
     * The blocks nearest to what slot {@code slot} holds (colour, with a bonus for the same material family), closest first.
     *
     * @param have what the player has, by block id: blocks there are {@code need} of come first. Null when stock does not count
     * @param pool blocks to choose from; ones the palette already uses are left out
     */
    public static List<String> nearest(String[] slots, int slot, int need, @Nullable Map<String, Integer> have, List<Swatch> pool,
                                       ToIntFunction<String> rgbOf, int limit) {
        String current = slots[slot];
        double[] target = PaletteSuggester.lab(rgbOf.applyAsInt(current));
        record Scored(String id, boolean enough, double distance) {}
        List<Scored> scored = new ArrayList<>();
        for (Swatch w : pool) {
            boolean used = false;
            for (String s : slots) used |= w.id().equals(s);
            if (used) continue;
            boolean enough = have == null || have.getOrDefault(w.id(), 0) >= Math.max(1, need);
            scored.add(new Scored(w.id(), enough,
                    PaletteSuggester.distance(target, PaletteSuggester.lab(w.rgb())) - PaletteSuggester.familyBonus(current, w.id())));
        }
        scored.sort(Comparator.comparing((Scored s) -> !s.enough()).thenComparingDouble(Scored::distance).thenComparing(Scored::id));
        return scored.stream().limit(Math.max(0, limit)).map(Scored::id).toList();
    }

    /** {@link #nearest} from the blocks of {@code source}; the accent slot chooses between lights when it holds one. Client side. */
    public static List<String> nearest(String[] slots, int slot, int need, @Nullable Map<String, Integer> have, BlockPool.Source source,
                                       @Nullable Player player, int limit) {
        Map<Item, Integer> colors = BlockColorCache.distinctColors();
        var allowed = BlockPool.allowed(source, player);
        Item item = itemOf(slots[slot]);
        boolean light = slot == SurfacePaletteGenerator.SLOTS - 1 && item != null && BlockPool.isEmissive(BlockPool.traitsOf(item));
        List<Swatch> pool = BlockPool.swatches(BlockPool.filter(colors, null, allowed, light));
        return nearest(slots, slot, need, have, pool, id -> {
            Item i = itemOf(id);
            return i == null ? 0x808080 : BlockColorCache.colorOf(i);
        }, limit);
    }

    /** How far, in ΔE, a worn block is best off its base (seen, but not a second colour), and the most it may be. */
    private static final double WEAR_STEP = 9, WEAR_MAX = 24;

    /**
     * The block that shows wear on {@code base}: one of the same material a small step away in colour, its cracked,
     * mossy or cobbled form before others. Null when the pool has nothing that close.
     */
    public static @Nullable String wornFrom(String base, List<Swatch> pool, ToIntFunction<String> rgbOf) {
        double[] from = PaletteSuggester.lab(rgbOf.applyAsInt(base));
        String best = null;
        double bestCost = Double.MAX_VALUE;
        for (Swatch w : pool) {
            if (w.id().equals(base)) continue;
            double[] lab = PaletteSuggester.lab(w.rgb());
            double far = PaletteSuggester.distance(from, lab);
            if (far > WEAR_MAX) continue;
            String path = w.id().substring(w.id().indexOf(':') + 1);
            boolean worn = path.contains("cracked") || path.contains("mossy") || path.contains("cobble") || path.contains("weathered");
            // A change of hue stands out more than a change of lightness
            double cost = Math.abs(far - WEAR_STEP) + 0.7 * Math.hypot(lab[1] - from[1], lab[2] - from[2])
                    - PaletteSuggester.familyBonus(base, w.id()) - (worn && PaletteSuggester.familyBonus(base, w.id()) > 0 ? 4 : 0);
            if (cost < bestCost || (cost == bestCost && w.id().compareTo(best) < 0)) {
                best = w.id();
                bestCost = cost;
            }
        }
        return best;
    }

    /** {@link #wornFrom} from every building block. Client side, once the block colours are scanned. */
    public static @Nullable String wornFrom(String base) {
        var allowed = BlockPool.allowed(BlockPool.Source.ALL_ARCHITECTURAL, null);
        List<Swatch> pool = BlockPool.swatches(BlockPool.filter(BlockColorCache.distinctColors(), null, allowed, false));
        return wornFrom(base, pool, id -> {
            Item i = itemOf(id);
            return i == null ? 0x808080 : BlockColorCache.colorOf(i);
        });
    }

    private static @Nullable Item itemOf(@Nullable String id) {
        ResourceLocation loc = id == null || id.isEmpty() ? null : ResourceLocation.tryParse(id);
        return loc == null ? null : BuiltInRegistries.ITEM.getOptional(loc).orElse(null);
    }
}
