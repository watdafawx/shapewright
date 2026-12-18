package io.github.watdafawx.shapewright.palette;

import io.github.watdafawx.shapewright.palette.PaletteSuggester.Mode;
import io.github.watdafawx.shapewright.palette.PaletteSuggester.Role;
import io.github.watdafawx.shapewright.palette.PaletteSuggester.Swatch;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ArchitecturalPaletteTest {

    // Stand-in for scanned colors: vanilla greys, woods and wools, plus a modded andesite family
    private static final List<Swatch> BLOCKS = List.of(
            new Swatch("minecraft:stone_bricks", 0x7A7A7A),
            new Swatch("minecraft:cobblestone", 0x7F7F7F),
            new Swatch("minecraft:smooth_stone", 0x9E9E9E),
            new Swatch("minecraft:andesite", 0x888889),
            new Swatch("minecraft:polished_andesite", 0x848685),
            new Swatch("minecraft:tuff", 0x6C6D66),
            new Swatch("minecraft:deepslate_tiles", 0x363637),
            new Swatch("minecraft:polished_blackstone", 0x35303A),
            new Swatch("minecraft:calcite", 0xDFE0DC),
            new Swatch("minecraft:white_concrete", 0xCFD5D6),
            new Swatch("minecraft:oak_planks", 0xA2834F),
            new Swatch("minecraft:spruce_planks", 0x735531),
            new Swatch("minecraft:dark_oak_planks", 0x432B14),
            new Swatch("minecraft:red_wool", 0xA12722),
            new Swatch("minecraft:orange_wool", 0xF07613),
            new Swatch("minecraft:yellow_wool", 0xF8C527),
            new Swatch("minecraft:blue_wool", 0x35399D),
            new Swatch("minecraft:cyan_wool", 0x158991),
            new Swatch("minecraft:terracotta", 0x985E43),
            new Swatch("minecraft:white_terracotta", 0xD1B2A1),
            new Swatch("minecraft:copper_block", 0xC06B4F),
            new Swatch("create:cut_andesite", 0x8A8C87),
            new Swatch("create:polished_cut_andesite", 0x80827E),
            new Swatch("create:andesite_casing", 0x9A9890),
            new Swatch("create:cut_andesite_bricks", 0x747672));

    private static Swatch get(String id) {
        return BLOCKS.stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow();
    }

    private static double[] lch(Swatch s) {
        return PaletteSuggester.lch(PaletteSuggester.lab(s.rgb()));
    }

    @Test
    void architecturalFollowsSeventyTwentyTen() {
        List<Swatch> out = PaletteSuggester.suggest(Mode.ARCHITECTURAL, List.of(get("minecraft:stone_bricks")), BLOCKS, 4, 0);
        assertEquals(4, out.size(), out.toString());
        Swatch base = out.get(0), secondary = out.get(1), trim = out.get(2), accent = out.get(3);
        assertEquals("minecraft:stone_bricks", base.id(), "a calm first block is the base");

        double[] b = lch(base), s = lch(secondary), t = lch(trim), a = lch(accent);
        assertTrue(s[1] <= 22, "secondary stays calm: " + secondary);
        assertTrue(Math.abs(s[0] - b[0]) <= 14, "secondary is close in value: " + secondary);
        assertTrue(Math.abs(t[0] - b[0]) >= 20, "trim contrasts in lightness: " + trim);
        assertTrue(t[1] <= 22, "trim stays low in chroma: " + trim);
        assertTrue(a[1] > Math.max(b[1], Math.max(s[1], t[1])), "accent is the most colorful: " + accent);
    }

    @Test
    void architecturalFiveFollowsFloorSlots() {
        List<Swatch> out = PaletteSuggester.suggest(Mode.ARCHITECTURAL, List.of(get("minecraft:oak_planks")), BLOCKS, 5, 0);
        assertEquals(5, out.size(), out.toString());
        double[] base = lch(out.get(0)), primary = lch(out.get(1)), trim = lch(out.get(3));
        assertTrue(Math.abs(primary[0] - base[0]) >= 6, "primary is a step lighter or darker: " + out);
        assertTrue(Math.abs(trim[0] - base[0]) >= 20, "trim contrasts: " + out);
    }

    @Test
    void colorfulFirstBlockBecomesTheAccentWithACalmBase() {
        List<Swatch> out = PaletteSuggester.suggest(Mode.ARCHITECTURAL, List.of(get("minecraft:red_wool")), BLOCKS, 4, 0);
        assertEquals("minecraft:red_wool", out.getLast().id(), out.toString());
        assertTrue(lch(out.getFirst())[1] <= 22, "base is calm: " + out.getFirst());
    }

    @Test
    void architecturalRerollsStayDisciplined() {
        Set<List<Swatch>> seen = new HashSet<>();
        for (long seed = 1; seed <= 12; seed++) {
            List<Swatch> out = PaletteSuggester.suggest(Mode.ARCHITECTURAL, List.of(get("minecraft:calcite")), BLOCKS, 4, seed);
            seen.add(out);
            assertTrue(lch(out.get(1))[1] <= 22, "secondary calm on reroll " + seed + ": " + out);
            assertEquals(out.size(), new HashSet<>(out).size());
        }
        assertTrue(seen.size() > 1, "rerolls vary");
    }

    @Test
    void materialTokensDropFormsColorsAndVariants() {
        assertEquals(Set.of("andesite"), PaletteSuggester.materialTokens("create:cut_andesite_bricks"));
        assertEquals(Set.of("stone"), PaletteSuggester.materialTokens("chipped:mossy_stone_bricks_3"));
        assertEquals(Set.of("terracotta"), PaletteSuggester.materialTokens("minecraft:red_terracotta"));
        assertEquals(Set.of("bricks"), PaletteSuggester.materialTokens("minecraft:bricks"), "never empty");
    }

    @Test
    void familyBonusForSharedMaterialAndMod() {
        double stemAndMod = PaletteSuggester.familyBonus("create:cut_andesite", "create:andesite_casing");
        double stemOnly = PaletteSuggester.familyBonus("create:cut_andesite", "minecraft:polished_andesite");
        double modOnly = PaletteSuggester.familyBonus("create:cut_andesite", "create:zinc_block");
        double none = PaletteSuggester.familyBonus("minecraft:red_wool", "minecraft:red_terracotta");
        assertEquals(PaletteSuggester.STEM_BONUS + PaletteSuggester.NAMESPACE_BONUS, stemAndMod);
        assertEquals(PaletteSuggester.STEM_BONUS, stemOnly);
        assertEquals(PaletteSuggester.NAMESPACE_BONUS, modOnly);
        assertEquals(0, none, "a shared color is not a shared material");
        assertEquals(0, PaletteSuggester.familyBonus("minecraft:stone", "minecraft:granite"), "vanilla is not a family");
    }

    @Test
    void familyBonusPairsModdedBlocksWithTheirOwnKind() {
        // An outsider slightly nearer the target loses to a block of the anchor's family
        Swatch anchor = new Swatch("create:cut_andesite", 0x8A8C87);
        List<Swatch> pool = List.of(anchor,
                new Swatch("minecraft:gravelish_stone", 0x7A7C78),
                new Swatch("create:polished_cut_andesite", 0x7F817D));
        double[] target = PaletteSuggester.roleTarget(Role.SECONDARY, lch(anchor), 0);
        double[] targetLab = PaletteSuggester.labOf(target);
        double dOut = PaletteSuggester.distance(targetLab, PaletteSuggester.lab(0x7A7C78));
        double dFam = PaletteSuggester.distance(targetLab, PaletteSuggester.lab(0x7F817D));
        assertTrue(dOut < dFam, "the outsider is nearer by color (test setup)");

        Swatch pick = PaletteSuggester.pickRole(Role.SECONDARY, target, lch(anchor)[0], pool, List.of(anchor), anchor.id(), null);
        assertNotNull(pick);
        assertEquals("create:polished_cut_andesite", pick.id());

        List<Swatch> out = PaletteSuggester.suggest(Mode.ARCHITECTURAL, List.of(anchor), BLOCKS, 4, 0);
        assertTrue(out.get(1).id().startsWith("create:"), "secondary from the same family: " + out);
    }

    @Test
    void surfaceGeneratorKeepsLocksAndFillsRoles() {
        List<Swatch> pool = new ArrayList<>(BLOCKS);
        List<Swatch> lights = List.of(new Swatch("minecraft:glowstone", 0xAC8354), new Swatch("minecraft:sea_lantern", 0xACC8BE));
        String[] current = {"minecraft:stone_bricks", null, null, null, null};
        boolean[] locked = {true, false, false, false, false};
        for (int seed = 0; seed < 20; seed++) {
            String[] out = SurfacePaletteGenerator.compose(current, locked, pool, lights, id -> 0x808080, new Random(seed));
            assertEquals("minecraft:stone_bricks", out[0]);
            for (String id : out) assertNotNull(id, "every slot filled: " + String.join(",", out));
            assertEquals(5, new HashSet<>(List.of(out)).size(), "no repeats: " + String.join(",", out));
            double baseL = lch(get(out[0]))[0];
            Swatch trim = pool.stream().filter(w -> w.id().equals(out[3])).findFirst().orElseThrow();
            assertTrue(Math.abs(lch(trim)[0] - baseL) >= 15, "trim contrasts: " + out[3]);
            Swatch secondary = pool.stream().filter(w -> w.id().equals(out[2])).findFirst().orElseThrow();
            assertTrue(lch(secondary)[1] <= 22, "secondary calm: " + out[2]);
        }
    }

    @Test
    void surfaceGeneratorPrefersLightsForTheAccent() {
        List<Swatch> lights = List.of(new Swatch("minecraft:glowstone", 0xAC8354), new Swatch("mymod:lamp", 0xE0D090));
        int lit = 0;
        for (int seed = 0; seed < 40; seed++) {
            String[] out = SurfacePaletteGenerator.compose(new String[5], null, BLOCKS, lights, id -> 0x808080, new Random(seed));
            if (out[4].equals("minecraft:glowstone") || out[4].equals("mymod:lamp")) lit++;
        }
        assertTrue(lit >= 20 && lit < 40, "most accents are lights, not all: " + lit);
    }

    @Test
    void emptyPoolKeepsTheCurrentPalette() {
        String[] current = {"a:a", "a:b", "a:c", "a:d", "a:e"};
        assertArrayEquals(current, SurfacePaletteGenerator.compose(current, null, List.of(), List.of(), id -> 0, new Random(1)));
    }

    @Test
    void blockPoolRulesUseProperties() {
        assertTrue(BlockPool.isArchitectural(BlockPool.Traits.solid("chipped:fancy_stone_3")));
        assertTrue(BlockPool.isArchitectural(BlockPool.Traits.solid("create:cut_andesite")));
        BlockPool.Traits sand = new BlockPool.Traits("minecraft:sand", true, true, false, 0.5f, true, false, false, false, false, false, 0);
        BlockPool.Traits chest = new BlockPool.Traits("mymod:crate", true, true, true, 2f, false, false, false, false, false, false, 0);
        BlockPool.Traits bedrock = new BlockPool.Traits("mymod:unbreakable", true, true, false, -1f, false, false, false, false, false, false, 0);
        BlockPool.Traits leaves = new BlockPool.Traits("mymod:maple_leaves", true, true, false, 0.2f, false, false, false, true, false, false, 0);
        BlockPool.Traits slab = new BlockPool.Traits("minecraft:stone_slab", false, true, false, 2f, false, false, false, false, false, false, 0);
        for (BlockPool.Traits t : List.of(sand, chest, bedrock, leaves, slab)) assertFalse(BlockPool.isArchitectural(t), t.id());
        assertFalse(BlockPool.isArchitectural(BlockPool.Traits.solid("minecraft:iron_ore")), "name fallback: ore");
        assertFalse(BlockPool.isArchitectural(BlockPool.Traits.solid("minecraft:tnt")), "name fallback: tnt");
        assertTrue(BlockPool.isArchitectural(BlockPool.Traits.solid("mymod:reactor_core_block")), "'core' is not 'ore'");
        assertFalse(BlockPool.isArchitectural(BlockPool.Traits.solid("minecraft:blue_glazed_terracotta")), "glazed terracotta is too busy");
        assertTrue(BlockPool.isArchitectural(BlockPool.Traits.solid("minecraft:blue_terracotta")), "plain terracotta stays");

        BlockPool.Traits lamp = BlockPool.Traits.solid("mymod:lamp", 15);
        assertTrue(BlockPool.isEmissive(lamp));
        assertFalse(BlockPool.isEmissive(BlockPool.Traits.solid("minecraft:crying_obsidian", 10)));
        assertTrue(BlockPool.accepts(lamp, null, null, true));
        assertFalse(BlockPool.accepts(lamp, null, null, false), "lights are kept out of the base pool");

        assertTrue(BlockPool.accepts(BlockPool.Traits.solid("create:cut_andesite"), "create", null, false));
        assertFalse(BlockPool.accepts(BlockPool.Traits.solid("minecraft:stone"), "create", null, false));
        assertTrue(BlockPool.accepts(BlockPool.Traits.solid("minecraft:stone"), "  ", null, false), "blank filter is all mods");
        assertFalse(BlockPool.accepts(BlockPool.Traits.solid("minecraft:stone"), null, id -> false, false), "source rule applies");
    }

    // ---- Survival stock: Swap Missing ----

    private static int rgbOf(String id) {
        return BLOCKS.stream().filter(s -> s.id().equals(id)).findFirst().map(Swatch::rgb).orElse(0x808080);
    }

    private static final Swatch RED_LAMP = new Swatch("test:red_lamp", 0xB02020);

    @Test
    void swapMissingTakesTheClosestBlockInStock() {
        String[] current = {"minecraft:stone_bricks", "minecraft:oak_planks", "minecraft:spruce_planks",
                "minecraft:deepslate_tiles", "minecraft:red_wool"};
        int[] need = {100, 20, 20, 30, 5};
        java.util.Map<String, Integer> have = new java.util.HashMap<>();
        have.put("minecraft:stone_bricks", 10);       // short
        have.put("minecraft:cobblestone", 50);        // close to stone bricks but not enough
        have.put("minecraft:polished_andesite", 150);
        have.put("minecraft:andesite", 200);
        have.put("minecraft:oak_planks", 64);         // covered
        have.put("minecraft:spruce_planks", 5);       // short
        have.put("minecraft:dark_oak_planks", 40);
        have.put("minecraft:deepslate_tiles", 30);    // exactly enough
        have.put("minecraft:orange_wool", 10);
        have.put(RED_LAMP.id(), 10);
        List<Swatch> pool = BLOCKS.stream().filter(s -> have.containsKey(s.id())).toList();

        String[] out = SurfacePaletteGenerator.swapMissing(current, need, have, pool, List.of(RED_LAMP), ArchitecturalPaletteTest::rgbOf);
        assertEquals("minecraft:polished_andesite", out[0], "the nearest grey with 100 in stock");
        assertEquals("minecraft:oak_planks", out[1], "a covered slot is kept");
        assertEquals("minecraft:dark_oak_planks", out[2], "the nearest brown with 20 in stock");
        assertEquals("minecraft:deepslate_tiles", out[3], "exactly enough is enough");
        assertEquals(RED_LAMP.id(), out[4], "the accent may become a light");
        assertEquals(5, new HashSet<>(List.of(out)).size(), "no block in two slots: " + List.of(out));
        for (int i = 0; i < out.length; i++) assertFalse(SurfacePaletteGenerator.isShort(out[i], need[i], have), "slot " + i + " covered");
        assertEquals("minecraft:stone_bricks", current[0], "the input is not changed");
    }

    @Test
    void swapMissingKeepsLightsOutOfTheBaseAndSkipsUnneededSlots() {
        String[] current = {"minecraft:red_wool", "minecraft:oak_planks", "minecraft:calcite", "minecraft:tuff", "minecraft:cyan_wool"};
        int[] need = {40, 0, 10, 0, 0};
        java.util.Map<String, Integer> have = java.util.Map.of(RED_LAMP.id(), 64, "minecraft:white_concrete", 5);
        String[] out = SurfacePaletteGenerator.swapMissing(current, need, have, List.of(new Swatch("minecraft:white_concrete", 0xCFD5D6)),
                List.of(RED_LAMP), ArchitecturalPaletteTest::rgbOf);
        assertEquals("minecraft:red_wool", out[0], "only the accent takes a light; nothing else covers 40");
        assertEquals("minecraft:oak_planks", out[1], "a slot that places nothing is never short");
        assertEquals("minecraft:calcite", out[2], "5 white concrete do not cover 10");
        assertEquals("minecraft:cyan_wool", out[4]);
    }

    @Test
    void swapMissingNeverReusesAnotherSlotsBlock() {
        String[] current = {"minecraft:andesite", "minecraft:polished_andesite", "minecraft:oak_planks", "minecraft:tuff", "minecraft:red_wool"};
        int[] need = {50, 10, 0, 0, 0};
        // polished andesite is the nearest to andesite, and it is in stock, but the primary already uses it
        java.util.Map<String, Integer> have = java.util.Map.of("minecraft:polished_andesite", 500, "minecraft:stone_bricks", 60);
        List<Swatch> pool = List.of(get("minecraft:polished_andesite"), get("minecraft:stone_bricks"));
        String[] out = SurfacePaletteGenerator.swapMissing(current, need, have, pool, List.of(), ArchitecturalPaletteTest::rgbOf);
        assertEquals("minecraft:stone_bricks", out[0]);
        assertEquals("minecraft:polished_andesite", out[1], "covered");
    }

    @Test
    void mostCommonRanksSampledBlocks() {
        List<String> samples = new ArrayList<>(List.of("a", "b", "b", "c", "b", "a"));
        samples.add(null);
        assertEquals(List.of("b", "a"), SurfacePaletteGenerator.mostCommon(samples, 2));
        assertEquals(List.of("b", "a", "c"), SurfacePaletteGenerator.mostCommon(samples, 9));
        assertEquals(List.of("x", "y"), SurfacePaletteGenerator.mostCommon(List.of("x", "y"), 2), "ties keep first-seen order");
        assertTrue(SurfacePaletteGenerator.mostCommon(List.of(), 2).isEmpty());
    }
}