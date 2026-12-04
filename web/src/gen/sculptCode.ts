// The SCULPT shape's cells as a compact string: "x0,y0,z0,sx,sy,sz;<runs>". The box is the tight bounds of the
// filled cells; <runs> is URL-safe Base64 (no padding) of LEB128 varints, the lengths of alternating empty / filled runs
// over the box in Grid order (x fastest, then z, then y), starting with an empty run (which may be 0).
// Only which cells are filled is kept; blocks come from the object's block override or the palette.

import { CELL_MAIN, Grid } from './grid';

export const SCULPT = 'SCULPT';
/** largest span of a sculpt along any axis, in blocks */
export const SCULPT_MAX = 256;
/** origin coordinates are kept inside +-this */
export const SCULPT_MAX_ORIGIN = 4096;
const MAX_ORIGIN = 4096;

const HEADER = /^(-?\d{1,5}),(-?\d{1,5}),(-?\d{1,5}),(\d{1,3}),(\d{1,3}),(\d{1,3});([A-Za-z0-9_-]*)$/;

export const EMPTY_SCULPT = '0,0,0,0,0,0;';

function b64url(bytes: Uint8Array): string {
  let s = '';
  for (let i = 0; i < bytes.length; i += 0x8000) s += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}
function unb64url(s: string): Uint8Array {
  const raw = atob(s.replace(/-/g, '+').replace(/_/g, '/'));
  const out = new Uint8Array(raw.length);
  for (let i = 0; i < raw.length; i++) out[i] = raw.charCodeAt(i);
  return out;
}

/** The filled cells of `g` (any non-zero value) as a sculpt code. Throws RangeError when they span more than SCULPT_MAX or start beyond +-4096. */
export function encodeSculpt(g: Grid): string {
  const b = g.tight();
  if (!b) return EMPTY_SCULPT;
  const sx = b.hi[0] - b.lo[0] + 1, sy = b.hi[1] - b.lo[1] + 1, sz = b.hi[2] - b.lo[2] + 1;
  if (sx > SCULPT_MAX || sy > SCULPT_MAX || sz > SCULPT_MAX) throw new RangeError(`Too large to sculpt: at most ${SCULPT_MAX} blocks per axis.`);
  if (b.lo.some((v) => Math.abs(v) > MAX_ORIGIN)) throw new RangeError(`Too far from the origin to sculpt: keep within ${MAX_ORIGIN} blocks.`);
  const bytes: number[] = [];
  const put = (n: number): void => {
    while (n >= 0x80) { bytes.push((n & 0x7f) | 0x80); n = Math.floor(n / 128); }
    bytes.push(n);
  };
  let filled = false, run = 0;
  for (let y = b.lo[1]; y <= b.hi[1]; y++)
    for (let z = b.lo[2]; z <= b.hi[2]; z++)
      for (let x = b.lo[0]; x <= b.hi[0]; x++) {
        const on = g.get(x, y, z) !== 0;
        if (on === filled) { run++; continue; }
        put(run); filled = on; run = 1;
      }
  put(run);
  return `${b.lo[0]},${b.lo[1]},${b.lo[2]},${sx},${sy},${sz};${b64url(Uint8Array.from(bytes))}`;
}

export interface SculptCode {
  x0: number; y0: number; z0: number;
  sx: number; sy: number; sz: number;
  /** alternating empty / filled run lengths, starting with an empty one (which may be 0) */
  runs: number[];
}

/** longest code string accepted (about 3 MB of runs) */
export const SCULPT_CODE_MAX = 1 << 22;

/**
 * Strict parse of a sculpt code. Null unless: the header is well formed with an origin inside +-4096 and every span in
 * 1..SCULPT_MAX (or all three 0 for the empty sculpt), the Base64 is valid, every varint is complete and at most 5
 * bytes, and the run lengths add up to exactly sx * sy * sz.
 */
export function parseSculpt(code: string | undefined): SculptCode | null {
  if (typeof code !== 'string' || code.length > SCULPT_CODE_MAX) return null;
  const m = HEADER.exec(code);
  if (!m) return null;
  const [x0, y0, z0, sx, sy, sz] = [1, 2, 3, 4, 5, 6].map((i) => Number(m[i]));
  if (Math.abs(x0) > MAX_ORIGIN || Math.abs(y0) > MAX_ORIGIN || Math.abs(z0) > MAX_ORIGIN) return null;
  const empty = sx === 0 && sy === 0 && sz === 0;
  if (!empty && (sx < 1 || sy < 1 || sz < 1 || sx > SCULPT_MAX || sy > SCULPT_MAX || sz > SCULPT_MAX)) return null;
  if (m[7].length % 4 === 1) return null; // not a whole number of Base64 groups
  let bytes: Uint8Array;
  try { bytes = unb64url(m[7]); } catch { return null; }
  const total = sx * sy * sz;
  const runs: number[] = [];
  let sum = 0, i = 0;
  while (i < bytes.length) {
    let n = 0, mul = 1, len = 0, b: number;
    do {
      if (i >= bytes.length || ++len > 5) return null; // truncated or over-long varint
      b = bytes[i++];
      n += (b & 0x7f) * mul; mul *= 128;
    } while (b & 0x80);
    sum += n;
    if (sum > total) return null;
    runs.push(n);
  }
  if (sum !== total) return null;
  return { x0, y0, z0, sx, sy, sz, runs };
}

/** Cells of a sculpt code (value CELL_MAIN). Bad, truncated or oversized codes give an empty grid. */
export function decodeSculpt(code: string | undefined): Grid {
  const c = parseSculpt(code);
  if (!c || c.sx === 0) return Grid.empty();
  const g = new Grid(c.x0, c.y0, c.z0, c.sx, c.sy, c.sz);
  let at = 0, filled = false;
  for (const n of c.runs) {
    if (filled) g.d.fill(CELL_MAIN, at, at + n);
    at += n;
    filled = !filled;
  }
  return g;
}

const validCache = new Map<string, boolean>();
/** Strict check of a sculpt code (header and runs); the last few answers are remembered, normalize asks on every edit. */
export function validSculpt(code: unknown): code is string {
  if (typeof code !== 'string') return false;
  const known = validCache.get(code);
  if (known !== undefined) return known;
  const ok = parseSculpt(code) !== null;
  if (validCache.size >= 8) validCache.delete(validCache.keys().next().value as string);
  validCache.set(code, ok);
  return ok;
}

/** A filled n x n x n cube standing on y = 0, centred on x and z: the starting sculpt. */
export function cubeSculpt(n = 8): string {
  const h = Math.floor(n / 2);
  const g = new Grid(-h, 0, -h, n, n, n);
  g.d.fill(CELL_MAIN);
  return encodeSculpt(g);
}

let defaultCode = '';
/** The code normalize gives a SCULPT without (valid) cells. */
export function normalizeSculpt(code: unknown): string {
  if (validSculpt(code)) return code;
  return defaultCode || (defaultCode = cubeSculpt());
}
