// Shape generators of the Shapewright mod, ported from ShapeGenerator.java. Public API of src/gen.

import { CELL_MAIN, Grid, cellOfPart } from './grid';
import { applyModifiers, modifiersActive } from './modifiers';
import { defaultParams, normalize, specs } from './params';
import { pathStops } from './pathCurve';
import { buildShape } from './shapes';
import { applyMods, reflectPlanes } from './mods';
import { center, depthAxis, isIdentityTurn, moveAnchor, repeatAround, rotateGrid, rotationMatrix } from './transform';
import { fdiv, toDeg } from './mathx';
import { MAIN } from './types';
import { SCULPT, decodeSculpt } from './sculptCode';
import type { GenOptions, GenResult, ShapeParams } from './types';

export { specs, defaultParams, normalize };
export { pathStops } from './pathCurve';
export type { Stop } from './pathCurve';
export { MAIN };

const NO_CELLS = new Int32Array(0);

/** One shape (its parts ignored), oriented and anchored, modifiers applied, not clipped. */
function single(p: ShapeParams, o: GenOptions | undefined): Grid {
  const base = p.type === 'SCHEMATIC'
    ? Grid.fromList((o?.schematics ?? (() => NO_CELLS))(p.schematic))
    : p.type === SCULPT ? decodeSculpt(p.sculpt) : buildShape(p);
  if (base.d.length === 0) return base;
  const classic = modifiersActive(p) ? applyModifiers(base, p) : base;
  return applyMods(classic, p);
}

/**
 * One shape as it is placed before its own turn and offset: oriented, anchored, its modifiers applied, its parts ignored.
 * This is what "Convert to sculpt" bakes.
 */
export function bakeShape(params: ShapeParams, o?: GenOptions): Grid {
  return single(normalize({ ...params, parts: [] }), o);
}

function turned(g: Grid, p: ShapeParams): Grid {
  return rotateGrid(g, p.values.rotate_x, p.values.rotate_y, p.values.rotate_z);
}

/** Writes the occupied cells inside the size limit, bottom layer first. */
function extract(g: Grid, maxAxis: number | null): GenResult {
  const { d, sx, sy, sz } = g;
  // clip: a span of at most maxAxis blocks, centered on the anchor
  let i0 = 0, i1 = sx, j0 = 0, j1 = sy, k0 = 0, k1 = sz;
  if (maxAxis !== null) {
    const half = Math.trunc((maxAxis - 1) / 2);
    i0 = Math.max(0, -half - g.x0); i1 = Math.min(sx, half - g.x0 + 1);
    j0 = Math.max(0, -half - g.y0); j1 = Math.min(sy, maxAxis - g.y0);
    k0 = Math.max(0, -half - g.z0); k1 = Math.min(sz, half - g.z0 + 1);
  }
  let n = 0;
  for (let j = j0; j < j1; j++)
    for (let k = k0; k < k1; k++) {
      const row = (j * sz + k) * sx;
      for (let i = i0; i < i1; i++) if (d[row + i] !== 0) n++;
    }
  const cells = new Int32Array(n * 3);
  const labels = new Int16Array(n);
  let o = 0, l = 0;
  for (let j = j0; j < j1; j++) {
    const y = g.y0 + j;
    for (let k = k0; k < k1; k++) {
      const z = g.z0 + k, row = (j * sz + k) * sx;
      for (let i = i0; i < i1; i++) {
        const c = d[row + i];
        if (c === 0) continue;
        cells[o++] = g.x0 + i; cells[o++] = y; cells[o++] = z;
        labels[l++] = c === CELL_MAIN ? MAIN : c - 2;
      }
    }
  }
  return { cells, labels };
}

/** The finished grid of one placement: parts combined, turned, anchored (not yet clipped). */
function combined(p: ShapeParams, o: GenOptions | undefined): Grid {
  return finish(layout(p, o).res, p);
}

/** The main shape's turn and anchor, applied to the combination of main and parts. */
function finish(res: Grid, p: ShapeParams): Grid {
  return moveAnchor(turned(res, p), int(p, 'anchor'), int(p, 'anchor_x'), int(p, 'anchor_y'), int(p, 'anchor_z'));
}

