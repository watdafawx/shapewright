import type { BlockGrid } from '../gen/types';
import { generateFloorRows } from './floor';
import { generateWallRows, reliefFor } from './wall';
import { generateCeilingRows } from './ceiling';
import { floorStyles, floorOutlines, wallStyles, ceilingStyles } from './types';
import type { FloorConfig, WallConfig, CeilingConfig, Designed } from './types';
export * from './types';
export { themes } from './themes';
export { reliefFor };
export const EMPTY = -1, BASE = 0, PRIMARY = 1, SECONDARY = 2, TRIM = 3, ACCENT = 4;

function integer(v: number): number {
  if (!Number.isFinite(v)) throw new RangeError('Designer parameters must be finite');
  return Math.trunc(v) | 0;
}
const clamp = (v: number, lo: number, hi: number): number => Math.max(lo, Math.min(hi, integer(v)));
const odd = (v: number, lo: number, hi: number): number => clamp(integer(v) | 1, lo, hi);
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
  cfg = { ...cfg, width: odd(cfg.width, 11, 81), depth: odd(cfg.depth, 11, 81),
    symmetry: clamp(cfg.symmetry, 4, 12), complexity: clamp(cfg.complexity, 1, 5), seed: integer(cfg.seed) };
  const slots = flatten(generateFloorRows(cfg));
  const relief = new Uint8Array(slots.length);
  if (cfg.relief) for (let i = 0; i < slots.length; i++) relief[i] = Number(slots[i] === TRIM || slots[i] === PRIMARY);
  return { kind: 'floor', width: cfg.width, height: cfg.depth, slots, relief, depthLayers: cfg.relief ? 2 : 1 };
}
export function generateWall(cfg: WallConfig): Designed {
  choice(cfg.style, wallStyles);
  cfg = { ...cfg, width: odd(cfg.width, 7, 35), height: clamp(cfg.height, 7, 35),
    bays: clamp(cfg.bays, 1, 5), depthLayers: clamp(cfg.depthLayers, 1, 3), seed: integer(cfg.seed) };
  const grid = generateWallRows(cfg), slots = flatten(grid);
  return { kind: 'wall', width: grid[0].length, height: cfg.height, slots,
    relief: Uint8Array.from(slots, v => reliefFor(v, cfg.depthLayers)), depthLayers: cfg.depthLayers };
}
export function generateCeiling(cfg: CeilingConfig): Designed {
  choice(cfg.style, ceilingStyles);
  cfg = { ...cfg, width: odd(cfg.width, 11, 61), depth: odd(cfg.depth, 11, 61),
    complexity: clamp(cfg.complexity, 1, 5), depthLayers: clamp(cfg.depthLayers, 1, 3), seed: integer(cfg.seed) };
  const result = generateCeilingRows(cfg);
  return { kind: 'ceiling', width: cfg.width, height: cfg.depth, slots: flatten(result.grid),
    relief: new Uint8Array(flatten(result.relief)), depthLayers: cfg.depthLayers };
}

/** Decode signed Java relief from the public byte array. */
export const signedRelief = (value: number): number => value << 24 >> 24;

// The Java screen keeps generated floor outline separate from paint overrides.
const floorMasks = new WeakMap<Designed, Uint8Array>();
export type PaintSymmetry = boolean | 'NONE' | 'MIRROR' | 1 | 2 | 4 | 8;
/** Mutates slots, leaving generated relief unchanged, like FloorDesignerScreen. */
export function paint(d: Designed, x: number, y: number, slot: number, brushSize = 1, symmetry: PaintSymmetry = true): void {
  validate(d);
  if (!Number.isInteger(slot) || slot < EMPTY || slot > ACCENT) throw new RangeError('Invalid palette slot');
  if (!Number.isInteger(brushSize) || brushSize < 1 || brushSize > 81) throw new RangeError('Invalid brush size');
  if (!Number.isInteger(x) || !Number.isInteger(y)) throw new RangeError('Invalid brush coordinates');
  let mask = floorMasks.get(d);
  if (d.kind === 'floor' && !mask) { mask = Uint8Array.from(d.slots, v => Number(v !== EMPTY)); floorMasks.set(d, mask); }
  const set = (px: number, py: number): void => {
    if (px < 0 || py < 0 || px >= d.width || py >= d.height) return;
    const i = py * d.width + px;
    if (!mask || mask[i]) d.slots[i] = slot;
  };
  const mirror = symmetry !== false && symmetry !== 'NONE' && symmetry !== 1;
  const radius = Math.floor(brushSize / 2);
  for (let by = 0; by < brushSize; by++) for (let bx = 0; bx < brushSize; bx++) {
    const px = x + bx - radius, py = y + by - radius;
    if (px < 0 || py < 0 || px >= d.width || py >= d.height || (mask && !mask[py * d.width + px])) continue;
    set(px, py);
    if (!mirror) continue;
    const mx = d.width - 1 - px, my = d.height - 1 - py;
    set(mx, py);
    if (d.kind === 'wall' || symmetry === 2) continue;
    set(px, my); set(mx, my);
    if (d.width === d.height && symmetry !== 4) {
      set(py, px); set(my, px); set(py, mx); set(my, mx);
    }
  }
}

