/**
 * Geometric transforms. Every function returns a NEW BlockGrid (fresh voxel array, palette compacted
 * and canonicalised). `origin` is the world position of the min corner: rotations/flips keep it, so
 * the grid box stays anchored at its min corner. Use center() / translate() to move it.
 */

import type { BlockGrid } from '../gen/types.js';
import {
  type Axis,
  type Vec3,
  PaletteBuilder,
  axisIndex,
  checkVolume,
  cloneGrid,
  contentBounds,
  emptyGrid,
  finalize,
} from './grid.js';
import { type Mat, matFlip, matRot, matRotY, matRotX, matRotZ, transformPalette } from './state.js';

// ---------------------------------------------------------------------------------------------
// generic signed-permutation copy
// ---------------------------------------------------------------------------------------------

/** Applies a signed permutation matrix to the voxels (and the blockstates). */
export function applyMatrix(grid: BlockGrid, m: Mat, rotateStates = true): BlockGrid {
  const sx = grid.size[0], sy = grid.size[1], sz = grid.size[2];
  const src = grid.voxels;
  const dsx = Math.abs(m[0]) * sx + Math.abs(m[1]) * sy + Math.abs(m[2]) * sz;
  const dsy = Math.abs(m[3]) * sx + Math.abs(m[4]) * sy + Math.abs(m[5]) * sz;
  const dsz = Math.abs(m[6]) * sx + Math.abs(m[7]) * sy + Math.abs(m[8]) * sz;
  const vol = checkVolume([dsx, dsy, dsz], 'transform result');
  const dst = new Uint16Array(vol);

  const pal = rotateStates ? transformPalette(grid.palette, m) : grid.palette;
  const pb = new PaletteBuilder();
  const remap = new Uint16Array(Math.max(grid.palette.length, 1));
  for (let i = 1; i < pal.length; i++) remap[i] = pb.intern(pal[i]);

  // destination linear strides per destination axis (x fastest, then z, then y)
  const dStride = [1, dsx * dsz, dsx];
  const srcSize = [sx, sy, sz];
  const step = [0, 0, 0];
  let base = 0;
  for (let j = 0; j < 3; j++) {
    for (let i = 0; i < 3; i++) {
      const c = m[i * 3 + j];
      if (c !== 0) {
        step[j] += c * dStride[i];
        if (c < 0) base += dStride[i] * (srcSize[j] - 1);
      }
    }
  }
  const stepX = step[0], stepY = step[1], stepZ = step[2];
  let s = 0;
  for (let y = 0; y < sy; y++) {
    const dy = base + y * stepY;
    for (let z = 0; z < sz; z++) {
      let d = dy + z * stepZ;
      for (let x = 0; x < sx; x++, s++, d += stepX) {
        dst[d] = remap[src[s]];
      }
    }
  }
  return finalize(grid.origin as Vec3, [dsx, dsy, dsz], pb.list, dst);
}

export function rotateY(grid: BlockGrid, quarterTurns: number): BlockGrid {
  return applyMatrix(grid, matRotY(quarterTurns));
}
export function rotateX(grid: BlockGrid, quarterTurns: number): BlockGrid {
  return applyMatrix(grid, matRotX(quarterTurns));
}
export function rotateZ(grid: BlockGrid, quarterTurns: number): BlockGrid {
  return applyMatrix(grid, matRotZ(quarterTurns));
}
export function rotate(grid: BlockGrid, axis: Axis, quarterTurns: number): BlockGrid {
  return applyMatrix(grid, matRot(axis, quarterTurns));
}

/** Mirrors the grid along an axis (x: west<->east, y: up<->down, z: north<->south). */
export function flip(grid: BlockGrid, axis: Axis): BlockGrid {
  return applyMatrix(grid, matFlip(axis));
}

// ---------------------------------------------------------------------------------------------
// symmetrize
// ---------------------------------------------------------------------------------------------

/**
 * Makes the grid mirror-symmetric about its centre plane on `axis` by copying one half over the other.
 * keep 'low' copies the low half (smaller coordinates) onto the high half; 'high' the opposite.
 * The middle layer of an odd size is left alone. Blockstates are mirrored with the blocks.
 */
