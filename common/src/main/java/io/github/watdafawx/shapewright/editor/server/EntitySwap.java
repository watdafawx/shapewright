package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.utilities.BuildQueue;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

import java.util.Comparator;
import java.util.List;

/**
 * An undo or redo of an edit that took entities along: their chunks' entities are loaded first, then the
 * side in the world is taken away, the blocks are put back, and the other side is put down on them.
 */
final class EntitySwap implements BuildQueue.Bulk {

    /** Holds the chunks while their entities are swapped. */
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("shapewright_editor_entities", Comparator.comparingLong(ChunkPos::toLong));
    /** How long to wait for entities to come off disk before leaving the ones still not there. */
    private static final int MOST_TICKS = 100;

    private final EntityRecord entities;
    private final ServerLevel level;
    private final boolean undo;
    private final BuildQueue.Bulk blocks;
    private LongSet held;
    private List<EntityRecord.Landing> landing;
    private int waited;
    private boolean ended;

    EntitySwap(EntityRecord entities, ServerLevel level, boolean undo, BuildQueue.Bulk blocks) {
        this.entities = entities;
        this.level = level;
        this.undo = undo;
        this.blocks = blocks;
    }

    /** Whether every entity it is about is loaded, so it can all be done at once. */
    boolean ready() {
        for (long chunk : entities.chunks(undo)) if (!level.areEntitiesLoaded(chunk)) return false;
        return true;
    }

    @Override
    public boolean work(int budget, long deadline) {
        if (landing == null) {
            if (!ready() && !ended && waited++ < MOST_TICKS) {
                if (held == null) {
                    held = entities.chunks(undo);
                    for (long chunk : held) level.getChunkSource().addRegionTicket(TICKET, new ChunkPos(chunk), 0, new ChunkPos(chunk));
                }
                return false;
            }
            landing = entities.lift(level, undo);
        }
        if (!blocks.work(budget, deadline)) return false;
        entities.land(level, landing);
        release();
        return true;
    }

    @Override
    public void end() {
        ended = true;
        blocks.end();
    }

    @Override
    public void dropped() {
        release();
    }

    private void release() {
        if (held == null) return;
        for (long chunk : held) level.getChunkSource().removeRegionTicket(TICKET, new ChunkPos(chunk), 0, new ChunkPos(chunk));
        held = null;
    }
}
