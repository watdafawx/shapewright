package io.github.watdafawx.shapewright.palette;

import io.github.watdafawx.shapewright.palette.PaletteSuggester.Swatch;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SurfaceSwapsTest {

    @org.junit.jupiter.api.Test
    void wornBaseIsACloseRelativeNeverAContrast() {
        java.util.Map<String, Integer> rgb = java.util.Map.of("minecraft:deepslate_bricks", 0x474747, "minecraft:cracked_deepslate_bricks", 0x3B3B3B,
                "minecraft:orange_terracotta", 0xA15325, "minecraft:black_wool", 0x141519, "minecraft:gray_concrete", 0x36393D);
        var pool = rgb.entrySet().stream().map(e -> new PaletteSuggester.Swatch(e.getKey(), e.getValue())).toList();
        org.junit.jupiter.api.Assertions.assertEquals("minecraft:cracked_deepslate_bricks",
                SurfaceSwaps.wornFrom("minecraft:deepslate_bricks", pool, rgb::get));
        org.junit.jupiter.api.Assertions.assertNull(SurfaceSwaps.wornFrom("minecraft:orange_terracotta",
                pool, rgb::get), "nothing close");
    }

    private static final List<Swatch> POOL = List.of(
            new Swatch("minecraft:white_wool", 0xE9ECEC),
            new Swatch("minecraft:gray_wool", 0x3E4447),
            new Swatch("minecraft:light_gray_wool", 0x8E8E86),
            new Swatch("minecraft:red_wool", 0xA12722),
            new Swatch("minecraft:andesite", 0x888889));
    private static final String[] SLOTS = {"minecraft:stone", "minecraft:white_wool", "minecraft:red_wool", "minecraft:gray_wool", ""};

    private static List<String> nearest(int need, Map<String, Integer> have, int limit) {
        return SurfaceSwaps.nearest(SLOTS, 0, need, have, POOL, id -> 0x7F7F7F, limit);
    }

    @Test
    void offersTheClosestBlocksThePaletteDoesNotUse() {
        List<String> swaps = nearest(10, null, 5);
        assertEquals(2, swaps.size());
        assertTrue(swaps.containsAll(List.of("minecraft:andesite", "minecraft:light_gray_wool")));
        assertEquals(1, nearest(10, null, 1).size());
    }

    @Test
    void blocksThereAreEnoughOfComeFirst() {
        assertEquals("minecraft:light_gray_wool", nearest(10, Map.of("minecraft:light_gray_wool", 10, "minecraft:andesite", 9), 5).getFirst());
        assertEquals("minecraft:andesite", nearest(10, Map.of("minecraft:light_gray_wool", 9, "minecraft:andesite", 10), 5).getFirst());
    }
}
