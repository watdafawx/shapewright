// Proportional ("soft") edits for SCULPT shapes, Blender's proportional editing on voxels: scale the selected faces about
// their centre, or move them, and let the geometry around them follow with a smooth falloff instead of leaving a step.
// Pure functions on a Grid (non-zero = filled), like gen/sculpt.ts. Every function returns null for a no-op, an empty
// selection, or a result beyond SCULPT_MAX; none of them throws.
//
// How it works (a displacement field, then a re-voxelise):
//   1. The selected faces give a set of selected cells. A squared Euclidean distance transform (exact, linear time, over the
//      selection's box grown by the falloff radius only) gives every filled cell its distance to the selection. The weight
//      w(distance / radius) is 1 on the selection and decays to 0 at the radius (smooth / linear / sphere / sharp / constant).
//   2. Each filled cell p with weight w moves to  scale:  centre + (p - centre) * (1 + (factor - 1) * w)  (per axis, locked
//      axes keep factor 1)  or  move:  p + w * offset. Cells with weight 0 do not move.
//   3. Re-voxelise: every moved cell is cleared and written again at round(target). Where the field stretches the surface
//      (neighbouring cells end up more than one block apart) the gap is filled by sampling the targets of the cells' edges
//      (face and face-diagonal neighbours), quads and cubes, interpolated at 0.5 block spacing. Cells keep their own size, so
//      a one-block wall stays one block thick; only the space between neighbours is bridged.
//
// Limits: the result is 26-connected where the input was (not always 6-connected). A strong stretch (scale above ~8, or a
// move far beyond the radius) is bridged, not remeshed: it can leave one-block-wide strands. Where the field folds
// (a big factor with a small radius) cells pile up and the union of the images is kept. Distance is straight-line through
// the air, not along the surface, so a radius larger than a thin part's thickness also pulls the opposite wall. Moving the
// selection into the solid with no falloff removes its own cells (nothing is carved deeper); with a radius, the cells
// beneath it come along and the surface dents. Work is bounded by the influence box (selection box + radius), not the sculpt.

import { CELL_MAIN, Grid } from './grid';
import { DIRS, boxFits, boxOf, cellKey, capped, emptyBox, exposedOnly, include, workGrid, type EditResult, type Faces } from './sculpt';
import { SCULPT_MAX } from './sculptCode';

export const FALLOFF_KINDS = ['smooth', 'linear', 'sphere', 'sharp', 'constant'] as const;
export type FalloffKind = (typeof FALLOFF_KINDS)[number];
export interface Falloff {
  kind: FalloffKind;
  /** blocks from the selection where the pull fades to nothing; 0 = off (only the selection moves) */
  radius: number;
}
/** largest falloff radius (blocks) */
export const FALLOFF_MAX = 64;
/** scale factor limits */
export const SCALE_MIN = 0;
export const SCALE_MAX = 16;
export const FALLOFF_LABEL: Record<FalloffKind, string> = { smooth: 'Smooth', linear: 'Linear', sphere: 'Sphere', sharp: 'Sharp', constant: 'Constant' };

export type AxisMask = readonly [boolean, boolean, boolean];

/** weight of a cell at `t` = distance / radius: 1 at the selection, 0 from the radius on */
export function falloffWeight(kind: FalloffKind, t: number): number {
  if (!(t > 0)) return 1;
  if (!(t < 1)) return 0;
  switch (kind) {
    case 'linear': return 1 - t;
    case 'sphere': return Math.sqrt(1 - t * t);
    case 'sharp': return (1 - t) * (1 - t);
    case 'constant': return 1;
    default: return 1 - t * t * (3 - 2 * t);
  }
}

/** a falloff with a known kind and a radius inside 0..FALLOFF_MAX */
export function cleanFalloff(f: Partial<Falloff> | undefined): Falloff {
  const kind = FALLOFF_KINDS.includes(f?.kind as FalloffKind) ? (f?.kind as FalloffKind) : 'smooth';
  const r = Number(f?.radius);
  return { kind, radius: Number.isFinite(r) ? Math.min(FALLOFF_MAX, Math.max(0, r)) : 0 };
}

