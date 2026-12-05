// Pure logic for rotating and scaling several selected objects (parts and groups, never the main shape) about ONE shared pivot:
// the middle cell of their joint box. No DOM, no three. Tested in tests/multi-transform.test.ts.
//
// Rotate: every object turns by the same world rotation Rw and orbits the pivot. Its own turn (a part's rotate_x/y/z, a group's
// rx/ry/rz) becomes Q^T Rw Q R_old (Q = the turns that sit above it: the main shape's, and the group's for a member part),
// decomposed back to X-then-Y-then-Z angles, and its offset moves by (I - Rw)(P - a) (P = pivot cell, a = the cell the object
// turns about on its own: a group's pivot cell, else the middle cell of a part's box), rounded to blocks.
// Scale: every object scales by the same world factors (per axis, mapped to its local axes) and moves so its box centre goes to
// pivot + factor * (centre - pivot); its own scale goes through scaleLogic (Size, its Stretch, or a linked object's instanceScale).
//
// The result is exact for quarter turns when the box centres line up; a part that turns also keeps its lowest layer in place, a
// scaled shape anchors on its base: both leave a gap of a block or two. `boxCorrections` turns the boxes of the finished build
// into the offsets that close it (the caller asks the worker for the boxes and repeats once or twice).

import { fdiv } from '../gen/mathx';
import { rotationMatrix } from '../gen/transform';
import type { ShapeParams } from '../gen/types';
import { MAIN_SEL, mainTurn, movableIds, worldToStoredDelta, type Box } from './gizmoLogic';
import { groupIndexOf, isGroupSel } from './groupSel';
import { applyScale, effectiveRelative, objectFrame, scaleBlockedReason, scaleStart, scaleText, worldToLocalFactors, type Factors, type ScaleResult, type ScaleStart, isUniform } from './scaleLogic';

type Vec = [number, number, number];
type Cells = { lo: number[]; hi: number[]; pivot?: number[] };

const POS = ['x', 'y', 'z'] as const;
const ROT = ['rotate_x', 'rotate_y', 'rotate_z'] as const;
const clamp = (v: number, lo: number, hi: number): number => Math.min(hi, Math.max(lo, v));

// ------------------------------------------------------------------------------------------------ rotation maths

const mul = (a: readonly number[], b: readonly number[]): number[] => {
  const o = new Array<number>(9).fill(0);
  for (let i = 0; i < 3; i++) for (let j = 0; j < 3; j++) for (let k = 0; k < 3; k++) o[i * 3 + j] += a[i * 3 + k] * b[k * 3 + j];
  return o;
};
const transpose = (m: readonly number[]): number[] => [m[0], m[3], m[6], m[1], m[4], m[7], m[2], m[5], m[8]];
const apply = (m: readonly number[], v: readonly number[]): Vec => [0, 1, 2].map((i) => m[i * 3] * v[0] + m[i * 3 + 1] * v[1] + m[i * 3 + 2] * v[2]) as Vec;

/** rotation about world axis `axis` by `degrees` (the same matrix a part's turn about that axis uses) */
export function axisRotation(axis: 0 | 1 | 2, degrees: number): number[] {
  return rotationMatrix(axis === 0 ? degrees : 0, axis === 1 ? degrees : 0, axis === 2 ? degrees : 0);
}

/** an angle wrapped into -180..180 (180 becomes -180 like the group turn) and rounded to 2 decimals; 0 never comes out as -0 */
export function wrapDegrees(v: number): number {
  const w = ((((v + 180) % 360) + 360) % 360) - 180;
  return Math.round(w * 100) / 100 || 0;
}

