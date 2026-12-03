/**
 * Extra designer themes, appended after the original ten (ids and order of those never change).
 * Slots: [BASE, PRIMARY, SECONDARY, TRIM, ACCENT]. All blocks are full cubes from the block catalog (tests check this).
 */

export interface ThemeDef {
  id: string;
  displayName: string | null;
  blocks: string[];
  /** Lowercase tags for the theme list (grouping and search). */
  tags?: string[];
}

const t = (id: string, displayName: string, tags: string[], blocks: string[]): ThemeDef => ({
  id,
  displayName,
  tags,
  blocks: blocks.map((b) => `minecraft:${b}`),
});

export const extraThemes: ThemeDef[] = [
  t('japanese_temple', 'Japanese Temple', ['architecture', 'warm'], ['white_terracotta', 'dark_oak_planks', 'red_terracotta', 'stripped_dark_oak_log', 'ochre_froglight']),
  t('viking_hall', 'Viking Hall', ['architecture', 'wood'], ['spruce_planks', 'dark_oak_planks', 'stripped_spruce_log', 'cobblestone', 'shroomlight']),
  t('mediterranean', 'Mediterranean', ['architecture', 'cool'], ['white_concrete', 'blue_terracotta', 'orange_terracotta', 'smooth_sandstone', 'glowstone']),
  t('steampunk', 'Steampunk', ['architecture', 'industrial'], ['gray_concrete', 'cut_copper', 'iron_block', 'weathered_cut_copper', 'ochre_froglight']),
  t('cyberpunk', 'Cyberpunk', ['neon', 'dark'], ['black_concrete', 'magenta_concrete', 'cyan_concrete', 'purple_concrete', 'pearlescent_froglight']),
  t('egyptian_sands', 'Egyptian Sands', ['architecture', 'biome', 'warm'], ['smooth_sandstone', 'cut_sandstone', 'lapis_block', 'gold_block', 'glowstone']),
  t('atlantis', 'Atlantis', ['ocean', 'cool'], ['prismarine', 'prismarine_bricks', 'dark_prismarine', 'cyan_terracotta', 'sea_lantern']),
  t('blackstone_keep', 'Blackstone Keep', ['architecture', 'dark', 'stone'], ['blackstone', 'polished_blackstone_bricks', 'deepslate_tiles', 'gilded_blackstone', 'shroomlight']),
  t('cottage_garden', 'Cottage Garden', ['pastel', 'wood'], ['white_terracotta', 'oak_planks', 'mossy_cobblestone', 'stripped_oak_log', 'ochre_froglight']),
  t('desert_oasis', 'Desert Oasis', ['biome', 'warm'], ['smooth_sandstone', 'jungle_planks', 'moss_block', 'cut_sandstone', 'verdant_froglight']),
  t('candy_shop', 'Candy Shop', ['pastel', 'concrete'], ['white_concrete_powder', 'pink_concrete', 'light_blue_concrete', 'magenta_concrete_powder', 'pearlescent_froglight']),
  t('cherry_grove', 'Cherry Grove', ['biome', 'pastel', 'wood'], ['cherry_planks', 'white_terracotta', 'stripped_cherry_log', 'pink_terracotta', 'pearlescent_froglight']),
  t('birch_cabin', 'Birch Cabin', ['wood', 'cool'], ['birch_planks', 'stripped_birch_log', 'spruce_planks', 'dark_oak_planks', 'ochre_froglight']),
  t('jungle_ruin', 'Jungle Ruin', ['biome', 'stone'], ['mossy_stone_bricks', 'moss_block', 'jungle_planks', 'mossy_cobblestone', 'verdant_froglight']),
  t('snowy_lodge', 'Snowy Lodge', ['biome', 'cool', 'wood'], ['snow_block', 'spruce_planks', 'packed_ice', 'stripped_spruce_log', 'ochre_froglight']),
  t('frozen_palace', 'Frozen Palace', ['biome', 'cool', 'light'], ['packed_ice', 'blue_ice', 'white_concrete', 'light_blue_concrete', 'sea_lantern']),
  t('end_city', 'End City', ['end', 'architecture'], ['end_stone_bricks', 'purpur_block', 'purpur_pillar', 'end_stone', 'pearlescent_froglight']),
  t('warped_forest', 'Warped Forest', ['nether', 'cool', 'wood'], ['warped_planks', 'warped_wart_block', 'stripped_warped_stem', 'dark_prismarine', 'verdant_froglight']),
  t('crimson_forest', 'Crimson Forest', ['nether', 'warm', 'wood'], ['crimson_planks', 'nether_wart_block', 'stripped_crimson_stem', 'red_nether_bricks', 'shroomlight']),
  t('mesa_canyon', 'Mesa Canyon', ['biome', 'warm', 'terracotta'], ['red_sandstone', 'orange_terracotta', 'terracotta', 'yellow_terracotta', 'glowstone']),
  t('copper_workshop', 'Copper Workshop', ['industrial', 'warm'], ['cut_copper', 'exposed_cut_copper', 'weathered_cut_copper', 'oxidized_cut_copper', 'redstone_lamp']),
  t('amethyst_cave', 'Amethyst Cave', ['biome', 'stone', 'dark'], ['smooth_basalt', 'amethyst_block', 'calcite', 'tuff', 'sea_lantern']),
  t('swamp_hut', 'Swamp Hut', ['biome', 'wood', 'dark'], ['mud_bricks', 'mangrove_planks', 'moss_block', 'stripped_mangrove_log', 'verdant_froglight']),
  t('royal_purple', 'Royal Purple', ['architecture', 'light'], ['smooth_quartz', 'purple_concrete', 'magenta_terracotta', 'gold_block', 'glowstone']),
  t('midnight_blue', 'Midnight Blue', ['dark', 'cool'], ['polished_deepslate', 'blue_concrete', 'lapis_block', 'black_concrete', 'sea_lantern']),
  t('autumn_orchard', 'Autumn Orchard', ['warm', 'biome'], ['brown_terracotta', 'orange_concrete', 'yellow_terracotta', 'dark_oak_log', 'shroomlight']),
  t('sunset_boulevard', 'Sunset Boulevard', ['warm', 'neon'], ['white_terracotta', 'orange_concrete', 'pink_terracotta', 'purple_concrete', 'glowstone']),
  t('forest_green', 'Forest Green', ['biome', 'wood'], ['spruce_planks', 'green_terracotta', 'moss_block', 'dark_oak_log', 'verdant_froglight']),
  t('stone_grey', 'Stone Grey', ['stone', 'monochrome'], ['smooth_stone', 'stone_bricks', 'andesite', 'polished_blackstone', 'sea_lantern']),
  t('seaside', 'Seaside', ['ocean', 'cool'], ['white_concrete', 'light_blue_terracotta', 'cyan_terracotta', 'smooth_sandstone', 'sea_lantern']),
  t('art_deco', 'Art Deco', ['architecture', 'dark'], ['polished_blackstone', 'gold_block', 'quartz_block', 'black_concrete', 'glowstone']),
  t('baked_clay', 'Baked Clay', ['warm', 'terracotta'], ['terracotta', 'orange_terracotta', 'red_terracotta', 'brown_terracotta', 'shroomlight']),
];

