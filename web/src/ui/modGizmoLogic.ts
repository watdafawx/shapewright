// Pure logic behind the in-viewport modifier handles (no three, no DOM): which draggable handle boxes a modifier shows, where
// they sit (in the shape's local grid axes, relative to the middle of its box), which parameters a drag edits and by how much.
// The viewport part is ui/modGizmo.ts; tested in tests/mod-gizmo-logic.test.ts.
//
// Frame of reference. Every number is in the item's own (unturned) axes, in blocks, measured from the middle of its bounding
// box. The generator places a modifier's result in the item's box, so a handle sits at a face or corner of that box (or a
// point derived from it); the viewport turns the local offsets by the item's rotation (`ownerRotation`) and adds the box centre.
// Only the drag DELTA decides the new value, so a handle that sits a little off (the box already includes the modifier's
// own effect) never changes what a drag does.

import { MOD_DEFS } from '../gen/mods';
import { depthAxis, isIdentityTurn, rotationMatrix } from '../gen/transform';
import type { ModKind, Modifier, ParamSpec, ShapeParams } from '../gen/types';
import { groupIndexOf, isGroupSel } from './groupSel';

export type V3 = [number, number, number];

/** the item whose modifier stack a modifier belongs to */
export type ModOwner = { kind: 'main' } | { kind: 'part'; index: number } | { kind: 'group'; id: string };

/** what the handles are laid out against */
export interface HandleFrame {
  /** half the size of the item's box along each local axis, in blocks (at least 0.5) */
  half: V3;
  /** the shape's depth axis: what a modifier's "Shape axis" choice means (0 x, 1 y, 2 z) */
  depthAxis: number;
}

/** one draggable box */
export interface ModHandle {
  /** stable id inside one modifier ('stretch.x'), used for the undo key and to keep a hover across rebuilds */
  id: string;
  kind: ModKind;
  /** shown in the readout: 'Stretch X' */
  label: string;
  /** where the box sits, local blocks from the middle of the item's box */
  pos: V3;
  /** where its tether line starts (a point on the item), same space */
  from: V3;
  /** the unit direction the box slides along (local axes) */
  dir: V3;
  /** the axis whose colour the box takes: 0 x, 1 y, 2 z, 3 none (uniform) */
  colorAxis: 0 | 1 | 2 | 3;
  /** the modifier values this handle writes (each is clamped and snapped to the modifier's own spec) */
  params: string[];
  /** the parameter the readout shows, with its unit */
  main: string;
  unit: string;
  /**
   * The raw (unclamped, unsnapped) new values for `params` when the box was dragged `delta` blocks along `dir`, from the
   * modifier values `start` it had when the drag began. Never mutates `start`.
   */
  edit(start: Readonly<Record<string, number>>, delta: number): Record<string, number>;
}

const DEG = 180 / Math.PI;
const E: V3[] = [[1, 0, 0], [0, 1, 0], [0, 0, 1]];
const ZERO: V3 = [0, 0, 0];
const CHANNEL = ['x', 'y', 'z'] as const;
const AXIS_NAME = ['X', 'Y', 'Z'] as const;

const unit = (v: readonly number[]): V3 => { const l = Math.hypot(v[0], v[1], v[2]); return l < 1e-9 ? [0, 1, 0] : [v[0] / l, v[1] / l, v[2] / l]; };
const mul = (v: readonly number[], k: number): V3 => [v[0] * k, v[1] * k, v[2] * k];
const add = (a: readonly number[], b: readonly number[]): V3 => [a[0] + b[0], a[1] + b[1], a[2] + b[2]];
const at = (a: number, t: number): V3 => { const v: V3 = [0, 0, 0]; v[a] = t; return v; };
const num = (v: Readonly<Record<string, number>>, k: string): number => { const x = v[k]; return Number.isFinite(x) ? x : 0; };

// -- snapping to a modifier's own spec ----------------------------------------------------------------------------------

