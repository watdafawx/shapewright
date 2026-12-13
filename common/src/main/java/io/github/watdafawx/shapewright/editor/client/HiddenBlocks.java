package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.EditorMath;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** The barrier, light and structure void blocks around the camera, which the game shows only to whoever holds one. */
public final class HiddenBlocks {

    public record Found(BlockPos pos, BlockState state) {}

    /** Chunks around the camera looked through, and markers drawn at most, nearest chunks first. */
    private static final int RADIUS = 5, MOST = 4_000;

    private static final List<Found> found = new ArrayList<>();
    private static long lookedAt;
    private static @Nullable ChunkPos lookedFrom;
    private static int lookedAfter;

    private HiddenBlocks() {}

    public static List<Found> found() {
        return found;
    }

    static void forget() {
        found.clear();
        lookedFrom = null;
    }

    private static boolean hidden(BlockState state) {
        return state.is(Blocks.BARRIER) || state.is(Blocks.LIGHT) || state.is(Blocks.STRUCTURE_VOID);
    }

    /** Looks again twice a second, and at once when the camera changes chunk or an edit ends. */
    static void update(ClientLevel level, Vec3 camera, int edits) {
        ChunkPos at = new ChunkPos(BlockPos.containing(camera));
        if (at.equals(lookedFrom) && edits == lookedAfter && System.currentTimeMillis() - lookedAt < 500) return;
        lookedFrom = at;
        lookedAfter = edits;
        lookedAt = System.currentTimeMillis();
        found.clear();
        for (int ring = 0; ring <= RADIUS && found.size() < MOST; ring++) {
            for (int x = -ring; x <= ring; x++) {
                for (int z = -ring; z <= ring; z++) {
                    if (Math.max(Math.abs(x), Math.abs(z)) == ring) scan(level, at.x + x, at.z + z);
                }
            }
        }
    }

    private static void scan(ClientLevel level, int chunkX, int chunkZ) {
        LevelChunk chunk = level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
        if (chunk == null) return;
        LevelChunkSection[] sections = chunk.getSections();
        for (int i = 0; i < sections.length; i++) {
            // Nearly every section is ruled out by the list of blocks it holds, without reading it
            if (!sections[i].maybeHas(HiddenBlocks::hidden)) continue;
            int bottom = level.getSectionYFromSectionIndex(i) << 4;
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        BlockState state = sections[i].getBlockState(x, y, z);
                        if (!hidden(state)) continue;
                        if (found.size() >= MOST) return;
                        found.add(new Found(new BlockPos(chunkX * 16 + x, bottom + y, chunkZ * 16 + z), state));
                    }
                }
            }
        }
    }

    /**
     * The marked block a ray meets first, closer than {@code within}: a light block has no outline for the game
     * to hit.
     */
    static @Nullable BlockPos pick(Vec3 from, Vec3 dir, double within) {
        BlockPos best = null;
        for (Found marker : found) {
            BlockBox box = new BlockBox(marker.pos(), marker.pos());
            if (EditorMath.inside(from, box)) continue;
            EditorMath.Hit hit = EditorMath.hitBox(from, dir, box);
            if (hit != null && hit.distance() < within) {
                within = hit.distance();
                best = marker.pos();
            }
        }
        return best;
    }
}
