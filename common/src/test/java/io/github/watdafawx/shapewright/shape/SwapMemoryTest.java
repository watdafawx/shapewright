package io.github.watdafawx.shapewright.shape;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SwapMemoryTest {
    private static final Path FILE = Path.of("config", "shapewright-shape-library.json");

    @AfterEach
    void clean() throws IOException {
        ShapeUserState.reset();
        Files.deleteIfExists(FILE);
    }

    @Test
    void swapsSurviveARestartAndFollowTheirSchematic() {
        Map<String, String> chosen = Map.of("occultism:otherstone", "minecraft:stone");
        ShapeUserState.rememberSwaps("base", chosen);
        ShapeUserState.reset();

        ShapeParams design = ShapeUserState.switchSchematic(ShapeParams.defaults(ShapeType.SCHEMATIC), "base");
        assertEquals(chosen, design.substitutions());
        assertEquals(Map.of(), ShapeUserState.switchSchematic(design, "other").substitutions());

        ShapeUserState.rememberSwaps("base", Map.of());
        ShapeUserState.reset();
        assertEquals(Map.of(), ShapeUserState.swaps("base"));
    }
}