/** the spec of one modifier value (from MOD_DEFS: the single source of min / max / step), or null */
export function paramSpec(kind: ModKind, key: string): ParamSpec | null {
  return MOD_DEFS[kind]?.params.find((s) => s.key === key) ?? null;
}

/**
 * `raw` clamped to the spec's range and snapped to its step (whole numbers for integer params, the step from the range start
 * otherwise). `fine` divides the step of a non-integer value by 5 (Shift while dragging). Never returns NaN or -0.
 */
export function snapToSpec(spec: ParamSpec, raw: number, fine = false): number {
  const x = Number.isFinite(raw) ? raw : spec.default;
  let v: number;
  if (spec.integer) v = Math.round(x);
  else {
    const step = spec.step > 0 ? spec.step / (fine ? 5 : 1) : 0;
    v = step > 0 ? Math.round(x / step) * step : x;
  }
  v = Math.min(spec.max, Math.max(spec.min, v));
  return Math.round(v * 10000) / 10000 + 0;
}

/**
 * The modifier after dragging `handle` by `delta` blocks, measured from the values `mod` had when the drag began (pass that
 * same start modifier on every move: the result never accumulates). Values are clamped and snapped to the spec; `on` and
 * every untouched value carry over. Returns a new object.
 */
export function applyHandleDrag(mod: Modifier, handle: Pick<ModHandle, 'kind' | 'params' | 'edit'>, delta: number, opts: { fine?: boolean } = {}): Modifier {
  const v: Record<string, number> = { ...mod.v };
  const raw = handle.edit(mod.v, Number.isFinite(delta) ? delta : 0);
  for (const key of handle.params) {
    const spec = paramSpec(handle.kind, key);
    if (spec && key in raw) v[key] = snapToSpec(spec, raw[key], opts.fine === true);
  }
  return { kind: mod.kind, on: mod.on, v };
}

/** readout text of a drag: 'Bend 45°', 'Stretch X 1.35' */
export function handleReadout(handle: Pick<ModHandle, 'label' | 'main' | 'unit'>, mod: Modifier): string {
  const x = Math.round((mod.v[handle.main] ?? 0) * 100) / 100;
  return `${handle.label} ${x}${handle.unit}`;
}

// -- the deform axis -----------------------------------------------------------------------------------------------------

/** the axis a deform modifier works along: its "Axis" choice (0 = the shape's own axis, 1..3 = X, Y, Z) */
export function deformAxis(m: Modifier, frame: Pick<HandleFrame, 'depthAxis'>): 0 | 1 | 2 {
  const choice = Math.round(m.v.axis ?? 0);
  const a = choice <= 0 ? frame.depthAxis : choice - 1;
  return (a === 1 ? 1 : a === 2 ? 2 : 0) as 0 | 1 | 2;
}

/**
 * Where a deform's "Origin" sits along its axis and which end the effect is largest at. `t0` is the origin's local coordinate
 * (start = low face, centre, end = high face), `tEnd` the far end of the box from it, `s` the signed fraction of the box length
 * between them (1, -1, or 0.5 from the centre), so a layer at `tEnd` is deformed by `s` times the modifier's amount.
 */
function deformEnds(origin: number, half: number): { t0: number; tEnd: number; s: number } {
  if (origin === 2) return { t0: half, tEnd: -half, s: -1 };
  if (origin === 1) return { t0: 0, tEnd: half, s: 0.5 };
  return { t0: -half, tEnd: half, s: 1 };
}

// -- handle builders -----------------------------------------------------------------------------------------------------

type Builder = (m: Modifier, f: HandleFrame) => ModHandle[];

interface HandleInit {
  id: string; kind: ModKind; label: string; pos: V3; from?: V3; dir: V3; colorAxis: 0 | 1 | 2 | 3;
  params: string[]; main: string; unit?: string; edit: ModHandle['edit'];
}
const handle = (h: HandleInit): ModHandle => ({ ...h, from: h.from ?? ZERO, unit: h.unit ?? '' });

