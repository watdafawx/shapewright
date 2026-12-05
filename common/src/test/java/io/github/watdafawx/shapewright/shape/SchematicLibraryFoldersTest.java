package io.github.watdafawx.shapewright.shape;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The schematic library lists and finds files in subfolders, and never leaves its folders. */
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
        touch(a.resolve("houses/readme.txt"));
        touch(a.resolve(".hidden/Secret.schem"));
        touch(b.resolve("other/Ship.schem"));
        List<Path> folders = List.of(a, b);

        assertEquals(List.of("houses/Tower.nbt", "houses/wood/Cabin", "other/Ship", "Top"), SchematicLibrary.listIn(folders));
        assertEquals(cabin.toAbsolutePath().normalize(), SchematicLibrary.findIn(folders, "houses/wood/Cabin"));
        assertNotNull(SchematicLibrary.findIn(folders, "houses/Tower.nbt"));
        assertNotNull(SchematicLibrary.findIn(folders, "other/Ship"));
        assertNotNull(SchematicLibrary.findIn(folders, "Top"));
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
}
