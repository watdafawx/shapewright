/**
 * Combining schematics: boolean merge, linear array / stack, radial array.
 */

import type { BlockGrid } from '../gen/types.js';
import {
  type Axis,
  type Vec3,
  PaletteBuilder,
  axisIndex,
  checkVolume,
  emptyGrid,
  finalize,
  worldBox,
} from './grid.js';
import { matRot, transformPalette } from './state.js';

export type MergeMode = 'overlay' | 'underlay' | 'union-keep-a' | 'subtract' | 'intersect' | 'xor';

export interface MergeOptions {
  /** intersect only: which block survives where both are solid (default 'a') */
  keep?: 'a' | 'b';
}

/**
 * Combines two schematics in world space. `b` is shifted by `offset` first (b voxel at local p sits at
 * b.origin + offset + p). Truth table, A = a solid, B = b solid:
 *
 *   overlay       union box;  B ? b : a            (b on top; b's air shows a)
 *   underlay      union box;  A ? a : b            (b only fills the air of a)
 *   union-keep-a  union box;  A ? a : b            (same result as underlay, kept as its own name)
 *   subtract      a's box;    A && !B ? a : air
 *   intersect     overlap box; A && B ? (a | b) : air   (options.keep, default a)
 *   xor           union box;  A != B ? (A ? a : b) : air
 */
