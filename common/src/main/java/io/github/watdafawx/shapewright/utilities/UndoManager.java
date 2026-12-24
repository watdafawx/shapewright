package io.github.watdafawx.shapewright.utilities;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.clipboard.Materials;
import io.github.watdafawx.shapewright.compat.FramedCompat;
import io.github.watdafawx.shapewright.compat.ae2.CableCompat;
import io.github.watdafawx.shapewright.compat.create.CreateGlue;
import io.github.watdafawx.shapewright.config.ServerConfig;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * Server-side per-player undo/redo stacks.
 * Each entry records the block positions with their old and new states. Edits of the world editor and
 * everything else are two histories ({@link Scope}): undo and redo in one never touch the other.
 * <p>
 * Item accounting follows the game mode the operation was made in, not the current one:
 * a survival placement is refunded on undo and paid again on redo; a creative one is free both ways,
 * as are tool interactions and fluids, which never charged block items.
 * Items that came from the AE2 network go back to it; the rest go to the inventory.
 */
public class UndoManager {

    private static final int MAX_STACK_SIZE = 50;
    /** Blocks remembered per stack: older operations are dropped past this, the newest is always kept. */
    private static final long MAX_STACK_BLOCKS = 4_000_000;
    /** Undo and redo of at most this many blocks happen in one tick. */
    private static final int SPREAD_ABOVE = 5000;

    private static final Map<UUID, Deque<UndoEntry>> undoStacks = new HashMap<>();
    private static final Map<UUID, Deque<UndoEntry>> redoStacks = new HashMap<>();

    /**
     * @param oldData the block entity data to restore with {@code oldState}, only kept for Framed Blocks and AE2 cables
     *                (so a camo survives undo); null otherwise
     * @param newData the same for {@code newState}, captured when the change is undone so redo can bring it back
     * @param with    what was paid that the block alone does not tell: the cover of a Framed Block (besides the block),
     *                the cable of an AE2 cable bus (instead of it); null otherwise
     */
    public record BlockChange(BlockState oldState, BlockState newState, @Nullable CompoundTag oldData,
                              @Nullable CompoundTag newData, @Nullable Item with) {
        public BlockChange(BlockState oldState, BlockState newState) {
            this(oldState, newState, null, null, null);
        }

        public BlockChange(BlockState oldState, BlockState newState, @Nullable CompoundTag oldData, @Nullable CompoundTag newData) {
            this(oldState, newState, oldData, newData, null);
        }

        /** A change that also remembers the framed block being replaced, camo and all. */
        public static BlockChange of(Level level, BlockPos pos, BlockState oldState, BlockState newState) {
            return new BlockChange(oldState, newState, snapshot(level, pos), null);
        }

        BlockChange withNewData(@Nullable CompoundTag data) {
            return new BlockChange(oldState, newState, oldData, data, with);
        }

        /** The player gave the framed block another cover since: ours is no longer there to pay back. */
        BlockChange withoutCover() {
            return new BlockChange(oldState, newState, oldData, newData, null);
        }

        /** What the new block cost. */
        List<Item> price() {
            if (CableCompat.isBus(newState)) return with == null ? List.of(itemOf(newState)) : List.of(with);
            // Two slabs, four candles; nothing for the upper half of a door
            List<Item> paid = new ArrayList<>(worth(newState));
            if (with != null) paid.add(with);
            return paid;
        }
    }

    /** Framed blocks and AE2 cables: what they are is in their block entity. */
    private static boolean keepsData(BlockState state) {
        return FramedCompat.isFramed(state) || CableCompat.isBus(state);
    }

    /** The block entity data of a framed block or cable at {@code pos} (null for anything else: chests and the like are not copied). */
    public static @Nullable CompoundTag snapshot(Level level, BlockPos pos) {
        if (!keepsData(level.getBlockState(pos))) return null;
        BlockEntity be = level.getBlockEntity(pos);
        return be == null ? null : be.saveWithFullMetadata(level.registryAccess());
    }

