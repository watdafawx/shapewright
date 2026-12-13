package io.github.watdafawx.shapewright.editor;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.properties.StairsShape;
import org.jetbrains.annotations.Nullable;

/**
 * Turns a continuous surface heightfield into full blocks, bottom slabs and bottom stairs.
 * Both the client previews and the server jobs call this so what is shown is what is placed.
 *
 * <p>Height units match block indices: an integer {@code y} is a full block at {@code y} (world top {@code y + 1}),
 * while {@code y - 0.5} is a bottom slab at {@code y} resting on a full block at {@code y - 1}.
 */
public final class SurfaceSteps {

    /** Cardinal directions in deterministic tie-breaking order. */
    private static final Direction[] HORIZONTAL = {Direction.EAST, Direction.WEST, Direction.SOUTH, Direction.NORTH};

    public enum Kind { FULL, SLAB, STAIR }

    /**
     * What sits at the top of a column.
     *
     * @param y      block Y of the top piece (full block, bottom slab, or bottom stair)
     * @param kind   piece shape
     * @param facing uphill direction when {@code kind == STAIR} (unused otherwise)
     * @param shape  straight or corner shape when {@code kind == STAIR}
     */
    public record Step(int y, Kind kind, Direction facing, StairsShape shape) {
        public static Step full(int y) {
            return new Step(y, Kind.FULL, Direction.NORTH, StairsShape.STRAIGHT);
        }

        public static Step slab(int y) {
            return new Step(y, Kind.SLAB, Direction.NORTH, StairsShape.STRAIGHT);
        }

        public static Step stair(int y, Direction facing, StairsShape shape) {
            return new Step(y, Kind.STAIR, facing, shape);
        }
    }

    /** Continuous height at a surface column, or {@link Double#NaN} outside the finished surface. */
    @FunctionalInterface
    public interface HeightField {
        double height(int x, int z);
    }

    private SurfaceSteps() {}

    /** Quantises a continuous height into half-block steps (even = full block, odd = bottom slab above it). */
    public static int halfBlock(double height) {
        return (int) Math.floor(height * 2.0 + 0.5);
    }

    /** Block Y that holds a half-block level {@code q} (works for negative Y as well as positive). */
    public static int blockY(int q) {
        return Math.floorDiv(q + 1, 2);
    }

    /**
     * What piece belongs at {@code (x, z)}, including stair corner shapes where a slope turns.
     * Returns {@code null} when {@code (x, z)} is not part of the surface.
     */
    public static @Nullable Step step(HeightField field, int x, int z, boolean hasSlab, boolean hasStairs) {
        Step base = baseStep(field, x, z, hasSlab, hasStairs);
        if (base == null || base.kind() != Kind.STAIR) return base;
        StairsShape shape = cornerShape(field, x, z, base, hasSlab, hasStairs);
        return shape == base.shape() ? base : Step.stair(base.y(), base.facing(), shape);
    }

    /** Pass 1: block height, full/slab/stair choice, and uphill facing (before corner shaping). */
    private static @Nullable Step baseStep(HeightField field, int x, int z, boolean hasSlab, boolean hasStairs) {
        double h = field.height(x, z);
        if (Double.isNaN(h)) return null;
        if (!hasSlab && !hasStairs) return Step.full((int) Math.floor(h + 0.5));

        int q = hasSlab ? halfBlock(h) : ((int) Math.floor(h + 0.5)) * 2;
        boolean odd = (q & 1) != 0;
        int y = blockY(q);
        if (!hasStairs) return odd ? Step.slab(y) : Step.full(y);

        Direction uphill = stairFacing(field, x, z, h, q, odd, hasSlab);
        if (uphill != null) return Step.stair(y, uphill, StairsShape.STRAIGHT);
        return odd ? Step.slab(y) : Step.full(y);
    }

    /**
     * Picks the uphill facing when this column bridges a full-block jump (2+ half-blocks), or null when a full block
     * or slab already keeps every step at most half a block.
     */
    private static @Nullable Direction stairFacing(HeightField field, int x, int z, double h, int q, boolean odd,
                                                   boolean hasSlab) {
        double hE = field.height(x + 1, z), hW = field.height(x - 1, z);
        double hS = field.height(x, z + 1), hN = field.height(x, z - 1);
        double gx = gradient(h, hE, hW), gz = gradient(h, hS, hN);

        Direction best = null;
        double bestScore = -Double.MAX_VALUE;
        for (Direction dir : HORIZONTAL) {
            double aheadH = neighbor(dir, hE, hW, hS, hN);
            double behindH = neighbor(dir.getOpposite(), hE, hW, hS, hN);
            boolean hasAhead = !Double.isNaN(aheadH), hasBehind = !Double.isNaN(behindH);
            int qAhead = hasAhead ? quantise(aheadH, hasSlab) : q;
            int qBehind = hasBehind ? quantise(behindH, hasSlab) : q;

            boolean bridges;
            if (!odd) {
                // Full block sitting 1+ block above its downhill neighbour: carve the downhill half into a stair.
                bridges = hasBehind && qBehind <= q - 2 && (!hasAhead || qAhead >= q);
            } else {
                // Slab sitting 1+ block below its uphill neighbour: raise the uphill half into a stair.
                bridges = hasAhead && qAhead >= q + 2 && (!hasBehind || qBehind <= q);
            }
            if (!bridges) continue;

            double score = dir.getStepX() * gx + dir.getStepZ() * gz;
            if (score > bestScore + 1e-6) {
                bestScore = score;
                best = dir;
            }
        }
        return best;
    }

