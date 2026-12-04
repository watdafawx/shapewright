/**
 * Detail passes: small deterministic rules that make a plain build look designed.
 * Pure logic over BlockGrid (no DOM, worker safe). Every pass is seeded and order independent
 * (a voxel's roll comes from a hash of its position), so the same input and seed give the same output.
 *
 *   scatterBlocks  weathering and variation: swap some blocks of one kind for others (stone bricks -> cracked / mossy)
 *   trimEdges      outline the sharp edges and corners of a shape with a trim block
 *   placeLights    set light blocks on a lattice over the outer surface
 */

import type { BlockGrid } from '../gen/types.js';
import { exteriorAir, type EditResult } from './edit.js';
import { PaletteBuilder, finalize, formatState, isAirId, matchMask, parseState, type Vec3 } from './grid.js';

// face bits of a voxel with air (or the grid border) beside it
const NX = 1, PX = 2, NZ = 4, PZ = 8, NY = 16, PY = 32;

/** Uniform [0, 1) from a position and a seed (xorshift-multiply mix). */
export function rollAt(x: number, y: number, z: number, seed: number): number {
  let h = (Math.imul(x | 0, 0x1f1f1f1f) ^ Math.imul(y | 0, 0x2545f491) ^ Math.imul(z | 0, 0x68e31da4) ^ Math.imul(seed | 0, 0x9e3779b1)) >>> 0;
  h = Math.imul(h ^ (h >>> 16), 0x7feb352d) >>> 0;
  h = Math.imul(h ^ (h >>> 15), 0x846ca68b) >>> 0;
  h = (h ^ (h >>> 16)) >>> 0;
  return h / 4294967296;
}

function kindOf(id: string): string {
  const path = id.slice(id.indexOf(':') + 1);
  return path.slice(path.lastIndexOf('_') + 1);
}

/** The state to put where `from` stood: carries facing/half/axis over when `to` has none and both are the same kind of block. */
function retarget(fromState: string, toState: string): string {
  const to = parseState(toState);
  if (isAirId(to.id)) return 'minecraft:air';
  const from = parseState(fromState);
  if (to.props.length === 0 && from.props.length > 0 && kindOf(from.id) === kindOf(to.id)) return formatState(to.id, from.props);
  return formatState(to.id, to.props);
}

/** Bit mask of the faces of each voxel that touch outside air (the grid border counts as outside). 0 for air. */
function exposure(grid: BlockGrid, exteriorOnly: boolean): Uint8Array {
  const [sx, sy, sz] = grid.size;
  const v = grid.voxels;
  const ext = exteriorOnly ? exteriorAir(v, sx, sy, sz) : null;
  const open = (i: number): boolean => (ext ? ext[i] === 1 : v[i] === 0);
  const out = new Uint8Array(v.length);
  const sxz = sx * sz;
  let i = 0;
  for (let y = 0; y < sy; y++) {
    for (let z = 0; z < sz; z++) {
      for (let x = 0; x < sx; x++, i++) {
        if (v[i] === 0) continue;
        let m = 0;
        if (x === 0 || open(i - 1)) m |= NX;
        if (x === sx - 1 || open(i + 1)) m |= PX;
        if (z === 0 || open(i - sx)) m |= NZ;
        if (z === sz - 1 || open(i + sx)) m |= PZ;
        if (y === 0 || open(i - sxz)) m |= NY;
        if (y === sy - 1 || open(i + sxz)) m |= PY;
        out[i] = m;
      }
    }
  }
  return out;
}

/** Applies `pick(voxelIndex, x, y, z, expo)` to every solid voxel; it returns the new state, or null to keep it. */
function rewrite(grid: BlockGrid, expo: Uint8Array, pick: (i: number, x: number, y: number, z: number, e: number) => string | null): EditResult {
  const [sx, sy, sz] = grid.size;
  const pb = new PaletteBuilder();
  const base = new Uint16Array(Math.max(grid.palette.length, 1));
  for (let p = 1; p < grid.palette.length; p++) base[p] = pb.intern(grid.palette[p]);
  const src = grid.voxels;
  const dst = new Uint16Array(src.length);
  let count = 0;
  let i = 0;
  for (let y = 0; y < sy; y++) {
    for (let z = 0; z < sz; z++) {
      for (let x = 0; x < sx; x++, i++) {
        const v = src[i];
        if (v === 0) continue;
        const s = pick(i, x, y, z, expo[i]);
        if (s === null) {
          dst[i] = base[v];
        } else {
          dst[i] = pb.intern(s);
          count++;
        }
      }
    }
  }
  return { grid: finalize(grid.origin as Vec3, grid.size as Vec3, pb.list, dst), count };
}

// ---------------------------------------------------------------------------------------------
// scatter (weathering / variation)
// ---------------------------------------------------------------------------------------------

