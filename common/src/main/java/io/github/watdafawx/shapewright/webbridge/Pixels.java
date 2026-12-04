package io.github.watdafawx.shapewright.webbridge;

import java.io.ByteArrayOutputStream;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/** Pure pixel helpers: sampling, average colour and a small PNG writer. Pixels are 0xAARRGGBB. */
public final class Pixels {

    private Pixels() {}

    @FunctionalInterface
    public interface PixelSource {
        /** The 0xAARRGGBB pixel at (x, y). */
        int at(int x, int y);
    }

    /** {@code size} x {@code size} nearest-neighbour sample of a {@code w} x {@code h} image. */
    public static int[] nearest(PixelSource src, int w, int h, int size) {
        int[] out = new int[size * size];
        for (int ty = 0; ty < size; ty++) {
            int sy = Math.min(h - 1, (int) ((long) ty * h / size));
            for (int tx = 0; tx < size; tx++) {
                int sx = Math.min(w - 1, (int) ((long) tx * w / size));
                out[ty * size + tx] = src.at(sx, sy);
            }
        }
        return out;
    }

    /** Alpha-weighted average colour as {@code #rrggbb}, ignoring fully transparent pixels. */
    public static String averageColor(int[] argb) {
        return hex(averageRgb(argb));
    }

    /** Alpha-weighted average colour, 0xRRGGBB; neutral grey when every pixel is transparent. */
    public static int averageRgb(int[] argb) {
        long r = 0, g = 0, b = 0, weight = 0;
        for (int p : argb) {
            int a = p >>> 24;
            if (a == 0) continue;
            r += (long) ((p >> 16) & 255) * a;
            g += (long) ((p >> 8) & 255) * a;
            b += (long) (p & 255) * a;
            weight += a;
        }
        if (weight == 0) return 0x808080;
        return (int) ((r + weight / 2) / weight) << 16 | (int) ((g + weight / 2) / weight) << 8
                | (int) ((b + weight / 2) / weight);
    }

    public static String hex(int rgb) {
        return String.format("#%06x", rgb & 0xFFFFFF);
    }

    // ---- PNG -----------------------------------------------------------------------------------

    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

    /** Encodes 0xAARRGGBB pixels as an 8-bit RGBA PNG. */
    public static byte[] encodePng(int[] argb, int width, int height) {
        if (argb.length != width * height) throw new IllegalArgumentException("pixel count != w*h");
        try {
            ByteArrayOutputStream raw = new ByteArrayOutputStream(height * (width * 4 + 1));
            byte[] row = new byte[width * 4 + 1];
            for (int y = 0; y < height; y++) {
                row[0] = 0; // filter: none
                for (int x = 0; x < width; x++) {
                    int p = argb[y * width + x];
                    int o = 1 + x * 4;
                    row[o] = (byte) (p >> 16);
                    row[o + 1] = (byte) (p >> 8);
                    row[o + 2] = (byte) p;
                    row[o + 3] = (byte) (p >>> 24);
                }
                raw.write(row);
            }
            ByteArrayOutputStream compressed = new ByteArrayOutputStream();
            Deflater deflater = new Deflater(6);
            try (DeflaterOutputStream z = new DeflaterOutputStream(compressed, deflater)) {
                raw.writeTo(z);
            } finally {
                deflater.end();
            }
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            png.write(PNG_SIGNATURE);
            byte[] ihdr = new byte[13];
            putInt(ihdr, 0, width);
            putInt(ihdr, 4, height);
            ihdr[8] = 8; // bit depth
            ihdr[9] = 6; // RGBA
            writeChunk(png, "IHDR", ihdr);
            writeChunk(png, "IDAT", compressed.toByteArray());
            writeChunk(png, "IEND", new byte[0]);
            return png.toByteArray();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static void writeChunk(ByteArrayOutputStream out, String type, byte[] data) throws java.io.IOException {
        byte[] len = new byte[4];
        putInt(len, 0, data.length);
        out.write(len);
        byte[] t = type.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        out.write(t);
        out.write(data);
        CRC32 crc = new CRC32();
        crc.update(t);
        crc.update(data);
        byte[] c = new byte[4];
        putInt(c, 0, (int) crc.getValue());
        out.write(c);
    }

    private static void putInt(byte[] b, int off, int v) {
        b[off] = (byte) (v >>> 24);
        b[off + 1] = (byte) (v >>> 16);
        b[off + 2] = (byte) (v >>> 8);
        b[off + 3] = (byte) v;
    }
}
