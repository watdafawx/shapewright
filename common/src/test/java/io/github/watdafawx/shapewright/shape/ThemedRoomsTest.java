package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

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
    void onlyShippedNamesAreLookedUpInTheJar() {
        String id = ThemedRooms.all().getFirst().id();
        assertTrue(ThemedRooms.has("themed/" + id));
        for (String name : List.of("themed/../" + id, "themed/index", "themed/" + id + ".schem", id, "themed/")) {
            assertFalse(ThemedRooms.has(name), name);
            assertNull(SchematicLibrary.blocks(name), name);
        }
    }
}
