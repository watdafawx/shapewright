/**
 * Input conversions: image -> pixel art, heightmap -> terrain, OBJ mesh -> voxels.
 * Pure typed-array code, no DOM.
 */

import type { BlockGrid } from '../gen/types.js';
import type { BlockInfo } from '../palette/blocks.js';
import { type Vec3, PaletteBuilder, checkVolume, emptyGrid } from './grid.js';
import { exteriorAir } from './edit.js';

// ---------------------------------------------------------------------------------------------
// colour matching (CIELAB, D65, CIE76 distance like the palette suggester)
// ---------------------------------------------------------------------------------------------

function srgbToLinear(v: number): number {
  const c = v / 255;
  return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
}

/** sRGB (0..255 each) -> CIELAB written to out[o..o+2]. */
export function rgbToLab(r: number, g: number, b: number, out: Float64Array, o: number): void {
  const R = srgbToLinear(r), G = srgbToLinear(g), B = srgbToLinear(b);
  const X = (0.4124564 * R + 0.3575761 * G + 0.1804375 * B) / 0.95047;
  const Y = 0.2126729 * R + 0.7151522 * G + 0.072175 * B;
  const Z = (0.0193339 * R + 0.119192 * G + 0.9503041 * B) / 1.08883;
  const f = (t: number): number => (t > 0.008856 ? Math.cbrt(t) : 7.787 * t + 16 / 116);
  const fx = f(X), fy = f(Y), fz = f(Z);
  out[o] = 116 * fy - 16;
  out[o + 1] = 500 * (fx - fy);
  out[o + 2] = 200 * (fy - fz);
}

export interface MatcherOptions {
  /** restrict to these block ids */
  subset?: readonly string[];
  /** also allow blocks flagged transparent (glass, leaves, ...). Default false. */
  allowTransparent?: boolean;
}

/**
 * Nearest block colour finder over the cube blocks of a catalog. Lookups go through a 6-bit-per-channel
 * cache (262144 buckets), so large images stay fast; the bucket centre is matched exactly.
 */
export class ColorMatcher {
  readonly ids: string[] = [];
  /** 0..255 rgb per candidate */
  readonly rgb: Uint8Array;
  private readonly lab: Float64Array;
  private readonly cache = new Int16Array(64 * 64 * 64).fill(-1);
  private readonly tmp = new Float64Array(3);

  constructor(catalog: readonly BlockInfo[], options: MatcherOptions = {}) {
    const subset = options.subset ? new Set(options.subset.map((s) => (s.indexOf(':') < 0 ? 'minecraft:' + s : s))) : null;
    const seen = new Set<number>();
    const rgb: number[] = [];
    for (const b of catalog) {
      if (b.shape !== 'cube') continue;
      if (b.transparent && !options.allowTransparent) continue;
      if (subset && !subset.has(b.id)) continue;
      const key = (b.color[0] << 16) | (b.color[1] << 8) | b.color[2];
      if (seen.has(key)) continue; // first block wins for an identical colour
      seen.add(key);
      this.ids.push(b.id);
      rgb.push(b.color[0], b.color[1], b.color[2]);
    }
    if (this.ids.length > 32000) this.ids.length = 32000;
    this.rgb = Uint8Array.from(rgb.slice(0, this.ids.length * 3));
    this.lab = new Float64Array(this.ids.length * 3);
    for (let i = 0; i < this.ids.length; i++) rgbToLab(this.rgb[i * 3], this.rgb[i * 3 + 1], this.rgb[i * 3 + 2], this.lab, i * 3);
  }

  get size(): number {
    return this.ids.length;
  }

  /** index of the nearest candidate (r, g, b in 0..255, fractions are rounded) */
  nearest(r: number, g: number, b: number): number {
    const ri = r < 0 ? 0 : r > 255 ? 255 : Math.round(r);
    const gi = g < 0 ? 0 : g > 255 ? 255 : Math.round(g);
    const bi = b < 0 ? 0 : b > 255 ? 255 : Math.round(b);
    const key = ((ri >> 2) << 12) | ((gi >> 2) << 6) | (bi >> 2);
    let hit = this.cache[key];
    if (hit >= 0) return hit;
    const t = this.tmp;
    rgbToLab(Math.min(255, (ri >> 2) * 4 + 2), Math.min(255, (gi >> 2) * 4 + 2), Math.min(255, (bi >> 2) * 4 + 2), t, 0);
    const lab = this.lab;
    let best = 0, bestD = Infinity;
    for (let i = 0, o = 0; i < this.ids.length; i++, o += 3) {
      const dl = lab[o] - t[0], da = lab[o + 1] - t[1], db = lab[o + 2] - t[2];
      const d = dl * dl + da * da + db * db;
      if (d < bestD) {
        bestD = d;
        best = i;
      }
    }
    hit = best;
    this.cache[key] = hit;
    return hit;
  }
}