/** Main and parts combined, before the main shape's own turn and anchor. `shown` is the main shape alone (mirrored). */
function layout(p: ShapeParams, o: GenOptions | undefined): { res: Grid; shown: Grid } {
  const main = single(p, o);
  // hidden shapes stay out of the build; mirrored ones are joined by their reflection
  const shown = p.hidden ? Grid.empty() : reflectPlanes(main, p.mirror);
  if (p.parts.length === 0) return { res: shown, shown };
  const axis = depthAxis(p.orientation);
  const pivot = center(main);
  // each part turns on its own before it is placed at its offset
  const others: (Grid | null)[] = [];
  let lo: number[] | null = null, hi: number[] | null = null;
  const grow = (g: Grid): void => {
    const b = g.tight();
    if (!b) return;
    if (!lo || !hi) { lo = [...b.lo]; hi = [...b.hi]; return; }
    for (let a = 0; a < 3; a++) { lo[a] = Math.min(lo[a], b.lo[a]); hi[a] = Math.max(hi[a], b.hi[a]); }
  };
  grow(shown);
  for (const part of p.parts) {
    if (part.shape.hidden) { others.push(Grid.empty()); continue; }
    const placed = reflectPlanes(turned(single(part.shape, o), part.shape).translate(part.x, part.y, part.z), part.shape.mirror);
    const other = repeatAround(placed, part.repeat, axis, pivot);
    others.push(other);
    if (part.operation === 'UNITE' || part.operation === 'EXCLUDE') grow(other);
  }
  let res: Grid;
  if (!lo || !hi) {
    res = Grid.empty();
  } else {
    res = Grid.box(lo, hi);
    paint(res, shown, CELL_MAIN);
  }
  for (let i = 0; i < p.parts.length; i++) {
    const other = others[i]!;
    if (res.d.length === 0) break;
    if (p.parts[i].shape.hidden) continue;
    switch (p.parts[i].operation) {
      case 'UNITE': paint(res, other, cellOfPart(i)); break;
      case 'SUBTRACT': paint(res, other, 0); break;
      case 'INTERSECT': {
        const { d, sx, sy, sz } = res;
        for (let j = 0; j < sy; j++)
          for (let k = 0; k < sz; k++) {
            const row = (j * sz + k) * sx;
            for (let a = 0; a < sx; a++)
              if (d[row + a] !== 0 && other.get(res.x0 + a, res.y0 + j, res.z0 + k) === 0) d[row + a] = 0;
          }
        break;
      }
      case 'EXCLUDE': {
        const { d, sx, sy, sz } = other;
        for (let j = 0; j < sy; j++)
          for (let k = 0; k < sz; k++) {
            const row = (j * sz + k) * sx;
            for (let a = 0; a < sx; a++) {
              if (d[row + a] === 0) continue;
              const x = other.x0 + a, y = other.y0 + j, z = other.z0 + k;
              res.set(x, y, z, res.get(x, y, z) !== 0 ? 0 : cellOfPart(i));
            }
          }
        break;
      }
    }
  }
  return { res, shown };
}

/** Copies the occupied cells of `from` into `into` with the given value (0 clears them). */
function paint(into: Grid, from: Grid, value: number): void {
  const { d, sx, sy, sz } = from;
  for (let j = 0; j < sy; j++)
    for (let k = 0; k < sz; k++) {
      const row = (j * sz + k) * sx;
      for (let a = 0; a < sx; a++) {
        if (d[row + a] === 0) continue;
        into.set(from.x0 + a, from.y0 + j, from.z0 + k, value === CELL_MAIN && from.d[row + a] !== CELL_MAIN ? from.d[row + a] : value);
      }
    }
}

const int = (p: ShapeParams, key: string): number => Math.round(p.values[key]);

function generateOne(p: ShapeParams, o: GenOptions | undefined): GenResult {
  const maxAxis = o?.maxAxis ?? 10_000;
  return extract(combined(p, o), maxAxis);
}

/**
 * Path sizing: copies of the shape every `path_spacing` blocks along a smooth curve from the origin through the
 * path points (the last one is the end), optionally turned to face along the path.
 */
function generatePath(p: ShapeParams, o: GenOptions | undefined): GenResult {
  const points: [number, number, number][] = [[0, 0, 0]];
  for (let i = 0; i + 2 < p.path.length; i += 3) points.push([p.path[i], p.path[i + 1], p.path[i + 2]]);
  const spacing = Math.max(1, int(p, 'path_spacing'));
  const align = int(p, 'path_align') === 1;
  const plain: ShapeParams = { ...p, sizing: 'SCREEN', path: new Int32Array(0) };
  const cache = new Map<number, GenResult>();
  const placed: { at: [number, number, number]; res: GenResult }[] = [];
  for (const stop of pathStops(points, spacing)) {
    const at: [number, number, number] = [Math.round(stop[0]), Math.round(stop[1]), Math.round(stop[2])];
    let rotY = plain.values.rotate_y;
    if (align && (stop[3] !== 0 || stop[4] !== 0)) {
      // Turn so the shape's front (+z) points along the path here
      const turn = toDeg(Math.atan2(stop[3], stop[4]));
      rotY = Math.round(plain.values.rotate_y + turn);
    }
    let res = cache.get(rotY);
    if (!res) {
      const copy = rotY === plain.values.rotate_y ? plain : normalize({ ...plain, values: { ...plain.values, rotate_y: rotY } });
      res = generateOne(copy, o);
      cache.set(rotY, res);
    }
    placed.push({ at, res });
  }
  // merge the copies (a later copy owns the blocks it covers)
  let lo: number[] | null = null, hi: number[] | null = null;
  for (const { at, res } of placed) {
    const c = res.cells;
    for (let i = 0; i < c.length; i += 3) {
      for (let a = 0; a < 3; a++) {
        const v = c[i + a] + at[a];
        if (!lo || !hi) { lo = [v, v, v]; hi = [v, v, v]; }
        if (v < lo[a]) lo[a] = v;
        if (v > hi[a]) hi[a] = v;
      }
    }
  }
  if (!lo || !hi) return { cells: new Int32Array(0), labels: new Int16Array(0) };
  const g = Grid.box(lo, hi);
  for (const { at, res } of placed) {
    const c = res.cells, l = res.labels;
    for (let i = 0, n = 0; i < c.length; i += 3, n++) g.set(c[i] + at[0], c[i + 1] + at[1], c[i + 2] + at[2], l[n] === MAIN ? CELL_MAIN : l[n] + 2);
  }
  return extract(g, null);
}

