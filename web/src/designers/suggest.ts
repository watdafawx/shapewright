// Palette-aware helpers: pick the five slot blocks from a colour source, extract colours from images,
// and read slot colours back. Uses the CIELAB / HSL maths of src/palette (suggester.ts, surface.ts).
import { catalogVersion, rgbOf } from '../palette/blocks';
import type { BlockInfo } from '../palette/blocks';
import { MIN_DIFFERENCE, distance, lab, lch } from '../palette/suggester';
import { EXCLUDE_FRAGMENTS, LIGHT_BLOCKS, rgbToHsl } from '../palette/surface';
import { JavaRandom } from '../palette/javaRandom';
import { themes } from './themes';

export type SuggestMode = 'harmony' | 'image' | 'monochrome' | 'contrast';
export type SlotBlocks = [string, string, string, string, string];
export interface SuggestOptions {
  /** Slot index (0 Base .. 4 Accent) -> blockstate string kept verbatim; locked blocks also anchor the colours. */
  lockedSlots?: Record<number, string>;
  mode: SuggestMode;
  /** 0 (default) = best matches; non-zero picks among the closest few, deterministically. */
  seed?: number;
}
export type SuggestSource = { colors: number[] } | { blocks: string[] };
type Vec3 = [number, number, number];

const stripState = (id: string): string => { const i = id.indexOf('['); return i < 0 ? id : id.slice(0, i); };
const withNs = (id: string): string => (id.includes(':') ? id : `minecraft:${id}`);

// ---------------------------------------------------------------------------------------------- catalog cache
interface Pool { v: number; ids: string[]; labs: Float64Array; byId: Map<string, BlockInfo>; lightIdx: number[] }
const pools = new WeakMap<readonly BlockInfo[], Pool>();

function preferredId(a: string, b: string): string {
  const va = a.startsWith('minecraft:'), vb = b.startsWith('minecraft:');
  if (va !== vb) return va ? a : b;
  const pa = a.slice(a.indexOf(':') + 1), pb = b.slice(b.indexOf(':') + 1);
  return pa.length < pb.length || (pa.length === pb.length && a <= b) ? a : b;
}
function poolOf(catalog: readonly BlockInfo[]): Pool {
  let p = pools.get(catalog);
  if (p && p.v === catalogVersion()) return p;
  const byId = new Map<string, BlockInfo>();
  for (const b of catalog) byId.set(b.id, b);
  const byTex = new Map<number, string>();
  const candidates: BlockInfo[] = [];
  for (const b of catalog) {
    if (b.shape !== 'cube' || !b.solid || b.transparent) continue;
    const path = b.id.slice(b.id.indexOf(':') + 1);
    if (EXCLUDE_FRAGMENTS.some(f => path.includes(f)) && !LIGHT_BLOCKS.includes(b.id)) continue;
    candidates.push(b);
    const cur = byTex.get(b.tex.side);
    byTex.set(b.tex.side, cur === undefined ? b.id : preferredId(cur, b.id));
  }
  const kept = candidates.filter(b => byTex.get(b.tex.side) === b.id || LIGHT_BLOCKS.includes(b.id)).sort((x, y) => (x.id < y.id ? -1 : 1));
  const labs = new Float64Array(kept.length * 3), ids: string[] = [], lightIdx: number[] = [];
  kept.forEach((b, i) => {
    const l = lab(rgbOf(b.color)); labs[i * 3] = l[0]; labs[i * 3 + 1] = l[1]; labs[i * 3 + 2] = l[2];
    ids.push(b.id); if (LIGHT_BLOCKS.includes(b.id)) lightIdx.push(i);
  });
  p = { v: catalogVersion(), ids, labs, byId, lightIdx };
  pools.set(catalog, p);
  return p;
}

/** RGB (0xRRGGBB) of each slot block, grey 0x808080 for blocks missing from the catalog. */
export function slotColors(slotBlocks: readonly string[], catalog: readonly BlockInfo[]): number[] {
  const byId = poolOf(catalog).byId;
  return slotBlocks.map(s => { const b = byId.get(withNs(stripState(s))); return b ? rgbOf(b.color) : 0x808080; });
}

