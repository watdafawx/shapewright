// Where the cells of a SCULPT object land in the view, for the sculpt editor (sculptEdit.ts). Pure: no three, no DOM.
//
// A sculpt's own cells (the sculpt code) are not what the view shows. Generation moves them: the part's turn and offset, its group's
// turn about the group pivot and offset, the main shape's turn about the middle of the whole build and its anchor. Turn pivots and
// the anchor come from the bounds of what they act on, so the placement is rebuilt (cellMaps) after every edit that changes them.
//
//   world  the sculpt's cells map one to one onto the cells of the view by a whole-cell map, own = m * view cell + t (m a signed
//          permutation: a quarter turn composed with moves, exactly what generate() did). Picked voxel, face normal, selection,
//          hover, brush and every overlay go through that map, so edits happen in place on the assembled model.
//   source the placement is not such a map (any turn that is not a quarter turn, Path sizing, hidden, carving, modifiers, mirror,
//          repeat, an imported schematic in a build that needs the generator): the editor shows the source sculpt alone, in its
//          own coordinates, and edits those cells. Every design setting stays and applies again when editing ends. Labelled.
//   none   nothing to edit (not a sculpt, nothing selected, a linked instance).
//
// Order of generation (gen/index.ts layout()): the part's modifiers -> its turn -> its offset; inside a group: group modifiers
// -> mirror -> turn about the pivot -> the group's offset -> repeat; then the main shape's turn and anchor.

import type { Grid } from '../gen/grid';
import { cellMaps } from '../gen';
import { modifiersActive } from '../gen/modifiers';
import { groupTurned } from '../gen/groupPivot';
import { SCULPT } from '../gen/sculptCode';
import { allFaces, dirOf, DIRS } from '../gen/sculpt';
import type { AxisMask } from '../gen/sculptProportional';
import type { GenOptions, Group, ShapeParams } from '../gen/types';
import { MAIN_SEL } from './gizmoLogic';
import { moveVector, scaleAxes, type AxisState } from './sculptScale';

export type Vec3 = [number, number, number];

/** own cell = m * view cell + t. m: 3x3 signed permutation (row-major), exact integers. */
export interface Placement { m: readonly number[]; t: readonly number[] }

export type SculptSpace =
  | { mode: 'world'; place: Placement }
  | { mode: 'source'; reason: string }
  | { mode: 'none'; reason: string };

const IDENTITY: readonly number[] = [1, 0, 0, 0, 1, 0, 0, 0, 1];
const zero = (v: number): number => v || 0; // no negative zero

/** the placement of a plain move: own cell = view cell - offset */
export const shiftPlace = (offset: readonly number[]): Placement => ({ m: IDENTITY, t: [zero(-offset[0]), zero(-offset[1]), zero(-offset[2])] });
/** the source sculpt shown alone, as it is */
export const SOURCE_PLACE: Placement = shiftPlace([0, 0, 0]);
/** true when the placement has no turn (only a move) */
export const isShiftPlace = (pl: Placement): boolean => pl.m.every((v, i) => v === IDENTITY[i]);

