package io.github.watdafawx.shapewright.living.server;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.compat.ae2.AE2Integration;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.item.WrightHammerItem;
import io.github.watdafawx.shapewright.living.Blueprint;
import io.github.watdafawx.shapewright.living.Cost;
import io.github.watdafawx.shapewright.living.Material;
import io.github.watdafawx.shapewright.living.Spec;
import io.github.watdafawx.shapewright.living.net.*;
import io.github.watdafawx.shapewright.platform.Services;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import io.github.watdafawx.shapewright.utilities.InventoryHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * Server side of living builds. Every change is "make this build match this spec": the difference to what
 * stands there is worked out, paid (inventory, then ME network) or refunded, and only then applied. An
 * edit that cannot be afforded changes nothing.
 *
 * <p>Items cannot be duplicated because a refund is only ever what was recorded as paid for a block, and
 * only while that block is still standing.
 */
public final class LivingServer {

    /** Silent block change: tell clients, but no shape updates (a door half would break and drop itself) and no drops. */
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    /** How far from the player a control point may be. */
    private static final double REACH = 128;
    private static final double SYNC_RANGE = 192;
    private static final double EFFECT_RANGE_SQ = 160 * 160;
    private static final int HISTORY = 32;

    /** One edit, for undo. A null spec means "no build". */
    private record Step(UUID build, ResourceKey<Level> dimension, @Nullable Spec before, @Nullable Spec after) {}

    private static final Map<UUID, Deque<Step>> history = new HashMap<>();
    /** What each player's last refused edit was short of. */
    private static final Map<UUID, List<AE2Integration.CraftRequest>> shortages = new HashMap<>();

    private LivingServer() {}

    /** Forget undo history, when the server stops. */
    public static void clear() {
        history.clear();
        shortages.clear();
    }

    public static void handle(LivingActionC2S packet, ServerPlayer player) {
        try {
            switch (packet.action()) {
                case SYNC -> sendSync(player);
                case STOCK -> sendStock(player);
                case CRAFT_MISSING -> craftMissing(player);
                case UNDO -> {
                    if (mayUse(player)) undo(player);
                }
                case CREATE, UPDATE -> {
                    if (!mayUse(player)) return;
                    Spec spec = Spec.load(packet.spec());
                    edit(player, packet.id(), spec, packet.action() == LivingActionC2S.Action.CREATE, true);
                }
                case REMOVE -> {
                    if (mayUse(player)) edit(player, packet.id(), null, false, true);
                }
            }
        } catch (RuntimeException e) {
            Constants.LOG.error("[Shapewright] living build action {} failed", packet.action(), e);
        }
    }

    private static boolean mayUse(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && player.mayBuild()
                && (player.getMainHandItem().getItem() instanceof WrightHammerItem
                || player.getOffhandItem().getItem() instanceof WrightHammerItem);
    }

    // ---- editing ------------------------------------------------------------------------------------

    private record Placement(BlockPos pos, BlockState state, Cost cost) {}

    private record Removal(BlockPos pos, LivingBuild.Cell cell) {}

