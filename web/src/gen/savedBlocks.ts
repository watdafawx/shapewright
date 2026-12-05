// Saved schematic blocks: which block each generated cell takes from the schematic it came from.
//
// A SCHEMATIC shape with `schematic_blocks` = 1 ("saved") builds with the blocks of its file instead of the palette. The
// voxel pipeline (gen/index.ts) only knows filled / empty and which part a cell belongs to, so the saved block is
// tracked beside it: every placed copy of a schematic is an integer affine map from the output cells back to the
// schematic's own cells. Moves, quarter turns, mirror planes, repeat copies at quarter angles and the mirror / array /
// radial modifiers add or compose such maps; modifiers that only add or remove cells in place keep the maps (a cell
// that stays where a schematic block was keeps that block, a new one uses the palette); modifiers that move cells
// (stretch, taper, twist, bend, shear, wave) and turns that are not quarter turns drop the shape's saved blocks (the
// palette decides, like the mod does for turned schematics).
//
// Cost: nothing unless GenOptions.schematicBlocks is given and a shape uses saved blocks; then one lookup per copy per
// output cell of that shape. No objects per cell.

import { CELL_MAIN, type Grid } from './grid';
import { fdiv, toRad } from './mathx';
import { rotationMatrix } from './transform';
import type { BlockGrid, Modifier, SavedState, ShapeParams } from './types';

export const SAVED_BLOCKS_KEY = 'schematic_blocks';

/** True when the shape is a schematic set to build with its own saved blocks (the default). */
export const usesSavedBlocks = (p: ShapeParams): boolean =>
  p.type === 'SCHEMATIC' && Math.round(p.values[SAVED_BLOCKS_KEY] ?? 1) === 1;

/** Most copies tracked per shape; further copies (huge mirror x repeat products) use the palette. */
export const MAX_SAVED_COPIES = 256;

const IDENTITY = [1, 0, 0, 0, 1, 0, 0, 0, 1];
const isAirState = (s: string): boolean => /^(minecraft:)?(air|cave_air|void_air|structure_void)$/.test(s.split('[')[0]);

/** Inverse map of one placed copy: local cell = m * q + t (m a signed permutation, row-major). */
interface Copy { m: number[]; t: number[]; cache: Int32Array | null }

interface Source { index: number; grid: BlockGrid; air: Uint8Array }

/** One shape (main or part) that builds with saved blocks: its schematic and the copies it was placed as. */
class Inst {
  copies: Copy[] = [{ m: IDENTITY, t: [0, 0, 0], cache: null }];
  constructor(readonly src: Source) {}

  get dead(): boolean { return this.copies.length === 0; }
  drop(): void { this.copies = []; }

  /** A forward step whose inverse is s = G q + h, applied to every copy. */
  step(G: number[], h: number[]): void { this.branch([[G, h]]); }

  /** Forward steps that each make a copy (in priority order: earlier copies own shared cells). */
  branch(list: [number[], number[]][]): void {
    if (this.dead) return;
    const out: Copy[] = [];
    for (const [G, h] of list) {
      for (const c of this.copies) {
        if (out.length >= MAX_SAVED_COPIES) break;
        out.push({ m: mul(c.m, G), t: add(apply(c.m, h), c.t), cache: null });
      }
    }
    this.copies = out;
  }

  shift(d: readonly number[]): void {
    if (d[0] !== 0 || d[1] !== 0 || d[2] !== 0) this.step(IDENTITY, [-d[0], -d[1], -d[2]]);
  }
}

function mul(a: readonly number[], b: readonly number[]): number[] {
  const r = new Array<number>(9);
  for (let i = 0; i < 3; i++) for (let j = 0; j < 3; j++) r[i * 3 + j] = a[i * 3] * b[j] + a[i * 3 + 1] * b[3 + j] + a[i * 3 + 2] * b[6 + j];
  return r;
}
const apply = (m: readonly number[], v: readonly number[]): number[] =>
  [0, 1, 2].map((i) => m[i * 3] * v[0] + m[i * 3 + 1] * v[1] + m[i * 3 + 2] * v[2]);