/** X-then-Y-then-Z angles (degrees) whose rotationMatrix is `m` (`rotationMatrix(rx, ry, rz) = Rz Ry Rx`); angles at quarter turns come out exact. */
export function eulerFromMatrix(m: readonly number[]): Vec {
  const deg = (r: number): number => (r * 180) / Math.PI;
  const sy = Math.max(-1, Math.min(1, -m[6]));
  const b = Math.asin(sy);
  let a: number, c: number;
  if (Math.abs(sy) > 1 - 1e-9) { a = 0; c = Math.atan2(-m[1], m[4]); } // gimbal: X and Z turn the same way, fold X into Z
  else { a = Math.atan2(m[7], m[8]); c = Math.atan2(m[3], m[0]); }
  const first: Vec = [wrapDegrees(deg(a)), wrapDegrees(deg(b)), wrapDegrees(deg(c))];
  // the same turn is also (a+180, 180-b, c+180): take the one with the smaller angles, so a half turn about y stays a Y turn
  const other: Vec = [wrapDegrees(deg(a) + 180), wrapDegrees(180 - deg(b)), wrapDegrees(deg(c) + 180)];
  const size = (v: Vec): number => Math.abs(v[0]) + Math.abs(v[1]) + Math.abs(v[2]);
  return size(other) < size(first) - 1e-9 ? other : first;
}

/** the cell in the middle of an inclusive cell box (the turn centre of the generator and of the group pivot Center) */
export function middleCell(b: { lo: readonly number[]; hi: readonly number[] }): Vec {
  return [fdiv(b.lo[0] + b.hi[0], 2), fdiv(b.lo[1] + b.hi[1], 2), fdiv(b.lo[2] + b.hi[2], 2)];
}

/** the object's world box middle as a continuous point (a cell's middle is its index + 0.5) */
const centre = (b: { lo: readonly number[]; hi: readonly number[] }): Vec => [(b.lo[0] + b.hi[0] + 1) / 2, (b.lo[1] + b.hi[1] + 1) / 2, (b.lo[2] + b.hi[2] + 1) / 2];

// ------------------------------------------------------------------------------------------------ the selection

export interface MultiItem {
  id: number;
  box: { lo: number[]; hi: number[] };
  /** the cell this object turns about on its own */
  anchor: Vec;
  /** its own turn when the gesture began (a part's rotate_x/y/z, a group's rx/ry/rz) */
  turn: Vec;
  /** its stored offset */
  pos: Vec;
  /** the turns above it: main shape (and group for a member part) */
  parent: number[];
  scale: ScaleStart;
}

export interface MultiStart {
  items: MultiItem[];
  /** the shared pivot: the middle cell of the joint box */
  pivot: Vec;
  /** the main shape's turn (stored offsets live before it) */
  mainTurn: Vec;
}

/**
 * Records the selection for a multi rotate / scale. `ids` are selection ids (the main shape is dropped, a part whose group is
 * selected rides with the group). `boxOf` gives an object's box in world cells (a group's box carries `pivot`). Null: nothing
 * movable, or an object without a box yet (the build is still pending).
 */
export function multiStart(params: ShapeParams, ids: readonly number[], boxOf: (id: number) => Cells | null): MultiStart | null {
  const mov = movableIds(params, ids);
  if (!mov.length) return null;
  const items: MultiItem[] = [];
  const lo = [Infinity, Infinity, Infinity], hi = [-Infinity, -Infinity, -Infinity];
  for (const id of mov) {
    const b = boxOf(id);
    const sc = scaleStart(params, id);
    if (!b || !sc || id === MAIN_SEL) return null;
    const grp = isGroupSel(id) ? params.groups?.[groupIndexOf(id)] : undefined;
    const part = id >= 0 ? params.parts[id] : undefined;
    const turn: Vec = grp ? [grp.rx ?? 0, grp.ry ?? 0, grp.rz ?? 0] : ROT.map((k) => part?.shape.values[k] ?? 0) as Vec;
    const own = rotationMatrix(turn[0], turn[1], turn[2]);
    const o = grp ?? part;
    items.push({
      id, box: { lo: [...b.lo], hi: [...b.hi] }, anchor: grp && b.pivot ? [b.pivot[0], b.pivot[1], b.pivot[2]] : middleCell(b), turn,
      pos: [o?.x ?? 0, o?.y ?? 0, o?.z ?? 0], parent: mul(objectFrame(params, id), transpose(own)), scale: sc,
    });
    for (let a = 0; a < 3; a++) { lo[a] = Math.min(lo[a], b.lo[a]); hi[a] = Math.max(hi[a], b.hi[a]); }
  }
  return { items, pivot: middleCell({ lo, hi }), mainTurn: mainTurn(params) };
}