/** a handle that changes one value by `gain` per block dragged */
function linear(h: Omit<HandleInit, 'params' | 'main' | 'edit'> & { param: string; gain: number }): ModHandle {
  const { param, gain, ...rest } = h;
  return handle({ ...rest, params: [param], main: param, edit: (s, d) => ({ [param]: num(s, param) + gain * d }) });
}

const safe = (x: number, min: number): number => (Math.abs(x) < min ? (x < 0 ? -min : min) : x);

const stretch: Builder = (m, f) => {
  const out: ModHandle[] = [];
  for (let a = 0; a < 3; a++) {
    const key = CHANNEL[a];
    // x and z grow about the middle (a face moves by delta, half the size by delta); y grows up from the base (the top moves by delta)
    const ref = Math.max(0.5, a === 1 ? 2 * f.half[1] : f.half[a]);
    out.push(handle({
      id: `stretch.${key}`, kind: 'stretch', label: `Stretch ${AXIS_NAME[a]}`, pos: at(a, f.half[a]), from: ZERO, dir: E[a], colorAxis: a as 0 | 1 | 2,
      params: [key], main: key, unit: '×', edit: (s, d) => ({ [key]: num(s, key) * Math.max(0, 1 + d / ref) }),
    }));
  }
  const ref = Math.max(0.5, (f.half[0] + 2 * f.half[1] + f.half[2]) / 3);
  out.push(handle({
    id: 'stretch.all', kind: 'stretch', label: 'Stretch', pos: [f.half[0], f.half[1], f.half[2]], from: ZERO, dir: unit([1, 1, 1]), colorAxis: 3,
    params: ['x', 'y', 'z'], main: 'x', unit: '×', edit: (s, d) => { const k = Math.max(0, 1 + d / ref); return { x: num(s, 'x') * k, y: num(s, 'y') * k, z: num(s, 'z') * k }; },
  }));
  return out;
};

const taper: Builder = (m, f) => {
  const A = deformAxis(m, f), a = (A + 1) % 3, e = deformEnds(Math.round(m.v.origin ?? 0), f.half[A]);
  const amount = num(m.v, 'amount');
  const scaleEnd = Math.max(0.05, 1 - amount * e.s);
  // the box is as wide as the wider of the two ends: recover the unscaled half width from it
  const hw = Math.max(0.5, f.half[a] / Math.max(1, scaleEnd));
  const pos = at(A, e.tEnd); pos[a] = hw * scaleEnd;
  const k = hw * e.s;
  return [handle({
    id: 'taper.amount', kind: 'taper', label: 'Taper', pos, from: at(A, e.tEnd), dir: E[a], colorAxis: a as 0 | 1 | 2,
    params: ['amount'], main: 'amount', edit: (s, d) => ({ amount: num(s, 'amount') - d / safe(k, 0.25) }),
  })];
};

const twist: Builder = (m, f) => {
  const A = deformAxis(m, f), a = (A + 1) % 3, b = (A + 2) % 3, e = deformEnds(Math.round(m.v.origin ?? 0), f.half[A]);
  const r = Math.max(1, f.half[a]);
  const pos = at(A, e.tEnd); pos[a] = r;
  return [handle({
    id: 'twist.degrees', kind: 'twist', label: 'Twist', pos, from: at(A, e.tEnd), dir: E[b], colorAxis: b as 0 | 1 | 2,
    params: ['degrees'], main: 'degrees', unit: '°', edit: (s, d) => ({ degrees: num(s, 'degrees') + (d / r) * DEG / e.s }),
  })];
};

