import type { BlockGrid } from '../gen/types';
import { reliefFor } from './wall';
import { WEAR, type Designed } from './types';
import { EMPTY, BASE } from './core';
import { wornBlockFor } from './wear';
export * from './types';
export { themes, baseThemes, type ThemeDef } from './themes';
export { extraThemes, themeTags, themeGroup, THEME_GROUPS } from './themes2';
export { communityThemes } from './themes3';
export { sciFiThemes } from './themes4';
export { reliefFor };
export * from './core';
export { wornFrom, wornBlockFor, familyBonus, materialTokens } from './wear';
export { defaultComposer, composerFromSeed, composerOf } from './floorComposed';
export * from './tiling';
export * from './variants';
export * from './suggest';
export * from './defaults';
/** Decode signed Java relief from the public byte array. */
export const signedRelief = (value: number): number => value << 24 >> 24;

// The Java screen keeps generated floor outline separate from paint overrides.
const floorMasks = new WeakMap<Designed, Uint8Array>();
export type PaintSymmetry = boolean | 'NONE' | 'MIRROR' | 1 | 2 | 4 | 8;
/** Mutates slots, leaving generated relief unchanged, like FloorDesignerScreen. */
export function paint(d: Designed, x: number, y: number, slot: number, brushSize = 1, symmetry: PaintSymmetry = true): void {
  validate(d);
  if (!Number.isInteger(slot) || slot < EMPTY || slot > WEAR) throw new RangeError('Invalid palette slot');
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

/** Hard cap for any designed grid (tiling and fitToSize can exceed the single-design limits). */
const MAX_CELLS = 1 << 20;
function validate(d: Designed): void {
  if (!['floor', 'wall', 'ceiling'].includes(d.kind) || !Number.isInteger(d.width) || !Number.isInteger(d.height)
    || d.width < 1 || d.height < 1 || d.width * d.height > MAX_CELLS
    || d.slots.length !== d.width * d.height || (d.relief && d.relief.length !== d.slots.length)) throw new RangeError('Invalid designed grid');
  for (const slot of d.slots) if (slot < EMPTY || slot > WEAR) throw new RangeError('Invalid palette slot');
}

/**
 * Same placement and backing blocks as FloorDesignerScreen.saveAndUse(). A WEAR cell (worn base of a composed floor) is
 * built from `opts.wearBlock`, by default the look-alike of the base block (`wornBlockFor`, the base itself when none).
 */
export function designedToGrid(d: Designed, slotBlocks: string[], opts: { floorRelief?: boolean; wearBlock?: string } = {}): BlockGrid {
  validate(d);
  if (slotBlocks.length !== 5 || slotBlocks.some(s => typeof s !== 'string' || !/^(?:[\w.-]+:)?[\w./-]+(?:\[[\w=,.-]+\])?$/.test(s))) throw new RangeError('Expected five blockstate strings');
  const palette = ['minecraft:air'], mapping = new Uint16Array(WEAR + 1);
  // Only a design that has worn cells needs the look-alike (and the catalog scan behind it)
  const wearUsed = d.slots.includes(WEAR);
  for (let s = 0; s <= WEAR; s++) {
    if (s === WEAR && !wearUsed) continue;
    const block = s < WEAR ? slotBlocks[s] : opts.wearBlock ?? wornBlockFor(slotBlocks[0]);
    if (/^(minecraft:)?(air|cave_air|void_air)$/.test(block)) continue;
    let i = palette.indexOf(block);
    if (i < 0) { i = palette.length; palette.push(block); }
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