    private static void restore(Level level, BlockPos pos, BlockState state, @Nullable CompoundTag data) {
        level.setBlock(pos, state, 3);
        if (data == null || !keepsData(state)) return;
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null) return;
        be.loadWithComponents(data, level.registryAccess());
        be.setChanged();
        level.sendBlockUpdated(pos, state, state, 3);
    }

    /**
     * A single undo-able operation: a set of block changes in a specific dimension.
     *
     * @param free         no item accounting: made in creative, or not paid with block items
     * @param networkDebit per item, how many of the placed blocks were paid from the AE2 network;
     *                     updated as undo refunds them and redo pays again
     */
    public record UndoEntry(ResourceKey<Level> dimension, Map<BlockPos, BlockChange> changes,
                            boolean free, Map<Item, Integer> networkDebit, long time, @Nullable Reversal reversal,
                            boolean editor) {}

    /** Which of a player's two histories an undo, redo or listing is about; {@link #ANY} takes the newest of both. */
    public enum Scope {
        ANY, BUILD, EDITOR;

        public static Scope of(boolean editor) {
            return editor ? EDITOR : BUILD;
        }

        boolean has(UndoEntry entry) {
            return this == ANY || entry.editor() == (this == EDITOR);
        }
    }

    /**
     * An operation that takes itself back and does itself again, for those the block-by-block accounting
     * does not fit: pasting a copy (a door is one item, a double slab two) and moving blocks.
     * Both return how many blocks changed.
     */
    public interface Reversal {
        int undo(ServerPlayer player, ServerLevel level);

        int redo(ServerPlayer player, ServerLevel level);

        /** Blocks changed, for one that keeps them itself and records an empty map; -1 to count the map. */
        default int size() {
            return -1;
        }

        /** With {@link #size}: the block the history screen shows. */
        default Item icon() {
            return Items.AIR;
        }

        /** With {@link #size}: what the history screen says it did. */
        default Summary.Kind kind() {
            return Summary.Kind.CHANGED;
        }
    }

    private static int blocks(UndoEntry entry) {
        int own = entry.reversal() == null ? -1 : entry.reversal().size();
        return own < 0 ? entry.changes().size() : own;
    }

    /**
     * One line of the history screen: the operation's main block, how many blocks it changed,
     * what it did and how long ago.
     */
    public record Summary(Item item, int blocks, Kind kind, long ageSeconds, boolean free) {
        public enum Kind { PLACED, BROKEN, CHANGED, BIOME }
    }

    /** The undo stack (newest first) or the redo stack (next redo first), summarized. */
    public static List<Summary> history(ServerPlayer player, boolean redo, Scope scope) {
        Deque<UndoEntry> stack = (redo ? redoStacks : undoStacks).get(player.getUUID());
        if (stack == null) return List.of();
        long now = System.currentTimeMillis();
        List<Summary> out = new ArrayList<>(stack.size());
        for (UndoEntry entry : stack) {
            if (!scope.has(entry)) continue;
            Reversal own = entry.reversal();
            if (own != null && own.size() >= 0) {
                out.add(new Summary(own.icon(), own.size(), own.kind(),
                        Math.max(0, (now - entry.time()) / 1000), entry.free()));
                continue;
            }
            int placed = 0, broken = 0;
            Map<Item, Integer> counts = new HashMap<>();
            for (BlockChange change : entry.changes().values()) {
                Kind kind = Kind.of(change);
                if (kind == Kind.BREAK) broken++; else if (kind == Kind.PLACE) placed++;
                BlockState shown = change.newState().isAir() ? change.oldState() : change.newState();
                Item item = change.with() != null && CableCompat.isBus(shown) ? change.with() : itemOf(shown);
                if (item != Items.AIR) counts.merge(item, 1, Integer::sum);
            }
            Item main = counts.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(Items.AIR);
            int total = entry.changes().size();
            Summary.Kind kind = placed == total ? Summary.Kind.PLACED : broken == total ? Summary.Kind.BROKEN : Summary.Kind.CHANGED;
            out.add(new Summary(main, total, kind, Math.max(0, (now - entry.time()) / 1000), entry.free()));
        }
        return out;
    }

    /** How a change is reverted or re-applied, and which items that costs or returns. */
    private enum Kind {
        /** Air/replaceable → block. */
        PLACE,
        /** Block → air. */
        BREAK,
        /** Solid block → other block (replace mode). */
        REPLACE,
        /** Anything else (tool interactions, fluids): restored without items. */
        OTHER;

        static Kind of(BlockChange change) {
            BlockState oldState = change.oldState(), newState = change.newState();
            if (newState.isAir()) return oldState.isAir() ? OTHER : BREAK;
            if (oldState.canBeReplaced()) return PLACE;
            return itemOf(newState) != Items.AIR && itemOf(oldState) != Items.AIR ? REPLACE : OTHER;
        }
    }

    // -------------------------------------------------------------------------
    // Recording
    // -------------------------------------------------------------------------

    /**
     * Record a block placement or break paid in items (unless in creative). Clears the redo stack.
     *
     * @param networkDebit per item, how many placed blocks were paid from the AE2 network
     */
    public static void recordOperation(ServerPlayer player, ResourceKey<Level> dimension,
                                       Map<BlockPos, BlockChange> changes, Map<Item, Integer> networkDebit) {
        record(player, new UndoEntry(dimension, changes, player.isCreative(), new HashMap<>(networkDebit), System.currentTimeMillis(), null, false));
    }

    /**
     * A placement that is still going on: the entry keeps these very maps, which the builder goes on filling. Records
     * it only if the history doesn't hold it already.
     */
    public static void recordLive(ServerPlayer player, ResourceKey<Level> dimension,
                                  Map<BlockPos, BlockChange> changes, Map<Item, Integer> networkDebit) {
        Deque<UndoEntry> stack = undoStacks.get(player.getUUID());
        if (stack != null) for (UndoEntry kept : stack) if (kept.changes() == changes) return;
        record(player, new UndoEntry(dimension, changes, false, networkDebit, System.currentTimeMillis(), null, false));
    }

    /**
     * Record an operation that reverts itself. {@code changes} is only what the history shows.
     * Clears the redo stack.
     */
    public static void recordReversible(ServerPlayer player, ResourceKey<Level> dimension,
                                        Map<BlockPos, BlockChange> changes, Reversal reversal) {
        record(player, new UndoEntry(dimension, changes, player.isCreative(), new HashMap<>(), System.currentTimeMillis(), reversal, false));
    }

    /**
     * Record a world editor edit: it moves no items and keeps what it changed itself, filling in while it
     * runs. Goes in the editor's own history, and clears what that one could redo.
     */
    public static void recordEdit(ServerPlayer player, ResourceKey<Level> dimension, Reversal reversal) {
        record(player, new UndoEntry(dimension, Map.of(), true, new HashMap<>(), System.currentTimeMillis(), reversal, true));
    }

    /**
     * Record an operation that undo/redo reverts without moving items (tool interactions, fluids).
     * Clears the redo stack.
     */
    public static void recordFreeOperation(ServerPlayer player, ResourceKey<Level> dimension,
                                           Map<BlockPos, BlockChange> changes) {
        record(player, new UndoEntry(dimension, changes, true, new HashMap<>(), System.currentTimeMillis(), null, false));
    }

    private static void record(ServerPlayer player, UndoEntry entry) {
        if (entry.changes().isEmpty() && (entry.reversal() == null || entry.reversal().size() < 0)) return;

        UUID id = player.getUUID();
        push(undoStacks.computeIfAbsent(id, k -> new ArrayDeque<>()), entry);

        // New operation invalidates redo history, of its own kind only
        redoStacks.computeIfAbsent(id, k -> new ArrayDeque<>()).removeIf(kept -> kept.editor() == entry.editor());
    }

    // -------------------------------------------------------------------------
    // Undo / Redo
    // -------------------------------------------------------------------------

    /** Whether undoing the newest operation moves no items (creative, tools, fluids). */
    public static boolean nextUndoIsFree(ServerPlayer player, Scope scope) {
        UndoEntry next = newest(undoStacks.get(player.getUUID()), scope);
        return next != null && next.free();
    }

    private static @Nullable UndoEntry newest(@Nullable Deque<UndoEntry> stack, Scope scope) {
        if (stack == null) return null;
        for (UndoEntry entry : stack) {
            if (scope.has(entry)) return entry;
        }
        return null;
    }

    /** Restores right away, or over several ticks when the operation is too big for one. */
    private static void restore(ServerPlayer player, boolean spread, Level level, BlockPos pos, BlockState state,
                                @Nullable CompoundTag data) {
        if (spread) BuildQueue.submitRestore(player, () -> restore(level, pos, state, data));
        else restore(level, pos, state, data);
    }

    /**
     * The order for a restore spread over ticks: removals from the top down, then blocks put back from the
     * ground up, so nothing is left hanging for gravity to take.
     */
    private static void orderForTicks(List<Map.Entry<BlockPos, BlockChange>> todo,
                                      java.util.function.Predicate<BlockChange> removes) {
        todo.sort((a, b) -> {
            boolean first = removes.test(a.getValue()), second = removes.test(b.getValue());
            if (first != second) return first ? -1 : 1;
            int y = Integer.compare(a.getKey().getY(), b.getKey().getY());
            return first ? -y : y;
        });
    }

    private static boolean spread(UndoEntry entry) {
        int perTick = ServerConfig.INSTANCE.blocksPerTick;
        return perTick > 0 && entry.changes().size() > Math.max(perTick, SPREAD_ABOVE);
    }

    /**
     * Undo the most recent operation. Returns the number of blocks restored, or -1 if nothing to undo.
     * Positions changed by someone else since are skipped. For survival operations, undoing a placement
     * refunds the item; restoring a broken or replaced block costs its item (inventory, then AE2), and
     * is skipped if the player can't pay (a replaced position is left as air).
     */
    public static int undo(ServerPlayer player) {
        return undo(player, Scope.ANY);
    }

    public static int undo(ServerPlayer player, Scope scope) {
        UUID id = player.getUUID();
        Deque<UndoEntry> undoStack = undoStacks.get(id);
        UndoEntry entry = newest(undoStack, scope);
        if (entry == null) return -1;
        remove(undoStack, entry);
        if (ArrayBuild.Holder.get() != null) ArrayBuild.Holder.get().undone(entry.changes());
        ServerLevel level = player.server.getLevel(entry.dimension());
        if (level == null) {
            Constants.LOG.warn("[Shapewright] Cannot undo: dimension {} no longer loaded", entry.dimension());
            return -1;
        }

        if (entry.reversal() != null) {
            int count = entry.reversal().undo(player, level);
            CreateGlue.removeWithin(level, entry.changes().keySet());
            push(redoStacks.computeIfAbsent(id, k -> new ArrayDeque<>()), entry);
            return count;
        }

        // Keep positions that are still as we left them
        List<Map.Entry<BlockPos, BlockChange>> todo = new ArrayList<>();
        for (var e : entry.changes().entrySet()) {
            BlockState current = level.getBlockState(e.getKey());
            BlockChange change = e.getValue();
            if (entry.free() || Kind.of(change) == Kind.OTHER || stillOurs(current, change.newState())) {
                todo.add(e);
            }
        }

        // What stands there now (a camo, say) is what redo has to bring back
        for (Iterator<Map.Entry<BlockPos, BlockChange>> it = todo.iterator(); it.hasNext(); ) {
            var e = it.next();
            CompoundTag now = snapshot(level, e.getKey());
            BlockChange change = e.getValue();
            if (!entry.free() && change.with() != null) {
                if (CableCompat.isBus(change.newState())) {
                    // Another cable now, or something hangs on it: it is the player's, and would be lost
                    if (!CableCompat.isOnly(now, change.with())) {
                        it.remove();
                        continue;
                    }
                } else if (FramedCompat.coverIn(now) != change.with()) change = change.withoutCover();
            }
            if (now != null) change = change.withNewData(now);
            if (change != e.getValue()) e.setValue(change);
        }

        boolean spread = spread(entry);
        if (spread) orderForTicks(todo, change -> change.oldState().isAir());
        int restored = 0;
        if (entry.free()) {
            for (var e : todo) {
                restore(player, spread, level, e.getKey(), e.getValue().oldState(), e.getValue().oldData());
                restored++;
            }
        } else {
            Budget budget = Budget.take(player, todo, change -> switch (Kind.of(change)) {
                case BREAK, REPLACE -> worth(change.oldState());
                default -> List.of();
            });
            Map<Item, Integer> refunds = new HashMap<>();
            List<BlockPos> restoredPlacements = new ArrayList<>();
            for (var e : todo) {
                BlockPos pos = e.getKey();
                BlockChange change = e.getValue();
                switch (Kind.of(change)) {
                    case PLACE -> {
                        restore(player, spread, level, pos, change.oldState(), change.oldData());
                        for (Item item : change.price()) refunds.merge(item, 1, Integer::sum);
                    }
                    case BREAK -> {
                        if (!budget.spend(worth(change.oldState()))) continue;
                        restore(player, spread, level, pos, change.oldState(), change.oldData());
                        restoredPlacements.add(pos);
                    }
                    case REPLACE -> {
                        for (Item item : change.price()) refunds.merge(item, 1, Integer::sum);
                        boolean paid = budget.spend(worth(change.oldState()));
                        restore(player, spread, level, pos, paid ? change.oldState() : Blocks.AIR.defaultBlockState(), paid ? change.oldData() : null);
                        if (paid) restoredPlacements.add(pos);
                    }
                    case OTHER -> restore(player, spread, level, pos, change.oldState(), change.oldData());
                }
                restored++;
            }
            refund(player, refunds, entry.networkDebit());
            budget.refundUnspent(player);
            PlacedBlockTracker.trackAll(player.getUUID(), entry.dimension(), restoredPlacements);
        }

        // Super glue laid over this build would otherwise stay behind and glue whatever is built there next
        if (spread) BuildQueue.submitRestore(player, () -> CreateGlue.removeWithin(level, entry.changes().keySet()));
        else CreateGlue.removeWithin(level, entry.changes().keySet());

        push(redoStacks.computeIfAbsent(id, k -> new ArrayDeque<>()), entry);
        return restored;
    }

    /**
     * Redo the most recently undone operation. Returns the number of blocks re-applied, or -1 if nothing to redo.
     * For survival operations, re-placing costs the item (inventory, then AE2) and is skipped if the player
     * can't pay; re-breaking gives the item back.
     */
    public static int redo(ServerPlayer player) {
        return redo(player, Scope.ANY);
    }

    public static int redo(ServerPlayer player, Scope scope) {
        UUID id = player.getUUID();
        Deque<UndoEntry> redoStack = redoStacks.get(id);
        UndoEntry entry = newest(redoStack, scope);
        if (entry == null) return -1;
        remove(redoStack, entry);
        ServerLevel level = player.server.getLevel(entry.dimension());
        if (level == null) {
            Constants.LOG.warn("[Shapewright] Cannot redo: dimension {} no longer loaded", entry.dimension());
            return -1;
        }

        if (entry.reversal() != null) {
            int count = entry.reversal().redo(player, level);
            push(undoStacks.computeIfAbsent(id, k -> new ArrayDeque<>()), entry);
            return count;
        }

        List<Map.Entry<BlockPos, BlockChange>> todo = new ArrayList<>();
        for (var e : entry.changes().entrySet()) {
            BlockState current = level.getBlockState(e.getKey());
            BlockChange change = e.getValue();
            if (entry.free() || Kind.of(change) == Kind.OTHER || current.equals(change.oldState())) {
                todo.add(e);
            }
        }

        boolean spread = spread(entry);
        if (spread) orderForTicks(todo, change -> change.newState().isAir());
        int reapplied = 0;
        if (entry.free()) {
            for (var e : todo) {
                restore(player, spread, level, e.getKey(), e.getValue().newState(), e.getValue().newData());
                reapplied++;
            }
        } else {
            Budget budget = Budget.take(player, todo, change -> switch (Kind.of(change)) {
                case PLACE, REPLACE -> change.price();
                default -> List.of();
            });
            Map<Item, Integer> returned = new HashMap<>();
            List<BlockPos> placedAgain = new ArrayList<>();
            for (var e : todo) {
                BlockPos pos = e.getKey();
                BlockChange change = e.getValue();
                Kind kind = Kind.of(change);
                if ((kind == Kind.PLACE || kind == Kind.REPLACE) && !budget.spend(change.price())) continue;
                if (kind == Kind.BREAK || kind == Kind.REPLACE) for (Item item : worth(change.oldState())) returned.merge(item, 1, Integer::sum);
                if (kind == Kind.PLACE || kind == Kind.REPLACE) placedAgain.add(pos);
                restore(player, spread, level, pos, change.newState(), change.newData());
                reapplied++;
            }
            for (var r : returned.entrySet()) {
                InventoryHelper.giveOrDropItems(player, r.getKey(), r.getValue());
            }
            budget.refundUnspent(player);
            // Whatever redo kept from the network is refundable again by the next undo
            budget.fromNetwork.forEach((item, n) -> entry.networkDebit().merge(item, n, Integer::sum));
            PlacedBlockTracker.trackAll(player.getUUID(), entry.dimension(), placedAgain);
        }

        push(undoStacks.computeIfAbsent(id, k -> new ArrayDeque<>()), entry);
        return reapplied;
    }

    // -------------------------------------------------------------------------
    // Cleanup
    // -------------------------------------------------------------------------

    /**
     * Clear undo/redo stacks for a player (call on disconnect).
     */
    public static void clearPlayer(UUID playerId) {
        undoStacks.remove(playerId);
        redoStacks.remove(playerId);
    }

    // -------------------------------------------------------------------------
    // Internal helpers
    // -------------------------------------------------------------------------

    private static void remove(Deque<UndoEntry> stack, UndoEntry entry) {
        stack.removeIf(kept -> kept == entry);
    }

    /** Adds to the top, and forgets the oldest of the same kind past what one history holds. */
    private static void push(Deque<UndoEntry> stack, UndoEntry entry) {
        stack.push(entry);
        int entries = 0;
        long blocks = 0;
        for (Iterator<UndoEntry> it = stack.iterator(); it.hasNext(); ) {
            UndoEntry kept = it.next();
            if (kept.editor() != entry.editor()) continue;
            entries++;
            blocks += blocks(kept);
            if (entries > MAX_STACK_SIZE || entries > 1 && blocks > MAX_STACK_BLOCKS) it.remove();
        }
    }

    /**
     * Whether the world still holds what the build put at a position. Blocks that connect to their neighbours (fences, panes,
     * walls) re-shape themselves when the next block of the build arrives, so they are told by their block, not by every
     * property; a survival undo that skipped them would leave them standing, paid for and never refunded.
     */
    private static boolean stillOurs(BlockState current, BlockState placed) {
        return current.equals(placed) || !placed.isAir() && current.is(placed.getBlock());
    }

    /** The items a block is made of: two slabs, four candles, nothing for the upper half of a door. */
    private static List<Item> worth(BlockState state) {
        return Collections.nCopies(Materials.cost(state), itemOf(state));
    }

    private static Item itemOf(BlockState state) {
        return state.getBlock().asItem();
    }

    /**
     * Refunds items per type: the part that was paid from the network goes back to it
     * (and is taken off the entry's debit), the rest goes to the inventory.
     */
    private static void refund(ServerPlayer player, Map<Item, Integer> refunds, Map<Item, Integer> networkDebit) {
        for (var r : refunds.entrySet()) {
            Item item = r.getKey();
            if (item == Items.AIR) continue;
            int toNetwork = Math.min(r.getValue(), networkDebit.getOrDefault(item, 0));
            InventoryHelper.returnItems(player, item, r.getValue(), toNetwork);
            if (toNetwork > 0) networkDebit.merge(item, -toNetwork, Integer::sum);
        }
    }

    /**
     * Items taken up front (inventory first, then AE2) for the positions that need paying,
     * so each item type costs one inventory scan and one network call instead of one per block.
     */
    private static final class Budget {
        final Map<Item, Integer> available = new HashMap<>();
        final Map<Item, Integer> fromNetwork = new HashMap<>();

        static Budget take(ServerPlayer player, List<Map.Entry<BlockPos, BlockChange>> changes,
                           java.util.function.Function<BlockChange, List<Item>> cost) {
            Map<Item, Integer> needed = new HashMap<>();
            for (var e : changes) {
                for (Item item : cost.apply(e.getValue())) if (item != Items.AIR) needed.merge(item, 1, Integer::sum);
            }
            Budget budget = new Budget();
            for (var n : needed.entrySet()) {
                InventoryHelper.Taken taken = InventoryHelper.takeItems(player, n.getKey(), n.getValue());
                budget.available.put(n.getKey(), taken.total());
                if (taken.fromNetwork() > 0) budget.fromNetwork.put(n.getKey(), taken.fromNetwork());
            }
            return budget;
        }

        /** Pays for all of them or for none. */
        boolean spend(List<Item> price) {
            for (int i = 0; i < price.size(); i++) {
                if (spend(price.get(i))) continue;
                for (Item paid : price.subList(0, i)) available.merge(paid, 1, Integer::sum);
                return false;
            }
            return true;
        }

        boolean spend(Item item) {
            if (item == Items.AIR) return false;
            int left = available.getOrDefault(item, 0);
            if (left <= 0) return false;
            available.put(item, left - 1);
            return true;
        }

        /** Returns anything taken but not spent (positions skipped after the budget was taken). */
        void refundUnspent(ServerPlayer player) {
            for (var a : available.entrySet()) {
                int left = a.getValue();
                if (left <= 0) continue;
                int toNetwork = Math.min(left, fromNetwork.getOrDefault(a.getKey(), 0));
                InventoryHelper.returnItems(player, a.getKey(), left, toNetwork);
                fromNetwork.merge(a.getKey(), -toNetwork, Integer::sum);
            }
        }
    }
}
