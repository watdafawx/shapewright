// Face editing for SCULPT shapes, Blender style but on voxels: pick faces, extrude / carve them, inset, bevel, loop cut,
// add or remove single cells. Every function is pure: it takes a Grid (non-zero = filled) and returns a new one.
//
// A face is a cell plus a direction 0..5 (+x, -x, +y, -y, +z, -z); a face list is an Int32Array of x,y,z,d quads.
// A face is "exposed" when its cell is filled and the neighbour in its direction is empty.

import { bakeShape } from './index';
import { CELL_MAIN, Grid } from './grid';
import { normalize, specOf } from './params';
import { SCULPT, SCULPT_MAX, encodeSculpt } from './sculptCode';
import type { GenOptions, ShapeParams } from './types';

export type Faces = Int32Array;

/** unit vector of each face direction */
export const DIRS: readonly (readonly [number, number, number])[] = [[1, 0, 0], [-1, 0, 0], [0, 1, 0], [0, -1, 0], [0, 0, 1], [0, 0, -1]];

/** direction index of an axis-aligned unit normal, or -1 */
export function dirOf(nx: number, ny: number, nz: number): number {
  if (nx > 0) return 0;
  if (nx < 0) return 1;
  if (ny > 0) return 2;
  if (ny < 0) return 3;
  if (nz > 0) return 4;
  if (nz < 0) return 5;
  return -1;
}

const OFF = 2048, SPAN = 4096;
/** one number per face (exact up to +-2047 on each axis) */
export function faceKey(x: number, y: number, z: number, d: number): number {
  return (((x + OFF) * SPAN + (y + OFF)) * SPAN + (z + OFF)) * 6 + d;
}
export function faceKeys(faces: Faces): Set<number> {
  const s = new Set<number>();
  for (let i = 0; i < faces.length; i += 4) s.add(faceKey(faces[i], faces[i + 1], faces[i + 2], faces[i + 3]));
  return s;
}
function unpack(k: number, out: number[]): void {
  out[3] = k % 6; k = (k - out[3]) / 6;
  out[2] = (k % SPAN) - OFF; k = (k - out[2] - OFF) / SPAN;
  out[1] = (k % SPAN) - OFF; k = (k - out[1] - OFF) / SPAN;
  out[0] = k - OFF;
}
function fromKeys(keys: Iterable<number>): Faces {
  const list: number[] = [];
  const t = [0, 0, 0, 0];
  for (const k of keys) { unpack(k, t); list.push(t[0], t[1], t[2], t[3]); }
  return Int32Array.from(list);
}

export function isExposed(g: Grid, x: number, y: number, z: number, d: number): boolean {
  const v = DIRS[d];
  return g.get(x, y, z) !== 0 && g.get(x + v[0], y + v[1], z + v[2]) === 0;
}

/** keeps the faces that are still exposed in `g`, without duplicates */
export function exposedOnly(g: Grid, faces: Faces): Faces {
  const keys = new Set<number>();
  for (let i = 0; i < faces.length; i += 4) {
    const x = faces[i], y = faces[i + 1], z = faces[i + 2], d = faces[i + 3];
    if (isExposed(g, x, y, z, d)) keys.add(faceKey(x, y, z, d));
  }
  return fromKeys(keys);
}

/** every exposed face of the shape */
export function allFaces(g: Grid): Faces {
  const out: number[] = [];
  const { sx, sy, sz, x0, y0, z0 } = g;
  for (let j = 0; j < sy; j++)
    for (let k = 0; k < sz; k++)
      for (let i = 0; i < sx; i++) {
        const x = x0 + i, y = y0 + j, z = z0 + k;
        if (g.get(x, y, z) === 0) continue;
        for (let d = 0; d < 6; d++) if (isExposed(g, x, y, z, d)) out.push(x, y, z, d);
      }
  return Int32Array.from(out);
}

/** the two in-plane axes of a face direction */
function planeAxes(d: number): [number, number] {
  const a = d >> 1;
  return [(a + 1) % 3, (a + 2) % 3];
}

