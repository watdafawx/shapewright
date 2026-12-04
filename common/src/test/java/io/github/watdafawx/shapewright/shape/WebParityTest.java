package io.github.watdafawx.shapewright.shape;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.watdafawx.shapewright.network.ShapeParamsCodec;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import io.github.watdafawx.shapewright.utilities.ShareCode;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the mod generates exactly what the web editor does for shapes using the editor features ported in 5.14.0
 * (modifier stacks, mirror planes, sculpts, groups, hidden shapes). The fixtures in
 * {@code src/test/resources/web-parity} come from the web editor (web/tests/web-parity.dump.test.ts): each holds the
 * shape as the web editor exports it, the cells it generates and which modifiers it skips. Every shape is read with the
 * mod's own JSON reader, and must also survive the packet codec, the JSON writer and a share code unchanged.
 */
class WebParityTest {

    private static final Path DIR = Path.of("src", "test", "resources", "web-parity");

    @TestFactory
    Stream<DynamicTest> matchesWebEditor() throws Exception {
        List<Path> files;
        try (Stream<Path> s = Files.list(DIR)) {
            files = s.filter(f -> f.toString().endsWith(".json")).sorted().toList();
        }
        assertFalse(files.isEmpty(), "no fixtures in " + DIR.toAbsolutePath());
        return files.stream().map(f -> DynamicTest.dynamicTest(f.getFileName().toString(), () -> check(f)));
    }

    private static void check(Path file) throws Exception {
        JsonObject fixture = new Gson().fromJson(Files.readString(file), JsonObject.class);
        String id = fixture.get("id").getAsString();
        JsonObject webShape = fixture.getAsJsonObject("shape");
        ShapeParams p = ShapeTemplateStorage.fromJson(webShape);
        assertNotNull(p, id + ": the mod cannot read the web shape");

        // The same JSON comes back out (field names, normalised values)
        assertEquals(webShape, ShapeTemplateStorage.toJson(p), id + ": JSON written differs from the web editor's");
        // and every way the mod stores or sends a shape keeps it whole
        assertEquals(p, ShapeTemplateStorage.fromJson(ShapeTemplateStorage.toJson(p)), id + ": JSON round trip");
        JsonObject decoded = ShareCode.decode(ShareCode.SHAPE, ShareCode.encode(ShareCode.SHAPE, ShapeTemplateStorage.toJson(p)));
        assertEquals(p, ShapeTemplateStorage.fromJson(decoded), id + ": share code round trip");
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ShapeParamsCodec.write(buf, p);
        assertEquals(p, ShapeParamsCodec.read(buf), id + ": packet codec round trip");
        assertEquals(0, buf.readableBytes(), id + ": packet codec left bytes unread");

        // Cells: same set, same order (bottom layer first)
        LinkedHashMap<Cell, Integer> got = ShapeGenerator.generateLabeled(p, 10_000, name -> List.of());
        JsonArray cells = fixture.getAsJsonArray("cells");
        List<Cell> want = new ArrayList<>(cells.size() / 3);
        for (int i = 0; i < cells.size(); i += 3)
            want.add(new Cell(cells.get(i).getAsInt(), cells.get(i + 1).getAsInt(), cells.get(i + 2).getAsInt()));
        List<Cell> mine = new ArrayList<>(got.keySet());
        if (!mine.equals(want)) {
            var missing = new java.util.HashSet<>(want);
            mine.forEach(missing::remove);
            var extra = new java.util.HashSet<>(mine);
            want.forEach(extra::remove);
            throw new AssertionError(id + ": cells differ: web " + want.size() + ", mod " + mine.size() + "; missing "
                    + missing.size() + " " + sample(missing) + ", extra " + extra.size() + " " + sample(extra)
                    + (missing.isEmpty() && extra.isEmpty() ? " (same set, other order)" : ""));
        }

        // Labels (which part a cell came from). Groups keep member labels in the mod where the web editor loses them
        // after a group's modifiers, mirror or repeat, so only plain groups are compared.
        if (p.groups().stream().allMatch(g -> g.mods().isEmpty() && g.mirror().isEmpty() && g.repeat() == 1)) {
            JsonArray labels = fixture.getAsJsonArray("labels");
            int n = 0;
            for (Map.Entry<Cell, Integer> e : got.entrySet()) {
                assertEquals(labels.get(n).getAsInt(), e.getValue().intValue(), id + ": label of " + e.getKey());
                n++;
            }
        }

        // Skipped modifiers of the main shape
        List<String> wantSkips = new ArrayList<>();
        for (JsonElement e : fixture.getAsJsonArray("skipped")) {
            JsonObject s = e.getAsJsonObject();
            wantSkips.add(s.get("index").getAsInt() + ":" + s.get("kind").getAsString());
        }
        List<String> mySkips = new ArrayList<>();
        for (ShapeMods.Skip s : ShapeGenerator.skippedMods(p.withParts(List.of()), name -> List.of()).get(0))
            mySkips.add(s.index() + ":" + s.kind().id);
        assertEquals(wantSkips, mySkips, id + ": skipped modifiers");
    }

    private static String sample(java.util.Collection<Cell> cells) {
        return cells.stream().limit(5).toList().toString();
    }

    @Test
    void fixturesCoverEveryModifierKind() throws Exception {
        StringBuilder all = new StringBuilder();
        try (Stream<Path> s = Files.list(DIR)) {
            for (Path f : s.toList()) all.append(Files.readString(f));
        }
        for (ShapeMods.Kind kind : ShapeMods.Kind.values())
            assertTrue(all.indexOf("\"kind\":\"" + kind.id + "\"") >= 0, "no fixture uses " + kind.id);
    }
}
