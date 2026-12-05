// Shape generators of the Shapewright mod, ported from ShapeGenerator.java. Public API of src/gen.

import { CELL_MAIN, Grid, cellOfPart } from './grid';
import { applyModifiers, modifiersActive } from './modifiers';
import { defaultParams, normalize, specs } from './params';
import { pathStops } from './pathCurve';
import { buildShape } from './shapes';
import { applyMods, reflectPlanes } from './mods';
import { boundsCenter, groupPivotPoint, groupTurned, rotateAboutPivot, rotateBoxAboutPivot } from './groupPivot';
import { center, depthAxis, isIdentityTurn, moveAnchor, repeatAround, rotateGrid, rotationMatrix } from './transform';
import { fdiv, toDeg } from './mathx';
import { MAIN } from './types';
import { SCULPT, decodeSculpt } from './sculptCode';
import { SavedTable, SavedTracker, type CellMap } from './savedBlocks';
import type { GenOptions, GenResult, Group, Operation, SavedState, ShapeParams } from './types';

export { specs, defaultParams, normalize };
export { pathStops } from './pathCurve';
export type { Stop } from './pathCurve';
export { MAIN };
export type { CellMap } from './savedBlocks';

const NO_CELLS = new Int32Array(0);

/**
 * One shape (its parts ignored), oriented and anchored, modifiers applied, not clipped. `tr` (saved schematic blocks)
 * follows what the modifiers do to the shape with label `label`.
 */
