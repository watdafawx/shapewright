package io.github.watdafawx.shapewright.editor.path;

import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.Mix;
import io.github.watdafawx.shapewright.editor.StepMaterial;
import io.github.watdafawx.shapewright.editor.SurfaceSteps;
import io.github.watdafawx.shapewright.editor.brush.Terrain;
import io.github.watdafawx.shapewright.shape.PathCurve;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Which blocks a path changes. The client runs it for the preview and the server to build, from the same
 * points and settings, so what is shown is what is done.
 */
public final class PathPlan {

    public static final int MAX_POINTS = 64, MAX_LENGTH = 2000;
    /** How far over the ground trees are looked for. */
    private static final int CLEAR_HEIGHT = 40;

    /**
     * @param blocks what goes where, keyed by {@link BlockPos#asLong} position, as block state ids
     */
    public record Plan(Long2IntLinkedOpenHashMap blocks) {}

    private final PathSettings settings;
    private final Mix mix;
    private final Mask mask;
    private final Mask.World world;
    private final int bottom, top, most;
    private final Long2IntLinkedOpenHashMap out = new Long2IntLinkedOpenHashMap();
    private final BlockPos first;

    private PathPlan(List<BlockPos> points, PathSettings settings, Mix mix, Mask mask, Mask.World world, int bottom,
                     int top, int most) {
        this.settings = settings;
        this.mix = mix;
        this.mask = mask;
        this.world = world;
        this.bottom = bottom;
        this.top = top;
        this.most = most;
        first = points.getFirst();
    }

    /**
     * @param world  the world before the path; its ground is what a road follows
     * @param bottom the lowest block that may be built (likewise {@code top}, the highest)
     * @param most   blocks a path may change
     * @return null when the path is too long or would change more than that
     */
    public static Plan plan(List<BlockPos> points, PathSettings settings, Mix mix, Mask mask, Mask.World world,
                            int bottom, int top, int most) {
        if (points.size() < 2 || points.size() > MAX_POINTS || length(points) > MAX_LENGTH) return null;
        PathPlan plan = new PathPlan(points, settings, mix, mask, world, bottom, top, most);
        boolean fits = settings.mode() == PathSettings.Mode.ROAD ? plan.road(points) : plan.tube(points);
        return fits ? new Plan(plan.out) : null;
    }

    /** Straight from point to point; the curve is a little longer. */
    public static double length(List<BlockPos> points) {
        double length = 0;
        for (int i = 1; i < points.size(); i++) length += Math.sqrt(points.get(i - 1).distSqr(points.get(i)));
        return length;
    }

    /** The curve through the points as places {@code {x, y, z}} about {@code spacing} apart. */
    public static List<double[]> curve(List<BlockPos> points, double spacing, double sag) {
        List<double[]> middles = new ArrayList<>();
        for (BlockPos p : points) middles.add(new double[]{p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5});
        List<double[]> samples = new ArrayList<>();
        for (int i = 0; i + 1 < middles.size(); i++) {
            int steps = (int) Math.max(1, Math.ceil(Math.sqrt(points.get(i).distSqr(points.get(i + 1))) / spacing));
            for (int step = 0; step <= steps; step++) {
                double t = (double) step / steps;
                double[] at = PathCurve.at(middles, i, t);
                at[1] -= sag * 4 * t * (1 - t);
                samples.add(at);
            }
        }
        return samples;
    }

    /** A column near the road: how far from the middle, and how high the path is there. */
    private record Near(double distance, double height) {}

