// Where the cells of a SCULPT object land in the view, for the sculpt editor (sculptEdit.ts). Pure: no three, no DOM.
//
// A sculpt's own cells (the sculpt code) are not what the view shows. Generation moves them: the part's offset, its group's
// offset, the main shape's anchor offset, and turns (the part, its group, the main shape) about the middle of whatever
// they turn. A turn's pivot is the bounds of the grid it turns, so every edit that changes those bounds moves the turned
// result: no fixed mapping exists for a turned or bounds-anchored object.
//
//   world  the placement is a plain shift (no turn, no bounds-dependent anchor, no repeat / mirror / modifier / hidden):
//          view cell = sculpt cell + offset, exactly, and edits happen in place on the model in the view.
//   source anything else: the editor shows the source sculpt alone, in its own coordinates, and edits those cells. Every
//          design setting (turn, anchor, group, path, modifiers) stays as it is and applies again when editing ends.
//   none   nothing to edit (not a sculpt, nothing selected, a linked instance).
//
// Order of generation (gen/index.ts layout()): the part's modifiers -> its turn -> its offset; inside a group: group modifiers
// -> mirror -> turn about the pivot -> the group's offset -> repeat; then the main shape's turn and anchor. The shift is
// part.xyz + group.xyz - anchor offsets, which only holds when none of the others is on.

import type { Grid } from '../gen/grid';
import { modifiersActive } from '../gen/modifiers';
import { groupTurned } from '../gen/groupPivot';
import { SCULPT } from '../gen/sculptCode';
import { allFaces, dirOf, DIRS } from '../gen/sculpt';
import type { Group, ShapeParams } from '../gen/types';
import { MAIN_SEL } from './gizmoLogic';

export type Vec3 = [number, number, number];

export type SculptSpace =
  | { mode: 'world'; offset: Vec3 }
  | { mode: 'source'; reason: string }
  | { mode: 'none'; reason: string };

const num = (s: ShapeParams, k: string): number => s.values[k] ?? 0;
const turned = (s: ShapeParams): boolean => ['rotate_x', 'rotate_y', 'rotate_z'].some((k) => num(s, k) % 360 !== 0);
const hasPlanes = (m: ShapeParams['mirror']): boolean => !!m && Object.keys(m).some((k) => m[k as 'x' | 'y' | 'z'] !== undefined);
const modsOn = (s: { mods?: { on: boolean }[] }): boolean => !!s.mods?.some((m) => m.on);

/** The group a part sits in (by id), or undefined */
function groupOf(p: ShapeParams, part: ShapeParams['parts'][number]): Group | undefined {
  return part.group === undefined ? undefined : p.groups?.find((g) => g.id === part.group);
}

/**
 * Why an object's placement is more than a plain shift, one reason (shown to the person). `s` is the sculpt's own shape params;
 * `part` / `group` are set for a part.
 */
function shiftBlockers(p: ShapeParams, s: ShapeParams, part: ShapeParams['parts'][number] | undefined, group: Group | undefined): string[] {
  const why: string[] = [];
  if (s.hidden || group?.hidden) why.push('it is hidden');
  if (p.sizing === 'PATH') why.push('Path sizing repeats the shape along a curve');
  if (turned(p)) why.push('the main shape is turned');
  // anchor 0 (base center) with offsets is a plain shift; the other anchors follow the bounds of the whole build
  if (Math.round(num(p, 'anchor')) !== 0) why.push('the main shape\'s anchor follows the bounds of the build');
  if (part && turned(s)) why.push('the part is turned');
  // a part that carves or intersects has no visible cells of its own to click
  const carves = (op: string): boolean => op === 'SUBTRACT' || op === 'INTERSECT';
  if (part && (carves(part.operation) || (group && carves(group.operation)))) why.push('it carves out of the build instead of adding to it');
  if (modifiersActive(s) || modsOn(s)) why.push('modifiers reshape it');
  if (hasPlanes(s.mirror)) why.push('it is mirrored');
  if (part) {
    if (part.repeat > 1) why.push('the part repeats around the main shape');
    if (group) {
      if (groupTurned(group)) why.push('its group is turned');
      if (modsOn(group)) why.push('its group has modifiers');
      if (hasPlanes(group.mirror)) why.push('its group is mirrored');
      if (group.repeat > 1) why.push('its group repeats');
    }
  }
  return why;
}