/** the shared pivot as a continuous point (the middle of its cell), for drawing and the target maths */
export const pivotPoint = (ms: Pick<MultiStart, 'pivot'>): Vec => [ms.pivot[0] + 0.5, ms.pivot[1] + 0.5, ms.pivot[2] + 0.5];

/** Where a finished transform should leave an object: its box middle (continuous world point). */
export type Targets = Map<number, Vec>;

function setOffset(params: ShapeParams, it: MultiItem, stored: readonly number[]): void {
  const o = isGroupSel(it.id) ? params.groups?.[groupIndexOf(it.id)] : params.parts[it.id];
  if (o) for (let a = 0; a < 3; a++) o[POS[a]] = clamp(it.pos[a] + stored[a], -512, 512);
}

// ------------------------------------------------------------------------------------------------ rotate

/** Result of one rotate step: what the objects should look like (for the box check) and the readout text. */
export interface RotateResult { targets: Targets; text: string }

/**
 * Turns every object about world axis `axis` by `degrees` around the shared pivot, writing the draft `params` from the recorded
 * start (absolute: it can run on every pointer step). `extra` is the correction found so far per object (stored offsets).
 */
export function rotateMulti(params: ShapeParams, ms: MultiStart, axis: 0 | 1 | 2, degrees: number, extra?: ReadonlyMap<number, readonly number[]>): RotateResult {
  const rw = axisRotation(axis, degrees);
  const pc = pivotPoint(ms);
  const targets: Targets = new Map();
  for (const it of ms.items) {
    const own = rotationMatrix(it.turn[0], it.turn[1], it.turn[2]);
    const next = eulerFromMatrix(mul(transpose(it.parent), mul(rw, mul(it.parent, own))));
    if (isGroupSel(it.id)) {
      const g = params.groups?.[groupIndexOf(it.id)];
      if (g) (['rx', 'ry', 'rz'] as const).forEach((k, a) => { if (next[a]) g[k] = next[a]; else delete g[k]; });
    } else {
      const sv = params.parts[it.id]?.shape.values;
      if (sv) ROT.forEach((k, a) => { sv[k] = next[a]; });
    }
    // orbit: (I - Rw)(P - a), in cells, rounded; through the main shape's turn into the stored offset
    const d = [ms.pivot[0] - it.anchor[0], ms.pivot[1] - it.anchor[1], ms.pivot[2] - it.anchor[2]];
    const rd = apply(rw, d);
    const world = [0, 1, 2].map((a) => Math.round(d[a] - rd[a]) + 0);
    const stored = worldToStoredDelta(world, ms.mainTurn);
    const e = extra?.get(it.id);
    setOffset(params, it, [stored[0] + (e?.[0] ?? 0), stored[1] + (e?.[1] ?? 0), stored[2] + (e?.[2] ?? 0)]);
    const c = centre(it.box);
    const r = apply(rw, [c[0] - pc[0], c[1] - pc[1], c[2] - pc[2]]);
    targets.set(it.id, [pc[0] + r[0], pc[1] + r[1], pc[2] + r[2]]);
  }
  return { targets, text: `${degrees > 0 ? '+' : ''}${degrees}° ${'XYZ'[axis]}${ms.items.length > 1 ? ` (${ms.items.length})` : ''}` };
}

// ------------------------------------------------------------------------------------------------ scale

export interface ScaleMultiResult { targets: Targets; text: string; /** per object, what its own scale wrote */ results: Map<number, ScaleResult> }

/**
 * The first reason a world scale `rel` cannot be applied to the selection, or null. A per-axis factor needs every object to be
 * turned in quarter steps (its local axes then follow the world axes); a non-neutral scale needs a modifier slot where it goes.
 */
