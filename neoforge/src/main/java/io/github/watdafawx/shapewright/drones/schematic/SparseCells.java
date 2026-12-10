package io.github.watdafawx.shapewright.drones.schematic;

/**
 * A schematic's cells, stored the way Minecraft stores chunks: in 16x16x16 sections, where a section with no blocks
 * takes no memory at all. Big builds are mostly air (a 392 x 262 x 392 outpost is 40M cells but 480K blocks, in 11%
 * of its sections), so this costs memory for the blocks, not for the bounding box.
 * <p>
 * Cells keep the same y-major index as the old dense grid, {@code i = (y * sizeZ + z) * sizeX + x}, so the build code's
 * cursors and bit sets work unchanged: walking up from 0 still goes bottom-up, layer by layer. A value is a palette
 * index, or {@link #AIR}.
 * <p>
 * Immutable once built ({@link Builder#build()}); safe to read from any thread.
 */
public final class SparseCells {

    public static final short AIR = -1;

    private static final int SHIFT = 4;
    private static final int SIZE = 1 << SHIFT;
    private static final int MASK = SIZE - 1;
    private static final int SECTION_CELLS = SIZE * SIZE * SIZE;

    private final int sizeX, sizeY, sizeZ;
    /** Section counts per axis. */
    private final int secX, secY, secZ;
    /** Index {@code (sy * secZ + sz) * secX + sx}; null = all air. Inside a section: {@code (ly * 16 + lz) * 16 + lx}. */
    private final short[][] sections;
    /** Per (section y, section z) row: true if every section along x is empty, so a scan can skip 16 rows at once. */
    private final boolean[] emptyRows;
    private final int volume;

    private SparseCells(int sizeX, int sizeY, int sizeZ, short[][] sections) {
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
        this.secX = sections(sizeX);
        this.secY = sections(sizeY);
        this.secZ = sections(sizeZ);
        this.sections = sections;
        this.volume = sizeX * sizeY * sizeZ;
        this.emptyRows = new boolean[this.secY * this.secZ];
        for (int row = 0; row < this.emptyRows.length; row++) {
            boolean empty = true;
            for (int sx = 0; sx < this.secX && empty; sx++) empty = sections[row * this.secX + sx] == null;
            this.emptyRows[row] = empty;
        }
    }

    private static int sections(int size) {
        return (size + MASK) >> SHIFT;
    }

    public int volume() { return this.volume; }
    public int sizeX() { return this.sizeX; }
    public int sizeY() { return this.sizeY; }
    public int sizeZ() { return this.sizeZ; }

    /** Sections that hold at least one block. */
    public int occupiedSections() {
        int n = 0;
        for (short[] section : this.sections) if (section != null) n++;
        return n;
    }

    /** Palette index of a cell, or {@link #AIR}. */
    public short get(int cell) {
        int x = cell % this.sizeX;
        int rest = cell / this.sizeX;
        int z = rest % this.sizeZ;
        int y = rest / this.sizeZ;
        return get(x, y, z);
    }

    /** Palette index at local (x, y, z), which must be inside the schematic. */
    public short get(int x, int y, int z) {
        short[] section = this.sections[((y >> SHIFT) * this.secZ + (z >> SHIFT)) * this.secX + (x >> SHIFT)];
        return section == null ? AIR : section[(((y & MASK) << SHIFT) | (z & MASK)) << SHIFT | (x & MASK)];
    }

    /**
     * The first cell at or after {@code from} that holds a block, or -1 if there is none. Skips empty sections a
     * section at a time and empty section rows sixteen rows at a time, so walking every block of a mostly empty
     * schematic costs about as much as its blocks, not its volume.
     */
    public int nextBlock(int from) {
        if (from < 0) from = 0;
        if (from >= this.volume) return -1;
        int x = from % this.sizeX;
        int rest = from / this.sizeX;
        int z = rest % this.sizeZ;
        int y = rest / this.sizeZ;
        while (y < this.sizeY) {
            int rowBase = (y >> SHIFT) * this.secZ + (z >> SHIFT);
            if (this.emptyRows[rowBase]) {
                // Nothing in this whole 16-row strip of the layer: jump to the next section boundary in z.
                x = 0;
                z = (z | MASK) + 1;
                if (z >= this.sizeZ) { z = 0; y++; }
                continue;
            }
            int sectionRow = rowBase * this.secX;
            int inSectionRow = ((y & MASK) << SHIFT | (z & MASK)) << SHIFT;
            while (x < this.sizeX) {
                short[] section = this.sections[sectionRow + (x >> SHIFT)];
                if (section == null) {
                    x = (x | MASK) + 1;
                    continue;
                }
                int end = Math.min(this.sizeX, (x | MASK) + 1);
                for (; x < end; x++) {
                    if (section[inSectionRow | (x & MASK)] >= 0) return (y * this.sizeZ + z) * this.sizeX + x;
                }
            }
            x = 0;
            if (++z >= this.sizeZ) { z = 0; y++; }
        }
        return -1;
    }

    /** Builds a {@link SparseCells}; sections are created on the first block written into them. Not thread-safe. */
    public static final class Builder {
        private final int sizeX, sizeY, sizeZ, secX, secZ;
        private final short[][] sections;

        public Builder(int sizeX, int sizeY, int sizeZ) {
            this.sizeX = sizeX;
            this.sizeY = sizeY;
            this.sizeZ = sizeZ;
            this.secX = sections(sizeX);
            this.secZ = sections(sizeZ);
            this.sections = new short[(int) ((long) this.secX * sections(sizeY) * this.secZ)][];
        }

        /** Sets local (x, y, z), inside the schematic, to a palette index ({@link #AIR} clears it). */
        public void set(int x, int y, int z, short value) {
            int index = ((y >> SHIFT) * this.secZ + (z >> SHIFT)) * this.secX + (x >> SHIFT);
            short[] section = this.sections[index];
            if (section == null) {
                if (value < 0) return;
                section = new short[SECTION_CELLS];
                java.util.Arrays.fill(section, AIR);
                this.sections[index] = section;
            }
            section[(((y & MASK) << SHIFT) | (z & MASK)) << SHIFT | (x & MASK)] = value;
        }

        public short get(int x, int y, int z) {
            short[] section = this.sections[((y >> SHIFT) * this.secZ + (z >> SHIFT)) * this.secX + (x >> SHIFT)];
            return section == null ? AIR : section[(((y & MASK) << SHIFT) | (z & MASK)) << SHIFT | (x & MASK)];
        }

        public int sizeX() { return this.sizeX; }
        public int sizeY() { return this.sizeY; }
        public int sizeZ() { return this.sizeZ; }

        public SparseCells build() {
            // Sections that ended up all air (a block written, then cleared) are dropped again.
            for (int i = 0; i < this.sections.length; i++) {
                short[] section = this.sections[i];
                if (section == null) continue;
                boolean empty = true;
                for (short v : section) if (v >= 0) { empty = false; break; }
                if (empty) this.sections[i] = null;
            }
            return new SparseCells(this.sizeX, this.sizeY, this.sizeZ, this.sections);
        }
    }
}
