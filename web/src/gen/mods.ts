// Modifier stack (Blender style): an ordered list of modifiers on a shape, each switchable and repeatable. They run on the
// finished shape after the built-in deform sliders. The Java mod reads them since 5.14.0.

import { Grid } from './grid';
import { applyModifiers } from './modifiers';
import { center, repeatAround } from './transform';
import type { ModKind, Modifier, ParamSpec, ShapeParams } from './types';

export const MAX_MODS = 8;

const spec = (key: string, def: number, min: number, max: number, step: number, integer = true, options: string[] = []): ParamSpec =>
  ({ key, default: def, min, max, scales: false, integer, step, options });

const AXIS_OPTS = ['Shape axis', 'X', 'Y', 'Z'];
const ORIGIN_OPTS = ['Start', 'Center', 'End'];

export interface ModDef {
  label: string;
  hint: string;
  params: ParamSpec[];
}

export const MOD_DEFS: Record<ModKind, ModDef> = {
  mirror: { label: 'Mirror', hint: 'Reflect the shape across an axis', params: [
    spec('x', 1, 0, 1, 1), spec('y', 0, 0, 1, 1), spec('z', 0, 0, 1, 1), spec('mode', 0, 0, 1, 1, true, ['Past the edge', 'Make symmetric']),
  ] },
  array: { label: 'Array', hint: 'Repeat the shape in a line', params: [
    spec('count', 3, 1, 32, 1), spec('dx', 6, -128, 128, 1), spec('dy', 0, -128, 128, 1), spec('dz', 0, -128, 128, 1),
  ] },
  radial: { label: 'Radial array', hint: 'Repeat the shape around a ring', params: [
    spec('count', 6, 2, 32, 1), spec('radius', 8, 0, 128, 1), spec('axis', 1, 0, 2, 1, true, ['X', 'Y (up)', 'Z']),
  ] },
  extrude: { label: 'Extrude', hint: 'Pull the end of the shape out along an axis, optionally tapering', params: [
    spec('axis', 1, 0, 2, 1, true, ['X', 'Y (up)', 'Z']), spec('side', 0, 0, 2, 1, true, ['End (+)', 'Start (-)', 'Both']),
    spec('length', 4, 1, 64, 1), spec('depth', 1, 1, 16, 1), spec('taper', 0, 0, 1, 0.05, false),
  ] },
  hollow: { label: 'Hollow', hint: 'Keep only a shell of this thickness', params: [spec('thickness', 1, 1, 8, 1)] },
  smooth: { label: 'Smooth', hint: 'Round off jagged blocks', params: [spec('passes', 1, 1, 4, 1)] },
  stretch: { label: 'Stretch', hint: 'Scale each axis on its own', params: [
    spec('x', 1, 0.1, 4, 0.05, false), spec('y', 1, 0.1, 4, 0.05, false), spec('z', 1, 0.1, 4, 0.05, false),
  ] },
  taper: { label: 'Taper', hint: 'Narrow (or widen) along an axis', params: [spec('amount', 0.5, -3, 0.95, 0.05, false), spec('axis', 0, 0, 3, 1, true, AXIS_OPTS), spec('origin', 0, 0, 2, 1, true, ORIGIN_OPTS)] },
  twist: { label: 'Twist', hint: 'Turn layers progressively', params: [spec('degrees', 90, -720, 720, 15, false), spec('axis', 0, 0, 3, 1, true, AXIS_OPTS), spec('origin', 0, 0, 2, 1, true, ORIGIN_OPTS)] },
  bend: { label: 'Bend', hint: 'Curve the shape', params: [spec('degrees', 45, -180, 180, 15, false), spec('axis', 0, 0, 3, 1, true, AXIS_OPTS), spec('origin', 0, 0, 2, 1, true, ORIGIN_OPTS)] },
  shear: { label: 'Shear', hint: 'Slide layers sideways', params: [spec('amount', 4, -64, 64, 1, false), spec('axis', 0, 0, 3, 1, true, AXIS_OPTS), spec('origin', 0, 0, 2, 1, true, ORIGIN_OPTS)] },
  wave: { label: 'Wave', hint: 'Ripple the layers', params: [spec('amount', 3, -32, 32, 1, false), spec('length', 12, 2, 128, 1, false), spec('axis', 0, 0, 3, 1, true, AXIS_OPTS), spec('origin', 0, 0, 2, 1, true, ORIGIN_OPTS)] },
  grow: { label: 'Grow / shrink', hint: 'Fatten or thin the shape', params: [spec('amount', 1, -8, 8, 1)] },
  noise: { label: 'Roughen', hint: 'Erode and bump the surface randomly', params: [spec('amount', 1, 0, 8, 1), spec('seed', 0, 0, 9999, 1)] },
  decimate: { label: 'Decimate', hint: 'Randomly remove blocks', params: [spec('percent', 20, 0, 95, 5), spec('seed', 0, 0, 9999, 1)] },
};

