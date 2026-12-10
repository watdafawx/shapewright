package io.github.watdafawx.shapewright.screen;

import com.mojang.blaze3d.platform.NativeImage;
import io.github.watdafawx.shapewright.Constants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntBinaryOperator;

/**
 * Preview pictures of the schematic library as GUI textures. Pictures are decoded and shrunk off the
 * render thread, only when a card asks for one, newest-visible first. Shrunk PNGs are cached in RAM
 * (across screen opens) and on disk (across sessions, keyed by path, size and mtime); at most
 * {@link #MAX_LOADED} GPU textures stay loaded (least recently drawn go first) and {@link #close()}
 * releases every GPU texture. All methods but the decoding run on the render thread.
 */
public final class SchematicThumbs {

    public enum State { IDLE, LOADING, READY, FAILED }

    public static final class Thumb {
        public volatile State state = State.IDLE;
        volatile long lastSeen;
        public ResourceLocation id;
        DynamicTexture texture;
        public int width, height;
    }

    static final int MAX_LOADED = 200;
    /** Longest side of a decoded picture. */
    static final int MAX_SIDE = 128;
    private static final long MAX_FILE_BYTES = 48L * 1024 * 1024;
    /** A queued picture nobody has drawn for this long is skipped (the player scrolled past it). */
    private static final long STALE_NANOS = 1_000_000_000L;
    /** Cross-open in-memory cache of shrunk PNG bytes (~5–25 KB each -> ~8 MB max). */
    static final int MAX_MEM_CACHE = 512;

    /** Persistent disk cache directory for shrunk thumbnails. Overridable by tests. */
    static volatile Path cacheDir = Path.of("config", Constants.MOD_ID, "thumb-cache");

