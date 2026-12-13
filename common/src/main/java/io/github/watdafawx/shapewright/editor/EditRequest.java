package io.github.watdafawx.shapewright.editor;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.jetbrains.annotations.Nullable;

/**
 * One edit, as the client asks for it. The server works out the positions itself.
 *
 * @param state     the block to fill or replace with, as a {@link Block#getId state id} (unused by DELETE)
 * @param from      REPLACE: the block to replace, in any of its states
 * @param airOnly   FILL: only into air and replaceable blocks
 * @param keepShape REPLACE: keep the properties old and new share, so stairs keep their facing and half
 * @param selection the id of the uploaded selection, or 0 when the whole box is selected
 */
public record EditRequest(BlockBox box, EditOp op, int state, @Nullable ResourceLocation from,
                          boolean airOnly, boolean keepShape, int selection) {

    public EditRequest withSelection(int id) {
        return new EditRequest(box, op, state, from, airOnly, keepShape, id);
    }

    public static EditRequest fill(BlockBox box, BlockState with, boolean airOnly) {
        return new EditRequest(box, EditOp.FILL, Block.getId(with), null, airOnly, false, 0);
    }

    public static EditRequest delete(BlockBox box) {
        return new EditRequest(box, EditOp.DELETE, 0, null, false, false, 0);
    }

    public static EditRequest replace(BlockBox box, ResourceLocation from, BlockState with, boolean keepShape) {
        return new EditRequest(box, EditOp.REPLACE, Block.getId(with), from, false, keepShape, 0);
    }

    /** Doors, beds and tall plants: one thing in two blocks. */
    public static boolean isTwoBlocks(BlockState state) {
        return state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF) || state.hasProperty(BlockStateProperties.BED_PART);
    }
}
