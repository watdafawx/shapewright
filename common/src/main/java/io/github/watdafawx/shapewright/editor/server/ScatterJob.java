package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.clipboard.Clip;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.editor.EditorClip;
import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.Scatter;
import io.github.watdafawx.shapewright.editor.Symmetry;
import io.github.watdafawx.shapewright.editor.brush.Stroke;
import io.github.watdafawx.shapewright.editor.brush.Terrain;
import io.github.watdafawx.shapewright.network.EditorScatterC2SPacket;
import io.github.watdafawx.shapewright.network.EditorStatusS2CPacket;
import io.github.watdafawx.shapewright.network.HudMessageS2CPacket;
import io.github.watdafawx.shapewright.utilities.QuietBlocks;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One stroke of the scatter brush, applied while it is drawn: the columns the brush passes over are tried in a
 * random order, and a copy stands on each where one fits. A copy goes down whole or not at all, only into air
 * and plants, so nothing is ever cut into; what is in the copied chests is not copied. One undo step.
 */
final class ScatterJob implements BrushJob {

    private static final int QUIET_TICKS = 100;
    private static final int REPORT_EVERY = 5;

    /** The clip turned one way, with the states turned along. */
    private record Variant(Scatter.Shape shape, int[] states) {}

    /** A copy about to go down on one side of the symmetry. */
    private record Part(Scatter.Rect rect, LongArrayList positions, IntArrayList states) {}

    private final ServerPlayer player;
    private final ServerLevel level;
    private final EditorScatterC2SPacket settings;
    private final EditorClip clip;
    private final ScatterSpots spots;
    private final List<Symmetry.Image> images;
    private final Runnable done;
    private final EditRecord record = new EditRecord(true);
    private final long seed;

    private final Variant[] variants = new Variant[8];
    private final LongArrayFIFOQueue dabs = new LongArrayFIFOQueue();
    /** Columns still to try, and those already taken up. */
    private final LongArrayFIFOQueue candidates = new LongArrayFIFOQueue();
    private final LongOpenHashSet tried = new LongOpenHashSet();
    /** Ground heights as first seen, so that the copies put down do not change the answers. */
    private final Mask.Heights heights = new Mask.Heights(this::readGround);
    private final Mask.World world = new Mask.World() {
        @Override
        public BlockState state(int x, int y, int z) {
            if (level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) return Blocks.AIR.defaultBlockState();
            return level.getBlockState(new BlockPos(x, y, z));
        }

        @Override
        public int ground(int x, int z) {
            return heights.ground(x, z);
        }
    };
    /** The blocks of the copy being put down. */
    private final LongArrayList writes = new LongArrayList();
    private final IntArrayList writeStates = new IntArrayList();
    private int written;

    private boolean ended, cancelled, recorded, finished, limited;
    private int copies, claimed, quiet, ticks, reported;

    ScatterJob(ServerPlayer player, ServerLevel level, EditorScatterC2SPacket settings, EditorClip clip, ScatterSpots spots,
               Symmetry symmetry, Runnable done) {
        this.player = player;
        this.level = level;
        this.settings = settings;
        this.clip = clip;
        this.spots = spots;
        this.images = symmetry.images();
        this.done = done;
        seed = level.getRandom().nextLong();
    }

    @Override
    public int id() {
        return settings.id();
    }

