package io.github.watdafawx.shapewright.palette;

import io.github.watdafawx.shapewright.palette.PaletteSuggester.Swatch;
import io.github.watdafawx.shapewright.palette.PaletteWorkbench.Card;
import io.github.watdafawx.shapewright.palette.PaletteWorkbench.Context;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The palette generator's rules on stand-in colours for the vanilla blocks (no game needed). */
class PaletteWorkbenchTest {

    private static final String[][] POOL = {
            {"minecraft:stone", "7D7D7D"}, {"minecraft:cobblestone", "808080"}, {"minecraft:stone_bricks", "7A7A7A"},
            {"minecraft:mossy_stone_bricks", "727A6A"}, {"minecraft:mossy_cobblestone", "6F7D63"},
            {"minecraft:andesite", "888889"}, {"minecraft:polished_andesite", "848685"}, {"minecraft:tuff", "6C6D66"},
            {"minecraft:tuff_bricks", "6E6F68"}, {"minecraft:deepslate", "505053"}, {"minecraft:cobbled_deepslate", "4D4D50"},
            {"minecraft:deepslate_bricks", "474748"}, {"minecraft:deepslate_tiles", "363637"}, {"minecraft:polished_deepslate", "484849"},
            {"minecraft:blackstone", "2A2429"}, {"minecraft:polished_blackstone", "353036"}, {"minecraft:smooth_stone", "9E9E9E"},
            {"minecraft:calcite", "DFE0DC"}, {"minecraft:smooth_basalt", "484849"}, {"minecraft:basalt", "4B4B50"},
            {"minecraft:white_concrete", "CFD5D6"}, {"minecraft:light_gray_concrete", "7D7D73"}, {"minecraft:gray_concrete", "36393D"},
            {"minecraft:black_concrete", "080A0F"}, {"minecraft:orange_concrete", "E06101"}, {"minecraft:blue_concrete", "2C2E8F"},
            {"minecraft:cyan_concrete", "157788"}, {"minecraft:red_concrete", "8E2121"}, {"minecraft:yellow_concrete", "F1AF15"},
            {"minecraft:lime_concrete", "5EA818"}, {"minecraft:quartz_block", "EAE5DE"}, {"minecraft:white_terracotta", "D1B2A1"},
            {"minecraft:terracotta", "985E43"}, {"minecraft:red_terracotta", "8F3D2E"}, {"minecraft:orange_terracotta", "A15325"},
            {"minecraft:yellow_terracotta", "BA8524"}, {"minecraft:brown_terracotta", "4D3323"}, {"minecraft:green_terracotta", "4C532A"},
            {"minecraft:blue_terracotta", "4A3B5B"}, {"minecraft:purple_terracotta", "764656"}, {"minecraft:magenta_terracotta", "95586C"},
            {"minecraft:oak_planks", "A2834F"}, {"minecraft:spruce_planks", "735531"}, {"minecraft:birch_planks", "C0AF79"},
            {"minecraft:jungle_planks", "A07350"}, {"minecraft:acacia_planks", "A95A32"}, {"minecraft:dark_oak_planks", "432B14"},
            {"minecraft:mangrove_planks", "773634"}, {"minecraft:bamboo_planks", "C2AE53"}, {"minecraft:cherry_planks", "E2B3A9"},
            {"minecraft:crimson_planks", "652E47"}, {"minecraft:warped_planks", "2B6963"}, {"minecraft:oak_log", "6D5534"},
            {"minecraft:spruce_log", "3A2912"}, {"minecraft:dark_oak_log", "3C2E1A"}, {"minecraft:stripped_oak_log", "B29158"},
            {"minecraft:stripped_spruce_log", "7A5B35"}, {"minecraft:sandstone", "D8CB9B"}, {"minecraft:red_sandstone", "BA6A28"},
            {"minecraft:mud_bricks", "89675A"}, {"minecraft:moss_block", "596E2D"}, {"minecraft:iron_block", "DCDCDC"},
            {"minecraft:copper_block", "C06B4F"}, {"minecraft:exposed_copper", "A17E68"}, {"minecraft:weathered_copper", "6C996E"},
            {"minecraft:oxidized_copper", "52A385"}, {"minecraft:purpur_block", "A97CA9"}, {"minecraft:end_stone", "DDDFA5"},
            {"minecraft:prismarine_bricks", "63AB9E"}, {"minecraft:dark_prismarine", "345C4C"}, {"minecraft:prismarine", "639C95"},
            {"minecraft:amethyst_block", "8561BF"}, {"minecraft:obsidian", "0F0B19"}, {"minecraft:red_wool", "A12722"},
            {"minecraft:magenta_wool", "BD44B3"}, {"minecraft:purple_wool", "792AAC"}, {"minecraft:cyan_wool", "158991"},
            {"minecraft:blue_wool", "35399D"}, {"minecraft:green_wool", "546D1B"}, {"minecraft:lime_wool", "70B919"},
            {"minecraft:yellow_wool", "F8C527"}, {"minecraft:orange_wool", "F07613"}, {"minecraft:pink_wool", "ED8DAC"},
            {"minecraft:nether_bricks", "2D161A"}, {"minecraft:red_nether_bricks", "460A0E"}, {"minecraft:light_blue_wool", "3AAFD9"},
            {"create:cut_andesite", "8A8C87"}, {"create:andesite_casing", "9A9890"}, {"create:cut_andesite_bricks", "747672"}};

