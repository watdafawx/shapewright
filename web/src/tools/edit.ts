/**
 * Block editing: replace, remove, hollow, flood fill, material lists, search.
 * Every function returns new grids; inputs are never mutated.
 */

import type { BlockGrid } from '../gen/types.js';
import { applyPalette, type BlockPalette } from '../palette/index.js';
import {
  type BlockMatcher,
  type Vec3,
  PaletteBuilder,
  baseId,
  finalize,
  formatState,
  isAirId,
  matchMask,
  paletteUsage,
  parseState,
} from './grid.js';

export interface EditResult {
  grid: BlockGrid;
  /** voxels changed / matched */
  count: number;
}

// ---------------------------------------------------------------------------------------------
// replace / remove
// ---------------------------------------------------------------------------------------------

export interface ReplaceOptions {
  /**
   * false (default): `from` matches by block id, whatever the properties.
   * true: `from` must equal the whole blockstate (properties compared sorted).
   */
  matchProperties?: boolean;
  /**
   * Carry the properties of the replaced block over to the new one (facing, axis, half ...) when the new
   * block has none of its own. Default: only when both ids are the same kind of block
   * (oak_stairs -> stone_stairs, oak_log -> spruce_log).
   */
  keepProperties?: boolean;
}

export type ReplaceMap = Record<string, string> | Map<string, string> | ReadonlyArray<readonly [string, string]>;

function kindOf(id: string): string {
  const path = id.slice(id.indexOf(':') + 1);
  return path.slice(path.lastIndexOf('_') + 1);
}

/**
 * Replaces blocks by a {from -> to} map. All rules are evaluated against the ORIGINAL blocks (so a swap
 * {stone: dirt, dirt: stone} works); the first matching rule wins. `to` = 'minecraft:air' removes.
 */
export function replaceBlocks(grid: BlockGrid, map: ReplaceMap, options: ReplaceOptions = {}): EditResult {
  const matchProperties = options.matchProperties === true;
  const rules: Array<[string, string]> = [];
  if (map instanceof Map) for (const [k, v] of map) rules.push([k, v]);
  else if (Array.isArray(map)) for (const [k, v] of map as ReadonlyArray<readonly [string, string]>) rules.push([k, v]);
  else for (const k of Object.keys(map)) rules.push([k, (map as Record<string, string>)[k]]);

  const P = grid.palette.length;
  const masks = rules.map((r) => matchMask(grid.palette, r[0], matchProperties));
  const pb = new PaletteBuilder();
  const remap = new Uint16Array(Math.max(P, 1));
  const replaced = new Uint8Array(Math.max(P, 1));
  for (let p = 1; p < P; p++) {
    let rule = -1;
    for (let r = 0; r < rules.length; r++) {
      if (masks[r][p]) {
        rule = r;
        break;
      }
    }
    if (rule < 0) {
      remap[p] = pb.intern(grid.palette[p]);
      continue;
    }
    replaced[p] = 1;
    const to = parseState(rules[rule][1]);
    if (isAirId(to.id)) {
      remap[p] = 0;
      continue;
    }
    const from = parseState(grid.palette[p]);
    let props = to.props;
    const keep = options.keepProperties ?? (to.props.length === 0 && kindOf(from.id) === kindOf(to.id));
    if (keep && from.props.length > 0) {
      const merged = new Map<string, string>(from.props);
      for (const [k, v] of to.props) merged.set(k, v);
      props = Array.from(merged);
    }
    remap[p] = pb.intern(formatState(to.id, props));
  }
  const src = grid.voxels;
  const dst = new Uint16Array(src.length);
  const counts = new Uint32Array(Math.max(P, 1));
  for (let i = 0; i < src.length; i++) {
    const v = src[i];
    dst[i] = remap[v];
    counts[v]++;
  }
  let count = 0;
  for (let p = 1; p < P; p++) if (replaced[p]) count += counts[p];
  return { grid: finalize(grid.origin as Vec3, grid.size as Vec3, pb.list, dst), count };
}

