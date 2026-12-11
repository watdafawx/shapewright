package io.github.watdafawx.shapewright.clipboard;

import io.github.watdafawx.shapewright.buildmode.BuildSettings;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipeline;
import io.github.watdafawx.shapewright.buildpipeline.ConstraintSystem;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.network.ClipboardC2SPacket;
import io.github.watdafawx.shapewright.network.ClipboardResultS2CPacket;
import io.github.watdafawx.shapewright.network.HudMessageS2CPacket;
import io.github.watdafawx.shapewright.platform.Services;
import io.github.watdafawx.shapewright.utilities.BlockEntry;
import io.github.watdafawx.shapewright.utilities.BlockSet;
import io.github.watdafawx.shapewright.utilities.BlockStatus;
import io.github.watdafawx.shapewright.utilities.InventoryHelper;
import io.github.watdafawx.shapewright.utilities.PlacedBlockTracker;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Copy, paste and move on the server. The server keeps its own copy, taken from the world when the player
 * selects it; a paste only says where and which way round.
 * <ul>
 *   <li>Creative pastes the blocks exactly, chest contents included.</li>
 *   <li>Survival pays for every block (inventory, then AE2) and gets them as new: no contents, no growth.</li>
 *   <li>Moving takes the real blocks, contents and all, so it costs nothing. It needs the right to break
 *       every one of them and room for all of them, or nothing happens.</li>
 * </ul>
 */
public final class ClipboardServer {

    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    /** Blocks modders mark as unsafe to pick up and put down elsewhere. */
    private static final TagKey<Block> UNMOVABLE = TagKey.create(Registries.BLOCK,
            ResourceLocation.fromNamespaceAndPath("c", "relocation_not_supported"));
    /** How far off a paste may go: the Position tool reaches this far even when the arm does not. */
    private static final int PASTE_RANGE = 100;
    private static final int SLACK = 32;

    private record Held(ResourceKey<Level> dimension, BlockPos min, Clip clip) {}

    private static final Map<UUID, Held> HELD = new HashMap<>();

    private ClipboardServer() {}

    /** The most blocks this player may copy in one go. */
    public static int limit(Player player) {
        return Math.min(ServerConfig.INSTANCE.getMaxBlocksPlaced(player), Clip.MAX_BLOCKS);
    }

    public static void forget(UUID player) {
        HELD.remove(player);
    }

    public static void handle(ClipboardC2SPacket packet, ServerPlayer player) {
        boolean ok = player.getAbilities().mayBuild
                && (packet.paste() ? paste(player, packet) : copy(player, packet.a(), packet.b()));
        Services.NETWORK.sendPayloadToClient(player, new ClipboardResultS2CPacket(packet.paste(), packet.cut(), ok));
    }

    private static boolean copy(ServerPlayer player, BlockPos a, BlockPos b) {
        ServerLevel level = player.serverLevel();
        if (!Clip.fits(a, b)) return refuse(player, "too_big", limit(player));
        BlockPos min = BlockPos.min(a, b), max = BlockPos.max(a, b);
        if (!near(player, min, max, ServerConfig.INSTANCE.getReach(player) + SLACK) || !level.hasChunksAt(min, max)) {
            return refuse(player, "too_far");
        }
        Clip clip = Clip.capture(level, min, max, limit(player), player.isCreative());
        if (clip == null) return refuse(player, "too_big", limit(player));
        if (clip.cells().isEmpty()) return refuse(player, "empty");
        HELD.put(player.getUUID(), new Held(level.dimension(), min, clip));
        return true;
    }

    private static boolean paste(ServerPlayer player, ClipboardC2SPacket packet) {
        Held held = HELD.get(player.getUUID());
        ServerLevel level = player.serverLevel();
        if (held == null || packet.cut() && held.dimension() != level.dimension()) return refuse(player, "copy_again");
        if (held.clip().cells().size() > limit(player)) return refuse(player, "too_big", limit(player));
        Clip.Transform transform = packet.transform();
        BlockPos origin = packet.a();
        Vec3i size = transform.size(held.clip().size());
        BlockPos max = origin.offset(size.getX() - 1, size.getY() - 1, size.getZ() - 1);
        if (!near(player, origin, max, Math.max(ServerConfig.INSTANCE.getReach(player), PASTE_RANGE) + SLACK)
                || !level.hasChunksAt(origin, max)) {
            return refuse(player, "too_far");
        }
        if (!packet.cut()) return stamp(player, level, held.clip().placed(transform, origin), packet.replaceMode());
        if (!move(player, level, held, transform, origin, packet.replaceMode())) return false;
        HELD.remove(player.getUUID()); // what was copied is not there any more
        return true;
    }