/**
 * The selection and the weight of every cell around it. Depends on the grid, the faces and the falloff only (not on the
 * factor or the offset), so a modal edit builds it once and applies it for every mouse position.
 */
export interface Field {
  grid: Grid;
  faces: Faces;
  falloff: Falloff;
  /** the selected cells (x,y,z triples, filled, no duplicates) */
  sel: Int32Array;
  /** centre of the selection's bounding box (cell coordinates) */
  center: [number, number, number];
  /** bounds of the selected cells */
  selLo: [number, number, number];
  selHi: [number, number, number];
  /** the weight box (selection grown by the radius, cut to the sculpt): inclusive lo, and size */
  lo: [number, number, number];
  size: [number, number, number];
  /** weights, indexed like a Grid over the box (x fastest, then z, then y) */
  w: Float32Array;
}

const INF = 1e9;
/** most cells a weight box may hold */
const FIELD_CELLS = 1 << 25;
/** most element visits / written samples before an edit gives up (keeps a preview responsive) */
const WORK_MAX = 120_000_000;
const SAMPLE_MAX = 40_000_000;

/** one-dimensional squared distance transform of f (n values) into d, Felzenszwalb & Huttenlocher; v and z are scratch */
function edtLine(f: Float64Array, d: Float64Array, n: number, v: Int32Array, z: Float64Array): void {
  let k = 0;
  v[0] = 0; z[0] = -Infinity; z[1] = Infinity;
  for (let q = 1; q < n; q++) {
    let p = v[k];
    let s = (f[q] + q * q - (f[p] + p * p)) / (2 * q - 2 * p);
    while (s <= z[k]) { k--; p = v[k]; s = (f[q] + q * q - (f[p] + p * p)) / (2 * q - 2 * p); }
    k++; v[k] = q; z[k] = s; z[k + 1] = Infinity;
  }
  k = 0;
  for (let q = 0; q < n; q++) {
    while (z[k + 1] < q) k++;
    d[q] = (q - v[k]) * (q - v[k]) + f[v[k]];
  }
}

/** squared distance to the nearest zero, in place (volume indexed x fastest, then z, then y) */
function edt3(a: Float32Array, nx: number, ny: number, nz: number): void {
  const m = Math.max(nx, ny, nz);
  const f = new Float64Array(m), d = new Float64Array(m), v = new Int32Array(m), z = new Float64Array(m + 1);
  const line = (start: number, stride: number, n: number): void => {
    for (let i = 0; i < n; i++) f[i] = a[start + i * stride];
    edtLine(f, d, n, v, z);
    for (let i = 0; i < n; i++) a[start + i * stride] = d[i];
  };
  for (let y = 0; y < ny; y++) for (let zz = 0; zz < nz; zz++) line((y * nz + zz) * nx, 1, nx);
  for (let y = 0; y < ny; y++) for (let x = 0; x < nx; x++) line(y * nz * nx + x, nx, nz);
  for (let zz = 0; zz < nz; zz++) for (let x = 0; x < nx; x++) line(zz * nx + x, nz * nx, ny);
}

/** The selected cells of a face list (filled, no duplicates) as x,y,z triples, with their bounds. Null when none. */
function selectedCells(g: Grid, faces: Faces): { sel: Int32Array; lo: [number, number, number]; hi: [number, number, number] } | null {
  const seen = new Set<number>();
  const list: number[] = [];
  const lo: [number, number, number] = [Infinity, Infinity, Infinity], hi: [number, number, number] = [-Infinity, -Infinity, -Infinity];
  for (let i = 0; i + 3 < faces.length; i += 4) {
    const x = faces[i], y = faces[i + 1], z = faces[i + 2];
    if (g.get(x, y, z) === 0) continue;
    const k = cellKey(x, y, z);
    if (seen.has(k)) continue;
    seen.add(k);
    list.push(x, y, z);
    if (x < lo[0]) lo[0] = x; if (x > hi[0]) hi[0] = x;
    if (y < lo[1]) lo[1] = y; if (y > hi[1]) hi[1] = y;
    if (z < lo[2]) lo[2] = z; if (z > hi[2]) hi[2] = z;
  }
  return list.length ? { sel: Int32Array.from(list), lo, hi } : null;
}