    /**
     * Makes build {@code id} match {@code spec} (null = take it down).
     *
     * @return whether it happened
     */
    private static boolean edit(ServerPlayer player, UUID id, @Nullable Spec spec, boolean creating, boolean record) {
        // Blocks still flying in from the last edit must land before they can be compared against
        BuildQueue.finish(player.getUUID());
        ServerLevel level = player.serverLevel();
        LivingData data = LivingData.get(level);
        LivingBuild old = data.get(id);
        if (old != null) BuildQueue.finish(old.owner); // an op editing while the owner's blocks are in the air

        if (creating && old != null) return false;
        if (old == null && spec == null) return refuse(player, id, "gone");
        if (old != null && !old.owner.equals(player.getUUID()) && !player.hasPermissions(2)) return refuse(player, id, "not_yours");

        Blueprint plan = new Blueprint(Map.of(), Set.of());
        if (spec != null) {
            if (!spec.isBuildable()) return refuse(player, id, "bad_shape", (int) Spec.MAX_LENGTH);
            if (!Material.isValidBase(net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(spec.material()))) {
                return refuse(player, id, "bad_material");
            }
            for (BlockPos point : spec.points()) {
                if (!point.closerToCenterThan(player.position(), REACH)) return refuse(player, id, "too_far");
            }
            plan = Blueprint.of(spec);
            int limit = ServerConfig.INSTANCE.getMaxBlocksPlaced(player);
            if (plan.blocks().size() > limit) return refuse(player, id, "too_big", plan.blocks().size(), limit);
        }
        Map<BlockPos, LivingBuild.Cell> owned = old == null ? Map.of() : old.cells;
        for (BlockPos pos : plan.blocks().keySet()) {
            if (level.isOutsideBuildHeight(pos) || !level.isLoaded(pos)) return refuse(player, id, "unloaded");
        }
        for (BlockPos pos : owned.keySet()) {
            if (!level.isLoaded(pos)) return refuse(player, id, "unloaded");
        }

        // 1. What changes
        List<Placement> placements = new ArrayList<>();
        List<Removal> removals = new ArrayList<>();
        Map<BlockPos, LivingBuild.Cell> kept = new LinkedHashMap<>();
        List<Placement> restate = new ArrayList<>();
        int blocked = 0;
        for (var e : plan.blocks().entrySet()) {
            BlockPos pos = e.getKey();
            BlockState wanted = e.getValue();
            BlockState there = level.getBlockState(pos);
            LivingBuild.Cell cell = owned.get(pos);
            boolean ours = cell != null && stillThere(there, cell);
            if (ours && wanted.getBlock() == cell.state().getBlock() && Cost.of(wanted).equals(Cost.of(cell.state()))) {
                kept.put(pos, new LivingBuild.Cell(wanted, cell.paid(), cell.count(), cell.network()));
                if (!wanted.equals(cell.state())) restate.add(new Placement(pos, wanted, Cost.FREE));
            } else if (ours) {
                if (!Services.PLATFORM.mayBreak(player, pos, there)) return refuse(player, id, "protected");
                removals.add(new Removal(pos, cell));
                placements.add(new Placement(pos, wanted, Cost.of(wanted)));
            } else if (there.canBeReplaced() && Services.PLATFORM.mayPlace(player, pos)) {
                placements.add(new Placement(pos, wanted, Cost.of(wanted)));
            } else {
                blocked++;
            }
        }
        for (var e : owned.entrySet()) {
            if (plan.blocks().containsKey(e.getKey())) continue;
            BlockState there = level.getBlockState(e.getKey());
            if (!stillThere(there, e.getValue())) continue; // already gone: nothing to give back
            if (!Services.PLATFORM.mayBreak(player, e.getKey(), there)) return refuse(player, id, "protected");
            removals.add(new Removal(e.getKey(), e.getValue()));
        }
        if (spec != null && placements.isEmpty() && kept.isEmpty()) return refuse(player, id, "no_room");

        // 2. Pay for it
        boolean creative = player.isCreative();
        Map<Item, Integer> need = new LinkedHashMap<>(), back = new LinkedHashMap<>(), backFromNetwork = new HashMap<>();
        if (!creative) {
            for (Placement p : placements) {
                if (p.cost().count() > 0) need.merge(p.cost().item(), p.cost().count(), Integer::sum);
            }
        }
        for (Removal r : removals) {
            if (r.cell().count() <= 0) continue;
            back.merge(r.cell().paid(), r.cell().count(), Integer::sum);
            if (r.cell().network()) backFromNetwork.merge(r.cell().paid(), r.cell().count(), Integer::sum);
        }

        List<LivingStatusS2C.Missing> missing = new ArrayList<>();
        for (var e : need.entrySet()) {
            int owed = e.getValue() - back.getOrDefault(e.getKey(), 0);
            if (owed <= 0) continue;
            AE2Integration.NetworkInfo network = AE2Integration.queryNetworkInfo(player, e.getKey());
            long have = (long) InventoryHelper.findTotalItemsInInventory(player, e.getKey()) + network.count();
            if (have < owed) {
                missing.add(new LivingStatusS2C.Missing(e.getKey(), (int) (owed - have), network.craftable()));
            }
        }
        if (!missing.isEmpty()) return refuseShort(player, id, missing);

        // How many of each new item came from the network, to remember it on the cells
        Map<Item, Integer> networkPool = new HashMap<>();
        List<LivingStatusS2C.Amount> used = new ArrayList<>(), refunded = new ArrayList<>();
        Map<Item, InventoryHelper.Taken> taken = new LinkedHashMap<>();
        for (var e : need.entrySet()) {
            int owed = e.getValue() - back.getOrDefault(e.getKey(), 0);
            if (owed <= 0) continue;
            InventoryHelper.Taken t = InventoryHelper.takeItems(player, e.getKey(), owed);
            taken.put(e.getKey(), t);
            if (t.total() < owed) { // the network changed under us
                taken.forEach((item, got) -> InventoryHelper.returnItems(player, item, got.total(), got.fromNetwork()));
                return refuseShort(player, id, List.of(new LivingStatusS2C.Missing(e.getKey(), owed - t.total(), false)));
            }
            used.add(new LivingStatusS2C.Amount(e.getKey(), t.total(), t.fromNetwork()));
        }
        Set<Item> items = new LinkedHashSet<>(back.keySet());
        items.addAll(need.keySet());
        for (Item item : items) {
            int returning = back.getOrDefault(item, 0), wanted = need.getOrDefault(item, 0);
            int fromNetwork = backFromNetwork.getOrDefault(item, 0);
            InventoryHelper.Taken t = taken.get(item);
            if (t != null) fromNetwork += t.fromNetwork();
            if (returning > wanted) {
                int give = returning - wanted;
                int toNetwork = Math.min(give, fromNetwork);
                int sent = giveBack(player, item, give, toNetwork);
                fromNetwork -= toNetwork;
                refunded.add(new LivingStatusS2C.Amount(item, give, sent));
            }
            networkPool.put(item, fromNetwork);
        }

        // 3. Change the world
        LivingBuild build = old != null ? old : new LivingBuild(id, player.getUUID(), spec);
        Spec before = old == null ? null : old.spec;
        crumble(level, removals);
        for (Removal r : removals) level.setBlock(r.pos(), Blocks.AIR.defaultBlockState(), QUIET);
        Headroom headroom = spec == null ? new Headroom(List.of(), 0) : clearHeadroom(player, level, data, id, plan, owned.keySet());
        List<BlockPos> cleared = headroom.cleared();

        build.cells.clear();
        build.cells.putAll(kept);
        for (Placement p : restate) level.setBlock(p.pos(), p.state(), QUIET);
        BuildQueue.begin();
        for (Placement p : placements) {
            int count = creative ? 0 : p.cost().count();
            boolean network = false;
            if (count > 0) {
                int left = networkPool.getOrDefault(p.cost().item(), 0);
                if (left >= count) {
                    network = true;
                    networkPool.put(p.cost().item(), left - count);
                }
            }
            LivingBuild.Cell cell = new LivingBuild.Cell(p.state(), p.cost().item(), count, network);
            build.cells.put(p.pos(), cell);
            BuildQueue.submitPlacement(player, level, p.pos(), p.state(), () -> {
                if (level.getBlockState(p.pos()).canBeReplaced()) {
                    level.setBlock(p.pos(), p.state(), QUIET);
                } else if (build.cells.remove(p.pos(), cell)) {
                    // Something moved in while the block was on its way: hand the material back
                    giveBack(player, cell.paid(), cell.count(), cell.network() ? cell.count() : 0);
                    data.setDirty();
                }
            });
        }
        BuildQueue.layerNewest(player.getUUID(), player.blockPosition());
        List<BlockPos> touched = new ArrayList<>(removals.size() + placements.size() + cleared.size() + restate.size());
        removals.forEach(r -> touched.add(r.pos()));
        placements.forEach(p -> touched.add(p.pos()));
        restate.forEach(p -> touched.add(p.pos()));
        BuildQueue.submit(player, () -> settle(level, touched));

        if (spec == null) {
            data.remove(id);
        } else {
            build.spec = spec;
            data.put(build);
        }
        if (record) {
            Deque<Step> steps = history.computeIfAbsent(player.getUUID(), k -> new ArrayDeque<>());
            steps.push(new Step(id, level.dimension(), before, spec));
            while (steps.size() > HISTORY) steps.removeLast();
        }
        shortages.remove(player.getUUID());

        String what = spec == null ? "removed" : before == null ? "built" : "changed";
        Component message = headroom.needTool() > 0
                ? Component.translatable("shapewright.living.msg." + what + "_need_tool", headroom.needTool())
                : blocked > 0
                ? Component.translatable("shapewright.living.msg." + what + "_blocked", blocked)
                : Component.translatable("shapewright.living.msg." + what);
        send(player, new LivingStatusS2C(true, id, message, used, refunded, List.of()));
        broadcast(level);
        return true;
    }