export function multiScaleBlock(ms: MultiStart, rel: Factors): string | null {
  for (const it of ms.items) {
    const local = worldToLocalFactors(rel, it.scale.frame);
    if (!local) return 'A turned object only scales uniformly: use S without an axis, or turn it by quarter steps';
    const viaSize = it.scale.sizeOk && isUniform(local);
    const why = scaleBlockedReason(it.scale, [0, 1, 2].map((a) => it.scale.v[a] * local[a]), viaSize);
    if (why) return why;
  }
  return null;
}

/**
 * Scales every object by the world factors `rel` (1 = unchanged) about the shared pivot, writing the draft `params` from the
 * recorded start. All or none: when one object cannot take it nothing is written and the reason is returned instead.
 */
export function scaleMulti(params: ShapeParams, ms: MultiStart, rel: Factors, snap: boolean, extra?: ReadonlyMap<number, readonly number[]>): ScaleMultiResult | { reason: string } {
  const reason = multiScaleBlock(ms, rel);
  if (reason) return { reason };
  const pc = pivotPoint(ms);
  const targets: Targets = new Map();
  const results = new Map<number, ScaleResult>();
  for (const it of ms.items) {
    const local = worldToLocalFactors(rel, it.scale.frame)!;
    const r = applyScale(params, it.scale, local, snap);
    if (!r) return { reason: scaleBlockedReason(it.scale, [0, 1, 2].map((a) => it.scale.v[a] * local[a]), false) ?? 'Cannot scale this object' };
    results.set(it.id, r);
    const e = effectiveRelative(it.scale, r); // what really changed (clamped factors, rounded size)
    const c = centre(it.box);
    const identity = it.scale.frame.every((v, i) => Math.abs(v - (i % 4 === 0 ? 1 : 0)) < 1e-6);
    const world = [0, 1, 2].map((a) => {
      // a base-anchored shape (Stretch, unturned) grows upward from its lowest layer: its middle moves by half the growth on y
      const ref = a === 1 && identity ? it.box.lo[1] - pc[1] : c[a] - pc[a];
      return Math.round((e[a] - 1) * ref) + 0;
    });
    const stored = worldToStoredDelta(world, ms.mainTurn);
    const x = extra?.get(it.id);
    setOffset(params, it, [stored[0] + (x?.[0] ?? 0), stored[1] + (x?.[1] ?? 0), stored[2] + (x?.[2] ?? 0)]);
    targets.set(it.id, [pc[0] + e[0] * (c[0] - pc[0]), pc[1] + e[1] * (c[1] - pc[1]), pc[2] + e[2] * (c[2] - pc[2])]);
  }
  const shown = [...results.values()][0];
  return { targets, results, text: `${scaleText(shown)}${ms.items.length > 1 ? ` (${ms.items.length})` : ''}` };
}

// ------------------------------------------------------------------------------------------------ closing the gap

/**
 * The stored-offset change per object that moves its box middle onto the target, given the boxes of the build as it is now.
 * Objects already within half a block of their target are left out; empty map = done. The world move goes through the main turn.
 */
export function boxCorrections(targets: Targets, boxOf: (id: number) => Box, mainTurnDeg: readonly [number, number, number]): Map<number, Vec> {
  const out = new Map<number, Vec>();
  for (const [id, want] of targets) {
    const b = boxOf(id);
    if (!b) continue;
    const have = centre(b);
    const d = [0, 1, 2].map((a) => Math.round(want[a] - have[a]) + 0);
    if (d.some((v) => v !== 0)) out.set(id, worldToStoredDelta(d, mainTurnDeg));
  }
  return out;
}

/** adds `fix` (from boxCorrections) to the running per-object correction */
export function addCorrections(sum: Map<number, Vec>, fix: ReadonlyMap<number, readonly number[]>): void {
  for (const [id, f] of fix) { const s = sum.get(id) ?? [0, 0, 0]; sum.set(id, [s[0] + f[0], s[1] + f[1], s[2] + f[2]]); }
}
