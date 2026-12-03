import { generate, normalize } from '../gen';
import { modifiersActive } from '../gen/modifiers';
import { localBounds, shellIn3D } from '../gen/shapes';
import type { BlockGrid, ShapeParams } from '../gen/types';
import { blocks } from '../palette/blocks';
import { fieldOf, type Sampler } from './fields';

export type FitMode = 'off' | 'slabs' | 'slabs+stairs';
/** Empty variant name means unavailable; that piece falls back to the full block, as in Java. */
export interface BlockFamily { full: string; slab: string; stairs: string; }
export interface FitResult {
  cells: Int32Array;
  palette: string[];
  /** Palette index per cell. Index zero is reserved for air. */
  states: Uint16Array;
}
export type { Sampler } from './fields';

const FACINGS = ['north', 'east', 'south', 'west'];
// Octants: x bit 0, z bit 1, y bit 2. All candidate boundaries are half-block planes.
const MASKS = new Uint8Array(11);
MASKS[0] = 255; MASKS[1] = 15; MASKS[2] = 240;
for (let top = 0; top < 2; top++) for (let facing = 0; facing < 4; facing++) {
  let mask = 0;
  for (let o = 0; o < 8; o++) {
    const lower = (o & 4) === 0;
    const climb = facing === 0 ? (o & 2) === 0 : facing === 1 ? (o & 1) !== 0 : facing === 2 ? (o & 2) !== 0 : (o & 1) === 0;
    if (Boolean(top) !== lower || climb) mask |= 1 << o;
  }
  MASKS[3 + top * 4 + facing] = mask;
}

function paletteOf(family: BlockFamily): string[] {
  const palette = ['minecraft:air', family.full,
    family.slab ? `${family.slab}[type=bottom]` : family.full,
    family.slab ? `${family.slab}[type=top]` : family.full];
  for (let top = 0; top < 2; top++) for (const facing of FACINGS)
    palette.push(family.stairs ? `${family.stairs}[facing=${facing},half=${top ? 'top' : 'bottom'},shape=straight]` : family.full);
  return palette;
}

function bounds(cells: Int32Array): { lo: [number, number, number]; hi: [number, number, number] } | null {
  if (cells.length % 3) throw new RangeError('cells must contain x,y,z triples');
  if (!cells.length) return null;
  const lo: [number, number, number] = [Infinity, Infinity, Infinity], hi: [number, number, number] = [-Infinity, -Infinity, -Infinity];
  for (let i = 0; i < cells.length; i += 3) for (let a = 0; a < 3; a++) {
    lo[a] = Math.min(lo[a], cells[i + a]); hi[a] = Math.max(hi[a], cells[i + a]);
  }
  return { lo, hi };
}

/**
 * Java ShapeFit: fit bounding box of cells, expanded one block on every face.
 * Sampler uses continuous world coordinates with integer block centers (+/-0.5 extent).
 * 27-point quick test, then 8^3 center samples; ties prefer empty, full, bottom, top,
 * bottom stairs N/E/S/W, top stairs N/E/S/W, in that order. No automatic corner joining.
 * Output order is y,z,x; mode off preserves input cells/order and writes full blocks.
 */
export function fitCells(cells: Int32Array, sampler: Sampler, mode: FitMode, family: BlockFamily): FitResult {
  const b = bounds(cells), palette = paletteOf(family);
  if (mode === 'off' || !b) return { cells: cells.slice(), states: new Uint16Array(cells.length / 3).fill(1), palette };
  const { lo, hi } = b;
  const capacity = (hi[0] - lo[0] + 3) * (hi[1] - lo[1] + 3) * (hi[2] - lo[2] + 3);
  if (!Number.isSafeInteger(capacity) || capacity > 100_000_000) throw new RangeError('fit bounding box too large');
  const xyz = new Int32Array(capacity * 3), states = new Uint16Array(capacity), counts = new Uint16Array(8);
  let n = 0;
  for (let y = lo[1] - 1; y <= hi[1] + 1; y++) for (let z = lo[2] - 1; z <= hi[2] + 1; z++) for (let x = lo[0] - 1; x <= hi[0] + 1; x++) {
    const here = sampler.around?.(x, y, z) ?? sampler;
    let inside = 0;
    for (let dy = -1; dy <= 1; dy++) for (let dz = -1; dz <= 1; dz++) for (let dx = -1; dx <= 1; dx++)
      if (here(x + dx * 0.4, y + dy * 0.4, z + dz * 0.4)) inside++;
    if (inside === 0) continue;
    let best = 0;
    if (inside !== 27) {
      counts.fill(0);
      let filled = 0;
      for (let sy = 0; sy < 8; sy++) for (let sz = 0; sz < 8; sz++) for (let sx = 0; sx < 8; sx++) {
        if (here(x + (sx + 0.5) / 8 - 0.5, y + (sy + 0.5) / 8 - 0.5, z + (sz + 0.5) / 8 - 0.5)) {
          counts[(sx >> 2) | ((sz >> 2) << 1) | ((sy >> 2) << 2)]++; filled++;
        }
      }
      let bestError = filled;
      best = -1;
      for (let c = 0; c < (mode === 'slabs' ? 3 : 11); c++) {
        let error = 0;
        for (let o = 0; o < 8; o++) error += MASKS[c] & (1 << o) ? 64 - counts[o] : counts[o];
        if (error < bestError) { bestError = error; best = c; }
      }
      if (best === -1) continue;
    }
    xyz[3 * n] = x; xyz[3 * n + 1] = y; xyz[3 * n + 2] = z; states[n++] = best + 1;
  }
  return { cells: xyz.slice(0, n * 3), states: states.slice(0, n), palette };
}