const bend: Builder = (m, f) => {
  const A = deformAxis(m, f), a = (A + 1) % 3, e = deformEnds(Math.round(m.v.origin ?? 0), f.half[A]);
  const L = Math.max(1, 2 * f.half[A]);
  const theta = (num(m.v, 'degrees') * Math.PI) / 180;
  const phi = e.s * theta;
  const pos = at(A, e.tEnd);
  if (Math.abs(theta) > 1e-3) {
    const R = L / theta;
    pos[A] = e.t0 + R * Math.sin(phi);
    pos[a] = R * (1 - Math.cos(phi));
  }
  return [handle({
    id: 'bend.degrees', kind: 'bend', label: 'Bend', pos, from: at(A, e.tEnd), dir: E[a], colorAxis: a as 0 | 1 | 2,
    params: ['degrees'], main: 'degrees', unit: '°',
    // small angles: the tip of an arc over length L moves (s * L)^2 * theta / (2 L) sideways
    edit: (s, d) => ({ degrees: num(s, 'degrees') + ((2 * d) / (e.s * e.s * L)) * DEG }),
  })];
};

const shear: Builder = (m, f) => {
  const A = deformAxis(m, f), a = (A + 1) % 3, e = deformEnds(Math.round(m.v.origin ?? 0), f.half[A]);
  const pos = at(A, e.tEnd); pos[a] = num(m.v, 'amount') * e.s;
  return [handle({
    id: 'shear.amount', kind: 'shear', label: 'Shear', pos, from: at(A, e.tEnd), dir: E[a], colorAxis: a as 0 | 1 | 2,
    params: ['amount'], main: 'amount', edit: (s, d) => ({ amount: num(s, 'amount') + d / e.s }),
  })];
};

const wave: Builder = (m, f) => {
  const A = deformAxis(m, f), a = (A + 1) % 3, origin = Math.round(m.v.origin ?? 0), e = deformEnds(origin, f.half[A]);
  // the wave runs from the origin toward the inside of the box
  const sign = origin === 2 ? -1 : 1;
  const length = Math.max(2, num(m.v, 'length'));
  const crest = at(A, e.t0 + sign * length / 4); crest[a] = sign * num(m.v, 'amount');
  return [
    handle({
      id: 'wave.amount', kind: 'wave', label: 'Wave height', pos: crest, from: at(A, e.t0 + sign * length / 4), dir: mul(E[a], sign), colorAxis: a as 0 | 1 | 2,
      params: ['amount'], main: 'amount', edit: (s, d) => ({ amount: num(s, 'amount') + d }),
    }),
    handle({
      id: 'wave.length', kind: 'wave', label: 'Wave length', pos: at(A, e.t0 + sign * length), from: at(A, e.t0), dir: mul(E[A], sign), colorAxis: A,
      params: ['length'], main: 'length', edit: (s, d) => ({ length: num(s, 'length') + d }),
    }),
  ];
};

const grow: Builder = (m, f) => [linear({
  id: 'grow.amount', kind: 'grow', label: 'Grow', pos: at(0, f.half[0]), from: ZERO, dir: E[0], colorAxis: 0, param: 'amount', gain: 1,
})];

const noise: Builder = (m, f) => [linear({
  id: 'noise.amount', kind: 'noise', label: 'Roughen', pos: at(1, f.half[1]), from: ZERO, dir: E[1], colorAxis: 1, param: 'amount', gain: 1,
})];

const extrude: Builder = (m, f) => {
  const A = Math.min(2, Math.max(0, Math.round(m.v.axis ?? 1)));
  const side = Math.round(m.v.side ?? 0);
  const out: ModHandle[] = [];
  const mk = (sign: 1 | -1, id: string): void => {
    out.push(linear({ id: `extrude.${id}`, kind: 'extrude', label: 'Extrude', pos: at(A, sign * f.half[A]), from: ZERO, dir: mul(E[A], sign), colorAxis: A as 0 | 1 | 2, param: 'length', gain: 1 }));
  };
  if (side === 0 || side === 2) mk(1, 'end');
  if (side === 1 || side === 2) mk(-1, 'start');
  return out;
};