/**
 * The connected coplanar region around one exposed face: exposed faces with the same direction on the same plane,
 * joined through their edges (4-neighbours). Empty when the start face is not exposed.
 */
export function selectRegion(g: Grid, x: number, y: number, z: number, d: number): Faces {
  if (!isExposed(g, x, y, z, d)) return new Int32Array(0);
  const [ua, va] = planeAxes(d);
  const seen = new Set<number>([faceKey(x, y, z, d)]);
  const queue: number[] = [x, y, z];
  const out: number[] = [];
  const c = [0, 0, 0];
  for (let q = 0; q < queue.length; q += 3) {
    const px = queue[q], py = queue[q + 1], pz = queue[q + 2];
    out.push(px, py, pz, d);
    for (const [axis, s] of [[ua, 1], [ua, -1], [va, 1], [va, -1]] as const) {
      c[0] = px; c[1] = py; c[2] = pz; c[axis] += s;
      const k = faceKey(c[0], c[1], c[2], d);
      if (seen.has(k) || !isExposed(g, c[0], c[1], c[2], d)) continue;
      seen.add(k);
      queue.push(c[0], c[1], c[2]);
    }
  }
  return Int32Array.from(out);
}

/** the connected body (face-to-face) that contains a cell, as a set of packed cells */
function bodyOf(g: Grid, x: number, y: number, z: number): { cells: number[]; has: Set<number> } {
  const key = (px: number, py: number, pz: number): number => ((px + 2048) * 4096 + (py + 2048)) * 4096 + (pz + 2048);
  const has = new Set<number>([key(x, y, z)]);
  const cells = [x, y, z];
  for (let q = 0; q < cells.length; q += 3) {
    for (const [dx, dy, dz] of DIRS) {
      const nx = cells[q] + dx, ny = cells[q + 1] + dy, nz = cells[q + 2] + dz;
      if (g.get(nx, ny, nz) === 0) continue;
      const k = key(nx, ny, nz);
      if (has.has(k)) continue;
      has.add(k);
      cells.push(nx, ny, nz);
    }
  }
  return { cells, has };
}

/**
 * The knife line: the contour that runs around the whole connected part, seen along the face's axis, at the same distance
 * from the part's outline as the clicked block. Steps and ledges do not matter, the outline is the part's silhouette: on a
 * ring it is a closed loop round the ring. `width` takes that many neighbouring contours. The result is the top face of each
 * column on the line. Empty when the face is not exposed.
 */
