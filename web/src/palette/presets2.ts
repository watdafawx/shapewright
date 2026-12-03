/**
 * Extra curated block palettes, appended after the original presets (ids/ordering of those never change).
 * Every block is a full cube from public/blocks/blocks.json (tests check this).
 */

import type { PalettePattern } from './pattern.js';
import type { PalettePreset } from './presets.js';

const mk = (name: string, pattern: PalettePattern, tags: string[], blocks: string[]): PalettePreset => ({
  name,
  pattern,
  tags,
  blocks: blocks.map((b) => `minecraft:${b}`),
});

const MONO_COLORS: readonly [string, string][] = [
  ['white', 'White'], ['light_gray', 'Light Gray'], ['gray', 'Gray'], ['black', 'Black'],
  ['red', 'Red'], ['orange', 'Orange'], ['yellow', 'Yellow'], ['lime', 'Lime'],
  ['green', 'Green'], ['cyan', 'Cyan'], ['light_blue', 'Light Blue'], ['blue', 'Blue'],
  ['purple', 'Purple'], ['magenta', 'Magenta'], ['pink', 'Pink'], ['brown', 'Brown'],
];

const WOOD_FAMILIES: readonly [string, string][] = [
  ['oak', 'Oak'], ['birch', 'Birch'], ['spruce', 'Spruce'], ['dark_oak', 'Dark Oak'], ['jungle', 'Jungle'],
  ['acacia', 'Acacia'], ['mangrove', 'Mangrove'], ['cherry', 'Cherry'],
];

export const extraPresets: readonly PalettePreset[] = [
  mk('Gothic Cathedral', 'RANDOM', ['architecture', 'stone', 'dark'],
    ['stone_bricks', 'cracked_stone_bricks', 'deepslate_bricks', 'polished_andesite', 'chiseled_stone_bricks', 'deepslate_tiles']),
  mk('Japanese Temple', 'RANDOM', ['architecture', 'wood', 'warm'],
    ['white_terracotta', 'dark_oak_planks', 'stripped_dark_oak_log', 'red_terracotta', 'spruce_planks']),
  mk('Tudor Timber', 'RANDOM', ['architecture', 'wood'],
    ['white_terracotta', 'dark_oak_log', 'cobblestone', 'oak_planks']),
  mk('Viking Longhouse', 'RANDOM', ['architecture', 'wood'],
    ['spruce_planks', 'stripped_spruce_log', 'dark_oak_planks', 'spruce_log', 'cobblestone', 'coarse_dirt']),
  mk('Mediterranean', 'RANDOM', ['architecture', 'warm', 'cool'],
    ['white_concrete', 'smooth_sandstone', 'orange_terracotta', 'blue_terracotta', 'terracotta']),
  mk('Steampunk', 'RANDOM', ['architecture', 'industrial', 'warm'],
    ['cut_copper', 'exposed_cut_copper', 'iron_block', 'gray_concrete', 'polished_blackstone', 'weathered_cut_copper', 'oak_planks']),
  mk('Cyberpunk Neon', 'RANDOM', ['architecture', 'neon', 'dark'],
    ['black_concrete', 'magenta_glazed_terracotta', 'cyan_glazed_terracotta', 'purple_concrete', 'blue_glazed_terracotta', 'sea_lantern']),
  mk('Sandstone Egypt', 'RANDOM', ['architecture', 'biome', 'warm'],
    ['sandstone', 'cut_sandstone', 'chiseled_sandstone', 'smooth_sandstone', 'gold_block', 'lapis_block']),
  mk('Atlantean Halls', 'RANDOM', ['architecture', 'ocean', 'cool'],
    ['prismarine', 'prismarine_bricks', 'dark_prismarine', 'sea_lantern', 'cyan_terracotta']),
  mk('Blackstone Keep', 'RANDOM', ['architecture', 'stone', 'dark'],
    ['blackstone', 'polished_blackstone_bricks', 'cracked_polished_blackstone_bricks', 'deepslate', 'chiseled_polished_blackstone']),
  mk('Cottagecore', 'RANDOM', ['architecture', 'pastel', 'wood'],
    ['white_terracotta', 'oak_planks', 'mossy_cobblestone', 'moss_block', 'pink_terracotta', 'birch_planks']),
  mk('Desert Oasis', 'RANDOM', ['biome', 'warm'],
    ['sand', 'smooth_sandstone', 'cut_sandstone', 'moss_block', 'jungle_planks', 'lime_terracotta']),
  mk('Candy Pastel', 'RANDOM', ['pastel', 'concrete'],
    ['pink_concrete_powder', 'light_blue_concrete_powder', 'lime_concrete_powder', 'white_concrete_powder', 'yellow_concrete_powder', 'magenta_concrete_powder']),
  ...MONO_COLORS.map(([c, label]) =>
    mk(`Mono ${label}`, 'RANDOM', ['monochrome', 'concrete', c.replace('_', '-')],
      [`${c}_concrete_powder`, `${c}_wool`, `${c}_concrete`, `${c}_terracotta`, `${c}_glazed_terracotta`])),
  mk('Rainbow Gradient', 'GRADIENT', ['rainbow', 'gradient', 'concrete'],
    ['red_concrete', 'orange_concrete', 'yellow_concrete', 'lime_concrete', 'cyan_concrete', 'blue_concrete', 'purple_concrete']),
  mk('Rainbow Terracotta', 'LAYERS', ['rainbow', 'terracotta'],
    ['red_terracotta', 'orange_terracotta', 'yellow_terracotta', 'lime_terracotta', 'cyan_terracotta', 'blue_terracotta', 'purple_terracotta']),
  ...WOOD_FAMILIES.map(([w, label]) =>
    mk(`${label} Wood`, 'RANDOM', ['wood'],
      [`${w}_planks`, `stripped_${w}_log`, `${w}_log`, `stripped_${w}_wood`, `${w}_wood`])),
  mk('Bamboo Grove', 'RANDOM', ['wood', 'biome'],
    ['bamboo_planks', 'bamboo_mosaic', 'bamboo_block', 'stripped_bamboo_block']),
  mk('Coral Reef', 'RANDOM', ['biome', 'ocean', 'neon'],
    ['tube_coral_block', 'brain_coral_block', 'bubble_coral_block', 'fire_coral_block', 'horn_coral_block']),
  mk('Volcanic Basalt', 'RANDOM', ['biome', 'stone', 'dark'],
    ['basalt', 'smooth_basalt', 'polished_basalt', 'blackstone', 'magma_block']),
  mk('Amethyst Geode', 'RANDOM', ['biome', 'stone'],
    ['amethyst_block', 'calcite', 'tuff', 'smooth_basalt']),
  mk('Swamp Hut', 'RANDOM', ['biome', 'wood', 'dark'],
    ['mud_bricks', 'mangrove_planks', 'moss_block', 'muddy_mangrove_roots', 'green_terracotta']),
  mk('Snowy Village', 'RANDOM', ['biome', 'wood', 'cool'],
    ['snow_block', 'spruce_planks', 'packed_ice', 'stripped_spruce_log', 'stone_bricks']),
];

