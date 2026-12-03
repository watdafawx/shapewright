/**
 * Shared helpers for the schematic toolbox: blockstate string parsing, palette interning,
 * palette compaction and bounds. Pure logic, typed arrays only (safe inside a worker).
 */

import type { BlockGrid } from '../gen/types.js';

export const AIR = 'minecraft:air';

export type Vec3 = [number, number, number];
export type Axis = 'x' | 'y' | 'z';

export const MAX_VOLUME = 0x7fffffff;

export function volumeOf(size: readonly number[]): number {
  return size[0] * size[1] * size[2];
}

export function emptyGrid(origin: Vec3 = [0, 0, 0]): BlockGrid {
  return { origin: [origin[0], origin[1], origin[2]], size: [0, 0, 0], palette: [AIR], voxels: new Uint16Array(0) };
}

export function axisIndex(axis: Axis): 0 | 1 | 2 {
  return axis === 'x' ? 0 : axis === 'y' ? 1 : 2;
}

/** Throws when a grid would need more voxels than a typed array can reasonably hold. */
export function checkVolume(size: readonly number[], what = 'grid'): number {
  const v = size[0] * size[1] * size[2];
  if (!(v >= 0) || v > MAX_VOLUME) throw new Error(`${what} too large: ${size[0]}x${size[1]}x${size[2]}`);
  return v;
}

// ---------------------------------------------------------------------------------------------
// blockstate strings
// ---------------------------------------------------------------------------------------------

export interface ParsedState {
  id: string;
  props: Array<[string, string]>;
}

export function normalizeId(id: string): string {
  return id.indexOf(':') < 0 ? 'minecraft:' + id : id;
}

export function baseId(state: string): string {
  const i = state.indexOf('[');
  return normalizeId(i < 0 ? state : state.slice(0, i));
}

export function isAirId(id: string): boolean {
  return id === 'minecraft:air' || id === 'minecraft:cave_air' || id === 'minecraft:void_air' || id === 'air';
}

export function parseState(state: string): ParsedState {
  const i = state.indexOf('[');
  if (i < 0) return { id: normalizeId(state), props: [] };
  const id = normalizeId(state.slice(0, i));
  const end = state.lastIndexOf(']');
  const body = state.slice(i + 1, end < 0 ? state.length : end);
  const props: Array<[string, string]> = [];
  if (body.length > 0) {
    const parts = body.split(',');
    for (let p = 0; p < parts.length; p++) {
      const part = parts[p];
      const eq = part.indexOf('=');
      if (eq > 0) props.push([part.slice(0, eq).trim(), part.slice(eq + 1).trim()]);
    }
  }
  return { id, props };
}

/** Properties sorted by key (the way Minecraft serialises them), so equal states compare equal. */
export function formatState(id: string, props: ReadonlyArray<readonly [string, string]>): string {
  if (props.length === 0) return id;
  const sorted = props.slice().sort((a, b) => (a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0));
  let s = id + '[';
  for (let i = 0; i < sorted.length; i++) {
    if (i > 0) s += ',';
    s += sorted[i][0] + '=' + sorted[i][1];
  }
  return s + ']';
}

export function canonicalState(state: string): string {
  const p = parseState(state);
  return formatState(p.id, p.props);
}

// ---------------------------------------------------------------------------------------------
// palette builder
// ---------------------------------------------------------------------------------------------

/** Interns canonical blockstate strings. Index 0 is always air; every air flavour maps to it. */
export class PaletteBuilder {
  readonly list: string[] = [AIR];
  private readonly map = new Map<string, number>([[AIR, 0]]);
  private readonly raw = new Map<string, number>();

  intern(state: string): number {
    let r = this.raw.get(state);
    if (r !== undefined) return r;
    const p = parseState(state);
    if (isAirId(p.id)) {
      r = 0;
    } else {
      const c = formatState(p.id, p.props);
      r = this.map.get(c);
      if (r === undefined) {
        r = this.list.length;
        if (r > 0xffff) throw new Error('palette overflow: more than 65535 distinct blockstates');
        this.list.push(c);
        this.map.set(c, r);
      }
    }
    this.raw.set(state, r);
    return r;
  }

  has(state: string): boolean {
    return this.raw.has(state) || this.map.has(canonicalState(state));
  }

  get size(): number {
    return this.list.length;
  }
}

/**
 * Finishes a freshly built voxel array: drops unused palette entries, merges duplicates
 * (equal after sorting properties), folds every air id into index 0. Mutates `voxels` in place
 * (they must be fresh, not shared with an input grid).
 */
export function finalize(origin: Vec3, size: Vec3, palette: readonly string[], voxels: Uint16Array): BlockGrid {
  const P = palette.length;
  const used = new Uint8Array(P);
  const n = voxels.length;
  for (let i = 0; i < n; i++) {
    const v = voxels[i];
    if (v < P) used[v] = 1;
  }
  const remap = new Uint16Array(Math.max(P, 1));
  const out = new PaletteBuilder();
  let identity = true;
  for (let p = 1; p < P; p++) {
    if (!used[p]) {
      remap[p] = 0;
      continue;
    }
    const r = out.intern(palette[p]);
    remap[p] = r;
    if (r !== p) identity = false;
  }
  if (!identity) {
    for (let i = 0; i < n; i++) {
      const v = voxels[i];
      voxels[i] = v < P ? remap[v] : 0;
    }
  } else {
    // identity map: still clear any out-of-range indices
    for (let i = 0; i < n; i++) if (voxels[i] >= P) voxels[i] = 0;
  }
  return { origin: [origin[0], origin[1], origin[2]], size: [size[0], size[1], size[2]], palette: out.list, voxels };
}

