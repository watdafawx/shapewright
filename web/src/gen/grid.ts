// Dense voxel grids and the emitter shapes write into. Cells are never objects: a Grid is one byte per voxel
// over a bounding box, indexed x fastest, then z, then y, so scanning it in index order yields cells sorted
// bottom layer first (y, then z, then x), exactly the order ShapeGenerator.generate() returns.
//
// Cell byte values: 0 empty, 1 main shape, 2 + i for part i (see LABEL_*).

import type { Orientation } from './types';

/** Largest bounding box (in voxels) a grid may cover. */
export const MAX_VOXELS = 1_500_000_000;

export const CELL_MAIN = 1;
export const cellOfPart = (i: number): number => i + 2;

export interface Bounds {
  lo: [number, number, number];
  hi: [number, number, number];
}

export class Grid {
  d: Uint8Array;
  constructor(
    public x0: number, public y0: number, public z0: number,
    public sx: number, public sy: number, public sz: number,
    data?: Uint8Array,
  ) {
    const n = sx * sy * sz;
    if (n > MAX_VOXELS) throw new RangeError(`shape too large: bounding box ${sx} x ${sy} x ${sz}`);
    this.d = data ?? new Uint8Array(n);
  }

  static empty(): Grid { return new Grid(0, 0, 0, 0, 0, 0); }

  /** Grid covering the inclusive box lo..hi. */
  static box(lo: ArrayLike<number>, hi: ArrayLike<number>): Grid {
    return new Grid(lo[0], lo[1], lo[2], hi[0] - lo[0] + 1, hi[1] - lo[1] + 1, hi[2] - lo[2] + 1);
  }

  get(x: number, y: number, z: number): number {
    const i = x - this.x0, j = y - this.y0, k = z - this.z0;
    if (i < 0 || i >= this.sx || j < 0 || j >= this.sy || k < 0 || k >= this.sz) return 0;
    return this.d[(j * this.sz + k) * this.sx + i];
  }

  /** Sets a voxel; ignored outside the box. */
  set(x: number, y: number, z: number, v: number): void {
    const i = x - this.x0, j = y - this.y0, k = z - this.z0;
    if (i < 0 || i >= this.sx || j < 0 || j >= this.sy || k < 0 || k >= this.sz) return;
    this.d[(j * this.sz + k) * this.sx + i] = v;
  }

  count(): number {
    const d = this.d;
    let n = 0;
    for (let i = 0; i < d.length; i++) if (d[i] !== 0) n++;
    return n;
  }

  isEmpty(): boolean {
    const d = this.d;
    for (let i = 0; i < d.length; i++) if (d[i] !== 0) return false;
    return true;
  }

  /** Bounding box of the occupied voxels, or null when there are none. */
  tight(): Bounds | null {
    const { d, sx, sy, sz } = this;
    let minI = sx, maxI = -1, minJ = sy, maxJ = -1, minK = sz, maxK = -1;
    for (let j = 0; j < sy; j++) {
      for (let k = 0; k < sz; k++) {
        const row = (j * sz + k) * sx;
        let first = -1;
        for (let i = 0; i < sx; i++) if (d[row + i] !== 0) { first = i; break; }
        if (first < 0) continue;
        let last = first;
        for (let i = sx - 1; i > first; i--) if (d[row + i] !== 0) { last = i; break; }
        if (first < minI) minI = first;
        if (last > maxI) maxI = last;
        if (j < minJ) minJ = j;
        if (j > maxJ) maxJ = j;
        if (k < minK) minK = k;
        if (k > maxK) maxK = k;
      }
    }
    if (maxI < 0) return null;
    return {
      lo: [this.x0 + minI, this.y0 + minJ, this.z0 + minK],
      hi: [this.x0 + maxI, this.y0 + maxJ, this.z0 + maxK],
    };
  }

  /** Moves every cell by (dx, dy, dz) without touching the data. */
  translate(dx: number, dy: number, dz: number): this {
    this.x0 += dx; this.y0 += dy; this.z0 += dz;
    return this;
  }

  /** The same cells in a grid that just fits them (this grid when it already does, or is not worth copying). */
  cropped(): Grid {
    const b = this.tight();
    if (!b) return Grid.empty();
    const nx = b.hi[0] - b.lo[0] + 1, ny = b.hi[1] - b.lo[1] + 1, nz = b.hi[2] - b.lo[2] + 1;
    const vol = nx * ny * nz;
    if (vol * 2 > this.d.length || this.d.length < 1 << 16) return this;
    const out = new Grid(b.lo[0], b.lo[1], b.lo[2], nx, ny, nz);
    const ox = b.lo[0] - this.x0;
    for (let j = 0; j < ny; j++) {
      for (let k = 0; k < nz; k++) {
        const src = (((b.lo[1] - this.y0 + j) * this.sz) + (b.lo[2] - this.z0 + k)) * this.sx + ox;
        out.d.set(this.d.subarray(src, src + nx), (j * nz + k) * nx);
      }
    }
    return out;
  }

