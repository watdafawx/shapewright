package io.github.watdafawx.shapewright.shape;

import com.google.gson.Gson;
import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.buildmode.BuildSettings;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Ready-made rooms for other mods' machines, shipped in the jar ({@code data/shapewright/rooms}). A room is a schematic
 * under a name starting with {@link #PREFIX}, so it previews, swaps blocks, is paid for and undone like any other. Each
 * comes twice: the building alone, and with colored glass where the machines belong ({@link Room#schematic}).
 * The files are written by the room simulator's {@code export.sh}; do not edit them by hand.
 */
public final class ThemedRooms {

    /** Names below this folder are looked up in the jar first. */
    public static final String PREFIX = "themed/";
    private static final String FOLDER = "/data/" + Constants.MOD_ID + "/rooms/", SPOTS = "_spots";

    /**
     * @param mod       what the room is listed under: id of the mod it is made for, {@code minecraft} or {@code mix}
     * @param mods      ids of the mods whose blocks it uses for its looks (empty for a room without mods)
     * @param size      width (x), height and length (z)
     * @param blocks    blocks of the building, without the markers
     * @param spots     markers: one per block a machine, belt or shaft takes
     * @param floor     layer of the ground floor, counted from the lowest block
     * @param cuts      layers to cut the building open at to look at each floor, lowest first
     * @param fallbacks unknown block id → the block to use when its mod is not installed
     */
    public record Room(String id, String mod, List<String> mods, int[] size, int blocks, int spots, int floor, String door, int[] cuts,
                       Map<String, String> fallbacks) {

        public String nameKey() { return "shapewright.themed_room." + id; }

        public String schematic(boolean marked) { return PREFIX + id + (marked ? SPOTS : ""); }

        public int count(boolean marked) { return blocks + (marked ? spots : 0); }

        /** The room as a shape to place. {@code sunk}: its floor replaces the ground and its cellar is dug out. */
        public ShapeParams design(boolean marked, boolean sunk, BuildSettings.ReplaceMode mode) {
            ShapeParams p = ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic(schematic(marked))
                    .withSubstitutions(missingFallbacks());
            if (!sunk) return p;
            // Placing into air anchors on top of the clicked block, replacing anchors on the block itself
            int above = mode == BuildSettings.ReplaceMode.ONLY_AIR ? 1 : 0;
            return p.with(TerrainBlender.CLEAR, TerrainBlender.CLEAR_DIG).with(ShapeType.ANCHOR_Y, floor + above);
        }

        /** The fallbacks for blocks this game does not have. */
        private Map<String, String> missingFallbacks() {
            Map<String, String> out = new HashMap<>();
            fallbacks.forEach((from, to) -> {
                ResourceLocation id = ResourceLocation.tryParse(from);
                if (id == null || !BuiltInRegistries.BLOCK.containsKey(id)) out.put(from, to);
            });
            return out;
        }
    }

    private record Index(List<Room> rooms) {}

    private static @Nullable List<Room> rooms;

    private ThemedRooms() {}

    public static synchronized List<Room> all() {
        if (rooms == null) {
            try (InputStream in = ThemedRooms.class.getResourceAsStream(FOLDER + "index.json")) {
                if (in == null) throw new IOException("no index.json");
                Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8);
                rooms = List.copyOf(new Gson().fromJson(reader, Index.class).rooms());
            } catch (IOException | RuntimeException e) {
                Constants.LOG.warn("[Shapewright] Cannot read the themed rooms", e);
                rooms = List.of();
            }
        }
        return rooms;
    }

    /** Whether {@code schematic} names a shipped room. */
    public static boolean has(String schematic) {
        return byName(schematic) != null;
    }

    /** The room a schematic name stands for, marked or not; null for any other schematic. */
    public static @Nullable Room byName(String schematic) {
        if (!schematic.startsWith(PREFIX)) return null;
        for (Room room : all()) if (schematic.equals(room.schematic(false)) || schematic.equals(room.schematic(true))) return room;
        return null;
    }

    /** The file that says which machine goes where; {@code id} must be a room's. */
    static InputStream guide(String id) throws IOException {
        InputStream in = ThemedRooms.class.getResourceAsStream(FOLDER + id + "_guide.json");
        if (in == null) throw new IOException("missing from the jar: the guide of " + id);
        return in;
    }

    /** The room's schematic file; only for names {@link #has} knows. */
    static InputStream open(String schematic) throws IOException {
        InputStream in = ThemedRooms.class.getResourceAsStream(FOLDER + schematic.substring(PREFIX.length()) + ".schem");
        if (in == null) throw new IOException("missing from the jar: " + schematic);
        return in;
    }
}