    private static final String[][] LIGHTS = {
            {"minecraft:glowstone", "AB8354"}, {"minecraft:sea_lantern", "B0CDC3"}, {"minecraft:shroomlight", "EE9A4B"},
            {"minecraft:ochre_froglight", "F3DEA0"}, {"minecraft:verdant_froglight", "E5F0D0"}, {"minecraft:pearlescent_froglight", "F1E6EA"}};

    private static final Map<String, Integer> RGB = new HashMap<>();

    private static List<Swatch> swatches(String[][] rows) {
        List<Swatch> out = new ArrayList<>();
        for (String[] r : rows) {
            int rgb = Integer.parseInt(r[1], 16);
            out.add(new Swatch(r[0], rgb));
            RGB.put(r[0], rgb);
        }
        return out;
    }

    private static final List<Swatch> POOL_SWATCHES = swatches(POOL);
    private static final List<Swatch> LIGHT_SWATCHES = swatches(LIGHTS);

    private static Context context() {
        return new Context(POOL_SWATCHES, LIGHT_SWATCHES, id -> RGB.getOrDefault(id, 0x808080), null, 1);
    }

    private static PaletteWorkbench bench(PalettePurpose purpose, long seed) {
        PaletteWorkbench b = new PaletteWorkbench(purpose, seed);
        b.setContext(context());
        return b;
    }

    private static double[] lch(String id) {
        return PaletteSuggester.lch(PaletteSuggester.lab(RGB.get(id)));
    }

    private static final List<Long> SEEDS = List.of(1L, 7L, 42L, 1234L, 99999L, 31337L);

    @ParameterizedTest
    @EnumSource(PalettePurpose.class)
    void everyPurposeMakesSixFullDistinctCards(PalettePurpose purpose) {
        for (long seed : SEEDS) {
            PaletteWorkbench b = bench(purpose, seed);
            assertTrue(b.generateAll("test"));
            assertEquals(6, b.cards().size());
            Set<String> mains = new HashSet<>();
            for (Card c : b.cards()) {
                for (GenRole r : GenRole.values()) assertFalse(c.block(r).isEmpty(), purpose + " " + seed + " empty " + r + " " + c);
                assertEquals(6, new HashSet<>(c.blocks()).size(), "no block twice in a card: " + c);
                assertTrue(RGB.containsKey(c.block(GenRole.LIGHTING)) && LIGHT_SWATCHES.stream().anyMatch(s -> s.id().equals(c.block(GenRole.LIGHTING))),
                        "lighting is a light: " + c);
                assertTrue(POOL_SWATCHES.stream().noneMatch(s -> s.id().equals(c.block(GenRole.LIGHTING))), "lights are not in the pool");
                mains.add(c.block(GenRole.MAIN));
            }
            assertEquals(6, mains.size(), purpose + " " + seed + ": every card has its own main block " + mains);
        }
    }