export function knifeLoop(g: Grid, x: number, y: number, z: number, d: number, width = 1): Faces {
  if (g.get(x, y, z) === 0) return new Int32Array(0);
  const [ua, va] = planeAxes(d);
  const a = d >> 1, sign = DIRS[d][a];
  const body = bodyOf(g, x, y, z);
  // silhouette columns, each with the cell nearest the viewer
  let u0 = Infinity, u1 = -Infinity, v0 = Infinity, v1 = -Infinity;
  for (let i = 0; i < body.cells.length; i += 3) {
    u0 = Math.min(u0, body.cells[i + ua]); u1 = Math.max(u1, body.cells[i + ua]);
    v0 = Math.min(v0, body.cells[i + va]); v1 = Math.max(v1, body.cells[i + va]);
  }
  const w = u1 - u0 + 3, hgt = v1 - v0 + 3;
  const inside = new Uint8Array(w * hgt);
  const top = new Float64Array(w * hgt).fill(-Infinity);
  const at = (u: number, v: number): number => (v - v0 + 1) * w + (u - u0 + 1);
  for (let i = 0; i < body.cells.length; i += 3) {
    const k = at(body.cells[i + ua], body.cells[i + va]);
    inside[k] = 1;
    const depth = body.cells[i + a] * sign;
    if (depth > top[k]) top[k] = depth;
  }
  // chamfer distance (3 for a step, 4 for a diagonal) from the outside, then back
  const INF = 1e9;
  const dist = new Float64Array(w * hgt);
  for (let i = 0; i < dist.length; i++) dist[i] = inside[i] ? INF : 0;
  for (let v = 1; v < hgt; v++) for (let u = 1; u < w - 1; u++) {
    const i = v * w + u;
    if (!inside[i]) continue;
    dist[i] = Math.min(dist[i], dist[i - 1] + 3, dist[i - w] + 3, dist[i - w - 1] + 4, dist[i - w + 1] + 4);
  }
  for (let v = hgt - 2; v >= 0; v--) for (let u = w - 2; u >= 1; u--) {
    const i = v * w + u;
    if (!inside[i]) continue;
    dist[i] = Math.min(dist[i], dist[i + 1] + 3, dist[i + w] + 3, dist[i + w + 1] + 4, dist[i + w - 1] + 4);
  }
  const level = (i: number): number => Math.round(dist[i] / 3);
  const first = at([x, y, z][ua], [x, y, z][va]);
  const start = level(first);
  const keep = (i: number): boolean => inside[i] === 1 && level(i) >= start && level(i) < start + Math.max(1, width);
  // the contour connected to the clicked column (8 neighbours)
  const seen = new Set<number>([first]);
  const queue = [first];
  const out: number[] = [];
  const c = [0, 0, 0];
  for (let q = 0; q < queue.length; q++) {
    const i = queue[q];
    c[ua] = (i % w) + u0 - 1; c[va] = Math.floor(i / w) + v0 - 1; c[a] = top[i] * sign;
    out.push(c[0], c[1], c[2], d);
    for (let dv = -1; dv <= 1; dv++) for (let du = -1; du <= 1; du++) {
      if (!du && !dv) continue;
      const j = i + dv * w + du;
      if (seen.has(j) || !keep(j)) continue;
      seen.add(j);
      queue.push(j);
    }
  }
  return Int32Array.from(out);
}

/** Cuts the knife line through the part: every block of the part in each column of the line is removed. Null when nothing is left. */
export function knifeCut(g: Grid, line: Faces): Grid | null {
  if (line.length === 0) return g;
  const body = bodyOf(g, line[0], line[1], line[2]);
  const out = new Grid(g.x0, g.y0, g.z0, g.sx, g.sy, g.sz, g.d.slice());
  const columns = new Set<string>();
  for (let i = 0; i < line.length; i += 4) {
    const a = line[i + 3] >> 1, [ua, va] = planeAxes(line[i + 3]);
    columns.add(`${a}:${line[i + ua]},${line[i + va]}`);
  }
  const a = line[3] >> 1, [ua, va] = planeAxes(line[3]);
  for (let i = 0; i < body.cells.length; i += 3) {
    if (columns.has(`${a}:${body.cells[i + ua]},${body.cells[i + va]}`)) out.set(body.cells[i], body.cells[i + 1], body.cells[i + 2], 0);
  }
  return out.isEmpty() ? null : out;
}

/**
 * The band round the part at one level: the exposed faces, in the plane across `slice`, along the outer boundary of the
 * connected part's cross-section at this block's level (an edge loop). Follows the wall round corners and curves.
 */
