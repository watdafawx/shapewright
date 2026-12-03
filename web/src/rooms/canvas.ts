// Mutable voxel canvas used while composing rooms. World coordinates in, typed arrays inside.
import type { BlockGrid } from '../gen/types';
import { PaletteBuilder, finalize } from '../tools';

export type V3 = [number, number, number];

export class Canvas {
  readonly origin: V3;
  readonly size: V3;
  readonly voxels: Uint16Array;
  readonly pb: PaletteBuilder;

  constructor(origin: V3, size: V3, from?: BlockGrid) {
    this.origin = [origin[0], origin[1], origin[2]];
    this.size = [size[0], size[1], size[2]];
    this.pb = new PaletteBuilder();
    if (from) {
      // same box, copy voxels through a palette map
      const map = new Uint16Array(from.palette.length);
      for (let i = 1; i < from.palette.length; i++) map[i] = this.pb.intern(from.palette[i]);
      this.voxels = new Uint16Array(from.voxels.length);
      for (let i = 0; i < from.voxels.length; i++) this.voxels[i] = map[from.voxels[i]];
    } else {
      this.voxels = new Uint16Array(size[0] * size[1] * size[2]);
    }
  }

  static fromGrid(grid: BlockGrid): Canvas {
    return new Canvas(grid.origin as V3, grid.size as V3, grid);
  }

  /** palette id of a blockstate (air = 0) */
  id(state: string): number { return this.pb.intern(state); }

  /** voxel index of world x,y,z or -1 when outside the box */
  idx(x: number, y: number, z: number): number {
    x -= this.origin[0]; y -= this.origin[1]; z -= this.origin[2];
    if (x < 0 || y < 0 || z < 0 || x >= this.size[0] || y >= this.size[1] || z >= this.size[2]) return -1;
    return x + this.size[0] * (z + this.size[2] * y);
  }

  set(x: number, y: number, z: number, id: number): void {
    const i = this.idx(x, y, z);
    if (i >= 0) this.voxels[i] = id;
  }

  get(x: number, y: number, z: number): number {
    const i = this.idx(x, y, z);
    return i < 0 ? 0 : this.voxels[i];
  }

  /** inclusive world box, clipped to the canvas */
  fillBox(x0: number, y0: number, z0: number, x1: number, y1: number, z1: number, id: number): void {
    const [ox, oy, oz] = this.origin, [sx, sy, sz] = this.size;
    const ax = Math.max(x0, ox) - ox, bx = Math.min(x1, ox + sx - 1) - ox;
    const ay = Math.max(y0, oy) - oy, by = Math.min(y1, oy + sy - 1) - oy;
    const az = Math.max(z0, oz) - oz, bz = Math.min(z1, oz + sz - 1) - oz;
    for (let y = ay; y <= by; y++) for (let z = az; z <= bz; z++) {
      const row = sx * (z + sz * y);
      this.voxels.fill(id, row + ax, row + bx + 1);
    }
  }

  toGrid(): BlockGrid {
    return finalize(this.origin, this.size, this.pb.list, this.voxels);
  }
}
