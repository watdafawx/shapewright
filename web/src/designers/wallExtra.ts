// Web-only wall styles. Row 0 is the top, row h-1 the ground. All styles except RUINED_WALL are exactly
// mirror symmetric (x <-> w-1-x). Relief comes from reliefFor() like the Java walls: PRIMARY protrudes,
// ACCENT is recessed, TRIM protrudes at depth 3.
import { Random } from './support';
import { BASE, PRIMARY, SECONDARY, TRIM, ACCENT, EMPTY, cdist, fold, floorDiv, hashUnit, valueNoise } from './common';
import type { Rows } from './common';
import { wallStyles } from './types';
import type { WallConfig, WallStyle } from './types';

const GLASS = 7; // placeholder replaced before returning

export function generateWallExtra(g: Rows, cfg: WallConfig): void {
  const fn = wallFn(cfg.style);
  fn(g, cfg);
}
type Fn = (g: Rows, cfg: WallConfig) => void;
function wallFn(s: WallStyle): Fn {
  switch (s) {
    case 'ARCHED_COLONNADE': return colonnade;
    case 'BRICK_BOND': return brickBond;
    case 'STAINED_WINDOW': return stainedWindow;
    case 'TUDOR_HALF_TIMBER': return tudor;
    case 'SHOJI_SCREEN': return shoji;
    case 'ART_DECO': return artDeco;
    case 'RUINED_WALL': return ruined;
    default: throw new RangeError(`Not a web-only wall style: ${s}`);
  }
}
/** Symmetric (even-width safe) doorway for the web-only styles; same proportions as the Java doorway. */
export function carveDoorwayExtra(g: Rows): void {
  const h = g.length, w = g[0].length;
  const hw = Math.max(1, Math.min(2, Math.trunc((w - 4) / 4)));
  const doorTop = Math.max(3, h - Math.max(4, Math.trunc(h / 3)));
  archOpening(g, 0, halfWidth(hw, w), doorTop, h - 1, false, EMPTY);
}
/** Mirror symmetric crenellation (the Java one counts from the left edge only). */
export function applyBattlementsExtra(g: Rows): void {
  const w = g[0].length;
  for (let x = 0; x < w; x++) { const f = fold(x, w); g[0][x] = f % 3 === 1 && f > 0 ? EMPTY : PRIMARY; }
}
/** Styles whose output is not guaranteed mirror symmetric. */
export const asymmetricWallStyles: readonly WallStyle[] = ['RUINED_WALL'];

function fill(g: Rows, v: number): void { for (const row of g) row.fill(v); }
const set = (g: Rows, x: number, y: number, v: number): void => { if (y >= 0 && y < g.length && x >= 0 && x < g[0].length) g[y][x] = v; };

/** Centres (doubled coordinates) of n evenly spaced features with the given pitch in cells. */
function centres(n: number, pitch: number): number[] {
  return Array.from({ length: n }, (_, k) => (2 * k - (n - 1)) * pitch);
}