function gridOf(result: FitResult): BlockGrid {
  const b = bounds(result.cells);
  if (!b) return { origin: [0, 0, 0], size: [0, 0, 0], palette: result.palette, voxels: new Uint16Array(0) };
  const size: [number, number, number] = [b.hi[0] - b.lo[0] + 1, b.hi[1] - b.lo[1] + 1, b.hi[2] - b.lo[2] + 1];
  const voxels = new Uint16Array(size[0] * size[1] * size[2]);
  for (let i = 0; i < result.states.length; i++) {
    const x = result.cells[3 * i] - b.lo[0], y = result.cells[3 * i + 1] - b.lo[1], z = result.cells[3 * i + 2] - b.lo[2];
    voxels[x + size[0] * (z + size[2] * y)] = result.states[i];
  }
  return { origin: b.lo, size, palette: result.palette, voxels };
}

/** Java generateFitted for one placement. Unsupported settings and PATH copies retain full blocks. */
export function fitGenerate(params: ShapeParams, mode: FitMode, family: BlockFamily): BlockGrid {
  const p = normalize(params), generated = generate(p);
  const fallback = () => gridOf({ cells: generated.cells, states: new Uint16Array(generated.cells.length / 3).fill(1), palette: paletteOf(family) });
  if (mode === 'off' || p.sizing === 'PATH' || p.parts.length || p.type === 'SCHEMATIC' || modifiersActive(p)
    || ['rotate_x', 'rotate_y', 'rotate_z'].some(k => p.values[k] % 360 !== 0)
    || ['anchor', 'anchor_x', 'anchor_y', 'anchor_z'].some(k => Math.round(p.values[k]) !== 0)
    || p.hollow && !shellIn3D(p.type)) return fallback();
  const field = fieldOf(p), local = field && localBounds(p), b = bounds(generated.cells);
  if (!field || !local || !b) return fallback();
  const minV = local.lo[1], minW = local.lo[2], midW = Math.floor((minW + local.hi[2]) / 2);
  const map = (f: Sampler): Sampler => p.orientation === 'FLAT' ? (x, y, z) => f(x, z, y + minW)
    : p.orientation === 'UPRIGHT_NS' ? (x, y, z) => f(x, y + minV, z + midW) : (x, y, z) => f(z, y + minV, x + midW);
  const world = map(field);
  if (field.around) world.around = (x, y, z) => {
    const near = p.orientation === 'FLAT' ? field.around!(x, z, y + minW)
      : p.orientation === 'UPRIGHT_NS' ? field.around!(x, y + minV, z + midW) : field.around!(z, y + minV, x + midW);
    return map(near);
  };
  let result = fitCells(generated.cells, world, mode, family);
  if (p.hollow) {
    const grid = gridOf(result), [sx, sy, sz] = grid.size, d = grid.voxels;
    const cells = new Int32Array(result.cells.length), states = new Uint16Array(result.states.length);
    let n = 0;
    for (let i = 0; i < result.states.length; i++) {
      const x = result.cells[3 * i] - grid.origin[0], y = result.cells[3 * i + 1] - grid.origin[1], z = result.cells[3 * i + 2] - grid.origin[2];
      const j = x + sx * (z + sz * y);
      if (result.states[i] === 1 && x > 0 && x < sx - 1 && z > 0 && z < sz - 1 && y > 0 && y < sy - 1
        && d[j - 1] === 1 && d[j + 1] === 1 && d[j - sx] === 1 && d[j + sx] === 1 && d[j - sx * sz] === 1 && d[j + sx * sz] === 1) continue;
      cells[3 * n] = result.cells[3 * i]; cells[3 * n + 1] = result.cells[3 * i + 1]; cells[3 * n + 2] = result.cells[3 * i + 2];
      states[n++] = result.states[i];
    }
    result = { ...result, cells: cells.slice(0, n * 3), states: states.slice(0, n) };
  }
  let lowest = Infinity;
  for (let i = 1; i < result.cells.length; i += 3) lowest = Math.min(lowest, result.cells[i]);
  for (let i = 1; i < result.cells.length; i += 3) result.cells[i] -= lowest;
  return gridOf(result);
}