export const MOD_KINDS = Object.keys(MOD_DEFS) as ModKind[];

export function defaultMod(kind: ModKind): Modifier {
  const v: Record<string, number> = {};
  for (const s of MOD_DEFS[kind].params) v[s.key] = s.default;
  return { kind, on: true, v };
}

const clampTo = (s: ParamSpec, x: number): number => {
  const c = Math.min(s.max, Math.max(s.min, Number.isFinite(x) ? x : s.default));
  return s.integer ? Math.round(c) : Math.round(c * 10000) / 10000;
};

/** Clamp and complete a list of modifiers (unknown kinds are dropped). */
export function normalizeMods(list: readonly Modifier[] | undefined): Modifier[] {
  const out: Modifier[] = [];
  for (const m of (list ?? []).slice(0, MAX_MODS)) {
    const def = m && MOD_DEFS[m.kind];
    if (!def) continue;
    const v: Record<string, number> = {};
    for (const s of def.params) v[s.key] = clampTo(s, (m.v ?? {})[s.key] ?? s.default);
    out.push({ kind: m.kind, on: m.on !== false, v });
  }
  return out;
}

// -- work limits ---------------------------------------------------------------------------------------------------
// Modifiers can multiply a shape (array x32, mirror on three axes, stretch x4). Every modifier checks its output span and
// its work BEFORE it allocates or expands anything; one that is too big is skipped (the shape goes on unchanged) and
// reported, never thrown out of the worker.

/** largest bounding volume (voxels) a modifier may produce */
export const MOD_MAX_VOXELS = 1 << 26;
/** most cell writes / scans one modifier may do */
export const MOD_OP_BUDGET = 1 << 28;
/** most cell writes / scans one modifier stack may do in total */
export const MOD_STACK_BUDGET = 1 << 29;

class ModLimit extends Error {}

export interface ModSkip {
  /** index in the shape's modifier list */
  index: number;
  kind: ModKind;
  reason: string;
}

class Budget {
  used = 0;
  charge(work: number, what: string): void {
    if (work > MOD_OP_BUDGET) throw new ModLimit(`${what}: too much work (${Math.round(work / 1e6)}M cells)`);
    if (this.used + work > MOD_STACK_BUDGET) throw new ModLimit('the modifier stack as a whole is too heavy');
    this.used += work;
  }
}
function needVoxels(n: number, what: string): void {
  if (!(n <= MOD_MAX_VOXELS)) throw new ModLimit(`${what}: the result would cover ${Math.round(n / 1e6)}M blocks (limit ${Math.round(MOD_MAX_VOXELS / 1e6)}M)`);
}

// -- grid helpers --------------------------------------------------------------------------------------------------