  /** All occupied cells as x,y,z triples, bottom layer first. */
  toList(): Int32Array {
    const { d, sx, sy, sz } = this;
    const n = this.count();
    const out = new Int32Array(n * 3);
    let o = 0;
    for (let j = 0; j < sy; j++) {
      const y = this.y0 + j;
      for (let k = 0; k < sz; k++) {
        const z = this.z0 + k, row = (j * sz + k) * sx;
        for (let i = 0; i < sx; i++) {
          if (d[row + i] === 0) continue;
          out[o++] = this.x0 + i; out[o++] = y; out[o++] = z;
        }
      }
    }
    return out;
  }

  /** Builds a grid from x,y,z triples (duplicates collapse). */
  static fromList(xyz: Int32Array, n = xyz.length / 3, value = CELL_MAIN): Grid {
    if (n === 0) return Grid.empty();
    let x0 = xyz[0], y0 = xyz[1], z0 = xyz[2], x1 = x0, y1 = y0, z1 = z0;
    for (let i = 3; i < n * 3; i += 3) {
      const x = xyz[i], y = xyz[i + 1], z = xyz[i + 2];
      if (x < x0) x0 = x; else if (x > x1) x1 = x;
      if (y < y0) y0 = y; else if (y > y1) y1 = y;
      if (z < z0) z0 = z; else if (z > z1) z1 = z;
    }
    const g = new Grid(x0, y0, z0, x1 - x0 + 1, y1 - y0 + 1, z1 - z0 + 1);
    const { d, sx, sz } = g;
    for (let i = 0; i < n * 3; i += 3) d[((xyz[i + 1] - y0) * sz + (xyz[i + 2] - z0)) * sx + (xyz[i] - x0)] = value;
    return g;
  }
}

/** local (u, v, w) -> which local axis each world axis (x, y, z) takes. */
const PERM: Record<Orientation, [number, number, number]> = {
  FLAT: [0, 2, 1],
  UPRIGHT_NS: [0, 1, 2],
  UPRIGHT_EW: [2, 1, 0],
};

/**
 * Where a shape function writes its local cells (u, v face plane, w depth). With a bounds hint every cell goes
 * straight into a grid (no list, free de-duplication); without one cells are collected and gridded at the end.
 * {@link finish} applies ShapeGenerator.orient: maps local to world axes and anchors (lowest block at y = 0, the
 * depth axis of an upright shape centred).
 */
export class Sink {
  private readonly perm: [number, number, number];
  private direct: boolean;
  // list mode
  private xyz = new Int32Array(0);
  private n = 0;
  private lo: [number, number, number] = [0x7fffffff, 0x7fffffff, 0x7fffffff];
  private hi: [number, number, number] = [-0x80000000, -0x80000000, -0x80000000];
  // direct mode
  private grid: Grid | null = null;
  private d: Uint8Array = new Uint8Array(0);
  private u0 = 0; private v0 = 0; private w0 = 0;
  private nu = 0; private nv = 0; private nw = 0;
  private su = 0; private sv = 0; private sw = 0;
  private base = 0;

  /** @param hint inclusive local bounds [u0, u1, v0, v1, w0, w1] every cell is guaranteed to lie inside */
  constructor(private readonly orientation: Orientation, hint?: readonly [number, number, number, number, number, number]) {
    this.perm = PERM[orientation];
    this.direct = false;
    if (hint) {
      const nu = hint[1] - hint[0] + 1, nv = hint[3] - hint[2] + 1, nw = hint[5] - hint[4] + 1;
      if (nu > 0 && nv > 0 && nw > 0 && nu * nv * nw <= 400_000_000) {
        this.direct = true;
        this.u0 = hint[0]; this.v0 = hint[2]; this.w0 = hint[4];
        this.nu = nu; this.nv = nv; this.nw = nw;
        const loc = [hint[0], hint[2], hint[4]];
        const size = [nu, nv, nw];
        const p = this.perm;
        const wsx = size[p[0]], wsy = size[p[1]], wsz = size[p[2]];
        const g = new Grid(loc[p[0]], loc[p[1]], loc[p[2]], wsx, wsy, wsz);
        this.grid = g;
        this.d = g.d;
        const ws = [1, wsx * wsz, wsx]; // strides of world x, y, z
        const strideOfLocal = [0, 0, 0];
        for (let a = 0; a < 3; a++) strideOfLocal[p[a]] = ws[a];
        this.su = strideOfLocal[0]; this.sv = strideOfLocal[1]; this.sw = strideOfLocal[2];
        this.base = -(hint[0] * this.su + hint[2] * this.sv + hint[4] * this.sw);  // index is relative to the local lows, which are the grid origin
      }
    }
  }