    private static boolean near(ServerPlayer player, BlockPos min, BlockPos max, double range) {
        AABB box = new AABB(min.getX(), min.getY(), min.getZ(), max.getX() + 1, max.getY() + 1, max.getZ() + 1);
        return box.distanceToSqr(player.getEyePosition()) <= range * range;
    }

    private static boolean refuse(ServerPlayer player, String key, Object... args) {
        say(player, Component.translatable("shapewright.clipboard." + key, args), false);
        return false;
    }

    /** A line on the player's HUD; the action bar would land on top of it. */
    private static void say(ServerPlayer player, Component message, boolean good) {
        HudMessageS2CPacket.send(player, message, good ? HudMessageS2CPacket.Tone.GOOD : HudMessageS2CPacket.Tone.BAD);
    }

    private static boolean inWorld(Level level, BlockPos pos) {
        return !level.isOutsideBuildHeight(pos) && level.getWorldBorder().isWithinBounds(pos);
    }

    // -------------------------------------------------------------------------
    // Paste
    // -------------------------------------------------------------------------

    /** One pasted block, and what it replaced. */
    private record Piece(BlockPos pos, BlockState before, @Nullable CompoundTag beforeData,
                         BlockState state, @Nullable CompoundTag data) {}

    private static boolean stamp(ServerPlayer player, ServerLevel level, Map<BlockPos, Clip.Cell> cells,
                                 BuildSettings.ReplaceMode replaceMode) {
        boolean creative = player.isCreative();
        Map<BlockPos, BlockState> wanted = new LinkedHashMap<>();
        for (var e : cells.entrySet()) {
            BlockPos pos = e.getKey();
            BlockState state = creative ? e.getValue().state() : Materials.survivalState(e.getValue().state());
            if (state == null || !inWorld(level, pos) || !Services.PLATFORM.mayPlace(player, pos)) continue;
            boolean free = creative ? BuildSettings.canPlaceAt(level, pos, replaceMode, player.getOffhandItem())
                    : level.getBlockState(pos).canBeReplaced();
            if (free) wanted.put(pos, state);
        }
        // Never half a door or half a bed
        wanted.entrySet().removeIf(e -> {
            BlockPos other = Clip.partner(e.getKey(), e.getValue());
            return other != null && !wanted.containsKey(other);
        });
        if (wanted.isEmpty()) return refuse(player, "nothing_pasted");

        Map<Item, Integer> fromNetwork = new HashMap<>();
        if (!creative && !pay(player, wanted.values().stream().toList(), fromNetwork)) return false;

        List<Piece> pieces = new ArrayList<>(wanted.size());
        for (var e : wanted.entrySet()) {
            BlockPos pos = e.getKey();
            BlockEntity old = level.getBlockEntity(pos);
            pieces.add(new Piece(pos, level.getBlockState(pos),
                    creative && old != null ? old.saveWithoutMetadata(level.registryAccess()) : null,
                    e.getValue(), creative ? cells.get(pos).data() : null));
        }
        for (Piece piece : pieces) put(level, piece.pos(), piece.state(), piece.data());
        settle(level, wanted.keySet());

        Map<BlockPos, UndoManager.BlockChange> shown = new LinkedHashMap<>();
        for (Piece piece : pieces) shown.put(piece.pos(), new UndoManager.BlockChange(piece.before(), piece.state()));
        UndoManager.recordReversible(player, level.dimension(), shown, new Stamp(pieces, creative, fromNetwork));
        PlacedBlockTracker.trackAll(player.getUUID(), level.dimension(), wanted.keySet());

        int skipped = cells.size() - pieces.size();
        say(player, skipped == 0
                ? Component.translatable("shapewright.clipboard.pasted", pieces.size())
                : Component.translatable("shapewright.clipboard.pasted_skipped", pieces.size(), skipped), true);
        return true;
    }

