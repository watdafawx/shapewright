package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.editor.StepMaterial;
import io.github.watdafawx.shapewright.editor.SurfaceSteps;
import io.github.watdafawx.shapewright.editor.Symmetry;
import io.github.watdafawx.shapewright.editor.brush.BrushSettings;
import io.github.watdafawx.shapewright.editor.brush.BrushTool;
import io.github.watdafawx.shapewright.editor.brush.Stroke;
import io.github.watdafawx.shapewright.editor.brush.Terrain;
import io.github.watdafawx.shapewright.network.EditorStatusS2CPacket;
import io.github.watdafawx.shapewright.network.HudMessageS2CPacket;
import io.github.watdafawx.shapewright.utilities.QuietBlocks;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;

/**
 * One brush stroke, applied while it is being drawn. Dabs arrive from the client; each tick the columns
 * they changed are moved to their new height, and all of it is one undo step.
 */
final class StrokeJob implements BrushJob {

    /** A stroke the client went quiet on is ended after this many ticks. */
    private static final int QUIET_TICKS = 100;
    private static final int REPORT_EVERY = 5;

    /** What a column was before the stroke, and where its ground is now. */
    private static final class Column {
        BlockState top, sub;
        /** The highest block of water over the ground, or below the world when dry. */
        int water;
        int applied;
        boolean cleared, painted;
    }

    final int id;
    private final ServerPlayer player;
    private final ServerLevel level;
    private final BrushSettings settings;
    private final Stroke stroke;
    private final @Nullable StepMaterial stepMaterial;
    private final SurfaceSteps.HeightField stepField;
    private final Runnable done;
    private final EditRecord record = new EditRecord(true);
    private final List<Symmetry.Image> images;

    private final LongArrayFIFOQueue dabs = new LongArrayFIFOQueue();
    private final LongLinkedOpenHashSet pending = new LongLinkedOpenHashSet();
    private final Long2ObjectOpenHashMap<Column> columns = new Long2ObjectOpenHashMap<>();
    private int startX, startY, startZ;
    private boolean started, ended, cancelled, recorded, finished;
    private long skipped;
    private int quiet, ticks, reported;

    StrokeJob(ServerPlayer player, ServerLevel level, int id, BrushSettings settings, Symmetry symmetry, Runnable done) {
        this.images = symmetry.images();
        this.player = player;
        this.level = level;
        this.id = id;
        this.settings = settings;
        this.done = done;
        stroke = new Stroke(settings, new Stroke.Ground() {
            @Override
            public int height(int x, int z) {
                return ground(x, z);
            }

            @Override
            public BlockState state(int x, int y, int z) {
                int pre = record.original(BlockPos.asLong(x, y, z));
                if (pre >= 0) return Block.stateById(pre);
                if (level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) return Blocks.AIR.defaultBlockState();
                return level.getBlockState(new BlockPos(x, y, z));
            }
        });
        this.stepMaterial = settings.steps() ? StepMaterial.of(settings.stepMaterial()) : null;
        this.stepField = stroke.stepField(level.getMinBuildHeight(), level.getMaxBuildHeight() - 1);
    }

    @Override
    public int id() {
        return id;
    }

    @Override
    public void dab(long column) {
        dabs.enqueue(column);
    }

    /** The client is still drawing, even if it has nowhere new to say. */
    @Override
    public void heard() {
        quiet = 0;
    }

    @Override
    public void end() {
        ended = true;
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
        long spent = 0;
        while (!cancelled && spent < budget && System.nanoTime() < deadline) {
            if (!pending.isEmpty()) {
                spent += column(pending.removeFirstLong());
            } else if (!dabs.isEmpty()) {
                long dab = dabs.dequeueLong();
                if (!started) {
                    started = true;
                    startX = Stroke.x(dab);
                    startZ = Stroke.z(dab);
                    startY = Math.max(ground(startX, startZ), level.getMinBuildHeight());
                }
                stroke.dab(Stroke.x(dab), Stroke.z(dab), pending);
                spent += 16;
            } else {
                break;
            }
        }
        boolean idle = pending.isEmpty() && dabs.isEmpty();
        if (idle && !ended && ++quiet > QUIET_TICKS) ended = true;
        if (cancelled || ended && idle) {
            finish();
            return true;
        }
        if (++ticks % REPORT_EVERY == 0 && record.size() != reported) {
            reported = record.size();
            status("working", HudMessageS2CPacket.Tone.PLAIN);
        }
        return false;
    }