    private static final Map<String, byte[]> MEM_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<>(128, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
                    return size() > MAX_MEM_CACHE;
                }
            });

    private static final AtomicInteger SERIAL = new AtomicInteger();
    private static final AtomicInteger WORKER_ID = new AtomicInteger();
    private static final int WORKERS = Math.max(2, Math.min(6, Runtime.getRuntime().availableProcessors() / 2));
    /** Limit concurrent NBT schematic parses so big files never spike heap. */
    private static final Semaphore ISO_SLOTS = new Semaphore(2);

    /** LIFO queue so newly visible cards after scrolling decode before scrolled-past ones. */
    private static final class LifoQueue extends LinkedBlockingDeque<Runnable> {
        @Override
        public boolean offer(Runnable r) {
            return offerFirst(r);
        }
    }

    private static final ExecutorService POOL = new ThreadPoolExecutor(
            WORKERS, WORKERS, 0L, TimeUnit.MILLISECONDS, new LifoQueue(),
            r -> {
                Thread t = new Thread(r, "Shapewright schematic previews #" + WORKER_ID.incrementAndGet());
                t.setDaemon(true);
                return t;
            });

    private final int serial = SERIAL.incrementAndGet();
    /** Longest side of the pictures this instance makes (the library cards use {@link #MAX_SIDE}). */
    private final int maxSide;

    public SchematicThumbs() {
        this(MAX_SIDE);
    }

    /** @param maxSide longest side of each picture, e.g. larger for a hover preview */
    public SchematicThumbs(int maxSide) {
        this.maxSide = Math.max(16, maxSide);
    }
    private final Map<Path, Thumb> thumbs = new LinkedHashMap<>(64, 0.75f, true);
    private int next;
    private volatile boolean closed;

    /** Clears the in-memory thumbnail byte cache (for tests). */
    static void clearMemoryCache() {
        MEM_CACHE.clear();
    }

    /** The picture's state; starts loading it when it is not loaded yet. Call for every card drawn. */
    public Thumb get(Path file) {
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
            image = loadCached(file, maxSide);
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
                image.close();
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

    /** Releases every GPU texture; pictures still being decoded are discarded when they finish. */
    public void close() {
        closed = true;
        for (Thumb t : thumbs.values()) release(t);
        thumbs.clear();
    }

    // ---- caching + decoding (any thread) --------------------------------------------------------

    /** Stable cache key derived from normalized path, file size, mtime and target {@link #MAX_SIDE}. */
    static String cacheKey(Path file, long size, long mtimeMillis) {
        return cacheKey(file, size, mtimeMillis, MAX_SIDE);
    }

    static String cacheKey(Path file, long size, long mtimeMillis, int maxSide) {
        String input = file.toAbsolutePath().normalize() + "\0" + size + "\0" + mtimeMillis + "\0" + maxSide;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(32);
            for (int i = 0; i < 16; i++) {
                hex.append(Character.forDigit((digest[i] >> 4) & 0xF, 16));
                hex.append(Character.forDigit(digest[i] & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    /** Looks up a cached shrunk PNG by key (RAM first, then disk; promotes disk hits into RAM). */
    static byte[] getCachedPng(String key) {
        byte[] mem = MEM_CACHE.get(key);
        if (mem != null) return mem;
        Path dir = cacheDir;
        Path cachedFile = dir == null ? null : dir.resolve(key + ".png");
        if (cachedFile != null && Files.isRegularFile(cachedFile)) {
            try {
                byte[] disk = Files.readAllBytes(cachedFile);
                if (disk.length > 0) {
                    MEM_CACHE.put(key, disk);
                    return disk;
                }
            } catch (IOException ignored) {}
        }
        return null;
    }

    /** Stores a shrunk PNG in both RAM and disk caches. */
    static void putCachedPng(String key, byte[] png) {
        MEM_CACHE.put(key, png);
        Path dir = cacheDir;
        if (dir != null) writeDiskCache(dir, dir.resolve(key + ".png"), png);
    }

    /** Removes a corrupt cached PNG from RAM and disk. */
    static void evictCachedPng(String key) {
        MEM_CACHE.remove(key);
        Path dir = cacheDir;
        if (dir != null) {
            try { Files.deleteIfExists(dir.resolve(key + ".png")); } catch (IOException ignored) {}
        }
    }

    /** Loads a shrunk thumbnail via RAM cache -> disk cache -> cold decode (populating both caches). */
    static NativeImage loadCached(Path file) throws IOException {
        return loadCached(file, MAX_SIDE);
    }

    static NativeImage loadCached(Path file, int maxSide) throws IOException {
        BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
        if (attrs.size() > MAX_FILE_BYTES) throw new IOException("picture too large");
        String key = cacheKey(file, attrs.size(), attrs.lastModifiedTime().toMillis(), maxSide);

        byte[] cached = getCachedPng(key);
        if (cached != null) {
            try {
                return NativeImage.read(new ByteArrayInputStream(cached));
            } catch (IOException | RuntimeException e) {
                evictCachedPng(key);
            }
        }

        NativeImage img = decode(file, maxSide);
        try {
            putCachedPng(key, img.asByteArray());
        } catch (IOException | RuntimeException e) {
            Constants.LOG.debug("[Shapewright] Cannot cache schematic preview {}", file, e);
        }
        return img;
    }

    private static void writeDiskCache(Path dir, Path dst, byte[] png) {
        Path tmp = null;
        try {
            Files.createDirectories(dir);
            tmp = dir.resolve(dst.getFileName() + "." + Thread.currentThread().threadId() + ".tmp");
            Files.write(tmp, png);
            try {
                Files.move(tmp, dst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                Files.move(tmp, dst, StandardCopyOption.REPLACE_EXISTING);
            }
            tmp = null;
        } catch (IOException e) {
            Constants.LOG.debug("[Shapewright] Cannot write thumbnail cache {}", dst, e);
        } finally {
            if (tmp != null) {
                try { Files.deleteIfExists(tmp); } catch (IOException ignored) {}
            }
        }
    }

    static boolean isSchematicFile(Path file) {
        String l = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return l.endsWith(".schem") || l.endsWith(".litematic") || l.endsWith(".nbt");
    }

    /** The picture shrunk to at most {@link #MAX_SIDE} on its longest side, or an isometric render of a schematic file. */
    static NativeImage decode(Path file) throws IOException {
        return decode(file, MAX_SIDE);
    }

    static NativeImage decode(Path file, int maxSide) throws IOException {
        if (Files.size(file) > MAX_FILE_BYTES) throw new IOException("picture too large");
        if (isSchematicFile(file)) {
            try {
                ISO_SLOTS.acquire();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", e);
            }
            try {
                BufferedImage iso = SchematicIsoRenderer.render(file, maxSide, maxSide);
                if (iso == null) throw new IOException("empty schematic");
                return toNativeImage(iso);
            } finally {
                ISO_SLOTS.release();
            }
        }
        if (file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".png")) {
            NativeImage source = null;
            try (InputStream in = Files.newInputStream(file)) {
                source = NativeImage.read(in);
                if (source.getWidth() <= maxSide && source.getHeight() <= maxSide) {
                    NativeImage direct = source;
                    source = null;
                    return direct;
                }
                return scaleDown(source, maxSide);
            } catch (IOException | RuntimeException e) {
                // fall through to ImageIO (some PNG variants stb cannot read)
            } finally {
                if (source != null) source.close();
            }
        }
        return toNativeImage(decodeScaledBuffered(file, maxSide));
    }

    /** Subsampled ImageIO decode + bilinear Java2D downscale into a {@code TYPE_INT_ARGB} {@link BufferedImage}. */
    static BufferedImage decodeScaledBuffered(Path file) throws IOException {
        return decodeScaledBuffered(file, MAX_SIDE);
    }

    static BufferedImage decodeScaledBuffered(Path file, int maxSide) throws IOException {
        BufferedImage picture = null;
        int origW = 0, origH = 0;
        try (ImageInputStream iis = ImageIO.createImageInputStream(file.toFile())) {
            if (iis != null) {
                Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
                if (readers.hasNext()) {
                    ImageReader reader = readers.next();
                    try {
                        reader.setInput(iis, true, true);
                        origW = reader.getWidth(0);
                        origH = reader.getHeight(0);
                        if (origW <= 0 || origH <= 0) throw new IOException("empty picture");
                        ImageReadParam param = reader.getDefaultReadParam();
                        int sub = Math.max(1, Math.max(origW, origH) / (maxSide * 2));
                        if (sub > 1) param.setSourceSubsampling(sub, sub, 0, 0);
                        picture = reader.read(0, param);
                    } finally {
                        reader.dispose();
                    }
                }
            }
        }
        if (picture == null) {
            picture = ImageIO.read(file.toFile());
            if (picture == null) throw new IOException("not a picture");
            origW = picture.getWidth();
            origH = picture.getHeight();
        }
        if (origW <= 0 || origH <= 0) throw new IllegalArgumentException("empty picture");
        double factor = Math.max(1.0, Math.max(origW, origH) / (double) maxSide);
        int tw = Math.max(1, (int) Math.round(origW / factor));
        int th = Math.max(1, (int) Math.round(origH / factor));
        BufferedImage scaled = new BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = scaled.createGraphics();
        try {
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2.drawImage(picture, 0, 0, tw, th, null);
        } finally {
            g2.dispose();
        }
        return scaled;
    }

    /** Copies a {@code TYPE_INT_ARGB} {@link BufferedImage} into an ABGR {@link NativeImage}. */
    private static NativeImage toNativeImage(BufferedImage scaled) {
        int tw = scaled.getWidth(), th = scaled.getHeight();
        int[] argb = ((DataBufferInt) scaled.getRaster().getDataBuffer()).getData();
        NativeImage out = new NativeImage(NativeImage.Format.RGBA, tw, th, false);
        try {
            for (int y = 0, row = 0; y < th; y++, row += tw) {
                for (int x = 0; x < tw; x++) {
                    int p = argb[row + x];
                    out.setPixelRGBA(x, y, (p & 0xFF00FF00) | ((p & 0xFF) << 16) | ((p >> 16) & 0xFF));
                }
            }
        } catch (RuntimeException e) {
            out.close();
            throw e;
        }
        return out;
    }

    /** Fast strided box-filter copy of a {@link NativeImage}; longest side at most {@link #MAX_SIDE}. */
    private static NativeImage scaleDown(NativeImage source, int maxSide) {
        return scaleDown(source.getWidth(), source.getHeight(), source::getPixelRGBA, maxSide);
    }

    /** Box-filtered copy of a picture, its longest side at most {@link #MAX_SIDE}; pixels are ABGR. */
    static NativeImage scaleDown(int width, int height, IntBinaryOperator pixelAt) {
        return scaleDown(width, height, pixelAt, MAX_SIDE);
    }

    static NativeImage scaleDown(int width, int height, IntBinaryOperator pixelAt, int maxSide) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("empty picture");
        double factor = Math.max(1.0, Math.max(width, height) / (double) maxSide);
        int tw = Math.max(1, (int) Math.round(width / factor)), th = Math.max(1, (int) Math.round(height / factor));
        // Cap samples per output pixel to ~4x4 so 4K PNGs scale in a few ms instead of hundreds
        int step = Math.max(1, (int) (factor / 4.0));
        NativeImage out = new NativeImage(NativeImage.Format.RGBA, tw, th, false);
        try {
            for (int y = 0; y < th; y++) {
                int y0 = Math.min(height - 1, (int) (y * factor)), y1 = Math.max(y0 + 1, Math.min(height, (int) Math.ceil((y + 1) * factor)));
                for (int x = 0; x < tw; x++) {
                    int x0 = Math.min(width - 1, (int) (x * factor)), x1 = Math.max(x0 + 1, Math.min(width, (int) Math.ceil((x + 1) * factor)));
                    long a = 0, b = 0, g = 0, r = 0;
                    int n = 0;
                    for (int sy = y0; sy < y1; sy += step) {
                        for (int sx = x0; sx < x1; sx += step) {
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