/** Round (or pointed) arched opening centred at doubled coordinate cU, half width hw in cells. */
function archOpening(g: Rows, cU: number, hw: number, top: number, bot: number, pointed: boolean, glass: number, frame = true): void {
  const h = g.length, w = g[0].length;
  if (bot <= top + 1 || hw <= 0) return;
  const spring = Math.min(bot, top + Math.ceil(hw) + (pointed ? 1 : 0));
  const tol = (w & 1) ? 0.15 : 0.65;
  for (let y = Math.max(0, top - 1); y <= Math.min(h - 1, bot + 1); y++) for (let x = 0; x < w; x++) {
    const dx = Math.abs(2 * x - (w - 1) - cU) / 2;
    if (dx > hw + 2) continue;
    let inside: boolean, border: boolean;
    if (y >= spring && y <= bot) { inside = dx <= hw; border = !inside && dx <= hw + 1; }
    else if (y < spring && y >= top) {
      const t = (spring - y) / Math.max(1, spring - top);
      const maxDx = pointed ? hw * (1 - t) : hw * Math.sqrt(Math.max(0, 1 - t * t));
      inside = dx <= maxDx + tol; border = !inside && dx <= maxDx + 1.25;
    } else { inside = false; border = (y === bot + 1 && dx <= hw + 1) || (y === top - 1 && dx <= 1); }
    if (inside) g[y][x] = glass; else if (border && frame) g[y][x] = TRIM;
  }
}
/** Rectangular framed opening, optional centre mullion and transom (PRIMARY). */
function rectOpening(g: Rows, cU: number, hw: number, top: number, bot: number, glass: number, mullions: boolean): void {
  const h = g.length, w = g[0].length;
  if (bot < top || hw <= 0) return;
  const mid = (top + bot) >> 1;
  for (let y = Math.max(0, top - 1); y <= Math.min(h - 1, bot + 1); y++) for (let x = 0; x < w; x++) {
    const dx = Math.abs(2 * x - (w - 1) - cU) / 2;
    if (dx > hw + 1) continue;
    if (y >= top && y <= bot && dx <= hw) g[y][x] = mullions && (dx <= 0.5 || (y === mid && bot - top >= 4)) ? PRIMARY : glass;
    else g[y][x] = TRIM;
  }
}
const resolveGlass = (g: Rows, open: boolean, closed: number): void => {
  for (const row of g) for (let x = 0; x < row.length; x++) if (row[x] === GLASS) row[x] = open ? EMPTY : closed;
};
const halfWidth = (cells: number, w: number): number => cells + ((w & 1) ? 0 : 0.5);

// ---------------------------------------------------------------------------------------------------------------

function colonnade(g: Rows, cfg: WallConfig): void {
  const h = g.length, w = g[0].length;
  fill(g, BASE);
  const ph = Math.max(1, Math.floor(h / 8)), ent = h >= 12 ? 3 : h >= 8 ? 2 : 1, bodyBot = h - ph - 1;
  const aw = h >= 20 && w >= 25 ? 5 : 3, pw = 2, pitch = aw + pw;
  let n = Math.max(1, Math.floor((w - 2) / pitch));
  while (n > 1 && n * pitch + pw > w) n--;
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const f = fold(x, w);
    if (y < ent) g[y][x] = y === 0 ? PRIMARY : y === 1 ? (f % 2 === 0 ? ACCENT : TRIM) : PRIMARY;
    else if (y >= h - ph) g[y][x] = y === h - ph ? TRIM : SECONDARY;
    else g[y][x] = f === 0 ? TRIM : PRIMARY;
  }
  const cs = centres(n, pitch), p = ((w - 1) + (n - 1) * pitch) & 1;
  const hw = (aw - 1) / 2 + (p ? 0.5 : 0), top = ent + 1;
  for (const c of cs) {
    archOpening(g, c, hw, top, bodyBot, false, GLASS);
    for (let x = 0; x < w; x++) if (Math.abs(2 * x - (w - 1) - c) / 2 <= 0.5) set(g, x, top - 1, ACCENT); // keystone
  }
  for (let x = 0; x < w; x++) if (g[bodyBot][x] === PRIMARY) g[bodyBot][x] = TRIM; // column bases
  resolveGlass(g, cfg.openWindow, ACCENT);
}