const array: Builder = (m, f) => {
  const count = Math.max(1, Math.round(num(m.v, 'count')));
  const d: V3 = [num(m.v, 'dx'), num(m.v, 'dy'), num(m.v, 'dz')];
  const len = Math.hypot(d[0], d[1], d[2]);
  const out: ModHandle[] = [];
  // the box covers every copy: the first copy's middle is half the whole row back from the box middle
  const end = mul(d, (count - 1) / 2);
  const first = mul(d, -(count - 1) / 2);
  if (len > 0) {
    const dir = unit(d);
    const pos = count > 1 ? end : add(first, d);
    out.push(handle({
      id: 'array.count', kind: 'array', label: 'Array copies', pos, from: first, dir, colorAxis: 3,
      params: ['count'], main: 'count', edit: (s, dd) => ({ count: num(s, 'count') + dd / Math.max(1, Math.hypot(num(s, 'dx'), num(s, 'dy'), num(s, 'dz'))) }),
    }));
  }
  if (count > 1) {
    // one handle per axis on the face of the last copy; moving it by delta moves the last copy by delta, so the offset changes by delta / (count - 1)
    for (let a = 0; a < 3; a++) {
      const key = (['dx', 'dy', 'dz'] as const)[a];
      const sign = d[a] < 0 ? -1 : 1;
      const pos = add(end, at(a, sign * Math.max(0.5, f.half[a] - Math.abs(d[a]) * (count - 1) / 2)));
      out.push(handle({
        id: `array.${key}`, kind: 'array', label: `Array offset ${AXIS_NAME[a]}`, pos, from: end, dir: mul(E[a], sign), colorAxis: a as 0 | 1 | 2,
        params: [key], main: key, edit: (s, dd) => ({ [key]: num(s, key) + (dd * sign) / Math.max(1, Math.round(num(s, 'count')) - 1) }),
      }));
    }
  }
  return out;
};

const radial: Builder = (m) => {
  const axis = Math.min(2, Math.max(0, Math.round(m.v.axis ?? 1)));
  const a = (axis + 1) % 3, b = (axis + 2) % 3;
  const radius = num(m.v, 'radius');
  const count = Math.max(2, Math.round(num(m.v, 'count')));
  const phi = (2 * Math.PI) / count;
  const r = Math.max(2, radius);
  // the first copy sits `radius` out along the next axis; the others follow at 360 / count degrees (turning from a toward b)
  const first = at(a, radius);
  const second: V3 = [0, 0, 0]; second[a] = radius * Math.cos(phi); second[b] = radius * Math.sin(phi);
  const tangent: V3 = [0, 0, 0]; tangent[a] = -Math.sin(phi); tangent[b] = Math.cos(phi);
  return [
    handle({
      id: 'radial.radius', kind: 'radial', label: 'Radial radius', pos: first, from: ZERO, dir: E[a], colorAxis: a as 0 | 1 | 2,
      params: ['radius'], main: 'radius', edit: (s, d) => ({ radius: num(s, 'radius') + d }),
    }),
    handle({
      id: 'radial.count', kind: 'radial', label: 'Radial copies', pos: second, from: ZERO, dir: tangent, colorAxis: b as 0 | 1 | 2,
      params: ['count'], main: 'count',
      // the next copy sits r * (360 / count) degrees along the ring: dragging it along the ring changes that angle
      edit: (s, d) => { const c0 = Math.max(2, num(s, 'count')); return { count: 360 / Math.max(5, 360 / c0 + (d / Math.max(2, num(s, 'radius'))) * DEG) }; },
    }),
  ];
};

