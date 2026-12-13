package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.utilities.BuildQueue;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;

/** An edit's place in {@link UndoManager}'s history. Its records fill while the edit runs. */
final class EditReversal implements UndoManager.Reversal {

    /** Changes of at most this many blocks are taken back at once. */
    private static final int AT_ONCE = 4096;

    private final EditRecord record;
    private final EntityRecord entities;
    private final Item icon;
    private final UndoManager.Summary.Kind kind;

    EditReversal(EditRecord record, Item icon, UndoManager.Summary.Kind kind) {
        this(record, new EntityRecord(), icon, kind);
    }

    EditReversal(EditRecord record, EntityRecord entities, Item icon, UndoManager.Summary.Kind kind) {
        this.record = record;
        this.entities = entities;
        this.icon = icon;
        this.kind = kind;
    }

    @Override
    public int undo(ServerPlayer player, ServerLevel level) {
        return replay(player, level, true);
    }

    @Override
    public int redo(ServerPlayer player, ServerLevel level) {
        return replay(player, level, false);
    }

    private int replay(ServerPlayer player, ServerLevel level, boolean undo) {
        Replay replay = new Replay(record, level, undo);
        BuildQueue.Bulk work = replay;
        boolean now = record.size() <= AT_ONCE;
        if (!entities.isEmpty()) {
            EntitySwap swap = new EntitySwap(entities, level, undo, replay);
            now &= swap.ready();
            work = swap;
        }
        if (now) work.work(Integer.MAX_VALUE, Long.MAX_VALUE);
        else BuildQueue.submitBulkRestore(player, work);
        return size();
    }

    @Override
    public int size() {
        return record.size() + entities.size();
    }

    @Override
    public Item icon() {
        return icon;
    }

    @Override
    public UndoManager.Summary.Kind kind() {
        return kind;
    }
}
