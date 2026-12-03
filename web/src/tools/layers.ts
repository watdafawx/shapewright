/**
 * Layer blueprints: per-layer RGBA images of a grid (pure typed arrays, no canvas), a sheet layout that puts
 * all layers on one page, and per-layer material lists. Text is NOT drawn here: the layout returns label
 * rectangles and strings for the UI to draw on a canvas.
 *
 * Views (row 0 is the top of the image):
 *   axis 'y': plan view from above, columns = x (west -> east), rows = z (north -> south). Layer 0 = lowest.
 *   axis 'x': side view from the west, columns = z (north -> south), rows = y (top first). Layer 0 = west-most.
 *   axis 'z': side view from the south, columns = x (west -> east), rows = y (top first). Layer 0 = north-most.
 */

import type { BlockGrid } from '../gen/types.js';
import { getBlock } from '../palette/blocks.js';
import { type Axis, axisIndex, baseId } from './grid.js';
import { type CountOptions, type MaterialEntry, materialsFromUsage } from './edit.js';

export type ColorFor = (state: string, paletteIndex: number) => number;

export interface LayerOptions {
  /** layer axis (default 'y') */
  axis?: Axis;
  /** pixels per block (default 8) */
  cellPx?: number;
  showGrid?: boolean;
  /** an accent grid line every N blocks (default 5, 0 = none) */
  gridEvery?: number;
  /** 0xRRGGBB per blockstate; default: catalog colour of the block id, else a stable hash colour */
  colorFor?: ColorFor;
  /** 0xRRGGBB background for air, or null for transparent (default 0xFFFFFF) */
  background?: number | null;
  /** faint ghost of the layer before this one (the one below for axis y), as a placement aid */
  ghostPrevious?: boolean;
  /** only these layer indices (default all) */
  layers?: readonly number[];
}

export interface LayerImage {
  /** layer index along the axis, 0-based */
  index: number;
  /** world coordinate of the layer along the axis */
  world: number;
  /** blocks in the layer's cell grid */
  cols: number;
  rows: number;
  width: number;
  height: number;
  /** RGBA, ImageData-compatible */
  data: Uint8ClampedArray;
  /** non-air blocks in this layer */
  count: number;
}

const LE = new Uint8Array(new Uint32Array([1]).buffer)[0] === 1;

function pack(r: number, g: number, b: number, a: number): number {
  return LE ? ((a << 24) | (b << 16) | (g << 8) | r) >>> 0 : ((r << 24) | (g << 16) | (b << 8) | a) >>> 0;
}

/** Stable colour for an unknown block id. */
export function hashColor(id: string): number {
  let h = 2166136261;
  for (let i = 0; i < id.length; i++) {
    h ^= id.charCodeAt(i);
    h = Math.imul(h, 16777619);
  }
  // HSL-ish: keep it mid-bright
  const hue = (h >>> 0) % 360;
  const s = 0.55, l = 0.55;
  const c = (1 - Math.abs(2 * l - 1)) * s;
  const x = c * (1 - Math.abs(((hue / 60) % 2) - 1));
  const m = l - c / 2;
  let r = 0, g = 0, b = 0;
  if (hue < 60) { r = c; g = x; }
  else if (hue < 120) { r = x; g = c; }
  else if (hue < 180) { g = c; b = x; }
  else if (hue < 240) { g = x; b = c; }
  else if (hue < 300) { r = x; b = c; }
  else { r = c; b = x; }
  return (Math.round((r + m) * 255) << 16) | (Math.round((g + m) * 255) << 8) | Math.round((b + m) * 255);
}

/** Default block colour: catalog colour if the catalog is loaded and knows the block, else a hash colour. */
export function defaultColorFor(state: string): number {
  const id = baseId(state);
  const info = getBlock(id);
  if (info) return ((info.color[0] & 255) << 16) | ((info.color[1] & 255) << 8) | (info.color[2] & 255);
  return hashColor(id);
}