// ---------------------------------------------------------------------------------------------- colour maths
function hslToRgb(h: number, s: number, l: number): number {
  h = ((h % 360) + 360) % 360; s = Math.max(0, Math.min(1, s)); l = Math.max(0, Math.min(1, l));
  const c = (1 - Math.abs(2 * l - 1)) * s, x = c * (1 - Math.abs(((h / 60) % 2) - 1)), m = l - c / 2;
  const [r, g, b] = h < 60 ? [c, x, 0] : h < 120 ? [x, c, 0] : h < 180 ? [0, c, x] : h < 240 ? [0, x, c] : h < 300 ? [x, 0, c] : [c, 0, x];
  return (Math.round((r + m) * 255) << 16) | (Math.round((g + m) * 255) << 8) | Math.round((b + m) * 255);
}
function labOfLch(l: number, c: number, h: number): Vec3 {
  const r = (h * Math.PI) / 180;
  return [Math.max(0, Math.min(100, l)), c * Math.cos(r), c * Math.sin(r)];
}
const wrap = (h: number): number => ((h % 360) + 360) % 360;
const clampL = (l: number): number => Math.max(8, Math.min(95, l));
const targetHsl = (h: number, s: number, l: number): Vec3 => lab(hslToRgb(h, s, l));
const HARMONY_SCHEMES = [28, -28, 180, 150, -150, 120, 0] as const;

// ---------------------------------------------------------------------------------------------- suggestions
/**
 * Five blockstate strings [Base, Primary, Secondary, Trim, Accent] for a colour source.
 * - harmony: the first colour anchors a harmonious HSL scheme like SurfacePaletteGenerator (second colour = primary hue).
 * - image: the source colours (most frequent first) are matched slot by slot (dominant -> Primary, neutral -> Base, ...).
 * - monochrome: one hue, a lightness ramp, a light-emitting accent.
 * - contrast: light base, dark trim, complementary accent.
 * Locked slots are returned untouched and act as anchors. Blocks are full opaque cubes from the catalog.
 */
