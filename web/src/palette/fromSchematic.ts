/**
 * Palette and theme roles taken from a schematic's real blocks. Pure (no DOM, no worker): the worker counts
 * (`countSchematic`), the UI thread turns counts into a palette / five theme slots with the block catalog.
 *
 * Counting. Every non-air cell is counted by its block id (state stripped). `air`, `cave_air`, `void_air` and the
 * `__reserved__` filler are ignored. Each cell is also given one ROLE from where it sits (rules in `roleOf` below).
 *
 * Palette (`paletteFromCounts`). Blocks are merged into their full-block base when the catalog has one
 * (oak_stairs -> oak_planks, stone_brick_slab -> stone_bricks, glass_pane -> glass, white_carpet -> white_wool ...). A block
 * that is not a full cube in the catalog and has no full-block base (lantern, torch, flowers, blocks the catalog does not
 * know) is DROPPED from the palette and listed in `dropped`; its cells keep their real block when the shape uses the
 * schematic's saved blocks. The top 16 blocks by count become weighted entries (weight 1..20, proportional to count).
 *
 * Roles (`rolesFromCounts`) map to the five designer slots [BASE, PRIMARY, SECONDARY, TRIM, ACCENT]:
 *   BASE      foundation: the bottom layers
 *   PRIMARY   wall: everything else (vertical surfaces)
 *   SECONDARY roof: upper-part cells with open sky above them
 *   TRIM      frame: edge / corner cells
 *   ACCENT    glass and light blocks; else the most saturated rare block
 */

import { rgbOf, type BlockInfo } from './blocks.js';
import { MAX_PALETTE_ENTRIES } from './palette.js';
import type { PalettePattern } from './pattern.js';
import { patternFor, themeFromColors } from './fromColors.js';
import { lab, lch } from './suggester.js';

/** Slot order of a theme: index = slot. */
export const ROLE_SLOTS = ['BASE', 'PRIMARY', 'SECONDARY', 'TRIM', 'ACCENT'] as const;
export type RoleSlot = typeof ROLE_SLOTS[number];
/** What each slot means for a schematic. */
export const ROLE_MEANING: Record<RoleSlot, string> = {
  BASE: 'foundation (bottom layers)', PRIMARY: 'walls', SECONDARY: 'roof', TRIM: 'frame, corners and edges', ACCENT: 'glass, lights or the rarest vivid block',
};

const BASE = 0, WALL = 1, ROOF = 2, TRIM = 3, ACCENT = 4;

/** Block counts of one schematic. `roles[slot]` counts the same blocks by the role their cell has. Sorted by count, then id. */
export interface SchematicCounts {
  size: [number, number, number];
  /** non-air cells */
  total: number;
  blocks: [string, number][];
  /** index = slot of ROLE_SLOTS */
  roles: [string, number][][];
}

/** The slice of a BlockGrid the counter reads (kept structural so tests need no gen types). */
export interface CountGrid { size: readonly [number, number, number]; palette: readonly string[]; voxels: ArrayLike<number> }

const AIR = /^(minecraft:)?(air|cave_air|void_air)$/;
const RESERVED = /^([\w.\-]+:)?__reserved__$/;
/** Names that make a cell an ACCENT whatever its place: glass and light sources. */
const ACCENT_NAME = /glass|lantern|torch|lamp|glowstone|shroomlight|froglight|candle|beacon/;

export const baseOf = (state: string): string => { const i = state.indexOf('['); return i < 0 ? state : state.slice(0, i); };
const isSkipped = (state: string): boolean => { const b = baseOf(state); return AIR.test(b) || RESERVED.test(b); };

/** Share of the height that counts as foundation, and where the roof zone starts (both fractions of the solid height). */
export const BASE_FRACTION = 0.15;
export const ROOF_FROM = 0.4;

/**
 * Counts blocks and roles. Role of a non-air cell (first rule that fits):
 *  1. ACCENT: the block name has glass / lantern / torch / lamp / glowstone / shroomlight / froglight / candle / beacon.
 *  2. BASE: it is in the lowest max(1, ceil(15% of the solid height)) layers.
 *  3. ROOF: air above it (or the box edge) and it is at least 40% up the solid height.
 *  4. TRIM: it is open (air or box edge) on at least two of the three axes (x: either side, y: above or below, z: either
 *     side): a corner, a wall top, a door or window frame, an edge. A flat wall face is open on one axis only.
 *  5. Else WALL.
 * Height is measured over the non-air cells only, so empty space in the file does not shift the layers.
 */
