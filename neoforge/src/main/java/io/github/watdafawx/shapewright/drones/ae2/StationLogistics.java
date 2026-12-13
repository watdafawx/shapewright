package io.github.watdafawx.shapewright.drones.ae2;

import appeng.api.config.Actionable;
import appeng.api.config.PowerMultiplier;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IManagedGridNode;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingRequester;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.networking.crafting.ICraftingSimulationRequester;
import appeng.api.networking.crafting.ICraftingSubmitResult;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.StorageHelper;
import com.google.common.collect.ImmutableSet;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.config.StationConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Future;

/**
 * Everything the Drone Station does with its ME network: pulling build materials (with AE power),
 * returning leftovers, storing removed blocks, paying for drone flight, and requesting auto-crafting
 * for whatever the build still needs.
 *
 * Crafting is planned ahead: a few times a second the station compares what the rest of the build
 * needs with what the network holds and what's already being crafted, and starts jobs for the
 * shortfall, so materials are usually ready before the drones get to them.
 */
public class StationLogistics implements ICraftingRequester, ICraftingSimulationRequester {

    // Power use and crafting limits come from the server config (StationConfig: power.*, crafting.*):
    // idle AE/t, AE/t per drone in the air, jobs at once, new plans per pass, largest request, retry delay.

    private final DroneStationBlockEntity station;
    @Nullable private IActionSource actionSource;

    // --- Bill of materials for the current build ---
    private final KeyCounter buildTotals = new KeyCounter();
    private final KeyCounter remainingNeed = new KeyCounter();
    /** Keys in the order the build first needs them, so crafting starts with what's needed soonest. */
    private final List<AEKey> needOrder = new ArrayList<>();
    /**
     * Materials the player chose to skip: blocks needing one are dropped from the build whenever the network
     * can't supply them right away (whatever is in stock still gets used). Never crafted. Saved with the build.
     */
    private final Set<AEKey> skipped = new HashSet<>();
    /** How much of each material was left out because of a skip, for the materials list. */
    private final KeyCounter skippedCounts = new KeyCounter();

    // --- Crafting ---
    private final Map<ICraftingLink, GenericStack> activeCrafts = new LinkedHashMap<>();
    private final Map<AEKey, PendingCalculation> pendingCalculations = new HashMap<>();
    private final Object2LongMap<AEKey> retryAfter = new Object2LongOpenHashMap<>();
    /** Why the last crafting attempt for a key failed (CANT_CRAFT or NO_CRAFTING_CPU). */
    private final Map<AEKey, StationStatus> craftProblems = new HashMap<>();
    private boolean plannerKick = false;

    private record PendingCalculation(Future<ICraftingPlan> future, long amount) {}

    /** Outcome of trying to take one block's materials from the network. */
    public record SupplyResult(StationStatus status, @Nullable AEKey key, long amount) {
        public static final SupplyResult OK = new SupplyResult(StationStatus.OK, null, 0);
        public boolean ok() { return this.status == StationStatus.OK; }
    }

    public StationLogistics(DroneStationBlockEntity station) {
        this.station = station;
    }

    // ------------------------------------------------------------------ network access

    private IManagedGridNode node() {
        return this.station.getMainNode();
    }

    private IActionSource source() {
        if (this.actionSource == null) this.actionSource = IActionSource.ofMachine(this);
        return this.actionSource;
    }

    /** The station's connection state, independent of any particular item. */
    public StationStatus networkStatus() {
        IManagedGridNode node = node();
        IGrid grid = node.getGrid();
        if (grid == null || grid.size() <= 1) return StationStatus.NO_NETWORK;
        if (!node.isPowered()) return StationStatus.NO_POWER;
        if (!node.isActive()) return StationStatus.NO_CHANNEL;
        return StationStatus.OK;
    }

    /** The grid, only if the station is fully online (powered, channel, booted). */
    @Nullable
    private IGrid activeGrid() {
        return node().isActive() ? node().getGrid() : null;
    }

    // ------------------------------------------------------------------ build lifecycle