export function symmetrize(grid: BlockGrid, axis: Axis, keep: 'low' | 'high' = 'low'): BlockGrid {
  const size: Vec3 = [grid.size[0], grid.size[1], grid.size[2]];
  const ai = axisIndex(axis);
  const n = size[ai];
  const pal = transformPalette(grid.palette, matFlip(axis));
  const pb = new PaletteBuilder();
  const keepMap = new Uint16Array(Math.max(grid.palette.length, 1));
  const flipMap = new Uint16Array(Math.max(grid.palette.length, 1));
  for (let i = 1; i < grid.palette.length; i++) {
    keepMap[i] = pb.intern(grid.palette[i]);
    flipMap[i] = pb.intern(pal[i]);
  }
  const src = grid.voxels;
  const dst = new Uint16Array(src.length);
  for (let i = 0; i < src.length; i++) dst[i] = keepMap[src[i]];

  const sx = size[0], sy = size[1], sz = size[2];
  const stride = ai === 0 ? 1 : ai === 1 ? sx * sz : sx;
  const half = n >> 1;
  const lo = keep === 'low' ? n - half : 0; // first destination index along the axis
  const hi = keep === 'low' ? n : half; // exclusive
  // iterate over the two other axes
  const o1 = ai === 0 ? sy : ai === 1 ? sz : sy; // first outer count
  const o2 = ai === 0 ? sz : ai === 1 ? sx : sx; // second outer count
  const s1 = ai === 0 ? sx * sz : ai === 1 ? sx : sx * sz; // stride of the first outer axis
  const s2 = ai === 0 ? sx : ai === 1 ? 1 : 1; // stride of the second outer axis
  for (let a = 0; a < o1; a++) {
    for (let b = 0; b < o2; b++) {
      const base = a * s1 + b * s2;
      for (let p = lo; p < hi; p++) {
        dst[base + p * stride] = flipMap[src[base + (n - 1 - p) * stride]];
      }
    }
  }
  return finalize(grid.origin as Vec3, size, pb.list, dst);
}

/** Alias for symmetrize ("mirror-complete" one half onto the other). */
export const mirrorComplete = symmetrize;

// ---------------------------------------------------------------------------------------------
// translate / center / crop / pad
// ---------------------------------------------------------------------------------------------

/** Moves the grid in world space (changes the origin only). */
export function translate(grid: BlockGrid, dx: number, dy: number, dz: number): BlockGrid {
  const g = cloneGrid(grid);
  g.origin = [grid.origin[0] + dx, grid.origin[1] + dy, grid.origin[2] + dz];
  return g;
}

/**
 * Moves the grid so it is centred on the world origin along the chosen axes (default x and z; y keeps its
 * origin). The centre voxel is size>>1, so odd sizes are exactly centred.
 */
export function center(grid: BlockGrid, axes: string = 'xz'): BlockGrid {
  const g = cloneGrid(grid);
  const o: Vec3 = [grid.origin[0], grid.origin[1], grid.origin[2]];
  if (axes.includes('x')) o[0] = -(grid.size[0] >> 1);
  if (axes.includes('y')) o[1] = -(grid.size[1] >> 1);
  if (axes.includes('z')) o[2] = -(grid.size[2] >> 1);
  g.origin = o;
  return g;
}

/**
 * Re-boxes the grid to the inclusive WORLD box [min, max]: voxels outside are dropped, new space is air.
 */
