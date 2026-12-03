// Pure voxel ray casting (Amanatides & Woo DDA) over the padded id grid of a MeshData. No three, no DOM.

import type { MeshData, Vec3 } from './mesh';

export interface VoxelHit {
  /** world coordinates of the voxel */
  x: number; y: number; z: number;
  /** face normal of the face the ray entered through (axis-aligned unit vector) */
  nx: number; ny: number; nz: number;
  /** raw id from the grid: label + 2 for cell meshes, palette index for block grids */
  id: number;
  /** ray parameter of the hit (distance if the direction is normalized) */
  t: number;
}

/** Inclusive visible range per axis in world voxel coordinates (slice view). Missing = unbounded. */
export interface VoxelRange {
  min: Vec3;
  max: Vec3;
}

/**
 * Cast a ray (world space) against the voxels in `mesh`. Returns the first visible voxel or null.
 * `range` skips voxels outside the slice (so picking matches what is drawn).
 */
export function raycastVoxels(
  mesh: Pick<MeshData, 'ids' | 'dims' | 'origin'>,
  ox: number, oy: number, oz: number,
  dx: number, dy: number, dz: number,
  range?: VoxelRange | null,
  maxT = Infinity,
): VoxelHit | null {
  const [W, H, D] = mesh.dims;
  if (W === 0) return null;
  const ids = mesh.ids;
  const stY = W * D, stZ = W;
  // ray in grid coordinates
  const px0 = ox - mesh.origin[0], py0 = oy - mesh.origin[1], pz0 = oz - mesh.origin[2];

  // clip against the interior box [1, dim-1]
  let tMin = 0, tMax = maxT;
  let entryAxis = -1;
  const lo = [1, 1, 1], hi = [W - 1, H - 1, D - 1];
  const p = [px0, py0, pz0], d = [dx, dy, dz];
  for (let a = 0; a < 3; a++) {
    if (d[a] === 0) {
      if (p[a] < lo[a] || p[a] >= hi[a]) return null;
      continue;
    }
    let t1 = (lo[a] - p[a]) / d[a], t2 = (hi[a] - p[a]) / d[a];
    if (t1 > t2) { const tmp = t1; t1 = t2; t2 = tmp; }
    if (t1 > tMin) { tMin = t1; entryAxis = a; }
    if (t2 < tMax) tMax = t2;
    if (tMin > tMax) return null;
  }

  // start slightly inside the box
  const tStart = tMin + 1e-6;
  const sx = px0 + d[0] * tStart, sy = py0 + d[1] * tStart, sz = pz0 + d[2] * tStart;
  let cx = clampI(Math.floor(sx), 1, W - 2), cy = clampI(Math.floor(sy), 1, H - 2), cz = clampI(Math.floor(sz), 1, D - 2);
  const stepX = d[0] > 0 ? 1 : -1, stepY = d[1] > 0 ? 1 : -1, stepZ = d[2] > 0 ? 1 : -1;
  const tDx = d[0] === 0 ? Infinity : Math.abs(1 / d[0]);
  const tDy = d[1] === 0 ? Infinity : Math.abs(1 / d[1]);
  const tDz = d[2] === 0 ? Infinity : Math.abs(1 / d[2]);
  let tMx = d[0] === 0 ? Infinity : tStart + ((stepX > 0 ? cx + 1 : cx) - sx) / d[0];
  let tMy = d[1] === 0 ? Infinity : tStart + ((stepY > 0 ? cy + 1 : cy) - sy) / d[1];
  let tMz = d[2] === 0 ? Infinity : tStart + ((stepZ > 0 ? cz + 1 : cz) - sz) / d[2];

  let nx = 0, ny = 0, nz = 0;
  if (entryAxis === 0) nx = -stepX; else if (entryAxis === 1) ny = -stepY; else if (entryAxis === 2) nz = -stepZ;
  let t = tStart;

  const ox0 = mesh.origin[0], oy0 = mesh.origin[1], oz0 = mesh.origin[2];
  const limit = Math.min(tMax, maxT);
  for (let guard = W + H + D + 8; guard > 0; guard--) {
    if (t > limit) return null;
    const id = ids[cx + stZ * cz + stY * cy];
    if (id !== 0) {
      const wx = cx + ox0, wy = cy + oy0, wz = cz + oz0;
      if (!range || (wx >= range.min[0] && wx <= range.max[0] && wy >= range.min[1] && wy <= range.max[1]
        && wz >= range.min[2] && wz <= range.max[2])) {
        return { x: wx, y: wy, z: wz, nx, ny, nz, id, t };
      }
    }
    // advance to the next voxel along the smallest tMax
    if (tMx < tMy && tMx < tMz) {
      cx += stepX; t = tMx; tMx += tDx; nx = -stepX; ny = 0; nz = 0;
      if (cx < 1 || cx > W - 2) return null;
    } else if (tMy < tMz) {
      cy += stepY; t = tMy; tMy += tDy; nx = 0; ny = -stepY; nz = 0;
      if (cy < 1 || cy > H - 2) return null;
    } else {
      cz += stepZ; t = tMz; tMz += tDz; nx = 0; ny = 0; nz = -stepZ;
      if (cz < 1 || cz > D - 2) return null;
    }
  }
  return null;
}

function clampI(v: number, lo: number, hi: number): number {
  return v < lo ? lo : v > hi ? hi : v;
}