export function knifeBand(g: Grid, x: number, y: number, z: number, slice: number): Faces {
  if (g.get(x, y, z) === 0) return new Int32Array(0);
  const body = bodyOf(g, x, y, z);
  const level = [x, y, z][slice];
  const [ua, va] = [(slice + 1) % 3, (slice + 2) % 3];
  const dirsIn = DIRS.map((_, i) => i).filter((i) => i >> 1 !== slice);
  const key = (u: number, v: number): number => (u + 4096) * 8192 + (v + 4096);
  const layer = new Map<number, number[]>();
  for (let i = 0; i < body.cells.length; i += 3) if (body.cells[i + slice] === level) layer.set(key(body.cells[i + ua], body.cells[i + va]), [body.cells[i], body.cells[i + 1], body.cells[i + 2]]);
  const edge = (c: number[]): number[] => dirsIn.filter((d) => g.get(c[0] + DIRS[d][0], c[1] + DIRS[d][1], c[2] + DIRS[d][2]) === 0);
  const start = key([x, y, z][ua], [x, y, z][va]);
  if (edge(layer.get(start)!).length === 0) return new Int32Array(0);
  const seen = new Set<number>([start]);
  const queue = [start];
  const out: number[] = [];
  for (let q = 0; q < queue.length; q++) {
    const c = layer.get(queue[q])!;
    for (const d of edge(c)) out.push(c[0], c[1], c[2], d);
    const u = c[ua], v = c[va];
    for (let dv = -1; dv <= 1; dv++) for (let du = -1; du <= 1; du++) {
      if (!du && !dv) continue;
      const k = key(u + du, v + dv), n = layer.get(k);
      if (!n || seen.has(k) || edge(n).length === 0) continue;
      seen.add(k);
      queue.push(k);
    }
  }
  return Int32Array.from(out);
}

/** Cuts all the way round the part at one level: the part's blocks in `width` layers (across `slice`, from this block up) are removed. Null when nothing is left. */
export function knifeSliceCut(g: Grid, x: number, y: number, z: number, slice: number, width = 1): Grid | null {
  const body = bodyOf(g, x, y, z);
  const level = [x, y, z][slice];
  const out = new Grid(g.x0, g.y0, g.z0, g.sx, g.sy, g.sz, g.d.slice());
  for (let i = 0; i < body.cells.length; i += 3) {
    const l = body.cells[i + slice];
    if (l >= level && l < level + Math.max(1, width)) out.set(body.cells[i], body.cells[i + 1], body.cells[i + 2], 0);
  }
  return out.isEmpty() ? null : out;
}

/** a copy of `g` grown by m cells on every side (values 0 / 1) */
function grown(g: Grid, m: number): Grid {
  const out = new Grid(g.x0 - m, g.y0 - m, g.z0 - m, g.sx + 2 * m, g.sy + 2 * m, g.sz + 2 * m);
  const { d, sx, sy, sz } = g;
  for (let j = 0; j < sy; j++)
    for (let k = 0; k < sz; k++) {
      const row = (j * sz + k) * sx;
      for (let i = 0; i < sx; i++) if (d[row + i] !== 0) out.set(g.x0 + i, g.y0 + j, g.z0 + k, CELL_MAIN);
    }
  return out;
}

/**
 * Mirrors an edit: every cell that `after` changed compared with `before` is changed the same way at its reflection across
 * each enabled plane (`planes[a]` = lo + hi of the axis, or null for off). Null when the result would exceed SCULPT_MAX.
 */
export function mirrorEdit(before: Grid, after: Grid, planes: readonly (number | null)[]): Grid | null {
  if (planes.every((p) => p === null)) return after;
  const key = (x: number, y: number, z: number): string => `${x},${y},${z}`;
  const cells = (g: Grid): Map<string, number[]> => {
    const m = new Map<string, number[]>();
    const b = g.tight();
    if (!b) return m;
    for (let y = b.lo[1]; y <= b.hi[1]; y++) for (let z = b.lo[2]; z <= b.hi[2]; z++) for (let x = b.lo[0]; x <= b.hi[0]; x++) if (g.get(x, y, z) !== 0) m.set(key(x, y, z), [x, y, z]);
    return m;
  };
  const was = cells(before), now = cells(after);
  let diff: { c: number[]; on: boolean }[] = [];
  for (const [k, c] of now) if (!was.has(k)) diff.push({ c, on: true });
  for (const [k, c] of was) if (!now.has(k)) diff.push({ c, on: false });
  if (diff.length === 0) return after;
  for (let a = 0; a < 3; a++) {
    const plane = planes[a];
    if (plane === null || plane === undefined) continue;
    const extra = diff.map(({ c, on }) => { const r = [...c]; r[a] = plane - c[a]; return { c: r, on }; });
    diff = diff.concat(extra);
  }
  for (const { c, on } of diff) { if (on) now.set(key(c[0], c[1], c[2]), c); else now.delete(key(c[0], c[1], c[2])); }
  if (now.size === 0) return Grid.empty();
  const lo = [Infinity, Infinity, Infinity], hi = [-Infinity, -Infinity, -Infinity];
  for (const c of now.values()) for (let a = 0; a < 3; a++) { lo[a] = Math.min(lo[a], c[a]); hi[a] = Math.max(hi[a], c[a]); }
  for (let a = 0; a < 3; a++) if (hi[a] - lo[a] + 1 > SCULPT_MAX) return null;
  const out = Grid.box(lo, hi);
  for (const c of now.values()) out.set(c[0], c[1], c[2], CELL_MAIN);
  return out;
}