/** Removes (sets to air) every block matching. */
export function removeBlock(grid: BlockGrid, matcher: BlockMatcher, options: { matchProperties?: boolean } = {}): EditResult {
  const P = grid.palette.length;
  const mask = matchMask(grid.palette, matcher, options.matchProperties === true);
  const src = grid.voxels;
  const dst = new Uint16Array(src.length);
  let count = 0;
  for (let i = 0; i < src.length; i++) {
    const v = src[i];
    if (v < P && mask[v]) count++;
    else dst[i] = v;
  }
  return { grid: finalize(grid.origin as Vec3, grid.size as Vec3, grid.palette, dst), count };
}

/**
 * Replaces every block matching `from` by blocks drawn from a weighted palette + pattern (RANDOM,
 * GRADIENT, NOISE, ...) exactly like generated shapes: the cells are fed to applyPalette(), so the
 * patterns use world coordinates and the bounds of the matched region (gradient runs from its lowest to
 * its highest block).
 */
export function replaceWithPalette(
  grid: BlockGrid,
  from: BlockMatcher,
  palette: BlockPalette,
  seed = 0,
  options: { matchProperties?: boolean; origin?: readonly [number, number, number] | 'first' } = {},
): EditResult {
  const P = grid.palette.length;
  const mask = matchMask(grid.palette, from, options.matchProperties === true);
  const src = grid.voxels;
  const sx = grid.size[0], sy = grid.size[1], sz = grid.size[2];
  const ox = grid.origin[0], oy = grid.origin[1], oz = grid.origin[2];
  let n = 0;
  for (let i = 0; i < src.length; i++) {
    const v = src[i];
    if (v < P && mask[v]) n++;
  }
  if (n === 0) {
    return { grid: finalize(grid.origin as Vec3, grid.size as Vec3, grid.palette, src.slice()), count: 0 };
  }
  const cells = new Int32Array(n * 3);
  let c = 0;
  let i = 0;
  for (let y = 0; y < sy; y++) {
    for (let z = 0; z < sz; z++) {
      for (let x = 0; x < sx; x++, i++) {
        const v = src[i];
        if (v < P && mask[v]) {
          cells[c++] = ox + x;
          cells[c++] = oy + y;
          cells[c++] = oz + z;
        }
      }
    }
  }
  const pg = applyPalette({ cells, labels: new Int16Array(n) }, palette, seed, options.origin ? { origin: options.origin } : undefined);

  const pb = new PaletteBuilder();
  const keep = new Uint16Array(Math.max(P, 1));
  for (let p = 1; p < P; p++) keep[p] = pb.intern(grid.palette[p]);
  const pmap = new Uint16Array(Math.max(pg.palette.length, 1));
  for (let p = 1; p < pg.palette.length; p++) pmap[p] = pb.intern(pg.palette[p]);

  const dst = new Uint16Array(src.length);
  for (let k = 0; k < src.length; k++) dst[k] = keep[src[k]];
  const psx = pg.size[0], psy = pg.size[1], psz = pg.size[2];
  let pi = 0;
  for (let y = 0; y < psy; y++) {
    for (let z = 0; z < psz; z++) {
      const di = pg.origin[0] - ox + sx * (pg.origin[2] + z - oz + sz * (pg.origin[1] + y - oy));
      for (let x = 0; x < psx; x++, pi++) {
        const v = pg.voxels[pi];
        if (v !== 0) dst[di + x] = pmap[v];
      }
    }
  }
  return { grid: finalize(grid.origin as Vec3, grid.size as Vec3, pb.list, dst), count: n };
}

// ---------------------------------------------------------------------------------------------
// exterior air / hollow
// ---------------------------------------------------------------------------------------------

/**
 * Marks (1) every air voxel connected (6-neighbourhood, through air) to the outside of the grid.
 * The outside counts as air.
 */