    @ParameterizedTest
    @EnumSource(PalettePurpose.class)
    void rolesKeepTheirColourDiscipline(PalettePurpose purpose) {
        for (long seed : SEEDS) {
            PaletteWorkbench b = bench(purpose, seed);
            b.generateAll("test");
            for (Card c : b.cards()) {
                double[] main = lch(c.block(GenRole.MAIN));
                double[] foundation = lch(c.block(GenRole.FOUNDATION));
                double[] trim = lch(c.block(GenRole.TRIM));
                double[] accent = lch(c.block(GenRole.ACCENT));
                String why = purpose + " " + seed + " " + c.blocks();
                assertTrue(main[1] <= purpose.mainMaxChroma + 0.5, "main is calm: " + why);
                assertTrue(foundation[1] <= 22, "foundation is calm: " + why);
                if (main[0] >= 40) assertTrue(foundation[0] < main[0] - 4, "foundation sits darker than the main block: " + why);
                assertTrue(Math.abs(trim[0] - main[0]) >= 15, "trim contrasts with the main block: " + why);
                assertTrue(accent[1] > main[1] || accent[1] >= 25, "accent is livelier than the main block: " + why);
            }
        }
    }

    @Test
    void purposesPreferTheirOwnMaterials() {
        Map<PalettePurpose, Set<String>> mains = new HashMap<>();
        for (PalettePurpose purpose : PalettePurpose.values()) {
            Set<String> all = new HashSet<>();
            for (long seed : SEEDS) {
                PaletteWorkbench b = bench(purpose, seed);
                b.generateAll("test");
                for (Card c : b.cards()) {
                    String main = c.block(GenRole.MAIN);
                    assertTrue(purpose.likes(GenRole.MAIN, main), purpose + " main " + main + " is one it likes");
                    assertFalse(purpose.avoids(main), purpose + " main " + main + " does not belong");
                    all.add(main);
                }
            }
            mains.put(purpose, all);
        }
        // Meaningfully different: the main blocks of castle and natural (or modern and medieval) hardly overlap
        assertTrue(overlap(mains.get(PalettePurpose.CASTLE), mains.get(PalettePurpose.NATURAL)) <= 1, "castle vs natural");
        assertTrue(overlap(mains.get(PalettePurpose.MODERN), mains.get(PalettePurpose.MEDIEVAL)) <= 1, "modern vs medieval");
        assertTrue(overlap(mains.get(PalettePurpose.INDUSTRIAL), mains.get(PalettePurpose.FANTASY)) <= 1, "industrial vs fantasy");
        // Modern is concrete and quartz, never planks or cobblestone
        for (String id : mains.get(PalettePurpose.MODERN)) assertFalse(id.contains("planks") || id.contains("cobble"), id);
        // Lighting follows the mood: warm for castle, cool for modern
        PaletteWorkbench castle = bench(PalettePurpose.CASTLE, 5);
        castle.generateAll("test");
        for (Card c : castle.cards()) assertTrue(PalettePurpose.CASTLE.likes(GenRole.LIGHTING, c.block(GenRole.LIGHTING)), c.toString());
        PaletteWorkbench modern = bench(PalettePurpose.MODERN, 5);
        modern.generateAll("test");
        for (Card c : modern.cards()) assertTrue(PalettePurpose.MODERN.likes(GenRole.LIGHTING, c.block(GenRole.LIGHTING)), c.toString());
    }

    private static int overlap(Set<String> a, Set<String> b) {
        Set<String> both = new HashSet<>(a);
        both.retainAll(b);
        return both.size();
    }