/** Builds the weight field for a selection. Null for an empty selection, an empty sculpt or a weight box that is too big. */
export function buildField(g: Grid, faces: Faces, falloff: Partial<Falloff> | undefined): Field | null {
  const gb = g.tight();
  if (!gb) return null;
  const s = selectedCells(g, faces);
  if (!s) return null;
  const fo = cleanFalloff(falloff);
  const grow = fo.radius > 0 ? Math.ceil(fo.radius) : 0;
  const lo: [number, number, number] = [0, 0, 0], size: [number, number, number] = [0, 0, 0];
  for (let a = 0; a < 3; a++) {
    lo[a] = Math.max(s.lo[a] - grow, gb.lo[a]);
    size[a] = Math.min(s.hi[a] + grow, gb.hi[a]) - lo[a] + 1;
  }
  const [nx, ny, nz] = size;
  if (nx * ny * nz > FIELD_CELLS) return null;
  const w = new Float32Array(nx * ny * nz);
  const at = (x: number, y: number, z: number): number => ((y - lo[1]) * nz + (z - lo[2])) * nx + (x - lo[0]);
  if (fo.radius > 0) {
    w.fill(INF);
    for (let i = 0; i < s.sel.length; i += 3) w[at(s.sel[i], s.sel[i + 1], s.sel[i + 2])] = 0;
    edt3(w, nx, ny, nz);
    const r2 = fo.radius * fo.radius;
    for (let y = 0; y < ny; y++) for (let z = 0; z < nz; z++) {
      const row = (y * nz + z) * nx;
      for (let x = 0; x < nx; x++) {
        const d2 = w[row + x];
        w[row + x] = d2 >= r2 || g.get(lo[0] + x, lo[1] + y, lo[2] + z) === 0 ? 0 : falloffWeight(fo.kind, Math.sqrt(d2) / fo.radius);
      }
    }
  } else for (let i = 0; i < s.sel.length; i += 3) w[at(s.sel[i], s.sel[i + 1], s.sel[i + 2])] = 1;
  return {
    grid: g, faces, falloff: fo, sel: s.sel, selLo: s.lo, selHi: s.hi, lo, size, w,
    center: [(s.lo[0] + s.hi[0]) / 2, (s.lo[1] + s.hi[1]) / 2, (s.lo[2] + s.hi[2]) / 2],
  };
}

/** weight of a cell (0 outside the weight box) */
function weightAt(f: Field, x: number, y: number, z: number): number {
  const i = x - f.lo[0], j = y - f.lo[1], k = z - f.lo[2];
  if (i < 0 || j < 0 || k < 0 || i >= f.size[0] || j >= f.size[1] || k >= f.size[2]) return 0;
  return f.w[(j * f.size[2] + k) * f.size[0] + i];
}

/** where a cell with weight w > 0 goes (written into out, x,y,z) */
type Mapper = (x: number, y: number, z: number, w: number, out: Float64Array) => void;

// -------------------------------------------------------------------------------------------- re-voxelise

/** the pieces whose corners are interpolated: edges, face diagonals, quads, the cube (vectors from the base cell) */
interface Piece {
  vecs: number[][];
  corners: number[][];
  /** per vector: the corner pairs joined by it */
  pairs: [number, number][][];
  /** per vector: true for a face diagonal (length measured as the largest component), false for an axis step (sum of components) */
  diag: boolean[];
}