const VANILLA_BASES = new Set(('stone cobblestone mossy_cobblestone smooth_stone stone_brick mossy_stone_brick granite polished_granite diorite polished_diorite andesite polished_andesite '
  + 'cobbled_deepslate polished_deepslate deepslate_brick deepslate_tile brick mud_brick sandstone smooth_sandstone cut_sandstone red_sandstone smooth_red_sandstone cut_red_sandstone '
  + 'prismarine prismarine_brick dark_prismarine nether_brick red_nether_brick blackstone polished_blackstone polished_blackstone_brick end_stone_brick purpur quartz smooth_quartz '
  + 'cut_copper exposed_cut_copper weathered_cut_copper oxidized_cut_copper waxed_cut_copper waxed_exposed_cut_copper waxed_weathered_cut_copper waxed_oxidized_cut_copper '
  + 'tuff polished_tuff tuff_brick oak spruce birch jungle acacia dark_oak mangrove cherry bamboo bamboo_mosaic crimson warped petrified_oak').split(' '));
const SLAB_ONLY = new Set(['smooth_stone', 'cut_sandstone', 'cut_red_sandstone', 'petrified_oak']);

/** Uses loaded catalog first, with vanilla 1.21.1 fallback when catalog is not loaded. */
export function blockFamily(blockState: string): BlockFamily | null {
  const full = blockState.split('[')[0], id = full.includes(':') ? full : `minecraft:${full}`;
  const [namespace, name] = id.split(':');
  if (!namespace || !name || /_(stairs|slab)$/.test(name)) return null;
  const bases = [name];
  for (const end of ['_planks', '_block', 's']) if (name.endsWith(end)) bases.push(name.slice(0, -end.length));
  const find = (suffix: 'slab' | 'stairs') => {
    for (const base of bases) {
      const candidate = `${namespace}:${base}_${suffix}`, found = blocks.find(b => b.id === candidate);
      if (found?.shape === suffix) return candidate;
      if (namespace === 'minecraft' && VANILLA_BASES.has(base) && !(suffix === 'stairs' && SLAB_ONLY.has(base))) return candidate;
    }
    return '';
  };
  const slab = find('slab'), stairs = find('stairs');
  return slab || stairs ? { full: id, slab, stairs } : null;
}

/**
 * Conservative neighbourhood smoothing for imported cube grids. Only trims supported
 * exposed steps: never removes/adds cells, changes other materials, or cuts interior blocks.
 * Original neighbour data is used throughout, so iteration order cannot propagate edits.
 */
export function smoothGrid(grid: BlockGrid, mode: FitMode, family: BlockFamily | 'auto' = 'auto'): BlockGrid {
  const palette = grid.palette.slice(), voxels = grid.voxels.slice(), [sx, sy, sz] = grid.size;
  const out = { ...grid, origin: [...grid.origin] as [number, number, number], size: [...grid.size] as [number, number, number], palette, voxels };
  if (mode === 'off') return out;
  const families = grid.palette.map(state => family === 'auto' ? blockFamily(state) : state === family.full ? family : null);
  const variants = new Map<number, Uint16Array>();
  for (let p = 1; p < families.length; p++) {
    const f = families[p];
    if (!f || grid.palette[p] !== f.full) continue;
    const ids = new Uint16Array(12), states = paletteOf(f);
    for (let c = 1; c < states.length; c++) {
      let idx = palette.indexOf(states[c]);
      if (idx < 0) { idx = palette.length; if (idx > 65535) throw new RangeError('block palette exceeds Uint16 capacity'); palette.push(states[c]); }
      ids[c] = idx;
    }
    variants.set(p, ids);
  }
  const d = grid.voxels;
  const occupied = (x: number, y: number, z: number) => x >= 0 && x < sx && y >= 0 && y < sy && z >= 0 && z < sz && d[x + sx * (z + sz * y)] !== 0;
  for (let y = 0; y < sy; y++) for (let z = 0; z < sz; z++) for (let x = 0; x < sx; x++) {
    const i = x + sx * (z + sz * y), ids = variants.get(d[i]);
    if (!ids) continue;
    const above = occupied(x, y + 1, z), below = occupied(x, y - 1, z);
    if (above === below) continue;
    const dy = below ? 1 : -1;
    // Need a higher neighbour and an open opposite face: an actual staircase edge.
    let facing = -1;
    if (occupied(x, y, z - 1) && occupied(x, y + dy, z - 1) && !occupied(x, y, z + 1)) facing = 0;
    else if (occupied(x + 1, y, z) && occupied(x + 1, y + dy, z) && !occupied(x - 1, y, z)) facing = 1;
    else if (occupied(x, y, z + 1) && occupied(x, y + dy, z + 1) && !occupied(x, y, z - 1)) facing = 2;
    else if (occupied(x - 1, y, z) && occupied(x - 1, y + dy, z) && !occupied(x + 1, y, z)) facing = 3;
    if (facing >= 0) voxels[i] = mode === 'slabs+stairs' && families[d[i]]!.stairs
      ? ids[4 + (below ? 0 : 4) + facing] : ids[below ? 2 : 3];
    // All six occupied neighbours (interior) can never enter this branch.
  }
  return out;
}
