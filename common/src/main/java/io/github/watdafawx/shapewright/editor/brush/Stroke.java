package io.github.watdafawx.shapewright.editor.brush;

import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.SurfaceSteps;
import io.github.watdafawx.shapewright.palette.PalettePattern;
import it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What a brush stroke does to the height of the ground, column by column. Every height is worked out from
 * what the ground was before the stroke and how much of the brush has passed over, never from what the
 * stroke has already done, so dragging back and forth does not pile up and the preview matches the result.
 * The same math runs for the client's preview and on the server.
 */
public final class Stroke {

    /** No ground here: not loaded, nothing solid, or something built. */
    public static final int NONE = Integer.MIN_VALUE;
    private static final int UNREAD = Integer.MIN_VALUE + 1;

    /** The height of the ground before the stroke, and for masks the blocks around. */
    public interface Ground {
        int height(int x, int z);

        default BlockState state(int x, int y, int z) {
            return Blocks.AIR.defaultBlockState();
        }
    }

    private final BrushSettings settings;
    private final Ground ground;
    private final Long2IntOpenHashMap originals = new Long2IntOpenHashMap();
    /** How much of the brush a column has had: the most for most tools, the sum for raise and lower. */
    private final Long2FloatOpenHashMap weights = new Long2FloatOpenHashMap();

    /** Whether the mask lets a column's ground move, asked once a column. */
    private final Long2BooleanOpenHashMap allowed = new Long2BooleanOpenHashMap();
    private final Mask.World world = new Mask.World() {
        @Override
        public BlockState state(int x, int y, int z) {
            return ground.state(x, y, z);
        }

        @Override
        public int ground(int x, int z) {
            return original(x, z);
        }
    };

    public Stroke(BrushSettings settings, Ground ground) {
        this.settings = settings;
        this.ground = ground;
        originals.defaultReturnValue(UNREAD);
    }

    public static long column(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    public static int x(long column) {
        return (int) (column >> 32);
    }

    public static int z(long column) {
        return (int) column;
    }

    /**
     * How strongly the brush presses {@code distance} from its middle: 1 inside, falling to 0 past the radius.
     * Raise and lower fall off all the way from the middle, so they make rounded hills and hollows.
     */
    float falloff(double distance) {
        double reach = settings.radius() + 0.5;
        if (distance > reach) return 0;
        if (adds()) {
            double t = 1 - distance / reach;
            return (float) (t * t * (3 - 2 * t));
        }
        double full = reach * (1 - 0.75 * settings.natural() / 100);
        if (distance <= full) return 1;
        double t = (reach - distance) / (reach - full);
        return (float) (t * t * (3 - 2 * t));
    }

    private boolean adds() {
        return settings.tool() == BrushTool.RAISE || settings.tool() == BrushTool.LOWER;
    }

    /** How far a column looks around itself when it is evened out. */
    private int reach() {
        if (settings.tool() == BrushTool.PAINT) return 0;
        if (settings.tool() == BrushTool.SMOOTH) return 3;
        return settings.smooth() > 0 ? 2 : 0;
    }

    /** The brush was here. Columns whose height may now be different are added to {@code changed}. */
    public void dab(int centreX, int centreZ, LongSet changed) {
        int r = settings.radius();
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                float w = falloff(Math.sqrt(dx * dx + dz * dz));
                if (w <= 0 || outside(centreX + dx, centreZ + dz) || !allows(centreX + dx, centreZ + dz)) continue;
                long key = column(centreX + dx, centreZ + dz);
                if (adds()) weights.addTo(key, w * settings.strength() / 100f);
                else weights.put(key, Math.max(w, weights.get(key)));
                changed.add(key);
            }
        }
        // Evening out or step corner shaping also shifts previously dabbed columns around the new dab
        int refresh = settings.steps() ? Math.max(reach(), 2) : reach();
        int around = r + refresh;
        for (int dx = -around; dx <= around && refresh > 0; dx++) {
            for (int dz = -around; dz <= around; dz++) {
                long key = column(centreX + dx, centreZ + dz);
                if (weights.containsKey(key)) changed.add(key);
            }
        }
    }

    /** A mask holds a column still by the block on top of it. Paint asks block by block instead. */
    private boolean allows(int x, int z) {
        if (settings.mask().isEmpty() || settings.tool() == BrushTool.PAINT) return true;
        long key = column(x, z);
        if (!allowed.containsKey(key)) {
            int top = original(x, z);
            allowed.put(key, top != NONE && settings.mask().test(world, x, top, z));
        }
        return allowed.get(key);
    }

    /** Whether the mask lets the block here be painted. */
    public boolean passes(int x, int y, int z) {
        return settings.mask().isEmpty() || settings.mask().test(world, x, y, z);
    }

    private boolean outside(int x, int z) {
        var box = settings.within();
        return box != null && (x < box.min().getX() || x > box.max().getX() || z < box.min().getZ() || z > box.max().getZ());
    }

    public float weight(int x, int z) {
        return weights.get(column(x, z));
    }

    public int original(int x, int z) {
        long key = column(x, z);
        int height = originals.get(key);
        if (height == UNREAD) {
            height = ground.height(x, z);
            originals.put(key, height);
        }
        return height;
    }

    /** The height before evening out and roughness. */
    private double goal(int x, int z, int original) {
        float w = weights.get(column(x, z));
        return switch (settings.tool()) {
            case FLATTEN -> {
                double level = settings.slope() == null ? settings.targetY() : settings.slope().height(x, z);
                yield original + (level - original) * (settings.flat() / 100.0) * w;
            }
            case RAISE -> original + w;
            case LOWER -> original - w;
            case SMOOTH, PAINT -> original;
        };
    }

    /** Continuous target height before rounding to a whole block, or {@link Double#NaN} when untouched. */
    public double exactTarget(int x, int z) {
        int original = original(x, z);
        float w = weight(x, z);
        if (original == NONE || w <= 0 || settings.tool() == BrushTool.PAINT) return Double.NaN;
        double height = goal(x, z, original);
        // Raise and lower add up past 1; the edge is what one dab makes of this column
        float press = Math.min(1, w);

        int reach = reach();
        double evening = (settings.tool() == BrushTool.SMOOTH ? settings.strength() : settings.smooth()) / 100.0 * press;
        if (reach > 0 && evening > 0) {
            double sum = 0, total = 0;
            for (int dx = -reach; dx <= reach; dx++) {
                for (int dz = -reach; dz <= reach; dz++) {
                    int near = original(x + dx, z + dz);
                    if (near == NONE) continue;
                    double share = (reach + 1 - Math.abs(dx)) * (double) (reach + 1 - Math.abs(dz));
                    sum += goal(x + dx, z + dz, near) * share;
                    total += share;
                }
            }
            height += (sum / total - height) * evening;
        }

        double edge = 4 * press * (1 - press);
        if (edge > 0 && settings.natural() > 0) {
            height += (PalettePattern.valueNoise(x, 0, z, 3) - 0.5) * settings.natural() / 100.0 * 2.5 * edge;
        }
        return height;
    }

    /** Clamped continuous heightfield for {@link SurfaceSteps}, shared by preview and server. */
    public SurfaceSteps.HeightField stepField(int minY, int maxY) {
        return (x, z) -> {
            double h = exactTarget(x, z);
            return Double.isNaN(h) ? Double.NaN : Math.clamp(h, minY, maxY);
        };
    }

    /** Where the column's ground belongs now, or {@link #NONE} when it has none. */
    public int target(int x, int z) {
        double height = exactTarget(x, z);
        return Double.isNaN(height) ? original(x, z) : (int) Math.floor(height + 0.5);
    }
}
