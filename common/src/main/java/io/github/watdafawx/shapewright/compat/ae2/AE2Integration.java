package io.github.watdafawx.shapewright.compat.ae2;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.platform.Services;
import org.jetbrains.annotations.Nullable;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Safe bridge into Applied Energistics 2 (AE2) for pulling building materials
 * from the player's ME network.
 *
 * <p>All public methods guard against AE2 being absent — call {@link #isAvailable()}
 * first, or just call the methods directly (they return 0 / no-op when AE2 is missing).
 *
 * <p>The actual AE2 class references live in the private {@link Internal} class so
 * that {@code NoClassDefFoundError} is impossible unless AE2 is actually installed.
 */
public class AE2Integration {

    private static final String AE2_MOD_ID = "ae2";
    private static boolean initialized = false;
    private static boolean available = false;
    @Nullable private static Internal bridge = null;

    /**
     * Call once during common setup (e.g. constructor of the mod entry point).
     * Safe to call multiple times.
     */
    public static void init() {
        if (initialized) return;
        initialized = true;

        if (!Services.PLATFORM.isModLoaded(AE2_MOD_ID)) {
//            Constants.LOG.info("[AE2] Applied Energistics 2 not detected — AE2 integration disabled.");
            return;
        }

        try {
            bridge = new Internal();
            available = true;
            Constants.LOG.info("[AE2] Applied Energistics 2 detected — integration enabled.");
        } catch (Throwable t) {
            Constants.LOG.warn("[AE2] Failed to initialize AE2 integration", t);
            available = false;
        }
    }

    /** Returns {@code true} if AE2 is loaded and the integration is usable. */
    public static boolean isAvailable() {
        return available;
    }

    // -------------------------------------------------------------------------
    // Public API — all safe to call even when AE2 is absent
    // -------------------------------------------------------------------------

    /** Snapshot of one item on the player's ME network: stored count, whether a pattern exists, and amount already crafting. */
    public record NetworkInfo(int count, boolean craftable, int crafting) {
        public static final NetworkInfo EMPTY = new NetworkInfo(0, false, 0);
    }

    /** One auto-craft request from the Materials screen. */
    public record CraftRequest(Item item, int count) {}

    /** Result of submitting one auto-craft job to AE2. */
    public enum CraftOutcome {
        STARTED,
        MISSING_INGREDIENTS,
        NO_CPU,
        CPU_TOO_SMALL,
        NOT_CRAFTABLE,
        NO_NETWORK,
        FAILED;

        public static CraftOutcome byOrdinal(int ord) {
            CraftOutcome[] vals = values();
            return ord >= 0 && ord < vals.length ? vals[ord] : FAILED;
        }
    }

    public record CraftResult(Item item, int count, CraftOutcome outcome) {}

    /** The crafts to submit, handed out one at a time and told how each went. */
    private interface Orders {
        @Nullable
        CraftRequest next();

        default void done(CraftRequest order, CraftOutcome outcome, Map<Item, Long> used) {}
    }

    /**
     * Queries stored count, craftability, and in-progress crafting amount for {@code item}
     * in a single grid lookup.
     */
    public static NetworkInfo queryNetworkInfo(Player player, Item item) {
        if (!available || bridge == null) return NetworkInfo.EMPTY;
        try {
            return bridge.queryItemInfo(player, item);
        } catch (Exception e) {
            Constants.LOG.warn("[AE2] queryNetworkInfo failed", e);
            return NetworkInfo.EMPTY;
        }
    }

    /**
     * Submits one or more AE2 auto-craft jobs sequentially for {@code player}, placing crafted
     * items into the ME network's digital storage. Runs calculation off the server thread and
     * submits jobs + invokes {@code onDone} on the server thread.
     */
    public static void requestCrafts(ServerPlayer player, List<CraftRequest> requests, Consumer<List<CraftResult>> onDone) {
        if (requests.isEmpty()) {
            onDone.accept(List.of());
            return;
        }
        if (!available || bridge == null) {
            List<CraftResult> out = new ArrayList<>(requests.size());
            for (CraftRequest r : requests) out.add(new CraftResult(r.item(), r.count(), CraftOutcome.NO_NETWORK));
            onDone.accept(out);
            return;
        }
        try {
            bridge.requestCrafts(player, requests, onDone);
        } catch (Exception e) {
            Constants.LOG.warn("[AE2] requestCrafts failed", e);
            List<CraftResult> out = new ArrayList<>(requests.size());
            for (CraftRequest r : requests) out.add(new CraftResult(r.item(), r.count(), CraftOutcome.FAILED));
            onDone.accept(out);
        }
    }

    /**
     * Crafts whatever it takes for the network to hold each request's count, including items that had
     * enough until another of these crafts used them. Replies like {@link #requestCrafts}, one result
     * per order; none if nothing was short.
     */
    public static void restock(ServerPlayer player, List<CraftRequest> wanted, Consumer<List<CraftResult>> onDone) {
        if (!available || bridge == null) {
            onDone.accept(List.of());
            return;
        }
        try {
            bridge.restock(player, wanted, onDone);
        } catch (Exception e) {
            Constants.LOG.warn("[AE2] restock failed", e);
            onDone.accept(List.of());
        }
    }

    /**
     * Counts how many of {@code item} are present on the ME network accessible
     * via the player's wireless terminal.
     *
     * @return item count, or 0 if AE2 is not available or no terminal is found.
     */
    public static int countOnNetwork(Player player, Item item) {
        if (!available || bridge == null) return 0;
        try {
            return bridge.countItems(player, item);
        } catch (Exception e) {
            Constants.LOG.warn("[AE2] countOnNetwork failed", e);
            return 0;
        }
    }

    /** Whether a wireless terminal of this player reaches an ME network right now. Server side. */
    public static boolean hasNetwork(Player player) {
        if (!available || bridge == null) return false;
        try {
            return bridge.findGrid(player) != null;
        } catch (Exception e) {
            Constants.LOG.warn("[AE2] hasNetwork failed", e);
            return false;
        }
    }

    /** Every plain item (no components) stored on the player's ME network, with its amount. Server side. */
    public static Map<Item, Long> listNetwork(Player player) {
        if (!available || bridge == null) return Map.of();
        try {
            return bridge.listItems(player);
        } catch (Exception e) {
            Constants.LOG.warn("[AE2] listNetwork failed", e);
            return Map.of();
        }
    }

    /**
     * Extracts up to {@code count} of {@code item} from the player's ME network.
     * The items are removed from the digital storage — no physical ItemStack is
     * created (caller is placing blocks, not receiving items).
     *
     * @return number of items actually extracted.
     */
    public static int extractFromNetwork(Player player, Item item, int count) {
        if (!available || bridge == null || count <= 0) return 0;
        try {
            return bridge.extractItems(player, item, count);
        } catch (Exception e) {
            Constants.LOG.warn("[AE2] extractFromNetwork failed", e);
            return 0;
        }
    }

    /**
     * Inserts {@code count} of {@code item} into the player's ME network, e.g. to refund
     * building material that was taken from it.
     *
     * @return number of items the network accepted (0 if AE2 or a terminal is missing).
     */
    public static int insertIntoNetwork(Player player, Item item, int count) {
        if (!available || bridge == null || count <= 0) return 0;
        try {
            return bridge.insertItems(player, item, count);
        } catch (Exception e) {
            Constants.LOG.warn("[AE2] insertIntoNetwork failed", e);
            return 0;
        }
    }

    /**
     * Refills the player's main-hand stack of {@code item} from the ME network up to its max
     * stack size. An empty main hand is refilled too (the build may have used the whole stack);
     * a hand holding anything else is left alone.
     *
     * @return number of items restocked.
     */
    public static int restockMainHand(Player player, Item item) {
        if (!available || bridge == null) return 0;
        try {
            return bridge.restockMainHand(player, item);
        } catch (Exception e) {
            Constants.LOG.warn("[AE2] restockMainHand failed", e);
            return 0;
        }
    }

    /**
     * Returns a human-readable status string about the AE2 wireless terminal
     * for display in the radial menu. Safe to call from the client.
     * <p>
     * Note: this checks {@code getLinkedPosition} (client-safe component read),
     * NOT {@code getLinkedGrid} (requires ServerLevel). A terminal that is
     * "linked" may still be out of range or unpowered — the server verifies
     * actual reachability during placement.
     *
     * @return one of: "AE2 \u2713" (terminal linked), "AE2 (no terminal)" (no terminal found),
     *         or empty string if AE2 is not installed.
     */
    public static String getStatusString(Player player) {
        if (!available || bridge == null) return "";
        try {
            if (bridge.playerHasGridConnection(player)) {
                return "AE2 \u2713";
            }
            return "AE2 (no terminal)";
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Client-safe check: returns true if a wireless terminal with a linked
     * WAP position is found in the player's inventory (vanilla or Curios).
     * Used by the HUD preview to know AE2 might contribute items.
     */
    public static boolean hasLinkedTerminal(Player player) {
        if (!available || bridge == null) return false;
        try {
            return bridge.playerHasGridConnection(player);
        } catch (Exception e) {
            return false;
        }
    }

    // ---- Server-synced count cache (client-side preview) -------------------
    // The server sends SyncAE2CountS2CPacket to populate this: on request, and after
    // every build/undo/redo that touched the network.

    /** Re-query a cached count after this long, so changes made elsewhere on the network show up. */
    private static final long REFRESH_MS = 2000;
    /** Re-send a query after this long if the answer never came. */
    private static final long QUERY_TIMEOUT_MS = 5000;

    private record CachedCount(int count, boolean craftable, int crafting, long time) {}
    private static final Map<Item, CachedCount> cachedCounts = new HashMap<>();
    private static final Map<Item, Long> pendingQueries = new HashMap<>();

    /** Called on the client when SyncAE2CountS2CPacket arrives. */
    public static void setCachedCount(Item item, int count) {
        CachedCount prev = cachedCounts.get(item);
        setCachedInfo(item, count, prev != null && prev.craftable(), prev != null ? prev.crafting() : 0);
    }

    /** Called on the client when SyncAE2CountS2CPacket arrives with full craftability info. */
    public static void setCachedInfo(Item item, int count, boolean craftable, int crafting) {
        cachedCounts.put(item, new CachedCount(count, craftable, Math.max(0, crafting), System.currentTimeMillis()));
        pendingQueries.remove(item);
    }

    /** Returns the last server-synced count, or -1 if not yet received. */
    public static int getCachedCount(Item item) {
        CachedCount cached = cachedCounts.get(item);
        return cached == null ? -1 : cached.count();
    }

    /** Returns whether the last server sync reported an autocrafting pattern for {@code item}. */
    public static boolean isCachedCraftable(Item item) {
        CachedCount cached = cachedCounts.get(item);
        return cached != null && cached.craftable();
    }

    /** Returns how many of {@code item} the last server sync reported as currently crafting on AE2. */
    public static int getCachedCrafting(Item item) {
        CachedCount cached = cachedCounts.get(item);
        return cached == null ? 0 : cached.crafting();
    }

    /**
     * Client: whether a count query should be sent for {@code item} now. True at most once per
     * refresh interval; marks the query as in flight so it is not re-sent every frame.
     */
    public static boolean shouldQueryCount(Item item) {
        long now = System.currentTimeMillis();
        Long sent = pendingQueries.get(item);
        if (sent != null && now - sent < QUERY_TIMEOUT_MS) return false;
        CachedCount cached = cachedCounts.get(item);
        if (sent == null && cached != null && now - cached.time() < REFRESH_MS) return false;
        pendingQueries.put(item, now);
        return true;
    }

    /** Whether this part (a terminal, say) hangs on a cable beside {@code cell} and looks into it. */
    public static boolean hangsInto(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos cell, Item part) {
        return bridge != null && bridge.hangsInto(level, cell, part);
    }

    /** Puts a cable (an AE2 part item) into the world; false without AE2 or when it is no part. See {@link CableCompat}. */
    static boolean placeCable(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos, Player player, Item cable) {
        return bridge != null && bridge.placeCable(level, pos, player, cable);
    }

    // -------------------------------------------------------------------------
    // Internal — AE2 classes loaded ONLY when AE2 is present
    // -------------------------------------------------------------------------

    /**
     * This class is loaded lazily by the JVM only when {@link #init()} succeeds.
     * If AE2 is not installed, this class is never loaded and therefore no
     * {@link NoClassDefFoundError} is thrown.
     */
    private static class Internal {

        private final appeng.items.tools.powered.WirelessTerminalItem terminalMarker;

        Internal() {
            terminalMarker = null;
            tryInitCurios();
        }

        private boolean hangsInto(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos cell, Item part) {
            for (var side : net.minecraft.core.Direction.values()) {
                var there = appeng.api.parts.PartHelper.getPart(level, cell.relative(side), side.getOpposite());
                if (there != null && there.getPartItem().asItem() == part) return true;
            }
            return false;
        }

        private boolean placeCable(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos, Player player, Item cable) {
            return cable instanceof appeng.api.parts.IPartItem<?> part
                    && appeng.api.parts.PartHelper.setPart(level, pos, null, player, part) != null;
        }

        // ---- helpers --------------------------------------------------------

        /** Scans the player's inventory for a linked, in-range wireless terminal. */
        @Nullable
        private appeng.api.networking.IGrid findGrid(Player player) {
            // 1. Scan vanilla inventory
            appeng.api.networking.IGrid grid = scanVanillaInventory(player);
            if (grid != null) return grid;

            // 2. Scan Curios slots (only if Curios mod is installed — cached check)
            if (curiosAvailable) {
                grid = scanCuriosSlotsCached(player);
            }
            return grid;
        }

        /** Scans the player's vanilla inventory slots for a wireless terminal. */
        @Nullable
        private appeng.api.networking.IGrid scanVanillaInventory(Player player) {
            var inventory = player.getInventory();
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                ItemStack stack = inventory.getItem(i);
                appeng.api.networking.IGrid grid = gridFromStack(player, stack);
                if (grid != null) return grid;
            }
            return null;
        }

        /** If the stack is a linked wireless terminal, returns its grid, else null. */
        @Nullable
        private appeng.api.networking.IGrid gridFromStack(Player player, ItemStack stack) {
            if (stack.getItem() instanceof appeng.items.tools.powered.WirelessTerminalItem terminal) {
                return terminal.getLinkedGrid(stack, player.level(), null);
            }
            return null;
        }

        /**
         * Scans Curios slots via cached reflection handles — called only when
         * {@link #curiosAvailable} is true.
         */
        @Nullable
        private appeng.api.networking.IGrid scanCuriosSlotsCached(Player player) {
            try {
                Object optional = curiosGetInventory.invoke(null, player);
                if (optional instanceof java.util.Optional<?> opt && opt.isPresent()) {
                    Object handler = opt.get();
                    Method findFirst = findCurioMethod(handler);
                    if (findFirst == null) return null;

                    Predicate<ItemStack> isTerminal = stack -> stack.getItem() instanceof appeng.items.tools.powered.WirelessTerminalItem;
                    Object resultOpt = findFirst.invoke(handler, isTerminal);

                    if (resultOpt instanceof java.util.Optional<?> slotOpt && slotOpt.isPresent()) {
                        Object slotResult = slotOpt.get();
                        Method stackM = stackMethod(slotResult);
                        if (stackM == null) return null;
                        ItemStack stack = (ItemStack) stackM.invoke(slotResult);
                        return gridFromStack(player, stack);
                    }
                }
            } catch (Throwable t) {
                curiosAvailable = false;
            }
            return null;
        }

        /**
         * Checks all Curios slots for a wireless terminal via cached reflection.
         * Returns true only if a terminal item is found (regardless of link status).
         */
        private boolean curiosHasTerminal(Player player) {
            if (!curiosAvailable) return false;
            try {
                Object optional = curiosGetInventory.invoke(null, player);
                if (optional instanceof java.util.Optional<?> opt && opt.isPresent()) {
                    Object handler = opt.get();
                    Method findFirst = findCurioMethod(handler);
                    if (findFirst == null) return false;

                    Predicate<ItemStack> isTerminal = stack -> stack.getItem() instanceof appeng.items.tools.powered.WirelessTerminalItem;
                    Object resultOpt = findFirst.invoke(handler, isTerminal);
                    return resultOpt instanceof java.util.Optional<?> slotOpt && slotOpt.isPresent();
                }
            } catch (Throwable t) {
                curiosAvailable = false;
            }
            return false;
        }

        /** Checks vanilla inventory + Curios slots for any wireless terminal item. */
        private boolean playerHasWirelessTerminal(Player player) {
            // 1. Check vanilla inventory
            var inventory = player.getInventory();
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                ItemStack stack = inventory.getItem(i);
                if (stack.getItem() instanceof appeng.items.tools.powered.WirelessTerminalItem) {
                    return true;
                }
            }
            // 2. Check Curios slots (cached reflection)
            return curiosHasTerminal(player);
        }

        /**
         * Returns true if a linked terminal is found. Uses {@code getLinkedPosition}
         * which reads a persistent data component — works on both client and server
         * (unlike {@code getLinkedGrid} which requires ServerLevel).
         */
        private boolean playerHasGridConnection(Player player) {
            // 1. Check vanilla inventory
            var inventory = player.getInventory();
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                ItemStack stack = inventory.getItem(i);
                if (stack.getItem() instanceof appeng.items.tools.powered.WirelessTerminalItem terminal) {
                    if (terminal.getLinkedPosition(stack) != null) return true;
                }
            }
            // 2. Check Curios slots (cached reflection)
            return curiosHasLinkedTerminal(player);
        }

        /** Like {@link #curiosHasTerminal} but also verifies the linked position is set. */
        private boolean curiosHasLinkedTerminal(Player player) {
            if (!curiosAvailable) return false;
            try {
                Object optional = curiosGetInventory.invoke(null, player);
                if (optional instanceof java.util.Optional<?> opt && opt.isPresent()) {
                    Object handler = opt.get();
                    Method findFirst = findCurioMethod(handler);
                    if (findFirst == null) return false;

                    Predicate<ItemStack> isLinked = stack ->
                            stack.getItem() instanceof appeng.items.tools.powered.WirelessTerminalItem terminal
                            && terminal.getLinkedPosition(stack) != null;
                    Object resultOpt = findFirst.invoke(handler, isLinked);
                    return resultOpt instanceof java.util.Optional<?> slotOpt && slotOpt.isPresent();
                }
            } catch (Throwable t) {
                curiosAvailable = false;
            }
            return false;
        }

        // ---- Curios caching ------------------------------------------------

        // Once resolved, these are the Method handles for the Curios API.
        // If Curios isn't installed, curiosAvailable stays false and we never retry.
        private static boolean curiosInitialized = false;
        private static boolean curiosAvailable = false;
        @Nullable private static Method curiosGetInventory;
        @Nullable private static Method curiosFindFirstCurio;
        @Nullable private static Method curiosStackMethod;

        /** Tries to resolve Curios reflection handles once. Called from constructor. */
        private static synchronized void tryInitCurios() {
            if (curiosInitialized) return;
            curiosInitialized = true;
            try {
                Class<?> curiosApiClass = Class.forName("top.theillusivec4.curios.api.CuriosApi");
                curiosGetInventory = curiosApiClass.getMethod("getCuriosInventory", net.minecraft.world.entity.LivingEntity.class);
                curiosAvailable = true;
            } catch (Throwable t) {
                curiosAvailable = false;
            }
        }

        /** Resolves the findFirstCurio method from the handler's actual class. */
        @Nullable
        private Method findCurioMethod(Object handler) {
            if (curiosFindFirstCurio != null) return curiosFindFirstCurio;
            try {
                curiosFindFirstCurio = handler.getClass().getMethod("findFirstCurio", Predicate.class);
            } catch (NoSuchMethodException e) {
                curiosAvailable = false;
            }
            return curiosFindFirstCurio;
        }

        /** Resolves the stack() method from a SlotResult implementation. */
        @Nullable
        private Method stackMethod(Object slotResult) {
            if (curiosStackMethod != null) return curiosStackMethod;
            try {
                curiosStackMethod = slotResult.getClass().getMethod("stack");
            } catch (NoSuchMethodException e) {
                // should never happen
            }
            return curiosStackMethod;
        }

        /** Gets the ME storage interface from a grid. */
        private appeng.api.storage.MEStorage getStorage(appeng.api.networking.IGrid grid) {
            return grid.getStorageService().getInventory();
        }

        /** Creates an AE2 action source representing the player. */
        private appeng.api.networking.security.IActionSource playerSource(Player player) {
            return new appeng.me.helpers.PlayerSource(player);
        }

        // ---- counting & craftability (clamped to int range) -----------------

        NetworkInfo queryItemInfo(Player player, Item item) {
            appeng.api.networking.IGrid grid = findGrid(player);
            if (grid == null) return NetworkInfo.EMPTY;

            appeng.api.storage.MEStorage storage = getStorage(grid);
            appeng.api.stacks.AEItemKey key = appeng.api.stacks.AEItemKey.of(item);
            long available = storage.extract(key, Long.MAX_VALUE,
                    appeng.api.config.Actionable.SIMULATE, playerSource(player));
            // Not capped at the per-build block limit: the Materials screen subtracts this from
            // what a build needs, so a cap made it ask AE2 to craft items the network already holds.
            int count = (int) Math.min(available, Integer.MAX_VALUE);

            appeng.api.networking.crafting.ICraftingService crafting = grid.getCraftingService();
            boolean craftable = crafting.isCraftable(key);
            int inFlight = (int) Math.min(Integer.MAX_VALUE, amountCrafting(crafting, key));
            return new NetworkInfo(count, craftable, inFlight);
        }

        /**
         * How many of {@code key} are on their way. getRequestedAmount only counts what machines are
         * working on right now, so a job still making its ingredients reads as 0 and would be ordered
         * again; the CPUs' jobs cover that.
         */
        private long amountCrafting(appeng.api.networking.crafting.ICraftingService crafting, appeng.api.stacks.AEKey key) {
            long ordered = 0;
            for (var cpu : crafting.getCpus()) {
                var job = cpu.getJobStatus();
                if (job != null && job.crafting().what().equals(key)) ordered += job.crafting().amount();
            }
            return Math.max(ordered, crafting.getRequestedAmount(key));
        }

        void requestCrafts(ServerPlayer player, List<CraftRequest> requests, Consumer<List<CraftResult>> onDone) {
            MinecraftServer server = player.getServer();
            if (server == null) {
                List<CraftResult> out = new ArrayList<>(requests.size());
                for (CraftRequest r : requests) out.add(new CraftResult(r.item(), r.count(), CraftOutcome.FAILED));
                onDone.accept(out);
                return;
            }
            var each = requests.iterator();
            stepCraft(server, player, () -> each.hasNext() ? each.next() : null, new ArrayList<>(), onDone);
        }

        void restock(ServerPlayer player, List<CraftRequest> wanted, Consumer<List<CraftResult>> onDone) {
            MinecraftServer server = player.getServer();
            appeng.api.networking.IGrid grid = findGrid(player);
            if (server == null || grid == null) {
                CraftOutcome why = server == null ? CraftOutcome.FAILED : CraftOutcome.NO_NETWORK;
                onDone.accept(wanted.stream().map(r -> new CraftResult(r.item(), r.count(), why)).toList());
                return;
            }
            var crafting = grid.getCraftingService();
            Map<Item, Long> want = new LinkedHashMap<>();
            Map<Item, Long> have = new HashMap<>();
            for (CraftRequest r : wanted) {
                appeng.api.stacks.AEItemKey key = appeng.api.stacks.AEItemKey.of(r.item());
                if (!crafting.isCraftable(key)) continue;
                long stored = getStorage(grid).extract(key, Long.MAX_VALUE,
                        appeng.api.config.Actionable.SIMULATE, playerSource(player));
                want.put(r.item(), (long) r.count());
                have.put(r.item(), stored + amountCrafting(crafting, key));
            }
            RestockQueue<Item> queue = new RestockQueue<>(want, have);
            stepCraft(server, player, new Orders() {
                @Override
                public CraftRequest next() {
                    Item item = queue.next();
                    return item == null ? null : new CraftRequest(item, (int) Math.min(queue.shortOf(item),
                            io.github.watdafawx.shapewright.network.RequestAE2CraftC2SPacket.MAX_COUNT_PER_ITEM));
                }

                @Override
                public void done(CraftRequest order, CraftOutcome outcome, Map<Item, Long> used) {
                    if (outcome == CraftOutcome.STARTED) queue.started(order.item(), order.count(), used);
                    else queue.failed(order.item());
                }
            }, new ArrayList<>(), onDone);
        }

        /** Calculates and submits one order at a time, so each sees the storage the ones before left. */
        private void stepCraft(
                MinecraftServer server,
                ServerPlayer player,
                Orders orders,
                List<CraftResult> results,
                Consumer<List<CraftResult>> onDone) {
            CraftRequest req = player.hasDisconnected() ? null : orders.next();
            if (req == null) {
                onDone.accept(results);
                return;
            }
            appeng.api.networking.IGrid grid = findGrid(player);
            if (grid == null) {
                for (CraftRequest r = req; r != null; r = orders.next()) {
                    results.add(new CraftResult(r.item(), r.count(), CraftOutcome.NO_NETWORK));
                }
                onDone.accept(results);
                return;
            }
            appeng.api.networking.crafting.ICraftingService crafting = grid.getCraftingService();
            appeng.api.stacks.AEItemKey key = appeng.api.stacks.AEItemKey.of(req.item());
            if (!crafting.isCraftable(key)) {
                results.add(new CraftResult(req.item(), req.count(), CraftOutcome.NOT_CRAFTABLE));
                orders.done(req, CraftOutcome.NOT_CRAFTABLE, Map.of());
                stepCraft(server, player, orders, results, onDone);
                return;
            }

            appeng.api.networking.security.IActionSource src = playerSource(player);
            // AE2 only looks up patterns through the requester's grid node. A player source has
            // none, and without it nothing can be crafted: every plan reports missing ingredients.
            appeng.api.networking.IGridNode node = grid.getPivot();
            appeng.api.networking.crafting.ICraftingSimulationRequester simReq =
                    new appeng.api.networking.crafting.ICraftingSimulationRequester() {
                        @Override
                        public appeng.api.networking.security.IActionSource getActionSource() {
                            return src;
                        }

                        @Override
                        public appeng.api.networking.IGridNode getGridNode() {
                            return node;
                        }
                    };
            Future<appeng.api.networking.crafting.ICraftingPlan> planFuture = crafting.beginCraftingCalculation(
                    player.level(), simReq, key, req.count(),
                    appeng.api.networking.crafting.CalculationStrategy.REPORT_MISSING_ITEMS);

            CompletableFuture.runAsync(() -> {
                appeng.api.networking.crafting.ICraftingPlan plan = null;
                try {
                    plan = planFuture.get(15, TimeUnit.SECONDS);
                } catch (Exception e) {
                    planFuture.cancel(true);
                    Constants.LOG.debug("[AE2] Crafting calculation failed for {}", req.item(), e);
                }
                final appeng.api.networking.crafting.ICraftingPlan finalPlan = plan;
                server.execute(() -> {
                    if (player.hasDisconnected()) return;
                    CraftOutcome outcome = submitCalculatedPlan(player, src, finalPlan);
                    results.add(new CraftResult(req.item(), req.count(), outcome));
                    orders.done(req, outcome, outcome == CraftOutcome.STARTED ? usedItems(finalPlan) : Map.of());
                    stepCraft(server, player, orders, results, onDone);
                });
            });
        }

        /** What the plan takes out of storage, plain items only. */
        private Map<Item, Long> usedItems(appeng.api.networking.crafting.ICraftingPlan plan) {
            Map<Item, Long> used = new HashMap<>();
            for (var entry : plan.usedItems()) {
                if (entry.getKey() instanceof appeng.api.stacks.AEItemKey key
                        && key.equals(appeng.api.stacks.AEItemKey.of(key.getItem()))) {
                    used.merge(key.getItem(), entry.getLongValue(), Long::sum);
                }
            }
            return used;
        }

        private CraftOutcome submitCalculatedPlan(
                ServerPlayer player,
                appeng.api.networking.security.IActionSource src,
                @Nullable appeng.api.networking.crafting.ICraftingPlan plan) {
            if (plan == null) return CraftOutcome.FAILED;
            if (plan.simulation()) return CraftOutcome.MISSING_INGREDIENTS;
            appeng.api.networking.IGrid grid = findGrid(player);
            if (grid == null) return CraftOutcome.NO_NETWORK;
            appeng.api.networking.crafting.ICraftingSubmitResult res =
                    grid.getCraftingService().submitJob(plan, null, null, false, src);
            if (res.successful()) return CraftOutcome.STARTED;
            appeng.api.networking.crafting.CraftingSubmitErrorCode err = res.errorCode();
            if (err == null) return CraftOutcome.FAILED;
            return switch (err) {
                case NO_CPU_FOUND, NO_SUITABLE_CPU_FOUND, CPU_BUSY, CPU_OFFLINE -> CraftOutcome.NO_CPU;
                case CPU_TOO_SMALL -> CraftOutcome.CPU_TOO_SMALL;
                case MISSING_INGREDIENT, INCOMPLETE_PLAN -> CraftOutcome.MISSING_INGREDIENTS;
            };
        }

        int countItems(Player player, Item item) {
            appeng.api.networking.IGrid grid = findGrid(player);
            if (grid == null) return 0;

            appeng.api.storage.MEStorage storage = getStorage(grid);
            appeng.api.stacks.AEItemKey key = appeng.api.stacks.AEItemKey.of(item);

            long available = storage.extract(key, Long.MAX_VALUE,
                    appeng.api.config.Actionable.SIMULATE, playerSource(player));
            return (int) Math.min(available,
                    io.github.watdafawx.shapewright.config.ServerConfig.INSTANCE.getMaxBlocksPlaced(player));
        }

        Map<Item, Long> listItems(Player player) {
            appeng.api.networking.IGrid grid = findGrid(player);
            if (grid == null) return Map.of();
            Map<Item, Long> out = new HashMap<>();
            for (var entry : getStorage(grid).getAvailableStacks()) {
                if (entry.getLongValue() > 0 && entry.getKey() instanceof appeng.api.stacks.AEItemKey key
                        && key.equals(appeng.api.stacks.AEItemKey.of(key.getItem()))) {
                    out.merge(key.getItem(), entry.getLongValue(), Long::sum);
                }
            }
            return out;
        }

        // ---- extraction (for building — items are consumed, not spawned) ----

        int extractItems(Player player, Item item, int count) {
            appeng.api.networking.IGrid grid = findGrid(player);
            if (grid == null) return 0;

            appeng.api.storage.MEStorage storage = getStorage(grid);
            appeng.api.stacks.AEItemKey key = appeng.api.stacks.AEItemKey.of(item);

            // Never clamp after MODULATE: whatever was extracted is gone from the network
            // and the caller must account for it. The request is an int, so the cast is safe.
            return (int) storage.extract(key, count,
                    appeng.api.config.Actionable.MODULATE, playerSource(player));
        }

        // ---- insertion (refunds) --------------------------------------------

        int insertItems(Player player, Item item, int count) {
            appeng.api.networking.IGrid grid = findGrid(player);
            if (grid == null) return 0;

            appeng.api.storage.MEStorage storage = getStorage(grid);
            appeng.api.stacks.AEItemKey key = appeng.api.stacks.AEItemKey.of(item);
            return (int) storage.insert(key, count,
                    appeng.api.config.Actionable.MODULATE, playerSource(player));
        }

        // ---- restock --------------------------------------------------------

        int restockMainHand(Player player, Item item) {
            ItemStack held = player.getMainHandItem();
            // An empty stack reports Items.AIR, so work from the item itself.
            // Only refill plain stacks: a stack with components must not gain plain copies.
            boolean emptyHand = held.isEmpty();
            if (!emptyHand && (!held.is(item) || !held.getComponentsPatch().isEmpty())) return 0;

            int maxStack = new ItemStack(item).getMaxStackSize();
            int currentCount = emptyHand ? 0 : held.getCount();
            int needed = maxStack - currentCount;
            if (needed <= 0) return 0;

            appeng.api.networking.IGrid grid = findGrid(player);
            if (grid == null) return 0;

            appeng.api.storage.MEStorage storage = getStorage(grid);
            appeng.api.stacks.AEItemKey key = appeng.api.stacks.AEItemKey.of(item);

            // Extract from network
            long extracted = storage.extract(key, needed,
                    appeng.api.config.Actionable.MODULATE, playerSource(player));

            if (extracted > 0) {
                // Grow the held stack directly — avoids inventory slot ambiguity
                if (emptyHand) {
                    held = new ItemStack(item, (int) extracted);
                    player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, held);
                } else {
                    held.grow((int) extracted);
                }
                // Safety clamp: if we somehow overshot, drop the excess
                int over = held.getCount() - maxStack;
                if (over > 0) {
                    held.shrink(over);
                    player.drop(key.toStack(over), false);
                }
            }

            return (int) extracted;
        }
    }
}