export function suggestSlotBlocks(source: SuggestSource, catalog: readonly BlockInfo[], opts: SuggestOptions): SlotBlocks {
  const pool = poolOf(catalog);
  const out: string[] = themes[0].blocks.slice();
  const locked = new Set<number>();
  for (const [k, v] of Object.entries(opts.lockedSlots ?? {})) {
    const i = Number(k);
    if (Number.isInteger(i) && i >= 0 && i < 5 && typeof v === 'string' && v.length > 0) { out[i] = v; locked.add(i); }
  }
  const n = pool.ids.length;
  if (n === 0) return out as SlotBlocks;

  // anchors: locked blocks first (in slot order Primary, Base, ...), then the source colours
  const anchors: Vec3[] = [];
  const lockedLab = (i: number): Vec3 | null => {
    const b = pool.byId.get(withNs(stripState(out[i])));
    return b ? lab(rgbOf(b.color)) : null;
  };
  const used = new Set<string>();
  for (const i of locked) used.add(withNs(stripState(out[i])));
  const sourceLabs: Vec3[] = [];
  if ('colors' in source) for (const c of source.colors) sourceLabs.push(lab(c & 0xffffff));
  else for (const id of source.blocks) { const b = pool.byId.get(withNs(stripState(id))); if (b) sourceLabs.push(lab(rgbOf(b.color))); }
  for (const i of [1, 0, 2, 3, 4]) if (locked.has(i)) { const l = lockedLab(i); if (l) anchors.push(l); }
  anchors.push(...sourceLabs);
  if (anchors.length === 0) anchors.push(lab(0x7a7a7a));

  const rng = opts.seed ? new JavaRandom(opts.seed) : null;
  const picked: Vec3[] = [];
  for (const i of locked) { const l = lockedLab(i); if (l) picked.push(l); }

  const pick = (target: Vec3, onlyLights = false): string | null => {
    const best: number[] = [], bestD: number[] = [], keep = rng ? 4 : 1;
    const scan = (idx: number, strict: boolean): void => {
      if (used.has(pool.ids[idx])) return;
      const l: Vec3 = [pool.labs[idx * 3], pool.labs[idx * 3 + 1], pool.labs[idx * 3 + 2]];
      if (strict) for (const p of picked) if (distance(l, p) < MIN_DIFFERENCE) return;
      const d = distance(target, l);
      let at = 0;
      while (at < bestD.length && bestD[at] <= d) at++;
      if (at < keep) { best.splice(at, 0, idx); bestD.splice(at, 0, d); if (best.length > keep) { best.pop(); bestD.pop(); } }
    };
    for (const strict of [true, false]) {
      if (onlyLights) for (const idx of pool.lightIdx) scan(idx, strict); else for (let idx = 0; idx < n; idx++) scan(idx, strict);
      if (best.length) break;
    }
    if (!best.length) return null;
    let at = 0;
    if (rng) {
      let total = 0; for (let i = 0; i < best.length; i++) total += 1 / (i + 1);
      let r = rng.nextDouble() * total;
      for (let i = 0; i < best.length; i++) { r -= 1 / (i + 1); if (r <= 0) { at = i; break; } at = i; }
    }
    return pool.ids[best[at]];
  };
  const fill = (slot: number, target: Vec3, accent = false): void => {
    if (locked.has(slot)) return;
    let id = pick(target);
    if (accent && pool.lightIdx.length) {
      const light = pick(target, true);
      if (light && (!id || distance(target, labOfId(pool, light)) <= distance(target, labOfId(pool, id)) + 18)) id = light;
    }
    if (!id) return;
    out[slot] = id; used.add(id); picked.push(labOfId(pool, id));
  };

  const a0 = lch(anchors[0]);
  switch (opts.mode) {
    case 'harmony': {
      // Mirrors SurfacePaletteGenerator: first anchor = base hue, second (or a harmony shift) = primary hue.
      const toHsl = (l: Vec3): Vec3 => rgbToHsl(labToRgb(l));
      const A = toHsl(anchors[0]), B = anchors.length >= 2 ? toHsl(anchors[1]) : null;
      const shift = HARMONY_SCHEMES[rng ? new JavaRandom(opts.seed ?? 1).nextInt(HARMONY_SCHEMES.length) : 0];
      const pH = B ? B[0] : wrap(A[0] + shift), pS = B ? B[1] : Math.max(0.28, Math.min(0.75, A[1] + 0.25)), pL = B ? B[2] : A[2] > 0.55 ? 0.42 : 0.62;
      fill(1, targetHsl(pH, pS, pL));
      const bL = pL > 0.52 ? 0.34 : 0.74;
      fill(0, targetHsl(A[0], Math.min(0.3, A[1] * 0.6), bL));
      const e0 = out[0], e1 = out[1];
      const c0 = rgbToHsl(slotRgb(pool, e0)), c1 = rgbToHsl(slotRgb(pool, e1));
      let dh = c1[0] - c0[0]; if (dh > 180) dh -= 360; if (dh < -180) dh += 360;
      fill(2, targetHsl(wrap(c0[0] + dh * 0.5), (c0[1] + c1[1]) * 0.5, (c0[2] + c1[2]) * 0.5));
      const avgL = (c0[2] + c1[2]) * 0.5;
      fill(3, targetHsl(pH, Math.min(0.35, c1[1] * 0.5), avgL > 0.48 ? 0.24 : 0.84));
      fill(4, targetHsl(wrap(pH + 180), 0.72, 0.72), true);
      break;
    }
    case 'image': {
      const lchs = anchors.map(lch);
      // primary: the most chromatic of the three most frequent colours
      let pi = 0;
      for (let i = 1; i < Math.min(3, lchs.length); i++) if (lchs[i][1] > lchs[pi][1] + 6) pi = i;
      const prim = lchs[pi];
      const rest = lchs.filter((_, i) => i !== pi);
      const neutral = rest.length ? rest.reduce((m, c) => (c[1] < m[1] ? c : m)) : null;
      fill(1, anchors[pi]);
      const baseT: Vec3 = neutral && Math.abs(neutral[0] - prim[0]) > 12 ? labOfLch(neutral[0], neutral[1], neutral[2])
        : labOfLch(prim[0] > 55 ? Math.max(18, prim[0] - 30) : Math.min(90, prim[0] + 30), prim[1] * 0.3, prim[2]);
      fill(0, baseT);
      const second = rest.filter(c => c !== neutral).sort((x, y) => y[1] - x[1])[0];
      fill(2, second ? labOfLch(second[0], second[1], second[2]) : labOfLch((prim[0] + baseT[0]) / 2, prim[1] * 0.7, prim[2] + 20));
      const darkest = lchs.reduce((m, c) => (c[0] < m[0] ? c : m)), lightest = lchs.reduce((m, c) => (c[0] > m[0] ? c : m));
      fill(3, prim[0] > 50 ? labOfLch(Math.min(darkest[0], 28), Math.min(darkest[1], 14), darkest[2]) : labOfLch(Math.max(lightest[0], 80), Math.min(lightest[1], 14), lightest[2]));
      const vivid = rest.filter(c => c !== second && c !== neutral).sort((x, y) => y[1] - x[1])[0];
      fill(4, vivid ? labOfLch(Math.max(vivid[0], 60), vivid[1], vivid[2]) : labOfLch(78, Math.max(40, prim[1]), wrap(prim[2] + 180)), true);
      break;
    }
    case 'monochrome': {
      const c = Math.max(8, a0[1]);
      fill(1, labOfLch(52, c, a0[2]));
      fill(0, labOfLch(82, c * 0.5, a0[2]));
      fill(2, labOfLch(66, c * 0.75, a0[2]));
      fill(3, labOfLch(26, c * 0.6, a0[2]));
      fill(4, labOfLch(88, Math.max(30, c), a0[2]), true);
      break;
    }
    case 'contrast': {
      fill(1, anchors[0]);
      fill(0, labOfLch(88, 6, a0[2]));
      fill(3, labOfLch(16, 6, a0[2]));
      fill(2, labOfLch(clampL(a0[0] > 50 ? a0[0] - 22 : a0[0] + 22), Math.max(20, a0[1] * 0.8), a0[2] + 30));
      fill(4, labOfLch(72, Math.max(45, a0[1]), a0[2] + 180), true);
      break;
    }
    default: throw new RangeError(`Unknown suggest mode: ${String(opts.mode)}`);
  }
  return out as SlotBlocks;
}

