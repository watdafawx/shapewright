// Web-only ceiling styles. All are exactly mirror symmetric in x and z, work for any W x D (5..129,
// odd or even) and keep relief inside +-(depthLayers-1). Positive relief hangs down, negative recesses up.
import { BASE, PRIMARY, SECONDARY, TRIM, ACCENT, EMPTY, cdist, fold, floorDiv, hashUnit, paneOf, symSplits } from './common';
import type { Rows } from './common';
import type { CeilingConfig, CeilingStyle } from './types';

export function generateCeilingExtra(g: Rows, rel: Rows, cfg: CeilingConfig): void {
  const fn = ceilingFn(cfg.style);
  const M = Math.max(0, cfg.depthLayers - 1);
  const d = g.length, w = g[0].length;
  for (let z = 0; z < d; z++) for (let x = 0; x < w; x++) {
    const out = fn(fold(x, w), fold(z, d), cdist(x, w), cdist(z, d), x, z, w, d, cfg, M);
    g[z][x] = out;
    rel[z][x] = Math.max(-M, Math.min(M, outRel));
  }
}
// Style functions return the slot and leave the relief for that cell in outRel (no per-cell objects).
let outRel = 0;
const cell = (slot: number, relief: number): number => { outRel = relief; return slot; };

type Fn = (fx: number, fz: number, ux: number, uz: number, x: number, z: number, w: number, d: number, cfg: CeilingConfig, M: number) => number;
function ceilingFn(s: CeilingStyle): Fn {
  switch (s) {
    case 'GROIN_VAULT': return groin;
    case 'STAR_VAULT': return starVault;
    case 'FAN_VAULT': return fanVault;
    case 'OCTAGONAL_DOME': return octDome;
    case 'WAFFLE_GRID': return waffle;
    case 'SUNKEN_PANELS': return sunkenPanels;
    case 'STAINED_SKYLIGHT': return stainedSkylight;
    default: throw new RangeError(`Not a web-only ceiling style: ${s}`);
  }
}

const groin: Fn = (fx, fz, ux, uz, _x, _z, w, d, cfg, M) => {
  const nx = ux / w, nz = uz / d, m = Math.max(nx, nz), diag = Math.abs(nx - nz), c = cfg.complexity;
  if (ux <= 2 && uz <= 2) return cell(ACCENT, M);
  if (Math.min(fx, fz) <= 1) return cell(PRIMARY, M);
  if (diag < 0.045 + 0.012 * c) return cell(TRIM, M);
  if (c >= 3 && (ux <= 1 || uz <= 1)) return cell(PRIMARY, Math.max(0, M - 1));
  const band = Math.floor(m * (2 + c) * 2);
  return cell((band & 1) === 0 ? BASE : SECONDARY, m < 0.5 && M >= 2 ? -1 : 0);
};

const starVault: Fn = (_fx, _fz, ux, uz, _x, _z, w, d, cfg, M) => {
  const nx = ux / w, nz = uz / d, r = Math.hypot(nx, nz), c = cfg.complexity;
  if (r < 0.09) return cell(ACCENT, M);
  const K = 1 + c, phi = Math.atan2(nz, nx) / (Math.PI / 2) * K;
  const tri = Math.abs(phi - Math.round(phi)) * 2; // 0 on a point, 1 in a valley
  const starR = 0.8 - 0.36 * tri;
  if (Math.abs(r - starR) < 0.035 + 0.01 * (1 - tri)) return cell(TRIM, M);
  if (r < starR) {
    if (tri < 0.12 && r > 0.09) return cell(TRIM, M);
    return cell((Math.floor(phi) & 1) === 0 ? PRIMARY : SECONDARY, M >= 2 ? -1 : 0);
  }
  if (r > 0.97 && r < 1.05) return cell(PRIMARY, Math.max(0, M - 1));
  return cell(((Math.floor(nx * 9) + Math.floor(nz * 9)) & 1) === 0 ? BASE : (c >= 3 ? SECONDARY : BASE), 0);
};

const fanVault: Fn = (fx, fz, ux, uz, _x, _z, w, d, cfg, M) => {
  const Rf = Math.max(4, Math.floor(Math.min(w, d) * 0.5)), c = cfg.complexity;
  const K = 3 + c, dist = Math.hypot(fx + 0.5, fz + 0.5), rr = dist / Rf;
  if (ux <= 2 && uz <= 2) return cell(ACCENT, M);
  if (rr < 1) {
    const phi = Math.atan2(fz + 0.5, fx + 0.5) / (Math.PI / 2) * K;
    const arc = Math.abs(phi - Math.round(phi)) * (Math.PI / 2 / K) * dist;
    if (rr > 0.9) return cell(PRIMARY, M);
    if (arc < 0.6) return cell(TRIM, M);
    return cell((Math.floor(phi) & 1) === 0 ? PRIMARY : SECONDARY, rr < 0.45 ? M : Math.max(0, M - 1));
  }
  if (rr < 1.12) return cell(TRIM, Math.max(0, M - 1));
  return cell(((fx + fz) & 1) === 0 || c < 3 ? BASE : SECONDARY, 0);
};

