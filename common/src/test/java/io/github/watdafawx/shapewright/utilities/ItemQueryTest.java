package io.github.watdafawx.shapewright.utilities;

import io.github.watdafawx.shapewright.utilities.ItemQuery.Field;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemQueryTest {

    private static final Map<Field, String> TRAPDOOR = Map.of(
            Field.NAME, "white mangrove trapdoor",
            Field.MOD, "biomesoplenty biomes o' plenty",
            Field.TAG, "minecraft:trapdoors\nminecraft:wooden_trapdoors",
            Field.TOOLTIP, "white mangrove trapdoor\nflammable",
            Field.ID, "biomesoplenty:white_mangrove_trapdoor",
            Field.TAB, "biomes o' plenty");

    private static boolean matches(String query) {
        return ItemQuery.parse(query).matches(TRAPDOOR::get);
    }

    @Test
    void plainWordsMatchNameOrTooltipAndMustAllMatch() {
        assertTrue(matches(""));
        assertTrue(matches("Mangrove TRAP"));
        assertTrue(matches("flammable"));
        assertFalse(matches("mangrove fence"));
        assertFalse(matches("plenty"));
    }

    @Test
    void prefixesPickTheField() {
        assertTrue(matches("@biomes"));
        assertTrue(matches("@\"o' plenty\""));
        assertTrue(matches("#wooden_trap"));
        assertTrue(matches("$flamm"));
        assertTrue(matches("&biomesoplenty:white"));
        assertTrue(matches("%plenty"));
        assertFalse(matches("#flammable"));
        assertFalse(matches("@create"));
    }

    @Test
    void excludesAndAlternatives() {
        assertFalse(matches("-trapdoor"));
        assertTrue(matches("trapdoor -@create"));
        assertTrue(matches("fence | @biomes"));
        assertFalse(matches("fence|@create"));
    }

    @Test
    void halfTypedInputFiltersNothing() {
        assertTrue(matches("@"));
        assertTrue(matches("-"));
        assertFalse(matches("fence |")); // the empty alternative is dropped, so this still asks for a fence
    }
}