export function exteriorAir(voxels: Uint16Array, sx: number, sy: number, sz: number): Uint8Array {
  const N = voxels.length;
  const ext = new Uint8Array(N);
  if (N === 0) return ext;
  const queue = new Int32Array(N);
  let head = 0, tail = 0;
  const sxz = sx * sz;
  const seed = (i: number): void => {
    if (voxels[i] === 0 && ext[i] === 0) {
      ext[i] = 1;
      queue[tail++] = i;
    }
  };
  for (let y = 0; y < sy; y++) {
    for (let z = 0; z < sz; z++) {
      seed(sx * (z + sz * y));
      seed(sx - 1 + sx * (z + sz * y));
    }
    for (let x = 0; x < sx; x++) {
      seed(x + sx * sz * y);
      seed(x + sx * (sz - 1 + sz * y));
    }
  }
  for (let z = 0; z < sz; z++) {
    for (let x = 0; x < sx; x++) {
      seed(x + sx * z);
      seed(x + sx * (z + sz * (sy - 1)));
    }
  }
  while (head < tail) {
    const i = queue[head++];
    const x = i % sx;
    const t = (i - x) / sx;
    const z = t % sz;
    const y = (t - z) / sz;
    if (x > 0) seed(i - 1);
    if (x < sx - 1) seed(i + 1);
    if (z > 0) seed(i - sx);
    if (z < sz - 1) seed(i + sx);
    if (y > 0) seed(i - sxz);
    if (y < sy - 1) seed(i + sxz);
  }
  return ext;
}

export interface HollowOptions {
  /** shell thickness in blocks (default 1) */
  thickness?: number;
  /**
   * 6 (default): a block is shell if its face-neighbour distance to air is <= thickness (thin, still seals
   * against flood fill). 26: Chebyshev distance, so diagonal neighbours count (thicker at edges and corners).
   */
  connectivity?: 6 | 26;
  /**
   * true: only air connected to the outside counts as "air", so enclosed rooms and cavities inside the
   * model keep their own thick walls. Default false: every air voxel counts.
   */
  exteriorOnly?: boolean;
  /** treat the space outside the grid as air (default true: a solid cube is hollowed from all six faces) */
  edgeIsAir?: boolean;
}

/** Keeps only the shell of solid volumes. count = voxels removed. */
export function hollowOut(grid: BlockGrid, options: HollowOptions = {}): EditResult {
  const sx = grid.size[0], sy = grid.size[1], sz = grid.size[2];
  const src = grid.voxels;
  const N = src.length;
  const t = Math.max(1, Math.min(254, Math.trunc(options.thickness ?? 1)));
  const edgeIsAir = options.edgeIsAir !== false;
  const mask = new Uint8Array(N);
  if (options.exteriorOnly) {
    const ext = exteriorAir(src, sx, sy, sz);
    for (let i = 0; i < N; i++) mask[i] = ext[i] ? 0 : 1;
  } else {
    for (let i = 0; i < N; i++) mask[i] = src[i] !== 0 ? 1 : 0;
  }
  const dst = new Uint16Array(N);
  let removed = 0;
  if (options.connectivity === 26) {
    erodeAxis(mask, sx, sy, sz, 0, t, edgeIsAir);
    erodeAxis(mask, sx, sy, sz, 2, t, edgeIsAir);
    erodeAxis(mask, sx, sy, sz, 1, t, edgeIsAir);
    for (let i = 0; i < N; i++) {
      const v = src[i];
      if (v !== 0 && mask[i]) removed++;
      else dst[i] = v;
    }
  } else {
    const dist = new Uint8Array(N);
    for (let i = 0; i < N; i++) dist[i] = mask[i] ? 255 : 0;
    const edge = edgeIsAir ? 0 : 255;
    const sxz = sx * sz;
    let i = 0;
    for (let y = 0; y < sy; y++) {
      for (let z = 0; z < sz; z++) {
        for (let x = 0; x < sx; x++, i++) {
          const d = dist[i];
          if (d === 0) continue;
          let m = x > 0 ? dist[i - 1] : edge;
          const mz = z > 0 ? dist[i - sx] : edge;
          if (mz < m) m = mz;
          const my = y > 0 ? dist[i - sxz] : edge;
          if (my < m) m = my;
          if (m + 1 < d) dist[i] = m + 1;
        }
      }
    }
    for (let y = sy - 1; y >= 0; y--) {
      for (let z = sz - 1; z >= 0; z--) {
        i = sx * (z + sz * y) + sx - 1;
        for (let x = sx - 1; x >= 0; x--, i--) {
          const d = dist[i];
          if (d === 0) continue;
          let m = x < sx - 1 ? dist[i + 1] : edge;
          const mz = z < sz - 1 ? dist[i + sx] : edge;
          if (mz < m) m = mz;
          const my = y < sy - 1 ? dist[i + sxz] : edge;
          if (my < m) m = my;
          if (m + 1 < d) dist[i] = m + 1;
        }
      }
    }
    for (let k = 0; k < N; k++) {
      const v = src[k];
      if (v !== 0 && dist[k] > t) removed++;
      else dst[k] = v;
    }
  }
  return { grid: finalize(grid.origin as Vec3, grid.size as Vec3, grid.palette, dst), count: removed };
}

