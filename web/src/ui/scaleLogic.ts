// Pure logic for scaling one object (the main shape, a part or a group) on all three axes, shared by the gizmo's cube and axis
// handles, the S modal (mouse and typed values) and the Transform panel (Scale X/Y/Z, exact dimensions, lock proportions).
// No DOM, no three. Tested in tests/scale-logic.test.ts.
//
// Where a scale is written (ScaleStart.target):
//  - 'stretch': a Stretch modifier in the object's own stack (shape.mods, params.mods for the main shape, group.mods). An existing
//    one (the first, on or off) is edited; otherwise one is made: a shape gets it as its LAST modifier (so it scales the whole
//    result, copies of an Array included), a group at the top (as before). Back at 1,1,1 a stretch this gesture made is removed.
//  - 'instance': a linked group / part keeps its modifiers from the original, so its own scale is Group.instanceScale /
//    Part.instanceScale ([x,y,z], local multipliers, deleted at 1,1,1), written independent of the resolved stack. The generator
//    adds one final Stretch after the resolved stack, so a non-neutral scale needs a free slot (mods.length < MAX_MODS).
//  - 'size': a shape with a size slider takes a UNIFORM scale through Size (as before). A non-uniform one (an axis key, a single
//    Scale / dimension box) goes to the stretch / instance target instead; the other one is put back, so a gesture can switch.
// Sculpt, text and schematic shapes have no size: they always use the stretch / instance target.

import { MAX_MODS, defaultMod } from '../gen/mods';
import { rotationMatrix } from '../gen/transform';
import type { Modifier, ShapeParams } from '../gen/types';
import { MAIN_SEL, type StretchStart } from './gizmoLogic';
import { groupIndexOf, isGroupSel } from './groupSel';

export type Factors = [number, number, number];
export const NEUTRAL: Readonly<Factors> = [1, 1, 1];
/** Stretch range of the modifier spec (src/gen/mods.ts) */
export const FACTOR_MIN = 0.1;
export const FACTOR_MAX = 4;
const EPS = 1e-9;

export const isNeutral = (f: readonly number[]): boolean => f.every((v) => Math.abs(v - 1) < EPS);
export const isUniform = (f: readonly number[]): boolean => Math.abs(f[0] - f[1]) < EPS && Math.abs(f[1] - f[2]) < EPS;
const clampInt = (v: number, lo: number, hi: number): number => Math.min(hi, Math.max(lo, Math.round(v)));

/** One axis factor clamped to 0.1..4 and rounded to 4 decimals (what the modifier keeps); `snap` rounds to the 0.05 drag step first. */
export function factorValue(v: number, snap = false): number {
  const x = Number.isFinite(v) ? v : 1;
  const s = snap ? Math.round(x / 0.05) * 0.05 : x;
  return Math.round(Math.min(FACTOR_MAX, Math.max(FACTOR_MIN, s)) * 10000) / 10000;
}

/**
 * The relative factor per axis for one factor and an axis constraint (-1 none = uniform, a = that axis only, `plane` = every axis
 * but `axis`, like Shift+X in Blender).
 */
export function relativeFactors(factor: number, axis: -1 | 0 | 1 | 2, plane = false): Factors {
  if (axis < 0) return [factor, factor, factor];
  return [0, 1, 2].map((a) => ((plane ? a !== axis : a === axis) ? factor : 1)) as Factors;
}

/** start * rel per axis, clamped to the Stretch range (`snap`: to 0.05 steps, for mouse drags; typed values keep 4 decimals) */
export function composeFactors(start: readonly number[], rel: readonly number[], snap: boolean): Factors {
  return [0, 1, 2].map((a) => factorValue(start[a] * rel[a], snap)) as Factors;
}

/**
 * Lock proportions: `value` on `axis` with the other axes keeping their ratio to it. The ratio is limited so that no axis leaves
 * 0.1..4 (the proportions are never bent to fit), so asking for more than the largest axis allows stops at the limit.
 */
export function lockedFactors(cur: readonly number[], axis: 0 | 1 | 2, value: number): Factors {
  const want = value / cur[axis];
  let lo = 0, hi = Infinity;
  for (const c of cur) { lo = Math.max(lo, FACTOR_MIN / c); hi = Math.min(hi, FACTOR_MAX / c); }
  const r = Math.min(hi, Math.max(lo, want));
  return cur.map((c) => factorValue(c * r)) as Factors;
}

/**
 * New factors for an exact size of `target` blocks along `axis`, when the object measures `dims` now (its box) with the factors
 * `cur`. `lock` takes the other axes along with the same ratio. The box is a rounded result, so this can be a block off:
 * call it again with the new factors and the new dims (refine) until they match.
 */
