package io.github.watdafawx.shapewright.drones.construction;

import it.unimi.dsi.fastutil.floats.FloatArrayList;
import io.github.watdafawx.shapewright.drones.BlueprintParser.Blueprint;
import io.github.watdafawx.shapewright.drones.construction.BuildGeometry.Placement;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.BitSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The cyan preview hologram of one station (client side). Works for schematics of millions of blocks:
 * <ul>
 *   <li>The outline is built on a background thread, never on the game thread, and swapped in when ready.</li>
 *   <li>It has a line budget (client config {@code hologramMaxLines}). If the per-block outline fits, that's what you get
 *       ({@link Detail#FULL}). If not, the build is drawn as one blocky outline with only its corners and
 *       silhouette ({@link Detail#BLOCKS}). If even that is too much, it's drawn from the bottom layer up
 *       until the budget runs out ({@link Detail#LAYERS}).</li>
 *   <li>It's built once per schematic/placement and then left alone: during a build it stays exactly as it was
 *       and disappears in one go when the build ends. It never reads the world, so it costs nothing per tick.</li>
 *   <li>Block shapes are read once per palette entry; a modded block whose shape can't be read without a real
 *       world is drawn as a cube instead of crashing the game.</li>
 * </ul>
 * Uses only common classes (it lives on the block entity), but is only ever used on the client.
 */
public final class Hologram {

    public enum Detail { FULL, BLOCKS, LAYERS }

    /**
     * Outline as line segments relative to the station: {@code edges} holds x1,y1,z1,x2,y2,z2 per segment.
     * {@code min}/{@code max} are the block bounds of the whole schematic (relative).
     */
    public record Wireframe(float[] edges, BlockPos min, BlockPos max, Detail detail) {}

    private static final ExecutorService BUILDER_THREAD = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Shapewright Drones hologram");
        thread.setDaemon(true);
        return thread;
    });

    /** What the background thread needs: the schematic, its placement, and per-palette shapes (read on the game thread). */
    private record Source(Blueprint blueprint, Placement placement, BlockState[] rotated, boolean[] fullCube, float[][] shapeEdges) {}

    @Nullable private Source source;
    @Nullable private Wireframe current;
    @Nullable private CompletableFuture<Wireframe> pending;
    private boolean rebuildWanted = false;

    /** The hologram to draw, or null until the first one is ready. Call every frame; only works when the schematic or its placement changes. */
    @Nullable
    public Wireframe get(Blueprint blueprint, BlockPos offset, Rotation rotation) {
        Source src = this.source;
        if (src == null || src.blueprint() != blueprint || !src.placement().offset().equals(offset) || src.placement().rotation() != rotation) {
            boolean shapesStillValid = src != null && src.blueprint() == blueprint && src.placement().rotation() == rotation;
            Placement placement = new Placement(blueprint.dimensions(), offset, rotation);
            this.source = shapesStillValid
                ? new Source(blueprint, placement, src.rotated(), src.fullCube(), src.shapeEdges())
                : readShapes(blueprint, placement);
            this.rebuildWanted = true;
        }

        if (this.pending != null && this.pending.isDone()) {
            try {
                this.current = this.pending.join();
            } catch (RuntimeException e) {
                // keep showing the previous outline
                com.mojang.logging.LogUtils.getLogger().error("Drone Station hologram: building the outline failed", e);
            }
            this.pending = null;
        }

        if (this.rebuildWanted && this.pending == null) {
            this.rebuildWanted = false;
            Source buildFrom = this.source;
            this.pending = CompletableFuture.supplyAsync(() -> build(buildFrom), BUILDER_THREAD);
        }
        return this.current;
    }

    // ---------------------------------------------------------------- game thread

    /** Rotated state, "is it a full cube" and outline edges for every palette entry. Shapes are read here, on the game thread. */
    private static Source readShapes(Blueprint blueprint, Placement placement) {
        BlockState[] palette = blueprint.palette();
        BlockState[] rotated = new BlockState[palette.length];
        boolean[] fullCube = new boolean[palette.length];
        float[][] shapeEdges = new float[palette.length][];
        for (int p = 0; p < palette.length; p++) {
            rotated[p] = BuildGeometry.rotate(palette[p], placement.rotation());
            if (blueprint.paletteCounts()[p] == 0) { fullCube[p] = true; continue; }
            try {
                VoxelShape shape = rotated[p].getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
                if (shape.isEmpty() || Block.isShapeFullBlock(shape)) { // shapeless blocks (water, light...) show as a cube
                    fullCube[p] = true;
                } else {
                    FloatArrayList edges = new FloatArrayList();
                    shape.forAllEdges((x1, y1, z1, x2, y2, z2) -> {
                        edges.add((float) x1); edges.add((float) y1); edges.add((float) z1);
                        edges.add((float) x2); edges.add((float) y2); edges.add((float) z2);
                    });
                    shapeEdges[p] = edges.toFloatArray();
                }
            } catch (RuntimeException | LinkageError e) {
                fullCube[p] = true; // its shape needs a real world: draw a cube instead of crashing
            }
        }
        return new Source(blueprint, placement, rotated, fullCube, shapeEdges);
    }

    // ---------------------------------------------------------------- background thread

    /** Relative-space grid covering the whole (rotated) schematic, for "is there a block here" lookups. */
    private record Grid(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ) {
        int index(int x, int y, int z) { return (y * this.sizeZ + z) * this.sizeX + x; }

        boolean has(BitSet occupied, int x, int y, int z) {
            return x >= 0 && y >= 0 && z >= 0 && x < this.sizeX && y < this.sizeY && z < this.sizeZ && occupied.get(index(x, y, z));
        }
    }

    private static Wireframe build(Source src) {
        Blueprint blueprint = src.blueprint();
        Placement placement = src.placement();
        int sx = blueprint.sizeX(), sy = blueprint.sizeY(), sz = blueprint.sizeZ();

        // Bounds of the whole schematic (rotation keeps it a box).
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (int lx : new int[]{0, Math.max(0, sx - 1)}) {
            for (int lz : new int[]{0, Math.max(0, sz - 1)}) {
                minX = Math.min(minX, placement.relX(lx, lz)); maxX = Math.max(maxX, placement.relX(lx, lz));
                minZ = Math.min(minZ, placement.relZ(lx, lz)); maxZ = Math.max(maxZ, placement.relZ(lx, lz));
            }
        }
        int minY = placement.relY(0), maxY = placement.relY(Math.max(0, sy - 1));
        BlockPos min = new BlockPos(minX, minY, minZ), max = new BlockPos(maxX, maxY, maxZ);
        if (blueprint.blockCount() == 0) return new Wireframe(new float[0], min, max, Detail.FULL);

        Grid grid = new Grid(minX, minY, minZ, maxX - minX + 1, maxY - minY + 1, maxZ - minZ + 1);
        BitSet cubes = new BitSet(); // visible full cubes (for the per-block outline)
        BitSet solid = new BitSet(); // every visible block, as a cube (for the simplified outline)
        // Only the blocks are visited: empty sections of a sparse schematic are skipped whole.
        for (int cell = blueprint.nextBlock(0); cell >= 0; cell = blueprint.nextBlock(cell + 1)) {
            short p = blueprint.get(cell);
            int gi = gridIndex(grid, placement, blueprint, cell);
            solid.set(gi);
            if (src.fullCube()[p]) cubes.set(gi);
        }

        FloatArrayList out = new FloatArrayList();
        if (emit(src, grid, cubes, false, out)) return new Wireframe(out.toFloatArray(), min, max, Detail.FULL);
        out.clear();
        boolean complete = emit(src, grid, solid, true, out);
        return new Wireframe(out.toFloatArray(), min, max, complete ? Detail.BLOCKS : Detail.LAYERS);
    }

    private static int gridIndex(Grid grid, Placement placement, Blueprint blueprint, int cell) {
        int lx = blueprint.xOf(cell), lz = blueprint.zOf(cell);
        return grid.index(placement.relX(lx, lz) - grid.minX(), placement.relY(blueprint.yOf(cell)) - grid.minY(),
            placement.relZ(lx, lz) - grid.minZ());
    }

    /**
     * Emits outline segments for every visible block, bottom layer first, until done or over budget.
     *
     * @param simplified false: per-block outline (unit edges of cubes + real shapes of other blocks);
     *                   true: every block as a cube, silhouette/corner edges only
     * @return true if everything fit within the budget
     */
    private static boolean emit(Source src, Grid grid, BitSet occupied, boolean simplified, FloatArrayList out) {
        Blueprint blueprint = src.blueprint();
        Placement placement = src.placement();
        // Most line segments drawn per hologram (each one is re-sent to the GPU every frame); 6 floats per segment.
        int limit = io.github.watdafawx.shapewright.drones.config.ClientConfig.hologramMaxLines() * 6;
        for (int cell = blueprint.nextBlock(0); cell >= 0; cell = blueprint.nextBlock(cell + 1)) {
            short p = blueprint.get(cell);
            int lx = blueprint.xOf(cell), lz = blueprint.zOf(cell);
            int rx = placement.relX(lx, lz), ry = placement.relY(blueprint.yOf(cell)), rz = placement.relZ(lx, lz);
            if (simplified || src.fullCube()[p]) {
                cubeEdges(grid, occupied, rx - grid.minX(), ry - grid.minY(), rz - grid.minZ(), simplified, out);
            } else {
                float[] edges = src.shapeEdges()[p];
                if (edges != null) {
                    for (int i = 0; i < edges.length; i += 3) {
                        out.add(rx + edges[i]); out.add(ry + edges[i + 1]); out.add(rz + edges[i + 2]);
                    }
                }
            }
            if (out.size() > limit) {
                out.size(limit - limit % 6); // keep whole segments only
                return false;
            }
        }
        return true;
    }

    /**
     * The edges of one cube at grid (x, y, z). Each unit edge is shared by four cells; it's drawn once, by the first
     * occupied cell of the four, and never if all four are occupied (buried). In simplified mode, edges between two
     * side-by-side cells (a flat face continuing) are skipped too, leaving just the build's corners and silhouette.
     */
    private static void cubeEdges(Grid grid, BitSet occupied, int x, int y, int z, boolean simplified, FloatArrayList out) {
        for (int axis = 0; axis < 3; axis++) {
            for (int a = 0; a <= 1; a++) {
                for (int b = 0; b <= 1; b++) {
                    // The four cells around this edge, in a fixed order; ours is (1 - a, 1 - b).
                    int mask = 0, count = 0, owner = -1;
                    for (int i = 0; i <= 1; i++) {
                        for (int j = 0; j <= 1; j++) {
                            int cx, cy, cz;
                            switch (axis) {
                                case 0 -> { cx = x; cy = y + a - 1 + i; cz = z + b - 1 + j; }
                                case 1 -> { cx = x + a - 1 + i; cy = y; cz = z + b - 1 + j; }
                                default -> { cx = x + a - 1 + i; cy = y + b - 1 + j; cz = z; }
                            }
                            int k = i * 2 + j;
                            if (grid.has(occupied, cx, cy, cz)) {
                                mask |= 1 << k;
                                count++;
                                if (owner < 0) owner = k;
                            }
                        }
                    }
                    int self = (1 - a) * 2 + (1 - b);
                    if (owner != self || count == 4) continue;
                    boolean diagonal = mask == 0b1001 || mask == 0b0110;
                    if (simplified && count == 2 && !diagonal) continue; // flat face, not a corner

                    float x1, y1, z1;
                    switch (axis) {
                        case 0 -> { x1 = x; y1 = y + a; z1 = z + b; }
                        case 1 -> { x1 = x + a; y1 = y; z1 = z + b; }
                        default -> { x1 = x + a; y1 = y + b; z1 = z; }
                    }
                    float ox = grid.minX(), oy = grid.minY(), oz = grid.minZ();
                    out.add(x1 + ox); out.add(y1 + oy); out.add(z1 + oz);
                    out.add(x1 + ox + (axis == 0 ? 1 : 0)); out.add(y1 + oy + (axis == 1 ? 1 : 0)); out.add(z1 + oz + (axis == 2 ? 1 : 0));
                }
            }
        }
    }
}