interface AxisInfo {
  cols: number;
  rows: number;
  layers: number;
  /** voxel index of cell (col,row) in layer 0 */
  cellIndex: (grid: BlockGrid, layer: number, col: number, row: number) => number;
}

function axisInfo(grid: BlockGrid, axis: Axis): AxisInfo {
  const sx = grid.size[0], sy = grid.size[1], sz = grid.size[2];
  if (axis === 'y') {
    return { cols: sx, rows: sz, layers: sy, cellIndex: (_g, l, c, r) => c + sx * (r + sz * l) };
  }
  if (axis === 'x') {
    return { cols: sz, rows: sy, layers: sx, cellIndex: (_g, l, c, r) => l + sx * (c + sz * (sy - 1 - r)) };
  }
  return { cols: sx, rows: sy, layers: sz, cellIndex: (_g, l, c, r) => c + sx * (l + sz * (sy - 1 - r)) };
}

function paletteColors(grid: BlockGrid, colorFor: ColorFor): Uint32Array {
  const out = new Uint32Array(Math.max(grid.palette.length, 1));
  for (let i = 1; i < grid.palette.length; i++) {
    const c = colorFor(grid.palette[i], i);
    out[i] = pack((c >> 16) & 255, (c >> 8) & 255, c & 255, 255);
  }
  return out;
}

function lineBlend(px: Uint32Array, i: number, color: number, alpha: number): void {
  const v = px[i];
  let r: number, g: number, b: number, a: number;
  if (LE) {
    r = v & 255; g = (v >> 8) & 255; b = (v >> 16) & 255; a = v >>> 24;
  } else {
    r = v >>> 24; g = (v >> 16) & 255; b = (v >> 8) & 255; a = v & 255;
  }
  const lr = (color >> 16) & 255, lg = (color >> 8) & 255, lb = color & 255;
  r = Math.round(r + (lr - r) * alpha);
  g = Math.round(g + (lg - g) * alpha);
  b = Math.round(b + (lb - b) * alpha);
  a = Math.max(a, Math.round(255 * alpha));
  px[i] = pack(r, g, b, a);
}

export const MAX_IMAGE_BYTES = 1 << 30;

/** Renders one layer. See the file header for the view orientation. */
export function renderLayer(grid: BlockGrid, layer: number, options: LayerOptions = {}): LayerImage {
  const axis = options.axis ?? 'y';
  const cellPx = Math.max(1, Math.trunc(options.cellPx ?? 8));
  const info = axisInfo(grid, axis);
  const colors = paletteColors(grid, options.colorFor ?? defaultColorFor);
  return renderLayerWith(grid, layer, axis, cellPx, info, colors, options);
}

