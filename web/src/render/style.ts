// Block styling for the viewer: maps a blockstate string to a flat colour and optional atlas tiles.
// Pure (no three, no DOM).

import type { FaceTable } from './mesh';

export interface BlockStyleInfo {
  /** flat colour 0xRRGGBB, used when the block has no tiles or no atlas is set */
  color: number;
  /** atlas tile indices [top, side, bottom] (row-major in the atlas grid; -1 = none) */
  tiles?: [number, number, number];
  /** colour multiplied onto the texture (biome tint etc.). Default white */
  tint?: number;
}

/**
 * Style provider. Return null to hide the block (air-like), undefined to fall back to the default style.
 * The palette agent plugs its public/blocks/blocks.json in here.
 */
export type BlockStyle = (state: string) => BlockStyleInfo | null | undefined;

export function blockName(state: string): string {
  const br = state.indexOf('[');
  const s = br >= 0 ? state.slice(0, br) : state;
  const c = s.indexOf(':');
  return c >= 0 ? s.slice(c + 1) : s;
}

const KEYWORDS: [string, number][] = [
  ['grass_block', 0x5d9b3a], ['grass', 0x6aa84f], ['leaves', 0x3f7a2e], ['dirt', 0x7a5638], ['mud', 0x5a4636],
  ['sand', 0xdbcf98], ['gravel', 0x857f7c], ['deepslate', 0x4a4a52], ['blackstone', 0x2a2630],
  ['cobblestone', 0x7a7a7a], ['stone_brick', 0x7d7d7d], ['stone', 0x8c8c8c], ['granite', 0x946a5a],
  ['diorite', 0xbdbdbd], ['andesite', 0x888a88], ['planks', 0xb08a52], ['oak', 0xa07e48], ['spruce', 0x6b4f30],
  ['birch', 0xd5c98c], ['jungle', 0xa8794a], ['acacia', 0xb4603a], ['dark_oak', 0x4a3520], ['cherry', 0xe3b1c0],
  ['log', 0x6b5230], ['brick', 0x9b4a3c], ['glass', 0xbfe3f0], ['water', 0x3f76e4], ['lava', 0xe5640f],
  ['ice', 0x9bc4f0], ['snow', 0xf2f6f8], ['obsidian', 0x1b1228], ['iron', 0xd6d6d6], ['gold', 0xf5cf3a],
  ['diamond', 0x5cd9d4], ['emerald', 0x2bbf5a], ['copper', 0xc4714a], ['quartz', 0xece6dd], ['terracotta', 0xa05a3e],
  ['concrete', 0x9a9a9a], ['wool', 0xe9e9e9], ['glowstone', 0xf2d785], ['netherrack', 0x6b2e2e], ['prismarine', 0x5fa896],
];

const COLORS: [string, number][] = [
  ['white', 0xf0f0f0], ['orange', 0xe07a1f], ['magenta', 0xc74ebd], ['light_blue', 0x4ab3d8], ['yellow', 0xf0c92d],
  ['lime', 0x70b919], ['pink', 0xed8dac], ['light_gray', 0x9d9d97], ['gray', 0x474f52], ['cyan', 0x158991],
  ['purple', 0x8932b8], ['blue', 0x3c44aa], ['brown', 0x835432], ['green', 0x5e7c16], ['red', 0xb02e26], ['black', 0x1d1d21],
];

function hashStr(s: string): number {
  let h = 2166136261;
  for (let i = 0; i < s.length; i++) { h ^= s.charCodeAt(i); h = Math.imul(h, 16777619); }
  return h >>> 0;
}

function hslHex(h: number, s: number, l: number): number {
  const k = (n: number) => (n + h * 12) % 12;
  const a = s * Math.min(l, 1 - l);
  const f = (n: number) => l - a * Math.max(-1, Math.min(k(n) - 3, Math.min(9 - k(n), 1)));
  return (Math.round(f(0) * 255) << 16) | (Math.round(f(8) * 255) << 8) | Math.round(f(4) * 255);
}

/** A colour guessed from the block name (dye colours, common materials), or null when the name gives no hint. */
export function guessBlockColor(state: string): number | null {
  const name = blockName(state);
  for (const [k, c] of COLORS) {
    if (name.startsWith(k + '_')) {
      // dyed variants (terracotta/concrete/wool/glass...) darken slightly so they read as blocks
      return c;
    }
  }
  for (const [k, c] of KEYWORDS) if (name.includes(k)) return c;
  return null;
}

/** Guess a colour from the block name: dye colours, common materials, otherwise a stable hash colour. */
export function defaultBlockColor(state: string): number {
  const guess = guessBlockColor(state);
  if (guess !== null) return guess;
  const name = blockName(state);
  const h = hashStr(name);
  return hslHex((h % 360) / 360, 0.35 + ((h >> 9) % 30) / 100, 0.45 + ((h >> 17) % 20) / 100);
}

export function isAirName(state: string): boolean {
  const n = blockName(state);
  return n === 'air' || n === 'cave_air' || n === 'void_air' || n === 'structure_void';
}

export function defaultBlockStyle(state: string): BlockStyleInfo | null {
  if (isAirName(state)) return null;
  return { color: defaultBlockColor(state) };
}

/** Per-palette-entry table for buildGridMesh. `visible[i] = 0` marks hidden entries. */
export function makePaletteTable(
  palette: readonly string[],
  style?: BlockStyle | null,
  atlasGrid?: { cols: number; rows: number } | null,
): { table: FaceTable; visible: Uint8Array } {
  const n = palette.length;
  const colors = new Uint32Array(n);
  const visible = new Uint8Array(n);
  const tints = atlasGrid ? new Uint32Array(n).fill(0xffffff) : undefined;
  const tiles = atlasGrid ? new Int16Array(n * 3).fill(-1) : undefined;
  for (let i = 1; i < n; i++) {
    const st = palette[i];
    let info: BlockStyleInfo | null | undefined = style ? style(st) : undefined;
    if (info === undefined) info = defaultBlockStyle(st);
    if (info === null) continue;
    visible[i] = 1;
    colors[i] = info.color;
    if (info.tiles && tiles && tints) {
      tiles[i * 3] = info.tiles[0]; tiles[i * 3 + 1] = info.tiles[1]; tiles[i * 3 + 2] = info.tiles[2];
      if (info.tint !== undefined) tints[i] = info.tint;
    }
  }
  const table: FaceTable = { colors };
  if (atlasGrid && tiles && tints) {
    table.tiles = tiles; table.tints = tints; table.tileCols = atlasGrid.cols; table.tileRows = atlasGrid.rows;
  }
  return { table, visible };
}
