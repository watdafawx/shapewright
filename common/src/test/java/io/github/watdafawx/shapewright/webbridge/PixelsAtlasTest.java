package io.github.watdafawx.shapewright.webbridge;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PixelsAtlasTest {

    private static int[] solid(int argb) {
        int[] t = new int[256];
        Arrays.fill(t, argb);
        return t;
    }

    @Test
    void averageColorIsAlphaWeightedAndIgnoresTransparent() {
        assertEquals("#ff0000", Pixels.averageColor(new int[]{0xFFFF0000, 0xFFFF0000}));
        // fully transparent pixels do not drag the colour down
        assertEquals("#00ff00", Pixels.averageColor(new int[]{0xFF00FF00, 0x00000000, 0x00FF0000}));
        // weights 255 : 85 -> mostly red
        int mix = Pixels.averageRgb(new int[]{0xFFFF0000, 0x550000FF});
        assertEquals(0xBF, (mix >> 16) & 255, 1);
        assertEquals(0x40, mix & 255, 1);
        assertEquals("#808080", Pixels.averageColor(new int[]{0, 0, 0}));
        assertEquals("#102030", Pixels.averageColor(new int[]{0xFF102030}));
    }

    @Test
    void nearestDownsamplesAndUpsamples() {
        // 32x32 image whose left half is red and right half blue
        Pixels.PixelSource src = (x, y) -> x < 16 ? 0xFFFF0000 : 0xFF0000FF;
        int[] t = Pixels.nearest(src, 32, 32, 16);
        assertEquals(256, t.length);
        assertEquals(0xFFFF0000, t[0]);
        assertEquals(0xFF0000FF, t[15]);
        assertEquals(0xFFFF0000, t[7]);
        assertEquals(0xFF0000FF, t[8]);
        // 8x8 source scaled up: each source pixel covers 2x2 output pixels
        int[] up = Pixels.nearest((x, y) -> x * 8 + y, 8, 8, 16);
        assertEquals(0, up[0]);
        assertEquals(0, up[1]);
        assertEquals(0, up[16]);
        assertEquals(1, up[32]);
        assertEquals(8, up[2]);
    }

    @Test
    void pngRoundTripsThroughImageIO() throws Exception {
        int[] px = new int[16 * 16];
        for (int i = 0; i < px.length; i++) px[i] = 0xFF000000 | (i * 0x010203);
        px[0] = 0x80FF0000; // half transparent red
        byte[] png = Pixels.encodePng(px, 16, 16);
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(png));
        assertEquals(16, img.getWidth());
        assertEquals(16, img.getHeight());
        assertEquals(px[0], img.getRGB(0, 0));
        assertEquals(px[37], img.getRGB(37 % 16, 37 / 16));
    }

    @Test
    void packerDedupesIdenticalTilesAndLaysOutCols() throws Exception {
        TilePacker p = new TilePacker();
        assertEquals(0, p.add(solid(0xFFFF0000)));
        assertEquals(1, p.add(solid(0xFF00FF00)));
        assertEquals(0, p.add(solid(0xFFFF0000)));
        assertEquals(2, p.count());
        assertEquals(512, p.width());
        assertEquals(16, p.height());

        // fill past one row (32 tiles)
        for (int i = 0; i < 40; i++) p.add(solid(0xFF000000 | i * 5 + 1000));
        assertEquals(42, p.count());
        assertEquals(2, p.rows());
        assertEquals(32, p.height());

        BufferedImage img = ImageIO.read(new ByteArrayInputStream(p.png()));
        assertEquals(512, img.getWidth());
        assertEquals(32, img.getHeight());
        assertEquals(0xFFFF0000, img.getRGB(3, 3));       // tile 0
        assertEquals(0xFF00FF00, img.getRGB(16 + 3, 3));  // tile 1
    }

    @Test
    void packerRejectsWrongSize() {
        assertThrows(IllegalArgumentException.class, () -> new TilePacker().add(new int[10]));
    }

    private static CatalogData.Entry entry(String id, int top, int side, int bottom, boolean tint) {
        return new CatalogData.Entry(id, id, 0x336699, true, true, tint, true, false, top, side, bottom,
                Map.of("facing", List.of("north", "south")), id + "[facing=north]");
    }

    @Test
    void viewsFilterVanillaRemapTilesAndSort() throws Exception {
        List<int[]> tiles = List.of(solid(0xFF111111), solid(0xFF222222), solid(0xFF333333), solid(0xFF222222));
        CatalogData data = new CatalogData(List.of(
                entry("mymod:zeta", 3, 2, -1, false),
                entry("minecraft:stone", 0, 0, 0, false),
                entry("mymod:alpha", 1, 1, 2, true)), tiles);

        // sorted by id
        assertEquals(List.of("minecraft:stone", "mymod:alpha", "mymod:zeta"),
                data.blocks().stream().map(CatalogData.Entry::id).toList());

        CatalogData.View modded = data.view(false);
        assertEquals(2, modded.blockCount);
        JsonObject root = JsonParser.parseString(new String(modded.blocksJson, StandardCharsets.UTF_8)).getAsJsonObject();
        assertEquals(1, root.get("bridge").getAsInt());
        JsonArray arr = root.getAsJsonArray("blocks");
        JsonObject alpha = arr.get(0).getAsJsonObject();
        JsonObject zeta = arr.get(1).getAsJsonObject();
        assertEquals("mymod:alpha", alpha.get("id").getAsString());
        assertTrue(alpha.get("tint").getAsBoolean());
        assertEquals("#336699", alpha.get("color").getAsString());
        assertEquals("mymod:alpha[facing=north]", alpha.get("default").getAsString());
        assertEquals(2, alpha.getAsJsonObject("props").getAsJsonArray("facing").size());
        // alpha: tiles 1 (0x22) and 2 (0x33) -> 0 and 1; zeta: tile 3 equals tile 1's pixels -> deduped to 0
        assertEquals(0, alpha.get("top").getAsInt());
        assertEquals(0, alpha.get("side").getAsInt());
        assertEquals(1, alpha.get("bottom").getAsInt());
        assertEquals(0, zeta.get("top").getAsInt());
        assertEquals(1, zeta.get("side").getAsInt());
        assertEquals(-1, zeta.get("bottom").getAsInt());
        assertEquals(2, modded.tileCount); // only the sprites the modded list uses
        assertFalse(alpha.has("technical"));

        CatalogData.View all = data.view(true);
        assertEquals(3, all.blockCount);
        assertEquals(3, all.tileCount); // 0x11, 0x22, 0x33
        assertSame(all, data.view(true)); // cached
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(all.atlasPng()));
        assertEquals(512, img.getWidth());
        assertEquals(16, img.getHeight());
        assertEquals(all.atlasWidth(), img.getWidth());
    }
}
