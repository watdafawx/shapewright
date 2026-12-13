package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.editor.Scatter;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Where one player's scattered copies stand, so a later stroke does not put one into another. Each is remembered
 * with one of its blocks: once that is gone (undone, or removed by hand) the place is free again.
 */
final class ScatterSpots {

    private static final int MOST = 50_000;

    private record Spot(Scatter.Rect rect, BlockPos witness, Block block) {}

    /** By dimension, then by every chunk a spot covers. */
    private final Map<ResourceKey<Level>, Long2ObjectOpenHashMap<List<Spot>>> spots = new HashMap<>();
    private int count;

    /** Whether nothing stands closer than {@code spacing} to {@code rect}. */
    boolean free(ServerLevel level, Scatter.Rect rect, int spacing) {
        Long2ObjectOpenHashMap<List<Spot>> chunks = spots.get(level.dimension());
        if (chunks == null) return true;
        for (int x = rect.x0() - spacing >> 4; x <= rect.x1() + spacing >> 4; x++) {
            for (int z = rect.z0() - spacing >> 4; z <= rect.z1() + spacing >> 4; z++) {
                List<Spot> here = chunks.get(ChunkPos.asLong(x, z));
                if (here == null) continue;
                here.removeIf(spot -> level.isLoaded(spot.witness) && !level.getBlockState(spot.witness).is(spot.block));
                for (Spot spot : here) {
                    if (spot.rect.tooClose(rect, spacing)) return false;
                }
            }
        }
        return true;
    }

    void add(ServerLevel level, Scatter.Rect rect, BlockPos witness, Block block) {
        // A great many strokes in: better to forget than to grow without end
        if (++count > MOST) {
            spots.clear();
            count = 1;
        }
        var chunks = spots.computeIfAbsent(level.dimension(), d -> new Long2ObjectOpenHashMap<>());
        Spot spot = new Spot(rect, witness, block);
        for (int x = rect.x0() >> 4; x <= rect.x1() >> 4; x++) {
            for (int z = rect.z0() >> 4; z <= rect.z1() >> 4; z++) {
                chunks.computeIfAbsent(ChunkPos.asLong(x, z), c -> new ArrayList<>()).add(spot);
            }
        }
    }
}
