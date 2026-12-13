package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.LevelView;
import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.Region;
import io.github.watdafawx.shapewright.editor.Voxels;
import io.github.watdafawx.shapewright.network.EditorStatusS2CPacket;
import io.github.watdafawx.shapewright.network.HudMessageS2CPacket;
import io.github.watdafawx.shapewright.utilities.QuietBlocks;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.LockSupport;

/**
 * Puts back what world gen makes of a selection: the chunks are generated in a {@link RegenWorld}, then the
 * selected places are copied from there. A square of chunks at a time, so how much is asked for does not
 * decide how much memory it takes. One undo step. Mobs and other entities are not part of it.
 */
final class RegenJob implements EditJob {

    /** Chunk columns one request may touch. */
    static final int MOST_CHUNKS = 1024;
    /** Blocks one request changes at most: its undo step is kept in memory. */
    static final int MOST_CHANGED = 8_000_000;
    /** The side of the squares of chunks generated together. */
    private static final int BATCH = 8;
    /** Chunks asked for at once, so stopping does not have far to wait. */
    private static final int AT_ONCE = 8;
    private static final int REPORT_EVERY = 4;
    /** World gen that has not finished a chunk for this long is not going to. */
    private static final long STUCK_NANOS = 120_000_000_000L;
    /** Left of a tick's bulk time when waiting for world gen stops. */
    private static final long SPARE_NANOS = 5_000_000;

    private enum Stage { SCAN, GENERATE, PLACE }

    private final ServerPlayer player;
    private final ServerLevel level;
    private final Region region;
    private final long seed;
    /** Only fill where there is air now, leaving whatever else is there. */
    private final boolean gapsOnly;
    private final Mask mask;
    private final Runnable done;
    private final EditRecord record = new EditRecord();

    /** The chunks copied from, one batch after the other, and where in them each batch ends. */
    private final List<ChunkPos> targets = new ArrayList<>();
    private final IntArrayList ends = new IntArrayList();
    /** The batch being worked on: its chunks and the ring around that their decoration needs to be finished. */
    private final List<ChunkPos> wanted = new ArrayList<>();
    private int batch;
    private int mostHeld;
    private final Map<ChunkPos, LevelChunk> generated = new HashMap<>();
    private final ArrayDeque<Map.Entry<ChunkPos, CompletableFuture<LevelChunk>>> asked = new ArrayDeque<>();
    private int requested;
    private long lastArrival;
    private @Nullable RegenWorld world;

    private Stage stage;
    /** The chunk being walked, and how far into it. */
    private int chunk, next;
    /** With a mask: the places that pass it, gathered before anything changes. */
    private final @Nullable Voxels allowed;
    private final Mask.World seen;

    private int skipped, changed, ticks;
    private boolean recorded, cancelled, finished, full;
    private @Nullable String failed;

    RegenJob(ServerPlayer player, ServerLevel level, Region region, long seed, boolean gapsOnly, Mask mask, Runnable done) {
        this.player = player;
        this.level = level;
        this.region = region;
        this.seed = seed;
        this.gapsOnly = gapsOnly;
        this.mask = mask;
        this.done = done;
        allowed = mask.isEmpty() ? null : new Voxels();
        seen = LevelView.of(level, false);
        stage = allowed == null ? Stage.GENERATE : Stage.SCAN;

        BlockBox box = region.box();
        int x0 = box.min().getX() >> 4, x1 = box.max().getX() >> 4;
        int z0 = box.min().getZ() >> 4, z1 = box.max().getZ() >> 4;
        for (int bx = x0; bx <= x1; bx += BATCH) {
            for (int bz = z0; bz <= z1; bz += BATCH) {
                for (int x = bx; x <= Math.min(x1, bx + BATCH - 1); x++) {
                    for (int z = bz; z <= Math.min(z1, bz + BATCH - 1); z++) targets.add(new ChunkPos(x, z));
                }
                ends.add(targets.size());
            }
        }
    }

    /** The chunk columns a box touches. */
    static long chunks(BlockBox box) {
        return (long) ((box.max().getX() >> 4) - (box.min().getX() >> 4) + 1)
                * ((box.max().getZ() >> 4) - (box.min().getZ() >> 4) + 1);
    }

    @Override
    public boolean recorded() {
        return recorded;
    }

    @Override
    public void cancel() {
        cancelled = true;
    }

    /** The queue is being finished. With the server stopping, the rest is not worth holding it up for. */
    @Override
    public void end() {
        if (!level.getServer().isRunning()) cancelled = true;
    }

