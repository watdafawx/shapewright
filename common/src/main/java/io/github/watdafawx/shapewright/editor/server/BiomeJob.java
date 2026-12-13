package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.editor.BiomeBrush;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.Region;
import io.github.watdafawx.shapewright.editor.Symmetry;
import io.github.watdafawx.shapewright.network.EditorStatusS2CPacket;
import io.github.watdafawx.shapewright.network.HudMessageS2CPacket;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.List;
import java.util.Locale;

/**
 * Gives the selection, or what a stroke of the biome brush passes over, another biome. A biome is kept for each cube of 4 blocks, so every cube the selection
 * touches gets it. One undo step, which keeps what each cube was before. Cubes are packed like block
 * positions, in cube coordinates.
 */
final class BiomeJob implements BrushJob {

    /** A stroke the client went quiet on is ended after this many ticks. */
    private static final int QUIET_TICKS = 100;

    private final ServerPlayer player;
    private final ServerLevel level;
    private final Holder<Biome> biome;
    private final Runnable done;
    /** The cubes still to do, by chunk. */
    private final Long2ObjectLinkedOpenHashMap<LongOpenHashSet> todo = new Long2ObjectLinkedOpenHashMap<>();
    private final Change change;
    private boolean cancelled, recorded;
    private long skipped;

    // A brush stroke: cubes are added while it runs. A selection has all of them from the start
    private final int id, radius, height;
    private final BlockBox within;
    private final List<Symmetry.Image> images;
    private final LongArrayFIFOQueue dabs = new LongArrayFIFOQueue();
    /** Every cube the stroke has taken up, so none is done or counted twice. */
    private final LongOpenHashSet seen = new LongOpenHashSet();
    private boolean ended, limited, finished;
    private int quiet, reported;

    BiomeJob(ServerPlayer player, ServerLevel level, int id, Holder<Biome> biome, int radius, int height,
             BlockBox within, Symmetry symmetry, Runnable done) {
        this.player = player;
        this.level = level;
        this.biome = biome;
        this.done = done;
        this.id = id;
        this.radius = radius;
        this.height = height;
        this.within = within;
        this.images = symmetry.images();
        change = new Change(biome);
    }

    BiomeJob(ServerPlayer player, ServerLevel level, Region region, Holder<Biome> biome, Runnable done) {
        id = radius = height = 0;
        within = null;
        images = List.of();
        ended = true;
        this.player = player;
        this.level = level;
        this.biome = biome;
        this.done = done;
        change = new Change(biome);
        if (region.isBox()) {
            BlockPos min = region.box().min(), max = region.box().max();
            for (int x = min.getX() >> 2; x <= max.getX() >> 2; x++) {
                for (int z = min.getZ() >> 2; z <= max.getZ() >> 2; z++) {
                    for (int y = min.getY() >> 2; y <= max.getY() >> 2; y++) add(x, y, z);
                }
            }
        } else {
            region.forEach((x, y, z) -> add(x >> 2, y >> 2, z >> 2));
        }
    }

    private void add(int x, int y, int z) {
        long chunk = ChunkPos.asLong(x >> 2, z >> 2);
        LongOpenHashSet cubes = todo.get(chunk);
        if (cubes == null) todo.put(chunk, cubes = new LongOpenHashSet());
        cubes.add(BlockPos.asLong(x, y, z));
    }

    /** The cubes under one dab of the brush, and their like on the other sides. @return what that cost */
    private int reach(BlockPos at) {
        int[] found = {1};
        BiomeBrush.cubes(at.getX(), at.getY(), at.getZ(), radius, height, level.getMinBuildHeight(),
                level.getMaxBuildHeight() - 1, (x, y, z) -> {
                    // "Inside selection": only cubes that touch the box's sides
                    if (within != null && (x * 4 + 3 < within.min().getX() || x * 4 > within.max().getX()
                            || z * 4 + 3 < within.min().getZ() || z * 4 > within.max().getZ())) return;
                    take(x, y, z);
                    for (Symmetry.Image image : images) {
                        BlockPos there = image.at(new BlockPos(x * 4 + 1, y * 4 + 1, z * 4 + 1));
                        take(there.getX() >> 2, there.getY() >> 2, there.getZ() >> 2);
                    }
                    found[0]++;
                });
        return found[0];
    }

    private void take(int x, int y, int z) {
        long cube = BlockPos.asLong(x, y, z);
        if (seen.contains(cube)) return;
        if ((seen.size() + 1) * 64L > ServerConfig.INSTANCE.editorMaxBlocks) {
            limited = true;
            return;
        }
        seen.add(cube);
        add(x, y, z);
    }

    @Override
    public int id() {
        return id;
    }

    @Override
    public void dab(long dab) {
        dabs.enqueue(dab);
    }

    @Override
    public void heard() {
        quiet = 0;
    }

    @Override
    public void end() {
        ended = true;
    }

    @Override
    public boolean recorded() {
        return recorded;
    }

    @Override
    public void cancel() {
        cancelled = true;
    }

    @Override
    public void dropped() {
        cancelled = true;
        finish();
    }