const mirror: Builder = (m, f) => {
  const out: ModHandle[] = [];
  const symmetric = Math.round(num(m.v, 'mode')) === 1;
  for (let a = 0; a < 3; a++) {
    const key = CHANNEL[a];
    const on = num(m.v, key) >= 1;
    // once the axis mirrors, the plane is the middle of the (now doubled) box; before that it is the low face (or the middle, in symmetric mode)
    out.push(handle({
      id: `mirror.${key}`, kind: 'mirror', label: `Mirror ${AXIS_NAME[a]}`, pos: at(a, on || symmetric ? 0 : -f.half[a]), from: ZERO, dir: mul(E[a], -1), colorAxis: a as 0 | 1 | 2,
      params: [key], main: key,
      // pull the plane out of the box to switch the axis on, drag it away from the middle to switch it off
      edit: (s, d) => ({ [key]: num(s, key) >= 1 ? (Math.abs(d) > 0.5 ? 0 : 1) : (d > 0.5 ? 1 : 0) }),
    }));
  }
  return out;
};

/** every modifier kind has an entry; the ones without a spatial handle say so with an empty list */
const BUILDERS: Record<ModKind, Builder> = {
  stretch, taper, twist, bend, shear, wave, grow, noise, extrude, array, radial, mirror,
  hollow: () => [],
  smooth: () => [],
  decimate: () => [],
};

/** Modifier kinds that show handles (the others are listed with an empty handle list on purpose). */
export const HANDLE_KINDS: readonly ModKind[] = (Object.keys(BUILDERS) as ModKind[]).filter((k) => k !== 'hollow' && k !== 'smooth' && k !== 'decimate');

/** The handles of `m` laid out against `frame` (an empty list for kinds without a spatial handle, and for an unknown kind). */
export function handlesFor(m: Modifier, frame: HandleFrame): ModHandle[] {
  const build = (BUILDERS as Partial<Record<string, Builder>>)[m?.kind];
  if (!build || !m.v) return [];
  const half: V3 = [Math.max(0.5, frame.half[0]), Math.max(0.5, frame.half[1]), Math.max(0.5, frame.half[2])];
  return build(m, { half, depthAxis: frame.depthAxis });
}

// -- from a box to a frame, local to world ------------------------------------------------------------------------------

export interface BoxLike { lo: readonly number[]; hi: readonly number[] }

/** middle of a box of inclusive cells, in world coordinates (the gizmo's centre) */
export function boxCenter(b: BoxLike): V3 {
  return [(b.lo[0] + b.hi[0] + 1) / 2, (b.lo[1] + b.hi[1] + 1) / 2, (b.lo[2] + b.hi[2] + 1) / 2];
}

const mat3Mul = (a: readonly number[], b: readonly number[]): number[] => {
  const o = new Array<number>(9).fill(0);
  for (let i = 0; i < 3; i++) for (let j = 0; j < 3; j++) for (let k = 0; k < 3; k++) o[i * 3 + j] += a[i * 3 + k] * b[k * 3 + j];
  return o;
};

/**
 * Local half sizes from the half sizes of the turned (world) box. A world box is the bounds of the turned local box:
 * world_half[i] = sum_j |R[i][j]| local_half[j]. Exact at quarter turns; other angles solve the same 3x3 system and fall back
 * to the world size when it has no sensible answer.
 */
export function localHalf(world: V3, rot: readonly number[] | null): V3 {
  if (!rot) return [world[0], world[1], world[2]];
  const m = rot.map(Math.abs);
  const det = m[0] * (m[4] * m[8] - m[5] * m[7]) - m[1] * (m[3] * m[8] - m[5] * m[6]) + m[2] * (m[3] * m[7] - m[4] * m[6]);
  if (Math.abs(det) < 1e-3) return [world[0], world[1], world[2]];
  const inv = [
    (m[4] * m[8] - m[5] * m[7]), -(m[1] * m[8] - m[2] * m[7]), (m[1] * m[5] - m[2] * m[4]),
    -(m[3] * m[8] - m[5] * m[6]), (m[0] * m[8] - m[2] * m[6]), -(m[0] * m[5] - m[2] * m[3]),
    (m[3] * m[7] - m[4] * m[6]), -(m[0] * m[7] - m[1] * m[6]), (m[0] * m[4] - m[1] * m[3]),
  ].map((x) => x / det);
  const out: V3 = [0, 0, 0];
  for (let i = 0; i < 3; i++) out[i] = inv[i * 3] * world[0] + inv[i * 3 + 1] * world[1] + inv[i * 3 + 2] * world[2];
  return out.some((x) => !(x >= 0.25)) ? [world[0], world[1], world[2]] : out;
}

