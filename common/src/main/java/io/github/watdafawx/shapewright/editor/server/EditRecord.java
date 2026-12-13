package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.editor.BlockBox;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.jetbrains.annotations.Nullable;

/**
 * What an edit changed, in the order it changed it: position, old state and new state as three ints a
 * block, plus block entity contents where there were some. A {@code Map<BlockPos, BlockChange>}, as the
 * build modes keep, is far too heavy for millions of blocks.
 */
public final class EditRecord {

    // Positions are kept as an index into the box grown by one block: the other half of a door or bed can
    // lie just outside the selection
    private final int originX, originY, originZ;
    private final long width, depth;

    private final IntArrayList positions = new IntArrayList();
    private final IntArrayList before = new IntArrayList();
    private final IntArrayList after = new IntArrayList();
    private final Int2ObjectOpenHashMap<CompoundTag> beforeData = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<CompoundTag> afterData = new Int2ObjectOpenHashMap<>();

    public EditRecord(BlockBox box) {
        originX = box.min().getX() - 1;
        originY = box.min().getY() - 1;
        originZ = box.min().getZ() - 1;
        width = box.sizeX() + 2L;
        depth = box.sizeZ() + 2L;
    }

    public int size() {
        return positions.size();
    }

    public void add(BlockPos pos, int oldState, int newState, @Nullable CompoundTag data) {
        if (data != null) beforeData.put(positions.size(), data);
        positions.add(Math.toIntExact((pos.getY() - originY) * width * depth
                + (pos.getZ() - originZ) * width + (pos.getX() - originX)));
        before.add(oldState);
        after.add(newState);
    }

    public BlockPos.MutableBlockPos pos(int i, BlockPos.MutableBlockPos into) {
        long index = positions.getInt(i);
        long layer = width * depth;
        return into.set(originX + (int) (index % width), originY + (int) (index / layer),
                originZ + (int) (index % layer / width));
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
