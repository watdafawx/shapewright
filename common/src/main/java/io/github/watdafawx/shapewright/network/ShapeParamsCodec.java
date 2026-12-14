package io.github.watdafawx.shapewright.network;

import net.minecraft.network.FriendlyByteBuf;
import io.github.watdafawx.shapewright.shape.ShapeGenerator;
import io.github.watdafawx.shapewright.shape.ShapeMods;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ShapeType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Wire format for optional {@link ShapeParams} inside build packets. The server treats the result as
 * untrusted: enum ordinals are bounds-checked, and {@link ShapeParams} clamps every value to its range.
 * <p>
 * Format version {@link #WIRE_VERSION} (mod 5.14.0): each shape also carries its name, modifier stack and sculpt cells,
 * each part its group id, and the main shape its groups. Older versions cannot read it (and the other way round), so
 * the NeoForge channel is registered with this version and a mismatched client is refused when it joins.
 */
public final class ShapeParamsCodec {

    /** Bumped whenever the layout changes; the NeoForge payload channel uses it as its version. */
    public static final String WIRE_VERSION = "23";

    private static final int MAX_VALUES = 128;
    private static final int MAX_STRING = 256;
    private static final int MAX_NAME = 64;
    private static final int MAX_MOD_VALUES = 16;
    /**
     * Most sculpt characters one build packet may carry (all shapes together); C2S custom payloads are capped at 32 KiB.
     * The client checks {@link #sculptChars} before sending.
     */
    public static final int MAX_WIRE_SCULPT = 24_000;

    private ShapeParamsCodec() {}

    public static void write(FriendlyByteBuf buf, @Nullable ShapeParams p) {
        buf.writeBoolean(p != null);
        if (p == null) return;
        writeShape(buf, p);
        buf.writeUtf(p.centerBlock(), MAX_STRING);
        buf.writeVarInt(p.parts().size());
        for (ShapeParams.Part part : p.parts()) {
            writeShape(buf, part.shape());
            buf.writeVarInt(part.operation().ordinal());
            buf.writeVarInt(part.x());
            buf.writeVarInt(part.y());
            buf.writeVarInt(part.z());
            buf.writeUtf(part.block(), 256);
            buf.writeVarInt(part.repeat());
            buf.writeUtf(part.camo(), 256);
            buf.writeUtf(part.group(), 16);
        }
        buf.writeVarInt(p.path().size());
        for (ShapeGenerator.Cell c : p.path()) {
            buf.writeVarInt(c.x());
            buf.writeVarInt(c.y());
            buf.writeVarInt(c.z());
        }
        buf.writeVarInt(p.groups().size());
        for (ShapeParams.Group g : p.groups()) {
            buf.writeUtf(g.id(), 16);
            buf.writeUtf(g.name(), MAX_NAME);
            buf.writeVarInt(g.operation().ordinal());
            buf.writeVarInt(g.x());
            buf.writeVarInt(g.y());
            buf.writeVarInt(g.z());
            buf.writeVarInt(g.repeat());
            buf.writeBoolean(g.hidden());
            writeMirror(buf, g.mirror());
            writeMods(buf, g.mods());
        }
        buf.writeVarInt(p.substitutions().size());
        for (var e : p.substitutions().entrySet()) {
            buf.writeUtf(e.getKey(), MAX_STRING);
            buf.writeUtf(e.getValue(), MAX_STRING);
        }
    }

    /** Sculpt characters a packet with these params carries (main shape and parts). */
    public static int sculptChars(ShapeParams p) {
        int n = p.sculpt().length();
        for (ShapeParams.Part part : p.parts()) n += part.shape().sculpt().length();
        return n;
    }

    public static @Nullable ShapeParams read(FriendlyByteBuf buf) {
        if (!buf.readBoolean()) return null;
        ShapeParams shape = readShape(buf).withCenterBlock(buf.readUtf(MAX_STRING));
        int count = buf.readVarInt();
        if (count < 0 || count > ShapeParams.MAX_PARTS) throw new IllegalArgumentException("Too many shape parts: " + count);
        List<ShapeParams.Part> parts = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ShapeParams partShape = readShape(buf);
            ShapeParams.Operation op = byOrdinal(ShapeParams.Operation.values(), buf.readVarInt());
            parts.add(new ShapeParams.Part(partShape, op, buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                    buf.readUtf(256), buf.readVarInt(), buf.readUtf(256), buf.readUtf(16)));
        }
        int points = buf.readVarInt();
        if (points < 0 || points > ShapeParams.MAX_PATH_POINTS) throw new IllegalArgumentException("Too many path points: " + points);
        List<ShapeGenerator.Cell> path = new ArrayList<>(points);
        for (int i = 0; i < points; i++) path.add(new ShapeGenerator.Cell(buf.readVarInt(), buf.readVarInt(), buf.readVarInt()));
        int groupCount = buf.readVarInt();
        if (groupCount < 0 || groupCount > ShapeParams.MAX_GROUPS) throw new IllegalArgumentException("Too many groups: " + groupCount);
        List<ShapeParams.Group> groups = new ArrayList<>(groupCount);
        for (int i = 0; i < groupCount; i++) {
            String id = buf.readUtf(16);
            String name = buf.readUtf(MAX_NAME);
            ShapeParams.Operation op = byOrdinal(ShapeParams.Operation.values(), buf.readVarInt());
            int x = buf.readVarInt(), y = buf.readVarInt(), z = buf.readVarInt(), repeat = buf.readVarInt();
            boolean hidden = buf.readBoolean();
            ShapeParams.Mirror mirror = readMirror(buf);
            groups.add(new ShapeParams.Group(id, name, op, x, y, z, repeat, hidden, mirror, readMods(buf)));
        }
        int subCount = buf.readVarInt();
        if (subCount < 0 || subCount > ShapeParams.MAX_SUBSTITUTIONS) throw new IllegalArgumentException("Too many substitutions: " + subCount);
        Map<String, String> subs = subCount == 0 ? Map.of() : new HashMap<>(subCount);
        for (int i = 0; i < subCount; i++) {
            subs.put(buf.readUtf(MAX_STRING), buf.readUtf(MAX_STRING));
        }
        return shape.withPartsAndGroups(parts, groups).withPath(path).withSubstitutions(subs);
    }

    private static void writeMirror(FriendlyByteBuf buf, ShapeParams.Mirror m) {
        // A bit per axis that has a plane, then those plane values
        int mask = 0;
        for (int a = 0; a < 3; a++) if (m.get(a) != null) mask |= 1 << a;
        buf.writeByte(mask);
        for (int a = 0; a < 3; a++) if (m.get(a) != null) buf.writeVarInt(m.get(a));
    }

    private static ShapeParams.Mirror readMirror(FriendlyByteBuf buf) {
        int mask = buf.readByte();
        Integer[] planes = new Integer[3];
        for (int a = 0; a < 3; a++) if ((mask & (1 << a)) != 0) planes[a] = buf.readVarInt();
        return new ShapeParams.Mirror(planes[0], planes[1], planes[2]);
    }

    private static void writeMods(FriendlyByteBuf buf, List<ShapeMods.Modifier> mods) {
        buf.writeVarInt(mods.size());
        for (ShapeMods.Modifier m : mods) {
            buf.writeVarInt(m.kind().ordinal());
            buf.writeBoolean(m.on());
            buf.writeVarInt(m.values().size());
            for (var e : m.values().entrySet()) {
                buf.writeUtf(e.getKey(), 32);
                buf.writeDouble(e.getValue());
            }
        }
    }

    private static List<ShapeMods.Modifier> readMods(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > ShapeMods.MAX_MODS) throw new IllegalArgumentException("Too many modifiers: " + count);
        List<ShapeMods.Modifier> mods = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ShapeMods.Kind kind = byOrdinal(ShapeMods.Kind.values(), buf.readVarInt());
            boolean on = buf.readBoolean();
            int n = buf.readVarInt();
            if (n < 0 || n > MAX_MOD_VALUES) throw new IllegalArgumentException("Too many modifier values: " + n);
            Map<String, Double> values = new HashMap<>();
            for (int k = 0; k < n; k++) {
                String key = buf.readUtf(32);
                double value = buf.readDouble();
                if (Double.isFinite(value)) values.put(key, value);
            }
            mods.add(new ShapeMods.Modifier(kind, on, values));
        }
        return mods;
    }

    /** One shape without its parts. */
    private static void writeShape(FriendlyByteBuf buf, ShapeParams p) {
        buf.writeVarInt(p.type().ordinal());
        buf.writeVarInt(p.size());
        buf.writeVarInt(p.values().size());
        for (var e : p.values().entrySet()) {
            buf.writeUtf(e.getKey(), MAX_STRING);
            buf.writeDouble(e.getValue());
        }
        buf.writeVarInt(p.orientation().ordinal());
        buf.writeBoolean(p.hollow());
        buf.writeVarInt(p.sizing().ordinal());
        buf.writeUtf(p.schematic(), MAX_STRING);
        buf.writeBoolean(p.hidden());
        writeMirror(buf, p.mirror());
        buf.writeUtf(p.name(), MAX_NAME);
        writeMods(buf, p.mods());
        buf.writeUtf(p.sculpt(), MAX_WIRE_SCULPT);
    }

    private static ShapeParams readShape(FriendlyByteBuf buf) {
        ShapeType type = byOrdinal(ShapeType.values(), buf.readVarInt());
        int size = buf.readVarInt();
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_VALUES) throw new IllegalArgumentException("Too many shape values: " + count);
        Map<String, Double> values = new HashMap<>();
        for (int i = 0; i < count; i++) {
            String key = buf.readUtf(MAX_STRING);
            double value = buf.readDouble();
            if (Double.isFinite(value)) values.put(key, value);
        }
        ShapeParams.Orientation orientation = byOrdinal(ShapeParams.Orientation.values(), buf.readVarInt());
        boolean hollow = buf.readBoolean();
        ShapeParams.Sizing sizing = byOrdinal(ShapeParams.Sizing.values(), buf.readVarInt());
        String schematic = buf.readUtf(MAX_STRING);
        boolean hidden = buf.readBoolean();
        ShapeParams.Mirror mirror = readMirror(buf);
        String name = buf.readUtf(MAX_NAME);
        List<ShapeMods.Modifier> mods = readMods(buf);
        String sculpt = buf.readUtf(MAX_WIRE_SCULPT);
        return new ShapeParams(type, size, values, orientation, hollow, sizing, schematic, List.of(), "", List.of(),
                hidden, mirror, name, mods, List.of(), sculpt);
    }

    private static <T> T byOrdinal(T[] values, int ordinal) {
        if (ordinal < 0 || ordinal >= values.length) throw new IllegalArgumentException("Bad ordinal " + ordinal);
        return values[ordinal];
    }
}
