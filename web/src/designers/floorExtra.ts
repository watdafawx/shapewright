// Web-only floor styles. Every style is exactly mirror symmetric in x and z (cells are computed from
// folded coordinates), works for any W x D from 5x5 (odd or even) and is deterministic per seed.
import { Random } from './support';
import { BASE, PRIMARY, SECONDARY, TRIM, ACCENT, EMPTY, cdist, fold, floorDiv, hashUnit, newRows, valueNoise } from './common';
import type { Rows } from './common';
import { applyBorder, inOutline } from './floor';
import { floorStyles } from './types';
import type { FloorConfig, FloorStyle } from './types';

interface P { w: number; d: number; c: number; q: number; seed: number; r: number[]; i: number[] }

export function generateFloorExtra(cfg: FloorConfig): Rows {
  const { width: w, depth: d } = cfg;
  const grid = newRows(d, w);
  const rng = new Random(BigInt(cfg.seed) * 0x9e3779b97f4a7c15n + BigInt(floorStyles.indexOf(cfg.style)) * 31n + BigInt(cfg.complexity));
  const p: P = { w, d, c: cfg.complexity, q: Math.max(1, Math.round(cfg.symmetry / 4)), seed: cfg.seed,
    r: [rng.nextDouble(), rng.nextDouble(), rng.nextDouble(), rng.nextDouble()], i: [rng.nextInt(3), rng.nextInt(4)] };
  const fn = styleFn(cfg.style);
  for (let z = 0; z < d; z++) {
    const uz = cdist(z, d), fz = fold(z, d);
    for (let x = 0; x < w; x++) {
      const ux = cdist(x, w), fx = fold(x, w);
      // Folded (non-negative) offsets keep every outline exactly symmetric, even SCALLOPED with odd lobes.
      if (!inOutline(cfg.outline, ux / w, uz / d, cfg.symmetry)) { grid[z][x] = EMPTY; continue; }
      grid[z][x] = fn(fx, fz, ux, uz, p);
    }
  }
  if (cfg.border) applyBorder(grid);
  return grid;
}

type Fn = (fx: number, fz: number, ux: number, uz: number, p: P) => number;
function styleFn(s: FloorStyle): Fn {
  switch (s) {
    case 'CHECKER_MARBLE': return checkerMarble;
    case 'GREEK_KEY': return greekKey;
    case 'CHEVRON': return chevron;
    case 'BASKETWEAVE': return basketweave;
    case 'STARBURST_TILE': return starburstTile;
    case 'COMPASS_INLAY': return compassInlay;
    default: throw new RangeError(`Not a web-only floor style: ${s}`);
  }
}

function checkerMarble(fx: number, fz: number, ux: number, uz: number, p: P): number {
  const s = Math.max(2, 7 - p.c);
  const dark = (floorDiv(fx, s) + floorDiv(fz, s)) & 1;
  if (ux <= 2 && uz <= 2) return ACCENT;
  if (p.c >= 3 && ux <= 4 && uz <= 4 && (ux === 4 || uz === 4)) return TRIM;
  const n = valueNoise(fx, fz, 5, p.seed);
  const vein = Math.sin(p.r[0] * 6.28 + (fx * (0.4 + p.r[1]) + fz * (0.4 + p.r[2])) * 0.5 + n * (3.0 + p.c * 0.4));
  if (Math.abs(vein) < 0.04 + 0.018 * p.c) return dark ? SECONDARY : TRIM;
  return dark ? PRIMARY : BASE;
}