/** value 1 in `src`'s cells moved by (dx,dy,dz), painted into `out` (no intermediate cell list) */
function paintShifted(out: Grid, src: Grid, dx: number, dy: number, dz: number): void {
  const { d, sx, sy, sz } = src;
  const ox = src.x0 + dx - out.x0, oy = src.y0 + dy - out.y0, oz = src.z0 + dz - out.z0;
  for (let j = 0; j < sy; j++) for (let k = 0; k < sz; k++) {
    const row = (j * sz + k) * sx, to = ((j + oy) * out.sz + (k + oz)) * out.sx + ox;
    for (let i = 0; i < sx; i++) if (d[row + i] !== 0) out.d[to + i] = 1;
  }
}

/** `g` plus its reflection across one axis, c -> f(c) = sum - c. Null when `g` is empty. */
function reflectAxis(g: Grid, axis: number, sum: (lo: number, hi: number) => number, budget: Budget, what: string): Grid | null {
  const b = g.tight();
  if (!b) return null;
  const s = sum(b.lo[axis], b.hi[axis]);
  const lo = [...b.lo], hi = [...b.hi];
  lo[axis] = Math.min(b.lo[axis], s - b.hi[axis]);
  hi[axis] = Math.max(b.hi[axis], s - b.lo[axis]);
  needVoxels((hi[0] - lo[0] + 1) * (hi[1] - lo[1] + 1) * (hi[2] - lo[2] + 1), what);
  budget.charge(g.d.length * 2, what);
  const out = Grid.box(lo, hi);
  paintShifted(out, g, 0, 0, 0);
  const { d, sx, sy, sz } = g;
  for (let j = 0; j < sy; j++) for (let k = 0; k < sz; k++) for (let i = 0; i < sx; i++) {
    if (d[(j * sz + k) * sx + i] === 0) continue;
    const c = [g.x0 + i, g.y0 + j, g.z0 + k];
    c[axis] = s - c[axis];
    out.set(c[0], c[1], c[2], 1);
  }
  return out;
}

function mirror(g: Grid, m: Modifier, budget: Budget): Grid {
  let cur = g;
  const symmetric = m.v.mode === 1;
  for (let axis = 0; axis < 3; axis++) {
    if (!m.v['xyz'[axis]]) continue;
    const next = reflectAxis(cur, axis, (lo, hi) => (symmetric ? lo + hi : 2 * lo - 1), budget, 'Mirror');
    if (!next) return cur;
    cur = next;
  }
  return cur;
}

function array(g: Grid, m: Modifier, budget: Budget): Grid {
  const count = m.v.count;
  if (count <= 1 || (!m.v.dx && !m.v.dy && !m.v.dz)) return g;
  const b = g.tight();
  if (!b) return g;
  const d = [m.v.dx, m.v.dy, m.v.dz], last = count - 1;
  const lo = [0, 1, 2].map((a) => b.lo[a] + Math.min(0, d[a] * last));
  const hi = [0, 1, 2].map((a) => b.hi[a] + Math.max(0, d[a] * last));
  needVoxels((hi[0] - lo[0] + 1) * (hi[1] - lo[1] + 1) * (hi[2] - lo[2] + 1), 'Array');
  // every copy is painted into one typed grid; the cost is one pass over the source per copy
  budget.charge(g.count() * count, 'Array');
  const out = Grid.box(lo, hi);
  for (let n = 0; n < count; n++) paintShifted(out, g, d[0] * n, d[1] * n, d[2] * n);
  return out;
}

function radial(g: Grid, m: Modifier, budget: Budget): Grid {
  const tb = g.tight();
  if (!tb) return g;
  budget.charge(g.count() * m.v.count, 'Radial array');
  needVoxels(g.d.length * Math.min(m.v.count, 8), 'Radial array');
  const axis = m.v.axis;
  const pivot = center(g);
  const a = (axis + 1) % 3;
  const moved = new Grid(g.x0, g.y0, g.z0, g.sx, g.sy, g.sz, g.d.slice());
  const shift = [0, 0, 0];
  shift[a] = m.v.radius;
  moved.translate(shift[0], shift[1], shift[2]);
  return repeatAround(moved, m.v.count, axis, pivot);
}