/** the grid cropped to its cells, or null when it spans more than SCULPT_MAX on an axis */
function capped(g: Grid): Grid | null {
  const b = g.tight();
  if (!b) return Grid.empty();
  for (let a = 0; a < 3; a++) if (b.hi[a] - b.lo[a] + 1 > SCULPT_MAX) return null;
  const out = Grid.box(b.lo, b.hi);
  for (let y = b.lo[1]; y <= b.hi[1]; y++)
    for (let z = b.lo[2]; z <= b.hi[2]; z++)
      for (let x = b.lo[0]; x <= b.hi[0]; x++) if (g.get(x, y, z) !== 0) out.set(x, y, z, CELL_MAIN);
  return out;
}

export interface EditResult {
  grid: Grid;
  /** the selection after the edit (exposed faces only) */
  faces: Faces;
}

/**
 * Extrude: `n` > 0 adds n layers of cells on each selected face (out along its normal); `n` < 0 carves |n| layers into
 * the shape behind each face. The selection moves with the faces. Null when the result would exceed SCULPT_MAX.
 */
export function extrude(g: Grid, faces: Faces, n: number): EditResult | null {
  n = Math.trunc(n);
  if (n === 0 || faces.length === 0) return { grid: g, faces: exposedOnly(g, faces) };
  const out = grown(g, Math.max(0, n));
  for (let i = 0; i < faces.length; i += 4) {
    const x = faces[i], y = faces[i + 1], z = faces[i + 2], v = DIRS[faces[i + 3]];
    if (n > 0) for (let k = 1; k <= n; k++) out.set(x + v[0] * k, y + v[1] * k, z + v[2] * k, CELL_MAIN);
    else for (let k = 0; k < -n; k++) out.set(x - v[0] * k, y - v[1] * k, z - v[2] * k, 0);
  }
  const res = capped(out);
  if (!res) return null;
  const moved = new Int32Array(faces.length);
  for (let i = 0; i < faces.length; i += 4) {
    const v = DIRS[faces[i + 3]];
    moved[i] = faces[i] + v[0] * n; moved[i + 1] = faces[i + 1] + v[1] * n; moved[i + 2] = faces[i + 2] + v[2] * n; moved[i + 3] = faces[i + 3];
  }
  return { grid: res, faces: exposedOnly(res, moved) };
}

/** True when every face within Chebyshev distance r (in the face's plane) is in `keys`. */
function squareInside(keys: Set<number>, x: number, y: number, z: number, d: number, r: number): boolean {
  const [ua, va] = planeAxes(d);
  const c = [0, 0, 0];
  for (let du = -r; du <= r; du++)
    for (let dv = -r; dv <= r; dv++) {
      c[0] = x; c[1] = y; c[2] = z; c[ua] += du; c[va] += dv;
      if (!keys.has(faceKey(c[0], c[1], c[2], d))) return false;
    }
  return true;
}

/** how many rings in from the selection's border a face sits (0 on the border), counted up to `max` */
function depthIn(keys: Set<number>, x: number, y: number, z: number, d: number, max: number): number {
  let t = 0;
  while (t < max && squareInside(keys, x, y, z, d, t + 1)) t++;
  return t;
}

export interface InsetResult extends EditResult {
  /** the faces cut off the selection (the ring) */
  ring: Faces;
}

