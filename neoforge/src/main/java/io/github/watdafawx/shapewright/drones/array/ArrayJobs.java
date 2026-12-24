package io.github.watdafawx.shapewright.drones.array;

import com.mojang.brigadier.context.CommandContext;
import io.github.watdafawx.shapewright.buildmode.BuildSettings;
import io.github.watdafawx.shapewright.clipboard.Materials;
import io.github.watdafawx.shapewright.compat.FramedCompat;
import io.github.watdafawx.shapewright.compat.ae2.AE2Integration;
import io.github.watdafawx.shapewright.compat.ae2.CableCompat;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.drones.Drones;
import io.github.watdafawx.shapewright.drones.PersonalArray;
import io.github.watdafawx.shapewright.drones.config.StationConfig;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import io.github.watdafawx.shapewright.drones.security.DroneSecurity;
import io.github.watdafawx.shapewright.network.RequestAE2CraftC2SPacket;
import io.github.watdafawx.shapewright.utilities.ArrayBuild;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import io.github.watdafawx.shapewright.utilities.InventoryHelper;
import io.github.watdafawx.shapewright.utilities.PlacedBlockTracker;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.common.world.chunk.TicketController;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The Personal Drone Array's build jobs: a shape built in survival the way a Drone Station builds, from the inventory
 * and the ME network in reach of the wireless terminal, waiting for what is missing while AE2 crafts it. It keeps its
 * own chunks loaded, but only works while its player is online with the array on; it is saved with the world until then.
 */
public final class ArrayJobs extends SavedData implements ArrayBuild {

    /** Blocks handed to the build queue every other tick. */
    private static final int BATCH = 64;
    /** Positions looked at in one step: skipped and waiting ones cost little. */
    private static final int SCAN = 2048;
    /** Passes over blocks with nothing to stand on or hang from before they are placed regardless. */
    private static final int PATIENCE = 3;
    private static final String FILE = "shapewright_array_jobs";

    /** A running job's chunk tickets, owned by its player. None outlives the server: a job asks again. */
    public static final TicketController CHUNKS = new TicketController(
            ResourceLocation.fromNamespaceAndPath(Drones.MODID, "drone_array"),
            (level, tickets) -> tickets.getEntityTickets().keySet().forEach(tickets::removeAllTickets));

    /** Ticks a job's chunks stay loaded after it lets go: released as the building ended, the server could not stop. */
    private static final int LINGER = 100;

    private record Leaving(ResourceKey<Level> dimension, UUID owner, long chunk, int at) {}

    /** A position, with the other half of a door or bed placed along with it. */
    private record Spot(BlockPos pos, BlockState state, Item item, @Nullable String camo,
                        @Nullable BlockPos partnerPos, @Nullable BlockState partner) {
        int units() {
            return Math.max(1, Materials.cost(state));
        }
    }

    /** The block a framed spot is covered with, or null. */
    private static @Nullable Item cover(Spot spot) {
        String camo = spot.camo();
        return camo == null || camo.isEmpty() || !FramedCompat.isFramed(spot.state()) ? null : FramedCompat.camoItem(camo);
    }

    private static final class Job {
        UUID owner;
        ResourceKey<Level> dimension;
        BuildSettings.ReplaceMode mode;
        boolean paused;
        int total, done, skipped, idlePasses;
        final Deque<Spot> pending = new ArrayDeque<>();
        /** By the item they wait for. */
        final Map<Item, Deque<Spot>> waiting = new LinkedHashMap<>();
        /** Unloaded, or nothing to stand on yet. */
        Deque<Spot> later = new ArrayDeque<>();
        /** How much of each item is still to be placed: what AE2 is asked to have. */
        final Map<Item, Long> need = new HashMap<>();
        /** The history entry's own maps; null until this session places something. */
        @Nullable Map<BlockPos, UndoManager.BlockChange> changes;
        Map<Item, Integer> debit = new HashMap<>();
        /** Who an order is out for; one who relogged is someone else, so their lost answer blocks nothing. */
        @Nullable ServerPlayer crafting;
        /** Chunks held for this job, and those still to ask for (null until it runs). */
        final LongOpenHashSet held = new LongOpenHashSet();
        @Nullable LongArrayList toLoad;