/** Pulls the shape's end layer(s) out along an axis: the silhouette of the outer `depth` layers is repeated `length` times, shrinking by `taper` per layer. */
function extrude(g: Grid, m: Modifier, budget: Budget): Grid {
  const tb = g.tight();
  if (!tb) return g;
  const a = m.v.axis, p = (a + 1) % 3, q = (a + 2) % 3;
  const sides = m.v.side === 2 ? [1, -1] : [m.v.side === 1 ? -1 : 1];
  const lo = [...tb.lo], hi = [...tb.hi];
  if (sides.includes(1)) hi[a] += m.v.length;
  if (sides.includes(-1)) lo[a] -= m.v.length;
  needVoxels((hi[0] - lo[0] + 1) * (hi[1] - lo[1] + 1) * (hi[2] - lo[2] + 1), 'Extrude');
  budget.charge(g.d.length + (tb.hi[p] - tb.lo[p] + 1) * (tb.hi[q] - tb.lo[q] + 1) * m.v.length * sides.length, 'Extrude');
  const out = Grid.box(lo, hi);
  paintShifted(out, g, 0, 0, 0);
  for (const dir of sides) {
    const end = dir > 0 ? tb.hi[a] : tb.lo[a];
    // silhouette of the outer layers, as p,q pairs
    let prof = new Set<number>();
    const key = (u: number, v: number): number => (u + 4096) * 8192 + (v + 4096);
    for (let t = Math.max(tb.lo[a], end - (m.v.depth - 1)); t <= Math.min(tb.hi[a], end + (m.v.depth - 1)); t++) {
      for (let v = tb.lo[q]; v <= tb.hi[q]; v++) for (let u = tb.lo[p]; u <= tb.hi[p]; u++) {
        const c = [0, 0, 0]; c[a] = t; c[p] = u; c[q] = v;
        if (g.get(c[0], c[1], c[2]) !== 0) prof.add(key(u, v));
      }
    }
    for (let t = 1; t <= m.v.length && prof.size > 0; t++) {
      if (Math.floor(t * m.v.taper) > Math.floor((t - 1) * m.v.taper) || (m.v.taper >= 1)) {
        const next = new Set<number>();
        for (const k of prof) if (prof.has(k + 8192) && prof.has(k - 8192) && prof.has(k + 1) && prof.has(k - 1)) next.add(k);
        prof = next;
      }
      for (const k of prof) {
        const c = [0, 0, 0];
        c[a] = end + dir * t; c[p] = Math.floor(k / 8192) - 4096; c[q] = (k % 8192) - 4096;
        out.set(c[0], c[1], c[2], 1);
      }
    }
  }
  return out;
}

const NEIGHBOURS6 = [[1, 0, 0], [-1, 0, 0], [0, 1, 0], [0, -1, 0], [0, 0, 1], [0, 0, -1]];

function hollow(g: Grid, m: Modifier): Grid {
  let inner = new Grid(g.x0 - 1, g.y0 - 1, g.z0 - 1, g.sx + 2, g.sy + 2, g.sz + 2);
  for (let j = 0; j < g.sy; j++) for (let k = 0; k < g.sz; k++) for (let i = 0; i < g.sx; i++) if (g.d[(j * g.sz + k) * g.sx + i]) inner.set(g.x0 + i, g.y0 + j, g.z0 + k, 1);
  const shell = inner.d.slice();
  for (let pass = 0; pass < m.v.thickness; pass++) {
    const next = new Uint8Array(inner.d.length);
    for (let j = 0; j < inner.sy; j++) for (let k = 0; k < inner.sz; k++) for (let i = 0; i < inner.sx; i++) {
      const idx = (j * inner.sz + k) * inner.sx + i;
      if (!inner.d[idx]) continue;
      let keep = 1;
      for (const [dx, dy, dz] of NEIGHBOURS6) if (!inner.get(inner.x0 + i + dx, inner.y0 + j + dy, inner.z0 + k + dz)) { keep = 0; break; }
      next[idx] = keep;
    }
    inner = new Grid(inner.x0, inner.y0, inner.z0, inner.sx, inner.sy, inner.sz, next);
  }
  const out = new Grid(inner.x0, inner.y0, inner.z0, inner.sx, inner.sy, inner.sz);
  for (let i = 0; i < out.d.length; i++) out.d[i] = shell[i] && !inner.d[i] ? 1 : 0;
  return out;
}

