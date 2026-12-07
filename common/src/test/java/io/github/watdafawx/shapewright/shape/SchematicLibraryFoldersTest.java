package io.github.watdafawx.shapewright.shape;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The schematic library lists and finds files in subfolders, never leaves its folders, and reads .litematic files. */
class SchematicLibraryFoldersTest {

    @TempDir
    Path tmp;

    private Path touch(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        return Files.writeString(file, "x");
    }

    @Test
    void listsAndFindsNestedFiles() throws IOException {
        Path a = tmp.resolve("a"), b = tmp.resolve("b");
        touch(a.resolve("Top.schem"));
        Path cabin = touch(a.resolve("houses/wood/Cabin.schem"));
        touch(a.resolve("houses/Tower.nbt"));
        touch(a.resolve("houses/Barn.litematic"));
        touch(a.resolve("houses/readme.txt"));
        touch(a.resolve(".hidden/Secret.schem"));
        touch(b.resolve("other/Ship.schem"));
        List<Path> folders = List.of(a, b);

        assertEquals(List.of("houses/Barn.litematic", "houses/Tower.nbt", "houses/wood/Cabin", "other/Ship", "Top"), SchematicLibrary.listIn(folders));
        assertEquals(cabin.toAbsolutePath().normalize(), SchematicLibrary.findIn(folders, "houses/wood/Cabin"));
        assertNotNull(SchematicLibrary.findIn(folders, "houses/Tower.nbt"));
        assertNotNull(SchematicLibrary.findIn(folders, "other/Ship"));
        assertNotNull(SchematicLibrary.findIn(folders, "houses/Barn.litematic"));
        assertNotNull(SchematicLibrary.findIn(folders, "Top"));
    }

    @Test
    void entriesCarryFolderSizeAndPreview() throws IOException {
        Path a = tmp.resolve("a"), b = tmp.resolve("b");
        touch(a.resolve("Loose.schem"));
        touch(a.resolve("Loose.png"));
        touch(a.resolve("Other.schem"));
        touch(a.resolve("Stray.jpg")); // in a library folder itself: not anyone's picture
        Path cabin = touch(a.resolve("JP/Cabin pack/Cabin.litematic"));
        Path shot = touch(a.resolve("JP/Cabin pack/screenshot.JPG"));
        touch(a.resolve("JP/Two/A.schem"));
        Path one = touch(a.resolve("JP/Two/one.png"));
        touch(a.resolve("JP/Two/two.png"));
        Path copy = touch(b.resolve("Loose.schem")); // same name and age as in a: a wins
        Files.setLastModifiedTime(copy, Files.getLastModifiedTime(a.resolve("Loose.schem")));

        List<SchematicLibrary.Entry> e = SchematicLibrary.entriesIn(List.of(a, b));
        assertEquals(List.of("JP/Cabin pack/Cabin.litematic", "JP/Two/A", "Loose", "Other"), e.stream().map(SchematicLibrary.Entry::name).toList());
        assertEquals("JP", e.get(0).folder());
        assertEquals("litematic", e.get(0).ext());
        assertEquals(cabin, e.get(0).file());
        assertEquals(1, e.get(0).bytes());
        assertEquals(shot, e.get(0).preview()); // the folder's only picture
        assertEquals(one, e.get(1).preview()); // multi-image subfolder picks first sorted picture
        assertEquals("", e.get(2).folder());
        assertEquals(a.resolve("Loose.png"), e.get(2).preview());
        assertEquals(a.resolve("Loose.schem"), e.get(2).file());
        assertNull(e.get(3).preview());
    }

