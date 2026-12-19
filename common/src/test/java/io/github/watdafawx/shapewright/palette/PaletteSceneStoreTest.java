package io.github.watdafawx.shapewright.palette;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The card miniature's layout and what the generator keeps between sessions. */
class PaletteSceneStoreTest {

    @Test
    void sceneShowsEveryRoleWhereItBelongs() {
        Map<GenRole, Integer> count = new EnumMap<>(GenRole.class);
        Set<List<Integer>> spots = new HashSet<>();
        for (PaletteScene.Cell c : PaletteScene.cells()) {
            count.merge(c.role(), 1, Integer::sum);
            assertTrue(spots.add(List.of(c.x(), c.y(), c.z())), "one block per spot " + c);
            assertTrue(c.x() >= 0 && c.x() < PaletteScene.WIDTH && c.y() >= 0 && c.y() < PaletteScene.HEIGHT && c.z() >= 0 && c.z() < PaletteScene.DEPTH);
        }
        for (GenRole r : GenRole.values()) assertTrue(count.getOrDefault(r, 0) >= 1, "role shown: " + r);
        assertTrue(count.get(GenRole.MAIN) > count.get(GenRole.SECONDARY), "the main block is the field");
        assertTrue(count.get(GenRole.SECONDARY) > count.get(GenRole.ACCENT), "the accent is rare");
        assertTrue(count.get(GenRole.LIGHTING) <= 4, "a few lights");
        // The foundation is the lowest wall course and the trim the highest
        for (PaletteScene.Cell c : PaletteScene.cells()) {
            if (c.role() == GenRole.FOUNDATION) assertEquals(1, c.y(), c.toString());
            if (c.role() == GenRole.ACCENT) assertTrue(c.y() > 1 && c.y() < PaletteScene.HEIGHT - 1, c.toString());
        }
        assertTrue(PaletteScene.cells().stream().anyMatch(c -> c.role() == GenRole.TRIM && c.y() == PaletteScene.HEIGHT - 1));
        assertTrue(PaletteScene.cells().size() <= 100, "cheap enough to draw six of them every frame");
    }

    @Test
    void storeRoundTripsSettingsFavoritesAndPresets(@TempDir Path dir) {
        Path file = dir.resolve("config").resolve("gen.json");
        PaletteGeneratorStore a = new PaletteGeneratorStore(file);
        a.setAdvanced(true);
        a.setPurpose(PalettePurpose.FANTASY);
        a.setSurvival(true);
        a.setNeed(128);
        a.setSource(PaletteGeneratorStore.Source.INVENTORY);
        List<String> blocks = List.of("minecraft:obsidian", "minecraft:purpur_block", "minecraft:prismarine", "minecraft:quartz_block", "minecraft:amethyst_block", "minecraft:sea_lantern");
        assertTrue(a.toggleFavorite("Purple", PalettePurpose.FANTASY, blocks));
        a.savePreset("My castle", PalettePurpose.CASTLE, List.of("minecraft:stone"));
        a.savePreset("my CASTLE", PalettePurpose.CASTLE, List.of("minecraft:cobblestone"));
        assertEquals(1, a.presets().size(), "same name (ignoring case) replaces");

        PaletteGeneratorStore b = new PaletteGeneratorStore(file);
        b.load();
        assertTrue(b.advanced());
        assertEquals(PalettePurpose.FANTASY, b.purpose());
        assertTrue(b.survival());
        assertEquals(128, b.need());
        assertEquals(PaletteGeneratorStore.Source.INVENTORY, b.source());
        assertEquals(1, b.favorites().size());
        assertEquals(blocks, b.favorites().getFirst().blocks());
        assertTrue(b.isFavorite(blocks));
        assertEquals("my CASTLE", b.presets().getFirst().name());
        assertEquals("minecraft:cobblestone", b.presets().getFirst().blocks().getFirst());
        assertEquals(6, b.presets().getFirst().blocks().size(), "short entries are padded");

        assertFalse(b.toggleFavorite("x", PalettePurpose.FANTASY, blocks), "starring twice removes it");
        assertTrue(b.favorites().isEmpty());
        b.deletePreset(0);
        assertTrue(b.presets().isEmpty());
        b.savePreset("   ", PalettePurpose.CASTLE, blocks);
        assertTrue(b.presets().isEmpty(), "a blank name saves nothing");
    }

    @Test
    void storeToleratesBrokenFiles(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("bad.json");
        Files.writeString(file, "{ not json");
        PaletteGeneratorStore s = new PaletteGeneratorStore(file);
        s.load();
        assertEquals(PalettePurpose.MEDIEVAL, s.purpose());
        assertFalse(s.advanced());

        JsonObject o = new JsonObject();
        o.addProperty("purpose", "NOPE");
        o.addProperty("source", "???");
        o.addProperty("need", -5);
        s.fromJson(o);
        assertEquals(PalettePurpose.MEDIEVAL, s.purpose());
        assertEquals(PaletteGeneratorStore.Source.BUILDING, s.source());
        assertEquals(1, s.need());

        Files.writeString(file, "");
        s.load();
        assertTrue(s.favorites().isEmpty());
    }

    @Test
    void favoritesAreCappedNewestFirst(@TempDir Path dir) {
        PaletteGeneratorStore s = new PaletteGeneratorStore(dir.resolve("f.json"));
        for (int i = 0; i < PaletteGeneratorStore.MAX_ENTRIES + 5; i++) s.toggleFavorite("n" + i, PalettePurpose.CASTLE, List.of("minecraft:b" + i));
        assertEquals(PaletteGeneratorStore.MAX_ENTRIES, s.favorites().size());
        assertEquals("n" + (PaletteGeneratorStore.MAX_ENTRIES + 4), s.favorites().getFirst().name());
    }
}
