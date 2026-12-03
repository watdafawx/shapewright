// Shared helpers for the web-only designer styles (no Java reference). Pure integer / typed-array maths.
export const EMPTY = -1, BASE = 0, PRIMARY = 1, SECONDARY = 2, TRIM = 3, ACCENT = 4;
export type Rows = Int32Array[];

/** 32-bit integer hash of three ints (deterministic, platform independent). */
export function hash32(a: number, b: number, seed: number): number {
  let h = (Math.imul(a | 0, 0x27d4eb2d) ^ Math.imul(b | 0, 0x165667b1) ^ Math.imul(seed | 0, 0x9e3779b1)) | 0;
  h = Math.imul(h ^ (h >>> 15), 0x85ebca6b);
  h = Math.imul(h ^ (h >>> 13), 0xc2b2ae35);
  return (h ^ (h >>> 16)) >>> 0;
}
/** Hash in [0, 1). */
export const hashUnit = (a: number, b: number, seed: number): number => hash32(a, b, seed) / 4294967296;

/** Smooth value noise in [0, 1) on a lattice of the given scale. */
export function valueNoise(x: number, z: number, scale: number, seed: number): number {
  const fx = x / scale, fz = z / scale, ix = Math.floor(fx), iz = Math.floor(fz);
  const tx = fx - ix, tz = fz - iz, sx = tx * tx * (3 - 2 * tx), sz = tz * tz * (3 - 2 * tz);
  const a = hashUnit(ix, iz, seed), b = hashUnit(ix + 1, iz, seed), c = hashUnit(ix, iz + 1, seed), d = hashUnit(ix + 1, iz + 1, seed);
  const top = a + (b - a) * sx, bot = c + (d - c) * sx;
  return top + (bot - top) * sz;
}

export const floorDiv = (a: number, b: number): number => Math.floor(a / b);
export const floorMod = (a: number, b: number): number => a - Math.floor(a / b) * b;
/** Distance from the nearest edge: symmetric under i -> n-1-i. */
export const fold = (i: number, n: number): number => Math.min(i, n - 1 - i);
/** |2i-(n-1)|: doubled distance from the centre, symmetric under i -> n-1-i (0..n-1). */
export const cdist = (i: number, n: number): number => Math.abs(2 * i - (n - 1));

/**
 * Symmetric panel boundaries: split n cells into about k panels so that panel i mirrors panel k-1-i.
 * Returns k'+1 boundaries (first 0, last n); k' is k adjusted by at most one so a panel never straddles
 * the centre of an odd-sized axis asymmetrically.
 */
export function symSplits(n: number, k: number): Int32Array {
  k = Math.max(1, Math.min(n, Math.round(k)));
  if ((n & 1) === 1 && (k & 1) === 0) k = k < n ? k + 1 : k - 1;
  const b = new Int32Array(k + 1);
  b[k] = n;
  for (let i = 1; i < k; i++) b[i] = i * 2 <= k ? Math.floor((i * n) / k + 0.5) : n - b[k - i];
  // i*2 == k with odd n cannot happen (k adjusted above); with even n both formulas agree.
  return b;
}
/** Index of the panel containing cell `i` in a splits array. */
export function paneOf(splits: Int32Array, i: number): number {
  let p = 0;
  while (p < splits.length - 2 && i >= splits[p + 1]) p++;
  return p;
}

export function newRows(h: number, w: number): Rows {
  return Array.from({ length: h }, () => new Int32Array(w));
}