function labOfId(pool: Pool, id: string): Vec3 {
  const i = pool.ids.indexOf(id);
  return [pool.labs[i * 3], pool.labs[i * 3 + 1], pool.labs[i * 3 + 2]];
}
function slotRgb(pool: Pool, id: string): number {
  const b = pool.byId.get(withNs(stripState(id)));
  return b ? rgbOf(b.color) : 0x808080;
}
function labToRgb(l: Vec3): number {
  const fy = (l[0] + 16) / 116, fx = fy + l[1] / 500, fz = fy - l[2] / 200;
  const inv = (t: number): number => (t > 0.206897 ? t * t * t : (t - 16 / 116) / 7.787);
  const x = inv(fx) * 0.95047, y = inv(fy), z = inv(fz) * 1.08883;
  const lin = [3.2406 * x - 1.5372 * y - 0.4986 * z, -0.9689 * x + 1.8758 * y + 0.0415 * z, 0.0557 * x - 0.204 * y + 1.057 * z];
  const enc = (c: number): number => Math.round(255 * Math.max(0, Math.min(1, c <= 0.0031308 ? 12.92 * c : 1.055 * Math.pow(c, 1 / 2.4) - 0.055)));
  return (enc(lin[0]) << 16) | (enc(lin[1]) << 8) | enc(lin[2]);
}

// ---------------------------------------------------------------------------------------------- image colours
/**
 * Dominant colours of an RGBA image (median cut, then a few k-means passes): at most k colours as 0xRRGGBB, most
 * frequent first. Transparent pixels (alpha < 128) are ignored; large images are sampled on a fixed stride.
 */