    private boolean road(List<BlockPos> points) {
        double half = settings.width() / 2.0;
        double reach = half + (settings.level() ? settings.blend() : 0);
        // A narrow road needs samples close together, or its edge would have notches
        double spacing = Math.max(0.25, Math.min(1.5, half / 4));
        Long2ObjectLinkedOpenHashMap<Near> columns = new Long2ObjectLinkedOpenHashMap<>();
        int around = (int) Math.ceil(reach);
        for (double[] at : curve(points, spacing, 0)) {
            int cx = (int) Math.floor(at[0]), cz = (int) Math.floor(at[2]);
            for (int x = cx - around; x <= cx + around; x++) {
                for (int z = cz - around; z <= cz + around; z++) {
                    double far = Math.hypot(x + 0.5 - at[0], z + 0.5 - at[2]);
                    if (far > reach) continue;
                    long key = BlockPos.asLong(x, 0, z);
                    Near near = columns.get(key);
                    if (near == null || far < near.distance) columns.put(key, new Near(far, at[1]));
                }
            }
            if (columns.size() > most) return false;
        }
        StepContext steps = settings.steps() ? buildStepContext(columns, half) : null;
        for (var entry : columns.long2ObjectEntrySet()) {
            column(BlockPos.getX(entry.getLongKey()), BlockPos.getZ(entry.getLongKey()), entry.getValue(), half, steps);
            if (out.size() > most) return false;
        }
        return true;
    }

    /** Precomputed road-surface heights and material fallbacks for slab/stair finishing. */
    private record StepContext(SurfaceSteps.HeightField field, @Nullable StepMaterial fallbackSlab,
                               @Nullable StepMaterial fallbackStairs) {}

    private @Nullable StepContext buildStepContext(Long2ObjectLinkedOpenHashMap<Near> columns, double half) {
        if (mix.isEmpty()) return null;
        StepMaterial fallbackSlab = null, fallbackStairs = null;
        for (int stateId : mix.states()) {
            StepMaterial mat = StepMaterial.of(Block.stateById(stateId).getBlock());
            if (fallbackSlab == null && mat.hasSlab()) fallbackSlab = mat;
            if (fallbackStairs == null && mat.hasStairs()) fallbackStairs = mat;
        }
        if (fallbackSlab == null && fallbackStairs == null) return null;
        Long2DoubleOpenHashMap heights = new Long2DoubleOpenHashMap();
        heights.defaultReturnValue(Double.NaN);
        for (var entry : columns.long2ObjectEntrySet()) {
            Near near = entry.getValue();
            if (near.distance > half) continue;
            long key = entry.getLongKey();
            int x = BlockPos.getX(key), z = BlockPos.getZ(key);
            int ground = world.ground(x, z);
            if (ground == Mask.NO_GROUND || !mask.test(world, x, ground, z)) continue;
            double h = settings.level() ? Math.clamp(near.height - 0.5, bottom, top) : ground;
            heights.put(key, h);
        }
        return new StepContext((x, z) -> heights.get(BlockPos.asLong(x, 0, z)), fallbackSlab, fallbackStairs);
    }

    private void column(int x, int z, Near near, double half, @Nullable StepContext steps) {
        int ground = world.ground(x, z);
        if (ground == Mask.NO_GROUND || !mask.test(world, x, ground, z)) return;
        boolean on = near.distance <= half;
        int target = ground;
        SurfaceSteps.Step step = on && steps != null
                ? SurfaceSteps.step(steps.field(), x, z, steps.fallbackSlab() != null, steps.fallbackStairs() != null)
                : null;
        if (step != null) {
            target = Math.max(bottom, Math.min(top, step.y()));
        } else if (settings.level()) {
            int path = (int) Math.round(near.height - 0.5);
            if (on) {
                target = path;
            } else {
                double t = Math.min(1, (near.distance - half) / Math.max(1, settings.blend()));
                target = (int) Math.round(path + (ground - path) * t * t * (3 - 2 * t));
            }
            target = Math.max(bottom, Math.min(top, target));
        }
        BlockState surface = world.state(x, ground, z), below = world.state(x, ground - 1, z);
        BlockState sub = Terrain.isNatural(below) ? below
                : surface.is(Blocks.GRASS_BLOCK) ? Blocks.DIRT.defaultBlockState() : surface;
        if (surface.is(Blocks.GRASS_BLOCK)) surface = Blocks.GRASS_BLOCK.defaultBlockState(); // without its snow
        if (on && !mix.isEmpty()) {
            BlockState picked = Block.stateById(mix.pick(x, target, z, x - first.getX(), z - first.getZ(), 0.5));
            surface = step != null ? steppedSurface(picked, step, steps) : picked;
        } else if (target == ground) {
            surface = null; // nothing to do to it
        }

        for (int y = ground; y < target; y++) put(x, y, z, sub);
        for (int y = ground; y > target; y--) put(x, y, z, Blocks.AIR.defaultBlockState());
        if (surface != null) put(x, target, z, surface);

        // Trees go where the road is or the ground moved; grass that stood on moved ground goes anyway
        boolean clear = settings.clearPlants() && (on || target != ground);
        if (!clear && target == ground) return;
        for (int y = Math.max(ground, target) + 1; y <= Math.min(top, ground + CLEAR_HEIGHT); y++) {
            BlockState state = world.state(x, y, z);
            if (clear ? Terrain.isVegetation(state) : Terrain.isPlant(state)) put(x, y, z, Blocks.AIR.defaultBlockState());
            else if (!clear || !state.isAir()) break;
        }
    }

