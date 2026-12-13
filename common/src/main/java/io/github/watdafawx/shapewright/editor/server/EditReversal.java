package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.utilities.BuildQueue;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;

/** An edit's place in {@link UndoManager}'s history. Its record fills while the edit runs. */
final class EditReversal implements UndoManager.Reversal {

    /** Changes of at most this many blocks are taken back at once. */
    private static final int AT_ONCE = 4096;

    private final EditRecord record;
    private final Item icon;
    private final UndoManager.Summary.Kind kind;

    EditReversal(EditRecord record, Item icon, UndoManager.Summary.Kind kind) {
        this.record = record;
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
        if (record.size() <= AT_ONCE) replay.work(Integer.MAX_VALUE, Long.MAX_VALUE);
        else BuildQueue.submitBulkRestore(player, replay);
        return record.size();
    }

    @Override
    public int size() {
        return record.size();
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
