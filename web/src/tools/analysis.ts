/**
 * Analysis: stats, symmetry detection, diff.
 */

import type { BlockGrid } from '../gen/types.js';
import { type Axis, type Vec3, PaletteBuilder, axisIndex, canonicalState, contentBounds, paletteUsage, worldBox } from './grid.js';
import { matFlip, transformPalette } from './state.js';

export interface AxisSymmetry {
  /** fraction of solid voxels whose mirror position (about the content centre) is also solid, 0..1 */
  shape: number;
  /** fraction whose mirror position holds the mirrored block (stairs facing flipped ...), 0..1 */
  blocks: number;
  /** shape === 1: the silhouette is perfectly mirror symmetric */
  shapeSymmetric: boolean;
  /** blocks === 1: shape AND blockstates are mirror symmetric */
  symmetric: boolean;
}

export interface GridStats {
  dims: Vec3;
  /** dims product */
  volume: number;
  /** non-air voxels */
  blockCount: number;
  /** tight WORLD bounds of the content, or null for an empty grid */
  bbox: { min: Vec3; max: Vec3; size: Vec3 } | null;
  /** mean WORLD position of the solid voxels (block coordinates, not +0.5), or null when empty */
  centerOfMass: Vec3 | null;
  symmetry: { x: AxisSymmetry; y: AxisSymmetry; z: AxisSymmetry } | null;
  /** distinct blockstates actually used (air excluded) */
  distinctStates: number;
  /** distinct block ids actually used */
  distinctBlocks: number;
  /** palette entries in the input */
  paletteEntries: number;
  /** true when the input palette has unused or duplicate entries (compact() would shrink it) */
  paletteHasWaste: boolean;
  fillRatio: number;
}

/** Symmetry of the content about its bounding-box centre plane, per axis. null = empty grid. */
export function symmetryOf(grid: BlockGrid, axis: Axis): AxisSymmetry | null {
  const b = contentBounds(grid);
  if (!b) return null;
  const sx = grid.size[0], sz = grid.size[2];
  const ai = axisIndex(axis);
  const lo = b.min[ai], hi = b.max[ai];
  // flipped palette -> index in the same palette (or -1)
  const canon = new Map<string, number>();
  for (let i = 1; i < grid.palette.length; i++) canon.set(canonicalState(grid.palette[i]), i);
  const flipped = transformPalette(grid.palette, matFlip(axis));
  const partner = new Int32Array(Math.max(grid.palette.length, 1)).fill(-1);
  for (let i = 1; i < grid.palette.length; i++) {
    const j = canon.get(flipped[i]);
    if (j !== undefined) partner[i] = j;
  }
  const src = grid.voxels;
  let solid = 0, shapeMatch = 0, blockMatch = 0;
  for (let y = b.min[1]; y <= b.max[1]; y++) {
    for (let z = b.min[2]; z <= b.max[2]; z++) {
      for (let x = b.min[0]; x <= b.max[0]; x++) {
        const v = src[x + sx * (z + sz * y)];
        if (v === 0) continue;
        solid++;
        const p = ai === 0 ? lo + hi - x : ai === 1 ? lo + hi - y : lo + hi - z;
        const mx = ai === 0 ? p : x, my = ai === 1 ? p : y, mz = ai === 2 ? p : z;
        const w = src[mx + sx * (mz + sz * my)];
        if (w !== 0) {
          shapeMatch++;
          if (partner[v] === w) blockMatch++;
        }
      }
    }
  }
  const shape = shapeMatch / solid, blocks = blockMatch / solid;
  return { shape, blocks, shapeSymmetric: shapeMatch === solid, symmetric: blockMatch === solid };
}

