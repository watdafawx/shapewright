package io.github.watdafawx.shapewright.screen;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class SchematicThumbsTest {

    @TempDir
    Path tmp;

    private final Path originalCacheDir = SchematicThumbs.cacheDir;

    @AfterEach
    void restoreCacheDir() {
        SchematicThumbs.cacheDir = originalCacheDir;
        SchematicThumbs.clearMemoryCache();
    }

    @Test
    void cacheKeyChangesOnPathSizeOrMtime() {
        Path a = tmp.resolve("a.png");
        Path b = tmp.resolve("b.png");
        String k1 = SchematicThumbs.cacheKey(a, 100, 1000);
        assertEquals(32, k1.length());
        assertEquals(k1, SchematicThumbs.cacheKey(a, 100, 1000));
        assertNotEquals(k1, SchematicThumbs.cacheKey(b, 100, 1000));
        assertNotEquals(k1, SchematicThumbs.cacheKey(a, 101, 1000));
        assertNotEquals(k1, SchematicThumbs.cacheKey(a, 100, 2000));
    }

    @Test
    void ramAndDiskCachePersistAndEvict() throws IOException {
        Path cache = tmp.resolve("cache");
        SchematicThumbs.cacheDir = cache;
        SchematicThumbs.clearMemoryCache();

        String key = SchematicThumbs.cacheKey(tmp.resolve("pic.jpg"), 4096, 123456L);
        byte[] payload = new byte[]{1, 2, 3, 4, 5, 6, 7, 8};

        assertNull(SchematicThumbs.getCachedPng(key));

        // Store writes to RAM and disk
        SchematicThumbs.putCachedPng(key, payload);
        Path diskFile = cache.resolve(key + ".png");
        assertTrue(Files.isRegularFile(diskFile), "disk cache file should be written");
        assertArrayEquals(payload, SchematicThumbs.getCachedPng(key));

        // Clear RAM: disk hit still returns payload and promotes back into RAM
        SchematicThumbs.clearMemoryCache();
        assertArrayEquals(payload, SchematicThumbs.getCachedPng(key));

        // Evict removes both RAM and disk
        SchematicThumbs.evictCachedPng(key);
        assertFalse(Files.exists(diskFile));
        assertNull(SchematicThumbs.getCachedPng(key));
    }

    @Test
    void decodeScaledBufferedSubsamplesAndPreservesAspect() throws IOException {
        Path wideJpg = tmp.resolve("wide.jpg");
        writeSolidImage(wideJpg, "jpg", 1920, 960, new Color(40, 120, 220));
        BufferedImage wide = SchematicThumbs.decodeScaledBuffered(wideJpg);
        assertEquals(128, wide.getWidth());
        assertEquals(64, wide.getHeight());

        Path tallJpg = tmp.resolve("tall.jpg");
        writeSolidImage(tallJpg, "jpg", 600, 1200, new Color(220, 60, 40));
        BufferedImage tall = SchematicThumbs.decodeScaledBuffered(tallJpg);
        assertEquals(64, tall.getWidth());
        assertEquals(128, tall.getHeight());

        Path smallPng = tmp.resolve("small.png");
        writeSolidImage(smallPng, "png", 48, 32, new Color(10, 200, 30));
        BufferedImage small = SchematicThumbs.decodeScaledBuffered(smallPng);
        assertEquals(48, small.getWidth());
        assertEquals(32, small.getHeight());
        assertEquals(new Color(10, 200, 30).getRGB(), small.getRGB(24, 16));
    }

    private static void writeSolidImage(Path dst, String format, int w, int h, Color color) throws IOException {
        BufferedImage img = new BufferedImage(w, h, "jpg".equals(format) ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setColor(color);
            g.fillRect(0, 0, w, h);
        } finally {
            g.dispose();
        }
        assertTrue(ImageIO.write(img, format, dst.toFile()));
    }
}
