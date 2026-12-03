// Starting points for the UI: a RoomSpec per architectural style, built only from existing designer styles.
import type { CeilingStyle, FloorOutline, FloorStyle, WallStyle } from '../designers';
import { themes } from '../designers';
import type { Opening, RoomSpec, WallSide } from './types';

export type RoomStyle = 'medieval' | 'gothic' | 'classical' | 'timber' | 'castle' | 'modern';
export const roomStyles: readonly RoomStyle[] = ['medieval', 'gothic', 'classical', 'timber', 'castle', 'modern'];

const aliases: Record<RoomStyle, string[]> = {
  medieval: ['medieval', 'medieval_bay', 'romanesque', 'rustic', 'village', 'cottage', 'random', 'stone'],
  gothic: ['gothic', 'gothic_arch', 'cathedral', 'church', 'chapel', 'victorian', 'dark', 'nether'],
  classical: ['classical', 'roman', 'greek', 'baroque', 'neoclassical', 'palace', 'temple', 'renaissance', 'royal'],
  timber: ['timber', 'timber_frame', 'tudor', 'half_timber', 'cabin', 'barn', 'wood', 'manor'],
  castle: ['castle', 'castle_wall', 'fortress', 'keep', 'tower', 'fort', 'citadel'],
  modern: ['modern', 'contemporary', 'minimal', 'futuristic', 'industrial', 'scifi', 'sci-fi', 'urban'],
};

/** Maps any style name (including designer style names and loose words) to the closest preset; unknown -> medieval. */
export function resolveRoomStyle(name: string): RoomStyle {
  const n = name.trim().toLowerCase().replace(/[\s-]+/g, '_');
  for (const s of roomStyles) if (aliases[s].includes(n)) return s;
  for (const s of roomStyles) if (aliases[s].some(a => n.includes(a) || (n.length >= 4 && a.includes(n)))) return s;
  return 'medieval';
}

interface Preset {
  wall: WallStyle; floor: FloorStyle; outline: FloorOutline; ceiling: CeilingStyle | null;
  wt: number; depthLayers: number; battlements: boolean;
  blocks: string[]; floorBlocks?: string[]; ceilingBlocks?: string[];
  theme?: string;
  frame: string; glass: string; door: 'door' | 'arch'; windowKind: 'window' | 'arch';
  post?: string; trim?: string; cornice?: string;
  roof: { block: string; stairs: string };
  bigWindows?: boolean;
}

const themeBlocks = (id: string): string[] => (themes.find(t => t.id === id) ?? themes[0]).blocks;