function renderLayerWith(
  grid: BlockGrid,
  layer: number,
  axis: Axis,
  cellPx: number,
  info: AxisInfo,
  colors: Uint32Array,
  options: LayerOptions,
): LayerImage {
  const { cols, rows } = info;
  const width = cols * cellPx, height = rows * cellPx;
  if (width * height * 4 > MAX_IMAGE_BYTES) throw new Error(`layer image too large: ${width}x${height}`);
  const data = new Uint8ClampedArray(width * height * 4);
  const px = new Uint32Array(data.buffer);
  const bg = options.background === undefined ? 0xffffff : options.background;
  const bgPx = bg === null ? 0 : pack((bg >> 16) & 255, (bg >> 8) & 255, bg & 255, 255);
  const ghostLayer = options.ghostPrevious && layer > 0 ? layer - 1 : -1;
  const src = grid.voxels;
  let count = 0;
  for (let r = 0; r < rows; r++) {
    for (let c = 0; c < cols; c++) {
      const v = src[info.cellIndex(grid, layer, c, r)];
      let color = bgPx;
      if (v !== 0) {
        color = colors[v];
        count++;
      } else if (ghostLayer >= 0) {
        const gv = src[info.cellIndex(grid, ghostLayer, c, r)];
        if (gv !== 0) {
          // 25% of the colour over the background
          const g = colors[gv];
          if (LE) {
            const gr = g & 255, gg = (g >> 8) & 255, gb = (g >> 16) & 255;
            if (bg === null) color = pack(gr, gg, gb, 64);
            else {
              const br = (bg >> 16) & 255, bgg = (bg >> 8) & 255, bb = bg & 255;
              color = pack(Math.round(br + (gr - br) * 0.25), Math.round(bgg + (gg - bgg) * 0.25), Math.round(bb + (gb - bb) * 0.25), 255);
            }
          } else {
            color = bgPx;
          }
        }
      }
      if (color === 0) continue;
      const x0 = c * cellPx;
      for (let yy = 0; yy < cellPx; yy++) {
        const base = (r * cellPx + yy) * width + x0;
        px.fill(color, base, base + cellPx);
      }
    }
  }
  if (options.showGrid && cellPx >= 3) {
    const every = options.gridEvery === undefined ? 5 : options.gridEvery;
    for (let c = 0; c <= cols; c++) {
      const x = c === cols ? width - 1 : c * cellPx;
      const accent = every > 0 && c % every === 0;
      const a = accent ? 0.55 : 0.22;
      for (let y = 0; y < height; y++) lineBlend(px, y * width + x, 0x000000, a);
    }
    for (let r = 0; r <= rows; r++) {
      const y = r === rows ? height - 1 : r * cellPx;
      const accent = every > 0 && r % every === 0;
      const a = accent ? 0.55 : 0.22;
      const base = y * width;
      for (let x = 0; x < width; x++) lineBlend(px, base + x, 0x000000, a);
    }
  }
  const worldAxis = grid.origin[axisIndex(axis)] + layer;
  return { index: layer, world: worldAxis, cols, rows, width, height, data, count };
}

/**
 * Renders every layer (or options.layers). Memory is cols*rows*cellPx^2*4 bytes per layer: for big grids
 * pass `layers` and render in chunks, or use renderLayer.
 */
export function renderLayers(grid: BlockGrid, options: LayerOptions = {}): LayerImage[] {
  const axis = options.axis ?? 'y';
  const cellPx = Math.max(1, Math.trunc(options.cellPx ?? 8));
  const info = axisInfo(grid, axis);
  const colors = paletteColors(grid, options.colorFor ?? defaultColorFor);
  const wanted: number[] = [];
  if (options.layers) {
    for (const l of options.layers) if (l >= 0 && l < info.layers) wanted.push(l);
  } else {
    for (let l = 0; l < info.layers; l++) wanted.push(l);
  }
  const out: LayerImage[] = [];
  for (const l of wanted) out.push(renderLayerWith(grid, l, axis, cellPx, info, colors, options));
  return out;
}

// ---------------------------------------------------------------------------------------------
// sheet
// ---------------------------------------------------------------------------------------------

export interface SheetOptions {
  /** tiles per row (default: roughly square sheet) */
  columns?: number;
  /** pixels between tiles (default 8) */
  gap?: number;
  /** pixels around the sheet (default 8) */
  margin?: number;
  /** pixels reserved above each tile for its label (default 18) */
  labelHeight?: number;
  /** 0xRRGGBB sheet background, null = transparent (default 0xFFFFFF) */
  background?: number | null;
  /** build the pixel data (default true; skipped automatically above 64 megapixels) */
  compose?: boolean;
  /** first layer is numbered this (default 1) */
  firstNumber?: number;
}

export interface SheetTile {
  layer: number;
  /** tile image rectangle on the sheet */
  x: number;
  y: number;
  width: number;
  height: number;
  /** label rectangle above the tile */
  label: { x: number; y: number; width: number; height: number; title: string; subtitle: string };
  count: number;
}

export interface Sheet {
  width: number;
  height: number;
  tiles: SheetTile[];
  /** composed RGBA, or null when compose was off / too large (draw the tiles yourself then) */
  data: Uint8ClampedArray | null;
}