/** The frame (local half sizes, depth axis) for the world box of an item turned by `rot` (row-major local -> world, null = not turned). */
export function frameFromBox(box: BoxLike, rot: readonly number[] | null, depthAxisOfShape: number): HandleFrame {
  const wh: V3 = [(box.hi[0] - box.lo[0] + 1) / 2, (box.hi[1] - box.lo[1] + 1) / 2, (box.hi[2] - box.lo[2] + 1) / 2];
  return { half: localHalf(wh, rot), depthAxis: depthAxisOfShape };
}

/** a local offset (blocks from the box middle) as a world point; `rot` is row-major local -> world, null = not turned */
export function localToWorld(center: V3, rot: readonly number[] | null, p: readonly number[]): V3 {
  if (!rot) return [center[0] + p[0], center[1] + p[1], center[2] + p[2]];
  return [0, 1, 2].map((i) => center[i] + rot[i * 3] * p[0] + rot[i * 3 + 1] * p[1] + rot[i * 3 + 2] * p[2]) as V3;
}

/** a local direction as a world direction (turned, not translated) */
export function dirToWorld(rot: readonly number[] | null, d: readonly number[]): V3 {
  return localToWorld([0, 0, 0], rot, d);
}

// -- owners: whose modifier stack, which turn -------------------------------------------------------------------------

export const ownerKey = (o: ModOwner): string => (o.kind === 'main' ? 'main' : o.kind === 'part' ? `part:${o.index}` : `group:${o.id}`);
export const sameOwner = (a: ModOwner, b: ModOwner): boolean => ownerKey(a) === ownerKey(b);

/** the owner a gizmo selection id stands for (MAIN_SEL -2, a part index, a group id from groupSel), or null for nothing / out of range */
export function ownerOfSelection(params: ShapeParams, sel: number, mainSel = -2): ModOwner | null {
  if (sel === mainSel) return { kind: 'main' };
  if (isGroupSel(sel)) { const g = params.groups?.[groupIndexOf(sel)]; return g ? { kind: 'group', id: g.id } : null; }
  return sel >= 0 && sel < params.parts.length ? { kind: 'part', index: sel } : null;
}

/** the modifier list of an owner (undefined when it has none or the owner is gone) */
export function modsOf(params: ShapeParams, o: ModOwner): Modifier[] | undefined {
  if (o.kind === 'main') return params.mods;
  if (o.kind === 'part') return params.parts[o.index]?.shape.mods;
  return params.groups?.find((g) => g.id === o.id)?.mods;
}

/** which owner holds exactly this modifier list (by identity: the live list a stack card edits); null when none does */
export function ownerOfMods(params: ShapeParams, mods: readonly Modifier[] | undefined): ModOwner | null {
  if (!mods) return null;
  if (params.mods === mods) return { kind: 'main' };
  const pi = params.parts.findIndex((p) => p.shape.mods === mods);
  if (pi >= 0) return { kind: 'part', index: pi };
  const g = params.groups?.find((q) => q.mods === mods);
  return g ? { kind: 'group', id: g.id } : null;
}

/** the shape whose orientation a modifier's "Shape axis" follows: a part's own, the main shape's for the main shape and its groups */
export function depthAxisOf(params: ShapeParams, o: ModOwner): number {
  return depthAxis(o.kind === 'part' ? params.parts[o.index]?.shape.orientation ?? params.orientation : params.orientation);
}