export function dimsFactor(cur: readonly number[], dims: readonly number[], axis: 0 | 1 | 2, target: number, lock: boolean): Factors {
  const want = (cur[axis] * Math.max(1, Math.round(target))) / Math.max(1, dims[axis]);
  return lock ? lockedFactors(cur, axis, want) : cur.map((c, a) => (a === axis ? factorValue(want) : c)) as Factors;
}

/** size of an inclusive cell box in blocks */
export const boxDims = (b: { lo: readonly number[]; hi: readonly number[] }): [number, number, number] => [b.hi[0] - b.lo[0] + 1, b.hi[1] - b.lo[1] + 1, b.hi[2] - b.lo[2] + 1];

// ------------------------------------------------------------------------------------------------ axes of a turned object

const mul = (a: readonly number[], b: readonly number[]): number[] => {
  const o = new Array<number>(9).fill(0);
  for (let i = 0; i < 3; i++) for (let j = 0; j < 3; j++) for (let k = 0; k < 3; k++) o[i * 3 + j] += a[i * 3 + k] * b[k * 3 + j];
  return o;
};
const turnOf = (rx = 0, ry = 0, rz = 0): number[] => rotationMatrix(rx, ry, rz);

/** Matrix from an object's own axes to world axes: the main shape's turn, then (for a part in a group) the group's turn, then the part's own. */
export function objectFrame(params: ShapeParams, id: number): number[] {
  const v = params.values ?? {};
  const main = turnOf(v.rotate_x, v.rotate_y, v.rotate_z);
  if (id === MAIN_SEL) return main;
  if (isGroupSel(id)) { const g = params.groups?.[groupIndexOf(id)]; return g ? mul(main, turnOf(g.rx, g.ry, g.rz)) : main; }
  const part = params.parts[id];
  if (!part) return main;
  const grp = part.group !== undefined ? params.groups?.find((g) => g.id === part.group) : undefined;
  const pv = part.shape.values ?? {};
  const own = turnOf(pv.rotate_x, pv.rotate_y, pv.rotate_z);
  return mul(grp ? mul(main, turnOf(grp.rx, grp.ry, grp.rz)) : main, own);
}

/** For a quarter-turn frame: perm[j] = the world axis local axis j lies along (and sign[j] its direction); null at any other angle. */
export function axisPermutation(m: readonly number[]): { perm: [number, number, number]; sign: [number, number, number] } | null {
  const perm: number[] = [], sign: number[] = [];
  for (let j = 0; j < 3; j++) {
    let at = -1;
    for (let i = 0; i < 3; i++) {
      const v = m[i * 3 + j];
      if (Math.abs(Math.abs(v) - 1) < 1e-6) { if (at >= 0) return null; at = i; sign[j] = v > 0 ? 1 : -1; } else if (Math.abs(v) > 1e-6) return null;
    }
    if (at < 0) return null;
    perm[j] = at;
  }
  return new Set(perm).size === 3 ? { perm: perm as [number, number, number], sign: sign as [number, number, number] } : null;
}

/** World per-axis factors as the object's local ones (a uniform factor is the same everywhere); null: turned at an angle, only uniform scales work. */
export function worldToLocalFactors(world: Factors, frame: readonly number[]): Factors | null {
  if (isUniform(world)) return [...world] as Factors;
  const p = axisPermutation(frame);
  return p ? ([0, 1, 2].map((j) => world[p.perm[j]]) as Factors) : null;
}
/** The other way: local per-axis values as world axes (same rule). */
export function localToWorldFactors(local: Factors, frame: readonly number[]): Factors | null {
  if (isUniform(local)) return [...local] as Factors;
  const p = axisPermutation(frame);
  if (!p) return null;
  const out: Factors = [1, 1, 1];
  for (let j = 0; j < 3; j++) out[p.perm[j]] = local[j];
  return out;
}
/** A box size along world axes as sizes along the object's local axes (for exact dimensions of a quarter-turned object); null at other angles. */
export function worldToLocalDims(dims: readonly number[], frame: readonly number[]): [number, number, number] | null {
  const p = axisPermutation(frame);
  return p ? ([0, 1, 2].map((j) => dims[p.perm[j]]) as [number, number, number]) : null;
}

// ------------------------------------------------------------------------------------------------ the stretch modifier an edit works on

/** where a stretch made by a gesture goes in its stack */
export type StretchSlot = 'top' | 'end';
export interface StretchEdit extends StretchStart { at: StretchSlot }