export function resizeBox(grid: BlockGrid, min: Vec3, max: Vec3): BlockGrid {
  const nsx = Math.max(0, max[0] - min[0] + 1);
  const nsy = Math.max(0, max[1] - min[1] + 1);
  const nsz = Math.max(0, max[2] - min[2] + 1);
  const vol = checkVolume([nsx, nsy, nsz], 'resize result');
  if (vol === 0) return emptyGrid([min[0], min[1], min[2]]);
  const dst = new Uint16Array(vol);
  const sx = grid.size[0], sy = grid.size[1], sz = grid.size[2];
  const ox = grid.origin[0], oy = grid.origin[1], oz = grid.origin[2];
  // overlap in world coords
  const x0 = Math.max(min[0], ox), x1 = Math.min(max[0], ox + sx - 1);
  const y0 = Math.max(min[1], oy), y1 = Math.min(max[1], oy + sy - 1);
  const z0 = Math.max(min[2], oz), z1 = Math.min(max[2], oz + sz - 1);
  if (x0 <= x1 && y0 <= y1 && z0 <= z1) {
    const run = x1 - x0 + 1;
    for (let y = y0; y <= y1; y++) {
      for (let z = z0; z <= z1; z++) {
        const si = x0 - ox + sx * (z - oz + sz * (y - oy));
        const di = x0 - min[0] + nsx * (z - min[2] + nsz * (y - min[1]));
        dst.set(grid.voxels.subarray(si, si + run), di);
      }
    }
  }
  return finalize([min[0], min[1], min[2]], [nsx, nsy, nsz], grid.palette, dst);
}

/** Crops to the inclusive WORLD box [min, max], clipped to the grid (never grows). */
export function crop(grid: BlockGrid, min: Vec3, max: Vec3): BlockGrid {
  const lo: Vec3 = [Math.max(min[0], grid.origin[0]), Math.max(min[1], grid.origin[1]), Math.max(min[2], grid.origin[2])];
  const hi: Vec3 = [
    Math.min(max[0], grid.origin[0] + grid.size[0] - 1),
    Math.min(max[1], grid.origin[1] + grid.size[1] - 1),
    Math.min(max[2], grid.origin[2] + grid.size[2] - 1),
  ];
  return resizeBox(grid, lo, hi);
}

/** Crops to the bounds of the non-air voxels (an all-air grid becomes empty, 0x0x0). */
export function trim(grid: BlockGrid): BlockGrid {
  const b = contentBounds(grid);
  if (!b) return emptyGrid(grid.origin as Vec3);
  const o = grid.origin;
  return resizeBox(grid, [o[0] + b.min[0], o[1] + b.min[1], o[2] + b.min[2]], [o[0] + b.max[0], o[1] + b.max[1], o[2] + b.max[2]]);
}

/**
 * Adds air around the grid. `lo` grows the min side, `hi` the max side (default: same as lo). A single
 * number pads all three axes equally. Negative values shrink.
 */
export function pad(grid: BlockGrid, lo: number | Vec3, hi?: number | Vec3): BlockGrid {
  const l: Vec3 = typeof lo === 'number' ? [lo, lo, lo] : lo;
  const h: Vec3 = hi === undefined ? l : typeof hi === 'number' ? [hi, hi, hi] : hi;
  const o = grid.origin, s = grid.size;
  return resizeBox(
    grid,
    [o[0] - l[0], o[1] - l[1], o[2] - l[2]],
    [o[0] + s[0] - 1 + h[0], o[1] + s[1] - 1 + h[1], o[2] + s[2] - 1 + h[2]],
  );
}

// ---------------------------------------------------------------------------------------------
// scale
// ---------------------------------------------------------------------------------------------

export type ScaleMode = 'majority' | 'nearest';

/**
 * Integer scaling. factor >= 2 enlarges (each voxel becomes factor^3 voxels); factor <= -2 shrinks by
 * |factor| (so -2 halves the size); 0, 1 and -1 copy. A [fx, fy, fz] tuple scales per axis.
 * Shrinking: 'nearest' takes the voxel at the centre of each cell, 'majority' the most frequent value in
 * the cell (air counts, ties favour solid blocks). Partial cells at the max edge use the voxels they have.
 */
