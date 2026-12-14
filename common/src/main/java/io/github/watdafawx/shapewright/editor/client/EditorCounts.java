package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.shapewright.editor.Region;
import io.github.watdafawx.shapewright.editor.Mix;
import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.PaletteFill;
import io.github.watdafawx.shapewright.editor.LevelView;
import io.github.watdafawx.shapewright.editor.Slices;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/** How many blocks each operation would change in the selection, counted a bit at a time. */
final class EditorCounts {

    private record Key(Region region, BlockState fill, boolean airOnly, @Nullable Block from, int edits, Mask mask,
                       @Nullable Mix mix, @Nullable PaletteFill pattern) {}

    private @Nullable Key key;
    /** A box is walked by chunk slices, any other shape by the list of its blocks. */
    private @Nullable Slices slices;
    private final LongArrayList blocks = new LongArrayList();
    /** What the mask asks of, fresh each time the count starts over. */
    private Mask.World world;
    private long next;
    private long fill, delete, replace;
    /** The last complete count, kept on the buttons while the same question is counted again. */
    private long fillTotal, deleteTotal, replaceTotal;
    private boolean counted;
    private long countedAt;

    /** Counts on for up to about {@code budget} blocks, starting over when what is asked about changes. */
    void update(Level level, Region region, int budget) {
        Mix mix = EditorSession.useMix ? EditorSession.mix() : null;
        Key now = new Key(region, EditorSession.fillWith, EditorSession.airOnly, EditorSession.replaceFrom,
                EditorSession.finishedEdits(), EditorSession.mask(), mix == null || mix.isEmpty() ? null : mix,
                EditorSession.patternFill(0));
        // The world changes under it too (water flows, someone else builds): look again now and then
        // Soon for a small one: block changes can reach the client just after the message that the edit ended
        boolean stale = passDone() && System.currentTimeMillis() - countedAt > 500 + region.size() / 500;
        if (!now.equals(key)) counted = false;
        if (!now.equals(key) || stale) restart(now);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int spent = 0; !passDone() && spent < budget; ) {
            if (slices == null) {
                pos.set(blocks.getLong((int) next++));
                count(level.getBlockState(pos), pos, now);
                spent++;
            } else {
                Slices.Slice slice = slices.get(next++);
                for (int z = slice.z0(); z <= slice.z1(); z++) {
                    for (int x = slice.x0(); x <= slice.x1(); x++) {
                        pos.set(x, slice.y(), z);
                        count(level.getBlockState(pos), pos, now);
                    }
                }
                spent += slice.blocks();
            }
            if (passDone()) {
                countedAt = System.currentTimeMillis();
                fillTotal = fill;
                deleteTotal = delete;
                replaceTotal = replace;
                counted = true;
            }
        }
    }

    private void count(BlockState state, BlockPos pos, Key now) {
        if (!now.mask().isEmpty() && !now.mask().test(world, pos.getX(), pos.getY(), pos.getZ())) return;
        BlockState put = now.mix() != null
                ? Block.stateById(now.mix().pickIn(now.region().box(), pos.getX(), pos.getY(), pos.getZ()))
                : now.pattern() != null ? now.pattern().pick(now.region().box(), pos.getX(), pos.getY(), pos.getZ())
                : now.fill();
        if (!state.isAir()) delete++;
        if (now.from() != null && state.is(now.from())) replace++;
        if (state != put && (!now.airOnly() || state.canBeReplaced())) fill++;
    }

    private void restart(Key now) {
        boolean same = key != null && key.region() == now.region();
        key = now;
        world = LevelView.of(Minecraft.getInstance().level, false);
        if (now.region().isBox()) {
            slices = new Slices(now.region().box(), false);
            blocks.clear();
        } else {
            slices = null;
            if (!same) {
                blocks.clear();
                now.region().forEach((x, y, z) -> blocks.add(BlockPos.asLong(x, y, z)));
            }
        }
        next = fill = delete = replace = 0;
    }

    private boolean passDone() {
        return key != null && next >= (slices == null ? blocks.size() : slices.count());
    }

    /** Whether there are numbers to show. */
    boolean done() {
        return counted;
    }

    long fill() {
        return fillTotal;
    }

    long delete() {
        return deleteTotal;
    }

    long replace() {
        return replaceTotal;
    }
}