export function stats(grid: BlockGrid, options: { symmetry?: boolean } = {}): GridStats {
  const sx = grid.size[0], sy = grid.size[1], sz = grid.size[2];
  const volume = sx * sy * sz;
  const usage = paletteUsage(grid);
  let blockCount = 0;
  const ids = new Set<string>();
  const states = new Set<string>();
  let distinct = 0;
  for (let p = 1; p < grid.palette.length; p++) {
    if (usage[p] === 0) continue;
    blockCount += usage[p];
    const c = canonicalState(grid.palette[p]);
    states.add(c);
    const br = c.indexOf('[');
    ids.add(br < 0 ? c : c.slice(0, br));
    distinct++;
  }
  const bounds = contentBounds(grid);
  let bbox: GridStats['bbox'] = null;
  let com: Vec3 | null = null;
  if (bounds) {
    const o = grid.origin;
    bbox = {
      min: [o[0] + bounds.min[0], o[1] + bounds.min[1], o[2] + bounds.min[2]],
      max: [o[0] + bounds.max[0], o[1] + bounds.max[1], o[2] + bounds.max[2]],
      size: [bounds.max[0] - bounds.min[0] + 1, bounds.max[1] - bounds.min[1] + 1, bounds.max[2] - bounds.min[2] + 1],
    };
    let cx = 0, cy = 0, cz = 0;
    const src = grid.voxels;
    for (let y = bounds.min[1]; y <= bounds.max[1]; y++) {
      let rowY = 0, rowZ = 0;
      let sumX = 0;
      for (let z = bounds.min[2]; z <= bounds.max[2]; z++) {
        let i = bounds.min[0] + sx * (z + sz * y);
        let n = 0, xs = 0;
        for (let x = bounds.min[0]; x <= bounds.max[0]; x++, i++) {
          if (src[i] !== 0) {
            n++;
            xs += x;
          }
        }
        rowY += n;
        rowZ += n * z;
        sumX += xs;
      }
      cx += sumX;
      cy += rowY * y;
      cz += rowZ;
    }
    com = [o[0] + cx / blockCount, o[1] + cy / blockCount, o[2] + cz / blockCount];
  }
  const wantSym = options.symmetry !== false && bounds !== null;
  const symmetry = wantSym
    ? { x: symmetryOf(grid, 'x')!, y: symmetryOf(grid, 'y')!, z: symmetryOf(grid, 'z')! }
    : null;
  return {
    dims: [sx, sy, sz],
    volume,
    blockCount,
    bbox,
    centerOfMass: com,
    symmetry,
    distinctStates: states.size,
    distinctBlocks: ids.size,
    paletteEntries: grid.palette.length,
    paletteHasWaste: grid.palette.length - 1 !== distinct || states.size !== distinct,
    fillRatio: volume > 0 ? blockCount / volume : 0,
  };
}

export interface DiffResult {
  /** positions (in the union of both boxes) where the blockstate differs */
  changed: number;
  /** air in a, block in b */
  added: number;
  /** block in a, air in b */
  removed: number;
  /** block in both, but a different one */
  replaced: number;
  /** block in both, identical */
  same: number;
  /** compared positions (volume of the union box) */
  compared: number;
}

/** Compares two grids by WORLD position (outside a grid counts as air). Blockstates compare by string. */
export function diff(a: BlockGrid, b: BlockGrid): DiffResult {
  const ab = worldBox(a), bb = worldBox(b);
  const res: DiffResult = { changed: 0, added: 0, removed: 0, replaced: 0, same: 0, compared: 0 };
  if (!ab && !bb) return res;
  const boxes = [ab, bb].filter((q): q is { min: Vec3; max: Vec3 } => q !== null);
  const min: Vec3 = [Math.min(...boxes.map((q) => q.min[0])), Math.min(...boxes.map((q) => q.min[1])), Math.min(...boxes.map((q) => q.min[2]))];
  const max: Vec3 = [Math.max(...boxes.map((q) => q.max[0])), Math.max(...boxes.map((q) => q.max[1])), Math.max(...boxes.map((q) => q.max[2]))];
  // map b palette into a's index space (extending it)
  const pb = new PaletteBuilder();
  const amap = new Uint16Array(Math.max(a.palette.length, 1));
  for (let i = 1; i < a.palette.length; i++) amap[i] = pb.intern(a.palette[i]);
  const bmap = new Uint16Array(Math.max(b.palette.length, 1));
  for (let i = 1; i < b.palette.length; i++) bmap[i] = pb.intern(b.palette[i]);
  const av = a.voxels, bv = b.voxels;
  const asx = a.size[0], asz = a.size[2], bsx = b.size[0], bsz = b.size[2];
  const ax0 = a.origin[0], ax1 = ax0 + a.size[0] - 1, bx0 = b.origin[0], bx1 = bx0 + b.size[0] - 1;
  const sizeX = max[0] - min[0] + 1;
  res.compared = sizeX * (max[1] - min[1] + 1) * (max[2] - min[2] + 1);
  for (let y = min[1]; y <= max[1]; y++) {
    const ayIn = ab !== null && y >= ab.min[1] && y <= ab.max[1];
    const byIn = bb !== null && y >= bb.min[1] && y <= bb.max[1];
    for (let z = min[2]; z <= max[2]; z++) {
      const aRow = ayIn && z >= a.origin[2] && z <= ab!.max[2];
      const bRow = byIn && z >= b.origin[2] && z <= bb!.max[2];
      const aBase = aRow ? asx * (z - a.origin[2] + asz * (y - a.origin[1])) - ax0 : 0;
      const bBase = bRow ? bsx * (z - b.origin[2] + bsz * (y - b.origin[1])) - bx0 : 0;
      for (let x = min[0]; x <= max[0]; x++) {
        const va = aRow && x >= ax0 && x <= ax1 ? amap[av[aBase + x]] : 0;
        const vb = bRow && x >= bx0 && x <= bx1 ? bmap[bv[bBase + x]] : 0;
        if (va === vb) {
          if (va !== 0) res.same++;
        } else {
          res.changed++;
          if (va === 0) res.added++;
          else if (vb === 0) res.removed++;
          else res.replaced++;
        }
      }
    }
  }
  return res;
}