function smooth(g: Grid, m: Modifier): Grid {
  let cur = g;
  for (let pass = 0; pass < m.v.passes; pass++) {
    const tb = cur.tight();
    if (!tb) return cur;
    const out = Grid.box([tb.lo[0] - 1, tb.lo[1] - 1, tb.lo[2] - 1], [tb.hi[0] + 1, tb.hi[1] + 1, tb.hi[2] + 1]);
    for (let y = tb.lo[1] - 1; y <= tb.hi[1] + 1; y++) for (let z = tb.lo[2] - 1; z <= tb.hi[2] + 1; z++) for (let x = tb.lo[0] - 1; x <= tb.hi[0] + 1; x++) {
      let n = 0;
      for (let dy = -1; dy <= 1; dy++) for (let dz = -1; dz <= 1; dz++) for (let dx = -1; dx <= 1; dx++) if ((dx || dy || dz) && cur.get(x + dx, y + dy, z + dz)) n++;
      const on = cur.get(x, y, z) !== 0;
      // a block survives with 9 or more of its 26 neighbours, an empty spot fills with 14 or more
      if (on ? n >= 9 : n >= 14) out.set(x, y, z, 1);
    }
    cur = out;
  }
  return cur;
}

function stretch(g: Grid, m: Modifier): Grid {
  const tb = g.tight();
  if (!tb) return g;
  const f = [m.v.x, m.v.y, m.v.z];
  const span = [0, 1, 2].map((a) => tb.hi[a] - tb.lo[a] + 1);
  const outSpan = span.map((s, a) => Math.max(1, Math.round(s * f[a])));
  const lo = [0, 1, 2].map((a) => (a === 1 ? tb.lo[1] : Math.round((tb.lo[a] + tb.hi[a] + 1) / 2 - outSpan[a] / 2)));
  const out = Grid.box(lo, lo.map((l, a) => l + outSpan[a] - 1));
  for (let j = 0; j < outSpan[1]; j++) for (let k = 0; k < outSpan[2]; k++) for (let i = 0; i < outSpan[0]; i++) {
    const sx = tb.lo[0] + Math.min(span[0] - 1, Math.floor(i / f[0]));
    const sy = tb.lo[1] + Math.min(span[1] - 1, Math.floor(j / f[1]));
    const sz = tb.lo[2] + Math.min(span[2] - 1, Math.floor(k / f[2]));
    if (g.get(sx, sy, sz)) out.set(lo[0] + i, lo[1] + j, lo[2] + k, 1);
  }
  return out;
}

const ZERO_DEFORM = { twist: 0, taper: 0, shear: 0, wave: 0, bend_angle: 0, grow: 0, noise: 0, decimate: 0, origin_x: 0, origin_y: 0, origin_z: 0 };

/** The deform kinds reuse the classic modifier code by feeding it a ShapeParams with only this modifier's value set. */
function deformKind(g: Grid, m: Modifier, p: ShapeParams, info?: { lift: number }): Grid {
  const v: Record<string, number> = { ...p.values, ...ZERO_DEFORM, deform_axis: m.v.axis ?? 0, deform_origin: m.v.origin ?? 0 };
  switch (m.kind) {
    case 'taper': v.taper = m.v.amount; break;
    case 'twist': v.twist = m.v.degrees; break;
    case 'bend': v.bend_angle = m.v.degrees; break;
    case 'shear': v.shear = m.v.amount; break;
    case 'wave': v.wave = m.v.amount; v.wave_length = m.v.length; break;
    case 'grow': v.grow = m.v.amount; break;
    case 'noise': v.noise = m.v.amount; v.seed = m.v.seed; break;
    case 'decimate': v.decimate = m.v.percent; v.seed = m.v.seed; break;
    default: return g;
  }
  return applyModifiers(g, { ...p, values: v }, info);
}