/** Lays rendered layers out on one sheet. Titles read "Layer N", subtitles "<count> blocks". */
export function layoutSheet(layers: readonly LayerImage[], options: SheetOptions = {}): Sheet {
  const n = layers.length;
  const gap = options.gap ?? 8, margin = options.margin ?? 8, lh = options.labelHeight ?? 18;
  if (n === 0) return { width: margin * 2, height: margin * 2, tiles: [], data: null };
  let tw = 0, th = 0;
  for (const l of layers) {
    if (l.width > tw) tw = l.width;
    if (l.height > th) th = l.height;
  }
  const cellW = tw + gap, cellH = th + lh + gap;
  let cols = options.columns ?? Math.round(Math.sqrt((n * cellH) / cellW));
  cols = Math.max(1, Math.min(n, cols));
  const rows = Math.ceil(n / cols);
  const width = margin * 2 + cols * cellW - gap;
  const height = margin * 2 + rows * cellH - gap;
  const first = options.firstNumber ?? 1;
  const tiles: SheetTile[] = [];
  for (let i = 0; i < n; i++) {
    const l = layers[i];
    const cx = i % cols, cy = (i / cols) | 0;
    const x = margin + cx * cellW;
    const y = margin + cy * cellH;
    tiles.push({
      layer: l.index,
      x,
      y: y + lh,
      width: l.width,
      height: l.height,
      label: { x, y, width: tw, height: lh, title: `Layer ${l.index + first}`, subtitle: `${l.count} blocks` },
      count: l.count,
    });
  }
  let data: Uint8ClampedArray | null = null;
  if (options.compose !== false && width * height <= 64_000_000) {
    data = new Uint8ClampedArray(width * height * 4);
    const bg = options.background === undefined ? 0xffffff : options.background;
    if (bg !== null) {
      const px = new Uint32Array(data.buffer);
      px.fill(pack((bg >> 16) & 255, (bg >> 8) & 255, bg & 255, 255));
    }
    for (let i = 0; i < n; i++) {
      const l = layers[i], t = tiles[i];
      for (let row = 0; row < l.height; row++) {
        data.set(l.data.subarray(row * l.width * 4, (row + 1) * l.width * 4), ((t.y + row) * width + t.x) * 4);
      }
    }
  }
  return { width, height, tiles, data };
}

// ---------------------------------------------------------------------------------------------
// per-layer material list
// ---------------------------------------------------------------------------------------------

export interface LayerMaterials {
  /** layer index, 0-based */
  layer: number;
  /** world coordinate of the layer along the axis */
  world: number;
  /** non-air blocks in the layer */
  total: number;
  entries: MaterialEntry[];
}

/** Material list per layer (empty layers included with total 0). */
export function layerMaterialList(grid: BlockGrid, options: { axis?: Axis } & CountOptions = {}): LayerMaterials[] {
  const axis = options.axis ?? 'y';
  const sx = grid.size[0], sy = grid.size[1], sz = grid.size[2];
  const P = Math.max(grid.palette.length, 1);
  const nLayers = axis === 'y' ? sy : axis === 'x' ? sx : sz;
  const counts = new Uint32Array(nLayers * P);
  const src = grid.voxels;
  let i = 0;
  for (let y = 0; y < sy; y++) {
    for (let z = 0; z < sz; z++) {
      for (let x = 0; x < sx; x++, i++) {
        const v = src[i];
        if (v === 0) continue;
        const layer = axis === 'y' ? y : axis === 'x' ? x : z;
        counts[layer * P + v]++;
      }
    }
  }
  const out: LayerMaterials[] = [];
  const base = grid.origin[axisIndex(axis)];
  for (let l = 0; l < nLayers; l++) {
    const slice = counts.subarray(l * P, (l + 1) * P);
    let total = 0;
    for (let p = 1; p < P; p++) total += slice[p];
    out.push({ layer: l, world: base + l, total, entries: materialsFromUsage(grid.palette, slice, options) });
  }
  return out;
}
