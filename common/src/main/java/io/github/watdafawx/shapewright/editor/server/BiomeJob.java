package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.editor.Region;
import io.github.watdafawx.shapewright.network.EditorStatusS2CPacket;
import io.github.watdafawx.shapewright.network.HudMessageS2CPacket;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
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
 * Gives the selection another biome. A biome is kept for each cube of 4 blocks, so every cube the selection
 * touches gets it. One undo step, which keeps what each cube was before. Cubes are packed like block
 * positions, in cube coordinates.
 */
final class BiomeJob implements EditJob {

    private final ServerPlayer player;
    private final ServerLevel level;
    private final Holder<Biome> biome;
    private final Runnable done;
    /** The cubes still to do, by chunk. */
    private final Long2ObjectLinkedOpenHashMap<LongOpenHashSet> todo = new Long2ObjectLinkedOpenHashMap<>();
    private final Change change;
    private boolean cancelled, recorded;
    private long skipped;

    BiomeJob(ServerPlayer player, ServerLevel level, Region region, Holder<Biome> biome, Runnable done) {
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
        while (!cancelled && !todo.isEmpty() && spent < budget && System.nanoTime() < deadline) {
            long chunk = todo.firstLongKey();
            spent += chunk(chunk, todo.removeFirst());
        }
        if (cancelled || todo.isEmpty()) {
            finish();
            return true;
        }
        EditorStatusS2CPacket.send(player, Component.translatable("shapewright.editor.working", number(change.blocks)),
                HudMessageS2CPacket.Tone.PLAIN, 0, 0);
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
        done.run();
        String key = cancelled ? "stopped" : "biome_done";
        EditorStatusS2CPacket.send(player, Component.translatable("shapewright.editor." + (skipped == 0 ? key : key + "_skipped"),
                        number(change.blocks), number(skipped)),
                skipped == 0 ? HudMessageS2CPacket.Tone.GOOD : HudMessageS2CPacket.Tone.BAD, 0, 0);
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

        void add(long chunk, Long2ObjectOpenHashMap<Holder<Biome>> before) {
            was.put(chunk, before);
            blocks += before.size() * 64;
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