export function scale(grid: BlockGrid, factor: number | Vec3, mode: ScaleMode = 'majority'): BlockGrid {
  const f: Vec3 = typeof factor === 'number' ? [factor, factor, factor] : factor;
  const up = [0, 0, 0], down = [1, 1, 1];
  for (let a = 0; a < 3; a++) {
    const v = Math.trunc(f[a]);
    if (v >= 2) up[a] = v;
    else if (v <= -2) down[a] = -v;
    else up[a] = 1;
  }
  for (let a = 0; a < 3; a++) if (up[a] === 0) up[a] = 1;
  const sx = grid.size[0], sy = grid.size[1], sz = grid.size[2];
  const src = grid.voxels;
  // output size
  const osx = Math.ceil((sx * up[0]) / down[0]);
  const osy = Math.ceil((sy * up[1]) / down[1]);
  const osz = Math.ceil((sz * up[2]) / down[2]);
  const vol = checkVolume([osx, osy, osz], 'scaled grid');
  if (vol === 0) return emptyGrid(grid.origin as Vec3);
  const dst = new Uint16Array(vol);

  const anyDown = down[0] > 1 || down[1] > 1 || down[2] > 1;
  if (!anyDown) {
    // pure enlargement (per-axis factors)
    const xmap = new Int32Array(osx);
    for (let x = 0; x < osx; x++) xmap[x] = (x / up[0]) | 0;
    let d = 0;
    for (let y = 0; y < osy; y++) {
      const sy0 = ((y / up[1]) | 0) * sx * sz;
      for (let z = 0; z < osz; z++) {
        const row = sy0 + ((z / up[2]) | 0) * sx;
        for (let x = 0; x < osx; x++) dst[d++] = src[row + xmap[x]];
      }
    }
    return finalize(grid.origin as Vec3, [osx, osy, osz], grid.palette, dst);
  }

  // shrinking (possibly mixed with enlargement on other axes: source cell = [o*down/up ...))
  // cell o along axis a covers source coords [ceil(o*down/up) .. ceil((o+1)*down/up)-1] when down>1,
  // and the single source coordinate floor(o/up) when up>1.
  const P = grid.palette.length;
  const counts = new Uint32Array(Math.max(P, 1));
  const touched = new Uint16Array(down[0] * down[1] * down[2] + 1);
  const lo = [new Int32Array(osx), new Int32Array(osy), new Int32Array(osz)];
  const hi = [new Int32Array(osx), new Int32Array(osy), new Int32Array(osz)];
  const osz3 = [osx, osy, osz];
  const sz3 = [sx, sy, sz];
  for (let a = 0; a < 3; a++) {
    for (let o = 0; o < osz3[a]; o++) {
      if (down[a] > 1) {
        const l = Math.floor((o * down[a]) / up[a]);
        let h = Math.floor(((o + 1) * down[a]) / up[a]) - 1;
        if (h < l) h = l;
        lo[a][o] = Math.min(l, sz3[a] - 1);
        hi[a][o] = Math.min(h, sz3[a] - 1);
      } else {
        const v = Math.min(Math.floor(o / up[a]), sz3[a] - 1);
        lo[a][o] = v;
        hi[a][o] = v;
      }
    }
  }
  let d = 0;
  for (let y = 0; y < osy; y++) {
    const y0 = lo[1][y], y1 = hi[1][y];
    for (let z = 0; z < osz; z++) {
      const z0 = lo[2][z], z1 = hi[2][z];
      for (let x = 0; x < osx; x++, d++) {
        const x0 = lo[0][x], x1 = hi[0][x];
        if (mode === 'nearest') {
          const cx = (x0 + x1) >> 1, cy = (y0 + y1) >> 1, cz = (z0 + z1) >> 1;
          dst[d] = src[cx + sx * (cz + sz * cy)];
          continue;
        }
        if (x0 === x1 && y0 === y1 && z0 === z1) {
          dst[d] = src[x0 + sx * (z0 + sz * y0)];
          continue;
        }
        let nt = 0;
        for (let yy = y0; yy <= y1; yy++) {
          for (let zz = z0; zz <= z1; zz++) {
            let si = x0 + sx * (zz + sz * yy);
            for (let xx = x0; xx <= x1; xx++, si++) {
              const v = src[si];
              if (counts[v]++ === 0) touched[nt++] = v;
            }
          }
        }
        let best = 0, bestN = -1;
        for (let t = 0; t < nt; t++) {
          const v = touched[t];
          const c = counts[v];
          // higher count wins; on a tie prefer the non-air value
          if (c > bestN || (c === bestN && best === 0 && v !== 0)) {
            best = v;
            bestN = c;
          }
          counts[v] = 0;
        }
        dst[d] = best;
      }
    }
  }
  return finalize(grid.origin as Vec3, [osx, osy, osz], grid.palette, dst);
}
