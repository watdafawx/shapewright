package io.github.watdafawx.shapewright.drones.client.renderer;

import com.mojang.logging.LogUtils;
import io.github.watdafawx.shapewright.config.ClientConfig;
import io.github.watdafawx.shapewright.drones.schematic.SparseCells;
import io.github.watdafawx.shapewright.drones.BlueprintParser.Blueprint;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.construction.BuildGeometry;
import io.github.watdafawx.shapewright.drones.construction.BuildGeometry.Placement;
import io.github.watdafawx.shapewright.render.BigGhost;
import io.github.watdafawx.shapewright.render.GhostPreview;
import it.unimi.dsi.fastutil.ints.IntArrays;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The Drone Station's schematic as Shapewright's ghost blocks (client): the same preview, glide and swing as an
 * anchored shape. The blocks are worked out on a background thread relative to the station plus the offset, so moving
 * the schematic only moves the drawing; a turn works them out again and swings the preview round when they're ready.
 */
public final class StationGhosts {

    /** Same cap as Shapewright's big preview: the outer blocks nearest the station are drawn as blocks. */
    private static final int MAX_BLOCKS = 500_000;
    private static final int MAX_FACES = 1_500_000;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Shapewright Drones ghost preview");
        thread.setDaemon(true);
        return thread;
    });

    public static final class Entry {
        public final BlockPos stationPos;
        public final GhostPreview preview = new GhostPreview();
        public @Nullable ResourceKey<Level> dimension;
        public BlockPos offset = BlockPos.ZERO;
        public boolean building;
        public boolean previewing;
        @Nullable Blueprint blueprint;
        Rotation rotation = Rotation.NONE;
        @Nullable CompletableFuture<BigGhost.Model> pending;
        @Nullable Blueprint pendingBlueprint;
        Rotation pendingRotation = Rotation.NONE;
        long lastDrawn;

        Entry(BlockPos stationPos) {
            this.stationPos = stationPos.immutable();
        }
    }

    private static final Map<BlockPos, Entry> ENTRIES = new HashMap<>();

    private StationGhosts() {}

    /**
     * The preview for this station's schematic, as placed now, or null while the first one is being prepared. Call
     * every frame it is drawn.
     */
    public static @Nullable GhostPreview get(DroneStationBlockEntity station, Blueprint blueprint, long now) {
        BlockPos pos = station.getBlockPos();
        Entry e = ENTRIES.computeIfAbsent(pos, Entry::new);
        e.lastDrawn = now;
        e.dimension = station.getLevel() != null ? station.getLevel().dimension() : e.dimension;
        e.offset = station.getPreviewOffset();
        e.building = station.isBuilding || station.isPaused();
        e.previewing = station.isPreviewing;
        Rotation rotation = station.getPreviewRotation();
        boolean wanted = e.blueprint == blueprint && e.rotation == rotation;
        boolean preparing = e.pending != null && e.pendingBlueprint == blueprint && e.pendingRotation == rotation;
        if (!wanted && !preparing) {
            if (e.pending != null) e.pending.cancel(false);
            e.pendingBlueprint = blueprint;
            e.pendingRotation = rotation;
            int previews = ClientConfig.INSTANCE.getMaxBlockPreviews();
            BlockState[] rotated = new BlockState[blueprint.palette().length];
            for (int i = 0; i < rotated.length; i++) rotated[i] = BuildGeometry.rotate(blueprint.palette()[i], rotation);
            e.pending = CompletableFuture.supplyAsync(() -> model(blueprint, rotation, rotated, previews), WORKER);
        }
        if (e.pending != null && e.pending.isDone()) {
            try {
                BigGhost.Model model = e.pending.join();
                // A new schematic appears where it is; a turn of the same one swings round
                int turns = e.blueprint == e.pendingBlueprint ? quarterTurns(e.rotation, e.pendingRotation) : 0;
                e.preview.setModel(model, turns);
                e.blueprint = e.pendingBlueprint;
                e.rotation = e.pendingRotation;
            } catch (RuntimeException ex) {
                LogUtils.getLogger().error("Drone Station ghost preview: working out the blocks failed", ex);
                e.blueprint = e.pendingBlueprint; // don't retry every frame
                e.rotation = e.pendingRotation;
            }
            e.pending = null;
        }
        return e.preview.model() == null ? null : e.preview;
    }

    /** Cached entries in {@code dimension} (used to keep previews visible if the station's chunk unloads on the client). */
    public static List<Entry> cachedIn(ResourceKey<Level> dimension) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : ENTRIES.values()) {
            if (dimension.equals(e.dimension) && e.preview.model() != null) out.add(e);
        }
        return out;
    }

    /** What a loaded station shows now, so a preview kept after its chunk unloads doesn't show what it used to. */
    public static void sync(DroneStationBlockEntity station, boolean hidden) {
        Entry e = ENTRIES.get(station.getBlockPos());
        if (e == null) return;
        e.offset = station.getPreviewOffset();
        e.building = !hidden && (station.isBuilding || station.isPaused());
        e.previewing = !hidden && station.isPreviewing;
    }

    /** Mark a cached entry as drawn this frame so it isn't evicted while the player inspects it from afar. */
    public static void touch(Entry e, long now) {
        e.lastDrawn = now;
    }

    /** The ghost blocks last shown for this station (relative to station + offset), or null. */
    public static @Nullable BigGhost.Model model(DroneStationBlockEntity station) {
        Entry e = ENTRIES.get(station.getBlockPos());
        return e == null ? null : e.preview.model();
    }

    /** The preview last drawn for this station, or null (for tests: {@link GhostPreview#stats()}). */
    public static @Nullable GhostPreview preview(DroneStationBlockEntity station) {
        Entry e = ENTRIES.get(station.getBlockPos());
        return e == null ? null : e.preview;
    }

    /** Frees the previews of stations not drawn for a while. */
    public static void collect(long now, long idleMillis) {
        var it = ENTRIES.entrySet().iterator();
        while (it.hasNext()) {
            var en = it.next();
            if (now - en.getValue().lastDrawn > idleMillis) {
                free(en.getValue());
                it.remove();
            }
        }
    }

    /** Drops this station's preview: the station is gone. */
    public static void remove(Entry e) {
        if (ENTRIES.remove(e.stationPos, e)) free(e);
    }

    /** Drops every preview (leaving the world). */
    public static void clear() {
        ENTRIES.values().forEach(StationGhosts::free);
        ENTRIES.clear();
    }

    /** Whether a preview is kept for a station at {@code pos} (for tests). */
    public static boolean cached(BlockPos pos) {
        return ENTRIES.containsKey(pos);
    }

    private static void free(Entry e) {
        if (e.pending != null) e.pending.cancel(false);
        e.preview.close();
    }

    private static int quarterTurns(Rotation from, Rotation to) {
        return Math.floorMod(to.ordinal() - from.ordinal(), 4) == 3 ? -1 : Math.floorMod(to.ordinal() - from.ordinal(), 4);
    }

    /** Outer blocks and faces of the schematic, relative to station + offset (so the offset is left out here). */
    static BigGhost.Model model(Blueprint blueprint, Rotation rotation, BlockState[] rotated, int previews) {
        Placement placement = new Placement(blueprint.dimensions(), BlockPos.ZERO, rotation);
        int sx = blueprint.sizeX(), sy = blueprint.sizeY(), sz = blueprint.sizeZ();
        boolean[] solid = new boolean[rotated.length];
        for (int i = 0; i < rotated.length; i++) solid[i] = rotated[i] != null && !rotated[i].isAir();

        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        int[] faces = new int[1 << 16];
        int n = 0;
        boolean tooManyFaces = false;
        long[] outer = new long[1 << 12];
        short[] outerPalette = new short[outer.length];
        int outerCount = 0;
        int count = 0;
        Direction[] sides = {Direction.DOWN, Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};

        for (int cell = blueprint.cells().nextBlock(0); cell >= 0; cell = blueprint.cells().nextBlock(cell + 1)) {
            if (Thread.currentThread().isInterrupted()) break;
            short p = blueprint.get(cell);
            if (p < 0 || !solid[p]) continue;
            count++;
            int lx = blueprint.xOf(cell), ly = blueprint.yOf(cell), lz = blueprint.zOf(cell);
            int x = placement.relX(lx, lz), y = placement.relY(ly), z = placement.relZ(lx, lz);
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
            boolean visible = false;
            for (Direction side : sides) {
                int nx = lx + side.getStepX(), ny = ly + side.getStepY(), nz = lz + side.getStepZ();
                if (nx >= 0 && ny >= 0 && nz >= 0 && nx < sx && ny < sy && nz < sz) {
                    short q = blueprint.cells().get(nx, ny, nz);
                    if (q >= 0 && solid[q]) continue;
                }
                visible = true;
                if (n / 4 >= MAX_FACES) {
                    tooManyFaces = true;
                    continue;
                }
                if (n + 4 > faces.length) faces = Arrays.copyOf(faces, faces.length * 2);
                Direction turned = rotation.rotate(side);
                faces[n++] = x; faces[n++] = y; faces[n++] = z; faces[n++] = sideIndex(turned);
            }
            if (visible) {
                if (outerCount == outer.length) {
                    outer = Arrays.copyOf(outer, outer.length * 2);
                    outerPalette = Arrays.copyOf(outerPalette, outer.length);
                }
                outerPalette[outerCount] = p;
                outer[outerCount++] = BlockPos.asLong(x, y, z);
            }
        }
        // The blocks this game doesn't have, where they would go
        int[] absent = new int[64];
        int absentLength = 0, absentCount = 0;
        SparseCells leftOut = blueprint.leftOut();
        for (int cell = leftOut == null ? -1 : leftOut.nextBlock(0); cell >= 0; cell = leftOut.nextBlock(cell + 1)) {
            if (Thread.currentThread().isInterrupted()) break;
            if (blueprint.get(cell) >= 0) continue; // another region has a block there
            absentCount++;
            int lx = blueprint.xOf(cell), ly = blueprint.yOf(cell), lz = blueprint.zOf(cell);
            int x = placement.relX(lx, lz), y = placement.relY(ly), z = placement.relZ(lx, lz);
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
            for (Direction side : sides) {
                if (absentLength / 4 >= MAX_FACES) break;
                int nx = lx + side.getStepX(), ny = ly + side.getStepY(), nz = lz + side.getStepZ();
                if (nx >= 0 && ny >= 0 && nz >= 0 && nx < sx && ny < sy && nz < sz) {
                    short q = blueprint.cells().get(nx, ny, nz);
                    if (q >= 0 ? solid[q] : leftOut.get(nx, ny, nz) >= 0) continue;
                }
                if (absentLength + 4 > absent.length) absent = Arrays.copyOf(absent, absent.length * 2);
                Direction turned = rotation.rotate(side);
                absent[absentLength++] = x; absent[absentLength++] = y; absent[absentLength++] = z; absent[absentLength++] = sideIndex(turned);
            }
        }
        if (count == 0 && absentCount == 0) {
            return new BigGhost.Model(0, BlockPos.ZERO, BlockPos.ZERO, new int[0], List.of(), List.of(), true, new int[0], 0);
        }

        // Nearest the station first, as Shapewright keeps the blocks nearest the anchor
        int[] order = new int[outerCount];
        for (int i = 0; i < outerCount; i++) order[i] = i;
        long[] keys = outer;
        IntArrays.quickSort(order, (a, b) -> Long.compare(distSq(keys[a]), distSq(keys[b])));
        int keep = Math.min(Math.max(previews, MAX_BLOCKS), outerCount);
        List<BlockPos> ghosts = new ArrayList<>(keep);
        List<BlockState> states = new ArrayList<>(keep);
        for (int i = 0; i < keep; i++) {
            ghosts.add(BlockPos.of(outer[order[i]]));
            states.add(rotated[outerPalette[order[i]]]);
        }
        return new BigGhost.Model(count, new BlockPos(minX, minY, minZ), new BlockPos(maxX, maxY, maxZ),
            tooManyFaces ? new int[0] : Arrays.copyOf(faces, n), ghosts, states, keep == outerCount,
            Arrays.copyOf(absent, absentLength), absentCount);
    }

    private static long distSq(long packed) {
        long x = BlockPos.getX(packed), y = BlockPos.getY(packed), z = BlockPos.getZ(packed);
        return x * x + y * y + z * z;
    }

    /** Sides as {@code BlockPreviewRenderer} numbers them: below, above, north, south, west, east. */
    private static int sideIndex(Direction d) {
        return switch (d) {
            case DOWN -> 0;
            case UP -> 1;
            case NORTH -> 2;
            case SOUTH -> 3;
            case WEST -> 4;
            case EAST -> 5;
        };
    }
}
