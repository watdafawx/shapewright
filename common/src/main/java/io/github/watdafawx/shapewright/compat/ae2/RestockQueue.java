package io.github.watdafawx.shapewright.compat.ae2;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

/**
 * Decides what to craft, one order at a time, so the network ends up holding what a build wants. A craft
 * takes its ingredients out of storage, and those are often building blocks too (gravel for concrete
 * powder), so each started order is charged against them and they are ordered, or ordered again.
 */
final class RestockQueue<K> {

    /** Stops two recipes that feed each other from ordering forever. */
    static final int MAX_ORDERS_PER_ITEM = 4;

    private final Map<K, Long> want;
    /** Stored plus already on the way. */
    private final Map<K, Long> have;
    private final Queue<K> queue = new ArrayDeque<>();
    private final Map<K, Integer> orders = new HashMap<>();
    private final Set<K> failed = new HashSet<>();

    /** @param want craftable item to how many the network should hold, in the order to craft them */
    RestockQueue(Map<K, Long> want, Map<K, Long> have) {
        this.want = new LinkedHashMap<>(want);
        this.have = new HashMap<>(have);
        this.want.keySet().forEach(this::offer);
    }

    /** The next item to order, {@link #shortOf} of it, or null when there is nothing left to do. */
    K next() {
        K item = queue.poll();
        if (item != null) orders.merge(item, 1, Integer::sum);
        return item;
    }

    long shortOf(K item) {
        return want.getOrDefault(item, 0L) - have.getOrDefault(item, 0L);
    }

    /** An order was accepted: {@code amount} is on the way and {@code used} left storage for it. */
    void started(K item, long amount, Map<K, Long> used) {
        have.merge(item, amount, Long::sum);
        used.forEach((ingredient, n) -> {
            if (!want.containsKey(ingredient)) return;
            have.merge(ingredient, -n, Long::sum);
            offer(ingredient);
        });
    }

    /** An order was refused; asking again would only be refused again. */
    void failed(K item) {
        failed.add(item);
        queue.remove(item);
    }

    private void offer(K item) {
        if (shortOf(item) > 0 && !failed.contains(item) && !queue.contains(item)
                && orders.getOrDefault(item, 0) < MAX_ORDERS_PER_ITEM) {
            queue.add(item);
        }
    }
}