/**
 * Inset: shrinks the selection by `n` faces on every side (square corners) and carves the ring `depth` cells deep
 * (0 = only shrink the selection). The selection becomes the inner region.
 */
export function inset(g: Grid, faces: Faces, n: number, depth = 1): InsetResult | null {
  n = Math.max(0, Math.trunc(n));
  const keys = faceKeys(faces);
  const inner: number[] = [], ring: number[] = [];
  for (let i = 0; i < faces.length; i += 4) {
    const x = faces[i], y = faces[i + 1], z = faces[i + 2], d = faces[i + 3];
    (n === 0 || squareInside(keys, x, y, z, d, n) ? inner : ring).push(x, y, z, d);
  }
  const ringFaces = Int32Array.from(ring);
  let grid = g;
  if (depth > 0 && ring.length) {
    const cut = extrude(g, ringFaces, -depth);
    if (!cut) return null;
    grid = cut.grid;
  }
  return { grid, faces: exposedOnly(grid, Int32Array.from(inner)), ring: ringFaces };
}

/**
 * Bevel: a stepped chamfer of `n` along the selection's rim. A face t rings in from the border loses n - t cells
 * behind it, so cells where (depth below the face) + (distance from the rim) < n are removed. With the rim on a real
 * edge of the shape this cuts the edge at 45 degrees.
 */
export function bevel(g: Grid, faces: Faces, n: number): EditResult | null {
  n = Math.max(0, Math.trunc(n));
  if (n === 0 || faces.length === 0) return { grid: g, faces: exposedOnly(g, faces) };
  const keys = faceKeys(faces);
  const out = grown(g, 0);
  const after: number[] = [];
  for (let i = 0; i < faces.length; i += 4) {
    const x = faces[i], y = faces[i + 1], z = faces[i + 2], d = faces[i + 3], v = DIRS[d];
    const cut = n - depthIn(keys, x, y, z, d, n);
    for (let k = 0; k < cut; k++) out.set(x - v[0] * k, y - v[1] * k, z - v[2] * k, 0);
    after.push(x - v[0] * cut, y - v[1] * cut, z - v[2] * cut, d);
  }
  const res = capped(out);
  if (!res) return null;
  return { grid: res, faces: exposedOnly(res, Int32Array.from(after)) };
}

/**
 * Loop cut: inserts a full slice across `axis` (0 x, 1 y, 2 z) at coordinate `at` by duplicating that slice; every
 * cell beyond it moves one further. Null when the result would exceed SCULPT_MAX.
 */
export function loopCut(g: Grid, axis: number, at: number): Grid | null {
  const b = g.tight();
  if (!b) return g;
  if (at < b.lo[axis] || at > b.hi[axis]) return g;
  const hi = [...b.hi];
  hi[axis] += 1;
  const out = Grid.box(b.lo, hi);
  const c = [0, 0, 0];
  for (let y = b.lo[1]; y <= b.hi[1]; y++)
    for (let z = b.lo[2]; z <= b.hi[2]; z++)
      for (let x = b.lo[0]; x <= b.hi[0]; x++) {
        if (g.get(x, y, z) === 0) continue;
        c[0] = x; c[1] = y; c[2] = z;
        const p = c[axis];
        if (p <= at) out.set(c[0], c[1], c[2], CELL_MAIN);
        if (p >= at) { c[axis] = p + 1; out.set(c[0], c[1], c[2], CELL_MAIN); }
      }
  return capped(out);
}

/** Moves the selection the way a loop cut moved its cells. */
export function shiftFaces(faces: Faces, axis: number, at: number): Faces {
  const out = faces.slice();
  for (let i = 0; i < out.length; i += 4) if (out[i + axis] > at) out[i + axis] += 1;
  return out;
}

/** Brush: `add` fills the cell in front of the face; otherwise the face's own cell is removed. */
export function brush(g: Grid, x: number, y: number, z: number, d: number, add: boolean): Grid | null {
  const out = grown(g, 1);
  if (add) { const v = DIRS[d]; out.set(x + v[0], y + v[1], z + v[2], CELL_MAIN); }
  else out.set(x, y, z, 0);
  return capped(out);
}