const KEY = ['######', '#....#', '#.##.#', '#.#..#', '#.####'];
function greekKey(fx: number, fz: number, ux: number, uz: number, p: P): number {
  const bw = Math.min(5, Math.floor(Math.min(p.w, p.d) / 4));
  const e = Math.min(fx, fz);
  if (e === 0) return TRIM;
  if (bw > 0 && e <= bw) {
    if (fx <= bw && fz <= bw) return fx === fz && fx > 1 && fx < bw ? ACCENT : (fx === bw || fz === bw ? TRIM : PRIMARY);
    const v = e - 1, t = Math.max(fx, fz) - (bw + 1);
    if (bw === 5) return KEY[v][t % 6] === '#' ? PRIMARY : SECONDARY;
    return ((t + v) & 1) === 0 ? PRIMARY : SECONDARY;
  }
  if (e === bw + 1) return TRIM;
  const ex = fx - (bw + 2), ez = fz - (bw + 2);
  const hx = Math.floor((p.w - 1) / 2) - (bw + 2), hz = Math.floor((p.d - 1) / 2) - (bw + 2);
  const t = Math.min(hx > 0 ? ex / hx : 1, hz > 0 ? ez / hz : 1);
  if (ux <= 2 && uz <= 2) return ACCENT;
  if (t >= 0.5) return (p.c >= 3 && (fx + fz) % 3 === 0) ? SECONDARY : PRIMARY;
  if (t >= 0.4) return TRIM;
  const s = Math.max(2, 6 - p.c);
  return ((floorDiv(fx, s) + floorDiv(fz, s)) & 1) === 0 ? BASE : SECONDARY;
}

function chevron(fx: number, fz: number, ux: number, uz: number, p: P): number {
  const sw = Math.max(2, 5 - (p.c >> 1));
  const s = floorDiv(ux + 2 * fz, 2 * sw);
  const cyc = p.c <= 2 ? [PRIMARY, BASE] : p.c <= 4 ? [PRIMARY, BASE, SECONDARY, BASE] : [PRIMARY, BASE, SECONDARY, TRIM, SECONDARY, BASE];
  if (p.c >= 4 && ux <= 1 && s % 3 === 0) return ACCENT;
  return cyc[s % cyc.length];
}

function basketweave(fx: number, fz: number, _ux: number, _uz: number, p: P): number {
  const b = p.c >= 4 ? 4 : 3;
  const cx = floorDiv(fx, b), cz = floorDiv(fz, b), lx = fx - cx * b, lz = fz - cz * b;
  if (p.c >= 4 && lx === 0 && lz === 0 && ((cx + cz) & 1) === 0 && hashUnit(cx, cz, p.seed) < 0.5) return ACCENT;
  if (((cx + cz) & 1) === 0) return (lz & 1) === 0 ? PRIMARY : BASE;
  return (lx & 1) === 0 ? SECONDARY : BASE;
}

function starburstTile(fx: number, fz: number, ux: number, uz: number, p: P): number {
  const size = 2 * p.c + 5, c0 = (size - 1) / 2;
  const u = Math.abs((fx % size) - c0), v = Math.abs((fz % size) - c0);
  const edge = Math.max(u, v), l1 = u + v;
  if (edge === c0) return TRIM;
  if (l1 === 0) return ACCENT;
  if (u === 0 || v === 0) return SECONDARY;
  if (u === v) return p.i[0] === 0 ? TRIM : PRIMARY;
  if (l1 <= c0) return PRIMARY;
  return BASE;
}

function compassInlay(_fx: number, _fz: number, ux: number, uz: number, p: P): number {
  const ax = ux / p.w, az = uz / p.d, r = Math.hypot(ax, az);
  if (r < 0.08) return ACCENT;
  if (r < 0.14) return TRIM;
  if (r > 0.80 && r < 0.9) {
    const a = Math.atan2(az, ax);
    return (Math.floor(a / (Math.PI / 2) * 2 * p.q * 2) & 1) === 0 ? TRIM : SECONDARY;
  }
  if (Math.abs(r - 0.74) < 0.03) return TRIM;
  const taper = 1 - Math.max(ax, az) * 0.85;
  if (r < 0.74 && (ax < 0.2 * taper || az < 0.2 * taper)) return (ax < 0.04 || az < 0.04) ? TRIM : PRIMARY;
  const diag = Math.abs(ax - az);
  if (r < 0.62 && diag < 0.16 * (1 - r)) return diag < 0.035 ? TRIM : SECONDARY;
  if (r < 0.3) return BASE;
  return ((Math.floor(ax * 8) + Math.floor(az * 8)) & 1) === 0 && p.c >= 4 ? SECONDARY : BASE;
}