    @Test
    void sameSeedSameCardsAndRerollsDiffer() {
        PaletteWorkbench a = bench(PalettePurpose.CASTLE, 11), b = bench(PalettePurpose.CASTLE, 11);
        a.generateAll("x");
        b.generateAll("x");
        assertEquals(a.cards(), b.cards(), "deterministic");
        List<Card> first = a.cards();
        a.generateAll("x");
        assertNotEquals(first, a.cards(), "a reroll gives something new");
    }

    @Test
    void locksSurviveEveryRerollAndTheRestFollowsThem() {
        PaletteWorkbench b = bench(PalettePurpose.MEDIEVAL, 3);
        b.generateAll("first");
        String lockedMain = b.card(0).block(GenRole.MAIN), lockedTrim = b.card(2).block(GenRole.TRIM), lockedFoundation = b.card(0).block(GenRole.FOUNDATION);
        assertTrue(b.toggleLock(0, GenRole.MAIN));
        assertTrue(b.toggleLock(0, GenRole.FOUNDATION));
        assertTrue(b.toggleLock(2, GenRole.TRIM));
        assertEquals(3, b.lockCount());
        Set<String> secondaries = new HashSet<>();
        for (int i = 0; i < 12; i++) {
            if (i % 3 == 0) b.setPurpose(PalettePurpose.values()[i % PalettePurpose.values().length], "purpose");
            else if (i % 3 == 1) b.rerollCard(0, "card");
            else b.generateAll("all");
            assertEquals(lockedMain, b.card(0).block(GenRole.MAIN), "locked main after " + i);
            assertEquals(lockedFoundation, b.card(0).block(GenRole.FOUNDATION), "locked foundation after " + i);
            assertEquals(lockedTrim, b.card(2).block(GenRole.TRIM), "locked trim after " + i);
            assertTrue(b.card(0).locked(GenRole.MAIN) && b.card(2).locked(GenRole.TRIM), "locks stay");
            secondaries.add(b.card(0).block(GenRole.SECONDARY));
            // Never a copy of the locked block in another slot of the same card
            assertEquals(6, new HashSet<>(b.card(0).blocks()).size());
        }
        assertTrue(secondaries.size() >= 2, "the unlocked slots still change: " + secondaries);
        b.clearLocks();
        assertEquals(0, b.lockCount());
        assertFalse(b.toggleLock(0, GenRole.MAIN) && b.card(0).block(GenRole.MAIN).isEmpty());
    }

    @Test
    void aLockedAccentSetsTheColoursAroundIt() {
        PaletteWorkbench b = bench(PalettePurpose.MODERN, 8);
        PaletteWorkbench.Card start = new Card(List.of("", "", "", "", "minecraft:orange_concrete", ""), 1 << GenRole.ACCENT.ordinal());
        List<Card> out = PaletteWorkbench.generate(context(), PalettePurpose.MODERN, List.of(start, Card.empty(), Card.empty(), Card.empty(), Card.empty(), Card.empty()), 4);
        assertEquals("minecraft:orange_concrete", out.getFirst().block(GenRole.ACCENT));
        assertFalse(out.getFirst().block(GenRole.MAIN).isEmpty());
        assertTrue(lch(out.getFirst().block(GenRole.MAIN))[1] <= 14, "a calm main block is found for the colourful accent");
        assertNotNull(b);
    }