// ---------------------------------------------------------------------------------------------
// resampling
// ---------------------------------------------------------------------------------------------

/** Area-average resample of RGBA (alpha-weighted colour) into Float32 r,g,b,a per pixel. */
function resampleRgba(src: ArrayLike<number>, w: number, h: number, tw: number, th: number): Float32Array {
  const out = new Float32Array(tw * th * 4);
  for (let ty = 0; ty < th; ty++) {
    const y0 = Math.min(h - 1, Math.floor((ty * h) / th));
    const y1 = Math.min(h, Math.max(y0 + 1, Math.ceil(((ty + 1) * h) / th)));
    for (let tx = 0; tx < tw; tx++) {
      const x0 = Math.min(w - 1, Math.floor((tx * w) / tw));
      const x1 = Math.min(w, Math.max(x0 + 1, Math.ceil(((tx + 1) * w) / tw)));
      let r = 0, g = 0, b = 0, a = 0, n = 0;
      for (let y = y0; y < y1; y++) {
        let i = (y * w + x0) * 4;
        for (let x = x0; x < x1; x++, i += 4) {
          const al = src[i + 3];
          r += src[i] * al;
          g += src[i + 1] * al;
          b += src[i + 2] * al;
          a += al;
          n++;
        }
      }
      const o = (ty * tw + tx) * 4;
      if (a > 0) {
        out[o] = r / a;
        out[o + 1] = g / a;
        out[o + 2] = b / a;
      }
      out[o + 3] = a / n;
    }
  }
  return out;
}

// ---------------------------------------------------------------------------------------------
// image -> pixel art
// ---------------------------------------------------------------------------------------------

export interface PixelArtOptions {
  /** result width in blocks (default: image width) */
  width?: number;
  /** result height in blocks (default: keeps the aspect ratio) */
  height?: number;
  /** 'floyd' = Floyd-Steinberg error diffusion (default 'none') */
  dither?: 'none' | 'floyd';
  /** 'xy' = upright wall (image top = top of the wall, z = 0), 'xz' = floor (image top = north, y = 0). Default 'xy'. */
  plane?: 'xy' | 'xz';
  /** restrict to these block ids */
  subset?: readonly string[];
  /** also allow transparent-flagged cubes (default false) */
  allowTransparent?: boolean;
  /** pixels with alpha below this become air (default 128) */
  alphaThreshold?: number;
}

/**
 * Maps every pixel to the nearest full-cube block colour in CIELAB. `rgba` is w*h*4 bytes (ImageData
 * layout). Returns a 1-block-thick grid.
 */
export function imageToPixelArt(
  rgba: ArrayLike<number>,
  w: number,
  h: number,
  blocksPalette: readonly BlockInfo[],
  options: PixelArtOptions = {},
): BlockGrid {
  if (rgba.length < w * h * 4) throw new Error('rgba is smaller than w*h*4');
  const matcher = new ColorMatcher(blocksPalette, options);
  if (matcher.size === 0) throw new Error('no candidate blocks (need cube blocks with a colour)');
  const tw = Math.max(1, Math.trunc(options.width ?? w));
  const th = Math.max(1, Math.trunc(options.height ?? Math.max(1, Math.round((h * tw) / w))));
  const plane = options.plane ?? 'xy';
  const threshold = options.alphaThreshold ?? 128;
  const px = resampleRgba(rgba, w, h, tw, th);
  const size: Vec3 = plane === 'xy' ? [tw, th, 1] : [tw, 1, th];
  const voxels = new Uint16Array(checkVolume(size, 'pixel art'));
  const pb = new PaletteBuilder();
  const candToPal = new Int32Array(matcher.size).fill(-1);
  const floyd = options.dither === 'floyd';

  for (let y = 0; y < th; y++) {
    for (let x = 0; x < tw; x++) {
      const o = (y * tw + x) * 4;
      if (px[o + 3] < threshold) continue;
      const r = px[o], g = px[o + 1], b = px[o + 2];
      const c = matcher.nearest(r, g, b);
      let pi = candToPal[c];
      if (pi < 0) {
        pi = pb.intern(matcher.ids[c]);
        candToPal[c] = pi;
      }
      const vi = plane === 'xy' ? x + tw * (th - 1 - y) : x + tw * y;
      voxels[vi] = pi;
      if (floyd) {
        const er = r - matcher.rgb[c * 3], eg = g - matcher.rgb[c * 3 + 1], eb = b - matcher.rgb[c * 3 + 2];
        diffuse(px, tw, th, x + 1, y, er, eg, eb, 7 / 16);
        diffuse(px, tw, th, x - 1, y + 1, er, eg, eb, 3 / 16);
        diffuse(px, tw, th, x, y + 1, er, eg, eb, 5 / 16);
        diffuse(px, tw, th, x + 1, y + 1, er, eg, eb, 1 / 16);
      }
    }
  }
  return { origin: [0, 0, 0], size, palette: pb.list, voxels };
}