const add = (a: readonly number[], b: readonly number[]): number[] => [a[0] + b[0], a[1] + b[1], a[2] + b[2]];
const transpose = (m: readonly number[]): number[] => [m[0], m[3], m[6], m[1], m[4], m[7], m[2], m[5], m[8]];
const exactTurn = (rx: number, ry: number, rz: number): boolean => rx % 90 === 0 && ry % 90 === 0 && rz % 90 === 0;
const isTurn = (rx: number, ry: number, rz: number): boolean => rx % 360 !== 0 || ry % 360 !== 0 || rz % 360 !== 0;
/** rotationMatrix gives exact 0 / ±1 at quarter turns; -0 becomes 0 */
const intMatrix = (rx: number, ry: number, rz: number): number[] => rotationMatrix(rx, ry, rz).map((v) => Math.round(v) || 0);

/** The inverse of "turn about the whole-block centre c, then move by D": s = R^T (q - c - D) + c. */
function turnInverse(R: number[], c: readonly number[], D: readonly number[]): [number[], number[]] {
  const Rt = transpose(R);
  const k = apply(Rt, [c[0] + D[0], c[1] + D[1], c[2] + D[2]]);
  return [Rt, [c[0] - k[0], c[1] - k[1], c[2] - k[2]]];
}

/** Reflection across one axis, c -> sum - c (its own inverse). */
function reflectInverse(axis: number, sum: number): [number[], number[]] {
  const G = [...IDENTITY];
  G[axis * 4] = -1;
  const h = [0, 0, 0];
  h[axis] = sum;
  return [G, h];
}

/**
 * Inverse maps of repeatAround's copies (transform.ts) that land exactly on whole blocks (quarter angles); null for a
 * copy at any other angle (resampled: no saved blocks). Same formula and rounding as repeatAround's lookup.
 */
function repeatInverses(count: number, axis: number, pivot: readonly number[]): ([number[], number[]] | null)[] {
  const out: ([number[], number[]] | null)[] = [];
  const a = (axis + 1) % 3, b = (axis + 2) % 3, pa = pivot[a], pb = pivot[b];
  for (let k = 0; k < count; k++) {
    let cos = 1, sin = 0;
    if (k > 0) {
      const angle = toRad(360.0 * k / count);
      cos = Math.cos(angle); sin = Math.sin(angle);
      if (Math.abs(cos) < 1e-9) cos = 0;
      if (Math.abs(sin) < 1e-9) sin = 0;
    }
    if (!Number.isInteger(cos) || !Number.isInteger(sin)) { out.push(null); continue; }
    // s_a = round(pa + (q_a - pa) cos + (q_b - pb) sin), s_b = round(pb - (q_a - pa) sin + (q_b - pb) cos)
    const G = [...IDENTITY];
    G[a * 3 + a] = cos; G[a * 3 + b] = sin;
    G[b * 3 + a] = -sin; G[b * 3 + b] = cos;
    const h = [0, 0, 0];
    h[a] = Math.floor(pa - pa * cos - pb * sin + 0.5);
    h[b] = Math.floor(pb + pa * sin - pb * cos + 0.5);
    out.push([G.map((v) => v || 0), h]);
  }
  return out;
}

/** Signed-permutation bounds image: low corner of the box after "turn about c" (exact quarter turn). */
function turnedLowY(R: number[], lo: readonly number[], hi: readonly number[], c: readonly number[]): number {
  let min = Infinity;
  for (let corner = 0; corner < 8; corner++) {
    const d = [((corner & 1) ? hi[0] : lo[0]) - c[0], ((corner & 2) ? hi[1] : lo[1]) - c[1], ((corner & 4) ? hi[2] : lo[2]) - c[2]];
    const y = R[3] * d[0] + R[4] * d[1] + R[5] * d[2] + c[1];
    if (y < min) min = y;
  }
  return min;
}

/** Shared by every generateOne() of one generate() call (path copies): the saved states and their ids. */
export class SavedTable {
  readonly states: SavedState[] = [];
  private readonly sources = new Map<string, Source>();
  private readonly ids = new Map<string, number>();