const presets: Record<RoomStyle, Preset> = {
  medieval: {
    wall: 'MEDIEVAL_BAY', floor: 'HERRINGBONE', outline: 'SQUARE', ceiling: 'TIMBER_BEAMS', wt: 2, depthLayers: 2, battlements: false,
    blocks: ['minecraft:stone_bricks', 'minecraft:cobblestone', 'minecraft:mossy_stone_bricks', 'minecraft:stripped_oak_log', 'minecraft:ochre_froglight'],
    floorBlocks: ['minecraft:spruce_planks', 'minecraft:oak_planks', 'minecraft:dark_oak_planks', 'minecraft:stripped_spruce_log', 'minecraft:ochre_froglight'],
    ceilingBlocks: ['minecraft:oak_planks', 'minecraft:dark_oak_log', 'minecraft:spruce_planks', 'minecraft:stripped_oak_log', 'minecraft:ochre_froglight'],
    frame: 'minecraft:stripped_oak_log', glass: 'minecraft:glass', door: 'door', windowKind: 'window',
    post: 'minecraft:oak_log', trim: 'minecraft:cobblestone',
    roof: { block: 'minecraft:stone_bricks', stairs: 'minecraft:stone_brick_stairs' },
  },
  gothic: {
    wall: 'GOTHIC_ARCH', floor: 'ROSE_WINDOW', outline: 'CIRCLE', ceiling: 'RIBBED_VAULT', wt: 2, depthLayers: 3, battlements: false,
    blocks: themeBlocks('gothic_cathedral'), theme: 'gothic_cathedral',
    frame: 'minecraft:chiseled_stone_bricks', glass: 'minecraft:light_blue_stained_glass', door: 'arch', windowKind: 'arch',
    post: 'minecraft:polished_andesite', trim: 'minecraft:deepslate_bricks', cornice: 'minecraft:chiseled_stone_bricks',
    roof: { block: 'minecraft:deepslate_bricks', stairs: 'minecraft:deepslate_brick_stairs' },
  },
  classical: {
    wall: 'CLASSICAL', floor: 'MEDALLION', outline: 'OCTAGON', ceiling: 'COFFERED', wt: 2, depthLayers: 2, battlements: false,
    blocks: themeBlocks('royal_gold'), theme: 'royal_gold',
    frame: 'minecraft:chiseled_sandstone', glass: 'minecraft:glass', door: 'arch', windowKind: 'arch',
    post: 'minecraft:cut_sandstone', trim: 'minecraft:smooth_sandstone', cornice: 'minecraft:cut_sandstone',
    roof: { block: 'minecraft:smooth_sandstone', stairs: 'minecraft:smooth_sandstone_stairs' },
  },
  timber: {
    wall: 'TIMBER_FRAME', floor: 'PARQUET', outline: 'SQUARE', ceiling: 'TIMBER_BEAMS', wt: 1, depthLayers: 2, battlements: false,
    blocks: themeBlocks('tudor_manor'), theme: 'tudor_manor',
    frame: 'minecraft:dark_oak_log', glass: 'minecraft:glass', door: 'door', windowKind: 'window',
    post: 'minecraft:dark_oak_log', trim: 'minecraft:cobblestone',
    roof: { block: 'minecraft:dark_oak_planks', stairs: 'minecraft:dark_oak_stairs' },
  },
  castle: {
    wall: 'CASTLE_WALL', floor: 'ORNATE_TILE', outline: 'SQUARE', ceiling: 'TIMBER_BEAMS', wt: 2, depthLayers: 2, battlements: true,
    blocks: ['minecraft:stone_bricks', 'minecraft:polished_andesite', 'minecraft:cobblestone', 'minecraft:chiseled_stone_bricks', 'minecraft:lantern'],
    floorBlocks: ['minecraft:polished_andesite', 'minecraft:stone_bricks', 'minecraft:cobblestone', 'minecraft:chiseled_stone_bricks', 'minecraft:ochre_froglight'],
    ceilingBlocks: ['minecraft:spruce_planks', 'minecraft:dark_oak_log', 'minecraft:stone_bricks', 'minecraft:stripped_spruce_log', 'minecraft:ochre_froglight'],
    frame: 'minecraft:chiseled_stone_bricks', glass: 'minecraft:glass', door: 'arch', windowKind: 'window',
    post: 'minecraft:polished_andesite', cornice: 'minecraft:stone_brick_slab',
    roof: { block: 'minecraft:stone_bricks', stairs: 'minecraft:stone_brick_stairs' },
  },
  modern: {
    // no modern wall designer: CLASSICAL is the cleanest facade, kept flat (depthLayers 1)
    wall: 'CLASSICAL', floor: 'GRADIENT', outline: 'SQUARE', ceiling: 'SKYLIGHT', wt: 1, depthLayers: 1, battlements: false,
    blocks: ['minecraft:white_concrete', 'minecraft:light_gray_concrete', 'minecraft:smooth_quartz', 'minecraft:gray_concrete', 'minecraft:sea_lantern'],
    floorBlocks: ['minecraft:smooth_quartz', 'minecraft:light_gray_concrete', 'minecraft:gray_concrete', 'minecraft:black_concrete', 'minecraft:sea_lantern'],
    frame: 'minecraft:black_concrete', glass: 'minecraft:light_gray_stained_glass', door: 'door', windowKind: 'window',
    post: 'minecraft:gray_concrete', trim: 'minecraft:gray_concrete',
    roof: { block: 'minecraft:white_concrete', stairs: 'minecraft:quartz_stairs' },
    bigWindows: true,
  },
};

const oddAtLeast = (v: number): number => (Math.trunc(v) | 1);

