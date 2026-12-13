package io.github.watdafawx.shapewright.editor;

/**
 * The order an edit walks a box in: layer by layer, and within a layer one chunk at a time, so a piece of
 * work is at most 16 x 16 blocks of one chunk.
 */
public final class Slices {

    /** One piece: a rectangle of one layer, both ends included. */
    public record Slice(int x0, int x1, int y, int z0, int z1) {
        public int blocks() {
            return (x1 - x0 + 1) * (z1 - z0 + 1);
        }
    }

    private final BlockBox box;
    private final boolean topDown;
    private final int chunkX, chunkZ, chunksX, chunksZ;

    public Slices(BlockBox box, boolean topDown) {
        this.box = box;
        this.topDown = topDown;
        chunkX = box.min().getX() >> 4;
        chunkZ = box.min().getZ() >> 4;
        chunksX = (box.max().getX() >> 4) - chunkX + 1;
        chunksZ = (box.max().getZ() >> 4) - chunkZ + 1;
    }

    public long count() {
        return (long) chunksX * chunksZ * box.sizeY();
    }

    public Slice get(long index) {
        long perLayer = (long) chunksX * chunksZ;
        int layer = (int) (index / perLayer), inLayer = (int) (index % perLayer);
        int cx = chunkX + inLayer % chunksX, cz = chunkZ + inLayer / chunksX;
        return new Slice(Math.max(box.min().getX(), cx << 4), Math.min(box.max().getX(), (cx << 4) + 15),
                topDown ? box.max().getY() - layer : box.min().getY() + layer,
                Math.max(box.min().getZ(), cz << 4), Math.min(box.max().getZ(), (cz << 4) + 15));
    }
}
