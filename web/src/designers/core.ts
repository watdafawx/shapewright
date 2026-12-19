// Generators for the three designer kinds (Java-ported styles plus web-only ones).
import { generateFloorRows } from './floor';
import { generateWallRows, reliefFor } from './wall';
import { generateCeilingRows } from './ceiling';
import { generateFloorExtra } from './floorExtra';
import { floorStyles, floorOutlines, wallStyles, ceilingStyles, extraFloorStyles, extraWallStyles, extraCeilingStyles, fieldStyles, frameStyles, focalStyles } from './types';
import type { FloorConfig, WallConfig, CeilingConfig, Designed } from './types';
/** Largest width/height the web-only styles accept (odd or even); the Java-ported styles follow the Java Config limits. */
export const MAX_EXTRA = 129;
/** Java limits (FloorDesigner / CeilingDesigner MIN_SIZE..MAX_SIZE, WallDesigner MIN_BAY..MAX_BAY and 7..35 high), any parity. */
export const FLOOR_MIN = 5, FLOOR_MAX = 81, CEILING_MIN = 5, CEILING_MAX = 81, BAY_MIN = 5, BAY_MAX = 35, WALL_HEIGHT_MIN = 7, WALL_HEIGHT_MAX = 35;
export const EMPTY = -1, BASE = 0, PRIMARY = 1, SECONDARY = 2, TRIM = 3, ACCENT = 4;

function integer(v: number): number {
  if (!Number.isFinite(v)) throw new RangeError('Designer parameters must be finite');
  return Math.trunc(v) | 0;
}
const clamp = (v: number, lo: number, hi: number): number => Math.max(lo, Math.min(hi, integer(v)));
function choice(value: string, choices: readonly string[]): void {
  if (!choices.includes(value)) throw new RangeError(`Unknown designer choice: ${value}`);
}
function flatten(rows: Int32Array[]): Int8Array {
  const result = new Int8Array(rows.length * rows[0].length);
  rows.forEach((row, y) => result.set(row, y * row.length));
  return result;
}
export function generateFloor(cfg: FloorConfig): Designed {
  choice(cfg.style, floorStyles); choice(cfg.outline, floorOutlines);
  if (cfg.composer) { choice(cfg.composer.field, fieldStyles); choice(cfg.composer.frame, frameStyles); choice(cfg.composer.focal, focalStyles); }
  const extra = (extraFloorStyles as readonly string[]).includes(cfg.style);
  cfg = { ...cfg, width: extra ? clamp(cfg.width, 5, MAX_EXTRA) : clamp(cfg.width, FLOOR_MIN, FLOOR_MAX), depth: extra ? clamp(cfg.depth, 5, MAX_EXTRA) : clamp(cfg.depth, FLOOR_MIN, FLOOR_MAX),
    symmetry: clamp(cfg.symmetry, 4, 12), complexity: clamp(cfg.complexity, 1, 5), seed: integer(cfg.seed) };
  const slots = flatten(extra ? generateFloorExtra(cfg) : generateFloorRows(cfg));
  const relief = new Uint8Array(slots.length);
  if (cfg.relief) for (let i = 0; i < slots.length; i++) relief[i] = Number(slots[i] === TRIM || slots[i] === PRIMARY);
  return { kind: 'floor', width: cfg.width, height: cfg.depth, slots, relief, depthLayers: cfg.relief ? 2 : 1 };
}
export function generateWall(cfg: WallConfig): Designed {
  choice(cfg.style, wallStyles);
  const extra = (extraWallStyles as readonly string[]).includes(cfg.style);
  cfg = { ...cfg, width: extra ? clamp(cfg.width, 5, MAX_EXTRA) : clamp(cfg.width, BAY_MIN, BAY_MAX), height: extra ? clamp(cfg.height, 5, MAX_EXTRA) : clamp(cfg.height, WALL_HEIGHT_MIN, WALL_HEIGHT_MAX),
    bays: clamp(cfg.bays, 1, 5), depthLayers: clamp(cfg.depthLayers, 1, 3), seed: integer(cfg.seed) };
  const grid = generateWallRows(cfg), slots = flatten(grid);
  return { kind: 'wall', width: grid[0].length, height: cfg.height, slots,
    relief: Uint8Array.from(slots, v => reliefFor(v, cfg.depthLayers)), depthLayers: cfg.depthLayers };
}
export function generateCeiling(cfg: CeilingConfig): Designed {
  choice(cfg.style, ceilingStyles);
  const extra = (extraCeilingStyles as readonly string[]).includes(cfg.style);
  cfg = { ...cfg, width: extra ? clamp(cfg.width, 5, MAX_EXTRA) : clamp(cfg.width, CEILING_MIN, CEILING_MAX), depth: extra ? clamp(cfg.depth, 5, MAX_EXTRA) : clamp(cfg.depth, CEILING_MIN, CEILING_MAX),
    complexity: clamp(cfg.complexity, 1, 5), depthLayers: clamp(cfg.depthLayers, 1, 3), seed: integer(cfg.seed) };
  const result = generateCeilingRows(cfg);
  return { kind: 'ceiling', width: cfg.width, height: cfg.depth, slots: flatten(result.grid),
    relief: new Uint8Array(flatten(result.relief)), depthLayers: cfg.depthLayers };
}