    @Override
    public boolean work(int budget, long deadline) {
        // Claim checks ask about the player's own dimension
        if (player.serverLevel() != level) cancelled = true;
        long spent = 0;
        while (!cancelled && spent < budget && System.nanoTime() < deadline) {
            if (!todo.isEmpty()) {
                long chunk = todo.firstLongKey();
                spent += chunk(chunk, todo.removeFirst());
            } else if (!dabs.isEmpty()) {
                spent += reach(BlockPos.of(dabs.dequeueLong()));
            } else {
                break;
            }
        }
        boolean idle = todo.isEmpty() && dabs.isEmpty();
        if (idle && !ended && ++quiet > QUIET_TICKS) ended = true;
        if (cancelled || ended && idle) {
            finish();
            return true;
        }
        if (change.blocks != reported) {
            reported = change.blocks;
            EditorStatusS2CPacket.send(player, Component.translatable("shapewright.editor.working", number(change.blocks)),
                    HudMessageS2CPacket.Tone.PLAIN, 0, 0);
        }
        return false;
    }

    /** @return what it cost */
    private int chunk(long key, LongOpenHashSet cubes) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key));
        if (chunk == null) {
            skipped += cubes.size() * 64L;
            return 1;
        }
        Long2ObjectOpenHashMap<Holder<Biome>> before = new Long2ObjectOpenHashMap<>();
        // Claims are by the column: ask once for each
        Long2ObjectOpenHashMap<Boolean> allowed = new Long2ObjectOpenHashMap<>();
        for (LongIterator it = cubes.iterator(); it.hasNext(); ) {
            long cube = it.nextLong();
            int x = BlockPos.getX(cube), y = BlockPos.getY(cube), z = BlockPos.getZ(cube);
            Holder<Biome> old = chunk.getNoiseBiome(x, y, z);
            if (old.equals(biome)) continue;
            Boolean may = allowed.get(ChunkPos.asLong(x, z));
            if (may == null) {
                BlockPos pos = new BlockPos(x << 2, y << 2, z << 2);
                BlockState state = level.getBlockState(pos);
                allowed.put(ChunkPos.asLong(x, z), may = EditorServer.mayChange(player, level, pos, state, state));
            }
            if (may) before.put(cube, old);
            else skipped += 64;
        }
        if (!before.isEmpty()) {
            if (!recorded) {
                recorded = true;
                UndoManager.recordEdit(player, level.dimension(), change);
            }
            change.add(key, before);
            Long2ObjectOpenHashMap<Holder<Biome>> to = new Long2ObjectOpenHashMap<>();
            for (long cube : before.keySet()) to.put(cube, biome);
            put(level, chunk, to);
        }
        return cubes.size() + 256;
    }

    /** Sets cubes of one chunk, and tells those watching it. */
    private static void put(ServerLevel level, LevelChunk chunk, Long2ObjectMap<Holder<Biome>> cubes) {
        chunk.fillBiomesFromNoise((x, y, z, sampler) -> {
            Holder<Biome> to = cubes.get(BlockPos.asLong(x, y, z));
            return to != null ? to : chunk.getNoiseBiome(x, y, z);
        }, level.getChunkSource().randomState().sampler());
        chunk.setUnsaved(true);
        level.getChunkSource().chunkMap.resendBiomesForChunks(List.of(chunk));
    }

    private void finish() {
        if (finished) return;
        finished = true;
        done.run();
        String key = cancelled ? "stopped" : "biome_done";
        Component message = limited && !cancelled
                ? Component.translatable("shapewright.editor.biome_limit", number(change.blocks))
                : Component.translatable("shapewright.editor." + (skipped == 0 ? key : key + "_skipped"),
                        number(change.blocks), number(skipped));
        EditorStatusS2CPacket.send(player, message,
                skipped == 0 && !limited ? HudMessageS2CPacket.Tone.GOOD : HudMessageS2CPacket.Tone.BAD, 0, 0);
    }

    private static String number(long value) {
        return String.format(Locale.ROOT, "%,d", value);
    }

    /** The edit's place in {@link UndoManager}'s history. It fills while the job runs. */
    private static final class Change implements UndoManager.Reversal {

        private final Holder<Biome> biome;
        /** What the changed cubes were, by chunk. */
        private final Long2ObjectLinkedOpenHashMap<Long2ObjectOpenHashMap<Holder<Biome>>> was =
                new Long2ObjectLinkedOpenHashMap<>();
        private int blocks;

        Change(Holder<Biome> biome) {
            this.biome = biome;
        }

        /** A stroke comes back to a chunk: what each cube was first stays. */
        void add(long chunk, Long2ObjectOpenHashMap<Holder<Biome>> before) {
            Long2ObjectOpenHashMap<Holder<Biome>> kept = was.get(chunk);
            if (kept == null) was.put(chunk, kept = new Long2ObjectOpenHashMap<>());
            for (var e : before.long2ObjectEntrySet()) {
                if (kept.putIfAbsent(e.getLongKey(), e.getValue()) == null) blocks += 64;
            }
        }

        @Override
        public int undo(ServerPlayer player, ServerLevel level) {
            was.long2ObjectEntrySet().forEach(e -> put(level,
                    level.getChunk(ChunkPos.getX(e.getLongKey()), ChunkPos.getZ(e.getLongKey())), e.getValue()));
            return blocks;
        }

        @Override
        public int redo(ServerPlayer player, ServerLevel level) {
            was.long2ObjectEntrySet().forEach(e -> {
                Long2ObjectOpenHashMap<Holder<Biome>> to = new Long2ObjectOpenHashMap<>();
                for (long cube : e.getValue().keySet()) to.put(cube, biome);
                put(level, level.getChunk(ChunkPos.getX(e.getLongKey()), ChunkPos.getZ(e.getLongKey())), to);
            });
            return blocks;
        }

        @Override
        public int size() {
            return blocks;
        }

        @Override
        public Item icon() {
            return Items.OAK_SAPLING;
        }

        @Override
        public UndoManager.Summary.Kind kind() {
            return UndoManager.Summary.Kind.BIOME;
        }
    }
}
