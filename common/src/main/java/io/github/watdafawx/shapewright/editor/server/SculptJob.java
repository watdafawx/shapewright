package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.Slices;
import io.github.watdafawx.shapewright.editor.Symmetry;
import io.github.watdafawx.shapewright.editor.brush.BrushSettings;
import io.github.watdafawx.shapewright.editor.brush.BrushTool;
import io.github.watdafawx.shapewright.editor.brush.Sculpt;
import io.github.watdafawx.shapewright.editor.brush.Terrain;
import io.github.watdafawx.shapewright.network.EditorStatusS2CPacket;
import io.github.watdafawx.shapewright.network.HudMessageS2CPacket;
import io.github.watdafawx.shapewright.palette.PalettePattern;
import io.github.watdafawx.shapewright.utilities.QuietBlocks;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * One 3D brush stroke (Sculpt Raise/Lower, Roughen, Melt). Every dab is processed in bounded slices across
 * ticks so even the largest radius stays within the per-tick budget, and the whole stroke is one undo step.
 */
final class SculptJob implements BrushJob {

    /** A stroke the client went quiet on is ended after this many ticks. */
    private static final int QUIET_TICKS = 100;
    private static final int REPORT_EVERY = 5;

    private static final int F_SOLID = 1;
    private static final int F_OPEN = 2;
    private static final int F_SEED_OUT = 4;
    private static final int F_SEED_IN = 8;
    private static final int F_EDITABLE = 16;

    private enum Phase {
        IDLE, SCAN, EDT_X, EDT_Y, EDT_Z, ROUGHEN_OUT, ROUGHEN_IN, ROUGHEN_CLEAN, APPLY
    }

    private final int id;
    private final ServerPlayer player;
    private final ServerLevel level;
    private final BrushSettings settings;
    private final Runnable done;
    private final EditRecord record = new EditRecord(true);
    private final List<Symmetry.Image> images;
    private final long seed;

    private final LongArrayFIFOQueue dabs = new LongArrayFIFOQueue();
    /** Accumulated per-voxel weight (Sculpt/Roughen) or wear (Melt) over the stroke. */
    private final Long2FloatOpenHashMap weights = new Long2FloatOpenHashMap();
    /** Dab centres already roughened in this stroke. */
    private final LongOpenHashSet roughened = new LongOpenHashSet();

    /** Pre-stroke world view for masks: untouched blocks come from the level, changed ones from {@link #record}. */
    private final Mask.World origWorld;

    private final int radius, half, dim;
    private byte @Nullable [] flags;
    private int @Nullable [] distSq, nearest;
    private Sculpt.@Nullable EdtScratch scratch;
    private byte @Nullable [] origSolid, nextSolid, editable;
    private final Int2IntOpenHashMap placedSeeds = new Int2IntOpenHashMap();

    private Phase phase = Phase.IDLE;
    private long currentDab = Long.MIN_VALUE;
    private boolean hasWorkspace;
    private int cx, cy, cz, ox, oy, oz;
    private int dabCount;
    private boolean edtInward;
    private @Nullable Slices scanSlices;
    private long cursor;
    private int applyY, applyZ;

    private boolean ended, cancelled, recorded, finished;
    private long skipped;
    private int quiet, ticks, reported;

    SculptJob(ServerPlayer player, ServerLevel level, int id, BrushSettings settings, Symmetry symmetry, Runnable done) {
        this.id = id;
        this.player = player;
        this.level = level;
        this.settings = settings;
        this.done = done;
        this.images = symmetry.images();
        this.seed = id;
        this.radius = settings.radius();
        this.half = radius + 1;
        this.dim = 2 * radius + 3;

        Mask.Heights heights = new Mask.Heights((x, z) -> {
            if (level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) return Mask.NO_GROUND;
            return originalGround(x, z);
        });
        BlockPos.MutableBlockPos tmp = new BlockPos.MutableBlockPos();
        this.origWorld = new Mask.World() {
            @Override
            public BlockState state(int x, int y, int z) {
                return originalState(x, y, z, tmp);
            }

            @Override
            public int ground(int x, int z) {
                return heights.ground(x, z);
            }
        };
    }

