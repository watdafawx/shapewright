package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.clipboard.Clip;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.EditOp;
import io.github.watdafawx.shapewright.editor.EditRequest;
import io.github.watdafawx.shapewright.editor.LevelView;
import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.Region;
import io.github.watdafawx.shapewright.editor.Slices;
import io.github.watdafawx.shapewright.editor.Symmetry;
import io.github.watdafawx.shapewright.editor.Voxels;
import io.github.watdafawx.shapewright.network.EditorStatusS2CPacket;
import io.github.watdafawx.shapewright.network.HudMessageS2CPacket;
import io.github.watdafawx.shapewright.utilities.QuietBlocks;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import net.minecraft.core.BlockPos;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * One running edit. Unlike a build mode it never lists its positions up front: it walks the box a slice at
 * a time, reading the world as it goes, so a few million blocks cost no more memory than what they change.
 */
final class RegionJob implements EditJob {

    /** How often the client hears how far the edit is, in ticks. */
    private static final int REPORT_EVERY = 4;

    private final ServerPlayer player;
    private final ServerLevel level;
    private final EditRequest request;
    /** The bounds asked for: where a mix is measured from. */
    private final BlockBox asked;
    private BlockBox box;
    /** The blocks to work on when not the whole box. */
    private Region region;
    /** With a mask: the blocks that pass it, gathered before anything changes. Null once that is done. */
    private @Nullable Voxels matched;
    private final Mask.World world;
    private long nextMatch;
    private final Block from;
    private final BlockState with;
    private final EditRecord record;
    private final List<Symmetry.Image> images;
    private Slices slices;
    private final Runnable done;

    private long nextSlice;
    private long scanned;
    /** Where the pass that joins fences and the like has got to, once every slice is done. */
    private int shaping;
    private int skipped;
    private int ticks;
    private boolean recorded;
    private boolean cancelled;

    RegionJob(ServerPlayer player, ServerLevel level, EditRequest request, Region region, Symmetry symmetry,
              Runnable done) {
        this.player = player;
        this.level = level;
        this.request = request;
        this.region = region;
        asked = box = region.box();
        this.done = done;
        matched = request.mask().isEmpty() ? null : new Voxels();
        world = LevelView.of(level, false);
        from = request.op() == EditOp.REPLACE ? BuiltInRegistries.BLOCK.get(request.from()) : Blocks.AIR;
        with = request.op() == EditOp.DELETE || request.op() == EditOp.DRAIN
                ? Blocks.AIR.defaultBlockState() : Block.stateById(request.state());
        images = symmetry.images();
        // The other sides may come back to blocks already changed
        record = new EditRecord(symmetry.on());
        // Removing goes from the top, so nothing is left hanging for the next tick; placing from the ground up
        slices = new Slices(box, with.isAir());
    }

    @Override
    public boolean recorded() {
        return recorded;
    }

    @Override
    public void cancel() {
        cancelled = true;
    }

    @Override
    public boolean work(int budget, long deadline) {
        // Claim checks ask about the player's own dimension
        if (player.serverLevel() != level) cancelled = true;
        long spent = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        while (!cancelled && matched != null && spent < budget && System.nanoTime() < deadline) spent += match();
        while (!cancelled && matched == null && nextSlice < slices.count() && spent < budget && System.nanoTime() < deadline) {
            spent += slice(slices.get(nextSlice++), pos);
        }
        while (!cancelled && matched == null && nextSlice >= slices.count() && shaping < record.size() && spent < budget
                && System.nanoTime() < deadline) {
            for (int end = Math.min(record.size(), shaping + 256); shaping < end; shaping++) spent += join(shaping, pos);
        }
        boolean finished = cancelled || matched == null && nextSlice >= slices.count() && shaping >= record.size();
        if (finished) finish();
        else if (ticks++ % REPORT_EVERY == 0) report();
        return finished;
    }

    @Override
    public void dropped() {
        cancelled = true;
        finish();
    }

    /** Looks through one slice for what passes the mask, and when all are seen narrows the edit to that. */
    private long match() {
        if (nextMatch < slices.count()) {
            Slices.Slice slice = slices.get(nextMatch++);
            for (int z = slice.z0(); z <= slice.z1(); z++) {
                for (int x = slice.x0(); x <= slice.x1(); x++) {
                    if (region.contains(x, slice.y(), z) && request.mask().test(world, x, slice.y(), z)) {
                        matched.add(x, slice.y(), z);
                    }
                }
            }
            return slice.blocks() / 4 + 1;
        }
        Region narrowed = Region.of(matched);
        matched = null;
        if (narrowed == null) {
            nextSlice = slices.count();
        } else {
            region = narrowed;
            box = narrowed.box();
            slices = new Slices(box, with.isAir());
        }
        return 1;
    }

    /** @return what the slice cost: a changed block counts as one, a block only looked at as an eighth */
    private long slice(Slices.Slice slice, BlockPos.MutableBlockPos pos) {
        int blocks = slice.blocks();
        scanned += blocks;
        LevelChunk chunk = level.getChunkSource().getChunkNow(slice.x0() >> 4, slice.z0() >> 4);
        if (chunk == null) {
            skipped += blocks;
            return blocks / 8 + 1;
        }
        int sizeBefore = record.size();
        for (int z = slice.z0(); z <= slice.z1(); z++) {
            for (int x = slice.x0(); x <= slice.x1(); x++) {
                if (!region.contains(x, slice.y(), z)) continue;
                BlockState old = chunk.getBlockState(pos.set(x, slice.y(), z));
                BlockState target = target(pick(pos), old);
                if (target != null) change(pos, old, target);
                if (!images.isEmpty()) mirrored(pos.immutable());
            }
        }
        return blocks / 8 + (record.size() - sizeBefore) + 1;
    }