    private void finish() {
        if (finished) return;
        finished = true;
        done.run();
        String key = cancelled ? "stopped" : "done";
        status(skipped == 0 ? key : key + "_skipped",
                skipped == 0 ? HudMessageS2CPacket.Tone.GOOD : HudMessageS2CPacket.Tone.BAD);
    }

    private void status(String key, HudMessageS2CPacket.Tone tone) {
        EditorStatusS2CPacket.send(player, Component.translatable("shapewright.editor." + key,
                String.format(Locale.ROOT, "%,d", record.size()), String.format(Locale.ROOT, "%,d", skipped)), tone, 0, 0);
    }

    private int ground(int x, int z) {
        if (level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) return Stroke.NONE;
        return Terrain.ground(level, x, z, level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1, settings.naturalOnly());
    }

    private Column read(int x, int z, int original) {
        Column column = new Column();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        column.applied = original;
        column.top = level.getBlockState(pos.set(x, original, z));
        BlockState below = level.getBlockState(pos.set(x, original - 1, z));
        if (column.top.is(Blocks.GRASS_BLOCK) || column.top.is(Blocks.MYCELIUM) || column.top.is(Blocks.PODZOL)) {
            column.top = column.top.getBlock().defaultBlockState(); // without the snow it may have had on
            column.sub = below.isAir() || below.is(column.top.getBlock()) || Terrain.isVegetation(below)
                    ? Blocks.DIRT.defaultBlockState() : below;
        } else {
            column.sub = Terrain.isNatural(below) ? below : column.top;
        }
        column.water = level.getMinBuildHeight() - 1;
        for (int y = original + 1; y < level.getMaxBuildHeight(); y++) {
            BlockState state = level.getBlockState(pos.set(x, y, z));
            if (state.getFluidState().is(net.minecraft.tags.FluidTags.WATER)) column.water = y;
            else if (state.isAir() || !Terrain.isVegetation(state)) break;
        }
        return column;
    }

    /** Brings one column to where the stroke now wants it. @return what that cost */
    private int column(long key) {
        int x = Stroke.x(key), z = Stroke.z(key);
        int original = stroke.original(x, z);
        if (original == Stroke.NONE || level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) return 1;
        Column column = columns.get(key);
        if (column == null) columns.put(key, column = read(x, z, original));
        int before = record.size();

        if (settings.tool() == BrushTool.PAINT) {
            paint(x, z, original, column);
        } else if (stepMaterial != null) {
            SurfaceSteps.Step step = SurfaceSteps.step(stepField, x, z, stepMaterial.hasSlab(), stepMaterial.hasStairs());
            if (step != null) {
                int target = Math.clamp(step.y(), level.getMinBuildHeight(), level.getMaxBuildHeight() - 1);
                boolean flattening = stroke.weight(x, z) >= 0.5f;
                if (settings.clearPlants() && !column.cleared && (target != original || flattening)) {
                    clear(x, z, column);
                }
                BlockState surface = stepMaterial.state(step);
                if (target <= column.water && surface.hasProperty(BlockStateProperties.WATERLOGGED)) {
                    surface = surface.setValue(BlockStateProperties.WATERLOGGED, true);
                }
                moveStepped(x, z, column, target, surface);
            }
        } else {
            int target = Math.clamp(stroke.target(x, z), level.getMinBuildHeight(), level.getMaxBuildHeight() - 1);
            // Flattening takes the trees off level ground too; the other brushes only where they move it
            boolean flattening = settings.tool() == BrushTool.FLATTEN && stroke.weight(x, z) >= 0.5f;
            if (settings.clearPlants() && !column.cleared && (target != original || flattening)) {
                clear(x, z, column);
            }
            if (target != column.applied) move(x, z, column, target);
        }
        return record.size() - before + 4;
    }