export function merge(a: BlockGrid, b: BlockGrid, offset: Vec3 = [0, 0, 0], mode: MergeMode = 'overlay', options: MergeOptions = {}): BlockGrid {
  const aBox = worldBox(a);
  const bBoxRaw = worldBox(b);
  const bo: Vec3 = [b.origin[0] + offset[0], b.origin[1] + offset[1], b.origin[2] + offset[2]];
  const bBox = bBoxRaw
    ? { min: bo, max: [bo[0] + b.size[0] - 1, bo[1] + b.size[1] - 1, bo[2] + b.size[2] - 1] as Vec3 }
    : null;

  let min: Vec3, max: Vec3;
  if (mode === 'subtract') {
    if (!aBox) return emptyGrid(a.origin as Vec3);
    min = aBox.min;
    max = aBox.max;
  } else if (mode === 'intersect') {
    if (!aBox || !bBox) return emptyGrid(a.origin as Vec3);
    min = [Math.max(aBox.min[0], bBox.min[0]), Math.max(aBox.min[1], bBox.min[1]), Math.max(aBox.min[2], bBox.min[2])];
    max = [Math.min(aBox.max[0], bBox.max[0]), Math.min(aBox.max[1], bBox.max[1]), Math.min(aBox.max[2], bBox.max[2])];
    if (min[0] > max[0] || min[1] > max[1] || min[2] > max[2]) return emptyGrid(min);
  } else {
    if (!aBox && !bBox) return emptyGrid(a.origin as Vec3);
    const bx = [aBox, bBox].filter((q): q is { min: Vec3; max: Vec3 } => q !== null);
    min = [Math.min(...bx.map((q) => q.min[0])), Math.min(...bx.map((q) => q.min[1])), Math.min(...bx.map((q) => q.min[2]))];
    max = [Math.max(...bx.map((q) => q.max[0])), Math.max(...bx.map((q) => q.max[1])), Math.max(...bx.map((q) => q.max[2]))];
  }
  const sx = max[0] - min[0] + 1, sy = max[1] - min[1] + 1, sz = max[2] - min[2] + 1;
  const dst = new Uint16Array(checkVolume([sx, sy, sz], 'merge result'));

  const pb = new PaletteBuilder();
  const amap = new Uint16Array(Math.max(a.palette.length, 1));
  for (let i = 1; i < a.palette.length; i++) amap[i] = pb.intern(a.palette[i]);
  const bmap = new Uint16Array(Math.max(b.palette.length, 1));
  for (let i = 1; i < b.palette.length; i++) bmap[i] = pb.intern(b.palette[i]);

  const av = a.voxels, bv = b.voxels;
  const asx = a.size[0], asz = a.size[2];
  const bsx = b.size[0], bsz = b.size[2];

  if (mode === 'intersect') {
    const keepB = options.keep === 'b';
    for (let y = 0; y < sy; y++) {
      for (let z = 0; z < sz; z++) {
        const wy = min[1] + y, wz = min[2] + z;
        let ai = min[0] - a.origin[0] + asx * (wz - a.origin[2] + asz * (wy - a.origin[1]));
        let bi = min[0] - bo[0] + bsx * (wz - bo[2] + bsz * (wy - bo[1]));
        let d = sx * (z + sz * y);
        for (let x = 0; x < sx; x++, ai++, bi++, d++) {
          const va = av[ai];
          if (va !== 0) {
            const vb = bv[bi];
            if (vb !== 0) dst[d] = keepB ? bmap[vb] : amap[va];
          }
        }
      }
    }
    return finalize(min, [sx, sy, sz], pb.list, dst);
  }

  // copy a
  if (aBox) {
    for (let y = 0; y < a.size[1]; y++) {
      for (let z = 0; z < a.size[2]; z++) {
        let s = asx * (z + asz * y);
        let d = a.origin[0] - min[0] + sx * (a.origin[2] + z - min[2] + sz * (a.origin[1] + y - min[1]));
        for (let x = 0; x < asx; x++, s++, d++) dst[d] = amap[av[s]];
      }
    }
  }
  // apply b over its overlap with the result box
  if (bBox) {
    const x0 = Math.max(min[0], bBox.min[0]), x1 = Math.min(max[0], bBox.max[0]);
    const y0 = Math.max(min[1], bBox.min[1]), y1 = Math.min(max[1], bBox.max[1]);
    const z0 = Math.max(min[2], bBox.min[2]), z1 = Math.min(max[2], bBox.max[2]);
    for (let wy = y0; wy <= y1; wy++) {
      for (let wz = z0; wz <= z1; wz++) {
        let s = x0 - bo[0] + bsx * (wz - bo[2] + bsz * (wy - bo[1]));
        let d = x0 - min[0] + sx * (wz - min[2] + sz * (wy - min[1]));
        const n = x1 - x0 + 1;
        switch (mode) {
          case 'overlay':
            for (let k = 0; k < n; k++, s++, d++) {
              const v = bv[s];
              if (v !== 0) dst[d] = bmap[v];
            }
            break;
          case 'underlay':
          case 'union-keep-a':
            for (let k = 0; k < n; k++, s++, d++) {
              const v = bv[s];
              if (v !== 0 && dst[d] === 0) dst[d] = bmap[v];
            }
            break;
          case 'subtract':
            for (let k = 0; k < n; k++, s++, d++) if (bv[s] !== 0) dst[d] = 0;
            break;
          case 'xor':
            for (let k = 0; k < n; k++, s++, d++) {
              const v = bv[s];
              if (v !== 0) dst[d] = dst[d] !== 0 ? 0 : bmap[v];
            }
            break;
        }
      }
    }
  }
  return finalize(min, [sx, sy, sz], pb.list, dst);
}

// ---------------------------------------------------------------------------------------------
// linear array
// ---------------------------------------------------------------------------------------------

export interface ArrayOptions {
  nx?: number;
  ny?: number;
  nz?: number;
  /** blocks of air between copies; negative values overlap (later copies only fill air) */
  gapX?: number;
  gapY?: number;
  gapZ?: number;
}