  constructor(private readonly lookup: (name: string) => BlockGrid | undefined) {}

  /** A table when the shape or a part builds with saved blocks and the schematic's blocks are known, else null. */
  static of(p: ShapeParams, lookup: ((name: string) => BlockGrid | undefined) | undefined): SavedTable | null {
    if (!lookup) return null;
    const t = new SavedTable(lookup);
    if (t.source(p)) return t;
    for (const part of p.parts) if (t.source(part.shape)) return t;
    return null;
  }

  source(p: ShapeParams): Source | null {
    if (!usesSavedBlocks(p) || !p.schematic) return null;
    let s = this.sources.get(p.schematic);
    if (s === undefined) {
      const grid = this.lookup(p.schematic);
      if (!grid || grid.voxels.length === 0) return null;
      s = { index: this.sources.size, grid, air: Uint8Array.from(grid.palette, (st) => (isAirState(st) ? 1 : 0)) };
      this.sources.set(p.schematic, s);
    }
    return s;
  }

  /** The state id of palette entry `pal` of `src` placed by the forward turn / mirror `m`. */
  id(src: Source, pal: number, m: number[]): number {
    const key = `${src.index}|${pal}|${m.join(',')}`;
    let id = this.ids.get(key);
    if (id === undefined) {
      id = this.states.length;
      this.states.push({ state: src.grid.palette[pal], m });
      this.ids.set(key, id);
    }
    return id;
  }

  tracker(p: ShapeParams): SavedTracker { return new SavedTracker(this, p); }
}

/** A source without blocks: a tracker that only follows where one shape's cells went (see SavedTracker.placement). */
const NO_BLOCKS: Source = { index: -1, grid: { origin: [0, 0, 0], size: [0, 0, 0], palette: [], voxels: new Uint16Array(0) }, air: new Uint8Array(0) };

/** Where one placed copy of a shape came from: its own cell = m * output cell + t (m a signed permutation, row-major). */
export interface CellMap { m: number[]; t: number[] }

/** Saved-block bookkeeping for one layout() pass. Labels: -1 main, i part i (same as GenResult.labels). */
export class SavedTracker {
  private readonly insts = new Map<number, Inst>();

  /**
   * A tracker that follows only shape `label` (-1 main, i part i), with no schematic: for the layout() pass it rides along, the
   * result is the exact integer map from every output cell back to the shape's own cells (`placements`), the same bookkeeping
   * the saved blocks of a schematic use. Used by the sculpt editor to edit a sculpt where it stands.
   */
  static placement(p: ShapeParams, label: number): SavedTracker {
    const t = new SavedTracker(null, p);
    t.insts.set(label, new Inst(NO_BLOCKS));
    return t;
  }

  /**
   * The maps of the copies shape `label` was placed as, in priority order (one for a plain move / quarter turn, more after mirror,
   * repeat or array); null once something resampled it (a turn that is not a quarter turn, deform modifiers).
   */
  placements(label: number): CellMap[] | null {
    const i = this.insts.get(label);
    return i && !i.dead ? i.copies.map((c) => ({ m: c.m.map((v) => v || 0), t: c.t.map((v) => v || 0) })) : null;
  }

  constructor(private readonly table: SavedTable | null, p: ShapeParams) {
    const main = table?.source(p);
    if (main && !p.hidden) this.insts.set(-1, new Inst(main));
    p.parts.forEach((part, i) => {
      const s = table?.source(part.shape);
      if (s) this.insts.set(i, new Inst(s));
    });
  }

  has(label: number): boolean { const i = this.insts.get(label); return !!i && !i.dead; }
  private all(labels: readonly number[]): Inst[] {
    const out: Inst[] = [];
    for (const l of labels) { const i = this.insts.get(l); if (i && !i.dead) out.push(i); }
    return out;
  }

  // ---------------------------------------------------------------------------------------------- one shape: single()