    @Override
    public int id() {
        return id;
    }

    @Override
    public void dab(long pos) {
        dabs.enqueue(pos);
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
        if (player.serverLevel() != level) cancelled = true;
        long spent = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        while (!cancelled && spent < budget && System.nanoTime() < deadline) {
            if (phase == Phase.IDLE) {
                if (!startNextDab()) break;
                spent += 16;
            } else {
                spent += step(pos, budget - spent, deadline);
            }
        }
        boolean idle = phase == Phase.IDLE && dabs.isEmpty();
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

    private boolean startNextDab() {
        while (!dabs.isEmpty()) {
            long next = dabs.dequeueLong();
            BrushSettings.Mode mode = settings.mode();
            if (mode == BrushSettings.Mode.ROUGHEN) {
                while (!dabs.isEmpty() && dabs.firstLong() == next) dabs.dequeueLong();
                if (!roughened.add(next)) continue;
                dabCount = 1;
            } else if (mode == BrushSettings.Mode.MELT) {
                // Melt peels layer-by-layer from the live surface; drop excess identical queued dabs if lagging
                int skippedSame = 0;
                while (!dabs.isEmpty() && dabs.firstLong() == next && skippedSame < 2) {
                    dabs.dequeueLong();
                    skippedSame++;
                }
                dabCount = 1;
            } else {
                // Sculpt Raise/Lower: coalesce identical consecutive dabs from holding still
                int count = 1;
                while (!dabs.isEmpty() && dabs.firstLong() == next && count < 32) {
                    dabs.dequeueLong();
                    count++;
                }
                dabCount = count;
                if (hasWorkspace && next == currentDab) {
                    // Original world and EDT at this centre are unchanged: jump straight to apply
                    applyY = 1;
                    applyZ = 1;
                    phase = Phase.APPLY;
                    return true;
                }
            }
            beginDab(next);
            return true;
        }
        return false;
    }

    private void beginDab(long packed) {
        currentDab = packed;
        cx = BlockPos.getX(packed);
        cy = BlockPos.getY(packed);
        cz = BlockPos.getZ(packed);
        ox = cx - half;
        oy = cy - half;
        oz = cz - half;
        ensureWorkspace();
        Arrays.fill(flags, (byte) 0);
        if (settings.mode() == BrushSettings.Mode.ROUGHEN) {
            Arrays.fill(origSolid, (byte) 0);
            Arrays.fill(nextSolid, (byte) 0);
            Arrays.fill(editable, (byte) 0);
            placedSeeds.clear();
        }
        int minY = Math.max(oy, level.getMinBuildHeight());
        int maxY = Math.min(oy + dim - 1, level.getMaxBuildHeight() - 1);
        if (minY > maxY) {
            phase = Phase.IDLE;
            hasWorkspace = false;
            return;
        }
        scanSlices = new Slices(new BlockBox(new BlockPos(ox, minY, oz),
                new BlockPos(ox + dim - 1, maxY, oz + dim - 1)), false);
        cursor = 0;
        hasWorkspace = false;
        phase = Phase.SCAN;
    }

    private void ensureWorkspace() {
        int total = dim * dim * dim;
        if (flags == null) flags = new byte[total];
        if (settings.mode() != BrushSettings.Mode.MELT && distSq == null) {
            distSq = new int[total];
            nearest = new int[total];
            scratch = new Sculpt.EdtScratch(dim);
        }
        if (settings.mode() == BrushSettings.Mode.ROUGHEN && origSolid == null) {
            origSolid = new byte[total];
            nextSolid = new byte[total];
            editable = new byte[total];
        }
    }

    private long step(BlockPos.MutableBlockPos pos, long remaining, long deadline) {
        return switch (phase) {
            case SCAN -> stepScan(pos);
            case EDT_X -> stepEdtX(remaining, deadline);
            case EDT_Y -> stepEdtY(remaining, deadline);
            case EDT_Z -> stepEdtZ(remaining, deadline);
            case ROUGHEN_OUT -> stepRoughenOut();
            case ROUGHEN_IN -> stepRoughenIn();
            case ROUGHEN_CLEAN -> stepRoughenClean();
            case APPLY -> stepApply(pos);
            case IDLE -> 1;
        };
    }

    private long stepScan(BlockPos.MutableBlockPos pos) {
        if (cursor >= scanSlices.count()) {
            scanSlices = null;
            cursor = 0;
            if (settings.mode() == BrushSettings.Mode.MELT) {
                applyY = 1;
                applyZ = 1;
                phase = Phase.APPLY;
            } else {
                edtInward = settings.mode() == BrushSettings.Mode.SCULPT && settings.tool() == BrushTool.LOWER;
                phase = Phase.EDT_X;
            }
            return 1;
        }
        Slices.Slice slice = scanSlices.get(cursor++);
        LevelChunk chunk = level.getChunkSource().getChunkNow(slice.x0() >> 4, slice.z0() >> 4);
        if (chunk == null) return 4;

        int wy = slice.y(), ly = wy - oy;
        int dy = wy - cy;
        double reachSq = (radius + 0.5) * (radius + 0.5);
        boolean live = settings.mode() == BrushSettings.Mode.MELT;
        boolean roughen = settings.mode() == BrushSettings.Mode.ROUGHEN;
        boolean raise = settings.mode() == BrushSettings.Mode.SCULPT && settings.tool() == BrushTool.RAISE;
        boolean lower = settings.mode() == BrushSettings.Mode.SCULPT && settings.tool() == BrushTool.LOWER;
        boolean naturalOnly = settings.naturalOnly();
        boolean clearPlants = settings.clearPlants();
        Mask mask = settings.mask();
        boolean hasMask = !mask.isEmpty();

        for (int wz = slice.z0(); wz <= slice.z1(); wz++) {
            int lz = wz - oz, dz = wz - cz;
            int rowBase = (ly * dim + lz) * dim;
            for (int wx = slice.x0(); wx <= slice.x1(); wx++) {
                int lx = wx - ox, dx = wx - cx;
                int i = rowBase + lx;
                BlockState liveState = chunk.getBlockState(pos.set(wx, wy, wz));
                BlockState state = live ? liveState : originalState(chunk, wx, wy, wz, pos);
                int f = 0;
                if (isSolid(state)) {
                    f |= F_SOLID;
                    boolean natural = !naturalOnly || Terrain.isNatural(state);
                    boolean maskOk = !hasMask || mask.test(origWorld, wx, wy, wz);
                    if ((raise || roughen) && !state.hasBlockEntity() && natural && maskOk) f |= F_SEED_OUT;
                    boolean inside = dx * dx + dy * dy + dz * dz <= reachSq && insideWithin(wx, wy, wz);
                    if ((lower || roughen || live) && inside && natural && maskOk) f |= F_EDITABLE;
                    if (roughen) {
                        origSolid[i] = 1;
                        nextSolid[i] = (byte) (isSolid(liveState) ? 1 : 0);
                        if ((f & F_EDITABLE) != 0) editable[i] = 1;
                    }
                } else if (isOpen(state, clearPlants)) {
                    f |= F_OPEN;
                    if (lower || roughen) f |= F_SEED_IN;
                    boolean inside = dx * dx + dy * dy + dz * dz <= reachSq && insideWithin(wx, wy, wz);
                    boolean yOk = wy >= mask.minY() && wy <= mask.maxY();
                    if ((raise || roughen) && inside && yOk) f |= F_EDITABLE;
                    if (roughen) {
                        nextSolid[i] = (byte) (isSolid(liveState) ? 1 : 0);
                        if ((f & F_EDITABLE) != 0) editable[i] = 1;
                    }
                }
                flags[i] = (byte) f;
            }
        }
        return slice.blocks() / 4 + 1;
    }

    private long stepEdtX(long remaining, long deadline) {
        // Outward EDT uses all solid blocks so masked/built surfaces shadow the air directly in front of them;
        // F_SEED_OUT is checked on the winning nearest solid block before placing.
        int seedBit = edtInward ? F_SEED_IN : F_SOLID;
        long total = (long) dim * dim;
        long cost = 0;
        int lineCost = Math.max(1, dim / 4);
        while (cursor < total && cost < remaining && System.nanoTime() < deadline) {
            int y = (int) (cursor / dim), z = (int) (cursor % dim);
            Sculpt.edtLineX(flags, seedBit, distSq, nearest, dim, y, z, scratch);
            cursor++;
            cost += lineCost;
        }
        if (cursor >= total) {
            cursor = 0;
            phase = Phase.EDT_Y;
        }
        return Math.max(1, cost);
    }

    private long stepEdtY(long remaining, long deadline) {
        long total = (long) dim * dim;
        long cost = 0;
        int lineCost = Math.max(1, dim / 4);
        while (cursor < total && cost < remaining && System.nanoTime() < deadline) {
            int z = (int) (cursor / dim), x = (int) (cursor % dim);
            Sculpt.edtLineY(distSq, nearest, dim, x, z, scratch);
            cursor++;
            cost += lineCost;
        }
        if (cursor >= total) {
            cursor = 0;
            phase = Phase.EDT_Z;
        }
        return Math.max(1, cost);
    }

    private long stepEdtZ(long remaining, long deadline) {
        long total = (long) dim * dim;
        long cost = 0;
        int lineCost = Math.max(1, dim / 4);
        while (cursor < total && cost < remaining && System.nanoTime() < deadline) {
            int y = (int) (cursor / dim), x = (int) (cursor % dim);
            Sculpt.edtLineZ(distSq, nearest, dim, x, y, scratch);
            cursor++;
            cost += lineCost;
        }
        if (cursor >= total) {
            cursor = 0;
            applyY = 1;
            applyZ = 1;
            if (settings.mode() == BrushSettings.Mode.ROUGHEN) {
                phase = edtInward ? Phase.ROUGHEN_IN : Phase.ROUGHEN_OUT;
            } else {
                hasWorkspace = true;
                phase = Phase.APPLY;
            }
        }
        return Math.max(1, cost);
    }

    /** Evaluates outward bumps for Roughen, then starts the inward EDT pass. */
    private long stepRoughenOut() {
        if (applyY >= dim - 1) {
            cursor = 0;
            edtInward = true;
            phase = Phase.EDT_X;
            return 1;
        }
        double reachSq = (radius + 0.5) * (radius + 0.5);
        double amp = Sculpt.roughenAmplitude(radius, settings.strength());
        int ly = applyY, lz = applyZ;
        int wy = oy + ly, wz = oz + lz;
        int dy = wy - cy, dz = wz - cz;
        int base = (ly * dim + lz) * dim;
        for (int lx = 1; lx < dim - 1; lx++) {
            int i = base + lx;
            if ((flags[i] & (F_OPEN | F_EDITABLE)) != (F_OPEN | F_EDITABLE)) continue;
            int dSq = distSq[i];
            if (dSq >= Sculpt.INF) continue;
            int wx = ox + lx, dx = wx - cx;
            double rSq = (double) dx * dx + (double) dy * dy + (double) dz * dz;
            if (rSq > reachSq) continue;
            float fall = Sculpt.smoothFalloff(Math.sqrt(rSq), radius, settings.natural());
            if (fall <= 0) continue;
            long posKey = BlockPos.asLong(wx, wy, wz);
            float w = Math.max(fall, weights.get(posKey));
            weights.put(posKey, w);
            int packedSeed = nearest[i];
            if (packedSeed < 0) continue;
            int slx = Sculpt.localX(packedSeed), sly = Sculpt.localY(packedSeed), slz = Sculpt.localZ(packedSeed);
            if ((flags[Sculpt.index(dim, slx, sly, slz)] & F_SEED_OUT) == 0) continue;
            int sx = ox + slx, sy = oy + sly, sz = oz + slz;
            double disp = Sculpt.roughenNoise(sx, sy, sz, seed) * amp * w;
            if (disp > 0 && Math.sqrt(dSq) - 0.5 <= disp) {
                nextSolid[i] = 1;
                placedSeeds.put(i, packedSeed);
            }
        }
        advanceRow();
        return Math.max(1, dim / 4);
    }

    /** Evaluates inward crevices for Roughen, then runs the no-floating-blocks pass. */
    private long stepRoughenIn() {
        if (applyY >= dim - 1) {
            phase = Phase.ROUGHEN_CLEAN;
            return 1;
        }
        double reachSq = (radius + 0.5) * (radius + 0.5);
        double amp = Sculpt.roughenAmplitude(radius, settings.strength());
        int ly = applyY, lz = applyZ;
        int wy = oy + ly, wz = oz + lz;
        int dy = wy - cy, dz = wz - cz;
        int base = (ly * dim + lz) * dim;
        for (int lx = 1; lx < dim - 1; lx++) {
            int i = base + lx;
            if ((flags[i] & (F_SOLID | F_EDITABLE)) != (F_SOLID | F_EDITABLE)) continue;
            int dSq = distSq[i];
            if (dSq >= Sculpt.INF) continue;
            int wx = ox + lx, dx = wx - cx;
            double rSq = (double) dx * dx + (double) dy * dy + (double) dz * dz;
            if (rSq > reachSq) continue;
            float fall = Sculpt.smoothFalloff(Math.sqrt(rSq), radius, settings.natural());
            if (fall <= 0) continue;
            long posKey = BlockPos.asLong(wx, wy, wz);
            float w = Math.max(fall, weights.get(posKey));
            weights.put(posKey, w);
            int packedAir = nearest[i];
            if (packedAir < 0) continue;
            int ax = Sculpt.localX(packedAir), ay = Sculpt.localY(packedAir), az = Sculpt.localZ(packedAir);
            // Step 1 block from the air seed into the surface so noise matches the outward pass at the same face
            int sx = ox + ax + Integer.signum(lx - ax);
            int sy = oy + ay + Integer.signum(ly - ay);
            int sz = oz + az + Integer.signum(lz - az);
            double disp = Sculpt.roughenNoise(sx, sy, sz, seed) * amp * w;
            if (disp < 0 && Math.sqrt(dSq) - 0.5 <= -disp) {
                nextSolid[i] = 0;
            }
        }
        advanceRow();
        return Math.max(1, dim / 4);
    }

    private long stepRoughenClean() {
        Sculpt.removeFloating(origSolid, nextSolid, editable, dim);
        applyY = 1;
        applyZ = 1;
        phase = Phase.APPLY;
        return Math.max(1, (long) dim * dim / 2);
    }

    private long stepApply(BlockPos.MutableBlockPos pos) {
        if (applyY >= dim - 1) {
            phase = Phase.IDLE;
            return 1;
        }
        int before = record.size();
        switch (settings.mode()) {
            case SCULPT -> {
                if (settings.tool() == BrushTool.RAISE) applyRaiseRow(pos);
                else applyLowerRow(pos);
            }
            case ROUGHEN -> applyRoughenRow(pos);
            case MELT -> applyMeltRow(pos);
            case GROUND -> {}
        }
        advanceRow();
        return (record.size() - before) + Math.max(1, dim / 8);
    }

    private void applyRaiseRow(BlockPos.MutableBlockPos pos) {
        double reachSq = (radius + 0.5) * (radius + 0.5);
        float scale = dabCount * settings.strength() / 100f;
        int ly = applyY, lz = applyZ;
        int wy = oy + ly, wz = oz + lz;
        if (wy < level.getMinBuildHeight() || wy >= level.getMaxBuildHeight()) return;
        int dy = wy - cy, dz = wz - cz;
        int base = (ly * dim + lz) * dim;
        for (int lx = 1; lx < dim - 1; lx++) {
            int i = base + lx;
            if ((flags[i] & (F_OPEN | F_EDITABLE)) != (F_OPEN | F_EDITABLE)) continue;
            int dSq = distSq[i];
            if (dSq >= Sculpt.INF) continue;
            int wx = ox + lx, dx = wx - cx;
            double rSq = (double) dx * dx + (double) dy * dy + (double) dz * dz;
            if (rSq > reachSq) continue;
            float add = Sculpt.raiseFalloff(Math.sqrt(rSq), radius) * scale;
            if (add <= 0) continue;
            long posKey = BlockPos.asLong(wx, wy, wz);
            float w = weights.addTo(posKey, add) + add;
            double wobble = settings.natural() > 0 && w > 0.05f
                    ? (PalettePattern.valueNoise(wx, wy, wz, 3) - 0.5) * (settings.natural() / 100.0) * 1.2 * Math.min(1f, w)
                    : 0;
            if (Math.sqrt(dSq) - 0.5 > w + wobble) continue;
            int packedSeed = nearest[i];
            if (packedSeed < 0) continue;
            int slx = Sculpt.localX(packedSeed), sly = Sculpt.localY(packedSeed), slz = Sculpt.localZ(packedSeed);
            if ((flags[Sculpt.index(dim, slx, sly, slz)] & F_SEED_OUT) == 0) continue;
            placeFromSeed(wx, wy, wz, packedSeed, pos);
        }
    }

    private void applyLowerRow(BlockPos.MutableBlockPos pos) {
        double reachSq = (radius + 0.5) * (radius + 0.5);
        float scale = dabCount * settings.strength() / 100f;
        int ly = applyY, lz = applyZ;
        int wy = oy + ly, wz = oz + lz;
        if (wy < level.getMinBuildHeight() || wy >= level.getMaxBuildHeight()) return;
        int dy = wy - cy, dz = wz - cz;
        int base = (ly * dim + lz) * dim;
        for (int lx = 1; lx < dim - 1; lx++) {
            int i = base + lx;
            if ((flags[i] & (F_SOLID | F_EDITABLE)) != (F_SOLID | F_EDITABLE)) continue;
            int dSq = distSq[i];
            if (dSq >= Sculpt.INF) continue;
            int wx = ox + lx, dx = wx - cx;
            double rSq = (double) dx * dx + (double) dy * dy + (double) dz * dz;
            if (rSq > reachSq) continue;
            float add = Sculpt.lowerFalloff(Math.sqrt(rSq), radius) * scale;
            if (add <= 0) continue;
            long posKey = BlockPos.asLong(wx, wy, wz);
            float w = weights.addTo(posKey, add) + add;
            double wobble = settings.natural() > 0 && w > 0.05f
                    ? (PalettePattern.valueNoise(wx, wy, wz, 3) - 0.5) * (settings.natural() / 100.0) * 1.2 * Math.min(1f, w)
                    : 0;
            if (Math.sqrt(dSq) - 0.5 > w + wobble) continue;
            carveAt(wx, wy, wz, pos);
        }
    }

    private void applyRoughenRow(BlockPos.MutableBlockPos pos) {
        int ly = applyY, lz = applyZ;
        int wy = oy + ly, wz = oz + lz;
        if (wy < level.getMinBuildHeight() || wy >= level.getMaxBuildHeight()) return;
        int base = (ly * dim + lz) * dim;
        for (int lx = 1; lx < dim - 1; lx++) {
            int i = base + lx;
            if (editable[i] == 0) continue;
            int wx = ox + lx;
            if (nextSolid[i] != 0 && origSolid[i] == 0) {
                int packedSeed = placedSeeds.getOrDefault(i, -1);
                if (packedSeed >= 0) placeFromSeed(wx, wy, wz, packedSeed, pos);
            } else if (nextSolid[i] == 0 && isSolid(level.getBlockState(pos.set(wx, wy, wz)))) {
                carveAt(wx, wy, wz, pos);
            }
        }
    }

    private void applyMeltRow(BlockPos.MutableBlockPos pos) {
        double reachSq = (radius + 0.5) * (radius + 0.5);
        double factor = (settings.strength() / 100.0) * 3.0 * dabCount;
        int ly = applyY, lz = applyZ;
        int wy = oy + ly, wz = oz + lz;
        if (wy < level.getMinBuildHeight() || wy >= level.getMaxBuildHeight()) return;
        int dy = wy - cy, dz = wz - cz;
        int base = (ly * dim + lz) * dim;
        for (int lx = 1; lx < dim - 1; lx++) {
            int i = base + lx;
            if ((flags[i] & (F_SOLID | F_EDITABLE)) != (F_SOLID | F_EDITABLE)) continue;
            int wx = ox + lx, dx = wx - cx;
            double rSq = (double) dx * dx + (double) dy * dy + (double) dz * dz;
            if (rSq > reachSq) continue;
            double protrusion = Sculpt.meltProtrusion(flags, F_SOLID, dim, lx, ly, lz);
            if (protrusion <= 0) continue;
            float fall = Sculpt.smoothFalloff(Math.sqrt(rSq), radius, settings.natural());
            if (fall <= 0) continue;
            long posKey = BlockPos.asLong(wx, wy, wz);
            float add = (float) (protrusion * fall * factor);
            float wear = weights.addTo(posKey, add) + add;
            double threshold = settings.natural() > 0
                    ? 1.0 + (PalettePattern.valueNoise(wx, wy, wz, 3) - 0.5) * 0.4 * (settings.natural() / 100.0)
                    : 1.0;
            if (wear >= threshold) carveAt(wx, wy, wz, pos);
        }
    }

    private void placeFromSeed(int wx, int wy, int wz, int packedSeed, BlockPos.MutableBlockPos pos) {
        if (level.getChunkSource().getChunkNow(wx >> 4, wz >> 4) == null) return;
        BlockState current = level.getBlockState(pos.set(wx, wy, wz));
        if (!isOpen(current, settings.clearPlants())) return;
        int sx = ox + Sculpt.localX(packedSeed);
        int sy = oy + Sculpt.localY(packedSeed);
        int sz = oz + Sculpt.localZ(packedSeed);
        BlockState source = originalState(sx, sy, sz, pos);
        if (!isSolid(source) || source.hasBlockEntity()) return;

        BlockState target = materialFor(source, wx, wy, wz, pos);
        set(pos.set(wx, wy, wz), target);

        // Turn covered grass underneath into dirt when safe (placed by this stroke, or unmasked natural grass)
        if (wy > level.getMinBuildHeight()) {
            BlockState below = level.getBlockState(pos.set(wx, wy - 1, wz));
            if (isGrassTop(below) && insideWithin(wx, wy - 1, wz)) {
                long belowKey = BlockPos.asLong(wx, wy - 1, wz);
                if (record.original(belowKey) >= 0 || settings.mask().isEmpty()) {
                    set(pos, Blocks.DIRT.defaultBlockState());
                }
            }
        }
        clearPlantAbove(wx, wy, wz, pos);
    }

    private BlockState materialFor(BlockState source, int wx, int wy, int wz, BlockPos.MutableBlockPos pos) {
        if (isGrassTop(source)) {
            if (wy + 1 < level.getMaxBuildHeight() && isSolid(level.getBlockState(pos.set(wx, wy + 1, wz)))) {
                return Blocks.DIRT.defaultBlockState();
            }
        }
        return source.getBlock().defaultBlockState();
    }

    private void carveAt(int wx, int wy, int wz, BlockPos.MutableBlockPos pos) {
        if (level.getChunkSource().getChunkNow(wx >> 4, wz >> 4) == null) return;
        BlockState current = level.getBlockState(pos.set(wx, wy, wz));
        if (current.isAir()) return;
        set(pos, Blocks.AIR.defaultBlockState());
        clearPlantAbove(wx, wy, wz, pos);
    }

    private void clearPlantAbove(int wx, int wy, int wz, BlockPos.MutableBlockPos pos) {
        if (!settings.clearPlants()) return;
        for (int y = wy + 1; y < level.getMaxBuildHeight(); y++) {
            BlockState above = level.getBlockState(pos.set(wx, y, wz));
            if (!Terrain.isPlant(above)) break;
            if (!insideWithin(wx, y, wz)) break;
            set(pos, Blocks.AIR.defaultBlockState());
        }
    }

    private void advanceRow() {
        if (++applyZ >= dim - 1) {
            applyZ = 1;
            applyY++;
        }
    }

    private static boolean isGrassTop(BlockState state) {
        return state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.MYCELIUM) || state.is(Blocks.PODZOL);
    }