    @Override
    public void dropped() {
        cancelled = true;
        // Not for ever: the server is waiting to stop. A world left behind is only memory
        for (long until = System.nanoTime() + 10_000_000_000L; !drained(); LockSupport.parkNanos(200_000)) {
            if (System.nanoTime() > until) world = null;
        }
        finish();
    }

    @Override
    public boolean work(int budget, long deadline) {
        if (finished) return true;
        // Claim checks ask about the player's own dimension
        if (player.serverLevel() != level) cancelled = true;
        if (!cancelled && failed == null && !full) {
            switch (stage) {
                case SCAN -> {
                    if (walk(budget, deadline, this::scan, targets.size())) {
                        stage = Stage.GENERATE;
                        chunk = next = 0;
                    }
                }
                case GENERATE -> generate(deadline);
                case PLACE -> {
                    if (walk(budget, deadline, this::place, ends.getInt(batch)) && chunk < targets.size()) nextBatch();
                }
            }
        }
        boolean over = cancelled || failed != null || full || stage == Stage.PLACE && chunk >= targets.size();
        // What is still being generated has to land before the world it is in can be closed
        if (over && drained()) {
            finish();
            return true;
        }
        if (deadline == Long.MAX_VALUE) LockSupport.parkNanos(100_000); // being waited for: don't spin
        else if (ticks++ % REPORT_EVERY == 0) report();
        return false;
    }

    private interface Step {
        /** @return what it cost */
        int at(BlockPos.MutableBlockPos pos);
    }

    private void nextBatch() {
        generated.clear();
        wanted.clear();
        world.release();
        batch++;
        stage = Stage.GENERATE;
    }

    /**
     * Walks the selected places of the chunks before {@code end}, from the bottom up, as far as the tick allows.
     *
     * @return whether it got there
     */
    private boolean walk(int budget, long deadline, Step step, int end) {
        BlockBox box = region.box();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        long spent = 0;
        int looked = 0;
        while (chunk < end && !full && spent < budget && ((looked++ & 63) != 63 || System.nanoTime() < deadline)) {
            ChunkPos at = targets.get(chunk);
            int x0 = Math.max(box.min().getX(), at.getMinBlockX()), x1 = Math.min(box.max().getX(), at.getMaxBlockX());
            int z0 = Math.max(box.min().getZ(), at.getMinBlockZ()), z1 = Math.min(box.max().getZ(), at.getMaxBlockZ());
            int width = x1 - x0 + 1, length = z1 - z0 + 1;
            if (next >= width * length * box.sizeY()) {
                chunk++;
                next = 0;
                continue;
            }
            int i = next++;
            pos.set(x0 + i % width, box.min().getY() + i / (width * length), z0 + i / width % length);
            if (region.contains(pos.getX(), pos.getY(), pos.getZ())) spent += step.at(pos);
        }
        return chunk >= end;
    }

    /** Lists what the batch needs generated: its own square of chunks and one more all round. */
    private void startBatch() {
        List<ChunkPos> square = targets.subList(batchStart(), ends.getInt(batch));
        ChunkPos low = square.getFirst(), high = square.getLast();
        for (int x = low.x - 1; x <= high.x + 1; x++) {
            for (int z = low.z - 1; z <= high.z + 1; z++) wanted.add(new ChunkPos(x, z));
        }
        requested = 0;
        lastArrival = System.nanoTime();
    }

    private int batchStart() {
        return batch == 0 ? 0 : ends.getInt(batch - 1);
    }

    private int scan(BlockPos.MutableBlockPos pos) {
        if (mask.test(seen, pos.getX(), pos.getY(), pos.getZ())) allowed.add(pos.getX(), pos.getY(), pos.getZ());
        return 1;
    }

    private void generate(long deadline) {
        if (world == null) {
            try {
                world = RegenWorld.open(level, seed);
            } catch (Exception e) {
                fail("Could not set up a world to generate in", e);
                return;
            }
        }
        if (wanted.isEmpty()) startBatch();
        long stop = deadline == Long.MAX_VALUE ? deadline : deadline - SPARE_NANOS;
        do {
            while (requested < wanted.size() && asked.size() < AT_ONCE) {
                ChunkPos pos = wanted.get(requested++);
                asked.add(Map.entry(pos, world.request(pos)));
            }
            if (!world.poll()) LockSupport.parkNanos(100_000);
            collect();
        } while (failed == null && generated.size() < wanted.size() && System.nanoTime() < stop && deadline != Long.MAX_VALUE);

        if (failed == null && generated.size() == wanted.size()) {
            try {
                // Fences join and fluids settle only in chunks that come to be ticked, which these never will
                for (ChunkPos pos : targets.subList(batchStart(), ends.getInt(batch))) {
                    generated.get(pos).postProcessGeneration();
                }
            } catch (RuntimeException e) {
                fail("Finishing the generated chunks failed", e);
                return;
            }
            mostHeld = Math.max(mostHeld, world.held());
            stage = Stage.PLACE;
        } else if (System.nanoTime() - lastArrival > STUCK_NANOS) {
            // Closing would wait for it: better to leave that world where it is
            fail("World gen stopped answering", null);
            asked.clear();
            world = null;
        }
    }