/**
 * Brush over many cells at once (one drag-paint step). Every listed cell (x,y,z triples) is the cell of a face with direction
 * `d`: `add` fills the cell in front of each exposed one; otherwise each filled cell is removed. Null when the result would
 * exceed SCULPT_MAX. Returns `g` itself when nothing changes.
 */
export function brushCells(g: Grid, cells: readonly number[], d: number, add: boolean): Grid | null {
  const v = DIRS[d];
  const todo: number[] = [];
  for (let i = 0; i < cells.length; i += 3) {
    const x = cells[i], y = cells[i + 1], z = cells[i + 2];
    if (add ? isExposed(g, x, y, z, d) : g.get(x, y, z) !== 0) todo.push(x, y, z);
  }
  if (todo.length === 0) return g;
  const out = grown(g, add ? 1 : 0);
  for (let i = 0; i < todo.length; i += 3) {
    if (add) out.set(todo[i] + v[0], todo[i + 1] + v[1], todo[i + 2] + v[2], CELL_MAIN);
    else out.set(todo[i], todo[i + 1], todo[i + 2], 0);
  }
  return capped(out);
}

/**
 * The slice a loop cut across `axis` at `at` would duplicate, as the exposed faces round it: every exposed face of the cells
 * with coordinate `at` on `axis` that does not face along the axis (the ring a hover preview draws).
 */
export function sliceFaces(g: Grid, axis: number, at: number): Faces {
  const out: number[] = [];
  const all = allFaces(g);
  for (let i = 0; i < all.length; i += 4) if (all[i + axis] === at && all[i + 3] >> 1 !== axis) out.push(all[i], all[i + 1], all[i + 2], all[i + 3]);
  return Int32Array.from(out);
}

/** The direction most faces of a selection point to (ties: the first one counted), or -1 for an empty selection. */
export function dominantDir(faces: Faces): number {
  const n = [0, 0, 0, 0, 0, 0];
  for (let i = 3; i < faces.length; i += 4) n[faces[i]]++;
  let best = -1, most = 0;
  for (let d = 0; d < 6; d++) if (n[d] > most) { most = n[d]; best = d; }
  return best;
}

// ------------------------------------------------------------------------------------------------ convert

/** values that survive the conversion (placement and build settings); deforms and modifiers are baked in */
const KEEP = new Set(['rotate_x', 'rotate_y', 'rotate_z', 'anchor', 'anchor_x', 'anchor_y', 'anchor_z', 'path_spacing', 'path_align',
  'seed', 'super_glue', 'bearing', 'follow_ground', 'fit']);

/**
 * Bakes a shape (its modifiers applied, its own turn not) into a SCULPT with the same cells in the same place. The
 * shape's parts are kept (they still combine with it). Throws when the shape is empty or larger than SCULPT_MAX.
 */
export function toSculpt(p: ShapeParams, o?: GenOptions): ShapeParams {
  const src = normalize(p);
  const g = bakeShape(src, o);
  const b = g.tight();
  if (!b) throw new Error('The shape has no blocks to convert.');
  for (let a = 0; a < 3; a++) if (b.hi[a] - b.lo[a] + 1 > SCULPT_MAX) throw new Error(`Too large to sculpt: at most ${SCULPT_MAX} blocks per axis.`);
  const values: Record<string, number> = {};
  for (const q of specOf(SCULPT).params) if (KEEP.has(q.key) && src.values[q.key] !== undefined) values[q.key] = src.values[q.key];
  return normalize({
    type: SCULPT, size: src.size, values, orientation: src.orientation, hollow: false, sizing: src.sizing === 'CLICKS' ? 'SCREEN' : src.sizing,
    schematic: '', parts: src.parts, centerBlock: src.centerBlock, path: src.path, sculpt: encodeSculpt(g),
  });
}