/** Repeats the grid nx * ny * nz times with gaps. The origin stays at the first copy. */
export function arrayRepeat(grid: BlockGrid, options: ArrayOptions = {}): BlockGrid {
  const nx = Math.max(1, Math.trunc(options.nx ?? 1));
  const ny = Math.max(1, Math.trunc(options.ny ?? 1));
  const nz = Math.max(1, Math.trunc(options.nz ?? 1));
  const gx = Math.trunc(options.gapX ?? 0), gy = Math.trunc(options.gapY ?? 0), gz = Math.trunc(options.gapZ ?? 0);
  const sx = grid.size[0], sy = grid.size[1], sz = grid.size[2];
  if (sx * sy * sz === 0) return emptyGrid(grid.origin as Vec3);
  const px = sx + gx, py = sy + gy, pz = sz + gz;
  if (px < 1 || py < 1 || pz < 1) throw new Error('gap cannot be smaller than minus the grid size');
  const osx = px * (nx - 1) + sx, osy = py * (ny - 1) + sy, osz = pz * (nz - 1) + sz;
  const dst = new Uint16Array(checkVolume([osx, osy, osz], 'array result'));
  const src = grid.voxels;
  const overlap = gx < 0 || gy < 0 || gz < 0;
  for (let iy = 0; iy < ny; iy++) {
    for (let iz = 0; iz < nz; iz++) {
      for (let ix = 0; ix < nx; ix++) {
        const bx = ix * px, by = iy * py, bz = iz * pz;
        for (let y = 0; y < sy; y++) {
          for (let z = 0; z < sz; z++) {
            const si = sx * (z + sz * y);
            const di = bx + osx * (bz + z + osz * (by + y));
            if (!overlap) {
              dst.set(src.subarray(si, si + sx), di);
            } else {
              for (let x = 0; x < sx; x++) {
                const v = src[si + x];
                if (v !== 0 && dst[di + x] === 0) dst[di + x] = v;
              }
            }
          }
        }
      }
    }
  }
  return finalize(grid.origin as Vec3, [osx, osy, osz], grid.palette, dst);
}

/** Alias of arrayRepeat. */
export const stack = arrayRepeat;

// ---------------------------------------------------------------------------------------------
// radial array
// ---------------------------------------------------------------------------------------------

export interface RadialOptions {
  /** number of copies spread over 360 degrees (>= 1) */
  count: number;
  /** rotation axis (default 'y') */
  axis?: Axis;
  /**
   * Pivot in the two plane coordinates of the axis, in LOCAL voxel units of the grid (may lie outside the
   * grid): axis y -> [x, z], axis x -> [z, y], axis z -> [y, x]. Default: the centre of the grid.
   */
  pivot?: [number, number];
  /** angle of the first copy in degrees (default 0) */
  startAngle?: number;
  /** rotate blockstates by the nearest quarter turn of each copy (default true) */
  rotateStates?: boolean;
}

/**
 * Copies the grid `count` times around an axis. Voxels are sampled nearest-neighbour (no holes). For
 * angles that are multiples of 90 degrees the result is exact. The returned box is the bounds of all
 * copies; its origin is placed so local pivot coordinates stay consistent with the input world origin.
 * Overlap: the first copy that has a block at a position wins.
 */