export function countSchematic(grid: CountGrid): SchematicCounts {
  const [sx, sy, sz] = grid.size;
  const v = grid.voxels;
  const np = grid.palette.length;
  const skip = grid.palette.map(isSkipped);
  const accent = grid.palette.map((s) => ACCENT_NAME.test(baseOf(s)));
  const byRole = new Float64Array(np * 5);
  const layer = sx * sz;

  // tight vertical range of the solid cells
  let y0 = sy, y1 = -1;
  for (let y = 0; y < sy; y++) {
    const rowEnd = (y + 1) * layer;
    for (let i = y * layer; i < rowEnd; i++) if (!skip[v[i]]) { if (y < y0) y0 = y; y1 = y; break; }
  }
  let total = 0;
  if (y1 >= 0) {
    const h = y1 - y0 + 1;
    const baseTop = y0 + Math.max(1, Math.ceil(h * BASE_FRACTION)); // exclusive
    const roofFrom = y0 + h * ROOF_FROM;
    for (let y = y0; y <= y1; y++) {
      for (let z = 0; z < sz; z++) {
        for (let x = 0; x < sx; x++) {
          const i = x + sx * (z + sz * y);
          const p = v[i];
          if (skip[p]) continue;
          total++;
          let role: number;
          if (accent[p]) role = ACCENT;
          else if (y < baseTop) role = BASE;
          else {
            const up = y === sy - 1 || skip[v[i + layer]];
            if (up && y >= roofFrom) role = ROOF;
            else {
              const down = y === 0 || skip[v[i - layer]];
              const xe = x === 0 || x === sx - 1 || skip[v[i - 1]] || skip[v[i + 1]];
              const ze = z === 0 || z === sz - 1 || skip[v[i - sx]] || skip[v[i + sx]];
              role = (xe ? 1 : 0) + (up || down ? 1 : 0) + (ze ? 1 : 0) >= 2 ? TRIM : WALL;
            }
          }
          byRole[p * 5 + role]++;
        }
      }
    }
  }

  // palette indices -> block ids (several states of one block share an id)
  const all = new Map<string, number>();
  const roles: Map<string, number>[] = [0, 1, 2, 3, 4].map(() => new Map());
  for (let p = 0; p < np; p++) {
    if (skip[p]) continue;
    const id = baseOf(grid.palette[p]);
    for (let r = 0; r < 5; r++) {
      const n = byRole[p * 5 + r];
      if (n === 0) continue;
      all.set(id, (all.get(id) ?? 0) + n);
      roles[r].set(id, (roles[r].get(id) ?? 0) + n);
    }
  }
  const sorted = (m: Map<string, number>): [string, number][] => [...m].sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : 1));
  return { size: [sx, sy, sz], total, blocks: sorted(all), roles: roles.map(sorted) };
}

// ------------------------------------------------------------------------------------------------ variants

/** Longest first, so `_wall_sign` is tried before `_sign` and `_fence_gate` before `_fence`. */
const VARIANT_SUFFIXES = ['_wall_hanging_sign', '_hanging_sign', '_wall_sign', '_pressure_plate', '_fence_gate', '_trapdoor', '_stairs', '_button', '_carpet',
  '_fence', '_slab', '_door', '_pane', '_sign', '_wall'];

/**
 * The full block a stair / slab / wall / fence / trapdoor / door / pane / button / plate / sign / carpet stands for, or null.
 * `isCube(id)` says whether the catalog has `id` as a full cube. A block that is already a full cube maps to itself.
 */
export function mergeVariant(id: string, isCube: (id: string) => boolean): string | null {
  if (isCube(id)) return id;
  const c = id.indexOf(':');
  const ns = c < 0 ? '' : id.slice(0, c + 1);
  const path = c < 0 ? id : id.slice(c + 1);
  for (const suf of VARIANT_SUFFIXES) {
    if (!path.endsWith(suf)) continue;
    const stem = path.slice(0, path.length - suf.length);
    if (!stem) continue;
    const cands = suf === '_carpet' ? [`${stem}_wool`, stem] : [stem, `${stem}_planks`, `${stem}s`, `${stem}_block`, `${stem}_bricks`];
    for (const cand of cands) if (isCube(ns + cand)) return ns + cand;
    return null;
  }
  return null;
}

function resolver(catalog: readonly BlockInfo[]): (id: string) => string | null {
  const cubes = new Set<string>();
  for (const b of catalog) if (b.shape === 'cube') cubes.add(b.id);
  const cache = new Map<string, string | null>();
  return (id) => {
    let r = cache.get(id);
    if (r === undefined) { r = mergeVariant(id, (x) => cubes.has(x)); cache.set(id, r); }
    return r;
  };
}

/** Counts with variants merged into their full block; blocks with no full block go to `dropped`. Sorted by count, then id. */
export function mergeCounts(list: readonly (readonly [string, number])[], resolve: (id: string) => string | null): { merged: [string, number][]; dropped: [string, number][] } {
  const m = new Map<string, number>();
  const dropped: [string, number][] = [];
  for (const [id, n] of list) {
    const r = resolve(id);
    if (r === null) dropped.push([id, n]); else m.set(r, (m.get(r) ?? 0) + n);
  }
  const byCount = (a: readonly [string, number], b: readonly [string, number]): number => b[1] - a[1] || (a[0] < b[0] ? -1 : 1);
  return { merged: [...m].sort(byCount), dropped: dropped.sort(byCount) };
}