function diffuse(px: Float32Array, w: number, h: number, x: number, y: number, er: number, eg: number, eb: number, k: number): void {
  if (x < 0 || y < 0 || x >= w || y >= h) return;
  const o = (y * w + x) * 4;
  if (px[o + 3] <= 0) return;
  px[o] += er * k;
  px[o + 1] += eg * k;
  px[o + 2] += eb * k;
}

// ---------------------------------------------------------------------------------------------
// heightmap -> terrain
// ---------------------------------------------------------------------------------------------

export interface TerrainLayer {
  block: string;
  /** this layer covers heights up to this fraction (0..1); layers are sorted ascending, the last one catches the rest */
  maxFraction: number;
}

export interface TerrainOptions {
  /** blocks tall for a white pixel */
  maxHeight: number;
  layers?: TerrainLayer[];
  /** result width in blocks (default: image width); the depth keeps the aspect ratio */
  width?: number;
  /** every column is at least this tall (default 1; 0 lets black pixels be holes) */
  minHeight?: number;
  /**
   * What maxFraction is a fraction of: 'maxHeight' (absolute altitude bands: sand low, snow high; default) or
   * 'column' (each column's own height: stone at the bottom, grass on top).
   */
  fractionOf?: 'maxHeight' | 'column';
  /** white = low (default false) */
  invert?: boolean;
}

/**
 * Builds terrain from a grayscale (w*h bytes) or RGBA (w*h*4 bytes, Rec.709 luminance) heightmap.
 * Image top = north (z = 0). Returns a grid y-tall as the highest column.
 */
export function heightmapToTerrain(data: ArrayLike<number>, w: number, h: number, options: TerrainOptions): BlockGrid {
  const gray = new Float32Array(w * h);
  if (data.length >= w * h * 4) {
    for (let i = 0, j = 0; i < gray.length; i++, j += 4) gray[i] = 0.2126 * data[j] + 0.7152 * data[j + 1] + 0.0722 * data[j + 2];
  } else if (data.length >= w * h) {
    for (let i = 0; i < gray.length; i++) gray[i] = data[i];
  } else {
    throw new Error('heightmap data must be w*h (gray) or w*h*4 (rgba) values');
  }
  const maxH = Math.max(1, Math.trunc(options.maxHeight));
  const tw = Math.max(1, Math.trunc(options.width ?? w));
  const td = Math.max(1, Math.round((h * tw) / w));
  // resample (area average)
  const hm = new Float32Array(tw * td);
  for (let ty = 0; ty < td; ty++) {
    const y0 = Math.min(h - 1, Math.floor((ty * h) / td));
    const y1 = Math.min(h, Math.max(y0 + 1, Math.ceil(((ty + 1) * h) / td)));
    for (let tx = 0; tx < tw; tx++) {
      const x0 = Math.min(w - 1, Math.floor((tx * w) / tw));
      const x1 = Math.min(w, Math.max(x0 + 1, Math.ceil(((tx + 1) * w) / tw)));
      let s = 0, n = 0;
      for (let y = y0; y < y1; y++) for (let x = x0; x < x1; x++, n++) s += gray[y * w + x];
      hm[ty * tw + tx] = s / n;
    }
  }
  const minH = Math.max(0, Math.trunc(options.minHeight ?? 1));
  const heights = new Int32Array(tw * td);
  let top = 0;
  for (let i = 0; i < heights.length; i++) {
    let v = hm[i] / 255;
    if (options.invert) v = 1 - v;
    let hh = Math.round(v * maxH);
    if (hh < minH) hh = minH;
    if (hh > maxH) hh = maxH;
    heights[i] = hh;
    if (hh > top) top = hh;
  }
  if (top === 0) return emptyGrid();
  const layers = (options.layers && options.layers.length > 0 ? options.layers : [{ block: 'minecraft:stone', maxFraction: 1 }])
    .slice()
    .sort((a, b) => a.maxFraction - b.maxFraction);
  const pb = new PaletteBuilder();
  const layerIdx = layers.map((l) => pb.intern(l.block));
  const limits = layers.map((l) => l.maxFraction);
  const nL = layers.length;
  const voxels = new Uint16Array(checkVolume([tw, top, td], 'terrain'));
  const column = options.fractionOf === 'column';
  const sxz = tw * td;
  for (let z = 0; z < td; z++) {
    for (let x = 0; x < tw; x++) {
      const hh = heights[z * tw + x];
      const denom = column ? hh : maxH;
      let li = 0;
      for (let y = 0; y < hh; y++) {
        const f = (y + 1) / denom;
        while (li < nL - 1 && f > limits[li] + 1e-9) li++;
        voxels[x + tw * z + sxz * y] = layerIdx[li];
      }
    }
  }
  return { origin: [0, 0, 0], size: [tw, top, td], palette: pb.list, voxels };
}

