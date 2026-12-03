/**
 * Exact port of PaletteSuggester.java (CIELAB D65 color-space palette suggestions).
 */

import { BlockColorCache, type Swatch } from './blocks.js';
import { JavaRandom } from './javaRandom.js';

export type { Swatch };

export type SuggestMode =
  | 'SHADES'
  | 'SIMILAR'
  | 'BLEND'
  | 'NEIGHBORS'
  | 'COMPLEMENT'
  | 'TRIAD'
  | 'CONTRAST'
  | 'SURPRISE';

export const SUGGEST_MODES: readonly SuggestMode[] = [
  'SHADES',
  'SIMILAR',
  'BLEND',
  'NEIGHBORS',
  'COMPLEMENT',
  'TRIAD',
  'CONTRAST',
  'SURPRISE',
];

/** Picked blocks must differ from each other by at least this much (CIE76 ΔE). */
export const MIN_DIFFERENCE = 4.0;
const REROLL_CHOICES = 4;

type Vec3 = [number, number, number];

const COMPLEMENT_VARIANTS: readonly [number, number][] = [
  [0, 180],
  [12, 0],
  [12, 180],
  [-12, 0],
  [-12, 180],
  [24, 0],
  [24, 180],
  [-24, 0],
];

const SURPRISE_MODES: readonly SuggestMode[] = ['SHADES', 'NEIGHBORS', 'COMPLEMENT', 'TRIAD'];

/**
 * Suggests a list of distinct block swatches using the given strategy.
 *
 * @param mode  suggestion strategy
 * @param start the palette's current blocks (first and last matter); must not be empty
 * @param all   every block to choose from
 * @param count desired palette length
 * @param seed  0 for the best matches, non-zero for a varied reroll
 */
export function suggest(
  mode: SuggestMode,
  start: readonly Swatch[],
  all: readonly Swatch[],
  count: number,
  seed: number | bigint = 0
): Swatch[] {
  if (start.length === 0) return [];
  const isZeroSeed = seed === 0 || seed === 0n;
  const rng = isZeroSeed ? null : new JavaRandom(seed);
  const first = start[0];

  if (mode === 'SURPRISE') {
    const r = rng ?? new JavaRandom(1);
    const colorful = all.filter((w) => lch(lab(w.rgb))[1] > 18);
    const pick = colorful.length === 0 ? first : colorful[r.nextInt(colorful.length)];
    const chosenMode = SURPRISE_MODES[r.nextInt(SURPRISE_MODES.length)];
    return suggest(chosenMode, [pick], all, count, r.nextLong() | 1n);
  }

  const s = lch(lab(first.rgb));
  const targets: Vec3[] = [];
  let pool: readonly Swatch[] = all;

  switch (mode) {
    case 'SIMILAR': {
      for (let i = 1; i < count; i++) targets.push(s);
      break;
    }
    case 'SHADES': {
      pool = family(first, all);
      let lo = 100;
      let hi = 0;
      for (let i = 0; i < pool.length; i++) {
        const l = lab(pool[i].rgb)[0];
        if (l < lo) lo = l;
        if (l > hi) hi = l;
      }
      const denom = Math.max(1, count - 1);
      for (let i = 0; i < count; i++) {
        targets.push([lo + ((hi - lo) * i) / denom, s[1], s[2]]);
      }
      break;
    }
    case 'BLEND': {
      const a = lab(first.rgb);
      const b = lab(start[start.length - 1].rgb);
      for (let i = 1; i < count - 1; i++) {
        const t = i / (count - 1);
        targets.push(lch([a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t]));
      }
      break;
    }
    case 'NEIGHBORS': {
      for (let i = 1; i < count; i++) {
        const step = 30.0 * Math.trunc((i + 1) / 2) * (i % 2 === 1 ? 1 : -1);
        targets.push([s[0], Math.max(s[1], 20), s[2] + step]);
      }
      break;
    }
    case 'COMPLEMENT': {
      for (let i = 0; i < count - 1; i++) {
        const v = COMPLEMENT_VARIANTS[i % COMPLEMENT_VARIANTS.length];
        targets.push([clampL(s[0] + v[0]), Math.max(s[1], 20), s[2] + v[1]]);
      }
      break;
    }
    case 'TRIAD': {
      for (let i = 1; i < count; i++) {
        const lightness = s[0] + Math.trunc(i / 3) * (i % 2 === 0 ? 12 : -12);
        targets.push([clampL(lightness), Math.max(s[1], 20), s[2] + 120 * (i % 3)]);
      }
      break;
    }
    case 'CONTRAST': {
      const denom = Math.max(1, count - 1);
      for (let i = 0; i < count; i++) {
        targets.push([15 + (75.0 * i) / denom, s[1] * 0.6, s[2]]);
      }
      break;
    }
  }

  const picked: Swatch[] = [];
  const startsWithSeed = mode !== 'SHADES' && mode !== 'CONTRAST';
  if (startsWithSeed) picked.push(first);

  for (let i = 0; i < targets.length; i++) {
    if (picked.length >= count) break;
    const tLab = labOf(targets[i]);
    let w = pickNear(tLab, pool, picked, rng);
    if (w === null && pool !== all) w = pickNear(tLab, all, picked, rng);
    if (w !== null) picked.push(w);
  }

  const last = start[start.length - 1];
  if (mode === 'BLEND' && count >= 2 && !picked.some((w) => w.id === last.id)) {
    picked.push(last);
  }
  if (mode === 'SHADES' || mode === 'CONTRAST') {
    picked.sort((a, b) => lab(a.rgb)[0] - lab(b.rgb)[0]);
  }
  return picked;
}