    private static boolean isSolid(BlockState state) {
        return !state.isAir() && !(state.getBlock() instanceof LiquidBlock) && !Terrain.isVegetation(state);
    }

    private static boolean isOpen(BlockState state, boolean clearPlants) {
        return state.isAir() || state.getBlock() instanceof LiquidBlock || (clearPlants && Terrain.isVegetation(state));
    }

    private boolean insideWithin(int x, int y, int z) {
        BlockBox box = settings.within();
        return box == null || (x >= box.min().getX() && x <= box.max().getX()
                && y >= box.min().getY() && y <= box.max().getY()
                && z >= box.min().getZ() && z <= box.max().getZ());
    }

    private BlockState originalState(int x, int y, int z, BlockPos.MutableBlockPos scratch) {
        if (y < level.getMinBuildHeight() || y >= level.getMaxBuildHeight()) return Blocks.AIR.defaultBlockState();
        int before = record.original(BlockPos.asLong(x, y, z));
        if (before >= 0) return Block.stateById(before);
        LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        return chunk == null ? Blocks.AIR.defaultBlockState() : chunk.getBlockState(scratch.set(x, y, z));
    }

    private BlockState originalState(LevelChunk chunk, int x, int y, int z, BlockPos.MutableBlockPos scratch) {
        int before = record.original(BlockPos.asLong(x, y, z));
        return before >= 0 ? Block.stateById(before) : chunk.getBlockState(scratch.set(x, y, z));
    }

