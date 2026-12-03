// Tiling, fitting to a room size, corner crops and runners. Works on Designed grids (typed arrays only).
import { generateCeiling, generateFloor, generateWall, TRIM, PRIMARY } from './core';
import { reliefFor } from './wall';
import { configKind } from './defaults';
import type { CeilingConfig, Designed, DesignerConfig, FloorConfig, WallConfig } from './types';

const MAX_SIDE = 4096, MAX_CELLS = 1 << 22;
const int = (v: number, lo: number, hi: number, what: string): number => {
  if (!Number.isInteger(v) || v < lo || v > hi) throw new RangeError(`${what} must be an integer in ${lo}..${hi}`);
  return v;
};
function make(d: Designed, w: number, h: number, fill: number): Designed {
  if (w * h > MAX_CELLS) throw new RangeError('Designed grid too large');
  return { kind: d.kind, width: w, height: h, slots: new Int8Array(w * h).fill(fill),
    relief: d.relief ? new Uint8Array(w * h) : null, depthLayers: d.depthLayers };
}

export interface TileOptions {
  /** Flip every second tile (x for all kinds, y too for floors and ceilings) so edges meet seamlessly. Walls never flip upside down. */
  mirrorAlternate?: boolean;
  /** Cells of gap between tiles (default 0). */
  gap?: number;
  /** Slot filling the gaps (default TRIM). */
  gapSlot?: number;
}
/** Repeat a design nx by ny times: result is (nx*w + gap*(nx-1)) by (ny*h + gap*(ny-1)). */
export function tile(d: Designed, nx: number, ny: number, o: TileOptions = {}): Designed {
  int(nx, 1, MAX_SIDE, 'nx'); int(ny, 1, MAX_SIDE, 'ny');
  const gap = int(o.gap ?? 0, 0, 256, 'gap'), gapSlot = int(o.gapSlot ?? TRIM, -1, 4, 'gapSlot');
  const w = nx * d.width + gap * (nx - 1), h = ny * d.height + gap * (ny - 1);
  const out = make(d, w, h, gapSlot);
  const mirror = o.mirrorAlternate ?? false;
  for (let j = 0; j < ny; j++) for (let i = 0; i < nx; i++) {
    const flipX = mirror && (i & 1) === 1, flipY = mirror && d.kind !== 'wall' && (j & 1) === 1;
    const ox = i * (d.width + gap), oy = j * (d.height + gap);
    for (let y = 0; y < d.height; y++) {
      const sy = flipY ? d.height - 1 - y : y, so = sy * d.width, to = (oy + y) * w + ox;
      if (!flipX) { out.slots.set(d.slots.subarray(so, so + d.width), to); if (d.relief) out.relief!.set(d.relief.subarray(so, so + d.width), to); }
      else for (let x = 0; x < d.width; x++) { out.slots[to + x] = d.slots[so + d.width - 1 - x]; if (d.relief) out.relief![to + x] = d.relief[so + d.width - 1 - x]; }
    }
  }
  return out;
}

export interface FitOptions {
  /** Flip alternate tiles (default true: seamless). */
  mirrorAlternate?: boolean;
  /** Draw a one cell frame around the result (default true). Walls get left, right and top only. */
  border?: boolean;
  /** Slot of the frame (default TRIM). */
  borderSlot?: number;
  /** Preferred tile edge in cells (default: the config's own width/depth or height). */
  tileSize?: number;
  /** Floors: keep the configured outline instead of forcing SQUARE (leaves EMPTY gaps between tiles). */
  keepOutline?: boolean;
}

/**
 * Build a design of exactly targetW x targetH cells from a config: generates one tile, repeats it as many
 * whole times as fit (alternate tiles mirrored), centres the block, extends the outermost tile cells into
 * the leftover margin (or trims the tile when the target is smaller than a tile) and frames the result.
 * Floor and ceiling tiles are generated without their own border so tiles join without grout lines.
 */