function brickBond(g: Rows, cfg: WallConfig): void {
  const h = g.length, w = g[0].length;
  const bond = ((cfg.seed % 3) + 3) % 3;
  fill(g, BASE);
  const ph = h >= 9 ? 2 : 1;
  for (let y = 0; y < h; y++) {
    const rb = h - 1 - y;
    for (let x = 0; x < w; x++) {
      const p = cdist(x, w) >> 1, f = fold(x, w);
      let joint: boolean, id: number;
      if (bond === 0) { const q = p + (rb & 1) * 2; joint = q % 4 === 3; id = floorDiv(q, 4); }
      else if (bond === 1) { const q = (p + (rb & 1) * 3) % 6; const k = floorDiv(p + (rb & 1) * 3, 6); joint = q === 3 || q === 5; id = k * 2 + (q < 4 ? 0 : 1); }
      else if ((rb & 1) === 0) { const q = p; joint = q % 4 === 3; id = floorDiv(q, 4); }
      else { const q = p + 1; joint = q % 2 === 1; id = floorDiv(q, 2); }
      g[y][x] = joint ? BASE : hashUnit(id, rb, cfg.seed) < 0.28 ? SECONDARY : PRIMARY;
      if (f === 0) g[y][x] = (rb & 1) === 0 ? TRIM : PRIMARY; // quoins
    }
  }
  for (let x = 0; x < w; x++) { g[0][x] = TRIM; if (h > 6) g[1][x] = fold(x, w) % 2 === 0 ? PRIMARY : SECONDARY; }
  for (let y = h - ph; y < h; y++) for (let x = 0; x < w; x++) g[y][x] = y === h - ph ? TRIM : SECONDARY;
  const hw = Math.max(1, Math.min(4, Math.floor((w - 8) / 2)));
  archOpening(g, 0, halfWidth(hw, w), 3, h - ph - 3, false, GLASS);
  resolveGlass(g, cfg.openWindow, ACCENT);
}

function stainedWindow(g: Rows, cfg: WallConfig): void {
  const h = g.length, w = g[0].length;
  fill(g, BASE);
  const ph = h >= 9 ? 2 : 1;
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const f = fold(x, w);
    g[y][x] = f === 0 ? PRIMARY : f === 1 ? TRIM : ((y + f) & 3) === 0 && f > 1 ? SECONDARY : BASE;
    if (y === 0) g[y][x] = PRIMARY; else if (y === 1) g[y][x] = TRIM;
    if (y >= h - ph) g[y][x] = y === h - ph ? TRIM : SECONDARY;
  }
  const hw = halfWidth(Math.max(2, Math.min(6, Math.floor((w - 6) / 2))), w), top = 3, bot = h - ph - 2;
  archOpening(g, 0, hw, top, bot, true, GLASS);
  const lattice = cfg.seed & 1, roseY = top + Math.ceil(hw), roseR = Math.max(1.5, hw * 0.55);
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    if (g[y][x] !== GLASS) continue;
    const f = fold(x, w), dx = cdist(x, w) / 2;
    const lead = dx <= 0.5 || (hw >= 4 && Math.abs(dx - hw / 2) <= 0.5) || (y === roseY + Math.ceil(roseR) + 1 && y < bot - 2)
      || (lattice ? ((f + y) % 4 === 0 || (((f - y) % 4) + 4) % 4 === 0) : (y % 3 === 0));
    const rr = Math.hypot(dx, y - roseY);
    if (hw >= 3 && rr <= roseR + 0.5 && rr > roseR - 0.5) { g[y][x] = TRIM; continue; }
    if (hw >= 3 && rr <= 0.8) { g[y][x] = ACCENT; continue; }
    if (lead) { g[y][x] = TRIM; continue; }
    const a = floorDiv(f + y, 4), b = floorDiv(f - y, 4);
    g[y][x] = cfg.openWindow ? EMPTY : hashUnit(a, b, cfg.seed) < 0.5 ? SECONDARY : ACCENT;
  }
}

