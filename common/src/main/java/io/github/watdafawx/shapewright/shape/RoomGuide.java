package io.github.watdafawx.shapewright.shape;

import com.google.gson.Gson;
import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Which machine belongs on which spot of a {@link ThemedRooms themed room} ({@code <id>_guide.json} beside its schematic,
 * written by the same export). {@link #frame} says where those spots are once the room is turned, cropped and anchored.
 */
public record RoomGuide(List<Entry> entries) {

    /**
     * One kind of block and every place it goes.
     *
     * @param id    the block, null for something that is no block (a spirit, falling blood)
     * @param item  the item that stands for it, when it is not the block's own
     * @param name  English name, for when its mod is not installed
     * @param kind  machine, belt, drive, chalk or decor
     * @param whole each box is one machine bigger than a block; otherwise a box is a run of single blocks
     * @param count machines, or blocks when they are not {@code whole}
     * @param at    boxes in the schematic file's own coordinates: x0, y0, z0, x1, y1, z1 each, both ends included
     */
    public record Entry(@Nullable String id, @Nullable String item, String name, String kind, boolean whole, int count, int[] at) {
        public int boxes() { return at.length / 6; }

        public int[] box(int i) { return java.util.Arrays.copyOfRange(at, i * 6, i * 6 + 6); }
    }

    /**
     * From the file's coordinates to where the room stands: an upright quarter turn, then a move.
     *
     * @param keep what the crop leaves, in the coordinates this gives out (x0, y0, z0, x1, y1, z1)
     */
    public record Frame(int xx, int xz, int zx, int zz, int dx, int dy, int dz, int[] keep) {

        /** The same, with the anchor at a place in the world. */
        public Frame at(int x, int y, int z) {
            return new Frame(xx, xz, zx, zz, dx + x, dy + y, dz + z, new int[]{
                    keep[0] + x, keep[1] + y, keep[2] + z, keep[3] + x, keep[4] + y, keep[5] + z});
        }

        /** Where a box of the file ends up, or null when the crop takes any of it away. */
        public int @Nullable [] box(int[] b) {
            int ax = xx * b[0] + xz * b[2] + dx, bx = xx * b[3] + xz * b[5] + dx;
            int az = zx * b[0] + zz * b[2] + dz, bz = zx * b[3] + zz * b[5] + dz;
            int[] out = {Math.min(ax, bx), b[1] + dy, Math.min(az, bz), Math.max(ax, bx), b[4] + dy, Math.max(az, bz)};
            for (int a = 0; a < 3; a++) if (out[a] < keep[a] || out[a + 3] > keep[a + 3]) return null;
            return out;
        }
    }

    private static final Map<String, RoomGuide> loaded = new HashMap<>();
    private static final RoomGuide NONE = new RoomGuide(List.of());

    /** The guide of a room (empty when it has none). */
    public static synchronized RoomGuide of(ThemedRooms.Room room) {
        return loaded.computeIfAbsent(room.id(), id -> {
            try (InputStream in = ThemedRooms.guide(id)) {
                return new Gson().fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), RoomGuide.class);
            } catch (IOException | RuntimeException e) {
                Constants.LOG.warn("[Shapewright] Cannot read the machine guide of {}", id, e);
                return NONE;
            }
        });
    }

    /**
     * Where the room's file lands relative to the shape's anchor, by the same steps as {@link ShapeGenerator#generateLabeled}.
     * Null for designs the guide does not follow: several parts, modifiers, a tilt, a size set by clicks, uneven ground.
     */
    public static @Nullable Frame frame(ThemedRooms.Room room, ShapeParams p) {
        double turn = p.get(ShapeType.ROTATE_Y);
        if (p.type() != ShapeType.SCHEMATIC || p.hidden() || !p.parts().isEmpty() || !p.mirror().isEmpty() || !p.mods().isEmpty()
                || ShapeModifiers.active(p) || p.sizing() != ShapeParams.Sizing.SCREEN || p.getInt(ShapeType.FOLLOW_GROUND) == 1
                || p.get(ShapeType.ROTATE_X) % 360 != 0 || p.get(ShapeType.ROTATE_Z) % 360 != 0 || turn % 90 != 0) return null;
        int[] size = room.size();
        // A schematic loads centered on x and z, standing on y = 0
        int[] lo = {-(size[0] / 2), 0, -(size[2] / 2)}, hi = {lo[0] + size[0] - 1, size[1] - 1, lo[2] + size[2] - 1};
        double[][] m = ShapeGenerator.rotationMatrix(0, turn, 0);
        int[] pivot = {Math.floorDiv(lo[0] + hi[0], 2), 0, Math.floorDiv(lo[2] + hi[2], 2)};
        int xx = (int) Math.round(m[0][0]), xz = (int) Math.round(m[0][2]), zx = (int) Math.round(m[2][0]), zz = (int) Math.round(m[2][2]);
        int tx = pivot[0] - xx * pivot[0] - xz * pivot[2], tz = pivot[2] - zx * pivot[0] - zz * pivot[2];
        int[] a = {xx * lo[0] + xz * lo[2] + tx, lo[1], zx * lo[0] + zz * lo[2] + tz};
        int[] b = {xx * hi[0] + xz * hi[2] + tx, hi[1], zx * hi[0] + zz * hi[2] + tz};
        int[] low = {Math.min(a[0], b[0]), lo[1], Math.min(a[2], b[2])}, high = {Math.max(a[0], b[0]), hi[1], Math.max(a[2], b[2])};
        // What the crop leaves decides where it is centered again: the outermost blocks inside the box stand in for all of them
        int[] keepLo = low.clone(), keepHi = high.clone();
        if (SchematicCrop.active(p)) {
            int[] min = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE}, max = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
            for (Cell c : SchematicLibrary.cells(p.schematic())) {
                int[] v = {xx * c.x() + xz * c.z() + tx, c.y(), zx * c.x() + zz * c.z() + tz};
                boolean inside = true;
                for (int i = 0; i < 3; i++) inside &= v[i] >= low[i] + SchematicCrop.trim(p, i, false) && v[i] <= high[i] - SchematicCrop.trim(p, i, true);
                if (inside) for (int i = 0; i < 3; i++) { min[i] = Math.min(min[i], v[i]); max[i] = Math.max(max[i], v[i]); }
            }
            if (min[0] > max[0]) return null;
            keepLo = min;
            keepHi = max;
        }
        Map<Cell, Integer> corners = new LinkedHashMap<>();
        corners.put(new Cell(low[0], low[1], low[2]), 0);
        corners.put(new Cell(high[0], high[1], high[2]), 1);
        corners.put(new Cell(keepHi[0], keepHi[1], keepHi[2]), 2);
        corners.put(new Cell(keepLo[0], keepLo[1], keepLo[2]), 3);
        for (Map.Entry<Cell, Integer> e : ShapeGenerator.moveAnchor(SchematicCrop.apply(corners, p), p).entrySet()) {
            if (e.getValue() != 3) continue;
            int mx = e.getKey().x() - keepLo[0], my = e.getKey().y() - keepLo[1], mz = e.getKey().z() - keepLo[2];
            return new Frame(xx, xz, zx, zz, xx * lo[0] + xz * lo[2] + tx + mx, my, zx * lo[0] + zz * lo[2] + tz + mz, new int[]{
                    keepLo[0] + mx, keepLo[1] + my, keepLo[2] + mz, keepHi[0] + mx, keepHi[1] + my, keepHi[2] + mz});
        }
        return null;
    }
}