export function fitToSize(config: DesignerConfig, targetW: number, targetH: number, o: FitOptions = {}): Designed {
  int(targetW, 1, MAX_SIDE, 'targetW'); int(targetH, 1, MAX_SIDE, 'targetH');
  const kind = configKind(config);
  const pref = (v: number): number => Math.max(5, o.tileSize ?? v);
  const [cw, ch] = kind === 'wall' ? [(config as WallConfig).width, (config as WallConfig).height] : [(config as FloorConfig).width, (config as FloorConfig | CeilingConfig).depth];
  const nx0 = Math.max(1, Math.round(targetW / pref(cw))), ny0 = Math.max(1, Math.round(targetH / pref(ch)));
  const gw = Math.max(5, Math.floor(targetW / nx0)), gh = Math.max(5, Math.floor(targetH / ny0));
  let t: Designed;
  if (kind === 'floor') t = generateFloor({ ...(config as FloorConfig), width: gw, depth: gh, border: false, relief: (config as FloorConfig).relief, outline: o.keepOutline ? (config as FloorConfig).outline : 'SQUARE' });
  else if (kind === 'wall') t = generateWall({ ...(config as WallConfig), width: gw, height: gh, bays: 1, battlements: false, doorway: false });
  else t = generateCeiling({ ...(config as CeilingConfig), width: gw, depth: gh, border: false });
  const nx = Math.max(1, Math.floor(targetW / t.width)), ny = Math.max(1, Math.floor(targetH / t.height));
  const tiled = tile(t, nx, ny, { mirrorAlternate: o.mirrorAlternate ?? true });
  const out = make(tiled, targetW, targetH, 0);
  const ox = Math.floor((targetW - tiled.width) / 2), oy = Math.floor((targetH - tiled.height) / 2);
  for (let y = 0; y < targetH; y++) {
    const sy = Math.max(0, Math.min(tiled.height - 1, y - oy)) * tiled.width;
    for (let x = 0; x < targetW; x++) {
      const si = sy + Math.max(0, Math.min(tiled.width - 1, x - ox)), i = y * targetW + x;
      out.slots[i] = tiled.slots[si];
      if (tiled.relief) out.relief![i] = tiled.relief[si];
    }
  }
  if (o.border ?? true) {
    const slot = int(o.borderSlot ?? TRIM, -1, 4, 'borderSlot');
    const mark = (x: number, y: number): void => {
      const i = y * targetW + x;
      if (kind === 'floor' && out.slots[i] === -1) return;
      out.slots[i] = slot;
      if (out.relief) out.relief[i] = reliefAt(kind, slot, out.depthLayers);
    };
    for (let x = 0; x < targetW; x++) { mark(x, 0); if (kind !== 'wall') mark(x, targetH - 1); }
    for (let y = 0; y < targetH; y++) { mark(0, y); mark(targetW - 1, y); }
  }
  return out;
}
function reliefAt(kind: Designed['kind'], slot: number, layers: number): number {
  if (kind === 'floor') return layers > 1 && (slot === TRIM || slot === PRIMARY) ? 1 : 0;
  if (kind === 'wall') return reliefFor(slot, layers) & 0xff;
  return Math.min(1, layers - 1);
}

export type Corner = 'NW' | 'NE' | 'SW' | 'SE';
/** Copy a rectangle; it must lie inside the design. */
export function crop(d: Designed, x0: number, y0: number, w: number, h: number): Designed {
  int(w, 1, d.width, 'w'); int(h, 1, d.height, 'h'); int(x0, 0, d.width - w, 'x0'); int(y0, 0, d.height - h, 'y0');
  const out = make(d, w, h, 0);
  for (let y = 0; y < h; y++) {
    const so = (y0 + y) * d.width + x0;
    out.slots.set(d.slots.subarray(so, so + w), y * w);
    if (d.relief) out.relief!.set(d.relief.subarray(so, so + w), y * w);
  }
  return out;
}
/**
 * The corner piece of a design (default size: half the width and height, rounded up, so four pieces cover it).
 * NW is the top-left of the grid (a wall's top-left, a floor's north-west).
 */
export function cornerPiece(d: Designed, corner: Corner, size?: { w: number; h: number }): Designed {
  const w = size?.w ?? Math.ceil(d.width / 2), h = size?.h ?? Math.ceil(d.height / 2);
  int(w, 1, d.width, 'size.w'); int(h, 1, d.height, 'size.h');
  return crop(d, corner[1] === 'W' ? 0 : d.width - w, corner[0] === 'N' ? 0 : d.height - h, w, h);
}
/** Mirror a north-west corner piece into a full symmetric design (2w-1 by 2h-1 sharing the centre row and column). */
export function mirrorQuadrant(piece: Designed): Designed {
  const w = piece.width * 2 - 1, h = piece.height * 2 - 1, out = make(piece, w, h, 0);
  for (let y = 0; y < h; y++) {
    const sy = (y < piece.height ? y : h - 1 - y) * piece.width;
    for (let x = 0; x < w; x++) {
      const si = sy + (x < piece.width ? x : w - 1 - x), i = y * w + x;
      out.slots[i] = piece.slots[si];
      if (piece.relief) out.relief![i] = piece.relief[si];
    }
  }
  return out;
}

/**
 * Extend a rug or runner to `length` cells along its long axis (width for a wide design, height for a tall one;
 * a square design extends along its height). The end caps (a third of the long side each) are kept and the
 * middle third is repeated, alternate repeats mirrored, so the pattern stays continuous. The result is mirror
 * symmetric along its length.
 */
export function runner(d: Designed, length: number): Designed {
  int(length, 1, MAX_SIDE, 'length');
  const horizontal = d.width > d.height, long = horizontal ? d.width : d.height, short = horizontal ? d.height : d.width;
  const cap = Math.max(1, Math.floor(long / 3)), unit = Math.max(1, long - 2 * cap);
  const src = (p: number): number => {
    if (p < cap) return p;
    if (p >= length - cap) return long - (length - p);
    const q = Math.min(p, length - 1 - p), u = q - cap, i = Math.floor(u / unit), j = u - i * unit;
    const s = cap + ((i & 1) === 1 ? unit - 1 - j : j);
    return p <= length - 1 - p ? s : long - 1 - s;
  };
  const out = make(d, horizontal ? length : short, horizontal ? short : length, 0);
  const w = out.width;
  for (let p = 0; p < length; p++) {
    const sp = Math.max(0, Math.min(long - 1, length <= 2 * cap ? (p < length / 2 ? p : long - (length - p)) : src(p)));
    for (let k = 0; k < short; k++) {
      const si = horizontal ? k * d.width + sp : sp * d.width + k, oi = horizontal ? k * w + p : p * w + k;
      out.slots[oi] = d.slots[si];
      if (d.relief) out.relief![oi] = d.relief[si];
    }
  }
  return out;
}