function tudor(g: Rows, cfg: WallConfig): void {
  const h = g.length, w = g[0].length;
  fill(g, BASE);
  const ph = Math.max(2, Math.floor(h / 6)), plinthTop = h - ph;
  const jetty = Math.max(3, Math.round(h * 0.42)), s = Math.max(4, Math.min(7, Math.round(w / 4)));
  const kBrace = (cfg.seed & 1) === 1;
  const upperRows = Math.max(1, jetty - 1), lowerStart = jetty + 2, lowerRows = Math.max(1, plinthTop - lowerStart);
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const f = fold(x, w);
    if (y >= plinthTop) { g[y][x] = y === plinthTop ? TRIM : SECONDARY; continue; }
    if (y === 0 || y === jetty || y === jetty + 1) { g[y][x] = TRIM; continue; }
    if (f % s === 0) { g[y][x] = TRIM; continue; }
    if (y === jetty + 2 && f % s === 1) { g[y][x] = PRIMARY; continue; } // corbels
    const t = f % s, panel = floorDiv(f, s);
    if (y < jetty) {
      const a = Math.floor(((y - 1) * (s - 2)) / Math.max(1, upperRows - 1));
      if (t - 1 === a || s - 1 - t === a) g[y][x] = PRIMARY;
      else if (y > 1 && ((t + y) & 1) === 0 && hashUnit(panel, 0, cfg.seed) < 0.3) g[y][x] = SECONDARY; // herringbone infill
    } else if (y >= lowerStart) {
      const a = Math.floor(((y - lowerStart) * (s - 2)) / Math.max(1, lowerRows - 1));
      const d = kBrace && (panel & 1) ? s - 1 - t : t - 1;
      if (d === a) g[y][x] = PRIMARY;
    }
  }
  const winW = 2, top = jetty + 3, bot = plinthTop - 2;
  if (bot - top >= 1) {
    const n = Math.max(1, Math.floor((w - 4) / (2 * winW + 6)));
    for (const c of centres(n, 2 * winW + 6)) rectOpening(g, c, halfWidth(winW, w), top, bot, GLASS, true);
  }
  resolveGlass(g, cfg.openWindow, ACCENT);
}

function shoji(g: Rows, cfg: WallConfig): void {
  const h = g.length, w = g[0].length;
  fill(g, BASE);
  const pw = 4 + (cfg.seed & 1), kick = h >= 9 ? 2 : 1, sill = h - kick - 1, head = h >= 9 ? 3 : 1;
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const f = fold(x, w), cu = cdist(x, w);
    if (y >= h - kick) { g[y][x] = SECONDARY; continue; }
    if (y === sill) { g[y][x] = TRIM; continue; }
    if (y < head) { g[y][x] = y === 0 ? TRIM : y === 1 ? PRIMARY : TRIM; continue; }
    if (f % pw === 0) { g[y][x] = TRIM; continue; }
    const j = floorDiv(sill - 1 - y, 3), panel = floorDiv(f, pw);
    if ((sill - y) % 3 === 0) { g[y][x] = PRIMARY; continue; }
    if (f % pw === floorDiv(pw, 2)) { g[y][x] = PRIMARY; continue; }
    if (hashUnit(panel, j, cfg.seed) < 0.16) { g[y][x] = ACCENT; continue; }
    g[y][x] = cfg.openWindow && j === 1 && cu <= pw ? EMPTY : BASE;
  }
}

function artDeco(g: Rows, cfg: WallConfig): void {
  const h = g.length, w = g[0].length;
  fill(g, BASE);
  const ph = h >= 9 ? 2 : 1, half = (w - 1) >> 1;
  const stepRows = w >= 13 && h >= 12 ? 3 : 0, stepW = [0.34, 0.55, 0.8];
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const f = fold(x, w), p = cdist(x, w) >> 1;
    if (y < stepRows && p > Math.max(1, Math.round(half * stepW[y]))) { g[y][x] = EMPTY; continue; }
    if (y >= h - ph) { g[y][x] = y === h - ph ? TRIM : SECONDARY; continue; }
    if (y === stepRows) g[y][x] = TRIM;
    else if (y === stepRows + 1) { const tri = p % 4; g[y][x] = tri === 0 ? ACCENT : tri === 2 ? TRIM : PRIMARY; }
    else if (y === stepRows + 2) g[y][x] = TRIM;
    else g[y][x] = f === 0 ? TRIM : f === 1 ? PRIMARY : f === 2 ? SECONDARY : BASE;
    if (y === 0 && stepRows === 0) g[y][x] = TRIM;
  }
  const hwc = w >= 27 ? 3 : w >= 17 ? 2 : 1, hw = halfWidth(hwc, w), fanR = hwc + 2;
  const winTop = stepRows + 4 + fanR + 1, bot = h - ph - 2;
  if (bot - winTop >= 3 && w >= 9) {
    rectOpening(g, 0, hw, winTop, bot, GLASS, false);
    const sectors = 2 + (cfg.seed & 1) * 2;
    for (let y = winTop - 1 - fanR - 1; y < winTop - 1; y++) for (let x = 0; x < w; x++) {
      if (y < stepRows + 3) continue;
      const dx = cdist(x, w) / 2, dy = winTop - 1 - y, r = Math.hypot(dx, dy - 0.5);
      if (r > fanR + 1) continue;
      if (r > fanR) g[y][x] = PRIMARY;
      else if (r < 1) g[y][x] = TRIM;
      else g[y][x] = (Math.floor(Math.atan2(dy - 0.5, dx) / (Math.PI / (2 * sectors))) & 1) === 0 ? ACCENT : TRIM;
    }
    resolveGlass(g, cfg.openWindow, ACCENT);
  }
}

