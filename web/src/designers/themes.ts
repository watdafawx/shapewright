import { extraThemes, type ThemeDef } from './themes2';
import { communityThemes } from './themes3';
import { sciFiThemes } from './themes4';

export type { ThemeDef };

/** The original ten themes (never reorder or rename; saved designs refer to the ids). */
export const baseThemes: ThemeDef[] = [
  {
    "id": "pastel_lavender",
    "displayName": null,
    "blocks": [
      "minecraft:smooth_quartz",
      "minecraft:purple_terracotta",
      "minecraft:light_gray_terracotta",
      "minecraft:purple_concrete_powder",
      "minecraft:sea_lantern"
    ]
  },
  {
    "id": "royal_gold",
    "displayName": null,
    "blocks": [
      "minecraft:smooth_sandstone",
      "minecraft:yellow_terracotta",
      "minecraft:terracotta",
      "minecraft:brown_terracotta",
      "minecraft:glowstone"
    ]
  },
  {
    "id": "emerald_oak",
    "displayName": null,
    "blocks": [
      "minecraft:dark_oak_planks",
      "minecraft:dark_prismarine",
      "minecraft:birch_planks",
      "minecraft:spruce_planks",
      "minecraft:ochre_froglight"
    ]
  },
  {
    "id": "mossy_ruins",
    "displayName": null,
    "blocks": [
      "minecraft:mud_bricks",
      "minecraft:moss_block",
      "minecraft:oxidized_cut_copper",
      "minecraft:cobblestone",
      "minecraft:verdant_froglight"
    ]
  },
  {
    "id": "desert_sunburst",
    "displayName": null,
    "blocks": [
      "minecraft:deepslate_tiles",
      "minecraft:yellow_concrete",
      "minecraft:orange_terracotta",
      "minecraft:blackstone",
      "minecraft:sea_lantern"
    ]
  },
  {
    "id": "deepslate_quartz",
    "displayName": null,
    "blocks": [
      "minecraft:polished_deepslate",
      "minecraft:quartz_block",
      "minecraft:cyan_terracotta",
      "minecraft:deepslate_bricks",
      "minecraft:shroomlight"
    ]
  },
  {
    "id": "gothic_cathedral",
    "displayName": null,
    "blocks": [
      "minecraft:stone_bricks",
      "minecraft:deepslate_bricks",
      "minecraft:polished_andesite",
      "minecraft:chiseled_stone_bricks",
      "minecraft:sea_lantern"
    ]
  },
  {
    "id": "tudor_manor",
    "displayName": null,
    "blocks": [
      "minecraft:white_terracotta",
      "minecraft:dark_oak_log",
      "minecraft:cobblestone",
      "minecraft:stripped_spruce_log",
      "minecraft:ochre_froglight"
    ]
  },
  {
    "id": "nether_palace",
    "displayName": null,
    "blocks": [
      "minecraft:polished_blackstone_bricks",
      "minecraft:crimson_planks",
      "minecraft:gilded_blackstone",
      "minecraft:nether_bricks",
      "minecraft:shroomlight"
    ]
  },
  {
    "id": "prismarine_temple",
    "displayName": null,
    "blocks": [
      "minecraft:prismarine_bricks",
      "minecraft:dark_prismarine",
      "minecraft:smooth_quartz",
      "minecraft:oxidized_cut_copper",
      "minecraft:sea_lantern"
    ]
  }
];

/** Every theme: the originals first, then the extras (themes2.ts), then the community themes (themes3.ts), then the sci-fi themes (themes4.ts). */
export const themes: ThemeDef[] = [...baseThemes, ...extraThemes, ...communityThemes, ...sciFiThemes];