  /** The built-in deform sliders ran (applyModifiers); `lift` is how far it moved the result back onto its base. */
  classic(label: number, p: ShapeParams, lift: number): void {
    const inst = this.insts.get(label);
    if (!inst || inst.dead) return;
    const v = p.values;
    // taper / twist / shear / wave / bend move cells: resampled, the palette decides
    if (v.twist !== 0 || v.taper !== 0 || v.shear !== 0 || v.wave !== 0 || v.bend_angle !== 0) { inst.drop(); return; }
    // grow / noise / decimate work in place
    inst.shift([0, lift, 0]);
  }

  /** One entry of a modifier stack ran on `before`; `lift` is how far a deform kind moved its result back onto the base. */
  mod(labels: readonly number[], m: Modifier, before: Grid, lift: number): void {
    const insts = this.all(labels);
    if (insts.length === 0) return;
    const v = m.v;
    switch (m.kind) {
      case 'mirror': {
        const b = before.tight();
        if (!b) return;
        const lo = [...b.lo], hi = [...b.hi];
        for (let axis = 0; axis < 3; axis++) {
          if (!v['xyz'[axis]]) continue;
          const s = v.mode === 1 ? lo[axis] + hi[axis] : 2 * lo[axis] - 1;
          for (const i of insts) i.branch([[IDENTITY, [0, 0, 0]], reflectInverse(axis, s)]);
          const nlo = Math.min(lo[axis], s - hi[axis]), nhi = Math.max(hi[axis], s - lo[axis]);
          lo[axis] = nlo; hi[axis] = nhi;
        }
        return;
      }
      case 'array': {
        if (v.count <= 1 || (!v.dx && !v.dy && !v.dz)) return;
        const list: [number[], number[]][] = [];
        for (let n = 0; n < v.count; n++) list.push([IDENTITY, [-v.dx * n, -v.dy * n, -v.dz * n]]);
        for (const i of insts) i.branch(list);
        return;
      }
      case 'radial': {
        const b = before.tight();
        if (!b) return;
        const pivot = [(b.lo[0] + b.hi[0]) / 2.0, (b.lo[1] + b.hi[1]) / 2.0, (b.lo[2] + b.hi[2]) / 2.0];
        const shift = [0, 0, 0];
        shift[(v.axis + 1) % 3] = v.radius;
        for (const i of insts) i.shift(shift);
        this.repeat(labels, v.count, v.axis, pivot);
        return;
      }
      case 'stretch':
        if (v.x !== 1 || v.y !== 1 || v.z !== 1) for (const i of insts) i.drop();
        return;
      case 'taper': case 'shear': case 'wave':
        if (v.amount !== 0) for (const i of insts) i.drop();
        return;
      case 'twist': case 'bend':
        if (v.degrees !== 0) for (const i of insts) i.drop();
        return;
      default:
        // extrude, hollow, smooth, grow, noise, decimate: cells are added or removed in place
        if (lift !== 0) for (const i of insts) i.shift([0, lift, 0]);
        return;
    }
  }

  /** Cells moved by (dx, dy, dz) without other change (applyModifiers' lift back onto the base). */
  shift(labels: readonly number[], d: readonly number[]): void { for (const i of this.all(labels)) i.shift(d); }

  // ---------------------------------------------------------------------------------------------- placement: layout()

  /** rotateGrid(g, rx, ry, rz) with `lo..hi` the tight bounds of g: a quarter turn about the middle block that keeps the lowest layer. */
  turn(labels: readonly number[], rx: number, ry: number, rz: number, lo: readonly number[] | undefined, hi: readonly number[] | undefined, extra: readonly number[] = [0, 0, 0]): void {
    const insts = this.all(labels);
    if (insts.length === 0) return;
    if (!isTurn(rx, ry, rz) || !lo || !hi) { for (const i of insts) i.shift(extra); return; }
    if (!exactTurn(rx, ry, rz)) { for (const i of insts) i.drop(); return; }
    const R = intMatrix(rx, ry, rz);
    const c = [fdiv(lo[0] + hi[0], 2), fdiv(lo[1] + hi[1], 2), fdiv(lo[2] + hi[2], 2)];
    const dy = lo[1] - turnedLowY(R, lo, hi, c);
    const [G, h] = turnInverse(R, c, [extra[0], extra[1] + dy, extra[2]]);
    for (const i of insts) i.step(G, h);
  }