/**
 * Generates the shape and combines its parts into it, in order. Cells are x,y,z triples relative to the placement
 * anchor, sorted bottom layer first (y, then z, then x); labels say which part each cell came from.
 */
export function generate(params: ShapeParams, o?: GenOptions): GenResult {
  const p = normalize(params);
  return p.sizing === 'PATH' ? generatePath(p, o) : generateOne(p, o);
}

/**
 * The offset that puts part `index` (its own turn applied, before the offset) in the middle of the main shape's
 * bounding box on every axis. An even span has no middle block, so it rounds up. Null for a bad index.
 */
export function centeredOffset(params: ShapeParams, index: number, o?: GenOptions): [number, number, number] | null {
  const p = normalize(params);
  if (index < 0 || index >= p.parts.length) return null;
  const part = p.parts[index];
  const main = center(single(p, o));
  const mine = center(turned(single(part.shape, o), part.shape));
  // Java's rounded long -> int conversion has no negative zero.
  return [Math.round(main[0] - mine[0]) || 0, Math.round(main[1] - mine[1]) || 0, Math.round(main[2] - mine[2]) || 0];
}

type Box = { lo: number[]; hi: number[] };

/**
 * Where each part sits, then the main shape's own box as the last entry (first copy), in the same coordinates as the
 * cells of generate(): the main shape's turn and anchor are applied too. hi is inclusive. Boxes of turned groups are the
 * bounds of the mapped corners (exact at quarter turns).
 */
export function partBoxes(params: ShapeParams, o?: GenOptions): (Box | null)[] {
  const p = normalize(params);
  const raw: (Box | null)[] = p.parts.map((part) => {
    try {
      const b = turned(single(part.shape, o), part.shape).translate(part.x, part.y, part.z).tight();
      return b ? { lo: [...b.lo], hi: [...b.hi] } : null;
    } catch { return null; }
  });
  let res: Grid;
  try {
    const l = layout(p, o);
    res = l.res;
    const mb = l.shown.tight();
    raw.push(mb ? { lo: [...mb.lo], hi: [...mb.hi] } : null);
  } catch { raw.push(null); return raw.map(() => null); }
  const rb = res.tight();
  if (!rb) return raw;
  // same turn pivot as rotateGrid and same shift as moveAnchor, taken from the real grids
  const c = [fdiv(rb.lo[0] + rb.hi[0], 2), fdiv(rb.lo[1] + rb.hi[1], 2), fdiv(rb.lo[2] + rb.hi[2], 2)];
  const { rotate_x: rx, rotate_y: ry, rotate_z: rz } = p.values;
  const m = isIdentityTurn(rx, ry, rz) ? null : rotationMatrix(rx, ry, rz);
  const turn = { dy: 0 };
  const turnedGrid = rotateGrid(res, rx, ry, rz, turn);
  const before = [turnedGrid.x0, turnedGrid.y0, turnedGrid.z0];
  const done = moveAnchor(turnedGrid, int(p, 'anchor'), int(p, 'anchor_x'), int(p, 'anchor_y'), int(p, 'anchor_z'));
  // rotateGrid keeps the lowest layer in place (turn.dy), then the anchor move follows
  const shift = [done.x0 - before[0], done.y0 - before[1] + turn.dy, done.z0 - before[2]];
  if (!m && shift[0] === 0 && shift[1] === 0 && shift[2] === 0) return raw;
  return raw.map((b) => {
    if (!b) return null;
    const lo = [Infinity, Infinity, Infinity], hi = [-Infinity, -Infinity, -Infinity];
    for (let corner = 0; corner < 8; corner++) {
      const d = [((corner & 1) ? b.hi[0] : b.lo[0]) - c[0], ((corner & 2) ? b.hi[1] : b.lo[1]) - c[1], ((corner & 4) ? b.hi[2] : b.lo[2]) - c[2]];
      for (let a = 0; a < 3; a++) {
        const t = m ? Math.round(m[a * 3] * d[0] + m[a * 3 + 1] * d[1] + m[a * 3 + 2] * d[2]) : d[a];
        const v = t + c[a] + shift[a];
        if (v < lo[a]) lo[a] = v;
        if (v > hi[a]) hi[a] = v;
      }
    }
    return { lo, hi };
  });
}