/**
 * Convenience wrapper using BlockColorCache.distinctColors() as the block pool.
 */
export function suggestFromBlocks(
  mode: SuggestMode,
  startIds: readonly string[],
  count: number,
  seed: number | bigint = 0
): Swatch[] {
  const all = BlockColorCache.swatches(true);
  const start: Swatch[] = startIds.map((id) => ({ id, rgb: BlockColorCache.colorOf(id) }));
  if (start.length === 0 && all.length > 0) start.push(all[0]);
  return suggest(mode, start, all, count, seed);
}

function pickNear(
  targetLab: Vec3,
  pool: readonly Swatch[],
  picked: readonly Swatch[],
  rng: JavaRandom | null
): Swatch | null {
  const used = new Set<string>();
  const pickedLabs: Vec3[] = [];
  for (let i = 0; i < picked.length; i++) {
    used.add(picked[i].id);
    pickedLabs.push(lab(picked[i].rgb));
  }

  const best: Swatch[] = [];
  const bestD: number[] = [];
  const keep = rng === null ? 1 : REROLL_CHOICES;

  for (let i = 0; i < pool.length; i++) {
    const w = pool[i];
    if (used.has(w.id)) continue;
    const l = lab(w.rgb);
    let tooClose = false;
    for (let j = 0; j < pickedLabs.length; j++) {
      if (distance(l, pickedLabs[j]) < MIN_DIFFERENCE) {
        tooClose = true;
        break;
      }
    }
    if (tooClose) continue;
    const d = distance(targetLab, l);
    let at = 0;
    while (at < bestD.length && bestD[at] <= d) at++;
    if (at < keep) {
      best.splice(at, 0, w);
      bestD.splice(at, 0, d);
      if (best.length > keep) {
        best.pop();
        bestD.pop();
      }
    }
  }

  if (best.length === 0) return null;
  if (rng === null) return best[0];

  let total = 0;
  for (let i = 0; i < best.length; i++) total += 1.0 / (i + 1);
  let r = rng.nextDouble() * total;
  for (let i = 0; i < best.length; i++) {
    r -= 1.0 / (i + 1);
    if (r <= 0) return best[i];
  }
  return best[best.length - 1];
}

function family(seed: Swatch, all: readonly Swatch[]): Swatch[] {
  const s = lch(lab(seed.rgb));
  const grey = s[1] < 12;
  const out: Swatch[] = [];
  for (let i = 0; i < all.length; i++) {
    const w = all[i];
    const c = lch(lab(w.rgb));
    const match = grey
      ? c[1] < 14
      : c[1] >= 8 && hueDistance(c[2], s[2]) < 28 && Math.abs(c[1] - s[1]) < 40;
    if (match) out.push(w);
  }
  return out;
}

function clampL(l: number): number {
  return Math.max(8, Math.min(95, l));
}

// ---------------------------------------------------------------------------
// Color math (sRGB -> CIELAB, D65) — identical constants to PaletteSuggester.java
// ---------------------------------------------------------------------------

export function lab(rgb: number): Vec3 {
  const r = linear(((rgb >> 16) & 0xff) / 255.0);
  const g = linear(((rgb >> 8) & 0xff) / 255.0);
  const b = linear((rgb & 0xff) / 255.0);
  const x = (0.4124 * r + 0.3576 * g + 0.1805 * b) / 0.95047;
  const y = 0.2126 * r + 0.7152 * g + 0.0722 * b;
  const z = (0.0193 * r + 0.1192 * g + 0.9505 * b) / 1.08883;
  const fx = f(x);
  const fy = f(y);
  const fz = f(z);
  return [116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz)];
}

/** Perceptual color distance (CIE76). */
export function distance(a: readonly [number, number, number], b: readonly [number, number, number]): number {
  const dl = a[0] - b[0];
  const da = a[1] - b[1];
  const db = a[2] - b[2];
  return Math.sqrt(dl * dl + da * da + db * db);
}

/** Lightness, chroma and hue (degrees) of a CIELAB color. */
export function lch(labColor: readonly [number, number, number]): Vec3 {
  const c = Math.hypot(labColor[1], labColor[2]);
  const h = (Math.atan2(labColor[2], labColor[1]) * 180) / Math.PI;
  return [labColor[0], c, h < 0 ? h + 360 : h];
}

function labOf(lchColor: Vec3): Vec3 {
  const h = (lchColor[2] * Math.PI) / 180;
  return [lchColor[0], lchColor[1] * Math.cos(h), lchColor[1] * Math.sin(h)];
}

function hueDistance(a: number, b: number): number {
  const d = Math.abs(a - b) % 360;
  return d > 180 ? 360 - d : d;
}

function linear(c: number): number {
  return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
}

function f(t: number): number {
  return t > 0.008856 ? Math.cbrt(t) : 7.787 * t + 16.0 / 116;
}