    /** The same operation on the other sides of the line, with the mix as it falls on the worked side. */
    private void mirrored(BlockPos source) {
        BlockState put = pick(source);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (Symmetry.Image image : images) {
            pos.set(image.at(source));
            if (!level.hasChunkAt(pos)) {
                skipped++;
                continue;
            }
            BlockState old = level.getBlockState(pos);
            BlockState target = target(image.turn(put), old);
            if (target != null) change(pos, old, target);
        }
    }

    /** The same block dry, or nothing where it cannot be; null when it holds no fluid. */
    private static @Nullable BlockState drained(BlockState old) {
        if (old.getFluidState().isEmpty()) return null;
        return old.hasProperty(BlockStateProperties.WATERLOGGED) && old.getValue(BlockStateProperties.WATERLOGGED)
                ? old.setValue(BlockStateProperties.WATERLOGGED, false) : Blocks.AIR.defaultBlockState();
    }

    private BlockState pick(BlockPos pos) {
        return request.mix().isEmpty() ? with
                : Block.stateById(request.mix().pickIn(asked, pos.getX(), pos.getY(), pos.getZ()));
    }

    /** What belongs where {@code old} is when {@code put} is what is put down, or null to leave it. */
    private @Nullable BlockState target(BlockState put, BlockState old) {
        BlockState target = switch (request.op()) {
            case DELETE -> with;
            case DRAIN -> drained(old);
            case FILL -> !request.airOnly() || old.canBeReplaced() ? put : null;
            case REPLACE -> !old.is(from) ? null
                    : request.keepShape() ? put.getBlock().withPropertiesOf(old) : put;
        };
        return target == old ? null : target;
    }

    private void change(BlockPos.MutableBlockPos pos, BlockState old, BlockState target) {
        BlockPos at = pos.immutable();
        // The other half of a door or bed goes too, even outside the box, and is undone with it
        BlockPos otherPos = request.op() == EditOp.DRAIN && target.is(old.getBlock()) ? null : Clip.partner(at, old);
        BlockState other = otherPos != null && !region.contains(otherPos) ? level.getBlockState(otherPos) : null;
        if (other != null && !other.is(old.getBlock())) other = null;
        BlockState otherTarget = null;
        if (other != null) {
            // Swapping one door for another keeps the door whole; anything else takes the half away
            otherTarget = request.op() == EditOp.REPLACE && EditRequest.isTwoBlocks(target)
                    ? target(pick(otherPos), other) : Blocks.AIR.defaultBlockState();
            if (otherTarget == null) other = null;
        }
        if (!EditorServer.mayChange(player, level, at, old, target)
                || other != null && !EditorServer.mayChange(player, level, otherPos, other, otherTarget)) {
            skipped++;
            return;
        }
        set(at, old, target);
        if (other != null) set(otherPos, other, otherTarget);
    }

    private void set(BlockPos pos, BlockState old, BlockState target) {
        CompoundTag data = old.hasBlockEntity() ? QuietBlocks.save(level, pos) : null;
        if (!recorded) {
            recorded = true;
            UndoManager.recordEdit(player, level.dimension(), new EditReversal(record, icon(old), kind()));
        }
        record.add(pos, Block.getId(old), Block.getId(target), data);
        QuietBlocks.put(level, pos, target, null);
    }

    /** Lets a placed fence, wall, pane or stair join what is around it. @return what that cost */
    private int join(int i, BlockPos.MutableBlockPos pos) {
        BlockState state = Block.stateById(record.after(i));
        Block block = state.getBlock();
        if (!(block instanceof FenceBlock || block instanceof WallBlock || block instanceof IronBarsBlock
                || block instanceof StairBlock)) return 0;
        record.pos(i, pos);
        if (level.getBlockState(pos) != state) return 0;
        BlockState joined = Block.updateFromNeighbourShapes(state, level, pos);
        if (joined != state && joined.is(block)) {
            level.setBlock(pos, joined, QuietBlocks.FLAGS);
            record.setAfter(i, Block.getId(joined));
        }
        return 1;
    }

    private Item icon(BlockState firstOld) {
        return (with.isAir() ? firstOld : with).getBlock().asItem();
    }

    private UndoManager.Summary.Kind kind() {
        return with.isAir() ? UndoManager.Summary.Kind.BROKEN : UndoManager.Summary.Kind.CHANGED;
    }

    private static String number(long n) {
        return String.format(Locale.ROOT, "%,d", n);
    }

    private void report() {
        EditorStatusS2CPacket.send(player, Component.translatable("shapewright.editor.working", number(record.size())),
                HudMessageS2CPacket.Tone.PLAIN, scanned, asked.volume());
    }

    private void finish() {
        done.run();
        String key = cancelled ? "shapewright.editor.stopped" : "shapewright.editor.done";
        Component message = skipped == 0
                ? Component.translatable(key, number(record.size()))
                : Component.translatable(key + "_skipped", number(record.size()), number(skipped));
        EditorStatusS2CPacket.send(player, message,
                skipped == 0 ? HudMessageS2CPacket.Tone.GOOD : HudMessageS2CPacket.Tone.BAD, 0, 0);
    }
}
