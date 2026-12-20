package io.github.watdafawx.shapewright.config;

import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ShapeType;
import io.github.watdafawx.shapewright.shape.ThemedRooms;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerConfigTest {

    private static ShapeParams room() {
        return ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic(ThemedRooms.all().getFirst().schematic(true));
    }

    private static ShapeParams plainSchematic() {
        return ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic("my_house");
    }

    @Test
    void theOldRoomLimitIsRaisedOnceAndAChosenOneIsKept() {
        // saved before the limit was raised: the old default moves up, anything else was chosen
        assertEquals(1_000_000, ServerConfig.fromJson("{\"creativeMaxRoomBlocks\":500000}").creativeMaxRoomBlocks);
        assertEquals(200_000, ServerConfig.fromJson("{\"creativeMaxRoomBlocks\":200000}").creativeMaxRoomBlocks);
        // chosen since then: it survives being saved and read again
        ServerConfig chosen = new ServerConfig();
        chosen.creativeMaxRoomBlocks = 500_000;
        assertEquals(500_000, ServerConfig.fromJson(chosen.toJson()).creativeMaxRoomBlocks);
    }

    @Test
    void theSurvivalRoomLimitIsSavedLoadedCopiedAndClamped() {
        assertEquals(ServerConfig.DEFAULT_ROOM_BLOCKS, new ServerConfig().survivalMaxRoomBlocks);
        // a file from before the key existed gets the default, whatever else it holds
        assertEquals(ServerConfig.DEFAULT_ROOM_BLOCKS, ServerConfig.fromJson("{\"survivalMaxBlocksPlaced\":300}").survivalMaxRoomBlocks);
        assertEquals(ServerConfig.DEFAULT_ROOM_BLOCKS, ServerConfig.fromJson("{\"creativeMaxRoomBlocks\":500000}").survivalMaxRoomBlocks);
        assertEquals(ServerConfig.DEFAULT_ROOM_BLOCKS, ServerConfig.fromJson("not json").survivalMaxRoomBlocks);

        ServerConfig chosen = new ServerConfig();
        chosen.survivalMaxRoomBlocks = 30_000;
        assertEquals(30_000, ServerConfig.fromJson(chosen.toJson()).survivalMaxRoomBlocks); // what the sync packet carries
        ServerConfig copy = new ServerConfig();
        copy.copyFrom(chosen);
        assertEquals(30_000, copy.survivalMaxRoomBlocks);
        copy.reset();
        assertEquals(ServerConfig.DEFAULT_ROOM_BLOCKS, copy.survivalMaxRoomBlocks);

        assertEquals(1, ServerConfig.fromJson("{\"survivalMaxRoomBlocks\":0}").survivalMaxRoomBlocks);
        assertTrue(ServerConfig.fromJson("{\"survivalMaxRoomBlocks\":2000000000}").survivalMaxRoomBlocks < 2_000_000_000);
    }

    @Test
    void aSurvivalPlayerBuildsRoomsAndNothingElseBeyondTheSurvivalLimits() {
        ServerConfig c = new ServerConfig();
        assertEquals(2000, c.survivalMaxBlocksPlaced);
        // rooms: the room limit in both modes
        assertEquals(c.survivalMaxRoomBlocks, c.getMaxBlocksPlaced(false, room()));
        assertEquals(c.creativeMaxRoomBlocks, c.getMaxBlocksPlaced(true, room()));
        assertTrue(c.getMaxBlocksPlaced(false, room()) > c.survivalMaxBlocksPlaced);
        // everything else keeps its own limit: no shape, another schematic, another shape type
        assertEquals(2000, c.getMaxBlocksPlaced(false, null));
        assertEquals(2000, c.getMaxBlocksPlaced(false, plainSchematic()));
        assertEquals(2000, c.getMaxBlocksPlaced(false, ShapeParams.defaults(ShapeType.SPHERE)));
        assertEquals(c.creativeMaxBlocksPlaced, c.getMaxBlocksPlaced(true, plainSchematic()));
        // a smaller room limit never lowers the ordinary one
        c.survivalMaxRoomBlocks = 500;
        assertEquals(2000, c.getMaxBlocksPlaced(false, room()));
        // the two modes are set apart
        c.survivalMaxRoomBlocks = 40_000;
        c.creativeMaxRoomBlocks = 900_000;
        assertEquals(40_000, c.getMaxBlocksPlaced(false, room()));
        assertEquals(900_000, c.getMaxBlocksPlaced(true, room()));
    }

    @Test
    void aRoomIsNotCutOffAtTheSurvivalSideLimit() {
        ServerConfig c = new ServerConfig();
        assertEquals(64, c.survivalMaxBlocksPerAxis);
        assertEquals(c.creativeMaxBlocksPerAxis, c.getMaxBlocksPerAxis(false, room()));
        // every shipped room fits the side limit it gets
        for (ThemedRooms.Room r : ThemedRooms.all()) {
            for (int side : r.size()) assertTrue(side <= c.getMaxBlocksPerAxis(false, ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic(r.schematic(true))), r.id());
        }
        assertEquals(64, c.getMaxBlocksPerAxis(false, null));
        assertEquals(64, c.getMaxBlocksPerAxis(false, plainSchematic()));
        assertEquals(64, c.getMaxBlocksPerAxis(false, ShapeParams.defaults(ShapeType.SPHERE)));
        assertEquals(c.creativeMaxBlocksPerAxis, c.getMaxBlocksPerAxis(true, null));
        assertFalse(ServerConfig.isRoom(plainSchematic()));
        assertTrue(ServerConfig.isRoom(room()));
    }
}