    /**
     * Whether the world still holds what this build put there. The block alone is not enough: a double slab
     * broken and replaced by a single one would otherwise be refunded as two.
     */
    private static boolean stillThere(BlockState there, LivingBuild.Cell cell) {
        return there.getBlock() == cell.state().getBlock() && Cost.of(there).equals(Cost.of(cell.state()));
    }

    /** Returns items: {@code toNetwork} of them to the ME network, the rest to the inventory, and what doesn't fit there too. */
    private static int giveBack(ServerPlayer player, Item item, int count, int toNetwork) {
        if (count <= 0) return 0;
        int sent = AE2Integration.insertIntoNetwork(player, item, Math.min(count, toNetwork));
        int left = count - sent;
        while (left > 0) {
            ItemStack stack = new ItemStack(item, Math.min(left, item.getDefaultMaxStackSize()));
            int size = stack.getCount();
            player.getInventory().add(stack);
            left -= size;
            if (!stack.isEmpty()) {
                // Inventory full: better stored than dropped on the floor
                int stored = AE2Integration.insertIntoNetwork(player, item, stack.getCount());
                sent += stored;
                stack.shrink(stored);
                if (!stack.isEmpty()) InventoryHelper.giveOrDropItems(player, stack);
            }
        }
        return sent;
    }