/** Tags for the original 24 presets (they have no tag field; keyed by name, which never changes). */
export const ORIGINAL_PRESET_TAGS: Readonly<Record<string, readonly string[]>> = {
  'Castle Stone': ['architecture', 'stone'],
  'Mossy Ruins': ['biome', 'stone'],
  'Deepslate Dungeon': ['architecture', 'stone', 'dark'],
  'Tuff Halls': ['architecture', 'stone'],
  'Desert Temple': ['architecture', 'biome', 'warm'],
  'Mesa Bands': ['biome', 'warm', 'terracotta'],
  'Nether Fortress': ['architecture', 'nether', 'dark'],
  'Bastion Gold': ['architecture', 'nether', 'dark'],
  'Crimson Forest': ['biome', 'nether', 'wood'],
  'Warped Grove': ['biome', 'nether', 'wood', 'cool'],
  'End City': ['architecture', 'end'],
  'Ocean Monument': ['architecture', 'ocean', 'cool'],
  'Copper Patina': ['gradient', 'industrial'],
  'Spruce Cabin': ['architecture', 'wood'],
  'Cherry Blossom': ['biome', 'pastel', 'wood'],
  'Mangrove Mud': ['biome', 'wood'],
  'Quartz Palace': ['architecture', 'light'],
  'Frozen Peaks': ['biome', 'gradient', 'cool'],
  Sunset: ['gradient', 'warm', 'terracotta'],
  'Deep Ocean': ['ocean', 'gradient', 'cool', 'concrete'],
  'Autumn Leaves': ['biome', 'warm', 'wool'],
  'Checkered Floor': ['architecture', 'monochrome'],
  'Greyscale Gradient': ['monochrome', 'gradient', 'stone'],
  'Brick Kiln': ['architecture', 'warm'],
};