function piece(vecs: number[][]): Piece {
  const k = vecs.length, nc = 1 << k;
  const corners: number[][] = [];
  for (let m = 0; m < nc; m++) {
    const o = [0, 0, 0];
    for (let i = 0; i < k; i++) if ((m >> i) & 1) for (let a = 0; a < 3; a++) o[a] += vecs[i][a];
    corners.push(o);
  }
  const pairs: [number, number][][] = vecs.map((_, i) => {
    const out: [number, number][] = [];
    for (let m = 0; m < nc; m++) if (!((m >> i) & 1)) out.push([m, m | (1 << i)]);
    return out;
  });
  return { vecs, corners, pairs, diag: vecs.map((v) => v.filter((c) => c !== 0).length > 1) };
}
const EX = [1, 0, 0], EY = [0, 1, 0], EZ = [0, 0, 1];
const PIECES: Piece[] = [
  piece([EX]), piece([EY]), piece([EZ]),
  piece([[1, 1, 0]]), piece([[1, -1, 0]]), piece([[1, 0, 1]]), piece([[1, 0, -1]]), piece([[0, 1, 1]]), piece([[0, 1, -1]]),
  piece([EX, EY]), piece([EX, EZ]), piece([EY, EZ]),
  piece([EX, EY, EZ]),
];
/** sample spacing of the bridging (blocks) and how far an edge may stretch before it is bridged */
const STEP = 0.5;
const SLACK = 1e-4;

/**
 * Shared back end of every proportional edit: clears the cells the field moves, writes them at their targets and bridges the
 * stretched pieces between them. `moved` maps a weight > 0 to the new position; null when nothing would change or it does not fit.
 */
