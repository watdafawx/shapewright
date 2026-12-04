// The SCULPT shape's cells as a compact string: "x0,y0,z0,sx,sy,sz;<runs>". The box is the tight bounds of the
// filled cells; <runs> is URL-safe Base64 (no padding) of LEB128 varints, the lengths of alternating empty / filled runs
// over the box in Grid order (x fastest, then z, then y), starting with an empty run (which may be 0).
// Only which cells are filled is kept; blocks come from the object's block override or the palette.

import { CELL_MAIN, Grid } from './grid';

export const SCULPT = 'SCULPT';
/** largest span of a sculpt along any axis, in blocks */
export const SCULPT_MAX = 256;
/** origin coordinates are kept inside +-this */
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

/** The filled cells of `g` (any non-zero value) as a sculpt code. */
export function encodeSculpt(g: Grid): string {
  const b = g.tight();
  if (!b) return EMPTY_SCULPT;
  const sx = b.hi[0] - b.lo[0] + 1, sy = b.hi[1] - b.lo[1] + 1, sz = b.hi[2] - b.lo[2] + 1;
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

/** Cells of a sculpt code (value CELL_MAIN). Bad or oversized codes give an empty grid. */
export function decodeSculpt(code: string | undefined): Grid {
  const m = HEADER.exec(code ?? '');
  if (!m) return Grid.empty();
  const x0 = Number(m[1]), y0 = Number(m[2]), z0 = Number(m[3]), sx = Number(m[4]), sy = Number(m[5]), sz = Number(m[6]);
  if (sx === 0 || sy === 0 || sz === 0 || sx > SCULPT_MAX || sy > SCULPT_MAX || sz > SCULPT_MAX) return Grid.empty();
  let bytes: Uint8Array;
  try { bytes = unb64url(m[7]); } catch { return Grid.empty(); }
  const g = new Grid(x0, y0, z0, sx, sy, sz);
  const d = g.d, total = d.length;
  let at = 0, filled = false, i = 0;
  while (i < bytes.length && at < total) {
    let n = 0, mul = 1, b: number;
    do { b = bytes[i++]; n += (b & 0x7f) * mul; mul *= 128; } while (b & 0x80 && i < bytes.length);
    const end = Math.min(total, at + n);
    if (filled) d.fill(CELL_MAIN, at, end);
    at = end;
    filled = !filled;
  }
  return g;
}

/** Cheap check of a sculpt code's header (the clamping step of normalize). */
export function validSculpt(code: unknown): code is string {
  if (typeof code !== 'string') return false;
  const m = HEADER.exec(code);
  if (!m) return false;
  for (let a = 1; a <= 3; a++) if (Math.abs(Number(m[a])) > MAX_ORIGIN) return false;
  for (let a = 4; a <= 6; a++) if (Number(m[a]) > SCULPT_MAX) return false;
  return true;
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
