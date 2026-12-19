// Port of the COMPOSED floor of FloorDesigner.java (layered composer): field, frame, focal point(s), skirting,
// hidden lights and wear. Exact port: same rounding and iteration order. Rooms of any size 5..81, odd or even
// (an even side has its centre between two blocks).
import { Random, rows, floorDiv, floorMod } from './support';
import { fieldStyles, frameStyles, focalStyles } from './types';
import type { ComposerConfig, FieldStyle, FloorConfig, FocalStyle, FrameStyle } from './types';
type Rows = Int32Array[];
const EMPTY = -1, BASE = 0, PRIMARY = 1, SECONDARY = 2, TRIM = 3, ACCENT = 4, WEAR = 5;
/** Most of a composed floor that may be framing (TRIM + PRIMARY) / accent before detail is dropped. */
export const MAX_FRAMING = 0.32, MAX_ACCENT = 0.12;
const TOP_LEVEL = 4;
/** Returned by a focal shape / frame cell for a cell it leaves to the layers below. */
const KEEP = -2;
const BAYER4 = [[0, 8, 2, 10], [12, 4, 14, 6], [3, 11, 1, 9], [15, 7, 13, 5]];
/** Smallest short side that fits a Greek key band. */
export const GREEK_KEY_MIN = 23;
const KEY_BAND = 5, KEY_PERIOD = 6;
const OCTAGON_PERIOD = 6;
const WEAR_SHARE = 0.20, WEAR_FOLD = 12, WEAR_MIN_PATCH = 4;

/** ComposerConfig.defaults(): what a new composed floor starts with. */
export function defaultComposer(): ComposerConfig {
  return { field: 'WEATHERED', frame: 'INSET_BORDER', focal: 'MEDALLION', hiddenLighting: true, lightSpacing: 0 };
}
/** ComposerConfig.fromSeed(seed): layers chosen from a seed (always lit). */
export function composerFromSeed(seed: number): ComposerConfig {
  const r = new Random(BigInt(seed | 0) * 0x5deece66dn + 0x2f0fn);
  const frames: readonly FrameStyle[] = ['INSET_BORDER', 'DOUBLE_PINSTRIPE', 'CORNER_BOSSES', 'RUNNER', 'INSET_BORDER', 'NONE', 'GREEK_KEY'];
  const focals: readonly FocalStyle[] = ['MEDALLION', 'OCTAGON', 'DIAMOND', 'COMPASS'];
  const field = fieldStyles[r.nextInt(fieldStyles.length)];
  const frame = frames[r.nextInt(frames.length)];
  const focal = focals[r.nextInt(focals.length)];
  return { field, frame, focal, hiddenLighting: true, lightSpacing: 0 };
}
/** The layers a composed floor uses: the given ones (normalised like the Java constructor), or ones derived from the seed. */
export function composerOf(cfg: Pick<FloorConfig, 'composer' | 'seed'>): ComposerConfig {
  const c = cfg.composer;
  if (!c) return composerFromSeed(cfg.seed);
  const spacing = Math.trunc(c.lightSpacing ?? 0);
  return {
    field: c.field && fieldStyles.includes(c.field) ? c.field : 'PLAIN',
    frame: c.frame && frameStyles.includes(c.frame) ? c.frame : 'NONE',
    focal: c.focal && focalStyles.includes(c.focal) ? c.focal : 'NONE',
    hiddenLighting: !!c.hiddenLighting,
    lightSpacing: spacing <= 0 ? 0 : Math.max(4, Math.min(8, spacing)),
  };
}

interface Layers { grid: Rows; pattern: Uint8Array[] }

/**
 * Shares of a floor's filled cells, by the 70/20/10 rule: [field, framing, accent] where field is BASE + SECONDARY + WEAR,
 * framing PRIMARY + TRIM (pattern cells count as field) and accent ACCENT. Worn base (WEAR) is field.
 */