/** Alias of hollowOut. */
export const hollow = hollowOut;

/** 1D erosion of a 0/1 mask along an axis: keeps 1 only when every cell within r (along the axis) is 1. */
function erodeAxis(mask: Uint8Array, sx: number, sy: number, sz: number, ai: 0 | 1 | 2, r: number, edgeIsAir: boolean): void {
  const n = ai === 0 ? sx : ai === 1 ? sy : sz;
  const stride = ai === 0 ? 1 : ai === 1 ? sx * sz : sx;
  const o1 = ai === 0 ? sy : ai === 1 ? sz : sy;
  const o2 = ai === 0 ? sz : ai === 1 ? sx : sx;
  const s1 = ai === 0 ? sx * sz : ai === 1 ? sx : sx * sz;
  const s2 = ai === 0 ? sx : 1;
  const BIG = 60000;
  const edgeV = edgeIsAir ? 0 : BIG;
  const fwd = new Uint16Array(n);
  for (let a = 0; a < o1; a++) {
    for (let b = 0; b < o2; b++) {
      const base = a * s1 + b * s2;
      let prev = edgeV;
      for (let p = 0, idx = base; p < n; p++, idx += stride) {
        const cur = mask[idx] ? (prev + 1 > BIG ? BIG : prev + 1) : 0;
        fwd[p] = cur;
        prev = cur;
      }
      prev = edgeV;
      for (let p = n - 1, idx = base + (n - 1) * stride; p >= 0; p--, idx -= stride) {
        const cur = mask[idx] ? (prev + 1 > BIG ? BIG : prev + 1) : 0;
        prev = cur;
        const d = fwd[p] < cur ? fwd[p] : cur;
        mask[idx] = d > r ? 1 : 0;
      }
    }
  }
}

/**
 * Fills sealed-in air (not connected to the outside) with a block. count = voxels filled.
 */
export function fillHollow(grid: BlockGrid, block: string): EditResult {
  const sx = grid.size[0], sy = grid.size[1], sz = grid.size[2];
  const src = grid.voxels;
  const ext = exteriorAir(src, sx, sy, sz);
  const pb = new PaletteBuilder();
  const remap = new Uint16Array(Math.max(grid.palette.length, 1));
  for (let p = 1; p < grid.palette.length; p++) remap[p] = pb.intern(grid.palette[p]);
  const fill = pb.intern(block);
  const dst = new Uint16Array(src.length);
  let count = 0;
  for (let i = 0; i < src.length; i++) {
    const v = src[i];
    if (v !== 0) dst[i] = remap[v];
    else if (!ext[i]) {
      dst[i] = fill;
      count++;
    }
  }
  return { grid: finalize(grid.origin as Vec3, grid.size as Vec3, pb.list, dst), count };
}

// ---------------------------------------------------------------------------------------------
// flood fill
// ---------------------------------------------------------------------------------------------

export interface FloodOptions {
  /** neighbourhood: 6 faces (default), 18 faces+edges, 26 faces+edges+corners */
  connectivity?: 6 | 18 | 26;
  /**
   * What the fill follows from the start block: 'state' (same palette entry, default), 'id' (same block id,
   * any properties) or 'solid' (any non-air block). Air start voxels always follow air.
   */
  match?: 'state' | 'id' | 'solid';
}