/** The stretch an edit works on: the first existing one (on or off), else a new one is needed (`created`). null: no room for a new one. */
export function stretchEditStart(mods: readonly Modifier[] | undefined, at: StretchSlot): StretchEdit | null {
  const list = mods ?? [];
  const index = list.findIndex((m) => m.kind === 'stretch');
  if (index >= 0) { const v = list[index].v; return { index, created: false, v: [v.x ?? 1, v.y ?? 1, v.z ?? 1], at }; }
  if (list.length >= MAX_MODS) return null;
  return { index: -1, created: true, v: [1, 1, 1], at };
}

/**
 * Writes the factors `v` into the stretch of `owner` (idempotent, called on every pointer step). An existing modifier is edited and
 * switched on; one the gesture made is inserted (top or end) and removed again, with an emptied mods list, when `v` is all 1.
 */
export function applyStretchFactors(owner: { mods?: Modifier[] }, st: StretchEdit, v: Factors): void {
  const mods = owner.mods ?? (owner.mods = []);
  if (!st.created) {
    const m = mods[st.index];
    if (m && m.kind === 'stretch') { m.on = true; m.v = { ...m.v, x: v[0], y: v[1], z: v[2] }; }
    if (!mods.length) delete owner.mods;
    return;
  }
  const at = mods.findIndex((m) => m.kind === 'stretch'); // there was none at the start, so any is ours
  if (isNeutral(v)) { if (at >= 0) mods.splice(at, 1); }
  else if (at >= 0) mods[at].v = { x: v[0], y: v[1], z: v[2] };
  else { const m = defaultMod('stretch'); m.v = { x: v[0], y: v[1], z: v[2] }; if (st.at === 'top') mods.unshift(m); else mods.push(m); }
  if (!mods.length) delete owner.mods;
}

/** Writes a linked object's own scale (deleted when neutral). */
export function setInstanceScale(owner: { instanceScale?: [number, number, number] }, v: Factors): void {
  if (isNeutral(v)) delete owner.instanceScale; else owner.instanceScale = [v[0], v[1], v[2]];
}

/**
 * The modifiers a linked object's own scale is added after: g.mods / shape.mods as resolved from the original. This is what
 * the generator runs; the instance scale becomes one more (final) Stretch behind them. Helper for the parent's expansion.
 */
export function withInstanceScale(mods: readonly Modifier[] | undefined, scale: readonly number[] | undefined): Modifier[] {
  const out = (mods ?? []).map((m) => ({ ...m, v: { ...m.v } }));
  if (!scale || isNeutral(scale) || out.length >= MAX_MODS) return out;
  const m = defaultMod('stretch');
  m.v = { x: scale[0], y: scale[1], z: scale[2] };
  out.push(m);
  return out;
}

// ------------------------------------------------------------------------------------------------ one object's scale gesture

/** shapes without a size slider (their extent comes from cells or text): scaled through Stretch only */
export const STRETCH_ONLY = new Set(['SCULPT', 'SCHEMATIC', 'TEXT']);

export interface ScaleStart {
  id: number;
  /** a uniform scale goes through Size (shapes with a size slider) */
  sizeOk: boolean;
  /** size when the gesture began */
  size: number;
  /** where per-axis scales go */
  target: 'stretch' | 'instance';
  /** the target's factors when the gesture began */
  v: Factors;
  /** stretch target: the modifier edit (null: none yet and the stack is full) */
  st: StretchEdit | null;
  /** a non-neutral target scale has a modifier slot to live in (stretch: an existing stretch or a free slot; instance: the final slot) */
  room: boolean;
  /** local axes -> world axes of this object (identity when unturned) */
  frame: number[];
  /** the object's name for messages */
  name: string;
}

/** The owner of the object's modifiers / size: params for the main shape, the part's shape, or the group. */
function stackOwner(params: ShapeParams, id: number): ({ mods?: Modifier[] } & { size?: number }) | undefined {
  if (id === MAIN_SEL) return params;
  if (isGroupSel(id)) return params.groups?.[groupIndexOf(id)];
  return params.parts[id]?.shape;
}
function scaleOwner(params: ShapeParams, id: number): { instanceScale?: [number, number, number] } | undefined {
  if (isGroupSel(id)) return params.groups?.[groupIndexOf(id)];
  return id >= 0 ? params.parts[id] : undefined;
}