    @Test
    void similarBlocksAreCloseCompatibleAndCycle() {
        PaletteWorkbench b = bench(PalettePurpose.CASTLE, 2);
        b.generateAll("x");
        Card card = b.card(0);
        for (GenRole role : GenRole.values()) {
            List<String> sims = PaletteWorkbench.similar(context(), PalettePurpose.CASTLE, card, role, 10);
            assertFalse(sims.isEmpty(), "something similar for " + role);
            for (String id : sims) {
                assertNotEquals(card.block(role), id);
                assertFalse(card.blocks().contains(id), "not a block the card already has: " + id);
                boolean isLight = LIGHT_SWATCHES.stream().anyMatch(s -> s.id().equals(id));
                assertEquals(role == GenRole.LIGHTING, isLight, role + " " + id);
            }
        }
        // Closer ones come first
        List<String> trims = PaletteWorkbench.similar(context(), PalettePurpose.CASTLE, card, GenRole.TRIM, 10);
        double[] cur = PaletteSuggester.lab(RGB.get(card.block(GenRole.TRIM)));
        double first = PaletteSuggester.distance(cur, PaletteSuggester.lab(RGB.get(trims.getFirst())));
        double last = PaletteSuggester.distance(cur, PaletteSuggester.lab(RGB.get(trims.getLast())));
        assertTrue(first <= last + 20, "ranked by closeness");
        // Asking again walks down the list
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 4; i++) {
            String id = b.replaceSimilar(0, GenRole.SECONDARY);
            assertNotNull(id);
            seen.add(id);
            assertEquals(id, b.card(0).block(GenRole.SECONDARY));
        }
        assertTrue(seen.size() >= 3, "each ask gives a different block: " + seen);
        // A swapped main block stays a plausible main block
        String main = b.replaceSimilar(0, GenRole.MAIN);
        assertNotNull(main);
        assertTrue(lch(main)[1] <= PalettePurpose.CASTLE.mainMaxChroma + 8);
    }

    @Test
    void aLockedBlockIsNotReplaced() {
        PaletteWorkbench b = bench(PalettePurpose.FANTASY, 6);
        b.generateAll("x");
        String trim = b.card(1).block(GenRole.TRIM);
        b.toggleLock(1, GenRole.TRIM);
        assertNull(b.replaceSimilar(1, GenRole.TRIM));
        assertEquals(trim, b.card(1).block(GenRole.TRIM));
    }

    @Test
    void survivalPrefersWhatYouHaveAndAffordable() {
        // The player has plenty of stone-family blocks, a little oak, and one light
        Map<String, Integer> have = new HashMap<>();
        for (String id : List.of("minecraft:stone", "minecraft:cobblestone", "minecraft:stone_bricks", "minecraft:andesite", "minecraft:deepslate",
                "minecraft:deepslate_tiles", "minecraft:polished_blackstone", "minecraft:blackstone", "minecraft:smooth_stone", "minecraft:red_terracotta",
                "minecraft:tuff", "minecraft:mossy_cobblestone", "minecraft:calcite", "minecraft:spruce_planks", "minecraft:polished_andesite",
                "minecraft:red_wool", "minecraft:polished_deepslate", "minecraft:tuff_bricks", "minecraft:deepslate_bricks", "minecraft:cobbled_deepslate")) {
            have.put(id, 200);
        }
        have.put("minecraft:oak_planks", 5);
        have.put("minecraft:glowstone", 100);
        Context survival = new Context(POOL_SWATCHES, LIGHT_SWATCHES, id -> RGB.getOrDefault(id, 0x808080), have, 64);
        for (PalettePurpose purpose : new PalettePurpose[]{PalettePurpose.CASTLE, PalettePurpose.MEDIEVAL}) {
            for (long seed : SEEDS) {
                List<Card> cards = PaletteWorkbench.generate(survival, purpose, List.of(), seed);
                int blocks = 0, affordable = 0;
                for (Card c : cards) {
                    assertTrue(survival.stockOf(c.block(GenRole.MAIN)) >= 64, purpose + " main is affordable: " + c);
                    for (String id : c.blocks()) {
                        blocks++;
                        if (survival.stockOf(id) >= 64) affordable++;
                    }
                }
                assertTrue(affordable >= blocks * 0.8, purpose + " " + seed + ": " + affordable + "/" + blocks + " affordable");
            }
        }
        // Without survival the same pool ignores stock
        assertEquals(0, context().stockPenalty("minecraft:stone"), 0);
        assertTrue(survival.stockPenalty("minecraft:oak_planks") > 0 && survival.stockPenalty("minecraft:oak_planks") < survival.stockPenalty("minecraft:birch_planks"),
                "partly held costs less than none");
        assertEquals(0, survival.stockPenalty("minecraft:stone"), 0);
    }

    @Test
    void swapMissingFixesUnlockedShortSlotsOnly() {
        Map<String, Integer> have = new HashMap<>();
        for (Swatch s : POOL_SWATCHES) have.put(s.id(), 128);
        for (Swatch s : LIGHT_SWATCHES) have.put(s.id(), 128);
        Context survival = new Context(POOL_SWATCHES, LIGHT_SWATCHES, id -> RGB.getOrDefault(id, 0x808080), have, 64);
        // A card whose trim and accent are not in stock, one of them locked
        have.put("minecraft:polished_blackstone", 3);
        have.put("minecraft:red_terracotta", 0);
        Card card = new Card(List.of("minecraft:cobbled_deepslate", "minecraft:stone_bricks", "minecraft:andesite", "minecraft:polished_blackstone",
                "minecraft:red_terracotta", "minecraft:glowstone"), 1 << GenRole.ACCENT.ordinal());
        Card fixed = PaletteWorkbench.swapMissing(survival, PalettePurpose.CASTLE, card);
        assertNotEquals("minecraft:polished_blackstone", fixed.block(GenRole.TRIM), "the short trim was swapped");
        assertTrue(survival.stockOf(fixed.block(GenRole.TRIM)) >= 64);
        assertEquals("minecraft:red_terracotta", fixed.block(GenRole.ACCENT), "the locked accent stays even though it is short");
        assertEquals(card.block(GenRole.MAIN), fixed.block(GenRole.MAIN));
        assertTrue(survival.isShort("minecraft:red_terracotta") && !survival.isShort("minecraft:stone_bricks"));
    }

    @Test
    void undoRedoAndHistory() {
        PaletteWorkbench b = bench(PalettePurpose.NATURAL, 21);
        assertFalse(b.canUndo());
        b.generateAll("one");
        List<Card> one = b.cards();
        b.generateAll("two");
        List<Card> two = b.cards();
        b.replaceSimilar(0, GenRole.TRIM);
        List<Card> three = b.cards();
        assertEquals(3, b.history().size());
        assertTrue(b.canUndo() && !b.canRedo());

        assertTrue(b.undo());
        assertEquals(two, b.cards());
        assertTrue(b.undo());
        assertEquals(one, b.cards());
        assertTrue(b.canRedo());
        assertTrue(b.redo());
        assertEquals(two, b.cards());
        assertTrue(b.redo());
        assertEquals(three, b.cards());
        assertFalse(b.redo());

        // A new change drops the redo steps
        b.undo();
        b.rerollCard(3, "card");
        assertFalse(b.canRedo());

        // Jumping back to a history entry is itself undoable
        List<Card> now = b.cards();
        assertTrue(b.restore(0));
        assertEquals(one, b.cards());
        assertTrue(b.undo());
        assertEquals(now, b.cards());
    }

    @Test
    void changingThePurposeCanBeUndoneToTheOldPurpose() {
        PaletteWorkbench b = bench(PalettePurpose.CASTLE, 4);
        b.generateAll("x");
        b.setPurpose(PalettePurpose.MODERN, "purpose");
        assertEquals(PalettePurpose.MODERN, b.purpose());
        b.undo();
        assertEquals(PalettePurpose.CASTLE, b.purpose());
    }

    @Test
    void variationsKeepTheMainBlockAndLocksAndDiffer() {
        PaletteWorkbench b = bench(PalettePurpose.INDUSTRIAL, 13);
        b.generateAll("x");
        Card base = b.card(2);
        b.toggleLock(2, GenRole.TRIM);
        base = b.card(2);
        assertTrue(b.variationsOf(2));
        assertEquals(base, b.card(0), "the chosen card comes first");
        Set<List<String>> distinct = new HashSet<>();
        for (int i = 1; i < 6; i++) {
            Card v = b.card(i);
            assertEquals(base.block(GenRole.MAIN), v.block(GenRole.MAIN), "the main block stays");
            assertEquals(base.block(GenRole.TRIM), v.block(GenRole.TRIM), "locked block stays");
            assertEquals(6, new HashSet<>(v.blocks()).size());
            assertNotEquals(base.blocks(), v.blocks(), "a variation differs from the original");
            distinct.add(v.blocks());
        }
        assertTrue(distinct.size() >= 4, "and from each other");
    }

    @Test
    void nothingToGenerateFromDoesNothing() {
        PaletteWorkbench b = new PaletteWorkbench(PalettePurpose.CASTLE, 1);
        assertFalse(b.ready());
        assertFalse(b.generateAll("x"));
        assertFalse(b.hasCards());
        assertFalse(b.setPurpose(PalettePurpose.MODERN, "x"));
        assertEquals(PalettePurpose.CASTLE, b.purpose(), "a purpose that could not be used is not kept");
        // A pool without lights still makes cards, with the lighting slot left empty
        Context noLights = new Context(POOL_SWATCHES, List.of(), id -> RGB.getOrDefault(id, 0x808080), null, 1);
        List<Card> cards = PaletteWorkbench.generate(noLights, PalettePurpose.MODERN, List.of(), 3);
        for (Card c : cards) {
            assertEquals("", c.block(GenRole.LIGHTING));
            assertFalse(c.block(GenRole.MAIN).isEmpty());
        }
    }

    @Test
    void usingACard() {
        Card card = new Card(List.of("f", "m", "s", "t", "a", "l"), 0);
        List<String> mixed = PaletteWorkbench.blockIds(card, PalettePattern.RANDOM, false);
        assertEquals(15, mixed.size());
        assertEquals(6, mixed.stream().filter("m"::equals).count());
        assertFalse(mixed.contains("l"));
        assertEquals(16, PaletteWorkbench.blockIds(card, PalettePattern.NOISE, true).size());
        assertEquals(List.of("f", "m", "s", "t"), PaletteWorkbench.blockIds(card, PalettePattern.GRADIENT, true));
        assertEquals(List.of("m", "s", "t"), PaletteWorkbench.blockIds(card, PalettePattern.CHECKER, false));
        assertTrue(PaletteWorkbench.blockIds(card, PalettePattern.RANDOM, true).size() <= BlockPaletteLimit.MAX);

        assertArrayEquals(new String[]{"m", "f", "s", "t", "l"}, PaletteWorkbench.floorSlots(card));
        assertArrayEquals(new String[]{"m", "f", "s", "t", "a"}, PaletteWorkbench.floorSlots(new Card(List.of("f", "m", "s", "t", "a", ""), 0)));
        assertArrayEquals(new String[]{"m", "m", "m", "m", "m"}, PaletteWorkbench.floorSlots(new Card(List.of("", "m", "", "", "", ""), 0)));
        assertArrayEquals(new String[]{"f", "f", "f", "f", "f"}, PaletteWorkbench.floorSlots(new Card(List.of("f", "", "", "", "", ""), 0)));
    }

    /** BlockPalette.MAX_CUSTOM without loading the class (it needs the registry). */
    private static final class BlockPaletteLimit {
        static final int MAX = 16;
    }

    @Test
    void phrasesMatchWholeWordsOnly() {
        assertTrue(PalettePurpose.hasPhrase("red_terracotta", "red"));
        assertFalse(PalettePurpose.hasPhrase("weathered_copper", "red"));
        assertTrue(PalettePurpose.hasPhrase("mossy_stone_bricks", "stone_bricks"));
        assertFalse(PalettePurpose.hasPhrase("sandstone", "stone"));
        assertTrue(PalettePurpose.CASTLE.likes(GenRole.MAIN, "somemod:stone_bricks"));
        assertFalse(PalettePurpose.MODERN.likes(GenRole.MAIN, "minecraft:cobblestone"));
    }
}
