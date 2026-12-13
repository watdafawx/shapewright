package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.editor.BlockBox;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EditRecordTest {

    @Test
    void keepsPositionsStatesAndData() {
        BlockBox box = new BlockBox(new BlockPos(-30, -64, 100), new BlockPos(-10, 319, 140));
        EditRecord record = new EditRecord();
        CompoundTag data = new CompoundTag();
        data.putString("id", "chest");
        // Both corners, and the block beyond each: where the other half of a door can be
        BlockPos[] positions = {box.min(), box.max(), box.min().offset(-1, -1, -1), box.max().offset(1, 1, 1)};
        for (int i = 0; i < positions.length; i++) record.add(positions[i], i, 100 + i, i == 1 ? data : null);

        assertEquals(positions.length, record.size());
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int i = 0; i < positions.length; i++) {
            assertEquals(positions[i], record.pos(i, pos).immutable());
            assertEquals(i, record.before(i));
            assertEquals(100 + i, record.after(i));
        }
        assertEquals(data, record.beforeData(1));
        assertNull(record.beforeData(0));
        record.setAfter(2, 7);
        assertEquals(7, record.after(2));
    }

    @Test
    void aRevisitedBlockKeepsWhatItWasFirst() {
        EditRecord record = new EditRecord(true);
        BlockPos pos = new BlockPos(5, -20, -7);
        record.add(pos, 1, 2, null);
        record.add(pos.above(), 3, 4, null);
        record.add(pos, 2, 9, null);
        assertEquals(2, record.size());
        assertEquals(1, record.before(0));
        assertEquals(9, record.after(0));
    }
}
