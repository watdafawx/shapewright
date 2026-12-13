package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.utilities.BuildQueue;
import io.github.watdafawx.shapewright.utilities.QuietBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;

/** Takes an edit back (last change first) or does it again, a tick's worth at a time. */
final class Replay implements BuildQueue.Bulk {

    private final EditRecord record;
    private final ServerLevel level;
    private final boolean undo;
    private int next;

    Replay(EditRecord record, ServerLevel level, boolean undo) {
        this.record = record;
        this.level = level;
        this.undo = undo;
    }

    @Override
    public boolean work(int budget, long deadline) {
        int size = record.size();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int spent = 0; next < size && spent < budget; spent++) {
            if ((spent & 255) == 255 && System.nanoTime() > deadline) break;
            int i = undo ? size - 1 - next : next;
            next++;
            record.pos(i, pos);
            // The player may have left: load the chunk rather than lose the undo
            if (!level.isLoaded(pos)) level.getChunk(pos);
            if (undo) {
                record.setAfterData(i, QuietBlocks.save(level, pos));
                QuietBlocks.put(level, pos, Block.stateById(record.before(i)), record.beforeData(i));
            } else {
                QuietBlocks.put(level, pos, Block.stateById(record.after(i)), record.afterData(i));
            }
        }
        return next >= size;
    }
}
