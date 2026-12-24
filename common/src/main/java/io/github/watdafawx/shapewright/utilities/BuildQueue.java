package io.github.watdafawx.shapewright.utilities;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.network.BuildAnimationS2CPacket;
import io.github.watdafawx.shapewright.platform.Services;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * Spreads big builds over several server ticks: block changes are queued per player and done at most
 * {@link ServerConfig#blocksPerTick} at a time, with progress on the action bar. Items are paid when the
 * build is submitted; only the world changes wait. With 0 blocks per tick everything happens at once.
 *
 * <p>With {@link ServerConfig#animateBuilds}, each batch of placements is first announced to nearby players,
 * who draw the blocks growing into place, and lands {@link #ANIMATION_TICKS} later.
 */
public final class BuildQueue {

    /** How long a block takes to grow before it is really placed. */
    public static final int ANIMATION_TICKS = 8;
    /** Most blocks announced per tick; the rest of a large batch simply appears when it lands. */
    private static final int MAX_ANIMATED_PER_TICK = 256;
    private static final double ANIMATION_RANGE_SQ = 160 * 160;
    /** With animation, a build is paced to take about this many ticks (until blocksPerTick caps it). */
    private static final int PACED_TICKS = 16;
    private static final int MIN_PER_TICK = 4;

    /**
     * A change too big to queue block by block (a world editor edit): each time it is asked it does a tick's
     * worth of itself, within its own budget instead of {@link ServerConfig#blocksPerTick}.
     */
    public interface Bulk {
        /** Does up to about {@code budget} blocks, not running past {@code deadline} (nanoTime); true when done. */
        boolean work(int budget, long deadline);

        /** No more is coming (the queue is being finished): work that waits for input stops waiting. */
        default void end() {}

        /** Taken out of the queue unfinished. */
        default void dropped() {}
    }

    /** How long bulk work may take out of one tick. */
    private static final long BULK_NANOS = 15_000_000;

    /** One queued change. {@code pos}/{@code state} are only set for placements that can be animated. */
    private record Step(int operation, @Nullable ServerLevel level, @Nullable BlockPos pos, @Nullable BlockState state,
                        Runnable change, @Nullable Bulk bulk) {}

    private record Batch(int due, List<Step> steps) {}

    private static final class Job {
        final Deque<Step> pending = new ArrayDeque<>();
        /** Announced to the clients, waiting for their animation to finish. */
        final Deque<Batch> flying = new ArrayDeque<>();
        int operation;
        boolean restoring;
        int total;
        int done;
        int ticks;

        boolean isEmpty() {
            return pending.isEmpty() && flying.isEmpty();
        }
    }

    private static final Map<UUID, Job> jobs = new HashMap<>();
    private static int nextOperation;

    /** Optional loader-side visuals. Only receives already paid placements, after server validation. */
    public static java.util.function.BiConsumer<ServerPlayer, BuildAnimationS2CPacket> placementEffect;

    private BuildQueue() {}

    /** Starts a new operation (one build, break, undo...): later submissions belong to it. */
    public static void begin() {
        nextOperation++;
    }

    /** Runs the change now, or queues it behind this player's earlier ones. */
    public static void submit(ServerPlayer player, Runnable change) {
        submit(player, null, null, null, change);
    }

    /** A placement: as {@link #submit(ServerPlayer, Runnable)}, and animated when that is switched on. */
    public static void submitPlacement(ServerPlayer player, ServerLevel level, BlockPos pos, BlockState state, Runnable change) {
        submit(player, level, pos.immutable(), state, change);
    }

    /** An undo or redo step: queued like a build, but until it is through, no further undo/redo may start. */
    public static void submitRestore(ServerPlayer player, Runnable change) {
        submit(player, null, null, null, change);
        Job job = jobs.get(player.getUUID());
        if (job != null) job.restoring = true;
    }

    /** Queues bulk work behind the player's earlier changes. */
    public static void submitBulk(ServerPlayer player, Bulk bulk) {
        Job job = jobs.computeIfAbsent(player.getUUID(), id -> new Job());
        job.pending.add(new Step(nextOperation, null, null, null, () -> {
            bulk.end();
            boolean done = false;
            while (!done) done = bulk.work(Integer.MAX_VALUE, Long.MAX_VALUE);
        }, bulk));
        job.operation = nextOperation;
    }

    /** Bulk work that is an undo or redo: see {@link #submitRestore}. */
    public static void submitBulkRestore(ServerPlayer player, Bulk bulk) {
        submitBulk(player, bulk);
        jobs.get(player.getUUID()).restoring = true;
    }

    private static void submit(ServerPlayer player, @Nullable ServerLevel level, @Nullable BlockPos pos,
                               @Nullable BlockState state, Runnable change) {
        Job job = jobs.get(player.getUUID());
        if (ServerConfig.INSTANCE.blocksPerTick <= 0 && job == null) {
            change.run();
            return;
        }
        if (job == null) jobs.put(player.getUUID(), job = new Job());
        job.pending.add(new Step(nextOperation, level, pos, state, change, null));
        job.operation = nextOperation;
        job.total++;
    }

    /**
     * Orders the newest operation's placements from the ground up, nearest to {@code from} first within a
     * layer, so sand and the like have something to stand on when the build takes several ticks. Its other
     * changes stay behind the placements.
     */
    public static void layerNewest(UUID player, BlockPos from) {
        Job job = jobs.get(player);
        if (job == null) return;
        int newest = job.operation;
        List<Step> earlier = new ArrayList<>(), placements = new ArrayList<>(), others = new ArrayList<>();
        for (Step step : job.pending) {
            (step.operation() != newest ? earlier : step.pos() != null ? placements : others).add(step);
        }
        placements.sort(Comparator.<Step>comparingInt(step -> step.pos().getY()).thenComparingLong(step -> {
            long dx = step.pos().getX() - from.getX(), dz = step.pos().getZ() - from.getZ();
            return dx * dx + dz * dz;
        }));
        job.pending.clear();
        job.pending.addAll(earlier);
        job.pending.addAll(placements);
        job.pending.addAll(others);
    }

    /** Called every server tick by the loaders. */
    public static void tick(MinecraftServer server) {
        if (jobs.isEmpty()) return;
        Iterator<Map.Entry<UUID, Job>> it = jobs.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            Job job = e.getValue();
            job.ticks++;
            int limit = Math.max(1, ServerConfig.INSTANCE.blocksPerTick);
            boolean animate = ServerConfig.INSTANCE.animateBuilds && ServerConfig.INSTANCE.blocksPerTick > 0 && !job.restoring;

            while (!job.flying.isEmpty() && job.flying.peek().due() <= job.ticks) land(job, job.flying.poll().steps());

            // Only placements are animated and paced. Everything else (breaking, glue) goes at full speed,
            // but not ahead of blocks still on their way
            Step head = job.pending.peek();
            if (head != null && head.bulk() != null) {
                if (job.flying.isEmpty()
                        && head.bulk().work(ServerConfig.INSTANCE.editorBlocksPerTick, System.nanoTime() + BULK_NANOS)) {
                    job.pending.poll();
                }
            } else if (head != null && animate && head.pos() != null) {
                int budget = Math.min(limit, Math.max(MIN_PER_TICK, job.total / PACED_TICKS));
                List<Step> batch = new ArrayList<>(Math.min(budget, job.pending.size()));
                while (batch.size() < budget && !job.pending.isEmpty() && job.pending.peek().pos() != null) {
                    batch.add(job.pending.poll());
                }
                announce(batch, server.getPlayerList().getPlayer(e.getKey()));
                job.flying.add(new Batch(job.ticks + ANIMATION_TICKS, batch));
            } else if (head != null && job.flying.isEmpty()) {
                for (int n = 0; n < limit && !job.pending.isEmpty() && job.pending.peek().bulk() == null
                        && !(animate && job.pending.peek().pos() != null); n++) {
                    job.pending.poll().change().run();
                    job.done++;
                }
            }

            ServerPlayer player = server.getPlayerList().getPlayer(e.getKey());
            if (job.isEmpty()) {
                it.remove();
                if (player != null && job.total > limit && !arrayBusy(e.getKey())) {
                    player.displayClientMessage(Component.translatable("shapewright.message.build_done", job.total), true);
                }
            } else if (player != null && job.total > limit && server.getTickCount() % 10 == 0 && !arrayBusy(e.getKey())) {
                int percent = (int) (100L * job.done / Math.max(1, job.total));
                player.displayClientMessage(Component.translatable("shapewright.message.building", percent, job.done, job.total), true);
            }
        }
    }

    /** A Drone Array build reports its own progress. */
    private static boolean arrayBusy(UUID player) {
        ArrayBuild array = ArrayBuild.Holder.get();
        return array != null && array.busy(player);
    }

    private static void land(Job job, List<Step> steps) {
        for (Step step : steps) {
            step.change().run();
            job.done++;
        }
    }

    /** Tells the players around a batch which blocks are about to appear. */
    private static void announce(List<Step> batch, @Nullable ServerPlayer builder) {
        ServerLevel level = null;
        for (Step step : batch) {
            if (step.pos() != null) {
                level = step.level();
                break;
            }
        }
        if (level == null) return;
        int stride = Math.max(1, (batch.size() + MAX_ANIMATED_PER_TICK - 1) / MAX_ANIMATED_PER_TICK);
        long[] positions = new long[MAX_ANIMATED_PER_TICK];
        int[] states = new int[MAX_ANIMATED_PER_TICK];
        int n = 0;
        BlockPos first = null;
        for (int i = 0; i < batch.size() && n < MAX_ANIMATED_PER_TICK; i += stride) {
            Step step = batch.get(i);
            if (step.pos() == null || step.state() == null || step.level() != level) continue;
            if (first == null) first = step.pos();
            positions[n] = step.pos().asLong();
            states[n] = Block.getId(step.state());
            n++;
        }
        if (n == 0) return;
        var packet = new BuildAnimationS2CPacket(Arrays.copyOf(positions, n), Arrays.copyOf(states, n), ANIMATION_TICKS);
        if (placementEffect != null && builder != null && builder.level() == level) placementEffect.accept(builder, packet);
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(first.getX(), first.getY(), first.getZ()) <= ANIMATION_RANGE_SQ) {
                Services.NETWORK.sendPayloadToClient(player, packet);
            }
        }
    }

    /** Finishes the player's queued changes right now (before undo, or when they leave). */
    public static void finish(UUID player) {
        Job job = jobs.remove(player);
        if (job == null) return;
        while (!job.flying.isEmpty()) land(job, job.flying.poll().steps());
        while (!job.pending.isEmpty()) job.pending.poll().change().run();
    }

    /** Finishes everyone's queued changes, for when the server is about to save and stop. */
    public static void finishAll() {
        for (UUID player : new ArrayList<>(jobs.keySet())) finish(player);
    }

    /**
     * Drops what is left of the player's newest operation, so it can be undone without being placed first.
     * Only safe when undoing it moves no items. Earlier operations still queued are finished.
     */
    public static void abandonNewest(UUID player) {
        Job job = jobs.get(player);
        if (job == null) return;
        int newest = job.operation;
        job.pending.removeIf(step -> {
            if (step.operation() != newest) return false;
            if (step.bulk() != null) step.bulk().dropped();
            return true;
        });
        for (Batch batch : job.flying) batch.steps().removeIf(step -> step.operation() == newest);
        finish(player);
    }

    /** Whether the player's newest queued operation is bulk work, which outside undo and redo is an editor edit. */
    public static boolean newestIsBulk(UUID player) {
        Job job = jobs.get(player);
        if (job == null) return false;
        return job.pending.stream().anyMatch(step -> step.operation() == job.operation && step.bulk() != null);
    }

    public static boolean isBuilding(UUID player) {
        return jobs.containsKey(player);
    }

    /** Whether an undo or redo is still being applied. */
    public static boolean isRestoring(UUID player) {
        Job job = jobs.get(player);
        return job != null && job.restoring;
    }

    /** Drops everything, for when the server stops. */
    public static void clear() {
        jobs.clear();
    }
}