export function balance(grid: Rows, pattern: Uint8Array[] | null): [number, number, number] {
  let field = 0, framing = 0, accent = 0;
  for (let z = 0; z < grid.length; z++) {
    for (let x = 0; x < grid[z].length; x++) {
      switch (grid[z][x]) {
        case BASE:
        case SECONDARY:
        case WEAR:
          field++;
          break;
        case PRIMARY:
        case TRIM:
          if (pattern != null && pattern[z][x] != 0) field++;
          else framing++;
          break;
        case ACCENT:
          accent++;
          break;
        default:
          break;
      }
    }
  }
  const total = field + framing + accent;
  if (total == 0) return [0, 0, 0];
  return [field / total, framing / total, accent / total];
}

/** A composed room floor: always the full width x depth rectangle (the outline is not used). */
export function composeFloor(cfg: FloorConfig, cc: ComposerConfig): Rows {
  return layered(cfg, cc).grid;
}
function layered(cfg: FloorConfig, cc: ComposerConfig): Layers {
  let l!: Layers;
  for (let level = TOP_LEVEL; level >= 0; level--) {
    l = composeAt(cfg, cc, level);
    const b = balance(l.grid, l.pattern);
    if (b[1] <= MAX_FRAMING && b[2] <= MAX_ACCENT)
      break;
  }
  return l;
}
function composeAt(cfg: FloorConfig, cc: ComposerConfig, level: number): Layers {
  const w = cfg.width, d = cfg.depth;
  const cx = Math.trunc(w / 2), cz = Math.trunc(d / 2);
  const shortSide = Math.min(w, d);
  const alongX = w > d;
  const grid = rows(d, w);
  const focalMask = Array.from({ length: d }, () => new Uint8Array(w));
  const pattern = Array.from({ length: d }, () => new Uint8Array(w));
  // 1. The field
  const evenX = (w & 1) == 0, evenZ = (d & 1) == 0;
  const maxEdge = Math.trunc((shortSide - 1) / 2);
  for (let z = 0; z < d; z++)
    for (let x = 0; x < w; x++) {
      grid[z][x] = field(cc.field, x - cx, z - cz, x - (w - 1) / 2.0, evenX, evenZ, edge(x, z, w, d), maxEdge, cfg);
      pattern[z][x] = 1;
    }
  // 2. Frame
  const inset = shortSide >= 27 ? 3 : 2;
  if (level >= 1)
    frame(grid, pattern, cc.frame, inset, level, alongX);
  // 3. Focal point(s), one per square bay
  if (cc.focal != 'NONE') {
    const radius = focalRadius(shortSide, cfg.complexity, level);
    for (const c of focalPoints(w, d)) {
      for (let z = Math.max(0, Math.floor(c[1] - radius - 1)); z <= Math.min(d - 1, Math.ceil(c[1] + radius + 1)); z++) {
        for (let x = Math.max(0, Math.floor(c[0] - radius - 1)); x <= Math.min(w - 1, Math.ceil(c[0] + radius + 1)); x++) {
          focalMask[z][x] = 1;
          const v = focal(cc.focal, x - c[0], z - c[1], radius);
          if (v != KEEP) {
            grid[z][x] = v;
            pattern[z][x] = 0;
          }
        }
      }
    }
  }
  // 4. Skirting along the walls
  if (cfg.border) {
    applyBorderRows(grid);
    for (let z = 0; z < d; z++)
      for (let x = 0; x < w; x++)
        if (edge(x, z, w, d) == 0)
          pattern[z][x] = 0;
  }
  // 5. Hidden lights on a symmetric grid (in the octagon centres of an octagon-and-dot field)
  const octagons = cc.field == 'OCTAGON_DOT';
  const ls = cc.lightSpacing ?? 0;
  const spacing = ls == 0 && octagons ? OCTAGON_PERIOD : ls;
  if (cc.hiddenLighting)
    placeLights(grid, focalMask, spacing, octagons);
  // 6. Wear: coherent patches of worn base, clear of every line, motif and light
  if (cc.field == 'WEATHERED')
    weather(grid, pattern, cfg.seed | 0);
  return { grid, pattern };
}
/** Draws a crisp 1-block trim outline on any filled cell adjacent to an empty cell or the grid edge. */
function applyBorderRows(grid: Rows): void {
  const d = grid.length, w = grid[0].length;
  const e = Array.from({ length: d }, () => new Uint8Array(w));
  for (let z = 0; z < d; z++) {
    for (let x = 0; x < w; x++) {
      if (grid[z][x] == EMPTY)
        continue;
      if (x == 0 || z == 0 || x == w - 1 || z == d - 1
        || grid[z - 1][x] == EMPTY || grid[z + 1][x] == EMPTY
        || grid[z][x - 1] == EMPTY || grid[z][x + 1] == EMPTY)
        e[z][x] = 1;
    }
  }
  for (let z = 0; z < d; z++)
    for (let x = 0; x < w; x++)
      if (e[z][x])
        grid[z][x] = TRIM;
}
function weather(g: Rows, pattern: Uint8Array[], seed: number): void {
  const d = g.length, w = g[0].length;
  const midX = (w - 1) / 2.0, midZ = (d - 1) / 2.0;
  const noise = Array.from({ length: d }, () => new Float64Array(w));
  const clear = Array.from({ length: d }, () => new Uint8Array(w));
  const values: number[] = [];
  for (let z = 0; z < d; z++)
    for (let x = 0; x < w; x++) {
      const fx = w < WEAR_FOLD ? Math.abs(x - midX) : x - midX, fz = d < WEAR_FOLD ? Math.abs(z - midZ) : z - midZ;
      noise[z][x] = 0.7 * smoothNoise(fx / 5.5, fz / 5.5, seed) + 0.3 * smoothNoise(fx / 2.7 + 17.3, fz / 2.7 + 9.1, (seed + 1013) | 0);
      if (g[z][x] != BASE || !pattern[z][x])
        continue;
      let ok = true;
      for (let zz = Math.max(0, z - 1); zz <= Math.min(d - 1, z + 1) && ok; zz++)
        for (let xx = Math.max(0, x - 1); xx <= Math.min(w - 1, x + 1); xx++)
          if (g[zz][xx] != BASE) {
            ok = false;
            break;
          }
      clear[z][x] = ok ? 1 : 0;
      if (ok)
        values.push(noise[z][x]);
    }
  if (values.length == 0)
    return;
  values.sort((a, b) => a - b);
  const threshold = values[Math.min(values.length - 1, Math.floor(values.length * (1 - WEAR_SHARE)))];
  const wear = Array.from({ length: d }, () => new Uint8Array(w));
  for (let z = 0; z < d; z++)
    for (let x = 0; x < w; x++)
      wear[z][x] = clear[z][x] && noise[z][x] >= threshold ? 1 : 0;
  // Drop patches too small to read as wear
  const seen = Array.from({ length: d }, () => new Uint8Array(w));
  for (let z = 0; z < d; z++)
    for (let x = 0; x < w; x++) {
      if (!wear[z][x] || seen[z][x])
        continue;
      const patch: number[] = [];
      const open: number[] = [x, z];
      seen[z][x] = 1;
      while (open.length > 0) {
        const cz2 = open.pop()!, cx2 = open.pop()!;
        patch.push(cx2, cz2);
        const near = [cx2 + 1, cz2, cx2 - 1, cz2, cx2, cz2 + 1, cx2, cz2 - 1];
        for (let i = 0; i < 8; i += 2) {
          const nx = near[i], nz = near[i + 1];
          if (nx >= 0 && nz >= 0 && nx < w && nz < d && wear[nz][nx] && !seen[nz][nx]) {
            seen[nz][nx] = 1;
            open.push(nx, nz);
          }
        }
      }
      if (patch.length / 2 >= WEAR_MIN_PATCH)
        for (let i = 0; i < patch.length; i += 2)
          g[patch[i + 1]][patch[i]] = WEAR;
    }
}
/** Smooth value noise in 0..1 (smoothstep between hashed lattice points). */
function smoothNoise(x: number, z: number, seed: number): number {
  const x0 = Math.floor(x) | 0, z0 = Math.floor(z) | 0;
  let tx = x - x0, tz = z - z0;
  tx = tx * tx * (3 - 2 * tx);
  tz = tz * tz * (3 - 2 * tz);
  const a = hash01(x0, z0, seed), b = hash01(x0 + 1, z0, seed);
  const c = hash01(x0, z0 + 1, seed), e = hash01(x0 + 1, z0 + 1, seed);
  return (a + (b - a) * tx) * (1 - tz) + (c + (e - c) * tx) * tz;
}
/** Deterministic 0..1 noise per cell and seed (Java int arithmetic). */
function hash01(x: number, z: number, seed: number): number {
  let h = (Math.imul(x, 374761393) + Math.imul(z, 668265263) + Math.imul(seed, 1442695041)) | 0;
  h = Math.imul(h ^ (h >>> 13), 1274126177);
  h ^= h >>> 16;
  return (h & 0xFFFF) / 65536.0;
}
/** Blocks from (x, z) to the nearest wall (0 on the outer ring). */
function edge(x: number, z: number, w: number, d: number): number {
  return Math.min(Math.min(x, w - 1 - x), Math.min(z, d - 1 - z));
}
/** The field value at (lx, lz) from the room's centre; fx is the true x offset (half a block off on an even side). */
function field(style: FieldStyle, lx: number, lz: number, fx: number, evenX: boolean, evenZ: boolean, edgeDist: number, maxEdge: number, cfg: FloorConfig): number {
  switch (style) {
    case 'PLAIN':
    case 'WEATHERED':
      return BASE;
    case 'PARQUET': {
      const t = cfg.complexity <= 2 ? 2 : 3;
      const cell = parquetCell(lx, lz, t, evenX, evenZ);
      return (cell[1] & 1) == 1 ? SECONDARY : BASE;
    }
    case 'HERRINGBONE': {
      const len = cfg.complexity <= 2 ? 2 : 3;
      return (herringbonePlank(lx, lz, len, evenX, evenZ) & 1) == 0 ? BASE : SECONDARY;
    }
    case 'DIAGONAL_TILE': {
      const t = cfg.complexity <= 2 ? 2 : 3;
      const fz = evenZ ? lz + 0.5 : lz;
      return (((Math.floor((fx + fz) / t) + Math.floor((fx - fz) / t)) | 0) & 1) == 0 ? BASE : SECONDARY;
    }
    case 'GRADIENT': {
      const t = maxEdge <= 0 ? 1 : Math.min(1.0, edgeDist / maxEdge);
      const threshold = (BAYER4[foldIndex(lz, evenZ) & 3][foldIndex(lx, evenX) & 3] + 0.5) / 16.0;
      return threshold < (1 - t) * 0.7 ? SECONDARY : BASE;
    }
    case 'TUMBLING_BLOCK':
      return tumblingBlock(fx, lz, cfg.complexity >= 4 ? 4 : 3);
    case 'OCTAGON_DOT':
      return octagonDot(lx, lz, evenX, evenZ);
  }
}
/** Distance index from the centre line: |l| on an odd side, the block count past it on an even side (0, 0, 1, 1...). */
function foldIndex(l: number, even: boolean): number {
  return even ? (l < 0 ? -l - 1 : l) : Math.abs(l);
}
function tileOffset(t: number, even: boolean): number {
  return even && (t & 1) == 1 ? 0 : Math.trunc(t / 2);
}
/** Parquet cell: [across (1/0), plank index]. */
function parquetCell(lx: number, lz: number, t: number, evenX: boolean, evenZ: boolean): [number, number] {
  const ox = lx + tileOffset(t, evenX), oz = lz + tileOffset(t, evenZ);
  const across = ((floorDiv(ox, t) + floorDiv(oz, t)) & 1) == 0;
  const plank = across ? floorMod(oz, t) : floorMod(ox, t);
  return [across ? 1 : 0, plank];
}
function herringbonePlank(lx: number, lz: number, len: number, evenX: boolean, evenZ: boolean): number {
  const zig = Math.abs(floorMod(foldIndex(lz, evenZ), 2 * len) - len);
  return floorDiv(foldIndex(lx, evenX) + zig, len);
}
function tumblingBlock(fx: number, lz: number, s: number): number {
  const zc = lz + 0.5;
  const j0 = Math.floor(zc / (3.0 * s));
  let side = -1;
  for (let j = j0 - 2; j <= j0 + 2; j++) {
    const x1 = fx - 2.0 * s * j;
    const z = zc - 3.0 * s * j;
    const i0 = Math.floor(x1 / (4 * s));
    for (let i = i0 - 1; i <= i0 + 2; i++) {
      const x = x1 - 4.0 * s * i;
      if (Math.abs(x) / 2.0 + Math.abs(z + s) < s)
        return BASE;
      if (side >= 0)
        continue;
      if (x >= -2 * s && x < 0 && x / 2.0 <= z && z <= x / 2.0 + 2 * s)
        side = SECONDARY;
      else if (x >= 0 && x < 2 * s && -x / 2.0 <= z && z <= -x / 2.0 + 2 * s)
        side = PRIMARY;
    }
  }
  return side < 0 ? BASE : side;
}
function octagonDot(lx: number, lz: number, evenX: boolean, evenZ: boolean): number {
  const ax = octagonLevel(lx, evenX), az = octagonLevel(lz, evenZ);
  const gx = evenX ? 2 : 3, gz = evenZ ? 2 : 3;
  if (ax == gx && az == gz)
    return PRIMARY;
  if ((ax == gx && az == gz - 1) || (ax == gx - 1 && az == gz))
    return TRIM;
  if (ax == gx || az == gz || (ax == gx - 1 && az == gz - 1))
    return SECONDARY;
  return BASE;
}
function octagonLevel(l: number, even: boolean): number {
  const m = floorMod(l, OCTAGON_PERIOD);
  return even ? Math.min(m, OCTAGON_PERIOD - 1 - m) : Math.min(m, OCTAGON_PERIOD - m);
}
/**
 * Draws the frame layer: lines `inset` blocks from the walls (primary bands only at the top level), or the Greek key
 * band. A frame that cannot fit its room is left out.
 */