        boolean finished() {
            return pending.isEmpty() && waiting.isEmpty() && later.isEmpty();
        }

        void count(Spot spot, int sign) {
            need.merge(spot.item(), (long) sign * spot.units(), Long::sum);
            Item cover = cover(spot);
            if (cover != null) need.merge(cover, (long) sign, Long::sum);
        }
    }

    private final Map<UUID, Deque<Job>> jobs = new HashMap<>();
    private final List<Leaving> leaving = new ArrayList<>();

    // ------------------------------------------------------------------ the hook

    /** The jobs of the running server's world. */
    private static @Nullable ArrayJobs get() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        return server == null ? null : get(server);
    }

    private static ArrayJobs get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(ArrayJobs::new, ArrayJobs::load, null), FILE);
    }

    /** What common code calls; the jobs themselves belong to the world. */
    public static final ArrayBuild HOOK = new ArrayBuild() {
        @Override
        public boolean active(Player player) {
            return !player.isCreative() && !player.isSpectator() && ServerConfig.INSTANCE.arrayMaxBlocks > 0
                    && PersonalArray.worn(player, false);
        }

        @Override
        public void start(ServerPlayer player, ServerLevel level, List<Cell> cells, BlockPos from, BuildSettings.ReplaceMode mode) {
            get(player.server).start(player, level, cells, from, mode);
        }

        @Override
        public boolean busy(UUID player) {
            ArrayJobs all = get();
            return all != null && all.jobs.containsKey(player);
        }

        @Override
        public void undone(Map<BlockPos, UndoManager.BlockChange> changes) {
            ArrayJobs all = get();
            if (all != null) all.undone(changes);
        }
    };

    @Override
    public boolean active(Player player) {
        return HOOK.active(player);
    }

    @Override
    public boolean busy(UUID player) {
        return jobs.containsKey(player);
    }

    @Override
    public void start(ServerPlayer player, ServerLevel level, List<Cell> cells, BlockPos from, BuildSettings.ReplaceMode mode) {
        Map<BlockPos, Cell> byPos = new LinkedHashMap<>();
        for (Cell cell : cells) byPos.put(cell.pos(), cell);
        Map<BlockPos, Cell> partners = new HashMap<>();
        for (Cell cell : cells) {
            BlockPos primary = ArrayBuild.primaryOf(cell.pos(), cell.state());
            if (primary != null && byPos.containsKey(primary)) partners.put(primary, cell);
        }
        for (Cell partner : partners.values()) byPos.remove(partner.pos());

        Job job = new Job();
        job.owner = player.getUUID();
        job.dimension = level.dimension();
        job.mode = mode;
        List<Cell> ordered = new ArrayList<>(byPos.values());
        ordered.sort(Comparator.<Cell>comparingInt(c -> c.pos().getY()).thenComparingDouble(c -> c.pos().distSqr(from)));
        for (Cell cell : ordered) {
            Cell partner = partners.get(cell.pos());
            Spot spot = new Spot(cell.pos(), cell.state(), cell.item(), cell.camo(),
                    partner == null ? null : partner.pos(), partner == null ? null : partner.state());
            job.pending.add(spot);
            job.count(spot, 1);
        }
        job.total = job.pending.size();
        if (job.total == 0) return;
        Deque<Job> queue = jobs.computeIfAbsent(job.owner, id -> new ArrayDeque<>());
        queue.add(job);
        setDirty();
        player.sendSystemMessage(Component.literal(queue.size() > 1
                ? String.format("Drone Array: %,d blocks queued behind the current build.", job.total)
                : String.format("Drone Array: building %,d blocks. Sneak + right-click an unlinked Architect's Wand pauses; "
                        + "/shapewright array stop cancels.", job.total)).withStyle(ChatFormatting.AQUA));
    }

    @Override
    public void undone(Map<BlockPos, UndoManager.BlockChange> changes) {
        for (Iterator<Deque<Job>> it = jobs.values().iterator(); it.hasNext(); ) {
            Deque<Job> queue = it.next();
            if (queue.removeIf(job -> {
                if (job.changes != changes) return false;
                release(ServerLifecycleHooks.getCurrentServer(), job);
                return true;
            })) setDirty();
            if (queue.isEmpty()) it.remove();
        }
    }

    // ------------------------------------------------------------------ control

    /** Pauses or resumes the player's current job. False with none. */
    public static boolean togglePause(ServerPlayer player) {
        ArrayJobs all = get(player.server);
        Deque<Job> queue = all.jobs.get(player.getUUID());
        if (queue == null) return false;
        all.setPaused(player, queue.peek(), !queue.peek().paused);
        return true;
    }

    private void setPaused(ServerPlayer player, Job job, boolean paused) {
        job.paused = paused;
        setDirty();
        player.displayClientMessage(Component.literal(paused ? "Drone Array paused." : "Drone Array resumed."), true);
    }

    /** How many positions the player's current job still has to do; 0 without one. For tests. */
    public static int remaining(ServerPlayer player) {
        Deque<Job> queue = get(player.server).jobs.get(player.getUUID());
        if (queue == null) return 0;
        Job job = queue.peek();
        return job.total - job.done - job.skipped;
    }

    /** Saves and reads the jobs back, as a restart would (the undo history doesn't survive one). For tests. */
    public static void reloadForTest(MinecraftServer server) {
        ArrayJobs all = get(server);
        ArrayJobs read = load(all.save(new CompoundTag(), server.registryAccess()), server.registryAccess());
        all.jobs.values().forEach(queue -> queue.forEach(job -> all.release(server, job)));
        all.jobs.clear();
        all.jobs.putAll(read.jobs);
    }

    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("shapewright").then(Commands.literal("array")
                .then(Commands.literal("pause").executes(c -> command(c, "pause")))
                .then(Commands.literal("resume").executes(c -> command(c, "resume")))
                .then(Commands.literal("stop").executes(c -> command(c, "stop"))
                        .then(Commands.literal("all").executes(c -> command(c, "stop all"))))
                .then(Commands.literal("status").executes(c -> command(c, "status")))));
    }

    private static int command(CommandContext<CommandSourceStack> context, String what) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        ArrayJobs all = get(player.server);
        Deque<Job> queue = all.jobs.get(player.getUUID());
        if (queue == null) {
            player.sendSystemMessage(Component.literal("Drone Array: nothing is being built."));
            return 0;
        }
        Job job = queue.peek();
        switch (what) {
            case "pause" -> all.setPaused(player, job, true);
            case "resume" -> all.setPaused(player, job, false);
            case "status" -> player.sendSystemMessage(all.status(player, job));
            default -> {
                all.release(player.server, job);
                if (what.equals("stop all")) queue.clear();
                else queue.poll();
                if (queue.isEmpty()) all.jobs.remove(player.getUUID());
                all.setDirty();
                player.sendSystemMessage(Component.literal("Drone Array: build cancelled. What it placed stays; undo takes it back."));
            }
        }
        return 1;
    }

    // ------------------------------------------------------------------ work

    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % 2 != 0) return;
        ArrayJobs all = get(server);
        all.unload(server);
        for (UUID owner : new ArrayList<>(all.jobs.keySet())) {
            ServerPlayer player = server.getPlayerList().getPlayer(owner);
            Deque<Job> queue = all.jobs.get(owner);
            Job job = queue.peek();
            if (player == null || !player.isAlive()) {
                all.release(server, job);
                continue;
            }
            boolean second = server.getTickCount() % 20 == 0;
            if (blocked(player, job) == null) {
                hold(player.serverLevel(), job);
                all.step(player, job, server.getTickCount());
            } else if (!BuildQueue.isRestoring(owner)) {
                all.release(server, job);
            }
            if (job.finished()) {
                all.release(server, job);
                queue.poll();
                if (queue.isEmpty()) all.jobs.remove(owner);
                all.setDirty();
                player.sendSystemMessage(Component.literal(String.format("Drone Array: finished, %,d blocks placed%s.", job.done,
                        job.skipped == 0 ? "" : String.format(", %,d left alone (occupied or protected)", job.skipped)))
                        .withStyle(ChatFormatting.GREEN));
            } else if (second) {
                player.displayClientMessage(all.status(player, job), true);
            }
        }
    }

    /** Loads what is left to build, a few chunks at a time. */
    private static void hold(ServerLevel level, Job job) {
        if (!StationConfig.keepBuildAreaLoaded()) return;
        if (job.toLoad == null) {
            LongOpenHashSet wanted = new LongOpenHashSet();
            List<Deque<Spot>> rest = new ArrayList<>(job.waiting.values());
            rest.add(job.pending);
            rest.add(job.later);
            for (Deque<Spot> spots : rest) {
                for (Spot spot : spots) {
                    wanted.add(ChunkPos.asLong(spot.pos()));
                    if (spot.partnerPos() != null) wanted.add(ChunkPos.asLong(spot.partnerPos()));
                }
            }
            job.toLoad = new LongArrayList(wanted);
        }
        for (int loads = 0; loads < StationConfig.chunkLoadsPerTick() && !job.toLoad.isEmpty(); loads++) {
            long key = job.toLoad.popLong();
            CHUNKS.forceChunk(level, job.owner, ChunkPos.getX(key), ChunkPos.getZ(key), true, false);
            job.held.add(key);
        }
    }

    private void release(MinecraftServer server, Job job) {
        job.toLoad = null;
        for (long key : job.held) leaving.add(new Leaving(job.dimension, job.owner, key, server.getTickCount() + LINGER));
        job.held.clear();
    }

    private void unload(MinecraftServer server) {
        for (Iterator<Leaving> it = leaving.iterator(); it.hasNext(); ) {
            Leaving gone = it.next();
            if (gone.at() > server.getTickCount()) continue;
            it.remove();
            Deque<Job> queue = jobs.get(gone.owner());
            // Taken up again since
            if (queue != null && queue.stream().anyMatch(j -> j.dimension == gone.dimension() && j.held.contains(gone.chunk()))) continue;
            ServerLevel level = server.getLevel(gone.dimension());
            if (level != null) {
                CHUNKS.forceChunk(level, gone.owner(), ChunkPos.getX(gone.chunk()), ChunkPos.getZ(gone.chunk()), false, false);
            }
        }
    }

    /** How many chunks the player's current job holds loaded. For tests. */
    public static int heldChunks(ServerPlayer player) {
        Deque<Job> queue = get(player.server).jobs.get(player.getUUID());
        return queue == null ? 0 : queue.peek().held.size();
    }

    /** How many chunks are on their way out. For tests. */
    public static int leavingChunks(MinecraftServer server) {
        return get(server).leaving.size();
    }

    private static @Nullable String blocked(ServerPlayer player, Job job) {
        if (job.paused) return "paused";
        if (!PersonalArray.worn(player, false)) return "waiting for you to wear the array";
        if (player.isCreative() || player.isSpectator()) return "waiting for survival mode";
        if (player.level().dimension() != job.dimension) return "waiting in another dimension";
        if (BuildQueue.isRestoring(player.getUUID())) return "waiting for undo";
        return null;
    }

    private MutableComponent status(ServerPlayer player, Job job) {
        MutableComponent text = Component.literal(String.format("Drone Array: %,d / %,d", job.done, job.total));
        String blocked = blocked(player, job);
        if (blocked != null) return text.append(" - " + blocked);
        if (job.pending.isEmpty() && !job.waiting.isEmpty()) {
            if (!AE2Integration.hasNetwork(player)) return text.append(" - missing materials; wireless terminal out of reach");
            Item item = job.waiting.keySet().iterator().next();
            var info = AE2Integration.queryNetworkInfo(player, item);
            text.append(" - missing ").append(item.getDescription())
                    .append(info.crafting() > 0 ? " (crafting)" : info.craftable() ? " (ordering)" : " (no pattern)");
            if (job.waiting.size() > 1) text.append(" +" + (job.waiting.size() - 1) + " more");
        } else if (job.pending.isEmpty() && !job.later.isEmpty()) {
            text.append(" - waiting for the area to load");
        }
        return text;
    }

    private void step(ServerPlayer player, Job job, int tick) {
        ServerLevel level = player.serverLevel();
        if (tick % 20 == 0) revive(player, job);
        if (tick % 100 == 0) craft(player, job);
        if (job.pending.isEmpty()) {
            if (job.later.isEmpty() || tick % 20 != 0) return;
            job.pending.addAll(job.later);
            job.later = new ArrayDeque<>();
            if (job.toLoad == null || job.toLoad.isEmpty()) job.idlePasses++;
        }

        // What can be placed now, by what it takes
        Map<Item, List<Spot>> batch = new LinkedHashMap<>();
        ItemStack offHand = player.getItemInHand(InteractionHand.OFF_HAND);
        var fake = DroneSecurity.builderFor(level, player.getUUID(), player.getGameProfile().getName());
        int picked = 0;
        for (int scanned = 0; scanned < SCAN && picked < BATCH && !job.pending.isEmpty(); scanned++) {
            Spot spot = job.pending.poll();
            BlockPos pos = spot.pos();
            if (!level.isLoaded(pos) || spot.partnerPos() != null && !level.isLoaded(spot.partnerPos())) {
                job.later.add(spot);
                continue;
            }
            BlockState existing = level.getBlockState(pos);
            if (existing.equals(spot.state())) {
                job.done++;
                job.count(spot, -1);
                continue;
            }
            if (!allowed(level, fake, job, pos, offHand)
                    || spot.partnerPos() != null && !allowed(level, fake, job, spot.partnerPos(), offHand)) {
                job.skipped++;
                job.count(spot, -1);
                continue;
            }
            boolean unsupported = !spot.state().canSurvive(level, pos)
                    || spot.state().getBlock() instanceof FallingBlock && FallingBlock.isFree(level.getBlockState(pos.below()));
            if (unsupported && (job.idlePasses < PATIENCE || !job.waiting.isEmpty())) {
                job.later.add(spot);
                continue;
            }
            batch.computeIfAbsent(spot.item(), item -> new ArrayList<>()).add(spot);
            picked++;
        }
        setDirty();
        if (batch.isEmpty()) return;
        BuildQueue.begin();
        batch.forEach((item, spots) -> payAndPlace(player, level, job, item, spots));
    }

    /** Whether the job may put a block here now. Blocks holding things are never broken. */
    private static boolean allowed(ServerLevel level, net.neoforged.neoforge.common.util.FakePlayer fake, Job job, BlockPos pos, ItemStack offHand) {
        if (!BuildSettings.canPlaceAt(level, pos, job.mode, offHand) || !DroneSecurity.mayAttemptPlace(level, fake, pos)) return false;
        BlockState existing = level.getBlockState(pos);
        if (existing.isAir() || existing.canBeReplaced()) return true;
        return ServerConfig.INSTANCE.survivalAllowBreaking && level.getBlockEntity(pos) == null
                && !DroneSecurity.isProtectedBlock(level, pos, existing) && DroneSecurity.mayBreak(level, fake, pos, existing);
    }

    private void payAndPlace(ServerPlayer player, ServerLevel level, Job job, Item item, List<Spot> spots) {
        int want = 0;
        for (Spot spot : spots) want += spot.units();
        InventoryHelper.Taken taken = InventoryHelper.takeItems(player, item, want);
        int left = taken.total();
        for (Spot spot : spots) {
            if (left < spot.units()) {
                job.waiting.computeIfAbsent(item, i -> new ArrayDeque<>()).add(spot);
                continue;
            }
            // A framed block waits for its cover too
            Item cover = cover(spot);
            if (cover != null) {
                InventoryHelper.Taken paid = InventoryHelper.takeItems(player, cover, 1);
                if (paid.total() == 0) {
                    job.waiting.computeIfAbsent(cover, i -> new ArrayDeque<>()).add(spot);
                    continue;
                }
                if (paid.fromNetwork() > 0) job.debit.merge(cover, paid.fromNetwork(), Integer::sum);
            }
            left -= spot.units();
            place(player, level, job, spot, cover == null ? null : spot.camo());
        }
        // Inventory is used first, so what is left over came from the network
        int back = Math.min(left, taken.fromNetwork());
        if (left > 0) InventoryHelper.returnItems(player, item, left, back);
        if (taken.fromNetwork() > back) job.debit.merge(item, taken.fromNetwork() - back, Integer::sum);
        // The entry is made once there is something in it; its maps go on filling
        if (job.changes != null && !job.changes.isEmpty()) UndoManager.recordLive(player, job.dimension, job.changes, job.debit);
    }

    private void place(ServerPlayer player, ServerLevel level, Job job, Spot spot, @Nullable String camo) {
        if (job.changes == null) {
            job.changes = new LinkedHashMap<>();
            job.debit = new HashMap<>(job.debit);
        }
        BlockPos pos = spot.pos();
        record(player, level, job, pos, spot.state(), CableCompat.isCable(spot.item()) ? spot.item() : FramedCompat.camoItem(camo));
        if (spot.partnerPos() != null) record(player, level, job, spot.partnerPos(), spot.partner(), null);
        Item item = spot.item();
        BuildQueue.submitPlacement(player, level, pos, spot.state(), () -> {
            if (CableCompat.isCable(item)) {
                CableCompat.place(level, pos, player, item);
                return;
            }
            if (spot.partnerPos() == null) {
                level.setBlock(pos, spot.state(), 3);
            } else {
                // Without shape updates until both halves stand, or the first would pop off
                level.setBlock(pos, spot.state(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                level.setBlock(spot.partnerPos(), spot.partner(), 3);
            }
            if (camo != null) FramedCompat.applyCamo(level, pos, camo);
        });
        job.done++;
        job.idlePasses = 0;
        job.count(spot, -1);
    }

    /** Notes the change for undo, and sends what stood there to the network (or the inventory). */
    private static void record(ServerPlayer player, ServerLevel level, Job job, BlockPos pos, BlockState state, @Nullable Item with) {
        BlockState old = level.getBlockState(pos);
        if (!old.isAir() && !old.canBeReplaced()) {
            ItemStack tool = player.getMainHandItem();
            for (ItemStack drop : Block.getDrops(old, level, pos, null, player, tool)) {
                if (drop.getComponentsPatch().isEmpty()) {
                    drop.shrink(AE2Integration.insertIntoNetwork(player, drop.getItem(), drop.getCount()));
                }
                InventoryHelper.giveOrDropItems(player, drop);
            }
        }
        job.changes.put(pos.immutable(), new UndoManager.BlockChange(old, state, UndoManager.snapshot(level, pos), null, with));
        PlacedBlockTracker.trackAll(player.getUUID(), level.dimension(), List.of(pos.immutable()));
    }

    /** Puts back in line what waited for an item that has since arrived. */
    private static void revive(ServerPlayer player, Job job) {
        for (Iterator<Map.Entry<Item, Deque<Spot>>> it = job.waiting.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            int available = InventoryHelper.findTotalItemsWithNetwork(player, entry.getKey());
            Deque<Spot> spots = entry.getValue();
            // From the back, to the front of the line, so their order holds
            Deque<Spot> ready = new ArrayDeque<>();
            while (!spots.isEmpty() && ready.size() < BATCH * 4) {
                int units = entry.getKey() == spots.peek().item() ? spots.peek().units() : 1;
                if (available < units) break;
                available -= units;
                ready.add(spots.poll());
            }
            while (!ready.isEmpty()) job.pending.addFirst(ready.pollLast());
            if (spots.isEmpty()) it.remove();
        }
    }

    /** Asks AE2 to have what the rest of the build takes. */
    private static void craft(ServerPlayer player, Job job) {
        if (job.crafting == player || !AE2Integration.hasNetwork(player)) return;
        List<AE2Integration.CraftRequest> wanted = new ArrayList<>();
        job.need.forEach((item, count) -> {
            long short_ = count - InventoryHelper.findTotalItemsInInventory(player, item);
            if (short_ > 0) wanted.add(new AE2Integration.CraftRequest(item,
                    (int) Math.min(short_, RequestAE2CraftC2SPacket.MAX_COUNT_PER_ITEM)));
        });
        if (wanted.isEmpty()) return;
        job.crafting = player;
        AE2Integration.restock(player, wanted, results -> job.crafting = null);
    }

    // ------------------------------------------------------------------ saving

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        jobs.values().forEach(queue -> queue.forEach(job -> list.add(save(job))));
        tag.put("Jobs", list);
        return tag;
    }

    private static CompoundTag save(Job job) {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("Owner", job.owner);
        tag.putString("Dimension", job.dimension.location().toString());
        tag.putString("Mode", job.mode.name());
        tag.putBoolean("Paused", job.paused);
        tag.putInt("Total", job.total);
        tag.putInt("Done", job.done);
        tag.putInt("Skipped", job.skipped);
        List<Spot> spots = new ArrayList<>(job.pending);
        job.waiting.values().forEach(spots::addAll);
        spots.addAll(job.later);
        // Each different block once
        Map<Spot, Integer> palette = new HashMap<>();
        ListTag kinds = new ListTag();
        long[] positions = new long[spots.size()], partners = new long[spots.size()];
        int[] ids = new int[spots.size()];
        for (int i = 0; i < spots.size(); i++) {
            Spot s = spots.get(i);
            positions[i] = s.pos().asLong();
            partners[i] = s.partnerPos() == null ? 0 : s.partnerPos().asLong();
            ids[i] = palette.computeIfAbsent(new Spot(BlockPos.ZERO, s.state(), s.item(), s.camo(), null, s.partner()), kind -> {
                CompoundTag entry = new CompoundTag();
                entry.put("State", NbtUtils.writeBlockState(kind.state()));
                entry.putString("Item", BuiltInRegistries.ITEM.getKey(kind.item()).toString());
                if (kind.camo() != null) entry.putString("Camo", kind.camo());
                if (kind.partner() != null) entry.put("Partner", NbtUtils.writeBlockState(kind.partner()));
                kinds.add(entry);
                return kinds.size() - 1;
            });
        }
        tag.put("Palette", kinds);
        tag.putLongArray("Positions", positions);
        tag.putLongArray("Partners", partners);
        tag.putIntArray("Ids", ids);
        return tag;
    }

    private static ArrayJobs load(CompoundTag tag, HolderLookup.Provider registries) {
        ArrayJobs all = new ArrayJobs();
        var blocks = registries.lookupOrThrow(Registries.BLOCK);
        for (Tag raw : tag.getList("Jobs", Tag.TAG_COMPOUND)) {
            CompoundTag saved = (CompoundTag) raw;
            Job job = new Job();
            job.owner = saved.getUUID("Owner");
            job.dimension = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(saved.getString("Dimension")));
            job.mode = BuildSettings.ReplaceMode.valueOf(saved.getString("Mode"));
            job.paused = saved.getBoolean("Paused");
            job.total = saved.getInt("Total");
            job.done = saved.getInt("Done");
            job.skipped = saved.getInt("Skipped");
            ListTag kinds = saved.getList("Palette", Tag.TAG_COMPOUND);
            long[] positions = saved.getLongArray("Positions"), partners = saved.getLongArray("Partners");
            int[] ids = saved.getIntArray("Ids");
            for (int i = 0; i < positions.length; i++) {
                CompoundTag kind = kinds.getCompound(ids[i]);
                BlockState state = NbtUtils.readBlockState(blocks, kind.getCompound("State"));
                Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(kind.getString("Item")));
                BlockState partner = kind.contains("Partner") ? NbtUtils.readBlockState(blocks, kind.getCompound("Partner")) : null;
                // A block or item from a mod that has been removed since
                if (state.isAir() || item == net.minecraft.world.item.Items.AIR) {
                    job.skipped++;
                    continue;
                }
                Spot spot = new Spot(BlockPos.of(positions[i]), state, item, kind.contains("Camo") ? kind.getString("Camo") : null,
                        partner == null ? null : BlockPos.of(partners[i]), partner);
                job.pending.add(spot);
                job.count(spot, 1);
            }
            all.jobs.computeIfAbsent(job.owner, id -> new ArrayDeque<>()).add(job);
        }
        return all;
    }
}