    @Test
    void matchesWebPreviewPriorityAndThumbsFallback() throws IOException {
        Path root = tmp.resolve("lib");
        // 1. Cover/preview/thumb beats alphabetically earlier pictures in a subfolder
        touch(root.resolve("Creator/CoverBuild/house.schem"));
        touch(root.resolve("Creator/CoverBuild/01_back.png"));
        Path cover = touch(root.resolve("Creator/CoverBuild/cover.jpg"));

        // 2. Squashed base-name match beats cover
        touch(root.resolve("Creator/NamedBuild/Bloodmoon Abode.schem"));
        touch(root.resolve("Creator/NamedBuild/cover.png"));
        Path named = touch(root.resolve("Creator/NamedBuild/bloodmoon_abode.jpg"));

        // 3. Natural numeric sort: 2.png comes before 10.png
        touch(root.resolve("Creator/NumBuild/tower.schem"));
        touch(root.resolve("Creator/NumBuild/10.png"));
        Path two = touch(root.resolve("Creator/NumBuild/2.png"));

        // 4. Rendered thumbs/<id>.png fallback when no sibling picture exists; thumbs/ is not walked as schematics
        touch(root.resolve("Creator/NoPic/keep.schem"));
        String id = SchematicLibrary.makeWebId("Creator/NoPic/keep.schem");
        Path rendered = touch(root.resolve("thumbs/" + id + ".png"));
        touch(root.resolve("thumbs/ignored.schem"));

        List<SchematicLibrary.Entry> entries = SchematicLibrary.entriesIn(List.of(root));
        assertEquals(List.of(
                "Creator/CoverBuild/house",
                "Creator/NamedBuild/Bloodmoon Abode",
                "Creator/NoPic/keep",
                "Creator/NumBuild/tower"),
                entries.stream().map(SchematicLibrary.Entry::name).toList());
        assertEquals(cover, entries.get(0).preview());
        assertEquals(named, entries.get(1).preview());
        assertEquals(rendered, entries.get(2).preview());
        assertEquals(two, entries.get(3).preview());
    }

    @Test
    void duplicateFormatsShareSiblingRenderedThumb() throws IOException {
        Path root = tmp.resolve("dupes");
        // Same base name (.schem + .litematic)
        touch(root.resolve("Benjimin/Bloodmoon/Bloodmoon Abode.schem"));
        touch(root.resolve("Benjimin/Bloodmoon/Bloodmoon Abode.litematic"));
        Path bloodmoonThumb = touch(root.resolve("thumbs/" + SchematicLibrary.makeWebId("Benjimin/Bloodmoon/Bloodmoon Abode.schem") + ".png"));

        // Format-prefixed names (WorldEdit_* + Litematica_*)
        touch(root.resolve("DiddiHD/Pack/WorldEdit_1000Block.schem"));
        touch(root.resolve("DiddiHD/Pack/Litematica_1000Block.litematic"));
        Path blockThumb = touch(root.resolve("thumbs/" + SchematicLibrary.makeWebId("DiddiHD/Pack/WorldEdit_1000Block.schem") + ".png"));

        List<SchematicLibrary.Entry> entries = SchematicLibrary.entriesIn(List.of(root));
        assertEquals(4, entries.size());
        for (SchematicLibrary.Entry e : entries) {
            if (e.folder().equals("Benjimin")) assertEquals(bloodmoonThumb, e.preview(), e.name());
            else assertEquals(blockThumb, e.preview(), e.name());
        }
    }

    @Test
    void sameNameMeansTheNewestFile() throws IOException {
        Path a = tmp.resolve("a"), b = tmp.resolve("b");
        Path oldA = touch(a.resolve("Tower.schem")), newB = touch(b.resolve("Tower.schem"));
        Path newA = touch(a.resolve("Hut.schem")), oldB = touch(b.resolve("Hut.schem"));
        for (Path old : List.of(oldA, oldB)) Files.setLastModifiedTime(old, FileTime.fromMillis(1_000_000));
        List<Path> folders = List.of(a, b);

        List<SchematicLibrary.Entry> e = SchematicLibrary.entriesIn(folders);
        assertEquals(List.of(newA, newB), e.stream().map(SchematicLibrary.Entry::file).toList());
        assertEquals(newA.toAbsolutePath().normalize(), SchematicLibrary.findIn(folders, "Hut"));
        assertEquals(newB.toAbsolutePath().normalize(), SchematicLibrary.findIn(folders, "Tower"));
    }

    @Test
    void createUploadCopiesAreNotListed() throws IOException {
        Path root = tmp.resolve("schematics");
        touch(root.resolve("Torus.nbt"));
        touch(root.resolve("uploaded/Dev/Torus.nbt"));
        touch(root.resolve("uploaded/Mine.schem")); // not Create's layout: the player's own folder
        List<Path> folders = List.of(root);

        assertEquals(List.of("Torus.nbt", "uploaded/Mine"), SchematicLibrary.listIn(folders));
        assertNotNull(SchematicLibrary.findIn(folders, "uploaded/Dev/Torus.nbt")); // saved designs keep working
    }