/** Palette cleanup on a copy: no unused entries, no duplicates, canonical property order. */
export function compact(grid: BlockGrid): BlockGrid {
  return finalize(grid.origin, grid.size, grid.palette, grid.voxels.slice());
}

// ---------------------------------------------------------------------------------------------
// bounds / lookup
// ---------------------------------------------------------------------------------------------

export interface LocalBounds {
  /** inclusive, local coordinates (0-based inside the grid) */
  min: Vec3;
  max: Vec3;
}

/** Tight bounds of the non-air voxels in local coordinates, or null when the grid is empty. */
export function contentBounds(grid: BlockGrid): LocalBounds | null {
  const sx = grid.size[0], sy = grid.size[1], sz = grid.size[2];
  const v = grid.voxels;
  let minX = sx, minY = sy, minZ = sz, maxX = -1, maxY = -1, maxZ = -1;
  let i = 0;
  for (let y = 0; y < sy; y++) {
    for (let z = 0; z < sz; z++) {
      let first = -1;
      let last = -1;
      for (let x = 0; x < sx; x++, i++) {
        if (v[i] !== 0) {
          if (first < 0) first = x;
          last = x;
        }
      }
      if (first >= 0) {
        if (first < minX) minX = first;
        if (last > maxX) maxX = last;
        if (y < minY) minY = y;
        if (y > maxY) maxY = y;
        if (z < minZ) minZ = z;
        if (z > maxZ) maxZ = z;
      }
    }
  }
  if (maxX < 0) return null;
  return { min: [minX, minY, minZ], max: [maxX, maxY, maxZ] };
}

/** Palette index at WORLD coordinates (0 outside the grid). */
export function indexAt(grid: BlockGrid, wx: number, wy: number, wz: number): number {
  const x = wx - grid.origin[0], y = wy - grid.origin[1], z = wz - grid.origin[2];
  const sx = grid.size[0], sy = grid.size[1], sz = grid.size[2];
  if (x < 0 || y < 0 || z < 0 || x >= sx || y >= sy || z >= sz) return 0;
  return grid.voxels[x + sx * (z + sz * y)];
}

/** Blockstate string at WORLD coordinates ('minecraft:air' outside the grid). */
export function stateAt(grid: BlockGrid, wx: number, wy: number, wz: number): string {
  return grid.palette[indexAt(grid, wx, wy, wz)] ?? AIR;
}

/** Number of non-air voxels. */
export function solidCount(grid: BlockGrid): number {
  const v = grid.voxels;
  let n = 0;
  for (let i = 0; i < v.length; i++) if (v[i] !== 0) n++;
  return n;
}

/** Voxel usage count per palette index. */
export function paletteUsage(grid: BlockGrid): Uint32Array {
  const counts = new Uint32Array(Math.max(grid.palette.length, 1));
  const v = grid.voxels;
  const P = grid.palette.length;
  for (let i = 0; i < v.length; i++) {
    const p = v[i];
    if (p < P) counts[p]++;
  }
  return counts;
}

export function cloneGrid(grid: BlockGrid): BlockGrid {
  return {
    origin: [grid.origin[0], grid.origin[1], grid.origin[2]],
    size: [grid.size[0], grid.size[1], grid.size[2]],
    palette: grid.palette.slice(),
    voxels: grid.voxels.slice(),
  };
}

/** Inclusive world-space box of a grid, or null when it has no volume. */
export function worldBox(grid: BlockGrid): { min: Vec3; max: Vec3 } | null {
  if (grid.size[0] <= 0 || grid.size[1] <= 0 || grid.size[2] <= 0) return null;
  return {
    min: [grid.origin[0], grid.origin[1], grid.origin[2]],
    max: [grid.origin[0] + grid.size[0] - 1, grid.origin[1] + grid.size[1] - 1, grid.origin[2] + grid.size[2] - 1],
  };
}

// ---------------------------------------------------------------------------------------------
// block matchers
// ---------------------------------------------------------------------------------------------

/** A block id ("minecraft:stone", "stone"), a full state string, a list of those, a RegExp on the state string or a predicate. */
export type BlockMatcher = string | readonly string[] | RegExp | ((state: string) => boolean);

/**
 * One flag per palette entry: does the entry match? Plain strings compare block ids only unless
 * matchProperties is true (then the canonical full state must be equal).
 */
export function matchMask(palette: readonly string[], matcher: BlockMatcher, matchProperties = false): Uint8Array {
  const mask = new Uint8Array(Math.max(palette.length, 1));
  let test: (state: string, parsed: ParsedState) => boolean;
  if (typeof matcher === 'function') {
    test = (s) => matcher(s);
  } else if (matcher instanceof RegExp) {
    test = (s) => {
      matcher.lastIndex = 0;
      return matcher.test(s);
    };
  } else {
    const list = typeof matcher === 'string' ? [matcher] : matcher;
    const idSet = new Set<string>();
    const stateSet = new Set<string>();
    for (let i = 0; i < list.length; i++) {
      if (matchProperties) stateSet.add(canonicalState(list[i]));
      else idSet.add(baseId(list[i]));
    }
    test = matchProperties ? (_s, p) => stateSet.has(formatState(p.id, p.props)) : (_s, p) => idSet.has(p.id);
  }
  for (let i = 1; i < palette.length; i++) {
    const p = parseState(palette[i]);
    if (isAirId(p.id)) continue;
    if (test(palette[i], p)) mask[i] = 1;
  }
  return mask;
}