// ---------------------------------------------------------------------------------------------
// OBJ -> voxels
// ---------------------------------------------------------------------------------------------

export interface ObjOptions {
  /** voxels along the longest side of the mesh (default 64) */
  resolution?: number;
  /** true: surface shell only. false (default): the closed interior is filled. */
  hollow?: boolean;
  /** block for the whole model, or when no material colouring applies (default 'minecraft:stone') */
  block?: string;
  /** .mtl text; with blocksPalette each material's diffuse colour (Kd) picks the nearest block */
  mtlText?: string;
  blocksPalette?: readonly BlockInfo[];
  /** treat Z as up (Blender/CAD exports): (x, y, z) -> (x, z, -y) */
  zUp?: boolean;
  subset?: readonly string[];
}

interface ParsedObj {
  verts: Float64Array; // x,y,z triples
  tris: Int32Array; // vertex index triples
  triMat: Uint16Array; // material slot per triangle
  materials: string[]; // slot 0 = '' (none)
}

/** Parses vertices, faces (fan-triangulated, negative indices supported) and usemtl names. */
export function parseObj(text: string): ParsedObj {
  const v: number[] = [];
  const t: number[] = [];
  const tm: number[] = [];
  const materials: string[] = [''];
  const matSlot = new Map<string, number>([['', 0]]);
  let cur = 0;
  let pos = 0;
  const n = text.length;
  while (pos < n) {
    let end = text.indexOf('\n', pos);
    if (end < 0) end = n;
    const c0 = text.charCodeAt(pos);
    const c1 = text.charCodeAt(pos + 1);
    if (c0 === 118 /* v */ && c1 === 32) {
      const parts = text.slice(pos + 2, end).trim().split(/\s+/);
      v.push(parseFloat(parts[0]), parseFloat(parts[1]), parseFloat(parts[2]));
    } else if (c0 === 102 /* f */ && c1 === 32) {
      const parts = text.slice(pos + 2, end).trim().split(/\s+/);
      const nv = v.length / 3;
      const idx: number[] = [];
      for (let k = 0; k < parts.length; k++) {
        const i = parseInt(parts[k], 10);
        if (Number.isNaN(i)) continue;
        idx.push(i < 0 ? nv + i : i - 1);
      }
      for (let k = 1; k + 1 < idx.length; k++) {
        t.push(idx[0], idx[k], idx[k + 1]);
        tm.push(cur);
      }
    } else if (c0 === 117 /* u */ && text.startsWith('usemtl ', pos)) {
      const name = text.slice(pos + 7, end).trim();
      let s = matSlot.get(name);
      if (s === undefined) {
        s = materials.length;
        materials.push(name);
        matSlot.set(name, s);
      }
      cur = s;
    }
    pos = end + 1;
  }
  return { verts: Float64Array.from(v), tris: Int32Array.from(t), triMat: Uint16Array.from(tm), materials };
}