    /** What clearing the way did: the blocks removed, and how many are in the way that the player has no tool for. */
    private record Headroom(List<BlockPos> cleared, int needTool) {}

    /** Empties the space a build needs (headroom over stairs), handing the player what was there. */
    private static Headroom clearHeadroom(ServerPlayer player, ServerLevel level, LivingData data, UUID id,
                                                Blueprint plan, Set<BlockPos> own) {
        List<BlockPos> cleared = new ArrayList<>();
        int needTool = 0;
        ServerConfig config = ServerConfig.INSTANCE;
        boolean creative = player.isCreative();
        if (plan.clear().isEmpty() || !creative && !config.survivalAllowBreaking) return new Headroom(cleared, 0);
        Set<BlockPos> othersBlocks = new HashSet<>();
        for (LivingBuild other : data.all()) {
            if (!other.id.equals(id) && !other.owner.equals(player.getUUID())) othersBlocks.addAll(other.cells.keySet());
        }
        for (BlockPos pos : plan.clear()) {
            if (own.contains(pos) || plan.blocks().containsKey(pos) || othersBlocks.contains(pos)) continue;
            if (level.isOutsideBuildHeight(pos) || !level.isLoaded(pos)) continue;
            BlockState state = level.getBlockState(pos);
            if (state.isAir() || state.getBlock() instanceof LiquidBlock || state.hasBlockEntity()) continue;
            float hardness = state.getDestroySpeed(level, pos);
            if (hardness < 0 || !Services.PLATFORM.mayBreak(player, pos, state)) continue;
            if (!creative) {
                if (config.survivalMaxHardness >= 0 && hardness > config.survivalMaxHardness) continue;
                // Stone in the way still takes a pickaxe, whatever the bulk-breaking settings say
                if (!InventoryHelper.hasCorrectToolForBlock(player, state)) {
                    needTool++;
                    continue;
                }
                ItemStack tool = InventoryHelper.findCorrectTool(player, state);
                for (ItemStack drop : Block.getDrops(state, level, pos, null, player, tool)) {
                    InventoryHelper.giveOrDropItems(player, drop);
                }
                if (config.survivalUseDurability) InventoryHelper.damageCorrectTool(player, state);
            }
            level.levelEvent(2001, pos, Block.getId(state));
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            cleared.add(pos);
        }
        return new Headroom(cleared, needTool);
    }

