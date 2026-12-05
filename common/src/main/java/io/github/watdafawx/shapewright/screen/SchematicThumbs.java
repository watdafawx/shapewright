package io.github.watdafawx.shapewright.screen;

import com.mojang.blaze3d.platform.NativeImage;
import io.github.watdafawx.shapewright.Constants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntBinaryOperator;

/**
 * Preview pictures of the schematic library as GUI textures. Pictures are decoded and shrunk off the
 * render thread, only when a card asks for one; at most {@link #MAX_LOADED} stay loaded (least recently
 * drawn go first) and {@link #close()} releases every texture. All methods but the decoding run on the
 * render thread.
 */
final class SchematicThumbs {

    enum State { IDLE, LOADING, READY, FAILED }

    static final class Thumb {
        volatile State state = State.IDLE;
        volatile long lastSeen;
        ResourceLocation id;
        DynamicTexture texture;
        int width, height;
    }

    static final int MAX_LOADED = 200;
    /** Longest side of a decoded picture. */
    static final int MAX_SIDE = 128;
    private static final long MAX_FILE_BYTES = 48L * 1024 * 1024;
    /** A queued picture nobody has drawn for this long is skipped (the player scrolled past it). */
    private static final long STALE_NANOS = 1_000_000_000L;

    private static final AtomicInteger SERIAL = new AtomicInteger();
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "Shapewright schematic previews");
        t.setDaemon(true);
        return t;
    });

    private final int serial = SERIAL.incrementAndGet();
    private final Map<Path, Thumb> thumbs = new LinkedHashMap<>(64, 0.75f, true);
    private int next;
    private volatile boolean closed;

    /** The picture's state; starts loading it when it is not loaded yet. Call for every card drawn. */
    Thumb get(Path file) {
        Thumb t = thumbs.get(file);
        if (t == null) {
            t = new Thumb();
            thumbs.put(file, t);
            evict();
        }
        t.lastSeen = System.nanoTime();
        if (t.state == State.IDLE && !closed) {
            t.state = State.LOADING;
            Thumb thumb = t;
            POOL.execute(() -> load(file, thumb));
        }
        return t;
    }

    int readyCount() {
        int n = 0;
        for (Thumb t : thumbs.values()) if (t.state == State.READY) n++;
        return n;
    }

    private void load(Path file, Thumb thumb) {
        if (closed) return;
        if (System.nanoTime() - thumb.lastSeen > STALE_NANOS) {
            thumb.state = State.IDLE;
            return;
        }
        NativeImage image;
        try {
            image = decode(file);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            Constants.LOG.debug("[Shapewright] Cannot read schematic preview {}", file, e);
            thumb.state = State.FAILED;
            return;
        }
        Minecraft.getInstance().execute(() -> {
            if (closed) {
                image.close();
                return;
            }
            try {
                DynamicTexture texture = new DynamicTexture(image);
                ResourceLocation id = ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "schematic_preview/" + serial + "/" + next++);
                Minecraft.getInstance().getTextureManager().register(id, texture);
                texture.setFilter(true, false);
                thumb.id = id;
                thumb.texture = texture;
                thumb.width = image.getWidth();
                thumb.height = image.getHeight();
                thumb.state = State.READY;
            } catch (RuntimeException e) {
                Constants.LOG.debug("[Shapewright] Cannot upload schematic preview {}", file, e);
                thumb.state = State.FAILED;
            }
        });
    }

    /** Drops the least recently drawn loaded pictures beyond the cap (never one still loading). */
    private void evict() {
        if (thumbs.size() <= MAX_LOADED) return;
        Iterator<Map.Entry<Path, Thumb>> it = thumbs.entrySet().iterator();
        while (thumbs.size() > MAX_LOADED && it.hasNext()) {
            Thumb t = it.next().getValue();
            if (t.state == State.LOADING) continue;
            release(t);
            it.remove();
        }
    }

    private static void release(Thumb t) {
        if (t.state == State.READY && t.id != null) Minecraft.getInstance().getTextureManager().release(t.id);
        t.state = State.IDLE;
        t.id = null;
        t.texture = null;
    }

    /** Releases every texture; pictures still being decoded are discarded when they finish. */
    void close() {
        closed = true;
        for (Thumb t : thumbs.values()) release(t);
        thumbs.clear();
    }

    // ---- decoding (any thread) ------------------------------------------------------------------

    /** The picture shrunk to at most {@link #MAX_SIDE} on its longest side. PNG by NativeImage, anything else (or a PNG it cannot read) by ImageIO. */
    static NativeImage decode(Path file) throws IOException {
        if (Files.size(file) > MAX_FILE_BYTES) throw new IOException("picture too large");
        byte[] bytes = Files.readAllBytes(file);
        if (file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".png")) {
            try (NativeImage source = NativeImage.read(new ByteArrayInputStream(bytes))) {
                return scaleDown(source.getWidth(), source.getHeight(), source::getPixelRGBA);
            } catch (IOException | RuntimeException e) {
                // fall through to ImageIO (some PNG variants stb cannot read)
            }
        }
        BufferedImage picture = ImageIO.read(new ByteArrayInputStream(bytes));
        if (picture == null) throw new IOException("not a picture");
        return scaleDown(picture.getWidth(), picture.getHeight(), (x, y) -> {
            int argb = picture.getRGB(x, y);
            // ARGB -> the ABGR NativeImage stores
            return (argb & 0xFF00FF00) | ((argb & 0xFF) << 16) | ((argb >> 16) & 0xFF);
        });
    }

    /** Box-filtered copy of a picture, its longest side at most {@link #MAX_SIDE}; pixels are ABGR. */
    static NativeImage scaleDown(int width, int height, IntBinaryOperator pixelAt) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("empty picture");
        double factor = Math.max(1.0, Math.max(width, height) / (double) MAX_SIDE);
        int tw = Math.max(1, (int) Math.round(width / factor)), th = Math.max(1, (int) Math.round(height / factor));
        NativeImage out = new NativeImage(NativeImage.Format.RGBA, tw, th, false);
        try {
            for (int y = 0; y < th; y++) {
                int y0 = Math.min(height - 1, (int) (y * factor)), y1 = Math.max(y0 + 1, Math.min(height, (int) Math.ceil((y + 1) * factor)));
                for (int x = 0; x < tw; x++) {
                    int x0 = Math.min(width - 1, (int) (x * factor)), x1 = Math.max(x0 + 1, Math.min(width, (int) Math.ceil((x + 1) * factor)));
                    long a = 0, b = 0, g = 0, r = 0;
                    int n = 0;
                    for (int sy = y0; sy < y1; sy++) {
                        for (int sx = x0; sx < x1; sx++) {
                            int p = pixelAt.applyAsInt(sx, sy);
                            a += p >>> 24; b += (p >> 16) & 0xFF; g += (p >> 8) & 0xFF; r += p & 0xFF;
                            n++;
                        }
                    }
                    out.setPixelRGBA(x, y, ((int) (a / n) << 24) | ((int) (b / n) << 16) | ((int) (g / n) << 8) | (int) (r / n));
                }
            }
        } catch (RuntimeException e) {
            out.close();
            throw e;
        }
        return out;
    }
}