export interface ScatterOptions {
  /** block to change (id or full state with matchProperties) */
  from: string;
  /** blocks to put instead; each hit picks one at random */
  to: readonly string[];
  /** chance per matching voxel, 0..1 */
  chance: number;
  /** only voxels with at least one face open to outside air (default true) */
  exposedOnly?: boolean;
  /** with exposedOnly: count only air connected to the outside of the model, not closed rooms (default true) */
  exteriorOnly?: boolean;
  matchProperties?: boolean;
  seed?: number;
}

/** Swaps a random share of `from` for the blocks in `to` (weathering, speckle, variation). */
export function scatterBlocks(grid: BlockGrid, o: ScatterOptions): EditResult {
  const to = o.to.filter((s) => s.length > 0);
  if (to.length === 0 || !(o.chance > 0) || grid.voxels.length === 0) return { grid, count: 0 };
  const chance = Math.min(1, o.chance);
  const seed = o.seed ?? 1;
  const mask = matchMask(grid.palette, o.from, o.matchProperties === true);
  const exposedOnly = o.exposedOnly !== false;
  const expo = exposedOnly ? exposure(grid, o.exteriorOnly !== false) : new Uint8Array(grid.voxels.length);
  return rewrite(grid, expo, (i, x, y, z, e) => {
    const p = grid.voxels[i];
    if (!mask[p]) return null;
    if (exposedOnly && e === 0) return null;
    const r = rollAt(x, y, z, seed);
    if (r >= chance) return null;
    // the same roll, rescaled, picks the target: independent of the hit test and still position-stable
    const k = Math.min(to.length - 1, Math.floor((r / chance) * to.length));
    return retarget(grid.palette[p], to[k]);
  });
}

// ---------------------------------------------------------------------------------------------
// trim edges
// ---------------------------------------------------------------------------------------------

export interface TrimOptions {
  /** block to trim; omitted = every solid block */
  from?: string;
  /** the trim block */
  trim: string;
  /** 'edges': voxels where two outer faces meet (every sharp edge and corner). 'corners': where three meet. */
  mode?: 'edges' | 'corners';
  exteriorOnly?: boolean;
  matchProperties?: boolean;
}

/** Outlines the sharp edges (or only the corners) of the outer surface with `trim`. */
export function trimEdges(grid: BlockGrid, o: TrimOptions): EditResult {
  if (grid.voxels.length === 0) return { grid, count: 0 };
  const mask = o.from ? matchMask(grid.palette, o.from, o.matchProperties === true) : null;
  const need = o.mode === 'corners' ? 3 : 2;
  const expo = exposure(grid, o.exteriorOnly !== false);
  return rewrite(grid, expo, (i, _x, _y, _z, e) => {
    if (mask && !mask[grid.voxels[i]]) return null;
    // an edge needs open faces on two different axes (a thin wall has two open faces on ONE axis and is not an edge)
    const ax = (e & (NX | PX) ? 1 : 0) + (e & (NZ | PZ) ? 1 : 0) + (e & (NY | PY) ? 1 : 0);
    if (ax < need) return null;
    return retarget(grid.palette[grid.voxels[i]], o.trim);
  });
}

// ---------------------------------------------------------------------------------------------
// lights
// ---------------------------------------------------------------------------------------------

export interface LightOptions {
  /** the light block (sea_lantern, glowstone, shroomlight ...) */
  block: string;
  /** distance between lights along each axis, in blocks (>= 2) */
  spacing: number;
  /** which outer faces may carry a light (default 'side': walls, not roofs or floors) */
  faces?: 'side' | 'all' | 'down';
  /** blocks to replace; omitted = every solid block */
  from?: string;
  /** shifts the lattice */
  offset?: Vec3;
  exteriorOnly?: boolean;
  matchProperties?: boolean;
}

/** Replaces surface blocks on a regular lattice with a light block. */
export function placeLights(grid: BlockGrid, o: LightOptions): EditResult {
  const sp = Math.max(2, Math.floor(o.spacing));
  if (grid.voxels.length === 0) return { grid, count: 0 };
  const mask = o.from ? matchMask(grid.palette, o.from, o.matchProperties === true) : null;
  const faces = o.faces ?? 'side';
  const wanted = faces === 'all' ? NX | PX | NZ | PZ | NY | PY : faces === 'down' ? NY : NX | PX | NZ | PZ;
  const off = o.offset ?? [0, 0, 0];
  const expo = exposure(grid, o.exteriorOnly !== false);
  const mod = (n: number): number => ((n % sp) + sp) % sp;
  return rewrite(grid, expo, (i, x, y, z, e) => {
    const f = e & wanted;
    if (!f) return null;
    if (mask && !mask[grid.voxels[i]]) return null;
    // the lattice lies in the plane of the face: a wall facing x is gridded by y and z, so the lights do not
    // depend on how far the wall sits along x
    const mx = mod(x - off[0]) === 0, my = mod(y - off[1]) === 0, mz = mod(z - off[2]) === 0;
    const ok = ((f & (NX | PX)) !== 0 && my && mz) || ((f & (NZ | PZ)) !== 0 && mx && my) || ((f & (NY | PY)) !== 0 && mx && mz);
    return ok ? o.block : null;
  });
}