    private void collect() {
        for (var it = asked.iterator(); it.hasNext(); ) {
            var entry = it.next();
            if (!entry.getValue().isDone()) continue;
            it.remove();
            lastArrival = System.nanoTime();
            LevelChunk made = entry.getValue().exceptionally(e -> {
                Constants.LOG.error("World gen failed at {}", entry.getKey(), e);
                return null;
            }).join();
            if (made == null) failed = "world gen";
            else generated.put(entry.getKey(), made);
        }
    }

    /** Whether nothing is being generated any more, taking one step towards that. */
    private boolean drained() {
        if (world == null) return true;
        asked.removeIf(entry -> entry.getValue().isDone());
        if (asked.isEmpty()) return true;
        world.poll();
        return false;
    }

    private void fail(String what, @Nullable Exception e) {
        Constants.LOG.error(what, e);
        failed = what;
    }

    private int place(BlockPos.MutableBlockPos pos) {
        if (allowed != null && !allowed.contains(pos.getX(), pos.getY(), pos.getZ())) return 1;
        LevelChunk here = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (here == null) {
            skipped++;
            return 1;
        }
        BlockState old = here.getBlockState(pos);
        if (gapsOnly && !old.isAir()) return 1;
        LevelChunk made = generated.get(targets.get(chunk));
        BlockState target = made.getBlockState(pos);
        CompoundTag data = null;
        if (target.hasBlockEntity()) {
            BlockEntity entity = made.getBlockEntity(pos, LevelChunk.EntityCreationType.IMMEDIATE);
            if (entity != null) data = entity.saveWithoutMetadata(level.registryAccess());
        }
        if (old == target && (data == null || data.equals(QuietBlocks.save(level, pos)))) return 1;
        BlockPos at = pos.immutable();
        if (!EditorServer.mayChange(player, level, at, old, target)) {
            skipped++;
            return 2;
        }
        CompoundTag before = old.hasBlockEntity() ? QuietBlocks.save(level, at) : null;
        if (!recorded) {
            recorded = true;
            BlockState shown = target.isAir() ? old : target;
            UndoManager.recordEdit(player, level.dimension(), new EditReversal(record,
                    (shown.isAir() ? Blocks.GRASS_BLOCK : shown.getBlock()).asItem(), UndoManager.Summary.Kind.CHANGED));
        }
        record.add(at, Block.getId(old), Block.getId(target), before);
        QuietBlocks.put(level, at, target, data);
        if (++changed >= MOST_CHANGED) full = true;
        return 8;
    }

    private void report() {
        boolean placing = stage == Stage.PLACE;
        Component message = placing ? Component.translatable("shapewright.editor.working", number(changed))
                : Component.translatable("shapewright.editor.generating", number(batchStart()), number(targets.size()));
        // Generating a batch is half of its share of the bar, copying it the other half
        int start = batchStart(), size = ends.getInt(batch) - start;
        long part = placing ? size + (chunk - start) : (long) size * generated.size() / Math.max(1, wanted.size());
        EditorStatusS2CPacket.send(player, message, HudMessageS2CPacket.Tone.PLAIN,
                Math.max(1, 2L * start + part), 2L * targets.size());
    }

    private static String number(long n) {
        return String.format(Locale.ROOT, "%,d", n);
    }

    private void finish() {
        if (finished) return;
        finished = true;
        if (world != null) {
            if (ends.size() > 1) {
                Constants.LOG.info("Regenerated {} chunks in {} batches, at most {} chunks held",
                        targets.size(), ends.size(), mostHeld);
            }
            world.close();
        }
        world = null;
        generated.clear();
        done.run();
        Component message;
        if (failed != null) message = Component.translatable("shapewright.editor.regen_failed");
        else if (cancelled) message = Component.translatable("shapewright.editor.stopped", number(changed));
        else if (full) message = Component.translatable("shapewright.editor.regen_full", number(changed));
        else if (skipped > 0) message = Component.translatable("shapewright.editor.regenerated_skipped", number(changed), number(skipped));
        else message = Component.translatable("shapewright.editor.regenerated", number(changed));
        EditorStatusS2CPacket.send(player, message,
                failed != null || full || skipped > 0 ? HudMessageS2CPacket.Tone.BAD : HudMessageS2CPacket.Tone.GOOD, 0, 0);
    }
}
