package io.github.watdafawx.shapewright.living.client;

import io.github.watdafawx.shapewright.living.Blueprint;
import io.github.watdafawx.shapewright.living.Cost;
import io.github.watdafawx.shapewright.living.Spec;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Blueprints for previews, remembered by spec, and what an edit changes. */
final class Plans {

    private static final Blueprint EMPTY = new Blueprint(Map.of(), Set.of());
    private static final int CACHE = 24;

    private static final LinkedHashMap<Spec, Blueprint> CACHED = new LinkedHashMap<>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Spec, Blueprint> eldest) {
            return size() > CACHE;
        }
    };

    private Plans() {}

    /** Never throws: a spec the generator chokes on simply shows nothing. */
    static Blueprint blueprint(@Nullable Spec spec) {
        if (spec == null || spec.points().size() < 2) return EMPTY;
        Blueprint bp = CACHED.get(spec);
        if (bp != null) return bp;
        try {
            bp = Blueprint.of(spec);
        } catch (RuntimeException e) {
            bp = EMPTY;
        }
        CACHED.put(spec, bp);
        return bp;
    }

    /**
     * What going from {@code before} to {@code after} does to the world.
     *
     * @param changed cells that get a new block (all of {@code after} for a new build)
     * @param removed cells of {@code before} that end up empty
     * @param cost    items needed (positive) or given back (negative)
     */
    record Diff(Map<BlockPos, BlockState> changed, List<BlockPos> removed, Map<Item, Integer> cost) {

        static final Diff NONE = new Diff(Map.of(), List.of(), Map.of());

        boolean isEmpty() {
            return changed.isEmpty() && removed.isEmpty();
        }

        int needed() {
            int n = 0;
            for (int v : cost.values()) if (v > 0) n += v;
            return n;
        }

        int returned() {
            int n = 0;
            for (int v : cost.values()) if (v < 0) n -= v;
            return n;
        }
    }

    private record DiffKey(@Nullable Spec before, @Nullable Spec after) {}

    private static final LinkedHashMap<DiffKey, Diff> DIFFS = new LinkedHashMap<>(8, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<DiffKey, Diff> eldest) {
            return size() > 6;
        }
    };

    static Diff diff(@Nullable Spec before, @Nullable Spec after) {
        DiffKey key = new DiffKey(before, after);
        Diff known = DIFFS.get(key);
        if (known != null) return known;
        Map<BlockPos, BlockState> a = blueprint(before).blocks(), b = blueprint(after).blocks();
        Map<BlockPos, BlockState> changed = new LinkedHashMap<>();
        for (var e : b.entrySet()) {
            if (!Objects.equals(a.get(e.getKey()), e.getValue())) changed.put(e.getKey(), e.getValue());
        }
        List<BlockPos> removed = new ArrayList<>();
        for (BlockPos p : a.keySet()) if (!b.containsKey(p)) removed.add(p);
        Map<Item, Integer> cost = new LinkedHashMap<>(Cost.total(b.values()));
        Cost.total(a.values()).forEach((item, n) -> cost.merge(item, -n, Integer::sum));
        cost.values().removeIf(v -> v == 0);
        Diff d = new Diff(changed, removed, cost);
        DIFFS.put(key, d);
        return d;
    }
}