/** Diffuse colours (0..255) per material name from .mtl text. */
export function parseMtl(text: string): Map<string, [number, number, number]> {
  const out = new Map<string, [number, number, number]>();
  let name = '';
  for (const raw of text.split('\n')) {
    const line = raw.trim();
    if (line.startsWith('newmtl ')) name = line.slice(7).trim();
    else if (line.startsWith('Kd ') && name) {
      const p = line.slice(3).trim().split(/\s+/).map(parseFloat);
      if (p.length >= 3 && p.every((x) => !Number.isNaN(x))) {
        out.set(name, [Math.round(p[0] * 255), Math.round(p[1] * 255), Math.round(p[2] * 255)]);
      }
    }
  }
  return out;
}

// triangle in voxel space: 9 values
const T = new Float64Array(9);

/**
 * Triangle / axis-aligned box overlap (Akenine-Moeller separating axis test, touching counts as overlap).
 * The triangle is read from T (box-relative coordinates: the box centre is the origin).
 */
function triBoxOverlap(hx: number, hy: number, hz: number): boolean {
  const v0x = T[0], v0y = T[1], v0z = T[2], v1x = T[3], v1y = T[4], v1z = T[5], v2x = T[6], v2y = T[7], v2z = T[8];
  const e0x = v1x - v0x, e0y = v1y - v0y, e0z = v1z - v0z;
  const e1x = v2x - v1x, e1y = v2y - v1y, e1z = v2z - v1z;
  const e2x = v0x - v2x, e2y = v0y - v2y, e2z = v0z - v2z;
  let p0: number, p1: number, p2: number, mn: number, mx: number, rad: number;
  let fex: number, fey: number, fez: number;

  // edge 0
  fex = Math.abs(e0x); fey = Math.abs(e0y); fez = Math.abs(e0z);
  p0 = e0z * v0y - e0y * v0z; p2 = e0z * v2y - e0y * v2z;
  mn = p0 < p2 ? p0 : p2; mx = p0 < p2 ? p2 : p0; rad = fez * hy + fey * hz;
  if (mn > rad || mx < -rad) return false;
  p0 = -e0z * v0x + e0x * v0z; p2 = -e0z * v2x + e0x * v2z;
  mn = p0 < p2 ? p0 : p2; mx = p0 < p2 ? p2 : p0; rad = fez * hx + fex * hz;
  if (mn > rad || mx < -rad) return false;
  p1 = e0y * v1x - e0x * v1y; p2 = e0y * v2x - e0x * v2y;
  mn = p1 < p2 ? p1 : p2; mx = p1 < p2 ? p2 : p1; rad = fey * hx + fex * hy;
  if (mn > rad || mx < -rad) return false;

  // edge 1
  fex = Math.abs(e1x); fey = Math.abs(e1y); fez = Math.abs(e1z);
  p0 = e1z * v0y - e1y * v0z; p2 = e1z * v2y - e1y * v2z;
  mn = p0 < p2 ? p0 : p2; mx = p0 < p2 ? p2 : p0; rad = fez * hy + fey * hz;
  if (mn > rad || mx < -rad) return false;
  p0 = -e1z * v0x + e1x * v0z; p2 = -e1z * v2x + e1x * v2z;
  mn = p0 < p2 ? p0 : p2; mx = p0 < p2 ? p2 : p0; rad = fez * hx + fex * hz;
  if (mn > rad || mx < -rad) return false;
  p0 = e1y * v0x - e1x * v0y; p1 = e1y * v1x - e1x * v1y;
  mn = p0 < p1 ? p0 : p1; mx = p0 < p1 ? p1 : p0; rad = fey * hx + fex * hy;
  if (mn > rad || mx < -rad) return false;

  // edge 2
  fex = Math.abs(e2x); fey = Math.abs(e2y); fez = Math.abs(e2z);
  p0 = e2z * v0y - e2y * v0z; p1 = e2z * v1y - e2y * v1z;
  mn = p0 < p1 ? p0 : p1; mx = p0 < p1 ? p1 : p0; rad = fez * hy + fey * hz;
  if (mn > rad || mx < -rad) return false;
  p0 = -e2z * v0x + e2x * v0z; p1 = -e2z * v1x + e2x * v1z;
  mn = p0 < p1 ? p0 : p1; mx = p0 < p1 ? p1 : p0; rad = fez * hx + fex * hz;
  if (mn > rad || mx < -rad) return false;
  p1 = e2y * v1x - e2x * v1y; p2 = e2y * v2x - e2x * v2y;
  mn = p1 < p2 ? p1 : p2; mx = p1 < p2 ? p2 : p1; rad = fey * hx + fex * hy;
  if (mn > rad || mx < -rad) return false;

  // box axes
  mn = Math.min(v0x, v1x, v2x); mx = Math.max(v0x, v1x, v2x);
  if (mn > hx || mx < -hx) return false;
  mn = Math.min(v0y, v1y, v2y); mx = Math.max(v0y, v1y, v2y);
  if (mn > hy || mx < -hy) return false;
  mn = Math.min(v0z, v1z, v2z); mx = Math.max(v0z, v1z, v2z);
  if (mn > hz || mx < -hz) return false;

  // triangle plane
  const nx = e0y * e1z - e0z * e1y, ny = e0z * e1x - e0x * e1z, nz = e0x * e1y - e0y * e1x;
  const r = hx * Math.abs(nx) + hy * Math.abs(ny) + hz * Math.abs(nz);
  const d = nx * v0x + ny * v0y + nz * v0z;
  return Math.abs(d) <= r;
}

