// Shared helpers for the tools-*.test.ts files (not a test file itself).
import type { BlockGrid } from '../src/gen/types.js';

export type Cell = string | null;

/** Builds a grid from a function (null / undefined = air). */
export function makeGrid(size: [number, number, number], fn: (x: number, y: number, z: number) => Cell | undefined, origin: [number, number, number] = [0, 0, 0]): BlockGrid {
  const palette = ['minecraft:air'];
  const map = new Map<string, number>();
  const voxels = new Uint16Array(size[0] * size[1] * size[2]);
  let i = 0;
  for (let y = 0; y < size[1]; y++) {
    for (let z = 0; z < size[2]; z++) {
      for (let x = 0; x < size[0]; x++, i++) {
        const s = fn(x, y, z);
        if (!s) continue;
        let idx = map.get(s);
        if (idx === undefined) {
          idx = palette.length;
          palette.push(s);
          map.set(s, idx);
        }
        voxels[i] = idx;
      }
    }
  }
  return { origin, size, palette, voxels };
}

/** Blockstate string at LOCAL x,y,z (air as 'minecraft:air'). */
export function at(g: BlockGrid, x: number, y: number, z: number): string {
  return g.palette[g.voxels[x + g.size[0] * (z + g.size[2] * y)]];
}

/** Every voxel as a state string, in storage order. */
export function states(g: BlockGrid): string[] {
  return Array.from(g.voxels, (v) => g.palette[v]);
}

/** Order-independent grid equality: origin, size and every voxel's state. */
export function sameGrid(a: BlockGrid, b: BlockGrid): boolean {
  if (a.origin.join() !== b.origin.join() || a.size.join() !== b.size.join()) return false;
  const sa = states(a), sb = states(b);
  for (let i = 0; i < sa.length; i++) if (sa[i] !== sb[i]) return false;
  return true;
}

/** Deterministic pseudo random grid. density 0..1. */
export function randomGrid(size: [number, number, number], seed: number, pool: string[], density = 0.6, origin: [number, number, number] = [0, 0, 0]): BlockGrid {
  let s = seed >>> 0;
  const rnd = (): number => {
    s = (Math.imul(s, 1664525) + 1013904223) >>> 0;
    return s / 4294967296;
  };
  return makeGrid(size, () => (rnd() < density ? pool[Math.floor(rnd() * pool.length)] : null), origin);
}

export const POOL = [
  'minecraft:stone',
  'minecraft:oak_stairs[facing=north,half=bottom,shape=straight]',
  'minecraft:oak_stairs[facing=east,half=top,shape=inner_left]',
  'minecraft:oak_log[axis=x]',
  'minecraft:spruce_log[axis=z]',
  'minecraft:oak_fence[east=true,north=false,south=true,west=false]',
  'minecraft:oak_door[facing=west,half=lower,hinge=left,open=false]',
  'minecraft:oak_sign[rotation=3]',
  'minecraft:oak_slab[type=top]',
  'minecraft:rail[shape=south_east]',
];
