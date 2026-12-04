// Group rotation about a movable pivot (web only). Pure helpers, no DOM.
//
// A group may carry a rotation (Group.rx/ry/rz, degrees) and a pivot (Group.pivot). The pivot is a point of the group's
// grid (its cells after the group's modifiers and mirror): an anchor on the grid's bounding box plus a whole-block offset.
// Rotating about P: turn the grid about its own centre C (rotateGrid), then move it by (I - R)(P - C), rounded.

import type { Grid } from './grid';
import { fdiv } from './mathx';
import { rotateGrid, rotationMatrix } from './transform';
import type { Group } from './types';

/** 0 = Center of the grid bounds, 1 = Base center (centre x/z, lowest y), 2 = Min corner, 3 = Max corner. */
export type PivotAnchor = 0 | 1 | 2 | 3;
export interface Pivot { anchor: PivotAnchor; x: number; y: number; z: number }
export interface Bounds3 { lo: readonly number[]; hi: readonly number[] }

export const MAX_PIVOT_OFFSET = 512;
export const PIVOT_ANCHORS = ['Center', 'Base center', 'Min corner', 'Max corner'] as const;

/** The default pivot: anchor Center, no offset. */
export const DEFAULT_PIVOT: Pivot = { anchor: 0, x: 0, y: 0, z: 0 };

/** True when the group has a non-zero rotation. */
export const groupTurned = (g: Pick<Group, 'rx' | 'ry' | 'rz'>): boolean => (g.rx ?? 0) % 360 !== 0 || (g.ry ?? 0) % 360 !== 0 || (g.rz ?? 0) % 360 !== 0;

/** True when the pivot is not the default (anchor Center, zero offsets). */
export const pivotMoved = (p: Pivot | undefined): boolean => !!p && (p.anchor !== 0 || p.x !== 0 || p.y !== 0 || p.z !== 0);

/** Middle block of the bounds, the same whole-block centre rotateGrid turns about. */
export function boundsCenter(b: Bounds3): [number, number, number] {
  return [fdiv(b.lo[0] + b.hi[0], 2), fdiv(b.lo[1] + b.hi[1], 2), fdiv(b.lo[2] + b.hi[2], 2)];
}

/** The pivot point (whole blocks) for a grid with bounds `b` (inclusive): anchor point plus the offsets. */
export function groupPivotPoint(b: Bounds3, pivot?: Pivot): [number, number, number] {
  const c = boundsCenter(b);
  const a = pivot?.anchor ?? 0;
  const base: [number, number, number] = a === 1 ? [c[0], b.lo[1], c[2]] : a === 2 ? [b.lo[0], b.lo[1], b.lo[2]] : a === 3 ? [b.hi[0], b.hi[1], b.hi[2]] : c;
  return [base[0] + (pivot?.x ?? 0), base[1] + (pivot?.y ?? 0), base[2] + (pivot?.z ?? 0)];
}

/** (I - R)(P - C), rounded: how far the turn about C must be moved to be a turn about P. */
function correction(m: number[], c: readonly number[], p: readonly number[]): number[] {
  const d = [p[0] - c[0], p[1] - c[1], p[2] - c[2]];
  return [0, 1, 2].map((a) => Math.round(d[a] - (m[a * 3] * d[0] + m[a * 3 + 1] * d[1] + m[a * 3 + 2] * d[2])) || 0);
}

/** Turns `g` about the point `p` (X, then Y, then Z, like the parts' turns). Returns `g` itself when there is no turn or nothing in it. */
export function rotateAboutPivot(g: Grid, rx: number, ry: number, rz: number, p: readonly number[]): Grid {
  if (rx % 360 === 0 && ry % 360 === 0 && rz % 360 === 0) return g;
  const tb = g.tight();
  if (!tb) return g;
  const info = { dy: 0 };
  const t = rotateGrid(g, rx, ry, rz, info);
  // rotateGrid keeps the lowest layer in place; a true turn does not
  t.translate(0, -info.dy, 0);
  const k = correction(rotationMatrix(rx, ry, rz), boundsCenter(tb), p);
  return t.translate(k[0], k[1], k[2]);
}

/**
 * Where a box (inclusive lo/hi, in the same coordinates as the group's grid before its own offset `off`) ends up after the
 * turn about `p`, as the bounds of its rotated corners. `c` is the centre of the grid that was turned. Exact at quarter turns.
 */
export function rotateBoxAboutPivot(b: Bounds3, rx: number, ry: number, rz: number, c: readonly number[], p: readonly number[], off: readonly number[] = [0, 0, 0]): { lo: number[]; hi: number[] } {
  const m = rotationMatrix(rx, ry, rz);
  const k = correction(m, c, p);
  const lo = [Infinity, Infinity, Infinity], hi = [-Infinity, -Infinity, -Infinity];
  for (let corner = 0; corner < 8; corner++) {
    const d = [((corner & 1) ? b.hi[0] : b.lo[0]) - off[0] - c[0], ((corner & 2) ? b.hi[1] : b.lo[1]) - off[1] - c[1], ((corner & 4) ? b.hi[2] : b.lo[2]) - off[2] - c[2]];
    for (let a = 0; a < 3; a++) {
      const v = Math.round(m[a * 3] * d[0] + m[a * 3 + 1] * d[1] + m[a * 3 + 2] * d[2]) + c[a] + k[a] + off[a];
      if (v < lo[a]) lo[a] = v;
      if (v > hi[a]) hi[a] = v;
    }
  }
  return { lo, hi };
}
