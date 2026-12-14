package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.clipboard.Clip;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.EditOp;
import io.github.watdafawx.shapewright.editor.EditRequest;
import io.github.watdafawx.shapewright.editor.Palette;
import io.github.watdafawx.shapewright.editor.PaletteFill;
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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.GameMasterBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluids;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Map;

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
    /** A building palette in place of {@link #with}, as the player held it when the edit began. */
    private final @Nullable PaletteFill fill;
    private final Map<Block, Block> palette;
    /** Overlapping symmetry images must not feed a palette's output back into its input. */
    private final @Nullable Voxels replaced;
    private final @Nullable SelectionInterior interior;
    private final EditRecord record;
    private final EntityRecord entities = new EntityRecord();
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
    /** Whether the entities to delete have been taken. */
    private boolean gathered;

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
        fill = request.pattern() == null ? null : PaletteFill.of(request.pattern(), player);
        with = request.op() == EditOp.DELETE || request.op() == EditOp.DRAIN
                ? Blocks.AIR.defaultBlockState()
                : fill != null ? fill.states().getFirst() : Block.stateById(request.state());
        palette = request.op() == EditOp.PALETTE ? request.palette().blocks()
                : request.op() == EditOp.FAMILY ? Palette.family(request.from(), BuiltInRegistries.BLOCK.getKey(with.getBlock()))
                : Map.of();
        replaced = palette.isEmpty() ? null : new Voxels();
        interior = request.op() == EditOp.HOLLOW || request.op() == EditOp.HOLES
                ? new SelectionInterior(region, level, request.op() == EditOp.HOLES) : null;
        images = symmetry.images();
        // The other sides may come back to blocks already changed
        record = new EditRecord(symmetry.on() || request.op() == EditOp.GRAVITY);
        // Removing goes from the top, so nothing is left hanging for the next tick; placing from the ground up
        slices = new Slices(box, topDown());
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
        if (!cancelled && matched == null && !gathered) takeEntities();
        while (!cancelled && interior != null && !interior.ready() && spent < budget && System.nanoTime() < deadline) {
            spent += interior.work();
        }
        boolean prepared = matched == null && (interior == null || interior.ready());
        while (!cancelled && prepared && nextSlice < slices.count() && spent < budget && System.nanoTime() < deadline) {
            spent += slice(slices.get(nextSlice++), pos);
        }
        while (!cancelled && prepared && nextSlice >= slices.count() && shaping < record.size() && spent < budget
                && System.nanoTime() < deadline) {
            for (int end = Math.min(record.size(), shaping + 256); shaping < end; shaping++) spent += join(shaping, pos);
        }
        boolean finished = cancelled || prepared && nextSlice >= slices.count() && shaping >= record.size();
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
            gathered = true;
        } else {
            region = narrowed;
            box = narrowed.box();
            slices = new Slices(box, topDown());
        }
        return 1;
    }

    /**
     * Delete takes the frames, paintings and armour stands of the blocks it deletes, as Copy takes them, before
     * any block goes: a frame left on a deleted wall would fall off and drop. With a mask those are the
     * pictures on matching blocks and the stands in them. The other sides of a symmetry keep theirs.
     */
    private void takeEntities() {
        gathered = true;
        if (request.op() != EditOp.DELETE) return;
        for (Entity e : EditorEntities.inside(level, region)) {
            if (!EditorEntities.mayTake(player, level, e)) {
                skipped++;
                continue;
            }
            mark(Items.ITEM_FRAME);
            entities.take(e);
        }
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
                if (request.op() == EditOp.HOLLOW && !interior.hollow(pos)
                        || request.op() == EditOp.HOLES && !interior.hole(pos)) continue;
                if (request.op() == EditOp.GRAVITY) {
                    settle(pos.immutable(), pos.immutable(), null);
                    for (Symmetry.Image image : images) settle(image.at(pos), pos.immutable(), image);
                    continue;
                }
                BlockState target = target(pick(pos), old, pos);
                if (target != null) change(pos, old, target, null);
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
            BlockState target = target(image.turn(put), old, pos);
            if (target != null) change(pos, old, target, image);
        }
    }

    /** The same block dry, or nothing where it cannot be; null when it holds no fluid. */
    private static @Nullable BlockState drained(BlockState old) {
        if (old.getFluidState().isEmpty()) return null;
        return old.hasProperty(BlockStateProperties.WATERLOGGED) && old.getValue(BlockStateProperties.WATERLOGGED)
                ? old.setValue(BlockStateProperties.WATERLOGGED, false) : Blocks.AIR.defaultBlockState();
    }

    private BlockState pick(BlockPos pos) {
        if (fill != null) return fill.pick(asked, pos.getX(), pos.getY(), pos.getZ());
        return request.mix().isEmpty() ? with
                : Block.stateById(request.mix().pickIn(asked, pos.getX(), pos.getY(), pos.getZ()));
    }

    /** What belongs where {@code old} is when {@code put} is what is put down, or null to leave it. */
    private @Nullable BlockState target(BlockState put, BlockState old, BlockPos pos) {
        if (replaced != null && replaced.contains(pos)) return null;
        BlockState target = switch (request.op()) {
            case DELETE -> with;
            case DRAIN -> drained(old);
            case FILL -> !request.airOnly() || old.canBeReplaced() ? put : null;
            case REPLACE -> !old.is(from) ? null
                    : request.keepShape() ? put.getBlock().withPropertiesOf(old) : put;
            case PALETTE, FAMILY -> palette.containsKey(old.getBlock())
                    ? palette.get(old.getBlock()).withPropertiesOf(old) : null;
            case WATER -> old.hasProperty(BlockStateProperties.WATERLOGGED)
                    ? old.getBlock() instanceof LiquidBlockContainer container
                        && container.canPlaceLiquid(player, level, pos, old, Fluids.WATER)
                        ? old.setValue(BlockStateProperties.WATERLOGGED, true) : null
                    : old.canBeReplaced() ? Blocks.WATER.defaultBlockState() : null;
            case LAVA -> old.canBeReplaced() ? Blocks.LAVA.defaultBlockState() : null;
            case HOLLOW -> old.isSolid() ? Blocks.AIR.defaultBlockState() : null;
            case HOLES -> old.isAir() ? put : null;
            case SNOW -> old.isAir() && Blocks.SNOW.defaultBlockState().canSurvive(level, pos)
                    ? Blocks.SNOW.defaultBlockState() : null;
            case GRAVITY -> null;
        };
        return target == old ? null : target;
    }

    private boolean topDown() {
        return request.op() != EditOp.GRAVITY && request.op() != EditOp.SNOW && with.isAir();
    }

    /** Settle inside a contiguous selected column; never spawn entities that would escape undo. */
    private void settle(BlockPos at, BlockPos source, @Nullable Symmetry.Image image) {
        if (!level.hasChunkAt(at)) { skipped++; return; }
        BlockState old = level.getBlockState(at);
        if (!(old.getBlock() instanceof FallingBlock) || old.hasBlockEntity()) return;
        BlockPos dest = at;
        BlockPos selected = source;
        while (region.contains(selected.below())) {
            BlockPos below = image == null ? selected.below() : image.at(selected.below());
            if (!FallingBlock.isFree(level.getBlockState(below))) break;
            selected = selected.below();
            dest = below;
        }
        if (dest.equals(at)) return;
        if (!EditorServer.mayChange(player, level, at, old, Blocks.AIR.defaultBlockState())
                || !EditorServer.mayChange(player, level, dest, level.getBlockState(dest), old)) {
            skipped++;
            return;
        }
        set(at, old, Blocks.AIR.defaultBlockState());
        set(dest, level.getBlockState(dest), old);
    }

    private void change(BlockPos.MutableBlockPos pos, BlockState old, BlockState target, @Nullable Symmetry.Image image) {
        BlockPos at = pos.immutable();
        // The other half of a door or bed goes too, even outside the box, and is undone with it
        boolean replacing = request.op() == EditOp.REPLACE || request.op() == EditOp.PALETTE || request.op() == EditOp.FAMILY;
        boolean bounded = request.op().ordinal() >= EditOp.PALETTE.ordinal();
        BlockPos otherPos = target.is(old.getBlock()) ? null : Clip.partner(at, old);
        BlockState other = otherPos != null && !contains(otherPos, image) ? level.getBlockState(otherPos) : null;
        if (other != null && !other.is(old.getBlock())) other = null;
        // New operations stay inside the selected shape, including both halves of a door.
        if (bounded && other != null) return;
        BlockState otherTarget = null;
        if (other != null) {
            // Swapping one door for another keeps the door whole; anything else takes the half away
            otherTarget = replacing && EditRequest.isTwoBlocks(target)
                    ? target(pick(otherPos), other, otherPos) : Blocks.AIR.defaultBlockState();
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

    private boolean contains(BlockPos pos, @Nullable Symmetry.Image image) {
        if (image == null) return region.contains(pos);
        int dx = 2 * pos.getX() + 1 - image.x2(), dz = 2 * pos.getZ() + 1 - image.z2();
        for (int i = 0; i < image.turned().turns(); i++) {
            int was = dx; dx = dz; dz = -was;
        }
        if (image.turned().mirrored()) dx = -dx;
        return region.contains(Math.floorDiv(image.x2() + dx - 1, 2), pos.getY(),
                Math.floorDiv(image.z2() + dz - 1, 2));
    }

    private void set(BlockPos pos, BlockState old, BlockState target) {
        CompoundTag data = old.hasBlockEntity() ? QuietBlocks.save(level, pos) : null;
        var entity = data == null ? null : level.getBlockEntity(pos);
        boolean keepData = target.is(old.getBlock()) || entity != null
                && (request.op() == EditOp.PALETTE || request.op() == EditOp.FAMILY) && entity.getType().isValid(target)
                // A command keeps its block only for who may edit it: a swap can make it run every tick
                && (!(target.getBlock() instanceof GameMasterBlock) || player.canUseGameMasterBlocks());
        mark(icon(old));
        record.add(pos, Block.getId(old), Block.getId(target), data);
        if (replaced != null) replaced.add(pos.getX(), pos.getY(), pos.getZ());
        // Waterlogged containers and family-swapped signs keep their contents.
        QuietBlocks.put(level, pos, target, keepData ? data : null);
    }

    /** Gives the edit its place in the history before its first change. */
    private void mark(Item icon) {
        if (recorded) return;
        recorded = true;
        UndoManager.recordEdit(player, level.dimension(), new EditReversal(record, entities, icon, kind()));
    }

    /** Lets a placed fence, wall, pane or stair join what is around it. @return what that cost */
    private int join(int i, BlockPos.MutableBlockPos pos) {
        if (request.op() == EditOp.PALETTE || request.op() == EditOp.FAMILY) return 0;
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
        if (request.op() == EditOp.WATER) return Items.WATER_BUCKET;
        if (request.op() == EditOp.LAVA) return Items.LAVA_BUCKET;
        return (with.isAir() ? firstOld : with).getBlock().asItem();
    }

    private UndoManager.Summary.Kind kind() {
        if (request.op() == EditOp.PALETTE || request.op() == EditOp.GRAVITY) return UndoManager.Summary.Kind.CHANGED;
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