  /** The main shape's turn (rotateGrid) followed by the anchor move; `shift` is finish()'s shiftOut (turn lift included). */
  finish(rx: number, ry: number, rz: number, c: readonly number[] | null, shift: readonly number[]): void {
    const insts = this.all([...this.insts.keys()]);
    if (insts.length === 0) return;
    if (!isTurn(rx, ry, rz) || !c) { for (const i of insts) i.shift(shift); return; }
    if (!exactTurn(rx, ry, rz)) { for (const i of insts) i.drop(); return; }
    const [G, h] = turnInverse(intMatrix(rx, ry, rz), c, shift);
    for (const i of insts) i.step(G, h);
  }

  /** rotateAboutPivot: a quarter turn about the pivot cell p. */
  turnAbout(labels: readonly number[], rx: number, ry: number, rz: number, p: readonly number[] | undefined): void {
    const insts = this.all(labels);
    if (insts.length === 0 || !isTurn(rx, ry, rz) || !p) return;
    if (!exactTurn(rx, ry, rz)) { for (const i of insts) i.drop(); return; }
    const [G, h] = turnInverse(intMatrix(rx, ry, rz), p, [0, 0, 0]);
    for (const i of insts) i.step(G, h);
  }

  /** reflectPlanes(g, mirror): each given plane keeps the cells and adds their reflection (value - 1 - c). */
  reflect(labels: readonly number[], mirror: { x?: number; y?: number; z?: number } | undefined): void {
    if (!mirror) return;
    const insts = this.all(labels);
    for (let axis = 0; axis < 3; axis++) {
      const t = mirror['xyz'[axis] as 'x' | 'y' | 'z'];
      if (t === undefined) continue;
      for (const i of insts) i.branch([[IDENTITY, [0, 0, 0]], reflectInverse(axis, t - 1)]);
    }
  }

  /** repeatAround(g, count, axis, pivot): copies at quarter angles keep their blocks, others use the palette. */
  repeat(labels: readonly number[], count: number, axis: number, pivot: readonly number[]): void {
    if (count <= 1) return;
    const list = repeatInverses(count, axis, pivot).filter((x): x is [number[], number[]] => x !== null);
    for (const i of this.all(labels)) i.branch(list);
  }

  // ---------------------------------------------------------------------------------------------- output

  /**
   * The saved state id of output cell (x, y, z) whose grid value is `v` (CELL_MAIN or 2 + part), or -1 for the palette.
   * The cell's own shape decides: the first of its copies that maps onto a block of its schematic.
   */
  at(v: number, x: number, y: number, z: number): number {
    const inst = this.insts.get(v === CELL_MAIN ? -1 : v - 2);
    if (!inst || inst.dead) return -1;
    const { grid, air } = inst.src;
    const [ox, oy, oz] = grid.origin, [sx, sy, sz] = grid.size, vox = grid.voxels;
    for (const c of inst.copies) {
      const m = c.m, t = c.t;
      const lx = m[0] * x + m[1] * y + m[2] * z + t[0] - ox;
      if (lx < 0 || lx >= sx) continue;
      const ly = m[3] * x + m[4] * y + m[5] * z + t[1] - oy;
      if (ly < 0 || ly >= sy) continue;
      const lz = m[6] * x + m[7] * y + m[8] * z + t[2] - oz;
      if (lz < 0 || lz >= sz) continue;
      const pal = vox[lx + sx * (lz + sz * ly)];
      if (pal === 0 || air[pal]) continue;
      let cache = c.cache;
      if (!cache) { cache = c.cache = new Int32Array(grid.palette.length).fill(-1); }
      let id = cache[pal];
      if (id < 0) id = cache[pal] = this.table!.id(inst.src, pal, transpose(m));
      return id;
    }
    return -1;
  }
}