    public void beginBuild(KeyCounter totals, List<AEKey> order) {
        this.buildTotals.clear();
        this.buildTotals.addAll(totals);
        this.remainingNeed.clear();
        this.remainingNeed.addAll(totals);
        this.needOrder.clear();
        this.needOrder.addAll(order);
        this.craftProblems.clear();
        this.retryAfter.clear();
        // Skipped materials survive a re-plan (resuming after a reload); a new build starts after endBuild() cleared them.
        this.skippedCounts.clear();
        this.plannerKick = true;
    }

    /**
     * The player chose to build without this material. Its crafting jobs are cancelled and, from now on,
     * blocks that need it are left out whenever the network doesn't have it.
     *
     * @return false if the current build doesn't use this material or it's already skipped
     */
    public boolean skip(AEKey key) {
        if (this.buildTotals.get(key) <= 0 || !this.skipped.add(key)) return false;

        PendingCalculation pending = this.pendingCalculations.remove(key);
        if (pending != null) pending.future().cancel(true);
        Iterator<Map.Entry<ICraftingLink, GenericStack>> it = this.activeCrafts.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<ICraftingLink, GenericStack> entry = it.next();
            if (!entry.getValue().what().equals(key)) continue;
            it.remove();
            entry.getKey().cancel();
        }
        this.craftProblems.remove(key);
        this.retryAfter.removeLong(key);
        return true;
    }

    public boolean isSkipped(AEKey key) {
        return this.skipped.contains(key);
    }

    /** A block was left out because of a skip: the build no longer needs its materials. */
    public void onSkippedTask(List<GenericStack> cost) {
        for (GenericStack stack : cost) this.skippedCounts.add(stack.what(), stack.amount());
        onLaunched(cost);
    }

    public KeyCounter getSkippedCounts() { return this.skippedCounts; }

    /** A drone took these materials; the rest of the build no longer needs them. */
    public void onLaunched(List<GenericStack> cost) {
        for (GenericStack stack : cost) {
            long left = this.remainingNeed.get(stack.what()) - stack.amount();
            if (left > 0) this.remainingNeed.set(stack.what(), left);
            else this.remainingNeed.remove(stack.what());
        }
    }

    /** Build finished or stopped. Stopping also cancels this station's crafting jobs. */
    public void endBuild(boolean cancelCrafting) {
        this.buildTotals.clear();
        this.remainingNeed.clear();
        this.needOrder.clear();
        this.craftProblems.clear();
        this.skipped.clear();
        this.skippedCounts.clear();
        for (PendingCalculation pending : this.pendingCalculations.values()) pending.future().cancel(true);
        this.pendingCalculations.clear();
        if (cancelCrafting) {
            // Cancel from a copy: AE2 calls jobStateChange() right back during cancel(), which removes the link
            // from activeCrafts - doing that while iterating the map itself throws and crashes the server.
            List<ICraftingLink> links = new ArrayList<>(this.activeCrafts.keySet());
            this.activeCrafts.clear();
            for (ICraftingLink link : links) link.cancel();
        }
    }

    /**
     * Build paused: forget the bill (resuming re-plans it from the world) but keep the skipped materials, and let
     * crafting jobs already running finish into network storage so the items are there when the build resumes.
     */
    public void pauseBuild() {
        this.buildTotals.clear();
        this.remainingNeed.clear();
        this.needOrder.clear();
        this.craftProblems.clear();
        for (PendingCalculation pending : this.pendingCalculations.values()) pending.future().cancel(true);
        this.pendingCalculations.clear();
    }

    public KeyCounter getBuildTotals() { return this.buildTotals; }
    public KeyCounter getRemainingNeed() { return this.remainingNeed; }

    // ------------------------------------------------------------------ materials

    /**
     * Takes one block's materials out of the network, all or nothing. If anything is missing,
     * nothing is taken and the result says what's missing and why.
     */
    public SupplyResult trySupply(List<GenericStack> cost) {
        StationStatus network = networkStatus();
        if (network != StationStatus.OK) return new SupplyResult(network, null, 0);
        IGrid grid = node().getGrid();
        if (grid == null) return new SupplyResult(StationStatus.NO_NETWORK, null, 0);
        var inventory = grid.getStorageService().getInventory();
        var energy = grid.getEnergyService();

        for (GenericStack stack : cost) {
            long available = StorageHelper.poweredExtraction(energy, inventory, stack.what(), stack.amount(), source(), Actionable.SIMULATE);
            if (available < stack.amount()) return missing(grid, stack.what());
        }

        List<GenericStack> taken = new ArrayList<>(cost.size());
        for (GenericStack stack : cost) {
            long got = StorageHelper.poweredExtraction(energy, inventory, stack.what(), stack.amount(), source());
            if (got > 0) taken.add(new GenericStack(stack.what(), got));
            if (got < stack.amount()) { // something else grabbed it between simulate and extract
                refund(taken, this.station.getBlockPos());
                return missing(grid, stack.what());
            }
        }
        return SupplyResult.OK;
    }

    /**
     * How many of {@code key} the network can hand over; counted up to {@code wanted} when its list shows fewer. The
     * list is only a summary: a MEGA Cells bulk cell with a compression card shows 0 blocks and makes them from the
     * ingots it holds when asked. Crafting on that 0 never ends, as the crafted blocks go back into the cell.
     */
    public long available(IGrid grid, AEKey key, long wanted) {
        long listed = grid.getStorageService().getCachedInventory().get(key);
        if (listed >= wanted) return listed;
        return Math.max(listed, grid.getStorageService().getInventory().extract(key, wanted, Actionable.SIMULATE, source()));
    }

    private SupplyResult missing(IGrid grid, AEKey key) {
        long stored = available(grid, key, this.remainingNeed.get(key));
        long shortfall = Math.max(1, this.remainingNeed.get(key) - stored);

        if (isCraftingOrPlanned(key)) return new SupplyResult(StationStatus.CRAFTING, key, shortfall);
        StationStatus problem = this.craftProblems.get(key);
        if (problem != null) return new SupplyResult(problem, key, shortfall);
        if (StationConfig.autoCraft() && grid.getCraftingService().isCraftable(key)) {
            this.plannerKick = true; // plan it on the next pass instead of waiting for the timer
            return new SupplyResult(StationStatus.CRAFTING, key, shortfall);
        }
        return new SupplyResult(StationStatus.WAITING_ITEMS, key, shortfall);
    }

    /** Puts materials back into the network; anything that doesn't fit drops at {@code dropAt}. */
    public void refund(List<GenericStack> stacks, BlockPos dropAt) {
        Level level = this.station.getLevel();
        if (level == null || stacks.isEmpty()) return;
        IGrid grid = activeGrid();
        for (GenericStack stack : stacks) {
            long left = stack.amount();
            if (grid != null) {
                left -= StorageHelper.poweredInsert(grid.getEnergyService(), grid.getStorageService().getInventory(),
                    stack.what(), left, source());
            }
            if (left > 0) {
                List<ItemStack> drops = new ArrayList<>();
                stack.what().addDrops(left, drops, level, dropAt);
                for (ItemStack drop : drops) Block.popResource(level, dropAt, drop);
            }
        }
    }

    /** Items waiting for {@link #flushStores}, or null when {@link #storeOrDrop} stores straight away. */
    @Nullable private KeyCounter held = null;
    private BlockPos heldDropAt = BlockPos.ZERO;

    /** From here, {@link #storeOrDrop} only adds up: each insert searches the whole network, so do one per item. */
    public void holdStores() {
        this.held = new KeyCounter();
    }

    public void flushStores() {
        KeyCounter items = this.held;
        this.held = null;
        if (items == null) return;
        List<GenericStack> stacks = new ArrayList<>(items.size());
        for (var entry : items) stacks.add(new GenericStack(entry.getKey(), entry.getLongValue()));
        refund(stacks, this.heldDropAt);
    }

    /** Stores dropped items (from cleared blocks) in the network; overflow drops in the world. */
    public void storeOrDrop(List<ItemStack> stacks, BlockPos dropAt) {
        Level level = this.station.getLevel();
        if (level == null) return;
        IGrid grid = activeGrid();
        for (ItemStack stack : stacks) {
            if (stack.isEmpty()) continue;
            long left = stack.getCount();
            AEItemKey key = AEItemKey.of(stack);
            if (this.held != null && key != null) {
                this.held.add(key, left);
                this.heldDropAt = dropAt;
                continue;
            }
            if (grid != null && key != null) {
                left -= StorageHelper.poweredInsert(grid.getEnergyService(), grid.getStorageService().getInventory(), key, left, source());
            }
            if (left > 0) Block.popResource(level, dropAt, stack.copyWithCount((int) left));
        }
    }

    /** Stores one block's worth (a bucket) of a drained fluid in the network; what doesn't fit is lost. */
    public void storeFluid(net.minecraft.world.level.material.Fluid fluid) {
        IGrid grid = activeGrid();
        if (grid == null || fluid == net.minecraft.world.level.material.Fluids.EMPTY) return;
        var key = appeng.api.stacks.AEFluidKey.of(fluid);
        StorageHelper.poweredInsert(grid.getEnergyService(), grid.getStorageService().getInventory(), key,
            appeng.api.stacks.AEFluidKey.AMOUNT_BLOCK, source());
    }

    /** Pays for the drones currently in the air. Returns false if the network couldn't cover it. */
    public boolean consumeDronePower(int drones) {
        if (drones <= 0 || StationConfig.powerPerDrone() <= 0) return true;
        IGrid grid = activeGrid();
        if (grid == null) return false;
        double needed = drones * StationConfig.powerPerDrone();
        double got = grid.getEnergyService().extractAEPower(needed, Actionable.MODULATE, PowerMultiplier.CONFIG);
        return got >= needed - 0.0001;
    }

    // ------------------------------------------------------------------ crafting planner

    private boolean isCraftingOrPlanned(AEKey key) {
        if (this.pendingCalculations.containsKey(key)) return true;
        for (GenericStack stack : this.activeCrafts.values()) if (stack.what().equals(key)) return true;
        return false;
    }

    private long outstanding(AEKey key) {
        long total = 0;
        PendingCalculation pending = this.pendingCalculations.get(key);
        if (pending != null) total += pending.amount();
        for (GenericStack stack : this.activeCrafts.values()) if (stack.what().equals(key)) total += stack.amount();
        return total;
    }

    public boolean shouldRunPlanner(long now) {
        return this.plannerKick || now % 20 == 0;
    }

    /** Polls finished crafting calculations, submits them, and starts new ones for shortfalls. */
    public void tickPlanner(Level level, long now) {
        this.plannerKick = false;
        IGrid grid = activeGrid();
        if (grid == null) return;
        ICraftingService crafting = grid.getCraftingService();

        // Forget jobs that ended without telling us.
        this.activeCrafts.keySet().removeIf(link -> link.isDone() || link.isCanceled());

        // 1. Submit finished calculations.
        Iterator<Map.Entry<AEKey, PendingCalculation>> pendingIt = this.pendingCalculations.entrySet().iterator();
        while (pendingIt.hasNext()) {
            Map.Entry<AEKey, PendingCalculation> entry = pendingIt.next();
            if (!entry.getValue().future().isDone()) continue;
            pendingIt.remove();
            AEKey key = entry.getKey();

            ICraftingPlan plan;
            try {
                plan = entry.getValue().future().get();
            } catch (Exception e) {
                fail(key, StationStatus.CANT_CRAFT, now);
                continue;
            }
            if (plan == null || plan.simulation() || plan.finalOutput().amount() <= 0) {
                fail(key, StationStatus.CANT_CRAFT, now);
                continue;
            }
            ICraftingSubmitResult result = crafting.submitJob(plan, this, null, false, source());
            if (result.successful() && result.link() != null) {
                this.activeCrafts.put(result.link(), plan.finalOutput());
                this.craftProblems.remove(key);
            } else {
                var code = result.errorCode();
                fail(key, code != null && code.name().contains("CPU") ? StationStatus.NO_CRAFTING_CPU : StationStatus.CANT_CRAFT, now);
            }
        }

        // 2. Start crafting for what the rest of the build is short on, soonest-needed first.
        if (this.remainingNeed.isEmpty() || !StationConfig.autoCraft()) return;
        int maxJobs = StationConfig.maxCraftJobs(), maxNew = StationConfig.maxNewCalculations();
        long maxBatch = StationConfig.maxCraftBatch();
        int started = 0;
        for (AEKey key : this.needOrder) {
            if (this.activeCrafts.size() + this.pendingCalculations.size() >= maxJobs) break;
            if (started >= maxNew) break;
            long need = this.remainingNeed.get(key);
            if (need <= 0 || this.pendingCalculations.containsKey(key) || this.skipped.contains(key)) continue;
            if (now < this.retryAfter.getOrDefault(key, Long.MIN_VALUE)) continue;
            if (!crafting.isCraftable(key)) continue;
            long shortfall = need - available(grid, key, need) - outstanding(key);
            if (shortfall <= 0) continue;

            long amount = Math.min(shortfall, maxBatch);
            Future<ICraftingPlan> future = crafting.beginCraftingCalculation(level, this, key, amount, CalculationStrategy.CRAFT_LESS);
            this.pendingCalculations.put(key, new PendingCalculation(future, amount));
            started++;
        }
    }

    private void fail(AEKey key, StationStatus why, long now) {
        this.craftProblems.put(key, why);
        this.retryAfter.put(key, now + StationConfig.craftRetryTicks());
    }

    /** For the materials list: is a job for this key running or being planned? */
    public boolean isCrafting(AEKey key) {
        return isCraftingOrPlanned(key);
    }

    // ------------------------------------------------------------------ ICraftingRequester

    @Override
    public ImmutableSet<ICraftingLink> getRequestedJobs() {
        return ImmutableSet.copyOf(this.activeCrafts.keySet());
    }

    /** Crafted items go straight into network storage; the drones pull them from there. */
    @Override
    public long insertCraftedItems(ICraftingLink link, AEKey what, long amount, Actionable mode) {
        return 0;
    }

    @Override
    public void jobStateChange(ICraftingLink link) {
        if (link.isDone() || link.isCanceled()) {
            this.activeCrafts.remove(link);
            this.station.setChanged();
        }
    }

    @Override
    @Nullable
    public IGridNode getActionableNode() {
        return node().getNode();
    }

    // ------------------------------------------------------------------ ICraftingSimulationRequester

    @Override
    @Nullable
    public IActionSource getActionSource() {
        return source();
    }

    // ------------------------------------------------------------------ persistence (server only)

    private static final String TAG_JOBS = "CraftingJobs";
    private static final String TAG_SKIPPED = "SkippedMaterials";

    public void save(CompoundTag output, HolderLookup.Provider registries) {
        if (!this.skipped.isEmpty()) {
            ListTag keys = new ListTag();
            for (AEKey key : this.skipped) keys.add(key.toTagGeneric(registries));
            output.put(TAG_SKIPPED, keys);
        }
        if (this.activeCrafts.isEmpty()) return;
        ListTag list = new ListTag();
        for (Map.Entry<ICraftingLink, GenericStack> entry : this.activeCrafts.entrySet()) {
            CompoundTag child = new CompoundTag();
            CompoundTag link = new CompoundTag();
            entry.getKey().writeToNBT(link);
            child.put("Link", link);
            child.put("Stack", GenericStack.writeTag(registries, entry.getValue()));
            list.add(child);
        }
        output.put(TAG_JOBS, list);
    }

    public void load(CompoundTag input, HolderLookup.Provider registries) {
        if (input.contains(TAG_SKIPPED, Tag.TAG_LIST)) {
            this.skipped.clear();
            ListTag keys = input.getList(TAG_SKIPPED, Tag.TAG_COMPOUND);
            for (int i = 0; i < keys.size(); i++) {
                AEKey key = AEKey.fromTagGeneric(registries, keys.getCompound(i));
                if (key != null) this.skipped.add(key);
            }
        }
        if (input.contains(TAG_JOBS, Tag.TAG_LIST)) {
            this.activeCrafts.clear();
            ListTag list = input.getList(TAG_JOBS, Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag child = list.getCompound(i);
                GenericStack stack = GenericStack.readTag(registries, child.getCompound("Stack"));
                if (stack == null) continue;
                ICraftingLink link = StorageHelper.loadCraftingLink(child.getCompound("Link"), this);
                this.activeCrafts.put(link, stack);
            }
        }
    }
}
