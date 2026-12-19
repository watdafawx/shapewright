package io.github.watdafawx.shapewright.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ServerConfigTest {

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
}
