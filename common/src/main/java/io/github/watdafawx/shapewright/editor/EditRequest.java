package io.github.watdafawx.shapewright.editor;

import io.github.watdafawx.shapewright.palette.BlockPalette;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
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
 * @param mix       FILL, REPLACE: several blocks to use in place of {@code state}, when not empty
 * @param mask      which blocks may be touched
 * @param pattern   FILL, REPLACE: a building palette to use in place of {@code state}
 */
public record EditRequest(BlockBox box, EditOp op, int state, @Nullable ResourceLocation from,
                          boolean airOnly, boolean keepShape, int selection, Mix mix, Mask mask, Palette palette,
                          @Nullable BlockPalette pattern) {

    public EditRequest(BlockBox box, EditOp op, int state, @Nullable ResourceLocation from,
                       boolean airOnly, boolean keepShape, int selection, Mix mix, Mask mask) {
        this(box, op, state, from, airOnly, keepShape, selection, mix, mask, Palette.NONE, null);
    }

    public EditRequest withSelection(int id) {
        return new EditRequest(box, op, state, from, airOnly, keepShape, id, mix, mask, palette, pattern);
    }

    /** Using a mix in place of the one block; its first stands in where one block is wanted. */
    public EditRequest withMix(Mix blocks) {
        int first = blocks.isEmpty() ? state : blocks.states().getFirst();
        return new EditRequest(box, op, first, from, airOnly, keepShape, selection, blocks, mask, palette, pattern);
    }

    public EditRequest withMask(Mask only) {
        return new EditRequest(box, op, state, from, airOnly, keepShape, selection, mix, only, palette, pattern);
    }

    /** Using a building palette in place of the one block. */
    public EditRequest withPattern(BlockPalette blocks) {
        return new EditRequest(box, op, state, from, airOnly, keepShape, selection, mix, mask, palette, blocks);
    }

    public static EditRequest operation(BlockBox box, EditOp op, BlockState with) {
        BlockState state = switch (op) {
            case WATER -> Blocks.WATER.defaultBlockState();
            case LAVA -> Blocks.LAVA.defaultBlockState();
            case SNOW -> Blocks.SNOW.defaultBlockState();
            case HOLLOW, GRAVITY -> Blocks.AIR.defaultBlockState();
            default -> with;
        };
        return new EditRequest(box, op, Block.getId(state), null, false, true, 0, Mix.NONE, Mask.NONE);
    }

    public static EditRequest palette(BlockBox box, Palette palette) {
        return new EditRequest(box, EditOp.PALETTE, 0, null, false, true, 0, Mix.NONE, Mask.NONE, palette, null);
    }

    public static EditRequest family(BlockBox box, Block from, Block to) {
        return new EditRequest(box, EditOp.FAMILY, Block.getId(to.defaultBlockState()),
                net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(from), false, true, 0, Mix.NONE, Mask.NONE);
    }

    public static EditRequest fill(BlockBox box, BlockState with, boolean airOnly) {
        return new EditRequest(box, EditOp.FILL, Block.getId(with), null, airOnly, false, 0, Mix.NONE, Mask.NONE);
    }

    public static EditRequest delete(BlockBox box) {
        return new EditRequest(box, EditOp.DELETE, 0, null, false, false, 0, Mix.NONE, Mask.NONE);
    }

    public static EditRequest drain(BlockBox box) {
        return new EditRequest(box, EditOp.DRAIN, 0, null, false, false, 0, Mix.NONE, Mask.NONE);
    }

    public static EditRequest replace(BlockBox box, ResourceLocation from, BlockState with, boolean keepShape) {
        return new EditRequest(box, EditOp.REPLACE, Block.getId(with), from, false, keepShape, 0, Mix.NONE, Mask.NONE);
    }

    /** Doors, beds and tall plants: one thing in two blocks. */
    public static boolean isTwoBlocks(BlockState state) {
        return state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF) || state.hasProperty(BlockStateProperties.BED_PART);
    }
}