function single(p: ShapeParams, o: GenOptions | undefined, tr: SavedTracker | null = null, label = MAIN): Grid {
  const base = p.type === 'SCHEMATIC'
    ? Grid.fromList((o?.schematics ?? (() => NO_CELLS))(p.schematic))
    : p.type === SCULPT ? decodeSculpt(p.sculpt) : buildShape(p);
  if (base.d.length === 0) return base;
  const track = tr && tr.has(label) ? tr : null;
  let classic = base;
  if (modifiersActive(p)) {
    const info = { lift: 0 };
    classic = applyModifiers(base, p, info);
    track?.classic(label, p, info.lift);
  }
  return applyMods(classic, p, track ? (m, before, lift) => track.mod([label], m, before, lift) : undefined);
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

/** Saved-block lookup for extract(): the state id of a cell (grid value v at x,y,z, grid index i), -1 for the palette. */
interface SavedOut { at: (v: number, x: number, y: number, z: number, i: number) => number; states: SavedState[] }

const savedOut = (tr: SavedTracker, table: SavedTable): SavedOut => ({ at: (v, x, y, z) => tr.at(v, x, y, z), states: table.states });

/** Writes the occupied cells inside the size limit, bottom layer first. */
function extract(g: Grid, maxAxis: number | null, saved?: SavedOut): GenResult {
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
  if (saved) {
    const ids = new Int32Array(n);
    const at = saved.at;
    for (let j = j0; j < j1; j++) {
      const y = g.y0 + j;
      for (let k = k0; k < k1; k++) {
        const z = g.z0 + k, row = (j * sz + k) * sx;
        for (let i = i0; i < i1; i++) {
          const c = d[row + i];
          if (c === 0) continue;
          const x = g.x0 + i;
          cells[o++] = x; cells[o++] = y; cells[o++] = z;
          ids[l] = at(c, x, y, z, row + i);
          labels[l++] = c === CELL_MAIN ? MAIN : c - 2;
        }
      }
    }
    return { cells, labels, saved: { ids, states: saved.states } };
  }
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

/** inclusive cell bounds; a group's box also carries its rotation pivot (a cell, same coordinates) */
export type PartBox = { lo: number[]; hi: number[]; pivot?: number[] };
type Box = PartBox;

const boxOf = (g: Grid): Box | null => {
  const b = g.tight();
  return b ? { lo: [...b.lo], hi: [...b.hi] } : null;
};

/** The main shape's turn and anchor, applied to the combination of main and parts. `shiftOut` receives how far cells moved (the turn's lowest-layer fix included). */
function finish(res: Grid, p: ShapeParams, shiftOut?: number[]): Grid {
  const { rotate_x: rx, rotate_y: ry, rotate_z: rz } = p.values;
  const turn = { dy: 0 };
  const t = rotateGrid(res, rx, ry, rz, turn);
  const before = [t.x0, t.y0, t.z0]; // moveAnchor shifts in place
  const done = moveAnchor(t, int(p, 'anchor'), int(p, 'anchor_x'), int(p, 'anchor_y'), int(p, 'anchor_z'));
  if (shiftOut) { shiftOut[0] = done.x0 - before[0]; shiftOut[1] = done.y0 - before[1] + turn.dy; shiftOut[2] = done.z0 - before[2]; }
  return done;
}

/**
 * Main and parts combined, before the main shape's own turn and anchor. `shown` is the main shape alone (mirrored).
 * `boxesOut` (optional) receives each part's placed box (its own turn and offset), then the main shape's box last.
 */
function layout(p: ShapeParams, o: GenOptions | undefined, boxesOut?: (Box | null)[], tr: SavedTracker | null = null): { res: Grid; shown: Grid; groupBoxes: (Box | null)[] } {
  const main = single(p, o, tr, MAIN);
  // hidden shapes stay out of the build; mirrored ones are joined by their reflection
  if (!p.hidden) tr?.reflect([MAIN], p.mirror);
  const shown = p.hidden ? Grid.empty() : reflectPlanes(main, p.mirror);
  if (p.parts.length === 0) { boxesOut?.push(boxOf(shown)); return { res: shown, shown, groupBoxes: [] }; }
  const axis = depthAxis(p.orientation);
  const pivot = center(main);
  const groups = p.groups ?? [];
  const groupOf = (i: number): Group | undefined => { const id = p.parts[i].group; return id === undefined ? undefined : groups.find((g) => g.id === id); };
  // each part turns on its own before it is placed at its offset
  const others: (Grid | null)[] = [];
  const partBoxes: (Box | null)[] = [];
  for (let i = 0; i < p.parts.length; i++) {
    const part = p.parts[i];
    const g = groupOf(i);
    const base = single(part.shape, o, tr, i);
    if (tr?.has(i)) {
      // saved schematic blocks follow the part's own turn and offset (the group's offset comes with the group)
      const b = base.tight();
      tr.turn([i], part.shape.values.rotate_x, part.shape.values.rotate_y, part.shape.values.rotate_z, b?.lo, b?.hi, [part.x, part.y, part.z]);
    }
    const at = turned(base, part.shape).translate(part.x + (g?.x ?? 0), part.y + (g?.y ?? 0), part.z + (g?.z ?? 0));
    partBoxes.push(boxOf(at)); // taken before the mirror or the repeat touch the grid
    if (part.shape.hidden || g?.hidden) { others.push(null); continue; }
    // inside a group the part is placed at its own offset only; the group's offset comes after the group's modifiers
    const own = g ? turned(single(part.shape, o), part.shape).translate(part.x, part.y, part.z) : at;
    if (tr?.has(i)) { tr.reflect([i], part.shape.mirror); tr.repeat([i], part.repeat, axis, pivot); }
    others.push(repeatAround(reflectPlanes(own, part.shape.mirror), part.repeat, axis, pivot));
  }
  // items in order: an ungrouped part, or a group at its first member
  type Item = { op: Operation; grid: Grid; label: number; part: number };
  const items: Item[] = [];
  const groupBoxes: (Box | null)[] = groups.map(() => null);
  const done = new Set<string>();
  for (let i = 0; i < p.parts.length; i++) {
    const g = groupOf(i);
    if (!g) { if (others[i]) items.push({ op: p.parts[i].operation, grid: others[i]!, label: cellOfPart(i), part: i }); continue; }
    if (done.has(g.id)) continue;
    done.add(g.id);
    const members = p.parts.map((_, j) => j).filter((j) => groupOf(j) === g);
    let grid = Grid.empty();
    const turnFrame: { c: number[]; p: number[] }[] = []; // pivot frame of a turned group (set by its first, whole-group transform)
    if (!g.hidden) {
      let glo: number[] | null = null, ghi: number[] | null = null;
      for (const j of members) {
        if (p.parts[j].operation !== 'UNITE' && p.parts[j].operation !== 'EXCLUDE') continue;
        const b = others[j]?.tight();
        if (!b) continue;
        glo = glo ? glo.map((v, a) => Math.min(v, b.lo[a])) : [...b.lo];
        ghi = ghi ? ghi.map((v, a) => Math.max(v, b.hi[a])) : [...b.hi];
      }
      if (glo && ghi) {
        grid = Grid.box(glo, ghi);
        for (const j of members) if (others[j]) combine(grid, others[j]!, p.parts[j].operation, cellOfPart(j));
        const mp = { ...p, mods: g.mods };
        const turn = groupTurned(g);
        // saved schematic blocks of the members follow the whole group's transform (its first call)
        const tracked = tr ? members.filter((j) => others[j] && tr.has(j)) : [];
        let whole = true;
        const transform = (src: Grid): Grid => {
          const t0 = whole && tracked.length > 0 ? tr : null;
          whole = false;
          let t = g.mods && g.mods.length ? applyMods(src, mp, t0 ? (m, before, lift) => t0.mod(tracked, m, before, lift) : undefined) : src;
          t0?.reflect(tracked, g.mirror);
          t = reflectPlanes(t, g.mirror);
          // the first call is the whole group: its bounds fix the pivot for every later (per-member) call too
          if (!turnFrame.length) { const tb = t.tight(); if (tb) turnFrame.push({ c: boundsCenter(tb), p: groupPivotPoint(tb, g.pivot) }); }
          if (turn) {
            if (turnFrame.length) t = rotateAboutPivot(t, g.rx ?? 0, g.ry ?? 0, g.rz ?? 0, turnFrame[0].p);
            t0?.turnAbout(tracked, g.rx ?? 0, g.ry ?? 0, g.rz ?? 0, turnFrame[0]?.p);
          }
          t = t.translate(g.x, g.y, g.z);
          t0?.shift(tracked, [g.x, g.y, g.z]);
          t0?.repeat(tracked, g.repeat, axis, pivot);
          return repeatAround(t, g.repeat, axis, pivot);
        };
        const flattens = turn || (g.mods && g.mods.length > 0) || (g.mirror && Object.keys(g.mirror).length > 0) || g.repeat > 1;
        const source = grid;
        grid = transform(source);
        // the modifier, mirror and repeat steps drop which part a cell came from: transform each member's own cells
        // the same way and give the result cells back to that member (later members win), so parts keep their blocks
        if (flattens && source.d.length <= LAYER_LIMIT) {
          const labels = members.filter((j) => others[j]).map((j) => cellOfPart(j));
          for (const v of labels) {
            const layer = layerOf(source, v);
            if (!layer) continue;
            paintOver(grid, transform(layer), v);
          }
        }
      }
    }
    if (!g.hidden) items.push({ op: g.operation, grid, label: -1, part: members[0] });
    // the group's box: its members' boxes joined (grid already carries the group's offset)
    let blo: number[] | null = null, bhi: number[] | null = null;
    for (const j of members) {
      const b = partBoxes[j];
      if (!b) continue;
      blo = blo ? blo.map((v, a) => Math.min(v, b.lo[a])) : [...b.lo];
      bhi = bhi ? bhi.map((v, a) => Math.max(v, b.hi[a])) : [...b.hi];
    }
    // a turned group's box follows the turn: bounds of the turned corners (exact at quarter turns)
    const memberBox: Box | null = blo && bhi ? { lo: blo, hi: bhi } : null;
    const fr = turnFrame[0];
    const placed = memberBox && fr && groupTurned(g) ? rotateBoxAboutPivot(memberBox, g.rx ?? 0, g.ry ?? 0, g.rz ?? 0, fr.c, fr.p, [g.x, g.y, g.z]) : memberBox;
    groupBoxes[groups.indexOf(g)] = placed && fr ? { ...placed, pivot: [fr.p[0] + g.x, fr.p[1] + g.y, fr.p[2] + g.z] } : placed;
  }
  let lo: number[] | null = null, hi: number[] | null = null;
  const grow = (g: Grid): void => {
    const b = g.tight();
    if (!b) return;
    if (!lo || !hi) { lo = [...b.lo]; hi = [...b.hi]; return; }
    for (let a = 0; a < 3; a++) { lo[a] = Math.min(lo[a], b.lo[a]); hi[a] = Math.max(hi[a], b.hi[a]); }
  };
  grow(shown);
  for (const it of items) if (it.op === 'UNITE' || it.op === 'EXCLUDE') grow(it.grid);
  const mainBox = boxesOut ? boxOf(shown) : null;
  boxesOut?.push(...partBoxes);
  let res: Grid;
  if (!lo || !hi) {
    res = Grid.empty();
  } else {
    res = Grid.box(lo, hi);
    paint(res, shown, CELL_MAIN);
  }
  for (const it of items) {
    if (res.d.length === 0) break;
    combine(res, it.grid, it.op, it.label);
  }
  boxesOut?.push(mainBox);
  return { res, shown, groupBoxes };
}

/** Largest group grid (voxels) whose members get their blocks back after the group's modifiers, mirror and repeat. */
const LAYER_LIMIT = 4_000_000;

/** A copy of `g` holding only the cells with value `v` (null when there are none). */
function layerOf(g: Grid, v: number): Grid | null {
  const out = Grid.box([g.x0, g.y0, g.z0], [g.x0 + g.sx - 1, g.y0 + g.sy - 1, g.z0 + g.sz - 1]);
  let any = false;
  for (let i = 0; i < g.d.length; i++) if (g.d[i] === v) { out.d[i] = CELL_MAIN; any = true; }
  return any ? out : null;
}

/** Sets every cell of `into` that `from` also occupies to `v`. */
function paintOver(into: Grid, from: Grid, v: number): void {
  const { d, sx, sy, sz } = from;
  for (let j = 0; j < sy; j++)
    for (let k = 0; k < sz; k++) {
      const row = (j * sz + k) * sx;
      for (let a = 0; a < sx; a++) {
        if (d[row + a] === 0) continue;
        const x = from.x0 + a, y = from.y0 + j, z = from.z0 + k;
        if (into.get(x, y, z) !== 0) into.set(x, y, z, v);
      }
    }
}

/** Combines `other` into `res` by `op`. `label` is the cell value written (-1 keeps the value each cell of `other` has). */
function combine(res: Grid, other: Grid, op: Operation, label: number): void {
  switch (op) {
    case 'UNITE': if (label === -1) keep(res, other, false); else paint(res, other, label); break;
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
    case 'EXCLUDE':
      if (label === -1) keep(res, other, true); else {
        const { d, sx, sy, sz } = other;
        for (let j = 0; j < sy; j++)
          for (let k = 0; k < sz; k++) {
            const row = (j * sz + k) * sx;
            for (let a = 0; a < sx; a++) {
              if (d[row + a] === 0) continue;
              const x = other.x0 + a, y = other.y0 + j, z = other.z0 + k;
              res.set(x, y, z, res.get(x, y, z) !== 0 ? 0 : label);
            }
          }
      }
      break;
  }
}

/** Copies cells of `from` into `into` keeping their own values; with `xor`, a cell already filled is cleared instead. */
function keep(into: Grid, from: Grid, xor: boolean): void {
  const { d, sx, sy, sz } = from;
  for (let j = 0; j < sy; j++)
    for (let k = 0; k < sz; k++) {
      const row = (j * sz + k) * sx;
      for (let a = 0; a < sx; a++) {
        if (d[row + a] === 0) continue;
        const x = from.x0 + a, y = from.y0 + j, z = from.z0 + k;
        into.set(x, y, z, xor && into.get(x, y, z) !== 0 ? 0 : d[row + a]);
      }
    }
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

function generateOne(p: ShapeParams, o: GenOptions | undefined, table: SavedTable | null): GenResult {
  const maxAxis = o?.maxAxis ?? 10_000;
  const tr = table?.tracker(p) ?? null;
  if (!tr || !table) return extract(finish(layout(p, o).res, p), maxAxis);
  const res = layout(p, o, undefined, tr).res;
  const pivot = pivotOf(res); // before finish(), which can move the grid in place
  const shift = [0, 0, 0];
  const grid = finish(res, p, shift);
  tr.finish(p.values.rotate_x, p.values.rotate_y, p.values.rotate_z, pivot, shift);
  return extract(grid, maxAxis, savedOut(tr, table));
}

/** generateOne that also returns the part boxes, from the same layout pass. */
function generateOneBoxed(p: ShapeParams, o: GenOptions | undefined): { res: GenResult; boxes: (Box | null)[]; groupBoxes: (Box | null)[] } {
  const maxAxis = o?.maxAxis ?? 10_000;
  const raw: (Box | null)[] = [];
  const table = SavedTable.of(p, o?.schematicBlocks);
  const tr = table?.tracker(p) ?? null;
  const l = layout(p, o, raw, tr);
  // the turn pivot is read before the grid is turned and moved (both can happen in place)
  const pivot = pivotOf(l.res);
  const shift = [0, 0, 0];
  const grid = finish(l.res, p, shift);
  tr?.finish(p.values.rotate_x, p.values.rotate_y, p.values.rotate_z, pivot, shift);
  const mapped = pivot ? mapBoxes([...raw, ...l.groupBoxes], pivot, shift, p) : [...raw, ...l.groupBoxes];
  const res = extract(grid, maxAxis, tr && table ? savedOut(tr, table) : undefined);
  return { res, boxes: mapped.slice(0, raw.length), groupBoxes: mapped.slice(raw.length) };
}

function pivotOf(res: Grid): number[] | null {
  const rb = res.tight();
  return rb ? [fdiv(rb.lo[0] + rb.hi[0], 2), fdiv(rb.lo[1] + rb.hi[1], 2), fdiv(rb.lo[2] + rb.hi[2], 2)] : null;
}

/** Where the layout boxes end up once the main shape is turned about `c` and shifted by `shift`. */
function mapBoxes(raw: (Box | null)[], c: number[], shift: number[], p: ShapeParams): (Box | null)[] {
  const { rotate_x: rx, rotate_y: ry, rotate_z: rz } = p.values;
  const m = isIdentityTurn(rx, ry, rz) ? null : rotationMatrix(rx, ry, rz);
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
    const pv = b.pivot;
    if (!pv) return { lo, hi };
    const d = [pv[0] - c[0], pv[1] - c[1], pv[2] - c[2]];
    return { lo, hi, pivot: [0, 1, 2].map((a) => (m ? Math.round(m[a * 3] * d[0] + m[a * 3 + 1] * d[1] + m[a * 3 + 2] * d[2]) : d[a]) + c[a] + shift[a]) };
  });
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
  const table = SavedTable.of(p, o?.schematicBlocks);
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
      res = generateOne(copy, o, table);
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
  if (!lo || !hi) return table ? { cells: new Int32Array(0), labels: new Int16Array(0), saved: { ids: new Int32Array(0), states: table.states } } : { cells: new Int32Array(0), labels: new Int16Array(0) };
  const g = Grid.box(lo, hi);
  // saved schematic blocks: the state id of each grid voxel (a later copy owns the blocks it covers, as for labels)
  const sv = table ? new Int32Array(g.d.length).fill(-1) : null;
  for (const { at, res } of placed) {
    const c = res.cells, l = res.labels, ids = res.saved?.ids;
    for (let i = 0, n = 0; i < c.length; i += 3, n++) {
      const x = c[i] + at[0], y = c[i + 1] + at[1], z = c[i + 2] + at[2];
      g.set(x, y, z, l[n] === MAIN ? CELL_MAIN : l[n] + 2);
      if (sv) sv[((y - g.y0) * g.sz + (z - g.z0)) * g.sx + (x - g.x0)] = ids ? ids[n] : -1;
    }
  }
  return extract(g, null, sv && table ? { at: (_v, _x, _y, _z, i) => sv[i], states: table.states } : undefined);
}

/**
 * Generates the shape and combines its parts into it, in order. Cells are x,y,z triples relative to the placement
 * anchor, sorted bottom layer first (y, then z, then x); labels say which part each cell came from.
 */
export function generate(params: ShapeParams, o?: GenOptions): GenResult {
  const p = normalize(params);
  return p.sizing === 'PATH' ? generatePath(p, o) : generateOne(p, o, SavedTable.of(p, o?.schematicBlocks));
}

/**
 * generate() plus partBoxes(), from one evaluation (one layout pass, nothing generated twice). Path sizing copies the
 * shape along a curve; its boxes stay those of the single placement, as partBoxes() gives them.
 */
export function generateWithBoxes(params: ShapeParams, o?: GenOptions): { res: GenResult; boxes: (PartBox | null)[]; groupBoxes: (PartBox | null)[] } {
  const p = normalize(params);
  if (p.sizing === 'PATH') return { res: generatePath(p, o), boxes: partBoxes(p, o), groupBoxes: groupBoxes(p, o) };
  return generateOneBoxed(p, o);
}

/**
 * Where the cells of one shape (label -1 main, i part i) end up in generate()'s output: for every placed copy, the exact integer
 * map from an output cell q back to the shape's own cell, own = m * q + t (m a signed permutation). It follows the shape through
 * every step of the layout (its own turn and offset, its group's turn about the group pivot and offset, the main shape's turn
 * about the middle of the whole build and the anchor), so it holds for any bounds the build has right now: ask again after any
 * edit that changes them. One copy for a plain move / quarter turn; more after mirror, repeat or array. Null when the shape's
 * cells were resampled (a turn that is not a quarter turn, deform modifiers), has no cells in the build (hidden) or Path sizing
 * copies it along a curve. Schematics in the build need `o.schematics` (their size moves the pivots).
 */
export function cellMaps(params: ShapeParams, label: number, o?: GenOptions): CellMap[] | null {
  const p = normalize(params);
  if (p.sizing === 'PATH') return null;
  const tr = SavedTracker.placement(p, label);
  const l = layout(p, o, undefined, tr);
  const pivot = pivotOf(l.res); // before finish(), which can move the grid in place
  const shift = [0, 0, 0];
  finish(l.res, p, shift);
  tr.finish(p.values.rotate_x, p.values.rotate_y, p.values.rotate_z, pivot, shift);
  return tr.placements(label);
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

/**
 * Where each part sits, then the main shape's own box as the last entry (first copy), in the same coordinates as the
 * cells of generate(): the main shape's turn and anchor are applied too. hi is inclusive. Boxes of turned groups are the
 * bounds of the mapped corners (exact at quarter turns). Prefer generateWithBoxes() when the cells are needed too.
 */
export function partBoxes(params: ShapeParams, o?: GenOptions): (Box | null)[] {
  const p = normalize(params);
  try { return boxesAndGroups(p, o).boxes; } catch { return new Array<Box | null>(p.parts.length + 1).fill(null); }
}

/** One box per group (in `groups` order; null for an empty or hidden-away one), in the coordinates of partBoxes(). */
export function groupBoxes(params: ShapeParams, o?: GenOptions): (Box | null)[] {
  const p = normalize(params);
  try { return boxesAndGroups(p, o).groups; } catch { return new Array<Box | null>(p.groups?.length ?? 0).fill(null); }
}

function boxesAndGroups(p: ShapeParams, o: GenOptions | undefined): { boxes: (Box | null)[]; groups: (Box | null)[] } {
  const raw: (Box | null)[] = [];
  const l = layout(p, o, raw);
  const pivot = pivotOf(l.res);
  const all = [...raw, ...l.groupBoxes];
  if (!pivot) return { boxes: raw, groups: l.groupBoxes };
  const shift = [0, 0, 0];
  finish(l.res, p, shift);
  const mapped = mapBoxes(all, pivot, shift, p);
  return { boxes: mapped.slice(0, raw.length), groups: mapped.slice(raw.length) };
}
