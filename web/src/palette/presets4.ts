/**
 * High-tech / sci-fi block palettes, appended after presets3 (ids/order of earlier presets never change).
 * Every block is an opaque full cube from public/blocks/blocks.json (tests check this).
 * All tagged 'scifi' (the Library filter chip is labelled "SciFi"). Block combinations compiled for this app.
 */

import type { PalettePattern } from './pattern.js';
import type { PalettePreset } from './presets.js';

const mk = (name: string, pattern: PalettePattern, tags: string[], blocks: string[]): PalettePreset => ({
  name,
  pattern,
  tags: ['scifi', ...tags],
  blocks: blocks.map((b) => `minecraft:${b}`),
});

export const sciFiPresets: readonly PalettePreset[] = [
  mk('Space Station', 'RANDOM', ['popular', 'architecture', 'light', 'industrial'],
    ['white_concrete', 'light_gray_concrete', 'iron_block', 'sea_lantern', 'light_blue_concrete']),
  mk('Cyberpunk Alley', 'RANDOM', ['popular', 'neon', 'dark'],
    ['black_concrete', 'magenta_concrete', 'cyan_concrete', 'magenta_glazed_terracotta', 'cyan_glazed_terracotta', 'sea_lantern']),
  mk('Alien Hive', 'RANDOM', ['fantasy', 'dark', 'nether'],
    ['purple_concrete', 'magenta_terracotta', 'crying_obsidian', 'shroomlight', 'warped_wart_block', 'purple_terracotta']),
  mk('Reactor Core', 'RANDOM', ['industrial', 'dark', 'warm'],
    ['blackstone', 'gilded_blackstone', 'redstone_lamp', 'copper_block', 'polished_blackstone']),
  mk('Hologram Lab', 'RANDOM', ['popular', 'light', 'cool'],
    ['cyan_concrete', 'white_concrete', 'quartz_block', 'smooth_stone', 'glowstone']),
  mk('Tron Grid', 'RANDOM', ['neon', 'dark'],
    ['black_concrete', 'cyan_concrete', 'orange_concrete', 'polished_blackstone', 'sea_lantern']),
  mk('Industrial Hangar', 'RANDOM', ['industrial', 'architecture'],
    ['gray_concrete', 'iron_block', 'copper_block', 'polished_deepslate', 'light_gray_concrete']),
  mk('Starship Bridge', 'RANDOM', ['architecture', 'cool'],
    ['light_gray_concrete', 'gray_concrete', 'blue_concrete', 'iron_block', 'sea_lantern']),
  mk('Cryo Facility', 'RANDOM', ['cool', 'light'],
    ['packed_ice', 'blue_ice', 'white_concrete', 'light_blue_concrete', 'snow_block']),
  mk('Terraformed Mars', 'RANDOM', ['warm', 'biome'],
    ['red_sandstone', 'red_terracotta', 'orange_terracotta', 'orange_concrete', 'terracotta']),
  mk('Bio-Lab', 'RANDOM', ['biome', 'cool'],
    ['lime_concrete', 'green_concrete', 'moss_block', 'white_concrete', 'verdant_froglight']),
  mk('Data Center', 'RANDOM', ['industrial', 'dark', 'architecture'],
    ['gray_concrete', 'black_concrete', 'light_gray_concrete', 'redstone_lamp', 'sea_lantern']),
  mk('Void Station', 'RANDOM', ['dark', 'end', 'architecture'],
    ['obsidian', 'end_stone_bricks', 'purpur_block', 'amethyst_block', 'black_concrete']),
  mk('Neon Nights', 'RANDOM', ['neon', 'dark'],
    ['black_concrete', 'purple_concrete', 'pink_concrete', 'light_blue_concrete', 'glowstone']),
];