/** the sculpt's own cell of a view cell */
export function localCell(pl: Placement, q: readonly number[]): Vec3 {
  const { m, t } = pl;
  return [zero(m[0] * q[0] + m[1] * q[1] + m[2] * q[2] + t[0]), zero(m[3] * q[0] + m[4] * q[1] + m[5] * q[2] + t[1]), zero(m[6] * q[0] + m[7] * q[1] + m[8] * q[2] + t[2])];
}
/** the view cell of a sculpt cell (m is a signed permutation, so its inverse is its transpose) */
export function worldCell(pl: Placement, s: readonly number[]): Vec3 {
  const { m, t } = pl;
  const d = [s[0] - t[0], s[1] - t[1], s[2] - t[2]];
  return [zero(m[0] * d[0] + m[3] * d[1] + m[6] * d[2]), zero(m[1] * d[0] + m[4] * d[1] + m[7] * d[2]), zero(m[2] * d[0] + m[5] * d[1] + m[8] * d[2])];
}
/** a view direction (an offset, not a point) in the sculpt's own axes */
export function localVec(pl: Placement, v: readonly number[]): Vec3 {
  const m = pl.m;
  return [zero(m[0] * v[0] + m[1] * v[1] + m[2] * v[2]), zero(m[3] * v[0] + m[4] * v[1] + m[5] * v[2]), zero(m[6] * v[0] + m[7] * v[1] + m[8] * v[2])];
}
/** a direction in the sculpt's own axes, in the view */
export function worldVec(pl: Placement, v: readonly number[]): Vec3 {
  const m = pl.m;
  return [zero(m[0] * v[0] + m[3] * v[1] + m[6] * v[2]), zero(m[1] * v[0] + m[4] * v[1] + m[7] * v[2]), zero(m[2] * v[0] + m[5] * v[1] + m[8] * v[2])];
}
/** a point of the view's continuous space (cell q covers q..q+1) -> the sculpt's own: the same map, turning about cell centres */
export function localPoint(pl: Placement, p: readonly number[]): Vec3 {
  const c = localVec(pl, [p[0] - 0.5, p[1] - 0.5, p[2] - 0.5]);
  return [c[0] + 0.5 + pl.t[0], c[1] + 0.5 + pl.t[1], c[2] + 0.5 + pl.t[2]];
}
/** a point of the sculpt's own continuous space -> the view */
export function worldPoint(pl: Placement, p: readonly number[]): Vec3 {
  const c = worldVec(pl, [p[0] - 0.5 - pl.t[0], p[1] - 0.5 - pl.t[1], p[2] - 0.5 - pl.t[2]]);
  return [c[0] + 0.5, c[1] + 0.5, c[2] + 0.5];
}
/** the box lo..hi (continuous own coordinates) as the view's axis-aligned box */
export function worldBox(pl: Placement, lo: readonly number[], hi: readonly number[]): { lo: Vec3; hi: Vec3 } {
  const a = worldPoint(pl, lo), b = worldPoint(pl, hi);
  return { lo: [Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.min(a[2], b[2])], hi: [Math.max(a[0], b[0]), Math.max(a[1], b[1]), Math.max(a[2], b[2])] };
}
/** the own axis that lies along view axis `wa` */
export function localAxis(pl: Placement, wa: number): number {
  for (let b = 0; b < 3; b++) if (pl.m[b * 3 + wa] !== 0) return b;
  return wa;
}
/** the view axis that own axis `la` lies along */
export function worldAxis(pl: Placement, la: number): number {
  for (let w = 0; w < 3; w++) if (pl.m[la * 3 + w] !== 0) return w;
  return la;
}
/** faces [x, y, z, direction] of the sculpt as faces of the view (cell and direction both mapped) */
export function worldFaces(pl: Placement, faces: ArrayLike<number>): Int32Array {
  const out = new Int32Array(faces.length);
  for (let i = 0; i < faces.length; i += 4) {
    const c = worldCell(pl, [faces[i], faces[i + 1], faces[i + 2]]);
    const n = worldVec(pl, DIRS[faces[i + 3]]);
    out[i] = c[0]; out[i + 1] = c[1]; out[i + 2] = c[2]; out[i + 3] = dirOf(n[0], n[1], n[2]);
  }
  return out;
}
/** an X / Y / Z key (a view axis) as the axis state of the sculpt's own axes */
export function axisToLocal(pl: Placement, st: AxisState): AxisState { return st.axis < 0 ? st : { axis: localAxis(pl, st.axis), exclude: st.exclude }; }
/** the axes a Scale uses, in the sculpt's own axes: the default is already its own; a chosen X / Y / Z is a view axis */
export function scaleAxesIn(pl: Placement, st: AxisState, auto: AxisMask): AxisMask { return scaleAxes(axisToLocal(pl, st), auto); }
/** a Move soft vector in the sculpt's own axes: a chosen X / Y / Z is a view axis, the default is its own normal */
export function moveLocal(pl: Placement, st: AxisState, normalDir: number, n: number): Vec3 {
  const v = moveVector(st, normalDir, n);
  return st.axis >= 0 ? localVec(pl, v) : v;
}
/** the same move as a vector in the view (for the screen direction of one block) */
export function moveView(pl: Placement, st: AxisState, normalDir: number, n: number): Vec3 {
  const v = moveVector(st, normalDir, n);
  return st.axis >= 0 ? v : worldVec(pl, v);
}

const num = (s: ShapeParams, k: string): number => s.values[k] ?? 0;
const turned = (s: ShapeParams): boolean => ['rotate_x', 'rotate_y', 'rotate_z'].some((k) => num(s, k) % 360 !== 0);
const quarter = (s: ShapeParams): boolean => ['rotate_x', 'rotate_y', 'rotate_z'].every((k) => num(s, k) % 90 === 0);
const groupQuarter = (g: Group): boolean => [g.rx, g.ry, g.rz].every((v) => (v ?? 0) % 90 === 0);
const hasPlanes = (m: ShapeParams['mirror']): boolean => !!m && Object.keys(m).some((k) => m[k as 'x' | 'y' | 'z'] !== undefined);
const modsOn = (s: { mods?: { on: boolean }[] }): boolean => !!s.mods?.some((m) => m.on);
const usesSchematic = (p: ShapeParams): boolean => p.type === 'SCHEMATIC' || p.parts.some((q) => q.shape.type === 'SCHEMATIC');

/** The group a part sits in (by id), or undefined */
function groupOf(p: ShapeParams, part: ShapeParams['parts'][number]): Group | undefined {
  return part.group === undefined ? undefined : p.groups?.find((g) => g.id === part.group);
}

/**
 * Why an object's placement is not one whole-cell map, one reason (shown to the person). `s` is the sculpt's own shape params;
 * `part` / `group` are set for a part. Quarter turns and every anchor are exact maps, so they are not here.
 */