function displace(g: Grid, f: Field, map: Mapper): EditResult | null {
  const [nx, ny, nz] = f.size;
  const t = new Float64Array(3);
  // output box: the sculpt's own box plus where the moved cells land
  const box = boxOf(g);
  const infl: number[] = []; // influenced cells, x,y,z
  for (let y = 0; y < ny; y++) for (let z = 0; z < nz; z++) {
    const row = (y * nz + z) * nx;
    for (let x = 0; x < nx; x++) {
      const w = f.w[row + x];
      if (w <= 0) continue;
      const cx = f.lo[0] + x, cy = f.lo[1] + y, cz = f.lo[2] + z;
      infl.push(cx, cy, cz);
      map(cx, cy, cz, w, t);
      include(box, Math.round(t[0]), Math.round(t[1]), Math.round(t[2]));
    }
  }
  if (infl.length === 0 || !boxFits(box)) return null;
  const out = workGrid(g, box);
  for (let i = 0; i < infl.length; i += 3) out.set(infl[i], infl[i + 1], infl[i + 2], 0);
  for (let i = 0; i < infl.length; i += 3) {
    const cx = infl[i], cy = infl[i + 1], cz = infl[i + 2];
    map(cx, cy, cz, weightAt(f, cx, cy, cz), t);
    out.set(Math.round(t[0]), Math.round(t[1]), Math.round(t[2]), CELL_MAIN);
  }
  // bridge every piece that has a moved corner and whose corners are all filled
  const corner = new Float64Array(8 * 3);
  const idx = [0, 0, 0], cnt = [1, 1, 1];
  let work = 0, samples = 0;
  const x0 = f.lo[0] - 1, y0 = f.lo[1] - 1, z0 = f.lo[2] - 1, x1 = f.lo[0] + nx, y1 = f.lo[1] + ny, z1 = f.lo[2] + nz;
  for (let by = y0; by <= y1; by++) for (let bz = z0; bz <= z1; bz++) for (let bx = x0; bx <= x1; bx++) {
    if (g.get(bx, by, bz) === 0) continue; // the base cell is the first corner of every piece, so it must be filled
    for (const p of PIECES) {
      if (++work > WORK_MAX) return null;
      const nc = p.corners.length;
      let moved = false, ok = true;
      for (let m = 0; m < nc && ok; m++) {
        const o = p.corners[m], cx = bx + o[0], cy = by + o[1], cz = bz + o[2];
        if (g.get(cx, cy, cz) === 0) { ok = false; break; }
        const w = weightAt(f, cx, cy, cz);
        if (w > 0) { moved = true; map(cx, cy, cz, w, t); } else { t[0] = cx; t[1] = cy; t[2] = cz; }
        corner[m * 3] = t[0]; corner[m * 3 + 1] = t[1]; corner[m * 3 + 2] = t[2];
      }
      if (!ok || !moved) continue;
      // how many samples each vector needs: none while its edges stay within one block
      let any = false;
      for (let i = 0; i < p.vecs.length; i++) {
        let longest = 0;
        for (const [a, b] of p.pairs[i]) {
          const dx = Math.abs(corner[b * 3] - corner[a * 3]), dy = Math.abs(corner[b * 3 + 1] - corner[a * 3 + 1]), dz = Math.abs(corner[b * 3 + 2] - corner[a * 3 + 2]);
          const len = p.diag[i] ? Math.max(dx, dy, dz) : dx + dy + dz;
          if (len > longest) longest = len;
        }
        cnt[i] = longest <= 1 + SLACK ? 1 : Math.ceil(longest / STEP);
        if (cnt[i] > 1) any = true;
      }
      if (!any) continue;
      const k = p.vecs.length;
      idx[0] = idx[1] = idx[2] = 0;
      for (;;) {
        let corner0 = true;
        for (let i = 0; i < k; i++) if (idx[i] !== 0 && idx[i] !== cnt[i]) corner0 = false;
        if (!corner0) {
          let px = 0, py = 0, pz = 0;
          for (let m = 0; m < nc; m++) {
            let wt = 1;
            for (let i = 0; i < k; i++) { const u = idx[i] / cnt[i]; wt *= (m >> i) & 1 ? u : 1 - u; }
            px += wt * corner[m * 3]; py += wt * corner[m * 3 + 1]; pz += wt * corner[m * 3 + 2];
          }
          out.set(Math.round(px), Math.round(py), Math.round(pz), CELL_MAIN);
          if (++samples > SAMPLE_MAX) return null;
        }
        let i = 0;
        while (i < k && ++idx[i] > cnt[i]) { idx[i] = 0; i++; }
        if (i === k) break;
      }
    }
  }
  const res = capped(out);
  if (!res || res.isEmpty()) return null;
  // the selection goes where its cells went
  const after: number[] = [];
  for (let i = 0; i + 3 < f.faces.length; i += 4) {
    const x = f.faces[i], y = f.faces[i + 1], z = f.faces[i + 2];
    if (g.get(x, y, z) === 0) continue;
    const w = weightAt(f, x, y, z);
    if (w > 0) map(x, y, z, w, t); else { t[0] = x; t[1] = y; t[2] = z; }
    after.push(Math.round(t[0]), Math.round(t[1]), Math.round(t[2]), f.faces[i + 3]);
  }
  return { grid: res, faces: exposedOnly(res, Int32Array.from(after)) };
}

// -------------------------------------------------------------------------------------------- public edits

export interface ScaleOptions {
  /** which axes scale (default all); a locked axis keeps factor 1, like X / Y / Z in Blender, or Shift+X to leave X out */
  axes?: AxisMask;
  /** soft selection: radius in blocks (0 = only the selection scales) and falloff shape. Default off */
  falloff?: Partial<Falloff>;
  /** pivot in cell coordinates; default the centre of the selection's bounding box */
  center?: readonly [number, number, number];
  /** a field built by buildField for the same grid, faces and falloff (saves recomputing it for every mouse move) */
  field?: Field | null;
}

