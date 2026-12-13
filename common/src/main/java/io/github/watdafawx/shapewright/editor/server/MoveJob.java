package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.clipboard.Clip;
import io.github.watdafawx.shapewright.editor.EditorClip;
import io.github.watdafawx.shapewright.editor.MoveRequest;
import io.github.watdafawx.shapewright.editor.Region;
import io.github.watdafawx.shapewright.editor.Symmetry;
import io.github.watdafawx.shapewright.network.EditorStatusS2CPacket;
import io.github.watdafawx.shapewright.network.HudMessageS2CPacket;
import io.github.watdafawx.shapewright.utilities.QuietBlocks;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;
import java.util.Locale;

/**
 * Moves or copies a selection, or pastes one copied earlier: first everything is read, then the originals
 * are taken away, then the blocks are put down, so the two places may overlap. One undo step.
 */
final class MoveJob implements EditJob {

    private static final int REPORT_EVERY = 4;

    private enum Stage { READ, REMOVE, PLACE, JOIN }

    private final ServerPlayer player;
    private final ServerLevel level;
    /** Null when pasting: then what goes where is known from the start. */
    private final MoveRequest move;
    private final Runnable done;
    private final EditRecord record = new EditRecord(true);
    private final List<Symmetry.Image> images;

    /** The selected positions, plus the other halves of doors and beds cut by the selection. */
    private final LongArrayList positions = new LongArrayList();
    private final LongOpenHashSet listed = new LongOpenHashSet();
    /** What was read: where from, where to, and as what. */
    private final LongArrayList from = new LongArrayList(), to = new LongArrayList();
    private final IntArrayList states = new IntArrayList();
    private final Int2ObjectOpenHashMap<CompoundTag> data = new Int2ObjectOpenHashMap<>();

    private Stage stage = Stage.READ;
    private int next;
    private int skipped, moved, ticks;
    private boolean recorded, cancelled, finished;

    MoveJob(ServerPlayer player, ServerLevel level, MoveRequest move, Region selection, Symmetry symmetry,
            Runnable done) {
        this.images = symmetry.images();
        this.player = player;
        this.level = level;
        this.move = move;
        this.done = done;
        selection.forEach((x, y, z) -> {
            long key = BlockPos.asLong(x, y, z);
            positions.add(key);
            listed.add(key);
        });
    }

    /** Pastes a copy: nothing to read or take away, only to put down. */
    MoveJob(ServerPlayer player, ServerLevel level, Copied copied, BlockPos at, Clip.Transform transform, boolean air,
            Symmetry symmetry, Runnable done) {
        this.images = symmetry.images();
        this.player = player;
        this.level = level;
        this.move = null;
        this.done = done;
        EditorClip clip = copied.clip();
        for (int i = 0; i < clip.positions().size(); i++) {
            BlockState state = Block.stateById(clip.states().getInt(i));
            if (state.isAir() && !air) continue;
            BlockPos lands = clip.placed(i, transform, at);
            if (level.isOutsideBuildHeight(lands) || !level.getWorldBorder().isWithinBounds(lands) || !level.hasChunkAt(lands)) {
                skipped++;
                continue;
            }
            CompoundTag held = copied.data().get(i);
            if (held != null) data.put(to.size(), held.copy());
            from.add(lands.asLong());
            to.add(lands.asLong());
            states.add(Block.getId(transform.apply(state)));
        }
        stage = Stage.PLACE;
    }

    /** What the server keeps of a copy: the blocks, and by the same index what the chests among them hold. */
    record Copied(EditorClip clip, Int2ObjectOpenHashMap<CompoundTag> data) {}

    @Override
    public boolean recorded() {
        return recorded;
    }

    @Override
    public void cancel() {
        cancelled = true;
    }

    @Override
    public void dropped() {
        cancelled = true;
        finish();
    }

    @Override
    public boolean work(int budget, long deadline) {
        if (finished) return true;
        // Claim checks ask about the player's own dimension. Only while reading: once blocks are lifted they
        // must be put down again, wherever the player has gone
        if (stage == Stage.READ && player.serverLevel() != level) cancelled = true;
        int spent = 0;
        while (!cancelled && spent < budget && ((spent & 63) != 63 || System.nanoTime() < deadline)) {
            if (next >= (stage == Stage.READ ? positions.size() : from.size())) {
                if (stage == Stage.JOIN) break;
                stage = Stage.values()[stage.ordinal() + 1];
                next = 0;
                continue;
            }
            step(next++);
            spent++;
        }
        boolean complete = cancelled || stage == Stage.JOIN && next >= from.size();
        if (complete) finish();
        else if (ticks++ % REPORT_EVERY == 0) {
            long all = Math.max(1, Math.max(positions.size(), from.size()));
            EditorStatusS2CPacket.send(player, Component.translatable("shapewright.editor.working", number(record.size())),
                    HudMessageS2CPacket.Tone.PLAIN, stage.ordinal() * all + next, 4 * all);
        }
        return complete;
    }