/** How to edit the sculpt of the main shape (sel = MAIN_SEL) or of part number sel: in place (world), on the source cells, or not at all. */
export function sculptSpace(p: ShapeParams, sel: number): SculptSpace {
  const main = sel === MAIN_SEL;
  const part = main ? undefined : p.parts[sel];
  const s = main ? p : part?.shape;
  if (!s) return { mode: 'none', reason: 'Nothing selected.' };
  if (s.type !== SCULPT) return { mode: 'none', reason: 'Not a sculpt.' };
  if (part?.instanceOf !== undefined) return { mode: 'none', reason: 'This part is a linked instance: edit its original (Select original), or press Make unique.' };
  const group = part ? groupOf(p, part) : undefined;
  const why = shiftBlockers(p, s, part, group);
  if (why.length) return { mode: 'source', reason: why[0][0].toUpperCase() + why[0].slice(1) };
  const ax = Math.round(num(p, 'anchor_x')), ay = Math.round(num(p, 'anchor_y')), az = Math.round(num(p, 'anchor_z'));
  const off: Vec3 = [-ax || 0, -ay || 0, -az || 0];
  if (part) { off[0] += part.x + (group?.x ?? 0); off[1] += part.y + (group?.y ?? 0); off[2] += part.z + (group?.z ?? 0); }
  return { mode: 'world', offset: off };
}

/** a picked face of the view: the voxel, its face normal and the part label (null in a view without labels) */
export interface FacePick { x: number; y: number; z: number; nx: number; ny: number; nz: number; label: number | null }

/**
 * The picked face in the sculpt's own cells [x, y, z, direction], or null when it is not a face of this sculpt: the voxel belongs to
 * another object (label), is not a filled cell of `g` once the placement shift `off` is taken off, or the normal is not on an axis.
 * `label` is MAIN (-1) for the main shape or the part's index.
 */
export function localFace(g: Grid, off: readonly number[], label: number, p: FacePick | null): [number, number, number, number] | null {
  if (!p) return null;
  if (p.label !== null && p.label !== label) return null;
  const x = p.x - off[0], y = p.y - off[1], z = p.z - off[2], d = dirOf(p.nx, p.ny, p.nz);
  if (d < 0 || g.get(x, y, z) === 0) return null;
  return [x, y, z, d];
}

// -- picking a grid straight from the camera ray (source mode: the view's own mesh is hidden) ---------------------------

export interface GridHit {
  /** the cell the ray entered */
  x: number; y: number; z: number;
  /** the face it entered through (an axis-aligned unit vector pointing toward the ray) */
  nx: number; ny: number; nz: number;
  /** distance along the ray (as long as the direction is a unit vector) */
  t: number;
}

/**
 * First filled cell of `g` that a ray enters through a face (Amanatides & Woo). Cells are unit cubes at integer coordinates, a
 * cell (x,y,z) covering x..x+1. A ray that starts inside the grid inside a filled cell skips that cell (it has no entry face).
 */
