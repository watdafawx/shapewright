package io.github.watdafawx.shapewright.living.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/** The hammer's own long reach: everything is worked out from where the player looks right now. */
final class Aim {

    static final double REACH = 96;

    /** Eye position and unit look direction. */
    record Ray(Vec3 from, Vec3 dir) {
        Vec3 at(double t) {
            return from.add(dir.scale(t));
        }
    }

    /**
     * @param hit  the block face looked at, or null when only sky is in reach
     * @param cell where a build point would go: the cell in front of the face, or on the fallback plane
     */
    record Target(@Nullable BlockHitResult hit, BlockPos cell, Vec3 point) {}

    private Aim() {}

    static @Nullable Ray ray(float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return null;
        return new Ray(mc.player.getEyePosition(partialTick), mc.player.getViewVector(partialTick).normalize());
    }

    static @Nullable Ray ray() {
        return ray(1f);
    }

    /** First block face along the ray, skipping cells {@code skip} says to look through. */
    static @Nullable BlockHitResult clip(Ray ray, double reach, @Nullable Predicate<BlockPos> skip) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return null;
        Vec3 to = ray.at(reach);
        BlockGetter level = mc.level;
        return BlockGetter.traverseBlocks(ray.from(), to, ray, (r, pos) -> {
            if (skip != null && skip.test(pos)) return null;
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) return null;
            VoxelShape shape = state.getShape(level, pos);
            if (shape.isEmpty()) return null;
            return level.clipWithInteractionOverride(r.from(), to, pos, shape, state);
        }, r -> null);
    }

    /**
     * Where a draw tool or a dragged point goes. On a miss (sky, or out of reach) the point lands where the ray
     * crosses the level {@code planeY}, so a bridge can be drawn out over a gap.
     */
    static @Nullable Target target(Ray ray, @Nullable Predicate<BlockPos> skip, @Nullable Integer planeY) {
        BlockHitResult hit = clip(ray, REACH, skip);
        if (hit != null) {
            BlockPos cell = hit.getBlockPos().relative(hit.getDirection());
            return new Target(hit, cell, hit.getLocation());
        }
        if (planeY == null || Math.abs(ray.dir().y) < 1e-4) return null;
        double t = (planeY - ray.from().y) / ray.dir().y;
        if (t <= 0 || t > REACH * 1.5) return null;
        Vec3 p = ray.at(t);
        return new Target(null, BlockPos.containing(p.x, planeY, p.z), p);
    }

    /** The build whose block the ray meets first, if nothing solid is in the way. */
    record BuildHit(UUID id, BlockPos cell, Vec3 point) {}

    static @Nullable BuildHit build(Ray ray) {
        if (Builds.isEmpty()) return null;
        BlockHitResult world = clip(ray, REACH, null);
        double limit = world == null ? REACH : world.getLocation().distanceTo(ray.from()) + 0.75;
        // Step cell by cell (Amanatides & Woo) through the build index
        Vec3 o = ray.from(), d = ray.dir();
        int x = floor(o.x), y = floor(o.y), z = floor(o.z);
        int sx = (int) Math.signum(d.x), sy = (int) Math.signum(d.y), sz = (int) Math.signum(d.z);
        double tdx = sx == 0 ? Double.MAX_VALUE : Math.abs(1 / d.x);
        double tdy = sy == 0 ? Double.MAX_VALUE : Math.abs(1 / d.y);
        double tdz = sz == 0 ? Double.MAX_VALUE : Math.abs(1 / d.z);
        double tx = sx == 0 ? Double.MAX_VALUE : ((sx > 0 ? x + 1 - o.x : o.x - x) * tdx);
        double ty = sy == 0 ? Double.MAX_VALUE : ((sy > 0 ? y + 1 - o.y : o.y - y) * tdy);
        double tz = sz == 0 ? Double.MAX_VALUE : ((sz > 0 ? z + 1 - o.z : o.z - z) * tdz);
        double t = 0;
        BlockPos.MutableBlockPos cell = new BlockPos.MutableBlockPos();
        for (int i = 0; i < 512 && t <= limit; i++) {
            UUID id = Builds.at(cell.set(x, y, z));
            if (id != null) return new BuildHit(id, cell.immutable(), ray.at(t));
            if (tx < ty && tx < tz) { x += sx; t = tx; tx += tdx; }
            else if (ty < tz) { y += sy; t = ty; ty += tdy; }
            else { z += sz; t = tz; tz += tdz; }
        }
        return null;
    }

    /** How far (in blocks, at that distance) the ray passes from {@code p}, or MAX when it is behind. */
    static double miss(Ray ray, Vec3 p) {
        Vec3 rel = p.subtract(ray.from());
        double along = rel.dot(ray.dir());
        if (along <= 0) return Double.MAX_VALUE;
        return rel.subtract(ray.dir().scale(along)).length();
    }

    /** Where the ray comes closest to the vertical line through {@code p}: the height to use for a lift. */
    static double heightOnVertical(Ray ray, Vec3 p) {
        // Closest points between the ray and the line p + s*(0,1,0)
        Vec3 w = ray.from().subtract(p);
        Vec3 d = ray.dir();
        double b = d.y, dd = 1, e = w.y, dw = d.dot(w);
        double denom = dd - b * b;
        if (denom < 1e-6) return p.y;
        double t = (b * e - dw) / denom; // along the ray
        if (t <= 0) return p.y;
        return p.y + (e - b * dw) / denom;
    }

    static Direction facing(Ray ray) {
        return Direction.getNearest(ray.dir().x, 0, ray.dir().z);
    }

    private static int floor(double v) {
        return (int) Math.floor(v);
    }

    static Predicate<BlockPos> inside(Set<BlockPos> cells) {
        return cells::contains;
    }
}
