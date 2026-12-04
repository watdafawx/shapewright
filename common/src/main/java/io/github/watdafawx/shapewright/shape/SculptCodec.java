package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The cells of a {@link ShapeType#SCULPT} shape as a compact string, the same format as the web editor
 * (web/src/gen/sculptCode.ts): {@code "x0,y0,z0,sx,sy,sz;<runs>"}. The box is the tight bounds of the filled cells;
 * {@code <runs>} is URL-safe Base64 (no padding) of LEB128 varints, the lengths of alternating empty / filled runs over
 * the box in grid order (x fastest, then z, then y), starting with an empty run (which may be 0). Only which cells are
 * filled is kept; blocks come from the part's block or the palette.
 */
public final class SculptCodec {

    /** Largest span of a sculpt along any axis, in blocks. */
    public static final int SCULPT_MAX = 256;
    /** Origin coordinates are kept inside +-this. */
    public static final int MAX_ORIGIN = 4096;
    /** Longest code string accepted (about 3 MB of runs). */
    public static final int CODE_MAX = 1 << 22;
    public static final String EMPTY = "0,0,0,0,0,0;";

    private static final Pattern HEADER =
            Pattern.compile("(-?[0-9]{1,5}),(-?[0-9]{1,5}),(-?[0-9]{1,5}),([0-9]{1,3}),([0-9]{1,3}),([0-9]{1,3});([A-Za-z0-9_-]*)");
    private static final String B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";

    private static String defaultCode;

    private SculptCodec() {}

    /** A parsed code: the box and the alternating empty / filled run lengths. */
    public record Parsed(int x0, int y0, int z0, int sx, int sy, int sz, long[] runs) {}

    /**
     * Strict parse. Null unless the header is well formed with an origin inside +-4096 and every span in 1..256 (or all
     * three 0 for the empty sculpt), the Base64 is valid, every varint is complete and at most 5 bytes, and the run
     * lengths add up to exactly sx * sy * sz.
     */
    public static Parsed parse(String code) {
        if (code == null || code.length() > CODE_MAX) return null;
        Matcher m = HEADER.matcher(code);
        if (!m.matches()) return null;
        int x0 = Integer.parseInt(m.group(1)), y0 = Integer.parseInt(m.group(2)), z0 = Integer.parseInt(m.group(3));
        int sx = Integer.parseInt(m.group(4)), sy = Integer.parseInt(m.group(5)), sz = Integer.parseInt(m.group(6));
        if (Math.abs(x0) > MAX_ORIGIN || Math.abs(y0) > MAX_ORIGIN || Math.abs(z0) > MAX_ORIGIN) return null;
        boolean empty = sx == 0 && sy == 0 && sz == 0;
        if (!empty && (sx < 1 || sy < 1 || sz < 1 || sx > SCULPT_MAX || sy > SCULPT_MAX || sz > SCULPT_MAX)) return null;
        String text = m.group(7);
        if (text.length() % 4 == 1) return null; // not a whole number of Base64 groups
        byte[] bytes = unb64url(text);
        long total = (long) sx * sy * sz;
        List<Long> runs = new ArrayList<>();
        long sum = 0;
        int i = 0;
        while (i < bytes.length) {
            long n = 0, mul = 1;
            int len = 0, b;
            do {
                if (i >= bytes.length || ++len > 5) return null; // truncated or over-long varint
                b = bytes[i++] & 0xff;
                n += (b & 0x7f) * mul;
                mul *= 128;
            } while ((b & 0x80) != 0);
            sum += n;
            if (sum > total) return null;
            runs.add(n);
        }
        if (sum != total) return null;
        long[] out = new long[runs.size()];
        for (int k = 0; k < out.length; k++) out[k] = runs.get(k);
        return new Parsed(x0, y0, z0, sx, sy, sz, out);
    }

    /** The last few answers of {@link #valid}: every ShapeParams copy asks again. */
    private static final java.util.Map<String, Boolean> VALID = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, Boolean> eldest) {
                    return size() > 8;
                }
            });

    public static boolean valid(String code) {
        if (code == null) return false;
        Boolean known = VALID.get(code);
        if (known != null) return known;
        boolean ok = parse(code) != null;
        VALID.put(code, ok);
        return ok;
    }

    /** Filled cells of a code, bottom layer first. Bad, truncated or oversized codes give no cells. */
    public static List<Cell> decode(String code) {
        Parsed c = parse(code);
        if (c == null || c.sx() == 0) return List.of();
        List<Cell> out = new ArrayList<>();
        long at = 0;
        boolean filled = false;
        int sx = c.sx(), sz = c.sz(), layer = sx * sz;
        for (long n : c.runs()) {
            if (filled) {
                for (long idx = at; idx < at + n; idx++) {
                    int i = (int) idx;
                    int y = i / layer, rest = i % layer;
                    out.add(new Cell(c.x0() + rest % sx, c.y0() + y, c.z0() + rest / sx));
                }
            }
            at += n;
            filled = !filled;
        }
        return out;
    }

    /** The cells as a code. Throws IllegalArgumentException when they span more than 256 or start beyond +-4096. */
    public static String encode(Collection<Cell> cells) {
        if (cells.isEmpty()) return EMPTY;
        VoxelGrid g = VoxelGrid.fromCells(cells);
        int[][] b = g.tight();
        int sx = b[1][0] - b[0][0] + 1, sy = b[1][1] - b[0][1] + 1, sz = b[1][2] - b[0][2] + 1;
        if (sx > SCULPT_MAX || sy > SCULPT_MAX || sz > SCULPT_MAX)
            throw new IllegalArgumentException("Too large to sculpt: at most " + SCULPT_MAX + " blocks per axis.");
        for (int a = 0; a < 3; a++)
            if (Math.abs(b[0][a]) > MAX_ORIGIN) throw new IllegalArgumentException("Too far from the origin to sculpt");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        boolean filled = false;
        long run = 0;
        for (int y = b[0][1]; y <= b[1][1]; y++)
            for (int z = b[0][2]; z <= b[1][2]; z++)
                for (int x = b[0][0]; x <= b[1][0]; x++) {
                    boolean on = g.get(x, y, z) != 0;
                    if (on == filled) { run++; continue; }
                    put(bytes, run);
                    filled = on;
                    run = 1;
                }
        put(bytes, run);
        return b[0][0] + "," + b[0][1] + "," + b[0][2] + "," + sx + "," + sy + "," + sz + ";" + b64url(bytes.toByteArray());
    }

    /** A filled n x n x n cube standing on y = 0, centred on x and z: the starting sculpt. */
    public static String cube(int n) {
        int h = n / 2;
        List<Cell> cells = new ArrayList<>(n * n * n);
        for (int y = 0; y < n; y++)
            for (int z = -h; z < n - h; z++)
                for (int x = -h; x < n - h; x++) cells.add(new Cell(x, y, z));
        return encode(cells);
    }

    /** The code a SCULPT gets when it has no valid cells: an 8 x 8 x 8 cube. */
    public static String normalize(String code) {
        if (valid(code)) return code;
        if (defaultCode == null) defaultCode = cube(8);
        return defaultCode;
    }

    private static void put(ByteArrayOutputStream out, long n) {
        while (n >= 0x80) {
            out.write((int) ((n & 0x7f) | 0x80));
            n = n / 128;
        }
        out.write((int) n);
    }

    private static String b64url(byte[] bytes) {
        StringBuilder s = new StringBuilder((bytes.length + 2) / 3 * 4);
        for (int i = 0; i < bytes.length; i += 3) {
            int b0 = bytes[i] & 0xff, b1 = i + 1 < bytes.length ? bytes[i + 1] & 0xff : 0, b2 = i + 2 < bytes.length ? bytes[i + 2] & 0xff : 0;
            int v = (b0 << 16) | (b1 << 8) | b2;
            s.append(B64.charAt((v >> 18) & 63)).append(B64.charAt((v >> 12) & 63));
            if (i + 1 < bytes.length) s.append(B64.charAt((v >> 6) & 63));
            if (i + 2 < bytes.length) s.append(B64.charAt(v & 63));
        }
        return s.toString();
    }

    /** Forgiving Base64 (URL alphabet, no padding): leftover bits of a short last group are dropped, like atob. */
    private static byte[] unb64url(String s) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(s.length() * 3 / 4);
        int acc = 0, bits = 0;
        for (int i = 0; i < s.length(); i++) {
            acc = (acc << 6) | B64.indexOf(s.charAt(i));
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out.write((acc >> bits) & 0xff);
            }
        }
        return out.toByteArray();
    }
}
