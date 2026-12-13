package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.editor.Symmetry;
import io.github.watdafawx.shapewright.editor.path.PathPlan;
import io.github.watdafawx.shapewright.network.EditorStatusS2CPacket;
import io.github.watdafawx.shapewright.network.HudMessageS2CPacket;
import io.github.watdafawx.shapewright.utilities.QuietBlocks;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;
import java.util.Locale;

/** Puts down a list of blocks worked out beforehand (a path), then lets fences and the like join. One undo step. */
final class PlanJob implements EditJob {

    private static final int REPORT_EVERY = 4;

    private final ServerPlayer player;
    private final ServerLevel level;
    private final LongArrayList positions = new LongArrayList();
    private final IntArrayList states = new IntArrayList();
    private final Runnable done;
    private final EditRecord record = new EditRecord(true);
    private final List<Symmetry.Image> images;
    private final boolean keepStairShapes;

    private int next, joining, skipped, ticks;
    private boolean recorded, cancelled, finished;

    PlanJob(ServerPlayer player, ServerLevel level, PathPlan.Plan plan, Symmetry symmetry, boolean keepStairShapes,
            Runnable done) {
        this.images = symmetry.images();
        this.keepStairShapes = keepStairShapes;
        this.player = player;
        this.level = level;
        this.done = done;
        for (Long2IntMap.Entry entry : plan.blocks().long2IntEntrySet()) {
            positions.add(entry.getLongKey());
            states.add(entry.getIntValue());
        }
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
    public void dropped() {
        cancelled = true;
        finish();
    }

    @Override
    public boolean work(int budget, long deadline) {
        if (finished) return true;
        // Claim checks ask about the player's own dimension
        if (player.serverLevel() != level) cancelled = true;
        int spent = 0;
        while (!cancelled && next < positions.size() && spent < budget && ((spent & 63) != 63 || System.nanoTime() < deadline)) {
            set(BlockPos.of(positions.getLong(next)), Block.stateById(states.getInt(next)));
            next++;
            spent++;
        }
        while (!cancelled && next >= positions.size() && joining < positions.size() && spent < budget
                && ((spent & 63) != 63 || System.nanoTime() < deadline)) {
            join(BlockPos.of(positions.getLong(joining++)));
            spent++;
        }
        boolean complete = cancelled || joining >= positions.size();
        if (complete) finish();
        else if (ticks++ % REPORT_EVERY == 0) {
            EditorStatusS2CPacket.send(player, Component.translatable("shapewright.editor.working", number(record.size())),
                    HudMessageS2CPacket.Tone.PLAIN, next + joining, 2L * positions.size());
        }
        return complete;
    }

    /** Changes a block, and its like on the other sides. */
    private void set(BlockPos pos, BlockState target) {
        setOne(pos, target);
        for (Symmetry.Image image : images) {
            BlockPos at = image.at(pos);
            if (level.hasChunkAt(at)) setOne(at, image.turn(target));
            else skipped++;
        }
    }

    private void setOne(BlockPos pos, BlockState target) {
        BlockState old = level.getBlockState(pos);
        if (old == target) return;
        if (!EditorServer.mayChange(player, level, pos, old, target)) {
            skipped++;
            return;
        }
        CompoundTag data = old.hasBlockEntity() ? QuietBlocks.save(level, pos) : null;
        if (!recorded) {
            recorded = true;
            UndoManager.recordEdit(player, level.dimension(), new EditReversal(record,
                    (target.isAir() ? old : target).getBlock().asItem(), UndoManager.Summary.Kind.CHANGED));
        }
        record.add(pos, Block.getId(old), Block.getId(target), data);
        QuietBlocks.put(level, pos, target, null);
    }

    /** Lets a placed fence, wall, pane or stair join what is around it. */
    private void join(BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        Block block = state.getBlock();
        if (!(block instanceof FenceBlock || block instanceof WallBlock || block instanceof IronBarsBlock
                || !keepStairShapes && block instanceof StairBlock)) return;
        BlockState joined = Block.updateFromNeighbourShapes(state, level, pos);
        if (joined != state && joined.is(block)) set(pos, joined);
    }

    private static String number(long n) {
        return String.format(Locale.ROOT, "%,d", n);
    }

    private void finish() {
        if (finished) return;
        finished = true;
        done.run();
        String key = cancelled ? "shapewright.editor.stopped" : "shapewright.editor.done";
        Component message = skipped == 0 ? Component.translatable(key, number(record.size()))
                : Component.translatable(key + "_skipped", number(record.size()), number(skipped));
        EditorStatusS2CPacket.send(player, message,
                skipped == 0 ? HudMessageS2CPacket.Tone.GOOD : HudMessageS2CPacket.Tone.BAD, 0, 0);
    }
}
