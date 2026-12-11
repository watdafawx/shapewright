package io.github.watdafawx.shapewright.living.gen;

import io.github.watdafawx.shapewright.living.Piece;
import io.github.watdafawx.shapewright.living.Plan;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Where a generator collects its pieces and headroom. */
public final class Canvas {

    private final Map<BlockPos, Piece> pieces = new HashMap<>();
    private final Set<BlockPos> clear = new LinkedHashSet<>();

    public void set(int x, int y, int z, Piece piece) {
        if (piece == null) pieces.remove(new BlockPos(x, y, z));
        else pieces.put(new BlockPos(x, y, z), piece);
    }

    /** Places only where nothing is yet. */
    public void add(int x, int y, int z, Piece piece) {
        if (piece != null) pieces.putIfAbsent(new BlockPos(x, y, z), piece);
    }

    public Piece get(int x, int y, int z) {
        return pieces.get(new BlockPos(x, y, z));
    }

    public void remove(int x, int y, int z) {
        pieces.remove(new BlockPos(x, y, z));
    }

    public void column(int x, int z, int from, int to, Piece piece) {
        for (int y = from; y <= to; y++) set(x, y, z, piece);
    }

    public void clear(int x, int y, int z) {
        clear.add(new BlockPos(x, y, z));
    }

    /** Ground up, then by x and z: the same for every run, and a sensible order to place in. */
    public Plan plan() {
        List<BlockPos> order = new ArrayList<>(pieces.keySet());
        order.sort(ORDER);
        Map<BlockPos, Piece> out = new LinkedHashMap<>();
        for (BlockPos p : order) out.put(p, pieces.get(p));
        List<BlockPos> air = new ArrayList<>();
        for (BlockPos p : clear) if (!pieces.containsKey(p)) air.add(p);
        air.sort(ORDER);
        return new Plan(out, new LinkedHashSet<>(air));
    }

    private static final Comparator<BlockPos> ORDER =
            Comparator.<BlockPos>comparingInt(p -> p.getY()).thenComparingInt(p -> p.getX()).thenComparingInt(p -> p.getZ());

    static int hash(int x, int y, int z) {
        long h = (long) (x * 3129871) ^ (long) z * 116129781L ^ (long) y;
        h = h * h * 42317861L + h * 11L;
        return (int) (h >> 16) & 0x7fffffff;
    }

    static Direction horizontal(int i) {
        return switch (Math.floorMod(i, 4)) {
            case 0 -> Direction.NORTH;
            case 1 -> Direction.EAST;
            case 2 -> Direction.SOUTH;
            default -> Direction.WEST;
        };
    }

    /** The underside of an arch {@code 2 * r} wide whose crown is {@code rise} above its springing, at {@code u} from its middle. */
    static double intrados(double u, double r, double rise, double crown) {
        double q = Math.min(1, Math.abs(u) / r);
        return crown - rise + rise * Math.sqrt(1 - q * q);
    }

    /**
     * One cell under an arch: solid above the curve, an upside-down stair (its lower quarter on the side the
     * arch comes down, {@code toward}) where the curve passes through, open below.
     */
    static Piece arch(double u, double r, double rise, double crown, int y, Direction toward) {
        double au = Math.abs(u);
        double outer = intrados(Math.min(au + 0.5, r), r, rise, crown) - y;
        double inner = intrados(Math.max(au - 0.5, 0), r, rise, crown) - y;
        if (inner <= 0.05) return Piece.BASE;
        if (outer <= 0.55) return Piece.stairs(toward, true);
        if (outer <= 0.85) return Piece.slab(true);
        return null;
    }

    /** Arch rise for a half span: whole blocks, so the springing is level with a block joint. */
    static double rise(double r, int max) {
        return Math.max(0, Math.min(Math.floor(r + 1e-6), max));
    }
}