export function extractColors(rgba: Uint8ClampedArray | Uint8Array, w: number, h: number, k: number): number[] {
  if (!Number.isInteger(w) || !Number.isInteger(h) || w < 1 || h < 1 || rgba.length < w * h * 4) throw new RangeError('rgba does not match w x h');
  if (!Number.isInteger(k) || k < 1 || k > 64) throw new RangeError('k must be an integer in 1..64');
  const total = w * h, stride = Math.max(1, Math.ceil(total / 16384));
  const R: number[] = [], G: number[] = [], B: number[] = [];
  for (let p = 0; p < total; p += stride) {
    const i = p * 4;
    if (rgba[i + 3] < 128) continue;
    R.push(rgba[i]); G.push(rgba[i + 1]); B.push(rgba[i + 2]);
  }
  const m = R.length;
  if (m === 0) return [];
  const ch = [Uint8Array.from(R), Uint8Array.from(G), Uint8Array.from(B)];
  const idx = new Int32Array(m); for (let i = 0; i < m; i++) idx[i] = i;
  const boxes: { lo: number; hi: number }[] = [{ lo: 0, hi: m }];
  const range = (b: { lo: number; hi: number }): [number, number] => {
    let best = 0, bestR = -1;
    for (let c = 0; c < 3; c++) {
      let lo = 255, hi = 0;
      for (let i = b.lo; i < b.hi; i++) { const v = ch[c][idx[i]]; if (v < lo) lo = v; if (v > hi) hi = v; }
      if (hi - lo > bestR) { bestR = hi - lo; best = c; }
    }
    return [best, bestR];
  };
  while (boxes.length < k) {
    let pickAt = -1, pickScore = 0, pickCh = 0;
    for (let i = 0; i < boxes.length; i++) {
      const b = boxes[i];
      if (b.hi - b.lo < 2) continue;
      const [c, r] = range(b), score = r * Math.sqrt(b.hi - b.lo);
      if (r > 0 && score > pickScore) { pickScore = score; pickAt = i; pickCh = c; }
    }
    if (pickAt < 0) break;
    const b = boxes[pickAt], chan = ch[pickCh];
    idx.subarray(b.lo, b.hi).sort((p, q) => chan[p] - chan[q] || p - q);
    const mid = (b.lo + b.hi) >> 1;
    boxes.splice(pickAt, 1, { lo: b.lo, hi: mid }, { lo: mid, hi: b.hi });
  }
  const kk = boxes.length, cen = new Float64Array(kk * 3);
  boxes.forEach((b, j) => {
    for (let c = 0; c < 3; c++) { let s = 0; for (let i = b.lo; i < b.hi; i++) s += ch[c][idx[i]]; cen[j * 3 + c] = s / (b.hi - b.lo); }
  });
  const count = new Int32Array(kk), assign = new Int32Array(m);
  for (let iter = 0; iter < 4; iter++) {
    count.fill(0);
    const sum = new Float64Array(kk * 3);
    for (let i = 0; i < m; i++) {
      let bj = 0, bd = Infinity;
      for (let j = 0; j < kk; j++) {
        const dr = ch[0][i] - cen[j * 3], dg = ch[1][i] - cen[j * 3 + 1], db = ch[2][i] - cen[j * 3 + 2], d = dr * dr + dg * dg + db * db;
        if (d < bd) { bd = d; bj = j; }
      }
      assign[i] = bj; count[bj]++; sum[bj * 3] += ch[0][i]; sum[bj * 3 + 1] += ch[1][i]; sum[bj * 3 + 2] += ch[2][i];
    }
    for (let j = 0; j < kk; j++) if (count[j]) for (let c = 0; c < 3; c++) cen[j * 3 + c] = sum[j * 3 + c] / count[j];
  }
  const order = Array.from({ length: kk }, (_, j) => j).filter(j => count[j] > 0).sort((a, b) => count[b] - count[a] || a - b);
  const seen = new Set<number>(), colors: number[] = [];
  for (const j of order) {
    const rgb = (Math.round(cen[j * 3]) << 16) | (Math.round(cen[j * 3 + 1]) << 8) | Math.round(cen[j * 3 + 2]);
    if (!seen.has(rgb)) { seen.add(rgb); colors.push(rgb); }
  }
  return colors;
}
