// Tiling / stretching of designer output to arbitrary lengths. Index maps only, no per-cell objects.
import type { Designed } from '../designers';

/** Fit result: slots + signed relief, row-major (row * width + col), width x height. */
export interface Fitted {
  width: number;
  height: number;
  slots: Int8Array;
  /** signed relief (-128..127) per cell */
  relief: Int8Array;
}

/** how alike each source line is to its neighbours: duplicating or dropping such a line changes the look least */
function lineScores(slots: Int8Array, width: number, height: number, axis: 'col' | 'row'): Float64Array {
  const n = axis === 'col' ? width : height, m = axis === 'col' ? height : width;
  const at = (line: number, k: number): number => axis === 'col' ? slots[k * width + line] : slots[line * width + k];
  const s = new Float64Array(n);
  for (let c = 0; c < n; c++) {
    let l = 0, r = 0;
    for (let k = 0; k < m; k++) {
      const v = at(c, k);
      if (c > 0 && at(c - 1, k) === v) l++;
      if (c < n - 1 && at(c + 1, k) === v) r++;
    }
    s[c] = Math.max(l, r) / Math.max(1, m);
  }
  return s;
}

/**
 * Source index per output line. `tiles` repeats the source with shared edge lines (period n-1), then the
 * output is stretched (duplicate the most neighbour-like interior line) or shrunk (drop the most
 * neighbour-like interior lines) to exactly `out` lines. First and last line of the source always survive.
 */
export function axisMap(n: number, tiles: number, out: number, score: Float64Array): Int32Array {
  const res = new Int32Array(out);
  if (n <= 1) return res;
  const period = n - 1;
  const base = tiles * period + 1;
  const diff = out - base;
  // interior candidates ranked by score, then by closeness to the middle
  const mid = (n - 1) / 2;
  const interior: number[] = [];
  for (let c = 1; c <= n - 2; c++) interior.push(c);
  interior.sort((a, b) => score[b] - score[a] || Math.abs(a - mid) - Math.abs(b - mid) || a - b);
  const seq: number[] = [];
  for (let t = 0; t < tiles; t++) {
    // spread the difference over the tiles
    const abs = Math.abs(diff);
    const share = Math.floor(abs / tiles) + (t < abs % tiles ? 1 : 0);
    const e = diff >= 0 ? share : -Math.min(share, interior.length);
    const drop = new Set<number>();
    if (e < 0) for (let i = 0; i < -e; i++) drop.add(interior[i]);
    for (let c = 0; c < period; c++) {
      if (drop.has(c)) continue;
      seq.push(c);
      if (e > 0 && c === interior[0]) for (let i = 0; i < e; i++) seq.push(c);
    }
    if (e > 0 && interior.length === 0) for (let i = 0; i < e; i++) seq.push(0);
  }
  seq.push(n - 1);
  // safety: pad / trim the middle if rounding left us off (only when shrinking below capacity)
  while (seq.length < out) seq.splice(seq.length - 1, 0, seq[seq.length - 2] ?? 0);
  while (seq.length > out && seq.length > 2) seq.splice(Math.floor(seq.length / 2), 1);
  for (let i = 0; i < out; i++) res[i] = seq[i];
  return res;
}

const signed = (b: number): number => (b << 24) >> 24;

/**
 * Re-size a Designed to `outW` x `outH`. `tileX` repeats the design along its width (walls). Floors and
 * ceilings keep tileX = false and only stretch / shrink.
 */
export function fitDesigned(d: Designed, outW: number, outH: number, tileX: boolean): Fitted {
  const { width: w, height: h } = d;
  const colScore = lineScores(d.slots, w, h, 'col'), rowScore = lineScores(d.slots, w, h, 'row');
  const tiles = tileX ? Math.max(1, Math.floor((outW - 1) / Math.max(1, w - 1))) : 1;
  const cols = axisMap(w, tiles, outW, colScore);
  const rows = axisMap(h, 1, outH, rowScore);
  const slots = new Int8Array(outW * outH), relief = new Int8Array(outW * outH);
  for (let r = 0; r < outH; r++) {
    const sr = rows[r] * w;
    for (let c = 0; c < outW; c++) {
      const si = sr + cols[c];
      slots[r * outW + c] = d.slots[si];
      relief[r * outW + c] = d.relief ? signed(d.relief[si]) : 0;
    }
  }
  return { width: outW, height: outH, slots, relief };
}

/**
 * One wall row tiled to `length` columns: the public name for the wall case of {@link fitDesigned}
 * (same height as the design). Edge columns of the design are shared between neighbouring tiles.
 */
export function tileRow(d: Designed, length: number): Fitted {
  return fitDesigned(d, length, d.height, true);
}
