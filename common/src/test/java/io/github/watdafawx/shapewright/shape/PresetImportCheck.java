package io.github.watdafawx.shapewright.shape;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Loads preset .json files exported by the web app (PRESET_DUMP_DIR/designs/*.json) through the mod's real
 * {@link ShapePresets} loader and checks the generated cells equal the web output (PRESET_DUMP_DIR/expected.json).
 * Does nothing unless PRESET_DUMP_DIR is set.
 */
class PresetImportCheck {

    @Test
    void webPresetsLoadAndMatch() throws Exception {
        String dir = System.getenv("PRESET_DUMP_DIR");
        if (dir == null || dir.isEmpty()) return;
        Path in = Path.of(dir);
        if (!in.isAbsolute()) in = Path.of("..").resolve(in);

        Path folder = ShapePresets.FOLDER;
        boolean existed = Files.exists(folder);
        Files.createDirectories(folder);
        List<Path> copied = new ArrayList<>();
        try (Stream<Path> files = Files.list(in.resolve("designs"))) {
            for (Path f : files.toList()) {
                Path target = folder.resolve(f.getFileName());
                Files.copy(f, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                copied.add(target);
            }
        }
        try {
            ShapePresets.reload();
            JsonObject expected = new Gson().fromJson(Files.readString(in.resolve("expected.json")), JsonObject.class);
            int checked = 0;
            for (String id : expected.keySet()) {
                ShapePresets.Preset preset = ShapePresets.get().stream().filter(p -> p.id().equals(id)).findFirst().orElse(null);
                assertNotNull(preset, "mod did not load web preset " + id);
                var arr = expected.getAsJsonArray(id);
                List<Cell> cells = ShapeGenerator.generate(preset.params(), 10000);
                assertEquals(arr.size() / 3, cells.size(), id + " cell count");
                for (int i = 0; i < cells.size(); i++) {
                    Cell c = cells.get(i);
                    assertEquals(arr.get(i * 3).getAsInt(), c.x(), id + " x@" + i);
                    assertEquals(arr.get(i * 3 + 1).getAsInt(), c.y(), id + " y@" + i);
                    assertEquals(arr.get(i * 3 + 2).getAsInt(), c.z(), id + " z@" + i);
                }
                System.out.println("[PresetImportCheck] " + id + ": " + cells.size() + " cells match");
                checked++;
            }
            assertEquals(expected.size(), checked);
        } finally {
            for (Path p : copied) Files.deleteIfExists(p);
            if (!existed) {
                try { Files.deleteIfExists(folder); Files.deleteIfExists(folder.getParent()); Files.deleteIfExists(folder.getParent().getParent()); } catch (Exception ignored) { }
            }
            ShapePresets.reload();
        }
    }
}