function ruined(g: Rows, cfg: WallConfig): void {
  const h = g.length, w = g[0].length;
  const rng = new Random(BigInt(cfg.seed) * 0x9e3779b97f4a7c15n + BigInt(wallStyles.indexOf('RUINED_WALL')) * 31n);
  const sd = cfg.seed ^ 0x5bd1e995;
  const topY = new Int32Array(w);
  const minTop = Math.max(1, Math.floor(h * 0.15)), maxTop = Math.max(minTop, h - 4);
  for (let x = 0; x < w; x++) {
    const n = valueNoise(x, 0, 5, sd) * 0.7 + valueNoise(x, 7, 2.2, sd) * 0.3;
    topY[x] = Math.max(minTop, Math.min(maxTop, Math.floor(minTop + n * (maxTop - minTop))));
  }
  for (let i = 0, teeth = 1 + rng.nextInt(3); i < teeth; i++) { const x = rng.nextInt(w); topY[x] = Math.max(minTop, topY[x] - 2); if (x + 1 < w) topY[x + 1] = Math.max(minTop, topY[x + 1] - 1); }
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    if (y < topY[x]) { g[y][x] = EMPTY; continue; }
    const rb = h - 1 - y, q = x + (floorDiv(rb, 2) & 1) * 3;
    const mortar = q % 6 === 5;
    let v = mortar ? BASE : PRIMARY;
    const moss = valueNoise(x, y, 3, sd + 17) + (y - topY[x] < 2 ? 0.25 : 0);
    if (moss > 0.78) v = SECONDARY;
    if (y === topY[x] && hashUnit(x, y, sd) < 0.5) v = TRIM;
    if (rb === 0) v = SECONDARY; else if (rb === 1 && v === BASE) v = PRIMARY;
    g[y][x] = v;
  }
  const wc = 3 + rng.nextInt(Math.max(1, w - 6)), hw = 1 + rng.nextInt(2);
  archOpening(g, 2 * wc - (w - 1), hw, topY[Math.min(w - 1, wc)] + 2, h - 4, false, cfg.openWindow ? EMPTY : ACCENT);
  for (let i = 0, holes = 2 + rng.nextInt(3); i < holes; i++) {
    const cx = rng.nextInt(w), cy = topY[cx] + 1 + rng.nextInt(Math.max(1, h - topY[cx] - 3));
    const r = 1 + rng.nextInt(2);
    for (let y = cy - r; y <= cy + r; y++) for (let x = cx - r; x <= cx + r; x++)
      if (y > 0 && y < h - 2 && x >= 0 && x < w && Math.hypot(x - cx, y - cy) <= r + 0.2 && y >= topY[x]) g[y][x] = EMPTY;
  }
  for (let i = 0; i < 2; i++) { const x = rng.nextInt(w), y = Math.min(h - 3, topY[x] + 2 + rng.nextInt(3)); if (g[y][x] !== EMPTY) g[y][x] = ACCENT; }
  for (let x = 0; x < w; x++) for (let y = 0; y < topY[x]; y++) g[y][x] = EMPTY; // frames never float above the broken edge
}
