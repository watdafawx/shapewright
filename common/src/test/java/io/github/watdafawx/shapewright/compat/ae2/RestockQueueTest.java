package io.github.watdafawx.shapewright.compat.ae2;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class RestockQueueTest {

    private static Map<String, Long> map(Object... pairs) {
        Map<String, Long> m = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) m.put((String) pairs[i], ((Number) pairs[i + 1]).longValue());
        return m;
    }

    /** Runs the queue with every order accepted; each order of an item uses up what {@code uses} says. */
    private static List<String> run(RestockQueue<String> queue, Map<String, Map<String, Long>> uses) {
        List<String> orders = new ArrayList<>();
        for (String item = queue.next(); item != null; item = queue.next()) {
            long amount = queue.shortOf(item);
            orders.add(item + " " + amount);
            queue.started(item, amount, uses.getOrDefault(item, Map.of()));
        }
        return orders;
    }

    @Test
    void ordersOnlyWhatIsShort() {
        var queue = new RestockQueue<>(map("stone", 100, "glass", 50), map("stone", 40, "glass", 80));
        assertEquals(List.of("stone 60"), run(queue, Map.of()));
    }

    @Test
    void anIngredientUsedAfterItsOwnOrderIsOrderedAgain() {
        var queue = new RestockQueue<>(map("gravel", 4047, "powder", 800), map("gravel", 3081));
        assertEquals(List.of("gravel 966", "powder 800", "gravel 146"),
                run(queue, Map.of("powder", map("gravel", 146))));
    }

    @Test
    void anIngredientThatHadEnoughIsOrderedOnceItIsUsed() {
        var queue = new RestockQueue<>(map("sticks", 400, "planks", 478), map("planks", 478));
        assertEquals(List.of("sticks 400", "planks 200"), run(queue, Map.of("sticks", map("planks", 200))));
    }

    @Test
    void usingSurplusOrAnUnwantedItemOrdersNothingExtra() {
        var queue = new RestockQueue<>(map("sticks", 4, "planks", 10), map("planks", 100));
        assertEquals(List.of("sticks 4"), run(queue, Map.of("sticks", map("planks", 2, "logs", 5))));
    }

    @Test
    void aRefusedOrderIsNotRepeated() {
        var queue = new RestockQueue<>(map("a", 10, "b", 10), map());
        assertEquals("a", queue.next());
        queue.failed("a");
        assertEquals("b", queue.next());
        queue.started("b", 10, map("a", 3));
        assertNull(queue.next());
    }

    @Test
    void recipesThatFeedEachOtherStop() {
        var queue = new RestockQueue<>(map("block", 10, "ingot", 10), map());
        List<String> orders = run(queue, Map.of("block", map("ingot", 9), "ingot", map("block", 1)));
        assertEquals(2 * RestockQueue.MAX_ORDERS_PER_ITEM, orders.size());
    }
}
