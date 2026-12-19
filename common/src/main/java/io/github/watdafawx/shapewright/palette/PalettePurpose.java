package io.github.watdafawx.shapewright.palette;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * What the generated palettes are for. Each purpose prefers different materials per {@link GenRole} (matched on
 * whole words of a block's name, so {@code red} does not match {@code weathered}) and shapes the calm main block
 * (how colourful and how light it may be); it penalises materials that do not belong. The preferences are soft:
 * the colour rules of {@link PaletteWorkbench} still decide, and with a pool that has none of the preferred blocks
 * a purpose falls back to the best colours it can find. Modded blocks are matched by the same words.
 * Lang keys: {@code shapewright.palette.gen.purpose.<name>} and {@code .desc} (what it looks like and which blocks).
 */
public enum PalettePurpose {
    CASTLE(14, 30, 72,
            t("cobblestone", "deepslate", "cobbled_deepslate", "blackstone", "stone_bricks", "andesite", "basalt"),
            t("stone_bricks", "stone", "andesite", "tuff", "deepslate_bricks", "cobblestone", "polished_andesite", "granite_bricks"),
            t("mossy", "cracked", "cobblestone", "andesite", "tuff", "polished_andesite", "deepslate"),
            t("polished_blackstone", "blackstone", "deepslate_tiles", "polished_deepslate", "smooth_stone", "dark_oak", "spruce"),
            t("red", "blue", "crimson", "nether_bricks", "red_nether_bricks", "copper"),
            t("shroomlight", "glowstone", "ochre_froglight"),
            t("quartz", "concrete", "purpur", "prismarine", "amethyst", "glass", "sea_lantern", "pearlescent_froglight", "birch", "bamboo")),

    MODERN(10, 55, 95,
            t("black_concrete", "gray_concrete", "blackstone", "deepslate", "basalt", "smooth_stone", "polished_andesite"),
            t("white_concrete", "light_gray_concrete", "quartz", "calcite", "smooth_stone", "andesite", "polished_andesite", "concrete"),
            t("light_gray_concrete", "gray_concrete", "smooth_stone", "andesite", "polished_andesite", "concrete", "stone"),
            t("black_concrete", "gray_concrete", "polished_blackstone", "deepslate_tiles", "smooth_basalt", "blackstone"),
            t("orange_concrete", "blue_concrete", "cyan_concrete", "red_concrete", "yellow_concrete", "lime_concrete", "birch_planks", "oak_planks"),
            t("sea_lantern", "pearlescent_froglight", "verdant_froglight", "glowstone"),
            t("cobblestone", "mossy", "cracked", "moss", "mud", "log", "purpur", "nether", "crimson", "end_stone", "prismarine", "amethyst", "tuff", "dripstone")),

    MEDIEVAL(32, 45, 90,
            t("cobblestone", "stone_bricks", "mossy_stone_bricks", "andesite", "stone"),
            t("white_terracotta", "stone_bricks", "mossy_stone_bricks", "spruce_planks", "oak_planks", "birch_planks", "sandstone", "smooth_sandstone", "cut_sandstone", "cobblestone"),
            t("oak_planks", "spruce_planks", "stone_bricks", "cobblestone", "mossy", "jungle_planks", "birch_planks", "terracotta"),
            t("dark_oak", "spruce", "oak_log", "dark_oak_log", "stripped", "log", "oak_planks"),
            t("red_terracotta", "orange_terracotta", "yellow_terracotta", "blue_terracotta", "green_terracotta", "red_wool", "brown_wool"),
            t("shroomlight", "ochre_froglight", "glowstone"),
            t("concrete", "quartz", "purpur", "prismarine", "amethyst", "end_stone", "sea_lantern", "iron", "warped", "pearlescent_froglight", "magenta", "lime", "cyan", "light_blue", "pink", "purple")),

    INDUSTRIAL(12, 25, 70,
            t("deepslate", "cobbled_deepslate", "blackstone", "gray_concrete", "basalt", "stone"),
            t("gray_concrete", "light_gray_concrete", "smooth_stone", "iron_block", "andesite", "polished_andesite", "stone", "tuff", "concrete", "casing", "iron"),
            t("deepslate_tiles", "polished_deepslate", "tuff_bricks", "gray", "andesite", "iron", "casing", "stone_bricks"),
            t("black_concrete", "iron_block", "polished_blackstone", "deepslate", "polished_deepslate", "deepslate_tiles", "brass"),
            t("cut_copper", "copper_block", "exposed", "orange_concrete", "yellow_concrete", "orange_terracotta", "oxidized", "waxed", "brass", "red_concrete"),
            t("sea_lantern", "glowstone", "pearlescent_froglight", "ochre_froglight"),
            t("plank", "planks", "log", "mossy", "moss", "wool", "purpur", "amethyst", "prismarine", "cherry", "bamboo", "mud", "sandstone")),

    FANTASY(38, 40, 95,
            t("obsidian", "polished_blackstone", "deepslate_tiles", "end_stone_bricks", "basalt", "blackstone"),
            t("purpur", "end_stone", "end_stone_bricks", "prismarine", "prismarine_bricks", "amethyst", "quartz", "calcite"),
            t("dark_prismarine", "prismarine", "purple", "magenta", "warped", "blue_terracotta", "cyan", "purpur_pillar"),
            t("quartz", "purpur_pillar", "obsidian", "blackstone", "gilded", "chiseled", "crimson"),
            t("amethyst", "magenta", "purple", "cyan", "warped", "pink", "crying_obsidian", "light_blue"),
            t("pearlescent_froglight", "verdant_froglight", "sea_lantern", "shroomlight"),
            t("cobblestone", "oak", "spruce", "birch", "jungle", "andesite", "iron", "copper", "sandstone", "concrete")),

    NATURAL(34, 35, 85,
            t("mossy_cobblestone", "cobblestone", "mud_bricks", "tuff", "stone_bricks", "andesite", "dripstone"),
            t("planks", "mud_bricks", "sandstone", "moss", "bamboo", "birch", "spruce", "oak", "jungle", "mangrove"),
            t("oak_planks", "spruce_planks", "birch_planks", "jungle_planks", "mossy_stone_bricks", "acacia_planks", "terracotta", "mud"),
            t("log", "stripped", "bamboo_block", "dark_oak", "spruce", "mangrove"),
            t("green_terracotta", "moss", "lime", "orange_terracotta", "red_terracotta", "yellow_terracotta", "cherry_planks", "pink_terracotta", "green_wool"),
            t("verdant_froglight", "shroomlight", "ochre_froglight"),
            t("concrete", "quartz", "purpur", "prismarine", "amethyst", "iron", "blackstone", "end_stone", "nether", "chiseled", "polished", "glazed", "magenta", "purple", "cyan", "light_blue"));

    /** The most chroma (LCh) a main block may have, and its lightness range. */
    public final double mainMaxChroma, mainMinL, mainMaxL;
    private final Set<String>[] like;
    private final Set<String> avoid;

    @SuppressWarnings("unchecked")
    PalettePurpose(double mainMaxChroma, double mainMinL, double mainMaxL, Set<String> foundation, Set<String> main,
                   Set<String> secondary, Set<String> trim, Set<String> accent, Set<String> lighting, Set<String> avoid) {
        this.mainMaxChroma = mainMaxChroma;
        this.mainMinL = mainMinL;
        this.mainMaxL = mainMaxL;
        this.like = new Set[]{foundation, main, secondary, trim, accent, lighting};
        this.avoid = avoid;
    }

    private static Set<String> t(String... words) {
        return new HashSet<>(Arrays.asList(words));
    }

    public String nameKey() {
        return "shapewright.palette.gen.purpose." + name().toLowerCase(Locale.ROOT);
    }

    public String descKey() {
        return nameKey() + ".desc";
    }

    /** True when the block's name has one of the words this purpose likes for the role. */
    public boolean likes(GenRole role, String id) {
        return matches(like[role.ordinal()], id);
    }

    /** True when the block's name has a word that does not belong in this purpose. */
    public boolean avoids(String id) {
        return matches(avoid, id);
    }

    /** The words this purpose likes for a role (for tests and tooltips). */
    public Set<String> words(GenRole role) {
        return Set.copyOf(like[role.ordinal()]);
    }

    /** Whether a phrase of whole words (joined with {@code _}) occurs in the block's path. */
    static boolean hasPhrase(String path, String phrase) {
        return ("_" + path + "_").contains("_" + phrase + "_");
    }

    private static boolean matches(Set<String> phrases, String id) {
        String path = PaletteSuggester.path(id);
        for (String p : phrases) if (hasPhrase(path, p)) return true;
        return false;
    }

    public static PalettePurpose byName(String name, PalettePurpose fallback) {
        if (name == null) return fallback;
        try {
            return valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
