package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.shapewright.editor.EditorMath;
import io.github.watdafawx.shapewright.editor.Voxels;
import io.github.watdafawx.shapewright.editor.Wand;
import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.function.BiFunction;

/** What the wand and the lasso pick out of the world. */
final class Picker {

    /** What counts as like the block clicked. */
    enum Match { BLOCK, STATE, SOLID }

    /** Blocks one click or loop may take. */
    static final int MOST = 200_000;
    /** Rays a lasso casts at most: a big loop casts them farther apart. */
    private static final int RAYS = 30_000;

    private Picker() {}

    static Wand.Result wand(ClientLevel level, BlockPos start, Match match, Wand.Reach reach, boolean surface, int limit) {
        BlockState picked = level.getBlockState(start);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(), beside = new BlockPos.MutableBlockPos();
        // A surface climbs by edges, so touching sides alone would stop at every step
        Wand.Reach used = surface && reach == Wand.Reach.FACES ? Wand.Reach.CORNERS : reach;
        return Wand.flood(start.getX(), start.getY(), start.getZ(), used, (x, y, z) -> {
            if (level.isOutsideBuildHeight(y) || !level.hasChunk(x >> 4, z >> 4)) return false;
            BlockState state = level.getBlockState(pos.set(x, y, z));
            boolean like = switch (match) {
                case BLOCK -> state.is(picked.getBlock());
                case STATE -> state == picked;
                case SOLID -> !state.isAir() && !state.canBeReplaced();
            };
            return like && (!surface || onSurface(level, pos, beside));
        }, limit);
    }

    /** Whether any side of the block shows. The underside of the world is not one: nothing is down there. */
    static boolean onSurface(ClientLevel level, BlockPos pos, BlockPos.MutableBlockPos beside) {
        for (Direction side : Direction.values()) {
            beside.setWithOffset(pos, side);
            if (beside.getY() >= level.getMinBuildHeight()
                    && !level.getBlockState(beside).isSolidRender(level, beside)) return true;
        }
        return false;
    }

    /**
     * The blocks seen inside a loop drawn on screen, and behind them as deep as asked.
     *
     * @param points screen positions as x, y, x, y...
     * @param ray    the ray under a screen position
     * @param clip   what a ray from the camera hits
     * @param depth  blocks along the view, 1 being only the ones seen
     * @return null when the loop encloses nothing
     */
    static @Nullable Voxels lasso(ClientLevel level, DoubleArrayList points, Vec3 from,
                                  BiFunction<Double, Double, Vec3> ray,
                                  BiFunction<Double, Double, @Nullable BlockHitResult> clip, int depth) {
        int count = points.size() / 2;
        if (count < 3) return null;
        double[] xs = new double[count], ys = new double[count];
        double left = Double.MAX_VALUE, top = Double.MAX_VALUE, right = -Double.MAX_VALUE, bottom = -Double.MAX_VALUE;
        for (int i = 0; i < count; i++) {
            xs[i] = points.getDouble(i * 2);
            ys[i] = points.getDouble(i * 2 + 1);
            left = Math.min(left, xs[i]);
            right = Math.max(right, xs[i]);
            top = Math.min(top, ys[i]);
            bottom = Math.max(bottom, ys[i]);
        }
        double cell = Math.max(1.5, Math.sqrt((right - left) * (bottom - top) / RAYS));
        Voxels found = new Voxels();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (double y = top + cell / 2; y < bottom && found.size() < MOST; y += cell) {
            for (double x = left + cell / 2; x < right && found.size() < MOST; x += cell) {
                if (!EditorMath.inPolygon(x, y, xs, ys, count)) continue;
                BlockHitResult hit = clip.apply(x, y);
                if (hit == null) continue;
                BlockPos seen = hit.getBlockPos();
                found.add(seen.getX(), seen.getY(), seen.getZ());
                if (depth <= 1) continue;
                Vec3 dir = ray.apply(x, y);
                double start = hit.getLocation().distanceTo(from) + 0.01;
                for (double t = start; t <= start + depth - 1 && found.size() < MOST; t += 0.25) {
                    pos.set(from.x + dir.x * t, from.y + dir.y * t, from.z + dir.z * t);
                    if (!level.isOutsideBuildHeight(pos) && !level.getBlockState(pos).isAir()) {
                        found.add(pos.getX(), pos.getY(), pos.getZ());
                    }
                }
            }
        }
        return found.isEmpty() ? null : found;
    }
}