function mapBlockers(p: ShapeParams, s: ShapeParams, part: ShapeParams['parts'][number] | undefined, group: Group | undefined): string[] {
  const why: string[] = [];
  if (s.hidden || group?.hidden) why.push('it is hidden');
  if (p.sizing === 'PATH') why.push('Path sizing repeats the shape along a curve');
  // a part that carves or intersects has no visible cells of its own to click
  const carves = (op: string): boolean => op === 'SUBTRACT' || op === 'INTERSECT';
  if (part && (carves(part.operation) || (group && carves(group.operation)))) why.push('it carves out of the build instead of adding to it');
  if (modifiersActive(s) || modsOn(s)) why.push('modifiers reshape it');
  if (hasPlanes(s.mirror)) why.push('it is mirrored');
  if (part) {
    if (part.repeat > 1) why.push('the part repeats around the main shape');
    if (group) {
      if (modsOn(group)) why.push('its group has modifiers');
      if (hasPlanes(group.mirror)) why.push('its group is mirrored');
      if (group.repeat > 1) why.push('its group repeats');
    }
  }
  // a turn that is not a quarter turn resamples the cells: no whole-cell map back to the sculpt exists
  if (!quarter(p)) why.push('the main shape is turned by an angle that is not a quarter turn (90, 180, 270)');
  if (part && !quarter(s)) why.push('the part is turned by an angle that is not a quarter turn (90, 180, 270)');
  if (group && !groupQuarter(group)) why.push('its group is turned by an angle that is not a quarter turn (90, 180, 270)');
  return why;
}

/** true when the placement is more than a move: a turn of the main shape, part or group, or an anchor that follows the bounds */
function needsGenerator(p: ShapeParams, s: ShapeParams, part: ShapeParams['parts'][number] | undefined, group: Group | undefined): boolean {
  return turned(p) || Math.round(num(p, 'anchor')) !== 0 || (!!part && turned(s)) || (!!group && groupTurned(group));
}

/**
 * How to edit the sculpt of the main shape (sel = MAIN_SEL) or of part number sel: in place (world), on the source cells, or not
 * at all. `o` are the generator's options (imported schematics change the bounds the pivots follow). A turned or bounds-anchored
 * placement runs the generator's layout once, so callers keep the result until the project changes.
 */
export function sculptSpace(p: ShapeParams, sel: number, o?: GenOptions): SculptSpace {
  const main = sel === MAIN_SEL;
  const part = main ? undefined : p.parts[sel];
  const s = main ? p : part?.shape;
  if (!s) return { mode: 'none', reason: 'Nothing selected.' };
  if (s.type !== SCULPT) return { mode: 'none', reason: 'Not a sculpt.' };
  if (part?.instanceOf !== undefined) return { mode: 'none', reason: 'This part is a linked instance: edit its original (Select original), or press Make unique.' };
  const group = part ? groupOf(p, part) : undefined;
  const source = (why: string): SculptSpace => ({ mode: 'source', reason: why[0].toUpperCase() + why.slice(1) });
  const why = mapBlockers(p, s, part, group);
  if (why.length) return source(why[0]);
  if (!needsGenerator(p, s, part, group)) {
    // a plain move: part + group offset, less the main shape's anchor offsets (anchor 0 = base centre needs no bounds)
    const off: Vec3 = [-Math.round(num(p, 'anchor_x')) || 0, -Math.round(num(p, 'anchor_y')) || 0, -Math.round(num(p, 'anchor_z')) || 0];
    if (part) { off[0] += part.x + (group?.x ?? 0); off[1] += part.y + (group?.y ?? 0); off[2] += part.z + (group?.z ?? 0); }
    return { mode: 'world', place: shiftPlace(off) };
  }
  if (usesSchematic(p) && !o?.schematics) return source('the build holds an imported schematic, whose size sets the turn pivot and anchor and is only known to the generator');
  const maps = cellMaps(p, main ? -1 : sel, o);
  if (!maps) return source('its placement resamples it');
  if (maps.length !== 1) return source('it is placed in more than one copy');
  return { mode: 'world', place: { m: maps[0].m, t: maps[0].t } };
}

/** a picked face of the view: the voxel, its face normal and the part label (null in a view without labels) */
export interface FacePick { x: number; y: number; z: number; nx: number; ny: number; nz: number; label: number | null }

/**
 * The picked face in the sculpt's own cells [x, y, z, direction], or null when it is not a face of this sculpt: the voxel belongs to
 * another object (label), is not a filled cell of `g` once the placement is taken off, or the normal is not on an axis.
 * `label` is MAIN (-1) for the main shape or the part's index.
 */
export function localFace(g: Grid, place: Placement, label: number, p: FacePick | null): [number, number, number, number] | null {
  if (!p) return null;
  if (p.label !== null && p.label !== label) return null;
  const [x, y, z] = localCell(place, [p.x, p.y, p.z]);
  const n = localVec(place, [p.nx, p.ny, p.nz]);
  const d = dirOf(n[0], n[1], n[2]);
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