const octDome: Fn = (_fx, _fz, ux, uz, _x, _z, w, d, cfg, M) => {
  const nx = ux / w, nz = uz / d, ro = Math.max(nx, nz, (nx + nz) / Math.SQRT2) / 0.92, c = cfg.complexity;
  if (ro >= 1) return cell(BASE, 0);
  if (ro < 0.1) return cell(ACCENT, -M);
  const relief = -Math.round(M * (1 - ro));
  const R = 3 + (c >> 1), t = ro * R;
  if (t - Math.floor(t) < 0.18) return cell(TRIM, relief);
  const a = Math.atan2(nz, nx), q = Math.PI / 4;
  const dang = Math.min(Math.abs(a), Math.abs(a - q), Math.abs(a - 2 * q));
  if (dang * ro * Math.min(w, d) * 0.5 < 0.75) return cell(TRIM, relief);
  return cell((Math.floor(t) & 1) === 0 ? PRIMARY : SECONDARY, relief);
};

const waffle: Fn = (fx, fz, _ux, _uz, _x, _z, _w, _d, cfg, M) => {
  const s = Math.max(3, 8 - cfg.complexity), lx = fx % s, lz = fz % s;
  if (lx === 0 && lz === 0) return cell(PRIMARY, M);
  if (lx === 0 || lz === 0) return cell(TRIM, M);
  const mid = s >> 1;
  if (lx === mid && lz === mid) return cell(cfg.complexity >= 4 ? ACCENT : SECONDARY, M >= 2 ? -1 : 0);
  return cell(BASE, 0);
};

function panelSplits(cfg: CeilingConfig, w: number, d: number): { sx: Int32Array; sz: Int32Array } {
  const target = 16 - 2 * cfg.complexity;
  return { sx: symSplits(w, Math.round(w / target)), sz: symSplits(d, Math.round(d / target)) };
}
const splitCache = new Map<string, { sx: Int32Array; sz: Int32Array }>();
const sunkenPanels: Fn = (_fx, _fz, _ux, _uz, x, z, w, d, cfg, M) => {
  const key = `${w}x${d}x${cfg.complexity}`;
  let sp = splitCache.get(key);
  if (!sp) { sp = panelSplits(cfg, w, d); if (splitCache.size > 64) splitCache.clear(); splitCache.set(key, sp); }
  const i = paneOf(sp.sx, x), j = paneOf(sp.sz, z);
  const pw = sp.sx[i + 1] - sp.sx[i], ph = sp.sz[j + 1] - sp.sz[j];
  const lx = x - sp.sx[i], lz = z - sp.sz[j];
  const dex = Math.min(lx, pw - 1 - lx), dez = Math.min(lz, ph - 1 - lz), de = Math.min(dex, dez);
  if (de === 0) return cell(PRIMARY, M);
  if (de === 1 && pw >= 5 && ph >= 5) return cell(TRIM, Math.max(0, M - 1));
  if (de === 2 && pw >= 7 && ph >= 7) return cell(SECONDARY, 0);
  const cx = Math.abs(2 * lx - (pw - 1)), cz = Math.abs(2 * lz - (ph - 1));
  if (cx <= 1 && cz <= 1 && pw >= 5 && ph >= 5) return cell(ACCENT, 0);
  return cell(BASE, M >= 2 ? -1 : 0);
};

const stainedSkylight: Fn = (fx, fz, ux, uz, _x, _z, w, d, cfg, M) => {
  const openW = Math.max(2, Math.floor(w / 4)), openD = Math.max(2, Math.floor(d / 4));
  const ax = ux / 2, az = uz / 2, per = 6 - Math.ceil(cfg.complexity / 2); // lattice pitch 5..3, 4 at default
  if (ax < openW && az < openD) {
    const dx = ax / openW, dz = az / openD;
    if (Math.hypot(dx, dz) < 0.22) return cell(ACCENT, 0);
    if (Math.abs(Math.hypot(dx, dz) - 0.5) < 0.07) return cell(TRIM, 0);
    const lead = ((fx + fz) % per === 0) || (((fx - fz) % per) + per) % per === 0 || ax <= 0.5 || az <= 0.5;
    if (lead) return cell(TRIM, 0);
    return cell(hashUnit(floorDiv(fx + fz, per), floorDiv(fx - fz, per), cfg.seed) < 0.5 ? SECONDARY : ACCENT, 0);
  }
  if (ax <= openW && az <= openD || ax < openW + 1 && az < openD + 1) return cell(PRIMARY, M);
  if (ax <= openW + 2 && az <= openD + 2) return cell(ax >= openW + 2 && az >= openD + 2 ? ACCENT : SECONDARY, Math.max(0, M - 1));
  return cell(BASE, 0);
};