    /** Takes the items for these blocks, all of them or none, noting how many came from the AE2 network. */
    private static boolean pay(ServerPlayer player, List<BlockState> states, Map<Item, Integer> fromNetwork) {
        Map<Item, Integer> bill = bill(states);
        for (var e : bill.entrySet()) {
            int have = InventoryHelper.findTotalItemsWithNetwork(player, e.getKey());
            if (have < e.getValue()) return refuse(player, "need", e.getValue() - have, e.getKey().getDescription());
        }
        Map<Item, InventoryHelper.Taken> taken = new HashMap<>();
        for (var e : bill.entrySet()) {
            InventoryHelper.Taken got = InventoryHelper.takeItems(player, e.getKey(), e.getValue());
            taken.put(e.getKey(), got);
            if (got.total() < e.getValue()) {
                taken.forEach((item, t) -> InventoryHelper.returnItems(player, item, t.total(), t.fromNetwork()));
                return refuse(player, "need", e.getValue() - got.total(), e.getKey().getDescription());
            }
        }
        taken.forEach((item, t) -> {
            if (t.fromNetwork() > 0) fromNetwork.merge(item, t.fromNetwork(), Integer::sum);
        });
        return true;
    }

    private static Map<Item, Integer> bill(List<BlockState> states) {
        Map<Item, Integer> bill = new LinkedHashMap<>();
        for (BlockState state : states) {
            int cost = Materials.cost(state);
            if (cost > 0) bill.merge(state.getBlock().asItem(), cost, Integer::sum);
        }
        return bill;
    }

    /** Undoes a paste: takes back the blocks still standing as pasted and refunds exactly what they cost. */
    private static final class Stamp implements UndoManager.Reversal {
        private List<Piece> standing;
        private List<Piece> undone = List.of();
        private final boolean creative;
        private final Map<Item, Integer> fromNetwork;

        Stamp(List<Piece> pieces, boolean creative, Map<Item, Integer> fromNetwork) {
            this.standing = pieces;
            this.creative = creative;
            this.fromNetwork = fromNetwork;
        }

        @Override
        public int undo(ServerPlayer player, ServerLevel level) {
            List<Piece> mine = standing.stream()
                    .filter(p -> Materials.same(level.getBlockState(p.pos()), p.state())).toList();
            for (Piece piece : mine.reversed()) {
                // Survival keeps whatever was put into a pasted chest since: it drops
                if (creative) level.removeBlockEntity(piece.pos());
                level.setBlock(piece.pos(), piece.before(), QUIET);
                load(level, piece.pos(), piece.beforeData());
            }
            settle(level, mine.stream().map(Piece::pos).toList());
            if (!creative) {
                bill(mine.stream().map(Piece::state).toList()).forEach((item, n) -> {
                    int back = Math.min(n, fromNetwork.getOrDefault(item, 0));
                    InventoryHelper.returnItems(player, item, n, back);
                    if (back > 0) fromNetwork.merge(item, -back, Integer::sum);
                });
            }
            undone = mine;
            standing = List.of();
            return mine.size();
        }

        @Override
        public int redo(ServerPlayer player, ServerLevel level) {
            List<Piece> open = undone.stream()
                    .filter(p -> level.getBlockState(p.pos()).getBlock() == p.before().getBlock()
                            && Services.PLATFORM.mayPlace(player, p.pos()))
                    .toList();
            if (open.isEmpty() || !creative && !pay(player, open.stream().map(Piece::state).toList(), fromNetwork)) return 0;
            for (Piece piece : open) put(level, piece.pos(), piece.state(), piece.data());
            List<BlockPos> positions = open.stream().map(Piece::pos).toList();
            settle(level, positions);
            PlacedBlockTracker.trackAll(player.getUUID(), level.dimension(), positions);
            standing = open;
            return open.size();
        }
    }

    // -------------------------------------------------------------------------
    // Move
    // -------------------------------------------------------------------------

    /** One block's trip: the state it had at {@code home} and the one it has {@code away}. */
    private record Shift(BlockPos home, BlockPos away, BlockState homeState, BlockState awayState) {}

    private record Saved(BlockState state, @Nullable CompoundTag data) {}