function neighbourOffsets(connectivity: 6 | 18 | 26): Int8Array {
  const out: number[] = [];
  for (let dz = -1; dz <= 1; dz++) {
    for (let dy = -1; dy <= 1; dy++) {
      for (let dx = -1; dx <= 1; dx++) {
        const k = Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
        if (k === 0) continue;
        if (connectivity === 6 && k > 1) continue;
        if (connectivity === 18 && k > 2) continue;
        out.push(dx, dy, dz);
      }
    }
  }
  return Int8Array.from(out);
}

/**
 * Selects the connected region around a WORLD position. Returns a 0/1 mask over the grid voxels and its
 * size. A start outside the grid selects nothing.
 */
export function floodRegion(grid: BlockGrid, start: Vec3, options: FloodOptions = {}): { mask: Uint8Array; count: number } {
  const sx = grid.size[0], sy = grid.size[1], sz = grid.size[2];
  const N = grid.voxels.length;
  const mask = new Uint8Array(N);
  const x0 = start[0] - grid.origin[0], y0 = start[1] - grid.origin[1], z0 = start[2] - grid.origin[2];
  if (x0 < 0 || y0 < 0 || z0 < 0 || x0 >= sx || y0 >= sy || z0 >= sz) return { mask, count: 0 };
  const src = grid.voxels;
  const first = x0 + sx * (z0 + sz * y0);
  const startIdx = src[first];
  const P = grid.palette.length;
  const ok = new Uint8Array(Math.max(P, 1));
  const how = options.match ?? 'state';
  if (startIdx === 0) {
    ok[0] = 1;
  } else if (how === 'state') {
    ok[startIdx] = 1;
  } else if (how === 'id') {
    const id = baseId(grid.palette[startIdx]);
    for (let p = 1; p < P; p++) if (baseId(grid.palette[p]) === id) ok[p] = 1;
  } else {
    for (let p = 1; p < P; p++) ok[p] = 1;
  }
  const offs = neighbourOffsets(options.connectivity ?? 6);
  const noff = offs.length;
  const queue = new Int32Array(N);
  let head = 0, tail = 0;
  mask[first] = 1;
  queue[tail++] = first;
  const sxz = sx * sz;
  while (head < tail) {
    const i = queue[head++];
    const x = i % sx;
    const t = (i - x) / sx;
    const z = t % sz;
    const y = (t - z) / sz;
    for (let k = 0; k < noff; k += 3) {
      const nx = x + offs[k], ny = y + offs[k + 1], nz = z + offs[k + 2];
      if (nx < 0 || ny < 0 || nz < 0 || nx >= sx || ny >= sy || nz >= sz) continue;
      const j = nx + sx * nz + sxz * ny;
      if (mask[j] === 0 && ok[src[j]] === 1) {
        mask[j] = 1;
        queue[tail++] = j;
      }
    }
  }
  return { mask, count: tail };
}

/** Flood fill from a WORLD position with a block ('minecraft:air' erases the region). */
export function floodFill(grid: BlockGrid, start: Vec3, block: string, options: FloodOptions = {}): EditResult {
  const { mask, count } = floodRegion(grid, start, options);
  const pb = new PaletteBuilder();
  const remap = new Uint16Array(Math.max(grid.palette.length, 1));
  for (let p = 1; p < grid.palette.length; p++) remap[p] = pb.intern(grid.palette[p]);
  const fill = pb.intern(block);
  const src = grid.voxels;
  const dst = new Uint16Array(src.length);
  for (let i = 0; i < src.length; i++) dst[i] = mask[i] ? fill : remap[src[i]];
  return { grid: finalize(grid.origin as Vec3, grid.size as Vec3, pb.list, dst), count };
}

// ---------------------------------------------------------------------------------------------
// material list / search
// ---------------------------------------------------------------------------------------------

export interface MaterialEntry {
  /** blockstate (byState) or block id */
  block: string;
  /** block id without properties */
  id: string;
  /** placed blocks */
  count: number;
  /** items needed (double slabs need 2, upper door halves / bed heads need 0) */
  items: number;
  stackSize: number;
  stacks: number;
  /** items left over after full stacks */
  remainder: number;
}

export interface CountOptions {
  /** list every distinct blockstate separately (default: merge by block id) */
  byState?: boolean;
  /** default stack size (64) */
  stackSize?: number;
}

