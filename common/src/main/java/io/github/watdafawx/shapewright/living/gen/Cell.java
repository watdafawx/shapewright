package io.github.watdafawx.shapewright.living.gen;

/**
 * A plan-view cell near the path, described by the path sample nearest to it.
 *
 * @param i  nearest sample
 * @param s  distance along the path (3D, as {@link io.github.watdafawx.shapewright.living.LivingPath} measures)
 * @param hs horizontal distance along the path
 * @param y  the path's height there (cell floor)
 * @param d  side offset of the cell centre (positive = left)
 * @param a  along-path offset of the cell centre from the sample
 */
public record Cell(int x, int z, int i, double s, double hs, double y, double d, double a) {

    public long key() {
        return key(x, z);
    }

    public static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xffffffffL);
    }

    /** The block layer the path sits in here. */
    public int base() {
        return (int) Math.floor(y + 0.5);
    }
}