/** Records how object `id` is scaled right now (null when there is no such object). */
export function scaleStart(params: ShapeParams, id: number): ScaleStart | null {
  const owner = stackOwner(params, id);
  if (!owner) return null;
  const grp = isGroupSel(id) ? params.groups?.[groupIndexOf(id)] : undefined;
  const part = id >= 0 ? params.parts[id] : undefined;
  const linked = (grp ?? part)?.instanceOf !== undefined;
  const shape = id === MAIN_SEL ? params : part?.shape;
  const sizeOk = !grp && !!shape && !STRETCH_ONLY.has(shape.type);
  const frame = objectFrame(params, id);
  const name = grp ? 'this group' : id === MAIN_SEL ? 'the main shape' : 'this part';
  if (linked) {
    const so = scaleOwner(params, id)!;
    const cur = so.instanceScale;
    return { id, sizeOk, size: shape?.size ?? 0, target: 'instance', v: cur ? [cur[0], cur[1], cur[2]] : [1, 1, 1], st: null, room: (owner.mods?.length ?? 0) < MAX_MODS, frame, name };
  }
  const st = stretchEditStart(owner.mods, grp ? 'top' : 'end');
  return { id, sizeOk, size: shape?.size ?? 0, target: 'stretch', v: st ? [...st.v] as Factors : [1, 1, 1], st, room: !!st, frame, name };
}

/** Why a scale to the (clamped) factors `v` cannot be written, or null. A neutral result never needs room. */
export function scaleBlockedReason(s: ScaleStart, v: readonly number[], uniformViaSize: boolean): string | null {
  if (uniformViaSize || isNeutral(v) || s.room) return null;
  return s.target === 'instance'
    ? `A linked scale needs a free modifier slot for its final Stretch: the stack of ${s.name} is full. Remove a modifier on the original`
    : `Modifier stack is full: remove one to scale ${s.name}`;
}

export interface ScaleResult { v: Factors; /** set when the scale went through Size */ size: number | null }

/**
 * Applies a relative scale (`rel` per local axis, 1 = unchanged) to the draft `params`, from the start recorded in `s` (absolute,
 * so it can run on every pointer step). A uniform one on a shape with a size slider changes Size and puts the stretch target
 * back; anything else sets the stretch / instance scale and puts Size back. Returns what was written, or null (blocked: nothing written).
 */
export function applyScale(params: ShapeParams, s: ScaleStart, rel: Factors, snap: boolean): ScaleResult | null {
  const owner = stackOwner(params, s.id);
  if (!owner) return null;
  const viaSize = s.sizeOk && isUniform(rel);
  const v = viaSize ? s.v : composeFactors(s.v, rel, snap);
  if (scaleBlockedReason(s, v, viaSize)) return null;
  // the target: its start value on the size route, else the new one
  if (s.target === 'instance') { const so = scaleOwner(params, s.id); if (so) setInstanceScale(so, v); }
  else if (s.st) applyStretchFactors(owner, s.st, v);
  if (s.sizeOk) owner.size = viaSize ? clampInt(s.size * rel[0], 1, 256) : s.size;
  return { v, size: viaSize ? (owner.size ?? null) : null };
}

/** Removes the object's own stretch / instance scale (and nothing else); false when there was none. */
export function clearScale(params: ShapeParams, id: number): boolean {
  const owner = stackOwner(params, id);
  if (!owner) return false;
  const part = id >= 0 ? params.parts[id] : undefined;
  const grp = isGroupSel(id) ? params.groups?.[groupIndexOf(id)] : undefined;
  if ((grp ?? part)?.instanceOf !== undefined) {
    const so = scaleOwner(params, id);
    if (!so || !so.instanceScale) return false;
    delete so.instanceScale;
    return true;
  }
  const at = owner.mods?.findIndex((m) => m.kind === 'stretch') ?? -1;
  if (at < 0) return false;
  owner.mods!.splice(at, 1);
  if (!owner.mods!.length) delete owner.mods;
  return true;
}

/** the factors an object's own scale holds right now (1,1,1 when none): the stretch's, or the instance scale */
export function currentFactors(params: ShapeParams, id: number): Factors {
  const s = scaleStart(params, id);
  return s ? [...s.v] as Factors : [1, 1, 1];
}

/** Readout while scaling: `Scale 1.5x`, `Scale X 2 · Y 1 · Z 0.5`, or `Size 18 (uniform)` when it went through Size. */
export function scaleText(r: ScaleResult): string {
  if (r.size !== null) return `Size ${r.size} (uniform)`;
  if (isUniform(r.v)) return `Scale ${Math.round(r.v[0] * 100) / 100}x`;
  return `Scale ${r.v.map((x, a) => `${'XYZ'[a]} ${Math.round(x * 100) / 100}`).join(' · ')}`;
}

/** world per-axis relative factor a result stands for (what changed against the start), for placing neighbours */
export function effectiveRelative(s: ScaleStart, r: ScaleResult): Factors {
  if (r.size !== null) { const f = s.size > 0 ? r.size / s.size : 1; return [f, f, f]; }
  const local: Factors = [0, 1, 2].map((a) => (s.v[a] > 0 ? r.v[a] / s.v[a] : 1)) as Factors;
  const w = localToWorldFactors(local, s.frame);
  if (w) return w;
  const g = Math.cbrt(local[0] * local[1] * local[2]);
  return [g, g, g];
}