/**
 * Voxelizes a triangle mesh. The longest side of the mesh gets `resolution` voxels (cubic voxels). Every
 * voxel touched by a triangle is part of the surface (conservative voxelization, so the shell is watertight
 * for 6-connected filling); unless `hollow`, the enclosed interior is filled.
 */
export function objToVoxels(objText: string, options: ObjOptions = {}): BlockGrid {
  const obj = parseObj(objText);
  const nV = obj.verts.length / 3;
  const nT = obj.tris.length / 3;
  if (nV === 0 || nT === 0) return emptyGrid();
  const res = Math.max(1, Math.trunc(options.resolution ?? 64));

  // optional up-axis swap, bounds
  const vx = new Float64Array(nV), vy = new Float64Array(nV), vz = new Float64Array(nV);
  for (let i = 0; i < nV; i++) {
    const x = obj.verts[i * 3], y = obj.verts[i * 3 + 1], z = obj.verts[i * 3 + 2];
    if (options.zUp) {
      vx[i] = x;
      vy[i] = z;
      vz[i] = -y;
    } else {
      vx[i] = x;
      vy[i] = y;
      vz[i] = z;
    }
  }
  let minX = Infinity, minY = Infinity, minZ = Infinity, maxX = -Infinity, maxY = -Infinity, maxZ = -Infinity;
  for (let i = 0; i < nV; i++) {
    if (vx[i] < minX) minX = vx[i];
    if (vx[i] > maxX) maxX = vx[i];
    if (vy[i] < minY) minY = vy[i];
    if (vy[i] > maxY) maxY = vy[i];
    if (vz[i] < minZ) minZ = vz[i];
    if (vz[i] > maxZ) maxZ = vz[i];
  }
  const ext = Math.max(maxX - minX, maxY - minY, maxZ - minZ);
  const vs = ext > 0 ? ext / res : 1;
  const inv = 1 / vs;
  const nx = Math.max(1, Math.ceil((maxX - minX) * inv - 1e-6));
  const ny = Math.max(1, Math.ceil((maxY - minY) * inv - 1e-6));
  const nz = Math.max(1, Math.ceil((maxZ - minZ) * inv - 1e-6));
  const vox = new Uint16Array(checkVolume([nx, ny, nz], 'voxelized mesh'));

  const EPS = 1e-7;
  const H = 0.5 + EPS;
  for (let t = 0; t < nT; t++) {
    const a = obj.tris[t * 3], b = obj.tris[t * 3 + 1], c = obj.tris[t * 3 + 2];
    if (a < 0 || b < 0 || c < 0 || a >= nV || b >= nV || c >= nV) continue;
    // voxel space
    const ax = (vx[a] - minX) * inv, ay = (vy[a] - minY) * inv, az = (vz[a] - minZ) * inv;
    const bx = (vx[b] - minX) * inv, by = (vy[b] - minY) * inv, bz = (vz[b] - minZ) * inv;
    const cx = (vx[c] - minX) * inv, cy = (vy[c] - minY) * inv, cz = (vz[c] - minZ) * inv;
    // normal
    const e0x = bx - ax, e0y = by - ay, e0z = bz - az, e1x = cx - ax, e1y = cy - ay, e1z = cz - az;
    let nrx = e0y * e1z - e0z * e1y, nry = e0z * e1x - e0x * e1z, nrz = e0x * e1y - e0y * e1x;
    const len = Math.hypot(nrx, nry, nrz);
    if (len < 1e-12) continue; // degenerate
    nrx /= len; nry /= len; nrz /= len;
    const rPlane = H * (Math.abs(nrx) + Math.abs(nry) + Math.abs(nrz));
    const i0 = Math.max(0, Math.floor(Math.min(ax, bx, cx) - EPS)), i1 = Math.min(nx - 1, Math.floor(Math.max(ax, bx, cx) + EPS));
    const j0 = Math.max(0, Math.floor(Math.min(ay, by, cy) - EPS)), j1 = Math.min(ny - 1, Math.floor(Math.max(ay, by, cy) + EPS));
    const k0 = Math.max(0, Math.floor(Math.min(az, bz, cz) - EPS)), k1 = Math.min(nz - 1, Math.floor(Math.max(az, bz, cz) + EPS));
    const slot = obj.triMat[t] + 1;
    for (let k = k0; k <= k1; k++) {
      for (let j = j0; j <= j1; j++) {
        // plane distance of the voxel centre is linear in i: d(i) = dBase + nrx * i
        const dBase = nrx * (0.5 - ax) + nry * (j + 0.5 - ay) + nrz * (k + 0.5 - az);
        let lo = i0, hi = i1;
        if (Math.abs(nrx) < 1e-12) {
          if (Math.abs(dBase) > rPlane) continue;
        } else {
          const s1 = (-rPlane - dBase) / nrx, s2 = (rPlane - dBase) / nrx;
          const l = Math.ceil(Math.min(s1, s2) - 1e-9), h = Math.floor(Math.max(s1, s2) + 1e-9);
          if (l > lo) lo = l;
          if (h < hi) hi = h;
        }
        for (let i = lo; i <= hi; i++) {
          const ox = i + 0.5, oy = j + 0.5, oz = k + 0.5;
          T[0] = ax - ox; T[1] = ay - oy; T[2] = az - oz;
          T[3] = bx - ox; T[4] = by - oy; T[5] = bz - oz;
          T[6] = cx - ox; T[7] = cy - oy; T[8] = cz - oz;
          if (triBoxOverlap(H, H, H)) vox[i + nx * (k + nz * j)] = slot;
        }
      }
    }
  }

  // material slot -> block
  const defaultBlock = options.block ?? 'minecraft:stone';
  const slotBlock: string[] = new Array(obj.materials.length + 1);
  slotBlock[0] = defaultBlock;
  slotBlock[1] = defaultBlock;
  if (options.mtlText && options.blocksPalette) {
    const kd = parseMtl(options.mtlText);
    const matcher = new ColorMatcher(options.blocksPalette, { subset: options.subset });
    for (let s = 1; s < obj.materials.length; s++) {
      const col = kd.get(obj.materials[s]);
      slotBlock[s + 1] = col && matcher.size > 0 ? matcher.ids[matcher.nearest(col[0], col[1], col[2])] : defaultBlock;
    }
  } else {
    for (let s = 1; s < obj.materials.length; s++) slotBlock[s + 1] = defaultBlock;
  }

  // fill the interior with the most common surface block
  let fillSlot = 1;
  if (!options.hollow) {
    const counts = new Uint32Array(obj.materials.length + 2);
    for (let i = 0; i < vox.length; i++) counts[vox[i]]++;
    let bestN = 0;
    for (let s = 1; s < counts.length; s++) {
      if (counts[s] > bestN) {
        bestN = counts[s];
        fillSlot = s;
      }
    }
    const ext6 = exteriorAir(vox, nx, ny, nz);
    for (let i = 0; i < vox.length; i++) if (vox[i] === 0 && !ext6[i]) vox[i] = fillSlot;
  }

  const pb = new PaletteBuilder();
  const slotPal = new Uint16Array(slotBlock.length);
  for (let s = 1; s < slotBlock.length; s++) slotPal[s] = pb.intern(slotBlock[s]);
  for (let i = 0; i < vox.length; i++) {
    const v = vox[i];
    if (v !== 0) vox[i] = slotPal[v];
  }
  return { origin: [0, 0, 0], size: [nx, ny, nz], palette: pb.list, voxels: vox };
}