    private int originalGround(int x, int z) {
        BlockPos.MutableBlockPos scratch = new BlockPos.MutableBlockPos();
        int top = Math.min(level.getMaxBuildHeight() - 1, level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z));
        for (int y = top; y >= level.getMinBuildHeight(); y--) {
            BlockState state = originalState(x, y, z, scratch);
            if (!isSolid(state)) continue;
            return !settings.naturalOnly() || Terrain.isNatural(state) ? y : Mask.NO_GROUND;
        }
        return Mask.NO_GROUND;
    }

    private void set(BlockPos at, BlockState target) {
        BlockPos source = at.immutable();
        setOne(source, target);
        for (Symmetry.Image image : images) {
            BlockPos there = image.at(source);
            if (level.getChunkSource().getChunkNow(there.getX() >> 4, there.getZ() >> 4) == null) {
                skipped++;
                continue;
            }
            BlockState old = level.getBlockState(there);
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

    private void finish() {
        if (finished) return;
        finished = true;
        flags = null;
        distSq = null;
        nearest = null;
        scratch = null;
        origSolid = null;
        nextSolid = null;
        editable = null;
        placedSeeds.clear();
        weights.clear();
        roughened.clear();
        done.run();
        String key = cancelled ? "stopped" : "done";
        status(skipped == 0 ? key : key + "_skipped",
                skipped == 0 ? HudMessageS2CPacket.Tone.GOOD : HudMessageS2CPacket.Tone.BAD);
    }

    private void status(String key, HudMessageS2CPacket.Tone tone) {
        EditorStatusS2CPacket.send(player, Component.translatable("shapewright.editor." + key,
                String.format(Locale.ROOT, "%,d", record.size()), String.format(Locale.ROOT, "%,d", skipped)), tone, 0, 0);
    }
}