    private void step(int i) {
        switch (stage) {
            case READ -> read(i);
            case REMOVE -> {
                if (move != null && !move.copy()) set(BlockPos.of(from.getLong(i)), Blocks.AIR.defaultBlockState(), null);
            }
            case PLACE -> {
                BlockPos at = BlockPos.of(to.getLong(i));
                BlockState target = Block.stateById(states.getInt(i));
                // A move asks while reading; a paste has read nothing
                if (move == null && !EditorServer.mayChange(player, level, at, level.getBlockState(at), target)) {
                    skipped++;
                    break;
                }
                set(at, target, data.get(i));
                moved++;
            }
            case JOIN -> join(BlockPos.of(to.getLong(i)));
        }
    }

    private void read(int i) {
        BlockPos pos = BlockPos.of(positions.getLong(i));
        BlockState state = level.getBlockState(pos);
        if (state.isAir() && !move.air()) return;
        BlockPos partner = EditorClip.otherHalf(pos, state);
        // The other half comes along, even from outside the selection
        if (partner != null && level.getBlockState(partner).is(state.getBlock()) && listed.add(partner.asLong())) {
            positions.add(partner.asLong());
        }
        BlockState turned = move.transform().apply(state);
        // Both ends must be allowed, or a block would be lost or doubled
        if (!move.copy() && !EditorServer.mayChange(player, level, pos, state, Blocks.AIR.defaultBlockState())) {
            skipped++;
            return;
        }
        // A copy takes the contents only of what may be broken: a claim's chest is not for duplicating
        CompoundTag held = state.hasBlockEntity()
                && (!move.copy() || EditorServer.mayChange(player, level, pos, state, Blocks.AIR.defaultBlockState()))
                ? QuietBlocks.save(level, pos) : null;
        BlockPos first = move.moved(pos.getX(), pos.getY(), pos.getZ());
        for (int copy = 0; copy < move.copies(); copy++) {
            BlockPos at = move.further(first, copy);
            if (level.isOutsideBuildHeight(at) || !level.getWorldBorder().isWithinBounds(at) || !level.hasChunkAt(at)
                    || !EditorServer.mayChange(player, level, at, level.getBlockState(at), turned)) {
                skipped++;
                continue;
            }
            if (held != null) data.put(from.size(), held);
            from.add(pos.asLong());
            to.add(at.asLong());
            states.add(Block.getId(turned));
        }
    }

    /** Changes a block, and its like on the other sides. */
    private void set(BlockPos pos, BlockState target, CompoundTag contents) {
        setOne(pos, target, contents);
        for (Symmetry.Image image : images) {
            BlockPos at = image.at(pos);
            BlockState turned = image.turn(target);
            if (!level.hasChunkAt(at) || !EditorServer.mayChange(player, level, at, level.getBlockState(at), turned)) {
                skipped++;
                continue;
            }
            setOne(at, turned, null); // never what is in a chest: that would be making more of it
        }
    }

    private void setOne(BlockPos pos, BlockState target, CompoundTag contents) {
        BlockState old = level.getBlockState(pos);
        if (old == target && contents == null) return;
        CompoundTag before = old.hasBlockEntity() ? QuietBlocks.save(level, pos) : null;
        if (!recorded) {
            recorded = true;
            BlockState shown = target.isAir() ? old : target;
            UndoManager.recordEdit(player, level.dimension(),
                    new EditReversal(record, shown.getBlock().asItem(), UndoManager.Summary.Kind.CHANGED));
        }
        record.add(pos, Block.getId(old), Block.getId(target), before);
        QuietBlocks.put(level, pos, target, contents);
    }

    /** Lets a moved fence, wall, pane or stair join what is around it now. */
    private void join(BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        Block block = state.getBlock();
        if (!(block instanceof FenceBlock || block instanceof WallBlock || block instanceof IronBarsBlock
                || block instanceof StairBlock)) return;
        BlockState joined = Block.updateFromNeighbourShapes(state, level, pos);
        if (joined != state && joined.is(block)) set(pos, joined, null);
    }

    private static String number(long n) {
        return String.format(Locale.ROOT, "%,d", n);
    }

    private void finish() {
        if (finished) return;
        finished = true;
        done.run();
        String key = cancelled ? "shapewright.editor.stopped" : move == null ? "shapewright.editor.pasted"
                : move.copy() ? "shapewright.editor.copied" : "shapewright.editor.moved";
        Component message = skipped == 0 ? Component.translatable(key, number(moved))
                : Component.translatable(key + "_skipped", number(moved), number(skipped));
        // What the edit ran to, so the client counts it as ended
        EditorStatusS2CPacket.send(player, message,
                skipped == 0 ? HudMessageS2CPacket.Tone.GOOD : HudMessageS2CPacket.Tone.BAD, 0, 0);
    }
}