/** row-major 3x3 local -> world turn of an owner's items: the main shape's own turn for it; a part's or group's own turn after the main shape's. null = no turn */
export function ownerRotation(params: ShapeParams, o: ModOwner): number[] | null {
  const mv = params.values ?? {};
  const main: [number, number, number] = [mv.rotate_x ?? 0, mv.rotate_y ?? 0, mv.rotate_z ?? 0];
  let own: [number, number, number] = [0, 0, 0];
  if (o.kind === 'part') { const v = params.parts[o.index]?.shape.values ?? {}; own = [v.rotate_x ?? 0, v.rotate_y ?? 0, v.rotate_z ?? 0]; }
  else if (o.kind === 'group') { const g = params.groups?.find((q) => q.id === o.id); own = [g?.rx ?? 0, g?.ry ?? 0, g?.rz ?? 0]; }
  const mainTurned = !isIdentityTurn(main[0], main[1], main[2]), ownTurned = !isIdentityTurn(own[0], own[1], own[2]);
  if (!mainTurned && !ownTurned) return null;
  if (o.kind === 'main' || !ownTurned) return rotationMatrix(main[0], main[1], main[2]);
  const r = rotationMatrix(own[0], own[1], own[2]);
  return mainTurned ? mat3Mul(rotationMatrix(main[0], main[1], main[2]), r) : r;
}

/**
 * Replaces the modifier at `index` of `owner` with `next` (same kind only), in place. Returns false when the owner, the index or
 * the kind no longer matches, so a drag never writes into whatever now sits there after a delete, reorder or undo.
 */
export function setModAt(params: ShapeParams, o: ModOwner, index: number, next: Modifier): boolean {
  const list = modsOf(params, o);
  const cur = list?.[index];
  if (!list || !cur || cur.kind !== next.kind) return false;
  list[index] = { kind: next.kind, on: cur.on, v: { ...next.v } };
  return true;
}

// -- the active modifier (the one a stack card has selected) ----------------------------------------------------------

export interface ActiveMod { owner: ModOwner; index: number; kind: ModKind }

/**
 * Which modifier the viewport shows handles for. A stack card sets it (click on its header, its expand toggle or any of its
 * controls); the viewport reads it. Not stored in the project. Listeners run when it changes.
 */
export class ActiveModState {
  private cur: ActiveMod | null = null;
  private listeners = new Set<() => void>();

  get(): ActiveMod | null { return this.cur; }

  set(next: ActiveMod | null): void {
    const a = this.cur;
    if (a === next || (a && next && a.index === next.index && a.kind === next.kind && sameOwner(a.owner, next.owner))) return;
    this.cur = next;
    for (const l of [...this.listeners]) l();
  }

  /** a modifier was removed, moved or added in `owner`'s stack: keep the selection on the same modifier (or drop it when that one is gone) */
  reindex(owner: ModOwner, change: { removed?: number; inserted?: number; swapped?: [number, number] }): void {
    const a = this.cur;
    if (!a || !sameOwner(a.owner, owner)) return;
    let index = a.index;
    if (change.removed !== undefined) { if (index === change.removed) { this.set(null); return; } if (index > change.removed) index--; }
    if (change.inserted !== undefined && index >= change.inserted) index++;
    if (change.swapped) { const [x, y] = change.swapped; if (index === x) index = y; else if (index === y) index = x; }
    this.set({ owner: a.owner, index, kind: a.kind });
  }

  subscribe(fn: () => void): () => void { this.listeners.add(fn); return () => { this.listeners.delete(fn); }; }
}

/** the one shared selection (ui/modStack.ts writes it, ui/modGizmo.ts reads it) */
export const activeMod = new ActiveModState();

/** The active modifier if it still exists and still is the kind it was selected as: where it is now, with its owner. */
export function resolveActive(params: ShapeParams, a: ActiveMod | null): { owner: ModOwner; index: number; mod: Modifier } | null {
  if (!a) return null;
  const mod = modsOf(params, a.owner)?.[a.index];
  return mod && mod.kind === a.kind ? { owner: a.owner, index: a.index, mod } : null;
}
