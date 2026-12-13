package io.github.watdafawx.shapewright.editor.server;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.jetbrains.annotations.Nullable;

/**
 * What an edit changed, in the order it changed it: position, old state and new state a block, plus block
 * entity contents where there were some. A {@code Map<BlockPos, BlockChange>}, as the build modes keep, is
 * far too heavy for millions of blocks.
 */
public final class EditRecord {

    private final LongArrayList positions = new LongArrayList();
    private final IntArrayList before = new IntArrayList();
    private final IntArrayList after = new IntArrayList();
    private final Int2ObjectOpenHashMap<CompoundTag> beforeData = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<CompoundTag> afterData = new Int2ObjectOpenHashMap<>();
    /** Where each position is in the lists, for an edit that comes back to blocks it has changed before. */
    private final @Nullable Long2IntOpenHashMap seen;

    public EditRecord() {
        this(false);
    }

    /** @param revisits the edit may change a block more than once, as a brush stroke does */
    public EditRecord(boolean revisits) {
        seen = revisits ? new Long2IntOpenHashMap() : null;
        if (seen != null) seen.defaultReturnValue(-1);
    }

    /** The state id at {@code posKey} before this edit, or {@code -1} if this edit has not touched it. */
    public int original(long posKey) {
        if (seen == null) return -1;
        int i = seen.get(posKey);
        return i < 0 ? -1 : before.getInt(i);
    }

    public int size() {
        return positions.size();
    }

    public void add(BlockPos pos, int oldState, int newState, @Nullable CompoundTag data) {
        long key = pos.asLong();
        if (seen != null) {
            int i = seen.get(key);
            if (i >= 0) {
                after.set(i, newState); // what it was before the edit stays
                return;
            }
            seen.put(key, positions.size());
        }
        if (data != null) beforeData.put(positions.size(), data);
        positions.add(key);
        before.add(oldState);
        after.add(newState);
    }

    public BlockPos.MutableBlockPos pos(int i, BlockPos.MutableBlockPos into) {
        return into.set(positions.getLong(i));
    }

    public int before(int i) {
        return before.getInt(i);
    }

    public int after(int i) {
        return after.getInt(i);
    }

    public @Nullable CompoundTag beforeData(int i) {
        return beforeData.get(i);
    }

    public @Nullable CompoundTag afterData(int i) {
        return afterData.get(i);
    }

    /** The new state was adjusted after it was set (a fence that joined its neighbours). */
    public void setAfter(int i, int state) {
        after.set(i, state);
    }

    /** What the block held when it was undone, so redo can bring it back. */
    public void setAfterData(int i, @Nullable CompoundTag data) {
        if (data == null) afterData.remove(i);
        else afterData.put(i, data);
    }
}