  add(u: number, v: number, w: number): void {
    if (this.direct) {
      if (((u - this.u0) >>> 0) >= this.nu || ((v - this.v0) >>> 0) >= this.nv || ((w - this.w0) >>> 0) >= this.nw)
        throw new Error(`sink hint too small: ${u},${v},${w}`);
      this.d[this.base + u * this.su + v * this.sv + w * this.sw] = 1;
      return;
    }
    if (this.n + 3 > this.xyz.length) this.growList();
    const a = this.xyz, n = this.n;
    a[n] = u; a[n + 1] = v; a[n + 2] = w;
    this.n = n + 3;
    const lo = this.lo, hi = this.hi;
    if (u < lo[0]) lo[0] = u;
    if (u > hi[0]) hi[0] = u;
    if (v < lo[1]) lo[1] = v;
    if (v > hi[1]) hi[1] = v;
    if (w < lo[2]) lo[2] = w;
    if (w > hi[2]) hi[2] = w;
  }

  /** Cells (u, v, w) for w in [w0, w1). */
  run(u: number, v: number, w0: number, w1: number): void {
    if (w1 <= w0) return;
    if (this.direct) {
      if (((u - this.u0) >>> 0) >= this.nu || ((v - this.v0) >>> 0) >= this.nv
        || ((w0 - this.w0) >>> 0) >= this.nw || ((w1 - 1 - this.w0) >>> 0) >= this.nw)
        throw new Error(`sink hint too small: run ${u},${v},${w0}..${w1}`);
      const d = this.d, sw = this.sw;
      let i = this.base + u * this.su + v * this.sv + w0 * sw;
      for (let w = w0; w < w1; w++, i += sw) d[i] = 1;
      return;
    }
    for (let w = w0; w < w1; w++) this.add(u, v, w);
  }

  private growList(): void {
    const next = new Int32Array(Math.max(3 * 4096, this.xyz.length * 2));
    next.set(this.xyz.subarray(0, this.n));
    this.xyz = next;
  }

  /** Actual occupied bounds in local axes, before orientation and anchoring. */
  localBounds(): Bounds | null {
    if (!this.direct) return this.n === 0 ? null : { lo: [...this.lo], hi: [...this.hi] };
    const bounds = this.grid!.tight();
    if (!bounds) return null;
    const lo: [number, number, number] = [0, 0, 0], hi: [number, number, number] = [0, 0, 0];
    for (let a = 0; a < 3; a++) { lo[this.perm[a]] = bounds.lo[a]; hi[this.perm[a]] = bounds.hi[a]; }
    return { lo, hi };
  }

  /** The finished shape in world axes, anchored. Empty grid when nothing was added. */
  finish(): Grid {
    const p = this.perm;
    let g: Grid;
    if (this.direct) {
      g = this.grid!;
    } else {
      if (this.n === 0) return Grid.empty();
      const lo = this.lo, hi = this.hi;
      g = new Grid(lo[p[0]], lo[p[1]], lo[p[2]], hi[p[0]] - lo[p[0]] + 1, hi[p[1]] - lo[p[1]] + 1, hi[p[2]] - lo[p[2]] + 1);
      const { d, sx, sz } = g;
      const a = this.xyz, n = this.n;
      const p0 = p[0], p1 = p[1], p2 = p[2];
      for (let i = 0; i < n; i += 3) {
        const x = a[i + p0], y = a[i + p1], z = a[i + p2];
        d[((y - g.y0) * sz + (z - g.z0)) * sx + (x - g.x0)] = 1;
      }
      this.xyz = new Int32Array(0);
    }
    const tb = g.tight();
    if (!tb) return Grid.empty();
    let dx = 0, dz = 0;
    const dy = -tb.lo[1];
    if (this.orientation === 'UPRIGHT_NS') dz = -Math.floor((tb.lo[2] + tb.hi[2]) / 2);
    else if (this.orientation === 'UPRIGHT_EW') dx = -Math.floor((tb.lo[0] + tb.hi[0]) / 2);
    g.translate(dx, dy, dz);
    return g.cropped();
  }
}