    /** Takes plants and trees off a column. */
    private void clear(int x, int z, Column column) {
        column.cleared = true;
        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = top; y > column.applied; y--) {
            BlockState state = level.getBlockState(pos.set(x, y, z));
            if (Terrain.isVegetation(state)) set(pos, air(column, y));
        }
    }

    private BlockState air(Column column, int y) {
        return y <= column.water ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState();
    }

    private void move(int x, int z, Column column, int target) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int from = column.applied;
        boolean protect = settings.naturalOnly();
        if (target > from) {
            // Stop short of anything built that hangs over the ground
            int reach = from;
            while (reach < target && Terrain.isOpen(level.getBlockState(pos.set(x, reach + 1, z)), protect)) reach++;
            if (reach == from) return;
            for (int y = from; y <= reach; y++) set(pos.set(x, y, z), y == reach ? column.top : column.sub);
            column.applied = reach;
        } else {
            int reach = from;
            while (reach > target && Terrain.isOpen(level.getBlockState(pos.set(x, reach - 1, z)), protect)) reach--;
            if (reach == from) return;
            for (int y = from; y > reach; y--) set(pos.set(x, y, z), air(column, y));
            set(pos.set(x, reach, z), column.top);
            column.applied = reach;
        }
        // Grass and flowers that stood on the old ground would hang in the air or poke out of the new
        for (int y = Math.max(from, column.applied) + 1; y < level.getMaxBuildHeight(); y++) {
            BlockState state = level.getBlockState(pos.set(x, y, z));
            if (!Terrain.isPlant(state)) break;
            set(pos, air(column, y));
        }
    }

    /** Moves a column like {@link #move}, finishing the top block with the step piece (and updating it across dabs). */
    private void moveStepped(int x, int z, Column column, int target, BlockState surface) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int from = column.applied;
        boolean protect = settings.naturalOnly();
        if (target > from) {
            int reach = from;
            while (reach < target && isOpen(pos.set(x, reach + 1, z), protect)) reach++;
            if (reach == from) return;
            for (int y = from; y < reach; y++) set(pos.set(x, y, z), column.sub);
            set(pos.set(x, reach, z), reach == target ? surface : column.top);
            column.applied = reach;
        } else if (target < from) {
            int reach = from;
            while (reach > target && isOpen(pos.set(x, reach - 1, z), protect)) reach--;
            if (reach == from) return;
            for (int y = from; y > reach; y--) set(pos.set(x, y, z), air(column, y));
            set(pos.set(x, reach, z), reach == target ? surface : column.top);
            column.applied = reach;
        } else {
            set(pos.set(x, target, z), surface);
        }
        for (int y = Math.max(from, column.applied) + 1; y < level.getMaxBuildHeight(); y++) {
            BlockState state = level.getBlockState(pos.set(x, y, z));
            if (!Terrain.isPlant(state)) break;
            set(pos, air(column, y));
        }
    }

    private boolean isOpen(BlockPos pos, boolean protect) {
        if (record.original(pos.asLong()) >= 0) return true; // already placed by this stroke
        return Terrain.isOpen(level.getBlockState(pos), protect);
    }

    private void paint(int x, int z, int original, Column column) {
        float weight = stroke.weight(x, z);
        if (column.painted || settings.mix().isEmpty()) return;
        // A soft edge paints only some of the columns out there, always the same ones
        long hash = BlockPos.asLong(x, 0, z) * 0x9E3779B97F4A7C15L;
        if (weight < 1 && ((hash >>> 40) / (float) (1 << 24)) >= weight) return;
        column.painted = true;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int depth = 0; depth < settings.depth(); depth++) {
            int y = original - depth;
            BlockState old = level.getBlockState(pos.set(x, y, z));
            if (old.isAir() || !old.getFluidState().isEmpty() || settings.naturalOnly() && !Terrain.isNatural(old)) continue;
            if (!stroke.passes(x, y, z)) continue;
            // A gradient runs over eight patches of height, centred where the stroke began
            double up = Math.clamp(0.5 + (y - startY) / (settings.mix().scale() * 8.0), 0, 0.999999);
            set(pos, Block.stateById(settings.mix().pick(x, y, z, x - startX, z - startZ, up)));
        }
    }

    /** Changes a block, and its like on the other sides. */
    private void set(BlockPos at, BlockState target) {
        BlockPos source = at.immutable();
        setOne(source, target);
        for (Symmetry.Image image : images) {
            BlockPos there = image.at(source);
            if (level.getChunkSource().getChunkNow(there.getX() >> 4, there.getZ() >> 4) == null) {
                skipped++;
                continue;
            }
            // Should the brush get there too, it must still work from what the ground was before
            long key = Stroke.column(there.getX(), there.getZ());
            if (!columns.containsKey(key)) {
                int original = stroke.original(there.getX(), there.getZ());
                if (original != Stroke.NONE) columns.put(key, read(there.getX(), there.getZ(), original));
            }
            int pre = record.original(there.asLong());
            BlockState old = pre >= 0 ? Block.stateById(pre) : level.getBlockState(there);
            // What is built over there is left alone, as under the brush itself
            if (settings.naturalOnly() && !old.isAir() && !Terrain.isNatural(old) && !Terrain.isVegetation(old)
                    && old.getFluidState().isEmpty()) continue;
            setOne(there, image.turn(target));
        }
    }

    private void setOne(BlockPos at, BlockState target) {
        BlockState old = level.getBlockState(at);
        if (old == target) return;
        BlockPos pos = at.immutable();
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
}