export function pickGrid(g: Grid, o: readonly number[], d: readonly number[], maxT = Infinity): GridHit | null {
  if (g.sx === 0 || g.sy === 0 || g.sz === 0) return null;
  const lo = [g.x0, g.y0, g.z0], hi = [g.x0 + g.sx, g.y0 + g.sy, g.z0 + g.sz];
  let t0 = 0, t1 = maxT, entry = -1, entrySign = 0;
  for (let a = 0; a < 3; a++) {
    if (d[a] === 0) { if (o[a] < lo[a] || o[a] >= hi[a]) return null; continue; }
    let ta = (lo[a] - o[a]) / d[a], tb = (hi[a] - o[a]) / d[a];
    if (ta > tb) { const s = ta; ta = tb; tb = s; }
    if (ta > t0) { t0 = ta; entry = a; entrySign = d[a] > 0 ? -1 : 1; }
    if (tb < t1) t1 = tb;
    if (t0 > t1) return null;
  }
  const eps = 1e-7;
  const c = [0, 0, 0], step = [0, 0, 0], tMax = [Infinity, Infinity, Infinity], tDelta = [Infinity, Infinity, Infinity];
  for (let a = 0; a < 3; a++) {
    const p = o[a] + d[a] * (t0 + eps);
    c[a] = Math.min(hi[a] - 1, Math.max(lo[a], Math.floor(p)));
    if (d[a] === 0) continue;
    step[a] = d[a] > 0 ? 1 : -1;
    tDelta[a] = Math.abs(1 / d[a]);
    tMax[a] = ((d[a] > 0 ? c[a] + 1 : c[a]) - o[a]) / d[a];
  }
  let normal = [0, 0, 0];
  if (entry >= 0) normal[entry] = entrySign;
  let t = t0;
  for (let guard = 0; guard < g.sx + g.sy + g.sz + 3; guard++) {
    if (t > t1 + eps) return null;
    if (g.get(c[0], c[1], c[2]) !== 0 && (normal[0] !== 0 || normal[1] !== 0 || normal[2] !== 0)) return { x: c[0], y: c[1], z: c[2], nx: normal[0], ny: normal[1], nz: normal[2], t };
    let a = 0;
    if (tMax[1] < tMax[a]) a = 1;
    if (tMax[2] < tMax[a]) a = 2;
    if (tMax[a] === Infinity) return null;
    t = tMax[a];
    c[a] += step[a];
    tMax[a] += tDelta[a];
    if (c[a] < lo[a] || c[a] >= hi[a]) return null;
    normal = [0, 0, 0];
    normal[a] = -step[a];
  }
  return null;
}

// -- the source sculpt as a mesh -------------------------------------------------------------------------------------------

/** brightness per face direction (+x -x +y -y +z -z): a top light, like the build's own shading */
export const SOURCE_SHADE = [0.82, 0.7, 1.0, 0.5, 0.9, 0.62] as const;
/** base colour of the source sculpt (r, g, b, 0..1) */
export const SOURCE_COLOR = [0.62, 0.72, 0.9] as const;

/** One quad (two triangles) per exposed face of `g`, as position and colour buffers (three floats a vertex). */
export function sourceBuffers(g: Grid): { positions: Float32Array; colors: Float32Array; faces: number } {
  const f = allFaces(g);
  const n = f.length / 4;
  const positions = new Float32Array(n * 18), colors = new Float32Array(n * 18);
  let o = 0;
  for (let i = 0; i < f.length; i += 4) {
    const d = f[i + 3], a = d >> 1, u = (a + 1) % 3, v = (a + 2) % 3;
    const c = [f[i], f[i + 1], f[i + 2]];
    const plane = DIRS[d][a] > 0 ? c[a] + 1 : c[a];
    const shade = SOURCE_SHADE[d];
    const quad = [[0, 0], [1, 0], [1, 1], [0, 0], [1, 1], [0, 1]];
    for (const [du, dv] of quad) {
      const p = [0, 0, 0];
      p[a] = plane; p[u] = c[u] + du; p[v] = c[v] + dv;
      positions[o] = p[0]; positions[o + 1] = p[1]; positions[o + 2] = p[2];
      colors[o] = SOURCE_COLOR[0] * shade; colors[o + 1] = SOURCE_COLOR[1] * shade; colors[o + 2] = SOURCE_COLOR[2] * shade;
      o += 3;
    }
  }
  return { positions, colors, faces: n };
}
