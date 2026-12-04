/**
 * High-tech / sci-fi designer themes, appended after themes3 (ids and order of earlier themes never change).
 * Slots: [BASE, PRIMARY, SECONDARY, TRIM, ACCENT]. All blocks are solid opaque full cubes from the block catalog
 * (tests check this). All tagged 'scifi'.
 */

import type { ThemeDef } from './themes2';

const t = (id: string, displayName: string, tags: string[], blocks: string[]): ThemeDef => ({
  id,
  displayName,
  tags: ['scifi', ...tags],
  blocks: blocks.map((b) => `minecraft:${b}`),
});

export const sciFiThemes: ThemeDef[] = [
  t('space_station', 'Space Station', ['popular', 'architecture', 'light'], ['white_concrete', 'light_gray_concrete', 'iron_block', 'light_blue_concrete', 'sea_lantern']),
  t('cyberpunk_neon', 'Cyberpunk Neon', ['popular', 'neon', 'dark'], ['black_concrete', 'gray_concrete', 'magenta_concrete', 'cyan_concrete', 'sea_lantern']),
  t('alien_hive', 'Alien Hive', ['fantasy', 'dark'], ['purple_terracotta', 'purple_concrete', 'crying_obsidian', 'warped_wart_block', 'shroomlight']),
  t('reactor_core', 'Reactor Core', ['industrial', 'dark'], ['blackstone', 'polished_blackstone', 'copper_block', 'gilded_blackstone', 'redstone_lamp']),
  t('hologram_lab', 'Hologram Lab', ['light', 'cool'], ['white_concrete', 'quartz_block', 'smooth_stone', 'cyan_concrete', 'glowstone']),
  t('tron_grid', 'Tron Grid', ['neon', 'dark'], ['black_concrete', 'polished_blackstone', 'cyan_concrete', 'orange_concrete', 'sea_lantern']),
  t('industrial_hangar', 'Industrial Hangar', ['industrial', 'architecture'], ['gray_concrete', 'light_gray_concrete', 'iron_block', 'polished_deepslate', 'copper_block']),
  t('cryo_facility', 'Cryo Facility', ['cool', 'light'], ['white_concrete', 'packed_ice', 'light_blue_concrete', 'blue_ice', 'sea_lantern']),
];
