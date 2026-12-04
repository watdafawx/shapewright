/**
 * Community-style designer themes, appended after themes2 (ids and order of earlier themes never change).
 * Slots: [BASE, PRIMARY, SECONDARY, TRIM, ACCENT]. All blocks are solid full cubes from the block catalog
 * (tests check this). Built from the block combinations in the palette guides cited in src/palette/presets3.ts.
 */

import type { ThemeDef } from './themes2';

const t = (id: string, displayName: string, tags: string[], blocks: string[]): ThemeDef => ({
  id,
  displayName,
  tags,
  blocks: blocks.map((b) => `minecraft:${b}`),
});

export const communityThemes: ThemeDef[] = [
  t('medieval_keep', 'Medieval Keep', ['popular', 'community', 'architecture', 'stone'], ['stone_bricks', 'spruce_planks', 'mossy_stone_bricks', 'stripped_dark_oak_log', 'shroomlight']),
  t('timber_frame', 'Timber Frame', ['popular', 'community', 'architecture', 'wood'], ['white_wool', 'oak_planks', 'stone_bricks', 'dark_oak_log', 'ochre_froglight']),
  t('zen_house', 'Zen House', ['popular', 'community', 'architecture', 'light'], ['white_concrete', 'dark_oak_planks', 'deepslate_tiles', 'stripped_dark_oak_log', 'ochre_froglight']),
  t('sakura_pavilion', 'Sakura Pavilion', ['popular', 'community', 'architecture', 'pastel'], ['white_terracotta', 'cherry_planks', 'spruce_planks', 'stripped_cherry_log', 'pearlescent_froglight']),
  t('shinto_shrine', 'Shinto Shrine', ['community', 'architecture', 'warm'], ['white_terracotta', 'red_concrete', 'black_concrete', 'stripped_dark_oak_log', 'glowstone']),
  t('modern_concrete', 'Modern Concrete', ['popular', 'community', 'architecture', 'concrete'], ['white_concrete', 'gray_concrete', 'stripped_spruce_log', 'copper_block', 'sea_lantern']),
  t('modern_quartz', 'Modern Quartz', ['community', 'architecture', 'light'], ['smooth_quartz', 'white_concrete', 'gray_concrete', 'quartz_block', 'sea_lantern']),
  t('modern_noir', 'Modern Noir', ['architecture', 'dark', 'concrete'], ['black_concrete', 'gray_concrete', 'polished_blackstone', 'copper_block', 'glowstone']),
  t('blackstone_fantasy', 'Blackstone Fantasy', ['popular', 'community', 'nether', 'dark'], ['polished_blackstone_bricks', 'polished_blackstone', 'crimson_stem', 'nether_wart_block', 'shroomlight']),
  t('nether_fortress', 'Nether Fortress', ['popular', 'community', 'nether', 'architecture'], ['nether_bricks', 'blackstone', 'crimson_planks', 'dark_oak_planks', 'shroomlight']),
  t('purpur_city', 'Purpur City', ['popular', 'end', 'architecture'], ['purpur_block', 'end_stone_bricks', 'purpur_pillar', 'end_stone', 'pearlescent_froglight']),
  t('void_obsidian', 'Void Obsidian', ['end', 'dark', 'neon'], ['obsidian', 'crying_obsidian', 'black_concrete', 'purple_concrete', 'pearlescent_froglight']),
  t('aged_copper', 'Aged Copper', ['community', 'industrial', 'architecture'], ['oxidized_copper', 'weathered_cut_copper', 'gray_concrete', 'polished_deepslate', 'verdant_froglight']),
  t('dark_fantasy', 'Dark Fantasy', ['community', 'dark', 'nether'], ['blackstone', 'deepslate', 'warped_planks', 'crying_obsidian', 'verdant_froglight']),
  t('elven_glade', 'Elven Glade', ['community', 'biome', 'wood'], ['birch_planks', 'spruce_planks', 'moss_block', 'stripped_birch_log', 'verdant_froglight']),
  t('cozy_cabin', 'Cozy Cabin', ['community', 'wood', 'biome'], ['oak_log', 'spruce_log', 'moss_block', 'cobblestone', 'ochre_froglight']),
  t('alpine_chalet', 'Alpine Chalet', ['wood', 'light'], ['spruce_planks', 'white_concrete', 'stripped_spruce_log', 'stone_bricks', 'ochre_froglight']),
  t('red_barn', 'Red Barn', ['wood', 'warm'], ['red_concrete', 'white_concrete', 'spruce_planks', 'cobblestone', 'ochre_froglight']),
  t('adobe_pueblo', 'Adobe Pueblo', ['architecture', 'warm', 'terracotta'], ['orange_terracotta', 'terracotta', 'brown_terracotta', 'smooth_sandstone', 'glowstone']),
  t('santorini', 'Santorini', ['architecture', 'light', 'ocean'], ['white_concrete', 'light_blue_concrete', 'smooth_sandstone', 'terracotta', 'sea_lantern']),
  t('mangrove_mud', 'Mangrove Mud', ['biome', 'wood', 'dark'], ['mud_bricks', 'mangrove_planks', 'packed_mud', 'mangrove_log', 'verdant_froglight']),
  t('deep_dark', 'Deep Dark', ['biome', 'dark', 'stone'], ['deepslate', 'deepslate_tiles', 'sculk', 'cobbled_deepslate', 'verdant_froglight']),
];