/** Tags of the original ten themes (they carry none; keyed by id). */
export const ORIGINAL_THEME_TAGS: Readonly<Record<string, readonly string[]>> = {
  pastel_lavender: ['pastel', 'light'],
  royal_gold: ['architecture', 'warm'],
  emerald_oak: ['wood', 'cool'],
  mossy_ruins: ['biome', 'stone'],
  desert_sunburst: ['biome', 'warm'],
  deepslate_quartz: ['architecture', 'stone', 'dark'],
  gothic_cathedral: ['architecture', 'stone'],
  tudor_manor: ['architecture', 'wood'],
  nether_palace: ['nether', 'architecture', 'dark'],
  prismarine_temple: ['ocean', 'architecture', 'cool'],
};

/** Theme-list groups in display order, with the tag that selects each (first matching tag wins, in this order). */
export const THEME_GROUPS: readonly { label: string; tags: readonly string[] }[] = [
  { label: 'Architecture', tags: ['architecture'] },
  { label: 'Biomes', tags: ['biome', 'ocean'] },
  { label: 'Nether and End', tags: ['nether', 'end'] },
  { label: 'Neon and dark', tags: ['neon', 'dark'] },
  { label: 'Pastel and light', tags: ['pastel', 'light'] },
  { label: 'Wood and stone', tags: ['wood', 'stone', 'industrial', 'terracotta', 'concrete'] },
  { label: 'More', tags: [] },
];

export function themeTags(t: ThemeDef): readonly string[] {
  return t.tags ?? ORIGINAL_THEME_TAGS[t.id] ?? [];
}

/** Group label for a theme in the theme list. */
export function themeGroup(t: ThemeDef): string {
  const tags = themeTags(t);
  for (const g of THEME_GROUPS) if (g.tags.some((x) => tags.includes(x))) return g.label;
  return THEME_GROUPS[THEME_GROUPS.length - 1].label;
}