    private static boolean move(ServerPlayer player, ServerLevel level, Held held, Clip.Transform transform,
                                BlockPos origin, BuildSettings.ReplaceMode replaceMode) {
        boolean creative = player.isCreative();
        if (!creative && !ServerConfig.INSTANCE.survivalAllowBreaking) return refuse(player, "move_disabled");

        List<Shift> shifts = new ArrayList<>(held.clip().cells().size());
        BlockSet sources = new BlockSet();
        for (Clip.Cell cell : held.clip().cells()) {
            BlockPos home = held.min().offset(cell.pos());
            BlockState now = level.getBlockState(home);
            if (!level.isLoaded(home) || now.getBlock() != cell.state().getBlock()) return refuse(player, "changed");
            if (!creative && (now.getDestroySpeed(level, home) < 0 || now.is(UNMOVABLE))) {
                return refuse(player, "cant_move", now.getBlock().getName());
            }
            if (!Services.PLATFORM.mayBreak(player, home, now)) return refuse(player, "protected");
            sources.add(new BlockEntry(home));
            shifts.add(new Shift(home, origin.offset(transform.apply(cell.pos(), held.clip().size())), now, transform.apply(now)));
        }

        // The server's breaking rules: only placed blocks, hardness, tools
        ConstraintSystem.setPlacementContext(new ConstraintSystem.PlacementContext(false));
        try {
            ConstraintSystem.INSTANCE.processBlocks(sources, player, BuildPipeline.BuildState.BREAKING);
        } finally {
            ConstraintSystem.clearPlacementContext();
        }
        for (var e : sources.entrySet()) {
            BlockStatus status = e.getValue().getStatus();
            if (status.isValid()) continue;
            Component name = level.getBlockState(e.getKey()).getBlock().getName();
            return refuse(player, status == BlockStatus.NOT_PLACED_BY_PLAYER ? "not_yours" : "cant_move", name);
        }

        Set<BlockPos> homes = sources.keySet();
        for (Shift shift : shifts) {
            BlockPos away = shift.away();
            if (!inWorld(level, away) || !Services.PLATFORM.mayPlace(player, away)) return refuse(player, "protected");
            if (homes.contains(away)) continue;
            boolean free = creative ? BuildSettings.canPlaceAt(level, away, replaceMode, player.getOffhandItem())
                    : level.getBlockState(away).canBeReplaced();
            if (!free) return refuse(player, "no_room");
        }

        Move moved = new Move(shifts);
        moved.go(level);
        Map<BlockPos, UndoManager.BlockChange> shown = new LinkedHashMap<>();
        for (Shift shift : moved.shifts) {
            shown.put(shift.away(), new UndoManager.BlockChange(Blocks.AIR.defaultBlockState(), shift.awayState()));
        }
        for (Shift shift : moved.shifts) {
            shown.putIfAbsent(shift.home(), new UndoManager.BlockChange(shift.homeState(), Blocks.AIR.defaultBlockState()));
        }
        UndoManager.recordReversible(player, level.dimension(), shown, moved);
        PlacedBlockTracker.trackAll(player.getUUID(), level.dimension(), moved.shifts.stream().map(Shift::away).toList());
        say(player, Component.translatable("shapewright.clipboard.moved", shifts.size()), true);
        return true;
    }

    /** A move, and its way back. Nothing is created or destroyed either way. */
    private static final class Move implements UndoManager.Reversal {
        private List<Shift> shifts;
        /** What stood where the blocks went (creative only: survival needs the room to be empty). */
        private Map<BlockPos, Saved> covered = Map.of();

        Move(List<Shift> shifts) {
            this.shifts = shifts;
        }

        void go(ServerLevel level) {
            Set<BlockPos> homes = new HashSet<>();
            for (Shift s : shifts) homes.add(s.home());
            Map<BlockPos, Saved> under = new HashMap<>();
            for (Shift s : shifts) {
                BlockState state = level.getBlockState(s.away());
                if (homes.contains(s.away()) || state.isAir()) continue;
                BlockEntity be = level.getBlockEntity(s.away());
                under.put(s.away(), new Saved(state, be == null ? null : be.saveWithoutMetadata(level.registryAccess())));
            }
            Map<BlockPos, BlockPos> route = new LinkedHashMap<>();
            Map<BlockPos, BlockState> states = new HashMap<>();
            for (Shift s : shifts) {
                route.put(s.home(), s.away());
                states.put(s.away(), s.awayState());
            }
            relocate(level, route, states, Map.of());
            covered = under;
            // Fences and the like may have joined up with their new neighbours
            shifts = shifts.stream()
                    .map(s -> new Shift(s.home(), s.away(), s.homeState(), level.getBlockState(s.away()))).toList();
        }