export function radialArray(grid: BlockGrid, options: RadialOptions): BlockGrid {
  const count = Math.max(1, Math.trunc(options.count));
  const axis: Axis = options.axis ?? 'y';
  const wi = axisIndex(axis);
  const ui = axis === 'y' ? 0 : axis === 'x' ? 2 : 1;
  const vi = axis === 'y' ? 2 : axis === 'x' ? 1 : 0;
  const size = [grid.size[0], grid.size[1], grid.size[2]];
  if (size[0] * size[1] * size[2] === 0) return emptyGrid(grid.origin as Vec3);
  const su = size[ui], sv = size[vi], sw = size[wi];
  const pu = options.pivot ? options.pivot[0] : (su - 1) / 2;
  const pv = options.pivot ? options.pivot[1] : (sv - 1) / 2;
  const start = ((options.startAngle ?? 0) * Math.PI) / 180;
  const rotateStates = options.rotateStates !== false;

  // per-copy angles and bounding boxes (pivot space)
  const angles = new Float64Array(count);
  const bu0 = new Int32Array(count), bu1 = new Int32Array(count), bv0 = new Int32Array(count), bv1 = new Int32Array(count);
  let minU = Infinity, maxU = -Infinity, minV = Infinity, maxV = -Infinity;
  const corners = [
    [0, 0],
    [su - 1, 0],
    [0, sv - 1],
    [su - 1, sv - 1],
  ];
  const EPS = 1e-6;
  for (let k = 0; k < count; k++) {
    const th = start + (2 * Math.PI * k) / count;
    angles[k] = th;
    const c = Math.cos(th), s = Math.sin(th);
    let lu = Infinity, hu = -Infinity, lv = Infinity, hv = -Infinity;
    for (const [cu, cv] of corners) {
      const ru = cu - pu, rv = cv - pv;
      const u = ru * c - rv * s + pu;
      const v = ru * s + rv * c + pv;
      if (u < lu) lu = u;
      if (u > hu) hu = u;
      if (v < lv) lv = v;
      if (v > hv) hv = v;
    }
    bu0[k] = Math.floor(lu + EPS);
    bu1[k] = Math.ceil(hu - EPS);
    bv0[k] = Math.floor(lv + EPS);
    bv1[k] = Math.ceil(hv - EPS);
    if (bu0[k] < minU) minU = bu0[k];
    if (bu1[k] > maxU) maxU = bu1[k];
    if (bv0[k] < minV) minV = bv0[k];
    if (bv1[k] > maxV) maxV = bv1[k];
  }
  const du = maxU - minU + 1, dv = maxV - minV + 1;
  const dsize = [0, 0, 0];
  dsize[ui] = du;
  dsize[vi] = dv;
  dsize[wi] = sw;
  const dst = new Uint16Array(checkVolume(dsize, 'radial array result'));
  const sS = [1, size[0] * size[2], size[0]];
  const sD = [1, dsize[0] * dsize[2], dsize[0]];

  const pb = new PaletteBuilder();
  const mapCache = new Map<number, Uint16Array>();
  const mapFor = (quarter: number): Uint16Array => {
    let m = mapCache.get(quarter);
    if (!m) {
      const pal = rotateStates && quarter !== 0 ? transformPalette(grid.palette, matRot(axis, quarter)) : grid.palette;
      m = new Uint16Array(Math.max(grid.palette.length, 1));
      for (let i = 1; i < pal.length; i++) m[i] = pb.intern(pal[i]);
      mapCache.set(quarter, m);
    }
    return m;
  };

  const src = grid.voxels;
  for (let k = 0; k < count; k++) {
    const th = angles[k];
    const c = Math.cos(th), s = Math.sin(th);
    const quarter = (((Math.round(th / (Math.PI / 2)) % 4) + 4) % 4);
    const map = mapFor(quarter);
    for (let V = bv0[k]; V <= bv1[k]; V++) {
      for (let U = bu0[k]; U <= bu1[k]; U++) {
        const ru = U - pu, rv = V - pv;
        // inverse rotation
        const fu = ru * c + rv * s + pu;
        const fv = -ru * s + rv * c + pv;
        const iu = Math.round(fu), iv = Math.round(fv);
        if (iu < 0 || iv < 0 || iu >= su || iv >= sv) continue;
        let si = iu * sS[ui] + iv * sS[vi];
        let di = (U - minU) * sD[ui] + (V - minV) * sD[vi];
        const ss = sS[wi], ds = sD[wi];
        for (let w = 0; w < sw; w++, si += ss, di += ds) {
          const v = src[si];
          if (v !== 0 && dst[di] === 0) dst[di] = map[v];
        }
      }
    }
  }
  const origin: Vec3 = [grid.origin[0], grid.origin[1], grid.origin[2]];
  origin[ui] += minU;
  origin[vi] += minV;
  return finalize(origin, dsize as Vec3, pb.list, dst);
}