function validate(d: Designed): void {
  if (!['floor', 'wall', 'ceiling'].includes(d.kind) || !Number.isInteger(d.width) || !Number.isInteger(d.height)
    || d.width < 1 || d.height < 1 || d.width * d.height > 81 * 81
    || d.slots.length !== d.width * d.height || (d.relief && d.relief.length !== d.slots.length)) throw new RangeError('Invalid designed grid');
  for (const slot of d.slots) if (slot < EMPTY || slot > ACCENT) throw new RangeError('Invalid palette slot');
}

/** Same placement and backing blocks as FloorDesignerScreen.saveAndUse(). */
export function designedToGrid(d: Designed, slotBlocks: string[], opts: { floorRelief?: boolean } = {}): BlockGrid {
  validate(d);
  if (slotBlocks.length !== 5 || slotBlocks.some(s => typeof s !== 'string' || !/^(?:[\w.-]+:)?[\w./-]+(?:\[[\w=,.-]+\])?$/.test(s))) throw new RangeError('Expected five blockstate strings');
  const palette = ['minecraft:air'], mapping = new Uint16Array(5);
  for (let s = 0; s < 5; s++) {
    if (/^(minecraft:)?(air|cave_air|void_air)$/.test(slotBlocks[s])) continue;
    let i = palette.indexOf(slotBlocks[s]);
    if (i < 0) { i = palette.length; palette.push(slotBlocks[s]); }
    mapping[s] = i;
  }
  const halfW = Math.floor(d.width / 2), halfH = Math.floor(d.height / 2);
  const floorRelief = opts.floorRelief ?? d.depthLayers > 1;
  // Visit twice: exact occupied bounds first, then write typed volume directly.
  const visit = (put: (x: number, y: number, z: number, state: number) => void): void => {
    for (let r = 0; r < d.height; r++) for (let c = 0; c < d.width; c++) {
      const i = r * d.width + c, slot = d.slots[i];
      if (slot === EMPTY) continue;
      const state = mapping[slot], rel = signedRelief(d.relief?.[i] ?? 0), x = c - halfW, z = r - halfH;
      if (d.kind === 'floor') {
        put(x, 0, z, state);
        if (floorRelief && rel > 0) put(x, 1, z, state);
      } else if (d.kind === 'wall') {
        put(x, d.height - 1 - r, rel, state);
        if (rel > 0) put(x, d.height - 1 - r, 0, mapping[BASE]);
      } else {
        put(x, -rel, z, state);
        if (rel > 0) {
          put(x, 0, z, mapping[BASE]);
          for (let y = -1; y > -rel; y--) put(x, y, z, state);
        }
      }
    }
  };
  let minX = Infinity, minY = Infinity, minZ = Infinity, maxX = -Infinity, maxY = -Infinity, maxZ = -Infinity;
  visit((x, y, z) => { minX = Math.min(minX, x); minY = Math.min(minY, y); minZ = Math.min(minZ, z);
    maxX = Math.max(maxX, x); maxY = Math.max(maxY, y); maxZ = Math.max(maxZ, z); });
  if (minX === Infinity) return { origin: [0, 0, 0], size: [0, 0, 0], palette, voxels: new Uint16Array() };
  const size: [number, number, number] = [maxX - minX + 1, maxY - minY + 1, maxZ - minZ + 1];
  const voxels = new Uint16Array(size[0] * size[1] * size[2]);
  visit((x, y, z, state) => { voxels[(x - minX) + size[0] * ((z - minZ) + size[2] * (y - minY))] = state; });
  return { origin: [minX, minY, minZ], size, palette, voxels };
}
