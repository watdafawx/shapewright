package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ThemedRoomsTest {

    @Test
    void everyRoomReadsAndMatchesItsIndexEntry() {
        assertFalse(ThemedRooms.all().isEmpty());
        for (ThemedRooms.Room room : ThemedRooms.all()) {
            Map<Cell, String> plain = SchematicLibrary.blocks(room.schematic(false));
            Map<Cell, String> marked = SchematicLibrary.blocks(room.schematic(true));
            assertNotNull(plain, room.id());
            assertNotNull(marked, room.id());
            assertEquals(room.count(false), plain.size(), room.id());
            assertEquals(room.count(true), marked.size(), room.id());
            // The same building, in the same place: switching the markers must not move or change it
            plain.forEach((cell, state) -> assertEquals(state, marked.get(cell), () -> room.id() + " at " + cell));
            marked.forEach((cell, state) -> {
                if (!plain.containsKey(cell)) assertTrue(state.endsWith("_stained_glass") || state.endsWith("_carpet"), () -> state + " at " + cell);
            });
            assertTrue(plain.keySet().stream().anyMatch(c -> c.y() == room.floor()), "floor layer");
            for (int cut : room.cuts()) assertTrue(cut > room.floor() && cut < room.size()[1], "cut " + cut);
            // Every block of another mod has a vanilla one to take its place, and they all fit in one packet
            plain.values().forEach(state -> {
                String block = SchematicLibrary.blockId(state);
                assertTrue(block.startsWith("minecraft:") || room.fallbacks().containsKey(block), () -> room.id() + " has no stand-in for " + block);
            });
            room.fallbacks().values().forEach(to -> assertTrue(to.startsWith("minecraft:"), to));
            assertTrue(room.fallbacks().size() <= ShapeParams.MAX_SUBSTITUTIONS, room.id());
            assertTrue(room.count(true) <= new ServerConfig().creativeMaxRoomBlocks,
                    room.id() + " is bigger than a creative player may build by default");
        }
    }

    @Test
    void everyMarkerHasItsMachineInTheGuide() {
        for (ThemedRooms.Room room : ThemedRooms.all()) {
            Map<Cell, String> plain = SchematicLibrary.blocks(room.schematic(false));
            Set<Cell> markers = new HashSet<>(SchematicLibrary.blocks(room.schematic(true)).keySet());
            markers.removeAll(plain.keySet());
            int dx = room.size()[0] / 2, dz = room.size()[2] / 2;
            Set<Cell> covered = new HashSet<>();
            for (RoomGuide.Entry e : RoomGuide.of(room).entries()) {
                assertFalse(e.name().isBlank());
                assertTrue(List.of("machine", "belt", "drive", "chalk", "decor").contains(e.kind()), e.kind());
                assertEquals(0, e.at().length % 6);
                int cells = 0;
                for (int i = 0; i < e.boxes(); i++) {
                    int[] b = e.box(i);
                    for (int x = b[0]; x <= b[3]; x++) for (int y = b[1]; y <= b[4]; y++) for (int z = b[2]; z <= b[5]; z++) {
                        Cell c = new Cell(x - dx, y, z - dz);
                        cells++;
                        covered.add(c);
                        if (!e.whole()) assertTrue(markers.contains(c), () -> room.id() + ": " + e.name() + " has no marker at " + c);
                    }
                }
                assertEquals(e.count(), e.whole() ? e.boxes() : cells, () -> room.id() + " " + e.name());
            }
            markers.removeAll(covered);
            assertTrue(markers.isEmpty(), () -> room.id() + " has markers without a machine: " + markers);
        }
    }

    /** The guide's own arithmetic against the generator: moved block by block, the room must come out the same. */
    @Test
    void theGuideFollowsTheRoomWhenItIsTurnedCroppedAndAnchored() {
        ThemedRooms.Room room = ThemedRooms.all().stream().min(java.util.Comparator.comparingInt(ThemedRooms.Room::blocks)).orElseThrow();
        ShapeParams plain = ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic(room.schematic(true));
        ShapeParams cropped = plain.with("crop_x0", 7).with("crop_y0", 3).with("crop_y1", 10).with("crop_z1", 12);
        int dx = room.size()[0] / 2, dz = room.size()[2] / 2;
        for (ShapeParams base : List.of(plain, cropped, plain.with(ShapeType.ANCHOR_Y, 6), cropped.with(ShapeType.ANCHOR, 3).with(ShapeType.ANCHOR_X, -2))) {
            for (int turn : new int[]{0, 90, 180, 270}) {
                ShapeParams p = base.with(ShapeType.ROTATE_Y, turn);
                RoomGuide.Frame frame = RoomGuide.frame(room, p);
                assertNotNull(frame);
                Set<Cell> moved = new HashSet<>();
                for (Cell c : SchematicLibrary.cells(room.schematic(true))) {
                    int[] b = frame.box(new int[]{c.x() + dx, c.y(), c.z() + dz, c.x() + dx, c.y(), c.z() + dz});
                    if (b != null) moved.add(new Cell(b[0], b[1], b[2]));
                }
                assertEquals(ShapeGenerator.generateLabeled(p, 4096, SchematicLibrary::cells).keySet(), moved, () -> "turned " + turn + " " + p.values());
            }
        }
        assertNull(RoomGuide.frame(room, plain.with(ShapeType.ROTATE_X, 90)));
        assertNull(RoomGuide.frame(room, plain.with(ShapeType.ROTATE_Y, 45)));
    }

    @Test
    void onlyShippedNamesAreLookedUpInTheJar() {
        String id = ThemedRooms.all().getFirst().id();
        assertTrue(ThemedRooms.has("themed/" + id));
        for (String name : List.of("themed/../" + id, "themed/index", "themed/" + id + ".schem", id, "themed/")) {
            assertFalse(ThemedRooms.has(name), name);
            assertNull(SchematicLibrary.blocks(name), name);
        }
    }
}