    @Override
    public void dab(long dab) {
        dabs.enqueue(dab);
    }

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
            if (written < writes.size()) {
                write(written++);
                spent++;
            } else if (!candidates.isEmpty()) {
                spent += attempt(candidates.dequeueLong());
            } else if (!dabs.isEmpty()) {
                spent += reach(BlockPos.of(dabs.dequeueLong()));
            } else {
                break;
            }
        }
        boolean idle = written >= writes.size() && candidates.isEmpty() && dabs.isEmpty();
        if (idle && !ended && ++quiet > QUIET_TICKS) ended = true;
        if (cancelled || ended && idle) {
            finish();
            return true;
        }
        if (++ticks % REPORT_EVERY == 0 && record.size() != reported) {
            reported = record.size();
            status(Component.translatable("shapewright.editor.working", number(record.size())), HudMessageS2CPacket.Tone.PLAIN);
        }
        return false;
    }

    /** Takes up the columns under a dab that have not been tried. @return what that cost */
    private int reach(BlockPos at) {
        int radius = settings.radius();
        double reach = radius + 0.5;
        LongArrayList fresh = new LongArrayList();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > reach * reach) continue;
                long column = Stroke.column(at.getX() + dx, at.getZ() + dz);
                if (tried.add(column)) fresh.add(column);
            }
        }
        // A random order, or copies would line up from one side of the brush
        fresh.sort((a, b) -> Long.compare(Scatter.hash(seed, Stroke.x(a), Stroke.z(a)),
                Scatter.hash(seed, Stroke.x(b), Stroke.z(b))));
        for (long column : fresh) candidates.enqueue(column);
        return fresh.size() / 8 + 1;
    }

    private Variant variant(int turns, boolean mirrored) {
        int i = turns + (mirrored ? 4 : 0);
        if (variants[i] == null) {
            Clip.Transform transform = new Clip.Transform(turns, mirrored, false);
            Scatter.Shape shape = Scatter.shape(clip, id -> !Block.stateById(id).isAir(), transform);
            int[] states = new int[shape.blocks().size()];
            for (int b = 0; b < states.length; b++) {
                states[b] = Block.getId(transform.apply(Block.stateById(clip.states().getInt(shape.entries().getInt(b)))));
            }
            variants[i] = new Variant(shape, states);
        }
        return variants[i];
    }

    /** Stands a copy with its middle on a column, if it fits there. @return what looking cost */
    private int attempt(long column) {
        if (limited) return 1;
        int x = Stroke.x(column), z = Stroke.z(column);
        // Not the bits the columns are ordered by, or the first ones tried would all be turned alike
        long hash = Scatter.hash(~seed, x, z);
        Variant variant = variant(settings.turn() ? (int) (hash & 3) : 0, settings.mirror() && (hash & 4) != 0);
        Vec3i size = variant.shape.size();
        int x0 = x - size.getX() / 2, z0 = z - size.getZ() / 2;
        Scatter.Rect rect = new Scatter.Rect(x0, z0, x0 + size.getX() - 1, z0 + size.getZ() - 1);
        if (outside(rect)) return 1;

        // The other sides of the symmetry: all go down, or none
        List<Scatter.Rect> rects = new ArrayList<>(List.of(rect));
        for (Symmetry.Image image : images) {
            BlockPos a = image.at(new BlockPos(rect.x0(), 0, rect.z0())), b = image.at(new BlockPos(rect.x1(), 0, rect.z1()));
            rects.add(new Scatter.Rect(Math.min(a.getX(), b.getX()), Math.min(a.getZ(), b.getZ()),
                    Math.max(a.getX(), b.getX()), Math.max(a.getZ(), b.getZ())));
        }
        for (int i = 0; i < rects.size(); i++) {
            if (!spots.free(level, rects.get(i), settings.spacing())) return 2;
            for (int other = 0; other < i; other++) {
                if (rects.get(i).tooClose(rects.get(other), settings.spacing())) return 2;
            }
        }

        // It stands on the lowest ground under its bottom layer
        int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE, cost = 2;
        for (BlockPos block : variant.shape.blocks()) {
            if (block.getY() != 0) continue;
            int bx = x0 + block.getX(), bz = z0 + block.getZ();
            int ground = heights.ground(bx, bz);
            cost++;
            if (ground == Stroke.NONE || !settings.mask().isEmpty() && !settings.mask().test(world, bx, ground, bz)) {
                return cost;
            }
            low = Math.min(low, ground);
            high = Math.max(high, ground);
            if (high - low > Scatter.MAX_STEP) return cost;
        }
        int y = low + 1;
        if (y + size.getY() > level.getMaxBuildHeight()) return cost;

        List<Part> parts = new ArrayList<>(rects.size());
        int blocks = 0, buried = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int side = 0; side < rects.size(); side++) {
            Part part = new Part(rects.get(side), new LongArrayList(), new IntArrayList());
            Symmetry.Image image = side == 0 ? null : images.get(side - 1);
            for (int i = 0; i < variant.states.length; i++) {
                BlockPos block = variant.shape.blocks().get(i);
                pos.set(x0 + block.getX(), y + block.getY(), z0 + block.getZ());
                BlockState state = Block.stateById(variant.states[i]);
                if (image != null) {
                    pos.set(image.at(pos.immutable()));
                    state = image.turn(state);
                }
                cost++;
                blocks++;
                if (level.isOutsideBuildHeight(pos) || !level.getWorldBorder().isWithinBounds(pos)
                        || level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) return cost;
                BlockState old = level.getBlockState(pos);
                if (open(old)) {
                    if (!EditorServer.mayChange(player, level, pos.immutable(), old, state)) {
                        claimed++;
                        return cost;
                    }
                    part.positions.add(pos.asLong());
                    part.states.add(Block.getId(state));
                } else if (Terrain.isNatural(old) && pos.getY() <= heights.ground(pos.getX(), pos.getZ())) {
                    buried++; // a hillside stays, and that part of the copy is left out
                } else {
                    return cost;
                }
            }
            parts.add(part);
        }
        // Mostly inside the hill is no copy to speak of
        if (buried * 4 > blocks) return cost;
        int total = blocks - buried;
        if (record.size() + (long) total > ServerConfig.INSTANCE.editorMaxBlocks) {
            limited = true;
            return cost;
        }

        writes.clear();
        writeStates.clear();
        written = 0;
        for (Part part : parts) {
            if (part.positions.isEmpty()) continue;
            writes.addAll(part.positions);
            writeStates.addAll(part.states);
            spots.add(level, part.rect, BlockPos.of(part.positions.getLong(0)),
                    Block.stateById(part.states.getInt(0)).getBlock());
            copies++;
        }
        return cost;
    }

    private static boolean open(BlockState state) {
        return state.isAir() || state.getFluidState().isEmpty() && Terrain.isPlant(state);
    }

    private boolean outside(Scatter.Rect rect) {
        var box = settings.within();
        return box != null && (rect.x0() < box.min().getX() || rect.x1() > box.max().getX()
                || rect.z0() < box.min().getZ() || rect.z1() > box.max().getZ());
    }

    private int readGround(int x, int z) {
        if (level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) return Stroke.NONE;
        return Terrain.ground(level, x, z, level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1, settings.naturalOnly());
    }

    private void write(int i) {
        BlockPos pos = BlockPos.of(writes.getLong(i));
        BlockState old = level.getBlockState(pos);
        BlockState target = Block.stateById(writeStates.getInt(i));
        if (old == target || !open(old)) return;
        set(pos, old, target);
        // Half a tall flower would be left hanging
        BlockPos other = EditorClip.otherHalf(pos, old);
        if (other == null) return;
        BlockState half = level.getBlockState(other);
        if (half.is(old.getBlock()) && !half.is(target.getBlock()) && open(half)
                && EditorServer.mayChange(player, level, other, half, Blocks.AIR.defaultBlockState())) {
            set(other, half, Blocks.AIR.defaultBlockState());
        }
    }

    private void set(BlockPos pos, BlockState old, BlockState target) {
        CompoundTag before = old.hasBlockEntity() ? QuietBlocks.save(level, pos) : null;
        if (!recorded) {
            recorded = true;
            UndoManager.recordEdit(player, level.dimension(), new EditReversal(record,
                    (target.isAir() ? old : target).getBlock().asItem(), UndoManager.Summary.Kind.CHANGED));
        }
        record.add(pos, Block.getId(old), Block.getId(target), before);
        // No contents: a copied chest arrives empty
        QuietBlocks.put(level, pos, target, null);
    }

    private void finish() {
        if (finished) return;
        finished = true;
        done.run();
        Component message;
        boolean good = false;
        if (cancelled) {
            message = Component.translatable("shapewright.editor.stopped", number(record.size()));
        } else if (limited) {
            message = Component.translatable("shapewright.editor.scatter_limit", number(copies));
        } else if (claimed > 0) {
            message = Component.translatable("shapewright.editor.scattered_skipped", number(copies), number(claimed));
        } else if (copies == 0) {
            message = Component.translatable("shapewright.editor.scatter_no_room");
        } else {
            message = Component.translatable("shapewright.editor.scattered", number(copies));
            good = true;
        }
        status(message, good ? HudMessageS2CPacket.Tone.GOOD : HudMessageS2CPacket.Tone.BAD);
    }

    private void status(Component message, HudMessageS2CPacket.Tone tone) {
        EditorStatusS2CPacket.send(player, message, tone, 0, 0);
    }

    private static String number(long value) {
        return String.format(Locale.ROOT, "%,d", value);
    }
}