function frame(g: Rows, pattern: Uint8Array[], style: FrameStyle, inset: number, level: number, alongX: boolean): void {
  if (style == 'NONE')
    return;
  const d = g.length, w = g[0].length, shortSide = Math.min(w, d);
  if (style == 'GREEK_KEY') {
    if (shortSide < GREEK_KEY_MIN) {
      frame(g, pattern, 'INSET_BORDER', inset, level, alongX);
      return;
    }
    greekKey(g, pattern);
    return;
  }
  const midX = (w - 1) / 2.0, midZ = (d - 1) / 2.0;
  const bands = level >= TOP_LEVEL && shortSide >= 19;
  const runnerHalf = Math.max(1, Math.round(shortSide * 0.1));
  const boss = bands ? 2 : 1;
  const bossLine = Math.max(inset, boss + 2);
  let fits = true;
  switch (style) {
    case 'INSET_BORDER':
    case 'DOUBLE_PINSTRIPE':
      fits = shortSide >= 2 * inset + 3;
      break;
    case 'CORNER_BOSSES':
      fits = shortSide >= 2 * (bossLine + boss) + 3;
      break;
    case 'RUNNER':
      fits = shortSide >= 2 * (runnerHalf + 2) + 1;
      break;
    default:
      break;
  }
  if (!fits)
    return;
  const evenAcross = ((alongX ? d : w) & 1) == 0;
  const runnerEdge = evenAcross ? runnerHalf + 0.5 : runnerHalf;
  const span = (alongX ? w : d) - 2 * (inset + 1);
  const lozenges = Math.max(1, Math.trunc(span / (2 * runnerHalf + 2)));
  const pitch = span / lozenges;
  for (let z = 0; z < d; z++) {
    for (let x = 0; x < w; x++) {
      const e = edge(x, z, w, d);
      let v = KEEP;
      switch (style) {
        case 'INSET_BORDER': {
          if (e == inset)
            v = TRIM;
          else if (bands && e == inset + 1)
            v = PRIMARY;
          break;
        }
        case 'DOUBLE_PINSTRIPE': {
          if (e == inset)
            v = TRIM;
          else if (level >= TOP_LEVEL && e == inset + 2)
            v = PRIMARY;
          break;
        }
        case 'CORNER_BOSSES': {
          if (e == bossLine)
            v = TRIM;
          break;
        }
        case 'RUNNER': {
          const across = Math.abs(alongX ? z - midZ : x - midX);
          const along = alongX ? x - midX : z - midZ;
          const toEnd = alongX ? Math.min(x, w - 1 - x) : Math.min(z, d - 1 - z);
          if (across > runnerEdge || toEnd < inset)
            break;
          if (across == runnerEdge || toEnd == inset)
            v = TRIM;
          else if (level >= TOP_LEVEL && lozenge(across, along, runnerHalf, lozenges, pitch))
            v = PRIMARY;
          else
            v = SECONDARY;
          break;
        }
        default:
          break;
      }
      if (v != KEEP) {
        g[z][x] = v;
        pattern[z][x] = 0;
      }
    }
  }
  if (style == 'CORNER_BOSSES') {
    const xs = [bossLine, w - 1 - bossLine], zs = [bossLine, d - 1 - bossLine];
    for (const bx of xs) {
      for (const bz of zs) {
        for (let z = bz - boss; z <= bz + boss; z++) {
          for (let x = bx - boss; x <= bx + boss; x++) {
            if (x < 0 || z < 0 || x >= w || z >= d)
              continue;
            const c = Math.max(Math.abs(x - bx), Math.abs(z - bz));
            g[z][x] = c == boss ? TRIM : c == 0 ? ACCENT : PRIMARY;
            pattern[z][x] = 0;
          }
        }
      }
    }
  }
}
function lozenge(across: number, along: number, runnerHalf: number, count: number, pitch: number): boolean {
  let dist = Number.MAX_VALUE;
  for (let k = 0; k < count; k++)
    dist = Math.min(dist, Math.abs(along - (k - (count - 1) / 2.0) * pitch));
  return across + dist <= runnerHalf - 0.5;
}
/** How far block i of a side n long is from its centre line: |i - n/2| odd, 0, 0, 1, 1... even. */
function foldDistance(i: number, n: number): number {
  const h = Math.trunc(n / 2);
  return (n & 1) == 1 ? Math.abs(i - h) : (i < h ? h - 1 - i : i - h);
}
function greekKey(g: Rows, pattern: Uint8Array[]): void {
  const d = g.length, w = g[0].length;
  const runX = foldDistance(KEY_BAND, w), runZ = foldDistance(KEY_BAND, d);
  for (let z = 0; z < d; z++) {
    for (let x = 0; x < w; x++) {
      const ex = Math.min(x, w - 1 - x), ez = Math.min(z, d - 1 - z);
      let v: number;
      if (ex < KEY_BAND && ez < KEY_BAND) {
        const c = Math.max(Math.abs(ex - Math.trunc(KEY_BAND / 2)), Math.abs(ez - Math.trunc(KEY_BAND / 2)));
        v = c == Math.trunc(KEY_BAND / 2) ? TRIM : c == 0 ? PRIMARY : KEEP;
      }
      else if (ez < KEY_BAND) {
        v = meander(foldDistance(x, w), ez, runX) ? TRIM : KEEP;
      }
      else if (ex < KEY_BAND) {
        v = meander(foldDistance(z, d), ex, runZ) ? TRIM : KEEP;
      }
      else {
        continue;
      }
      if (v != KEEP) {
        g[z][x] = v;
        pattern[z][x] = 1;
      }
    }
  }
}
function meander(u: number, e: number, run: number): boolean {
  if (u == 0)
    return e == 0;
  const key = Math.trunc((u - 1) / KEY_PERIOD);
  if ((key + 1) * KEY_PERIOD > run)
    return e == 0 || e == KEY_BAND - 1;
  const c = (u - 1) % KEY_PERIOD;
  return c == 0
    || (e == 4 && c <= 4)
    || (c == 4 && e >= 2)
    || (e == 2 && c >= 2 && c <= 4)
    || (c == 2 && e <= 2)
    || (e == 0 && c >= 2);
}
function focalRadius(shortSide: number, complexity: number, level: number): number {
  const r = Math.max(2, Math.min(10, Math.round(shortSide * (0.12 + 0.01 * complexity))));
  let atLevel: number;
  switch (level) {
    case TOP_LEVEL:
      atLevel = r;
      break;
    case 3:
      atLevel = Math.max(2, Math.round(r * 0.8));
      break;
    case 2:
      atLevel = Math.max(2, Math.round(r * 0.6));
      break;
    default:
      atLevel = 1;
      break;
  }
  return Math.min(atLevel, Math.max(1, Math.trunc((shortSide - 1) / 2) - 2));
}
/** Centres of the focal points, in blocks (a centre on an even side is half a block off a block). */
export function focalPoints(w: number, d: number): [number, number][] {
  const midX = (w - 1) / 2.0, midZ = (d - 1) / 2.0;
  const alongX = w > d;
  const longSide = Math.max(w, d), shortSide = Math.min(w, d);
  const bays = Math.max(1, Math.min(4, Math.trunc(longSide / shortSide)));
  const out: [number, number][] = [];
  const step = longSide / bays;
  for (let i = 0; i < bays; i++) {
    const off = (i - (bays - 1) / 2.0) * step;
    const o = Math.sign(off) * Math.round(Math.abs(off));
    out.push(alongX ? [midX + o, midZ] : [midX, midZ + o]);
  }
  return out;
}
function halfBlock(v: number): number {
  const f = Math.abs(v) - Math.floor(Math.abs(v));
  return f > 0.25 && f < 0.75 ? 0.5 : 0;
}
function focal(style: FocalStyle, dx: number, dz: number, r: number): number {
  const dist = Math.hypot(dx, dz);
  const adx = Math.abs(dx), adz = Math.abs(dz);
  const m = adx + adz, c = Math.max(adx, adz);
  const hx = halfBlock(dx), hz = halfBlock(dz);
  const core = Math.max(0.15 * r + 0.5, Math.hypot(hx, hz) + 0.01);
  const coreM = Math.max(0.15 * r + 0.5, hx + hz + 0.01);
  switch (style) {
    case 'MEDALLION': {
      if (dist > r + 0.5)
        return KEEP;
      if (dist < core)
        return ACCENT;
      if (dist > r - 0.5)
        return TRIM;
      return dist <= 0.55 * r ? PRIMARY : SECONDARY;
    }
    case 'OCTAGON': {
      const k = Math.round(r * 1.45);
      if (!inOctagon(dx, dz, r, k))
        return KEEP;
      if (m < coreM)
        return ACCENT;
      if (!inOctagon(dx + 1, dz, r, k) || !inOctagon(dx - 1, dz, r, k)
        || !inOctagon(dx, dz + 1, r, k) || !inOctagon(dx, dz - 1, r, k))
        return TRIM;
      return m <= Math.max(1, Math.trunc(r / 2)) ? PRIMARY : SECONDARY;
    }
    case 'DIAMOND': {
      if (m > r)
        return KEEP;
      if (m < coreM)
        return ACCENT;
      if (m > r - 1)
        return TRIM;
      const inner = Math.trunc(r / 2);
      if (r >= 4 && m > inner - 1 && m <= inner)
        return TRIM;
      return m < inner ? PRIMARY : SECONDARY;
    }
    case 'COMPASS': {
      if (dist > r + 0.5)
        return KEEP;
      if (dist < core)
        return ACCENT;
      if (dist > r - 0.5)
        return TRIM;
      const b = Math.min(adx, adz);
      if (b <= (r - 1 - c) * 0.4) {
        // Cardinal needle, one half light and one dark (turns with the needle)
        const side = adx >= adz ? Math.trunc(Math.sign(dx) * Math.sign(dz)) : Math.trunc(-Math.sign(dx) * Math.sign(dz));
        return side >= 0 ? PRIMARY : TRIM;
      }
      const u = Math.abs(dx + dz) / Math.sqrt(2), v = Math.abs(dx - dz) / Math.sqrt(2);
      if (Math.min(u, v) <= (0.7 * r - Math.max(u, v)) * 0.35)
        return SECONDARY;
      return KEEP;
    }
    case 'NONE':
      return KEEP;
  }
}
function inOctagon(dx: number, dz: number, r: number, k: number): boolean {
  return Math.max(Math.abs(dx), Math.abs(dz)) <= r && Math.abs(dx) + Math.abs(dz) <= k;
}
function placeLights(g: Rows, focalMask: Uint8Array[], spacing: number, octagons: boolean): void {
  const d = g.length, w = g[0].length;
  const s = spacing > 0 ? spacing : lightSpacingFor(w, d);
  const sites: number[] = [];
  for (const z of lightLine(d, s, octagons)) {
    for (const x of lightLine(w, s, octagons)) {
      if (focalMask[z][x] || g[z][x] == TRIM || g[z][x] == ACCENT || accentNear(g, x, z, 2))
        continue;
      sites.push(x, z);
    }
  }
  for (let i = 0; i < sites.length; i += 2)
    g[sites[i + 1]][sites[i]] = ACCENT;
}
/** The blocks along one side n long where a light grid of spacing s puts lights, ascending, inside the wall ring. */
export function lightLine(n: number, s: number, octagons: boolean): number[] {
  let best: number[] = [];
  if ((n & 1) == 1) {
    const c = Math.trunc(n / 2);
    for (let p = c - Math.trunc((c - 1) / s) * s; p <= n - 2; p += s)
      best.push(p);
  }
  else {
    const mid = (n - 1) / 2.0;
    const phases = s % 2 == 0
      ? (octagons ? [s / 2.0 - 0.5] : [s / 2.0 - 0.5, s / 2.0 + 0.5])
      : [s / 2.0];
    let bestBad = Number.MAX_SAFE_INTEGER;
    for (const b of phases) {
      const line = new Set<number>();
      for (let o = b; o <= mid; o += s) {
        const lo = Math.round(mid - o), hi = Math.round(mid + o);
        if (lo >= 1)
          line.add(lo);
        if (hi <= n - 2)
          line.add(hi);
      }
      const sorted = [...line].sort((a, c) => a - c);
      const bad = sorted.length == 0 ? 99 : Math.abs(sorted[0] - 3);
      if (bad < bestBad) {
        bestBad = bad;
        best = sorted;
      }
    }
    if (best.length == 0)
      for (const p of [Math.trunc(n / 2) - 1, Math.trunc(n / 2)])
        if (p >= 1 && p <= n - 2)
          best.push(p);
  }
  return best;
}
/** Hidden light spacing (5 or 6) for a room of any size that keeps the outermost lights 2-4 blocks from the walls. */
export function lightSpacingFor(w: number, d: number): number {
  let best = 6, bestBad = Number.MAX_SAFE_INTEGER;
  for (const s of [6, 5]) {
    let bad = 0;
    for (const n of [w, d]) {
      const line = lightLine(n, s, false);
      bad += line.length == 0 ? 9 : Math.abs(line[0] - 3);
    }
    if (bad < bestBad) {
      best = s;
      bestBad = bad;
    }
  }
  return best;
}
function accentNear(g: Rows, x: number, z: number, range: number): boolean {
  for (let zz = Math.max(0, z - range); zz <= Math.min(g.length - 1, z + range); zz++)
    for (let xx = Math.max(0, x - range); xx <= Math.min(g[0].length - 1, x + range); xx++)
      if (g[zz][xx] == ACCENT)
        return true;
  return false;
}
