/**
 * High-performance palette application: GenResult + BlockPalette -> BlockGrid.
 *
 * Matches PaletteSystem.java / ShapePreview.java block assignment rules while operating
 * purely on typed arrays (no per-block objects). Targets tens of ms for 1M cells.
 */

import type { BlockGrid, GenResult } from '../gen/types.js';
import { clampBand, expandPalette, type BlockPalette } from './palette.js';
import { floorDiv, floorMod, latticeHash, mixFloorMod, valueNoise } from './pattern.js';

export interface ApplyPaletteOptions {
  /** Fallback block if palette has no entries (default: "minecraft:stone"). */
  fallbackBlock?: string;
  /** Optional per-part block overrides indexed by GenResult.labels[i] >= 0 (matches ShapePreview). */
  partBlocks?: readonly string[];
  /** Pattern origin [ox, oy, oz] (default [0, 0, 0], matching ShapePreview; pass 'first' to match PaletteSystem.firstPos). */
  origin?: readonly [number, number, number] | 'first';
}

const TWO_POW_32 = 4294967296;
const MAX_LATTICE_CACHE = 2_000_000;

/**
 * Apply a BlockPalette to generated cells, returning a dense BlockGrid ready to render or export.
 */
export function applyPalette(
  res: GenResult,
  palette: BlockPalette,
  seed = 0,
  options?: ApplyPaletteOptions
): BlockGrid {
  const cells = res.cells;
  const len = cells.length;
  const cellCount = (len / 3) | 0;

  if (cellCount === 0) {
    return {
      origin: [0, 0, 0],
      size: [0, 0, 0],
      palette: ['minecraft:air'],
      voxels: new Uint16Array(0),
    };
  }

  // Pass 1: tight bounding box scan
  let minX = cells[0];
  let minY = cells[1];
  let minZ = cells[2];
  let maxX = minX;
  let maxY = minY;
  let maxZ = minZ;

  for (let i = 3; i < len; i += 3) {
    const x = cells[i];
    const y = cells[i + 1];
    const z = cells[i + 2];
    if (x < minX) minX = x;
    else if (x > maxX) maxX = x;
    if (y < minY) minY = y;
    else if (y > maxY) maxY = y;
    if (z < minZ) minZ = z;
    else if (z > maxZ) maxZ = z;
  }

  const sx = maxX - minX + 1;
  const sy = maxY - minY + 1;
  const sz = maxZ - minZ + 1;
  const voxels = new Uint16Array(sx * sy * sz);

  // Build deduplicated BlockGrid palette (index 0 = minecraft:air)
  const gridPalette: string[] = ['minecraft:air'];
  const blockToIdx = new Map<string, number>();
  blockToIdx.set('minecraft:air', 0);

  const internBlock = (blockId: string): number => {
    let idx = blockToIdx.get(blockId);
    if (idx === undefined) {
      idx = gridPalette.length;
      gridPalette.push(blockId);
      blockToIdx.set(blockId, idx);
    }
    return idx;
  };

  let expanded = expandPalette(palette);
  if (expanded.length === 0) {
    expanded = [options?.fallbackBlock ?? 'minecraft:stone'];
  }

  const slotCount = expanded.length;
  const slotToGrid = new Uint16Array(slotCount);
  for (let i = 0; i < slotCount; i++) {
    slotToGrid[i] = internBlock(expanded[i]);
  }

  // Optional per-part block overrides
  let partToGrid: Uint16Array | null = null;
  const labels = res.labels;
  const partBlocks = options?.partBlocks;
  if (partBlocks && partBlocks.length > 0 && labels && labels.length >= cellCount) {
    let anyPartOverride = false;
    const arr = new Uint16Array(partBlocks.length);
    for (let i = 0; i < partBlocks.length; i++) {
      const pb = partBlocks[i];
      if (pb && pb.length > 0) {
        arr[i] = internBlock(pb);
        anyPartOverride = true;
      }
    }
    if (anyPartOverride) partToGrid = arr;
  }

  // Pattern origin
  let ox = 0;
  let oy = 0;
  let oz = 0;
  if (options?.origin === 'first') {
    ox = cells[0];
    oy = cells[1];
    oz = cells[2];
  } else if (options?.origin) {
    ox = options.origin[0] | 0;
    oy = options.origin[1] | 0;
    oz = options.origin[2] | 0;
  }

  const band = clampBand(palette.band);
  const pattern = palette.pattern;
  const minDy = minY - oy;
  const maxDy = maxY - oy;
  const seedLo = seed >>> 0;
  const seedHi = Math.floor(seed / TWO_POW_32) >>> 0;
  const hasPartOverrides = partToGrid !== null;
  const partLen = partToGrid ? partToGrid.length : 0;

  // Fast path: single-block palette
  if (slotCount === 1) {
    const fixedIdx = slotToGrid[0];
    if (!hasPartOverrides) {
      for (let i = 0; i < len; i += 3) {
        voxels[(cells[i] - minX) + sx * ((cells[i + 2] - minZ) + sz * (cells[i + 1] - minY))] = fixedIdx;
      }
    } else {
      for (let c = 0, i = 0; c < cellCount; c++, i += 3) {
        const lbl = labels[c];
        const pIdx = lbl >= 0 && lbl < partLen ? partToGrid![lbl] : 0;
        voxels[(cells[i] - minX) + sx * ((cells[i + 2] - minZ) + sz * (cells[i + 1] - minY))] =
          pIdx !== 0 ? pIdx : fixedIdx;
      }
    }
    return { origin: [minX, minY, minZ], size: [sx, sy, sz], palette: gridPalette, voxels };
  }

  // Specialized inner loops per pattern (zero allocations, minimal branches)
  switch (pattern) {
    case 'RANDOM': {
      for (let c = 0, i = 0; c < cellCount; c++, i += 3) {
        const x = cells[i];
        const y = cells[i + 1];
        const z = cells[i + 2];
        const vIdx = (x - minX) + sx * ((z - minZ) + sz * (y - minY));
        if (hasPartOverrides) {
          const lbl = labels[c];
          if (lbl >= 0 && lbl < partLen) {
            const pIdx = partToGrid![lbl];
            if (pIdx !== 0) {
              voxels[vIdx] = pIdx;
              continue;
            }
          }
        }
        const x26 = x & 0x3ffffff;
        const z26 = z & 0x3ffffff;
        const hi = (((x26 << 6) | (z26 >>> 20)) ^ seedHi) >>> 0;
        const lo = ((((z26 & 0xfffff) << 12) | (y & 0xfff)) ^ seedLo) >>> 0;
        voxels[vIdx] = slotToGrid[mixFloorMod(hi, lo, slotCount)];
      }
      break;
    }

    case 'CHECKER': {
      for (let c = 0, i = 0; c < cellCount; c++, i += 3) {
        const x = cells[i];
        const y = cells[i + 1];
        const z = cells[i + 2];
        const vIdx = (x - minX) + sx * ((z - minZ) + sz * (y - minY));
        if (hasPartOverrides) {
          const lbl = labels[c];
          if (lbl >= 0 && lbl < partLen) {
            const pIdx = partToGrid![lbl];
            if (pIdx !== 0) {
              voxels[vIdx] = pIdx;
              continue;
            }
          }
        }
        const s = floorDiv(x - ox, band) + floorDiv(y - oy, band) + floorDiv(z - oz, band);
        voxels[vIdx] = slotToGrid[floorMod(s, slotCount)];
      }
      break;
    }

    case 'LAYERS': {
      for (let c = 0, i = 0; c < cellCount; c++, i += 3) {
        const x = cells[i];
        const y = cells[i + 1];
        const z = cells[i + 2];
        const vIdx = (x - minX) + sx * ((z - minZ) + sz * (y - minY));
        if (hasPartOverrides) {
          const lbl = labels[c];
          if (lbl >= 0 && lbl < partLen) {
            const pIdx = partToGrid![lbl];
            if (pIdx !== 0) {
              voxels[vIdx] = pIdx;
              continue;
            }
          }
        }
        voxels[vIdx] = slotToGrid[floorMod(floorDiv(y - oy, band), slotCount)];
      }
      break;
    }

    case 'GRADIENT': {
      const height = maxDy - minDy + 1;
      const denom = height < 1 ? 1 : height;
      const maxSlot = slotCount - 1;
      for (let c = 0, i = 0; c < cellCount; c++, i += 3) {
        const x = cells[i];
        const y = cells[i + 1];
        const z = cells[i + 2];
        const vIdx = (x - minX) + sx * ((z - minZ) + sz * (y - minY));
        if (hasPartOverrides) {
          const lbl = labels[c];
          if (lbl >= 0 && lbl < partLen) {
            const pIdx = partToGrid![lbl];
            if (pIdx !== 0) {
              voxels[vIdx] = pIdx;
              continue;
            }
          }
        }
        const idx = Math.trunc(((y - oy - minDy) * slotCount) / denom);
        voxels[vIdx] = slotToGrid[idx > maxSlot ? maxSlot : idx < 0 ? 0 : idx];
      }
      break;
    }

    case 'RINGS': {
      const invBand = 1 / band;
      for (let c = 0, i = 0; c < cellCount; c++, i += 3) {
        const x = cells[i];
        const y = cells[i + 1];
        const z = cells[i + 2];
        const vIdx = (x - minX) + sx * ((z - minZ) + sz * (y - minY));
        if (hasPartOverrides) {
          const lbl = labels[c];
          if (lbl >= 0 && lbl < partLen) {
            const pIdx = partToGrid![lbl];
            if (pIdx !== 0) {
              voxels[vIdx] = pIdx;
              continue;
            }
          }
        }
        const ring = Math.floor(Math.hypot(x - ox, z - oz) * invBand);
        voxels[vIdx] = slotToGrid[floorMod(ring, slotCount)];
      }
      break;
    }

    case 'NOISE':
    case 'NOISY_GRADIENT': {
      const isNoisyGrad = pattern === 'NOISY_GRADIENT';
      const scale = isNoisyGrad ? band * 2.0 : band * 3.0;
      const invScale = 1 / scale;
      const maxSlot = slotCount - 1;
      const gradDenom = maxDy - minDy + 1 < 1 ? 1 : maxDy - minDy + 1;

      // Precompute lattice corner hashes when lattice fits comfortably in memory
      const lx0 = Math.floor((minX - ox) * invScale);
      const ly0 = Math.floor((minY - oy) * invScale);
      const lz0 = Math.floor((minZ - oz) * invScale);
      const lx1 = Math.floor((maxX - ox) * invScale) + 1;
      const ly1 = Math.floor((maxY - oy) * invScale) + 1;
      const lz1 = Math.floor((maxZ - oz) * invScale) + 1;
      const lsx = lx1 - lx0 + 1;
      const lsy = ly1 - ly0 + 1;
      const lsz = lz1 - lz0 + 1;
      const latticeTotal = lsx * lsy * lsz;

      if (latticeTotal > 0 && latticeTotal <= MAX_LATTICE_CACHE) {
        const lattice = new Float64Array(latticeTotal);
        let p = 0;
        for (let cz = lz0; cz <= lz1; cz++) {
          for (let cy = ly0; cy <= ly1; cy++) {
            for (let cx = lx0; cx <= lx1; cx++) {
              lattice[p++] = latticeHash(cx, cy, cz, seedHi, seedLo);
            }
          }
        }
        const strideY = lsx;
        const strideZ = lsx * lsy;

        for (let c = 0, i = 0; c < cellCount; c++, i += 3) {
          const x = cells[i];
          const y = cells[i + 1];
          const z = cells[i + 2];
          const vIdx = (x - minX) + sx * ((z - minZ) + sz * (y - minY));
          if (hasPartOverrides) {
            const lbl = labels[c];
            if (lbl >= 0 && lbl < partLen) {
              const pIdx = partToGrid![lbl];
              if (pIdx !== 0) {
                voxels[vIdx] = pIdx;
                continue;
              }
            }
          }
          const dx = x - ox;
          const dy = y - oy;
          const dz = z - oz;
          const fx = dx / scale;
          const fy = dy / scale;
          const fz = dz / scale;
          const ix = Math.floor(fx);
          const iy = Math.floor(fy);
          const iz = Math.floor(fz);
          const rx = fx - ix;
          const ry = fy - iy;
          const rz = fz - iz;
          const tx = rx * rx * (3 - 2 * rx);
          const ty = ry * ry * (3 - 2 * ry);
          const tz = rz * rz * (3 - 2 * rz);
          const otx = 1 - tx;
          const oty = 1 - ty;
          const otz = 1 - tz;

          const base = (ix - lx0) + strideY * (iy - ly0) + strideZ * (iz - lz0);
          let nv =
            otx * oty * otz * lattice[base] +
            tx * oty * otz * lattice[base + 1] +
            otx * ty * otz * lattice[base + strideY] +
            tx * ty * otz * lattice[base + strideY + 1] +
            otx * oty * tz * lattice[base + strideZ] +
            tx * oty * tz * lattice[base + strideZ + 1] +
            otx * ty * tz * lattice[base + strideZ + strideY] +
            tx * ty * tz * lattice[base + strideZ + strideY + 1];
          if (nv > 0.999999) nv = 0.999999;

          let slot: number;
          if (isNoisyGrad) {
            const height = (dy - minDy + 0.5) / gradDenom;
            const wobble = (nv - 0.5) * 0.35;
            slot = Math.floor((height + wobble) * slotCount);
            if (slot < 0) slot = 0;
            else if (slot > maxSlot) slot = maxSlot;
          } else {
            slot = Math.trunc(nv * slotCount);
            if (slot > maxSlot) slot = maxSlot;
          }
          voxels[vIdx] = slotToGrid[slot];
        }
      } else {
        // Sparse / enormous bounding box fallback: direct valueNoise
        for (let c = 0, i = 0; c < cellCount; c++, i += 3) {
          const x = cells[i];
          const y = cells[i + 1];
          const z = cells[i + 2];
          const vIdx = (x - minX) + sx * ((z - minZ) + sz * (y - minY));
          if (hasPartOverrides) {
            const lbl = labels[c];
            if (lbl >= 0 && lbl < partLen) {
              const pIdx = partToGrid![lbl];
              if (pIdx !== 0) {
                voxels[vIdx] = pIdx;
                continue;
              }
            }
          }
          const dx = x - ox;
          const dy = y - oy;
          const dz = z - oz;
          const nv = valueNoise(dx, dy, dz, scale, seedHi, seedLo);
          let slot: number;
          if (isNoisyGrad) {
            const height = (dy - minDy + 0.5) / gradDenom;
            const wobble = (nv - 0.5) * 0.35;
            slot = Math.floor((height + wobble) * slotCount);
            if (slot < 0) slot = 0;
            else if (slot > maxSlot) slot = maxSlot;
          } else {
            slot = Math.trunc(nv * slotCount);
            if (slot > maxSlot) slot = maxSlot;
          }
          voxels[vIdx] = slotToGrid[slot];
        }
      }
      break;
    }
  }

  return {
    origin: [minX, minY, minZ],
    size: [sx, sy, sz],
    palette: gridPalette,
    voxels,
  };
}