/**
 * The grid plus its reflection across each given plane (value = twice the plane position: a cell c goes to value - 1 - c).
 * A reflection that would cover more than MOD_MAX_VOXELS is skipped.
 */
export function reflectPlanes(g: Grid, m: { x?: number; y?: number; z?: number } | undefined): Grid {
  if (!m || !g.tight()) return g;
  let cur = g;
  const budget = new Budget();
  try {
    for (let axis = 0; axis < 3; axis++) {
      const t = m['xyz'[axis] as 'x' | 'y' | 'z'];
      if (t === undefined) continue;
      cur = reflectAxis(cur, axis, () => t - 1, budget, 'Mirror') ?? cur;
    }
  } catch (e) {
    if (e instanceof ModLimit) return cur;
    throw e;
  }
  return cur;
}

/**
 * Runs the enabled modifiers in order. A modifier whose output or work would be too big is skipped (the shape goes on
 * without it) and listed in `skipped`, so the UI can say why it did nothing.
 */
export function applyModsChecked(g: Grid, p: ShapeParams, trace?: ModTrace): { grid: Grid; skipped: ModSkip[] } {
  const mods = p.mods;
  const skipped: ModSkip[] = [];
  if (!mods || mods.length === 0) return { grid: g, skipped };
  let cur = g;
  const budget = new Budget();
  for (let index = 0; index < mods.length; index++) {
    const m = mods[index];
    if (!m.on) continue;
    if (!cur.tight()) break;
    const before = cur;
    const info = { lift: 0 };
    try {
      // the deform kinds and hollow / smooth / stretch scan or allocate the whole bounding box
      switch (m.kind) {
        case 'extrude': cur = extrude(cur, m, budget); break;
        case 'mirror': cur = mirror(cur, m, budget); break;
        case 'array': cur = array(cur, m, budget); break;
        case 'radial': cur = radial(cur, m, budget); break;
        case 'hollow': needVoxels(cur.d.length + 2 * (cur.sx + cur.sy + cur.sz) * 4, 'Hollow'); budget.charge(cur.d.length * (m.v.thickness + 2), 'Hollow'); cur = hollow(cur, m); break;
        case 'smooth': {
          needVoxels((cur.sx + 2 * m.v.passes) * (cur.sy + 2 * m.v.passes) * (cur.sz + 2 * m.v.passes), 'Smooth');
          budget.charge(cur.d.length * m.v.passes * 8, 'Smooth');
          cur = smooth(cur, m);
          break;
        }
        case 'stretch': {
          const tb = cur.tight()!;
          const f = [m.v.x, m.v.y, m.v.z];
          const vol = [0, 1, 2].reduce((n, a) => n * Math.max(1, Math.round((tb.hi[a] - tb.lo[a] + 1) * f[a])), 1);
          needVoxels(vol, 'Stretch');
          budget.charge(vol, 'Stretch');
          cur = stretch(cur, m);
          break;
        }
        default:
          budget.charge(cur.d.length * 2, m.kind);
          cur = deformKind(cur, m, p, info);
      }
      trace?.(m, before, info.lift);
    } catch (e) {
      if (e instanceof ModLimit || e instanceof RangeError) { skipped.push({ index, kind: m.kind, reason: e.message }); continue; }
      throw e;
    }
  }
  return { grid: cur, skipped };
}

/** Called after each modifier that ran: the grid it got, and how far a deform kind lifted its result back onto the base. */
export type ModTrace = (m: Modifier, before: Grid, lift: number) => void;

/** Runs the enabled modifiers in order (see applyModsChecked for the ones it had to skip). */
export function applyMods(g: Grid, p: ShapeParams, trace?: ModTrace): Grid {
  return applyModsChecked(g, p, trace).grid;
}