function stackSizeFor(id: string, dflt: number): number {
  const path = id.slice(id.indexOf(':') + 1);
  if (/_bed$|shulker_box$|^cake$/.test(path)) return 1;
  if (/_sign$|_hanging_sign$|banner$/.test(path)) return 16;
  return dflt;
}

/** Items needed for one placed block of this state (0 for the second half of a two-block item). */
function itemsPerBlock(id: string, props: ReadonlyArray<readonly [string, string]>): number {
  let w = 1;
  for (const [k, v] of props) {
    if (k === 'type' && v === 'double' && id.endsWith('_slab')) w = 2;
    else if (k === 'half' && v === 'upper') w = 0;
    else if (k === 'part' && v === 'head') w = 0;
  }
  if (id === 'minecraft:water' || id === 'minecraft:lava') w = 0;
  return w;
}

/** Item id for a block id (wall variants and similar share their item). */
export function itemIdOf(id: string): string {
  return id
    .replace('_wall_sign', '_sign')
    .replace('_wall_hanging_sign', '_hanging_sign')
    .replace('_wall_banner', '_banner')
    .replace('redstone_wall_torch', 'redstone_torch')
    .replace('soul_wall_torch', 'soul_torch')
    .replace('wall_torch', 'torch')
    .replace('_wall_skull', '_skull')
    .replace('_wall_head', '_head');
}

/** Material list from per-palette-index voxel counts (usage[i] = blocks with palette index i). */
export function materialsFromUsage(palette: readonly string[], usage: ArrayLike<number>, options: CountOptions = {}): MaterialEntry[] {
  const dflt = options.stackSize ?? 64;
  const byKey = new Map<string, MaterialEntry>();
  for (let p = 1; p < palette.length; p++) {
    const n = usage[p];
    if (!n) continue;
    const ps = parseState(palette[p]);
    const id = ps.id;
    const key = options.byState ? formatState(id, ps.props) : itemIdOf(id);
    let e = byKey.get(key);
    if (!e) {
      const ss = stackSizeFor(id, dflt);
      e = { block: key, id: options.byState ? id : key, count: 0, items: 0, stackSize: ss, stacks: 0, remainder: 0 };
      byKey.set(key, e);
    }
    e.count += n;
    e.items += n * itemsPerBlock(id, ps.props);
  }
  const list = Array.from(byKey.values());
  for (const e of list) {
    e.stacks = Math.floor(e.items / e.stackSize);
    e.remainder = e.items % e.stackSize;
  }
  list.sort((a, b) => b.items - a.items || b.count - a.count || (a.block < b.block ? -1 : 1));
  return list;
}

/** Material list sorted by items needed (most first). Air is skipped. */
export function countBlocks(grid: BlockGrid, options: CountOptions = {}): MaterialEntry[] {
  return materialsFromUsage(grid.palette, paletteUsage(grid), options);
}

export interface FindOptions {
  matchProperties?: boolean;
  /** stop after this many hits (default unlimited) */
  limit?: number;
}

/** WORLD positions (x,y,z triples, y-major scan order) of every matching block. */
export function findBlocks(grid: BlockGrid, matcher: BlockMatcher, options: FindOptions = {}): Int32Array {
  const P = grid.palette.length;
  const mask = matchMask(grid.palette, matcher, options.matchProperties === true);
  const usage = paletteUsage(grid);
  let total = 0;
  for (let p = 1; p < P; p++) if (mask[p]) total += usage[p];
  const limit = options.limit ?? total;
  const n = Math.min(total, limit);
  const out = new Int32Array(n * 3);
  if (n === 0) return out;
  const sx = grid.size[0], sy = grid.size[1], sz = grid.size[2];
  const src = grid.voxels;
  const ox = grid.origin[0], oy = grid.origin[1], oz = grid.origin[2];
  let c = 0;
  let i = 0;
  for (let y = 0; y < sy && c < n * 3; y++) {
    for (let z = 0; z < sz; z++) {
      for (let x = 0; x < sx; x++, i++) {
        const v = src[i];
        if (v < P && mask[v] && c < n * 3) {
          out[c++] = ox + x;
          out[c++] = oy + y;
          out[c++] = oz + z;
        }
      }
    }
  }
  return out;
}