/** Largest palette a BlockGrid can index (Uint16 voxels). */
const MAX_GRID_PALETTE = 65535;

/**
 * Puts saved schematic blocks over a grid that applyPalette() built from the same result: every cell with a saved
 * state id (GenResult.saved) takes `states[id]`, except cells of a part with a block override (the override wins, like
 * in the mod). `states` are the final blockstate strings per id (already turned / mirrored). Changes `grid` in place.
 */
export function overlaySaved(grid: BlockGrid, res: GenResult, states: readonly string[], partBlocks?: readonly string[]): BlockGrid {
  const ids = res.saved?.ids;
  if (!ids || states.length === 0) return grid;
  const cells = res.cells, labels = res.labels;
  const [minX, minY, minZ] = grid.origin;
  const [sx, , sz] = grid.size;
  const voxels = grid.voxels, palette = grid.palette;
  const index = new Map<string, number>();
  for (let i = 0; i < palette.length; i++) if (!index.has(palette[i])) index.set(palette[i], i);
  const toGrid = new Int32Array(states.length).fill(-1);
  const overridden = new Uint8Array(partBlocks ? partBlocks.length : 0);
  if (partBlocks) for (let i = 0; i < partBlocks.length; i++) overridden[i] = partBlocks[i] ? 1 : 0;
  for (let c = 0, i = 0; c < ids.length; c++, i += 3) {
    const id = ids[c];
    if (id < 0) continue;
    const lbl = labels[c];
    if (lbl >= 0 && lbl < overridden.length && overridden[lbl]) continue;
    let g = toGrid[id];
    if (g < 0) {
      const st = states[id];
      let at = index.get(st);
      if (at === undefined) {
        if (palette.length >= MAX_GRID_PALETTE) continue; // no room: the palette block stays
        at = palette.length;
        palette.push(st);
        index.set(st, at);
      }
      g = toGrid[id] = at;
    }
    voxels[(cells[i] - minX) + sx * ((cells[i + 2] - minZ) + sz * (cells[i + 1] - minY))] = g;
  }
  return grid;
}