    private static BlockState steppedSurface(BlockState picked, SurfaceSteps.Step step, StepContext steps) {
        StepMaterial mat = StepMaterial.of(picked.getBlock());
        return switch (step.kind()) {
            case FULL -> picked.getBlock() instanceof SlabBlock || picked.getBlock() instanceof StairBlock
                    ? mat.fullState() : picked;
            case SLAB -> mat.hasSlab() ? mat.state(step)
                    : steps.fallbackSlab() != null ? steps.fallbackSlab().state(step) : picked;
            case STAIR -> mat.hasStairs() ? mat.state(step)
                    : steps.fallbackStairs() != null ? steps.fallbackStairs().state(step) : picked;
        };
    }

    private boolean tube(List<BlockPos> points) {
        if (mix.isEmpty()) return true;
        double radius = settings.width() / 2.0;
        if (length(points) * Math.max(1, Math.PI * radius * radius) > most * 2.0) return false;
        // A thin line must not skip corners; a fat one overlaps itself anyway
        double spacing = Math.max(0.25, radius / 5);
        int around = (int) Math.ceil(radius);
        List<double[]> samples = curve(points, spacing, settings.sag());
        double low = Double.MAX_VALUE, high = -Double.MAX_VALUE;
        for (double[] at : samples) {
            low = Math.min(low, at[1] - radius);
            high = Math.max(high, at[1] + radius);
        }
        double span = Math.max(1, high - low);
        for (double[] at : samples) {
            double px = at[0], py = at[1] + settings.offset(), pz = at[2];
            int cx = (int) Math.floor(px), cy = (int) Math.floor(py), cz = (int) Math.floor(pz);
            if (settings.width() == 1) {
                line(cx, cy, cz, (at[1] - low) / span);
            } else {
                for (int x = cx - around; x <= cx + around; x++) {
                    for (int y = cy - around; y <= cy + around; y++) {
                        for (int z = cz - around; z <= cz + around; z++) {
                            double dx = x + 0.5 - px, dy = y + 0.5 - py, dz = z + 0.5 - pz;
                            if (dx * dx + dy * dy + dz * dz <= radius * radius) line(x, y, z, (at[1] - low) / span);
                        }
                    }
                }
            }
            if (out.size() > most) return false;
        }
        return true;
    }

    /** One block of a tube. */
    private void line(int x, int y, int z, double up) {
        if (y < bottom || y > top || out.containsKey(BlockPos.asLong(x, y, z))) return;
        BlockState old = world.state(x, y, z);
        if (!settings.replace() && !old.canBeReplaced()) return;
        if (!mask.test(world, x, y, z)) return;
        put(x, y, z, Block.stateById(mix.pick(x, y, z, x - first.getX(), z - first.getZ(), Math.min(0.999999, up))));
    }

    private void put(int x, int y, int z, BlockState state) {
        if (y < bottom || y > top || world.state(x, y, z) == state) return;
        out.put(BlockPos.asLong(x, y, z), Block.getId(state));
    }
}