function fieldFor(g: Grid, faces: Faces, falloff: Partial<Falloff> | undefined, given: Field | null | undefined): Field | null {
  if (given && given.grid === g && given.faces === faces) return given;
  return buildField(g, faces, falloff);
}

/**
 * Scale: the selected cells move to centre + (p - centre) * factor, and the cells around them follow by the falloff weight
 * (factor 1 + (factor - 1) * w). `factor` is one number (uniform) or one per axis; it is clamped to SCALE_MIN..SCALE_MAX and
 * only the axes in `axes` use it. Null for a factor of 1, an empty selection, or a result beyond SCULPT_MAX. The selection
 * of the result follows the cells.
 */
export function scaleFaces(g: Grid, faces: Faces, factor: number | readonly [number, number, number], opt: ScaleOptions = {}): EditResult | null {
  const raw = typeof factor === 'number' ? [factor, factor, factor] : [factor[0], factor[1], factor[2]];
  const axes = opt.axes ?? [true, true, true];
  const fac = raw.map((v, a) => (axes[a] && Number.isFinite(v) ? Math.min(SCALE_MAX, Math.max(SCALE_MIN, v)) : 1));
  if (fac.every((v) => Math.abs(v - 1) < 1e-9)) return null;
  const f = fieldFor(g, faces, opt.falloff, opt.field);
  if (!f) return null;
  const c = opt.center ?? f.center;
  const map: Mapper = (x, y, z, w, out) => {
    const p = [x, y, z];
    for (let a = 0; a < 3; a++) {
      const t = c[a] + (p[a] - c[a]) * (1 + (fac[a] - 1) * w);
      // a coordinate exactly between two cells rounds away from the pivot, so a scale grows evenly on both sides
      out[a] = w > 0 ? t + (t > c[a] ? 1e-6 : -1e-6) : t;
    }
  };
  return displace(g, f, map);
}

/**
 * Soft move: the selected cells move by `offset` (blocks along x, y, z) and the cells around them by offset * weight.
 * Null for a zero offset, an empty selection, or a result beyond SCULPT_MAX.
 */
export function moveFacesSoft(g: Grid, faces: Faces, offset: readonly [number, number, number], falloff?: Partial<Falloff>, field?: Field | null): EditResult | null {
  const o = [0, 1, 2].map((a) => (Number.isFinite(offset[a]) ? Math.max(-SCULPT_MAX, Math.min(SCULPT_MAX, offset[a])) : 0));
  if (o.every((v) => Math.abs(v) < 1e-9)) return null;
  const f = fieldFor(g, faces, falloff, field);
  if (!f) return null;
  const map: Mapper = (x, y, z, w, out) => { out[0] = x + o[0] * w; out[1] = y + o[1] * w; out[2] = z + o[2] * w; };
  return displace(g, f, map);
}

/**
 * The axes a scale should use by default: an axis the selection is one block thick along (a ring round a pillar, a flat
 * patch) is left out, so the neighbours are not stretched along it and the wall does not thicken. A single block, or a
 * selection that is thick on every axis, scales on all three.
 */
export function autoScaleAxes(faces: Faces): [boolean, boolean, boolean] {
  const b = emptyBox();
  for (let i = 0; i + 3 < faces.length; i += 4) include(b, faces[i], faces[i + 1], faces[i + 2]);
  if (!(b.hi[0] >= b.lo[0])) return [true, true, true];
  const flat = [0, 1, 2].map((a) => b.hi[a] === b.lo[a]);
  if (flat.every(Boolean) || !flat.some(Boolean)) return [true, true, true];
  return [!flat[0], !flat[1], !flat[2]];
}

/** The offset that moves a selection `n` blocks along the direction most of its faces point to (zero for no selection). */
export function normalOffset(dir: number, n: number): [number, number, number] {
  const v = DIRS[dir];
  return v ? [v[0] * n, v[1] * n, v[2] * n] : [0, 0, 0];
}