        @Override
        public int undo(ServerPlayer player, ServerLevel level) {
            List<Shift> back = movable(level, shifts, true);
            Map<BlockPos, BlockPos> route = new LinkedHashMap<>();
            Map<BlockPos, BlockState> states = new HashMap<>();
            Map<BlockPos, Saved> uncovered = new HashMap<>();
            for (Shift s : back) {
                route.put(s.away(), s.home());
                states.put(s.home(), s.homeState());
                Saved saved = covered.get(s.away());
                if (saved != null) uncovered.put(s.away(), saved);
            }
            relocate(level, route, states, uncovered);
            PlacedBlockTracker.trackAll(player.getUUID(), level.dimension(), back.stream().map(Shift::home).toList());
            shifts = back;
            if (back.isEmpty()) refuse(player, "changed");
            return back.size();
        }

        @Override
        public int redo(ServerPlayer player, ServerLevel level) {
            shifts = movable(level, shifts, false);
            go(level);
            PlacedBlockTracker.trackAll(player.getUUID(), level.dimension(), shifts.stream().map(Shift::away).toList());
            return shifts.size();
        }

        /** The trips that can still be made: the block is there as it was left, and its destination is free. */
        private List<Shift> movable(ServerLevel level, List<Shift> from, boolean backwards) {
            List<Shift> list = new ArrayList<>();
            for (Shift s : from) {
                if (Materials.same(level.getBlockState(backwards ? s.away() : s.home()),
                        backwards ? s.awayState() : s.homeState())) list.add(s);
            }
            // A destination counts as free when another block is about to leave it, so dropping one trip
            // can block others
            while (true) {
                Set<BlockPos> leaving = new HashSet<>();
                for (Shift s : list) leaving.add(backwards ? s.away() : s.home());
                boolean dropped = list.removeIf(s -> {
                    BlockPos to = backwards ? s.home() : s.away();
                    if (leaving.contains(to)) return false;
                    BlockState there = level.getBlockState(to);
                    Saved wasThere = backwards ? null : covered.get(to);
                    return !there.canBeReplaced() && (wasThere == null || there.getBlock() != wasThere.state().getBlock());
                });
                if (!dropped) return list;
            }
        }
    }

    /**
     * Picks blocks up and puts them down elsewhere, all lifted before any is set down so the old and new
     * places may overlap. {@code uncovered} is put back where blocks left from.
     */
    private static void relocate(ServerLevel level, Map<BlockPos, BlockPos> route, Map<BlockPos, BlockState> states,
                                 Map<BlockPos, Saved> uncovered) {
        Map<BlockPos, CompoundTag> carried = new HashMap<>();
        route.forEach((from, to) -> {
            BlockEntity be = level.getBlockEntity(from);
            if (be != null) carried.put(to, be.saveWithoutMetadata(level.registryAccess()));
        });
        List<BlockPos> lifted = new ArrayList<>(route.keySet());
        lifted.sort(Comparator.comparingInt((BlockPos p) -> p.getY()).reversed());
        for (BlockPos pos : lifted) {
            level.removeBlockEntity(pos); // so nothing spills out of it
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), QUIET);
        }
        List<BlockPos> down = new ArrayList<>(route.values());
        down.sort(Comparator.comparingInt(BlockPos::getY));
        for (BlockPos pos : down) put(level, pos, states.get(pos), carried.get(pos));
        Set<BlockPos> changed = new HashSet<>(lifted);
        changed.addAll(down);
        uncovered.forEach((pos, saved) -> {
            if (!states.containsKey(pos)) put(level, pos, saved.state(), saved.data());
        });
        settle(level, changed);
    }

    // -------------------------------------------------------------------------
    // World changes
    // -------------------------------------------------------------------------

    /** Sets a block without updating its neighbours: {@link #settle} does that once everything is in. */
    private static void put(ServerLevel level, BlockPos pos, BlockState state, @Nullable CompoundTag data) {
        level.removeBlockEntity(pos);
        level.setBlock(pos, state, QUIET);
        load(level, pos, data);
    }

    private static void load(ServerLevel level, BlockPos pos, @Nullable CompoundTag data) {
        if (data == null) return;
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null) return;
        be.loadWithComponents(data, level.registryAccess());
        be.setChanged();
        BlockState state = level.getBlockState(pos);
        level.sendBlockUpdated(pos, state, state, Block.UPDATE_CLIENTS);
    }

    private static void settle(ServerLevel level, Iterable<BlockPos> positions) {
        for (BlockPos pos : positions) {
            BlockState state = level.getBlockState(pos);
            state.updateNeighbourShapes(level, pos, Block.UPDATE_CLIENTS);
            level.blockUpdated(pos, state.getBlock());
        }
    }
}