/** Odd designer width whose tiling hits `length` exactly (or nearly): minimal stretching later. */
function wallWidthFor(length: number): number {
  let best = 15, bestErr = Infinity;
  for (let w = 7; w <= 21; w += 2) {
    const period = w - 1, k = Math.max(1, Math.round((length - 1) / period)), err = Math.abs(length - 1 - k * period);
    if (err < bestErr || (err === bestErr && w > best)) { best = w; bestErr = err; }
  }
  return best;
}

function windowsFor(wall: WallSide, span: number, H: number, p: Preset, skipCenter: boolean): Opening[] {
  const sill = H >= 8 ? 2 : 1, h = Math.min(p.bigWindows ? H - sill - 1 : 3, H - sill - 1);
  if (h < 2 || span < 5) return [];
  const w = p.bigWindows ? Math.max(3, Math.min(7, Math.floor(span / 3) | 1)) : 3;
  const mk = (offset: number): Opening => ({ wall, offset, width: w, height: h, sill, kind: p.windowKind, frame: p.frame, glass: p.glass });
  if (span >= 14) return [mk(Math.floor(span / 4 - w / 2)), mk(Math.ceil(span * 3 / 4 - w / 2))];
  return skipCenter ? [] : [{ ...mk(0), offset: 'center' }];
}

/**
 * A reasonable room for the style: designer styles, theme or custom palette, a south door and windows.
 * `style` also accepts loose names ('tudor', 'GOTHIC_ARCH', 'fortress'...); anything unknown maps to 'medieval'.
 */
export function suggestSpec(width: number, depth: number, height: number, style: RoomStyle | string,
  opts: { seed?: number; roof?: boolean; wallThickness?: number } = {}): RoomSpec {
  const p = presets[resolveRoomStyle(style)];
  const clamp = (v: number, lo: number, hi: number): number => Math.max(lo, Math.min(hi, Math.trunc(v)));
  const W = clamp(width, 3, 160), D = clamp(depth, 3, 160), H = clamp(height, 2, 96);
  const wt = clamp(opts.wallThickness ?? p.wt, 1, 3), seed = opts.seed ?? 1;
  const wall = (len: number) => ({
    style: p.wall, width: wallWidthFor(len), height: Math.max(7, Math.min(35, H + 2)), openWindow: false,
    battlements: p.battlements, seed, bays: 1, doorway: false, depthLayers: p.depthLayers,
  });
  const doorH = Math.min(H - 1, p.door === 'arch' ? 4 : 3), doorW = W >= 7 ? 3 : 1;
  const openings: Opening[] = [];
  if (doorH >= 2) openings.push({ wall: 'south', offset: 'center', width: doorW, height: doorH, kind: p.door, frame: p.frame });
  openings.push(...windowsFor('north', W, H, p, false), ...windowsFor('east', D, H, p, false), ...windowsFor('west', D, H, p, false));
  openings.push(...windowsFor('south', W, H, p, true));
  const spec: RoomSpec = {
    width: W, depth: D, height: H, wallThickness: wt,
    floor: { style: p.floor, outline: p.outline, width: oddAtLeast(W), depth: oddAtLeast(D), symmetry: 8, complexity: 3, seed, border: true,
      ...(p.floorBlocks ? { slotBlocks: p.floorBlocks } : {}) },
    ceiling: p.ceiling ? { style: p.ceiling, width: oddAtLeast(W), depth: oddAtLeast(D), complexity: 3, depthLayers: p.depthLayers >= 2 ? 2 : 1, seed, border: true,
      ...(p.ceilingBlocks ? { slotBlocks: p.ceilingBlocks } : {}) } : null,
    walls: { north: wall(W + 2 * wt), east: wall(D), south: wall(W + 2 * wt), west: wall(D) },
    slotBlocks: p.blocks,
    ...(p.theme ? { themeId: p.theme } : {}),
    openings,
    cornerPosts: p.post ? { block: p.post } : undefined,
    baseTrim: p.trim ? { block: p.trim } : undefined,
    cornice: p.cornice ? { block: p.cornice } : undefined,
    roofFlat: !opts.roof,
    roof: p.roof,
  };
  return spec;
}