    /** After everything landed: let fences join up, stairs turn corners, and neighbours react. */
    private static void settle(ServerLevel level, List<BlockPos> touched) {
        for (BlockPos pos : touched) {
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) continue;
            BlockState joined = Block.updateFromNeighbourShapes(state, level, pos);
            // Only the shape may change: an unsupported lantern stays rather than popping off
            if (joined != state && joined.getBlock() == state.getBlock()) level.setBlock(pos, joined, QUIET);
        }
        for (BlockPos pos : touched) {
            BlockState state = level.getBlockState(pos);
            state.updateNeighbourShapes(level, pos, Block.UPDATE_CLIENTS);
            level.updateNeighborsAt(pos, state.getBlock());
        }
    }

    // ---- undo, craft --------------------------------------------------------------------------------

    private static void undo(ServerPlayer player) {
        Deque<Step> steps = history.get(player.getUUID());
        if (steps == null || steps.isEmpty()) {
            refuse(player, new UUID(0, 0), "nothing_to_undo");
            return;
        }
        Step step = steps.peek();
        if (!step.dimension().equals(player.serverLevel().dimension())) {
            refuse(player, step.build(), "other_dimension");
            return;
        }
        LivingBuild current = LivingData.get(player.serverLevel()).get(step.build());
        if (step.before() == null && current == null) {
            steps.pop();
            return;
        }
        boolean done = edit(player, step.build(), step.before(), current == null, false);
        if (done) steps.pop();
    }

    private static void craftMissing(ServerPlayer player) {
        List<AE2Integration.CraftRequest> wanted = shortages.get(player.getUUID());
        if (wanted == null || wanted.isEmpty()) return;
        shortages.remove(player.getUUID());
        AE2Integration.requestCrafts(player, wanted, results -> {
            long started = results.stream().filter(r -> r.outcome() == AE2Integration.CraftOutcome.STARTED).count();
            AE2Integration.CraftResult failed = results.stream()
                    .filter(r -> r.outcome() != AE2Integration.CraftOutcome.STARTED).findFirst().orElse(null);
            Component message = failed == null
                    ? Component.translatable("shapewright.living.msg.crafting", started)
                    : Component.translatable("shapewright.living.msg.craft_failed",
                    new ItemStack(failed.item()).getHoverName(),
                    Component.translatable("shapewright.living.msg.craft." + failed.outcome().name().toLowerCase(Locale.ROOT)));
            send(player, new LivingStatusS2C(failed == null, new UUID(0, 0), message, List.of(), List.of(), List.of()));
        });
    }

    // ---- replies ------------------------------------------------------------------------------------

    private static boolean refuse(ServerPlayer player, UUID id, String why, Object... args) {
        send(player, new LivingStatusS2C(false, id, Component.translatable("shapewright.living.msg." + why, args),
                List.of(), List.of(), List.of()));
        broadcast(player.serverLevel());
        return false;
    }

    private static boolean refuseShort(ServerPlayer player, UUID id, List<LivingStatusS2C.Missing> missing) {
        shortages.put(player.getUUID(), missing.stream().filter(LivingStatusS2C.Missing::craftable)
                .map(m -> new AE2Integration.CraftRequest(m.item(), m.count())).toList());
        LivingStatusS2C.Missing first = missing.getFirst();
        send(player, new LivingStatusS2C(false, id, Component.translatable("shapewright.living.msg.missing",
                first.count(), new ItemStack(first.item()).getHoverName()), List.of(), List.of(), missing));
        return false;
    }

    private static void send(ServerPlayer player, CustomPacketPayload packet) {
        Services.NETWORK.sendPayloadToClient(player, packet);
    }

    private static void broadcast(ServerLevel level) {
        for (ServerPlayer player : level.players()) sendSync(player);
    }

    private static void sendSync(ServerPlayer player) {
        List<LivingSyncS2C.Entry> out = new ArrayList<>();
        for (LivingBuild build : LivingData.get(player.serverLevel()).all()) {
            if (out.size() >= LivingSyncS2C.MAX_BUILDS) break;
            if (build.spec.points().stream().noneMatch(p -> p.closerToCenterThan(player.position(), SYNC_RANGE))) continue;
            boolean editable = build.owner.equals(player.getUUID()) || player.hasPermissions(2);
            out.add(new LivingSyncS2C.Entry(build.id, build.spec.save(), editable));
        }
        send(player, new LivingSyncS2C(out));
    }

    private static void sendStock(ServerPlayer player) {
        Map<Item, int[]> counts = new LinkedHashMap<>();
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (!stack.isEmpty() && relevant(stack.getItem())) counts.computeIfAbsent(stack.getItem(), k -> new int[2])[0] += stack.getCount();
        }
        AE2Integration.listNetwork(player).forEach((item, amount) -> {
            if (relevant(item)) counts.computeIfAbsent(item, k -> new int[2])[1] = (int) Math.min(amount, Integer.MAX_VALUE);
        });
        List<LivingStockS2C.Stock> out = new ArrayList<>(counts.size());
        counts.forEach((item, c) -> out.add(new LivingStockS2C.Stock(item, c[0], c[1],
                Material.isValidBase(((BlockItem) item).getBlock()))));
        out.sort(Comparator.comparing((LivingStockS2C.Stock s) -> !s.family())
                .thenComparing(s -> -(long) s.total()));
        send(player, new LivingStockS2C(AE2Integration.hasNetwork(player), out));
    }

    /** Whether builds can use this: a material, or one of the shaped blocks that go with one. */
    private static boolean relevant(Item item) {
        if (!(item instanceof BlockItem blockItem)) return false;
        Block block = blockItem.getBlock();
        return block instanceof StairBlock || block instanceof SlabBlock || block instanceof WallBlock
                || block instanceof FenceBlock || block instanceof FenceGateBlock || block instanceof DoorBlock
                || block instanceof LanternBlock || block == Blocks.GLASS_PANE || Material.isValidBase(block);
    }

    private static void crumble(ServerLevel level, List<Removal> removals) {
        if (removals.isEmpty()) return;
        int n = Math.min(removals.size(), LivingCrumbleS2C.MAX_BLOCKS);
        long[] positions = new long[n];
        int[] states = new int[n];
        for (int i = 0; i < n; i++) {
            BlockPos pos = removals.get(i).pos();
            positions[i] = pos.asLong();
            states[i] = Block.getId(level.getBlockState(pos));
        }
        BlockPos first = removals.getFirst().pos();
        LivingCrumbleS2C packet = new LivingCrumbleS2C(positions, states);
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(first.getX(), first.getY(), first.getZ()) <= EFFECT_RANGE_SQ) send(player, packet);
        }
    }
}