// ------------------------------------------------------------------------------------------------ palette

export interface SchematicPalette {
  entries: { block: string; weight: number }[];
  pattern: PalettePattern;
  band: number;
  /** non-air cells in the schematic */
  total: number;
  /** cells covered by the entries (after merging variants) */
  covered: number;
  /** blocks left out (not in the catalog as a full block, or beyond the top 16 / under 0.5%), with their cell counts */
  dropped: [string, number][];
}

/** Entries below this share of the kept cells are left out (while at least 3 stay). */
export const MIN_SHARE = 0.005;
/** The biggest entry gets this weight. */
export const MAX_WEIGHT = 20;

export function paletteFromCounts(counts: SchematicCounts, catalog: readonly BlockInfo[]): SchematicPalette {
  const { merged, dropped } = mergeCounts(counts.blocks, resolver(catalog));
  const sum = merged.reduce((a, [, n]) => a + n, 0);
  const keep: [string, number][] = [];
  for (const e of merged) {
    if (keep.length >= MAX_PALETTE_ENTRIES) { dropped.push(e); continue; }
    if (keep.length >= 3 && e[1] < sum * MIN_SHARE) { dropped.push(e); continue; }
    keep.push(e);
  }
  const max = keep.length ? keep[0][1] : 1;
  const entries = keep.map(([block, n]) => ({ block, weight: Math.max(1, Math.round((n / max) * MAX_WEIGHT)) }));
  const info = new Map(catalog.map((b) => [b.id, b]));
  const rgbs = keep.map(([id]) => { const b = info.get(id); return b ? rgbOf(b.color) : 0x808080; });
  return {
    entries, pattern: patternFor(rgbs), band: 1, total: counts.total,
    covered: keep.reduce((a, [, n]) => a + n, 0), dropped,
  };
}

// ------------------------------------------------------------------------------------------------ roles

/** Five slot blocks [BASE, PRIMARY, SECONDARY, TRIM, ACCENT], all distinct full cubes; null when the schematic has no usable block. */
export function rolesFromCounts(counts: SchematicCounts, catalog: readonly BlockInfo[]): [string, string, string, string, string] | null {
  const resolve = resolver(catalog);
  const overall = mergeCounts(counts.blocks, resolve).merged;
  if (overall.length === 0) return null;
  const roleLists = counts.roles.map((r) => mergeCounts(r, resolve).merged);
  const info = new Map(catalog.map((b) => [b.id, b]));
  const chosen: (string | null)[] = [null, null, null, null, null];
  const used = new Set<string>();
  const take = (slot: number, ...lists: readonly (readonly [string, number])[][]): void => {
    for (const l of lists) for (const [id] of l) if (!used.has(id)) { chosen[slot] = id; used.add(id); return; }
  };
  // walls and roof first: they decide the look; then foundation and accent (before trim, whose fallback would eat the rare block), then trim
  take(WALL, roleLists[WALL], overall);
  take(ROOF, roleLists[ROOF], overall);
  take(BASE, roleLists[BASE], overall);
  // accent: the most common glass / light block; else the most vivid block among the rarer half
  if (roleLists[ACCENT].some(([id]) => !used.has(id))) take(ACCENT, roleLists[ACCENT]);
  else {
    const chroma = (id: string): number => { const b = info.get(id); return b ? lch(lab(rgbOf(b.color)))[1] : 0; };
    const rare = [...overall].filter(([id]) => !used.has(id)).sort((a, b) => a[1] - b[1] || (a[0] < b[0] ? -1 : 1));
    const pool = rare.slice(0, Math.max(1, Math.ceil(rare.length / 2)));
    pool.sort((a, b) => chroma(b[0]) - chroma(a[0]) || a[1] - b[1] || (a[0] < b[0] ? -1 : 1));
    if (pool.length) { chosen[ACCENT] = pool[0][0]; used.add(pool[0][0]); }
  }
  take(TRIM, roleLists[TRIM], overall);
  // fewer than five distinct blocks in the file: fill the empty slots with catalog blocks near the ones found
  if (chosen.some((c) => c === null)) {
    const colors = chosen.filter((c): c is string => c !== null).map((id) => { const b = info.get(id); return b ? rgbOf(b.color) : 0x808080; });
    const extra = themeFromColors(colors, catalog).filter((id) => !used.has(id));
    for (let s = 0; s < 5; s++) if (chosen[s] === null) { const e = extra.shift(); if (e) { chosen[s] = e; used.add(e); } }
  }
  if (chosen.some((c) => c === null)) return null;
  return chosen as [string, string, string, string, string];
}
