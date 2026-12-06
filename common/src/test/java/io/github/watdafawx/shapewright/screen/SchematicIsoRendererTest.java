package io.github.watdafawx.shapewright.screen;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class SchematicIsoRendererTest {

    @TempDir
    Path tmp;

    @Test
    void rendersSpongeSchemWithNonEmptyPixels() throws IOException {
        Path file = tmp.resolve("house.schem");
        CompoundTag root = new CompoundTag();
        root.putShort("Width", (short) 4);
        root.putShort("Height", (short) 4);
        root.putShort("Length", (short) 4);
        CompoundTag palette = new CompoundTag();
        palette.putInt("minecraft:air", 0);
        palette.putInt("minecraft:oak_planks", 1);
        palette.putInt("minecraft:glass", 2);
        root.put("Palette", palette);
        byte[] data = new byte[4 * 4 * 4];
        for (int i = 0; i < data.length; i++) data[i] = (byte) (i % 7 == 0 ? 2 : 1);
        root.putByteArray("BlockData", data);
        NbtIo.writeCompressed(root, file);

        BufferedImage img = SchematicIsoRenderer.render(file, 128, 128);
        assertNotNull(img);
        assertEquals(128, img.getWidth());
        assertEquals(128, img.getHeight());
        assertTrue(countOpaquePixels(img) > 500, "rendered house should have visible pixels");
    }

    @Test
    void rendersLitematicWithNegativeSize() throws IOException {
        Path file = tmp.resolve("tower.litematic");
        ListTag palette = new ListTag();
        palette.add(blockEntry("minecraft:air"));
        palette.add(blockEntry("minecraft:deepslate_bricks"));
        palette.add(blockEntry("minecraft:gold_block"));

        int sx = 3, sy = 6, sz = 3, count = sx * sy * sz, bits = 2;
        long[] words = new long[(count * bits + 63) / 64];
        for (int i = 0; i < count; i++) {
            int v = (i % 5 == 0) ? 2 : 1;
            long bit = (long) i * bits;
            int w = (int) (bit >>> 6), s = (int) (bit & 63);
            words[w] |= (long) v << s;
        }
        CompoundTag region = new CompoundTag();
        region.put("Position", xyz(10, 64, 10));
        region.put("Size", xyz(-sx, sy, -sz));
        region.put("BlockStatePalette", palette);
        region.putLongArray("BlockStates", words);
        CompoundTag regions = new CompoundTag();
        regions.put("Main", region);
        CompoundTag root = new CompoundTag();
        root.put("Regions", regions);
        NbtIo.writeCompressed(root, file);

        BufferedImage img = SchematicIsoRenderer.render(file, 128, 128);
        assertNotNull(img);
        assertTrue(countOpaquePixels(img) > 300, "rendered litematic should have visible pixels");
    }

    @Test
    void rendersVanillaNbtStructure() throws IOException {
        Path file = tmp.resolve("arch.nbt");
        ListTag size = new ListTag();
        size.add(IntTag.valueOf(3));
        size.add(IntTag.valueOf(3));
        size.add(IntTag.valueOf(3));
        ListTag palette = new ListTag();
        palette.add(blockEntry("minecraft:stone_bricks"));
        ListTag blocks = new ListTag();
        for (int y = 0; y < 3; y++) {
            for (int x = 0; x < 3; x++) {
                CompoundTag b = new CompoundTag();
                b.putInt("state", 0);
                ListTag pos = new ListTag();
                pos.add(IntTag.valueOf(x));
                pos.add(IntTag.valueOf(y));
                pos.add(IntTag.valueOf(1));
                b.put("pos", pos);
                blocks.add(b);
            }
        }
        CompoundTag root = new CompoundTag();
        root.put("size", size);
        root.put("palette", palette);
        root.put("blocks", blocks);
        NbtIo.writeCompressed(root, file);

        BufferedImage img = SchematicIsoRenderer.render(file, 128, 128);
        assertNotNull(img);
        assertTrue(countOpaquePixels(img) > 300);
    }

    @Test
    void hugeStructureIsBoundedToMaxGridAndEmptyReturnsNull() throws IOException {
        // Huge 400x20x400 structure with a single block in the middle
        Path huge = tmp.resolve("huge.nbt");
        ListTag size = new ListTag();
        size.add(IntTag.valueOf(400));
        size.add(IntTag.valueOf(20));
        size.add(IntTag.valueOf(400));
        ListTag palette = new ListTag();
        palette.add(blockEntry("minecraft:stone"));
        ListTag blocks = new ListTag();
        CompoundTag b = new CompoundTag();
        b.putInt("state", 0);
        ListTag pos = new ListTag();
        pos.add(IntTag.valueOf(200));
        pos.add(IntTag.valueOf(10));
        pos.add(IntTag.valueOf(200));
        b.put("pos", pos);
        blocks.add(b);
        CompoundTag root = new CompoundTag();
        root.put("size", size);
        root.put("palette", palette);
        root.put("blocks", blocks);
        NbtIo.writeCompressed(root, huge);

        SchematicIsoRenderer.Grid g = SchematicIsoRenderer.readGrid(huge);
        assertNotNull(g);
        assertTrue(g.sx <= 128 && g.sy <= 128 && g.sz <= 128, "grid must be bounded <= 128");
        assertNotNull(SchematicIsoRenderer.renderGrid(g, 128, 128));

        // Empty (all air) schematic returns null
        Path empty = tmp.resolve("empty.schem");
        CompoundTag eRoot = new CompoundTag();
        eRoot.putShort("Width", (short) 2);
        eRoot.putShort("Height", (short) 2);
        eRoot.putShort("Length", (short) 2);
        CompoundTag ePal = new CompoundTag();
        ePal.putInt("minecraft:air", 0);
        eRoot.put("Palette", ePal);
        eRoot.putByteArray("BlockData", new byte[8]);
        NbtIo.writeCompressed(eRoot, empty);
        assertNull(SchematicIsoRenderer.render(empty, 128, 128));
    }

    private static CompoundTag blockEntry(String name) {
        CompoundTag t = new CompoundTag();
        t.putString("Name", name);
        return t;
    }

    private static CompoundTag xyz(int x, int y, int z) {
        CompoundTag t = new CompoundTag();
        t.putInt("x", x);
        t.putInt("y", y);
        t.putInt("z", z);
        return t;
    }

    private static int countOpaquePixels(BufferedImage img) {
        int n = 0;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                if (((img.getRGB(x, y) >>> 24) & 0xFF) > 128) n++;
            }
        }
        return n;
    }
}