    @Test
    void rejectsPathsOutsideTheLibrary() throws IOException {
        Path a = tmp.resolve("a");
        touch(tmp.resolve("Outside.schem"));
        touch(a.resolve("sub/In.schem"));
        List<Path> folders = List.of(a);
        for (String bad : List.of("../Outside", "sub/../../Outside", "sub\\In", "/sub/In", "sub//In", "C:/x", ".hidden/Secret", ""))
            assertNull(SchematicLibrary.findIn(folders, bad), bad);
    }

    private static CompoundTag xyz(int x, int y, int z) {
        CompoundTag t = new CompoundTag();
        t.putInt("x", x); t.putInt("y", y); t.putInt("z", z);
        return t;
    }

    @Test
    void readsLitematicRegions() throws IOException {
        // one region drawn backwards along x (size -3), 5 palette entries so entries are 3 bits and some span two longs
        String[] names = {"minecraft:air", "minecraft:stone", "minecraft:dirt", "minecraft:oak_log", "minecraft:glass"};
        ListTag palette = new ListTag();
        for (String n : names) {
            CompoundTag e = new CompoundTag();
            e.putString("Name", n);
            if (n.equals("minecraft:oak_log")) { CompoundTag props = new CompoundTag(); props.putString("axis", "y"); e.put("Properties", props); }
            palette.add(e);
        }
        int sx = 3, sy = 4, sz = 5, count = sx * sy * sz, bits = 3;
        long[] words = new long[(count * bits + 63) / 64];
        Map<Cell, String> expected = new HashMap<>();
        int i = 0;
        // region min corner = position + size + 1 = (10 - 3 + 1, 64, -2) = (8, 64, -2); the build is 3 x 5, so x/z are centered by 1 and 2
        for (int y = 0; y < sy; y++) for (int z = 0; z < sz; z++) for (int x = 0; x < sx; x++, i++) {
            int v = (x + 2 * y + 3 * z) % names.length;
            long bit = (long) i * bits;
            int w = (int) (bit >>> 6), s = (int) (bit & 63);
            words[w] |= (long) v << s;
            if (s + bits > 64) words[w + 1] |= (long) v >>> (64 - s);
            if (v != 0) expected.put(new Cell(x - 1, y, z - 2), v == 3 ? "minecraft:oak_log[axis=y]" : names[v]);
        }
        CompoundTag region = new CompoundTag();
        region.put("Position", xyz(10, 64, -2));
        region.put("Size", xyz(-sx, sy, sz));
        region.put("BlockStatePalette", palette);
        region.putLongArray("BlockStates", words);
        CompoundTag regions = new CompoundTag();
        regions.put("Main", region);
        CompoundTag root = new CompoundTag();
        root.put("Regions", regions);
        Path file = tmp.resolve("Test.litematic");
        NbtIo.writeCompressed(root, file);

        Map<Cell, String> read = SchematicLibrary.read(file);
        assertEquals(expected, new HashMap<>(read));
        // bottom layer first
        assertEquals(0, read.keySet().iterator().next().y());
    }

    @Test
    void tooBigBuildsOnlyGetACoarsePicture() throws IOException {
        // a solid 10 x 4 x 6 box of stone
        CompoundTag palette = new CompoundTag();
        palette.putInt("minecraft:stone", 0);
        CompoundTag root = new CompoundTag();
        root.putShort("Width", (short) 10);
        root.putShort("Height", (short) 4);
        root.putShort("Length", (short) 6);
        root.put("Palette", palette);
        root.putByteArray("BlockData", new byte[10 * 4 * 6]);
        Path file = tmp.resolve("Box.schem");
        NbtIo.writeCompressed(root, file);

        assertEquals(240, SchematicLibrary.read(file).size());
        assertNull(SchematicLibrary.readOversize(file, 240));

        SchematicLibrary.Oversize big = SchematicLibrary.readOversize(file, 239);
        assertEquals(240, big.blocks());
        assertEquals(List.of(10, 4, 6), List.of(big.width(), big.height(), big.length()));
        assertEquals(2, big.step());
        // x runs -5..4 and z -3..2, so in cubes of two: x -3..2, y 0..1, z -2..1
        assertEquals(6 * 2 * 4, big.voxels().size());
        assertTrue(big.voxels().containsKey(new Cell(-3, 0, -2)));
        assertTrue(big.voxels().containsKey(new Cell(2, 1, 1)));
    }
}