    /**
     * Pass 2: corner shapes where stairs meet at a turn (matching vanilla's stair joining rule) or climb diagonally.
     */
    private static StairsShape cornerShape(HeightField field, int x, int z, Step self, boolean hasSlab,
                                           boolean hasStairs) {
        Direction facing = self.facing();
        int y = self.y();

        // 2A: match vanilla StairBlock.getStairsShape against adjacent stairs at the same height.
        Step front = baseStep(field, x + facing.getStepX(), z + facing.getStepZ(), hasSlab, hasStairs);
        if (front != null && front.kind() == Kind.STAIR && front.y() == y
                && front.facing().getAxis() != facing.getAxis()
                && canTakeShape(field, x, z, y, facing, front.facing().getOpposite(), hasSlab, hasStairs)) {
            return front.facing() == facing.getCounterClockWise() ? StairsShape.OUTER_LEFT : StairsShape.OUTER_RIGHT;
        }
        Step back = baseStep(field, x - facing.getStepX(), z - facing.getStepZ(), hasSlab, hasStairs);
        if (back != null && back.kind() == Kind.STAIR && back.y() == y
                && back.facing().getAxis() != facing.getAxis()
                && canTakeShape(field, x, z, y, facing, back.facing(), hasSlab, hasStairs)) {
            return back.facing() == facing.getCounterClockWise() ? StairsShape.INNER_LEFT : StairsShape.INNER_RIGHT;
        }

        // 2B: diagonal slopes where each stair sits alone on its Y layer, but two perpendicular sides step together.
        double h = field.height(x, z);
        int q = quantise(h, hasSlab);
        boolean odd = (q & 1) != 0;
        Direction left = facing.getCounterClockWise(), right = facing.getClockWise();
        double hL = field.height(x + left.getStepX(), z + left.getStepZ());
        double hR = field.height(x + right.getStepX(), z + right.getStepZ());
        boolean hasL = !Double.isNaN(hL), hasR = !Double.isNaN(hR);
        int qL = hasL ? quantise(hL, hasSlab) : q;
        int qR = hasR ? quantise(hR, hasSlab) : q;

        if (!odd) {
            // Both behind and one side drop by a full block: only the opposite uphill quadrant stays high.
            if (hasL && qL <= q - 2 && (!hasR || qR >= q)) return StairsShape.OUTER_RIGHT;
            if (hasR && qR <= q - 2 && (!hasL || qL >= q)) return StairsShape.OUTER_LEFT;
        } else {
            // Both ahead and one side rise by a full block: both uphill sides stay high.
            if (hasR && qR >= q + 2 && (!hasL || qL <= q)) return StairsShape.INNER_RIGHT;
            if (hasL && qL >= q + 2 && (!hasR || qR <= q)) return StairsShape.INNER_LEFT;
        }
        return StairsShape.STRAIGHT;
    }

    /** Vanilla's check: a stair does not fold into a corner if a parallel stair stands on that side. */
    private static boolean canTakeShape(HeightField field, int x, int z, int y, Direction facing, Direction side,
                                        boolean hasSlab, boolean hasStairs) {
        Step beside = baseStep(field, x + side.getStepX(), z + side.getStepZ(), hasSlab, hasStairs);
        return beside == null || beside.kind() != Kind.STAIR || beside.y() != y || beside.facing() != facing;
    }

    private static int quantise(double height, boolean hasSlab) {
        return hasSlab ? halfBlock(height) : ((int) Math.floor(height + 0.5)) * 2;
    }

    private static double gradient(double center, double pos, double neg) {
        boolean hasPos = !Double.isNaN(pos), hasNeg = !Double.isNaN(neg);
        if (hasPos && hasNeg) return (pos - neg) * 0.5;
        if (hasPos) return pos - center;
        if (hasNeg) return center - neg;
        return 0;
    }

    private static double neighbor(Direction dir, double hE, double hW, double hS, double hN) {
        return switch (dir) {
            case EAST -> hE;
            case WEST -> hW;
            case SOUTH -> hS;
            case NORTH -> hN;
            default -> Double.NaN;
        };
    }
}
