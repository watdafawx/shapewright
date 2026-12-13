package io.github.watdafawx.shapewright.editor;

/** Which cubes of 4 blocks a dab of the biome brush reaches. Shared by the preview and the server. */
public final class BiomeBrush {

    /** The furthest up and down a dab reaches when it is not the whole height. */
    public static final int MIN_HEIGHT = 4, MAX_HEIGHT = 64;

    public interface Cube {
        /** In cube coordinates: a quarter of block coordinates. */
        void accept(int x, int y, int z);
    }

    private BiomeBrush() {}

    /**
     * Whether the brush at block column (x, z) reaches the column of cubes (cubeX, cubeZ): those whose middle is
     * within the radius, and always the one pointed at.
     */
    public static boolean reaches(int cubeX, int cubeZ, int x, int z, int radius) {
        if (cubeX == x >> 2 && cubeZ == z >> 2) return true;
        double dx = cubeX * 4 + 2 - (x + 0.5), dz = cubeZ * 4 + 2 - (z + 0.5), reach = radius + 0.5;
        return dx * dx + dz * dz <= reach * reach;
    }

    /**
     * The cubes one dab at a block reaches.
     *
     * @param height blocks up and down from y, or 0 for the whole height of the world
     * @param minY   lowest block of the world (likewise {@code maxY}, inclusive)
     */
    public static void cubes(int x, int y, int z, int radius, int height, int minY, int maxY, Cube out) {
        int low = height == 0 ? minY : Math.max(minY, y - height);
        int high = height == 0 ? maxY : Math.min(maxY, y + height);
        for (int cx = x - radius >> 2; cx <= x + radius >> 2; cx++) {
            for (int cz = z - radius >> 2; cz <= z + radius >> 2; cz++) {
                if (!reaches(cx, cz, x, z, radius)) continue;
                for (int cy = low >> 2; cy <= high >> 2; cy++) out.accept(cx, cy, cz);
            }
        }
    }
}
