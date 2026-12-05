package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.shapewright.screen.SchematicLibraryFilter.FolderCount;
import io.github.watdafawx.shapewright.shape.SchematicLibrary.Entry;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SchematicLibraryFilterTest {

    private static Entry e(String name, String folder, String ext) {
        return new Entry(name, folder, Path.of(name), ext, 100, null);
    }

    private final List<Entry> all = List.of(
            e("JP/Cabin pack/Cabin.litematic", "JP", "litematic"),
            e("JP/Café_Tower.nbt", "JP", "nbt"),
            e("houses/tower", "houses", "schem"),
            e("barn", "", "schem"));

    private static List<String> names(List<Entry> entries) {
        return entries.stream().map(Entry::name).toList();
    }

    @Test
    void everyWordMustMatchInAnyOrderIgnoringCaseAndAccents() {
        assertEquals(2, SchematicLibraryFilter.filter(all, "TOWER", SchematicLibraryFilter.ALL).size());
        assertEquals(List.of("JP/Café_Tower.nbt"), names(SchematicLibraryFilter.filter(all, "cafe tower", SchematicLibraryFilter.ALL)));
        assertEquals(1, SchematicLibraryFilter.filter(all, "tower jp", SchematicLibraryFilter.ALL).size());
        assertEquals(0, SchematicLibraryFilter.filter(all, "tower cabin", SchematicLibraryFilter.ALL).size());
        assertEquals(4, SchematicLibraryFilter.filter(all, "  ", SchematicLibraryFilter.ALL).size());
    }

    @Test
    void searchesFolderAndExtension() {
        assertEquals(List.of("JP/Cabin pack/Cabin.litematic"), names(SchematicLibraryFilter.filter(all, "litematic", SchematicLibraryFilter.ALL)));
        assertEquals(List.of("houses/tower"), names(SchematicLibraryFilter.filter(all, "houses schem", SchematicLibraryFilter.ALL)));
    }

    @Test
    void folderFilter() {
        assertEquals(2, SchematicLibraryFilter.filter(all, "", "JP").size());
        assertEquals(List.of("barn"), names(SchematicLibraryFilter.filter(all, "", SchematicLibraryFilter.LOOSE)));
        assertEquals(1, SchematicLibraryFilter.filter(all, "tower", "houses").size());
    }

    @Test
    void foldersKeepFirstSeenOrderWithCounts() {
        assertEquals(List.of(new FolderCount("JP", 2), new FolderCount("houses", 1), new FolderCount("", 1)),
                SchematicLibraryFilter.folderCounts(all));
    }

    @Test
    void formatting() {
        assertEquals("0 B", SchematicLibraryFilter.formatBytes(0));
        assertEquals("1023 B", SchematicLibraryFilter.formatBytes(1023));
        assertEquals("4.2 KB", SchematicLibraryFilter.formatBytes(4300));
        assertEquals("120 KB", SchematicLibraryFilter.formatBytes(120 * 1024));
        assertEquals("3.5 MB", SchematicLibraryFilter.formatBytes(3_670_016));
        assertEquals("25 MB", SchematicLibraryFilter.formatBytes(25L * 1048576));
        assertEquals("1,234", SchematicLibraryFilter.count(1234));
        assertEquals("Cabin.litematic", SchematicLibraryFilter.leafName("JP/Cabin pack/Cabin.litematic"));
        assertEquals("barn", SchematicLibraryFilter.leafName("barn"));
    }

    @Test
    void findsTheCurrentEntry() {
        assertEquals(2, SchematicLibraryFilter.indexOf(all, "Houses/Tower"));
        assertEquals(-1, SchematicLibraryFilter.indexOf(all, "nope"));
        assertEquals(-1, SchematicLibraryFilter.indexOf(all, ""));
    }
}
