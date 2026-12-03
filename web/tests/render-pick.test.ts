import { describe, it, expect } from 'vitest';
import { buildMesh } from '../src/render/mesh';
import { raycastVoxels } from '../src/render/pick';

function cube(n: number, ox = 0, oy = 0, oz = 0): Int32Array {
  const a: number[] = [];
  for (let y = 0; y < n; y++) for (let z = 0; z < n; z++) for (let x = 0; x < n; x++) a.push(x + ox, y + oy, z + oz);
  return Int32Array.from(a);
}

describe('raycastVoxels', () => {
  const m = buildMesh(cube(4, 10, 20, 30), null);

  it('hits the +X face from outside and reports the normal', () => {
    const h = raycastVoxels(m, 50, 21.5, 31.5, -1, 0, 0)!;
    expect(h).not.toBeNull();
    expect([h.x, h.y, h.z]).toEqual([13, 21, 31]);
    expect([h.nx, h.ny, h.nz]).toEqual([1, 0, 0]);
    expect(h.t).toBeCloseTo(50 - 14);
  });

  it('hits the top from above and from a diagonal', () => {
    const h = raycastVoxels(m, 11.5, 40, 31.5, 0, -1, 0)!;
    expect([h.x, h.y, h.z]).toEqual([11, 23, 31]);
    expect([h.nx, h.ny, h.nz]).toEqual([0, 1, 0]);
    const d = raycastVoxels(m, 0, 30, 20, 1, -0.5, 1)!;
    expect(d).not.toBeNull();
  });

  it('misses outside the box', () => {
    expect(raycastVoxels(m, 50, 50, 50, -1, 0, 0)).toBeNull();
    expect(raycastVoxels(m, 50, 21.5, 31.5, 1, 0, 0)).toBeNull();
  });

  it('starting inside a hollow shape hits the inner wall', () => {
    const shell = cube(5).filter(() => true);
    const cells: number[] = [];
    for (let i = 0; i < shell.length; i += 3) {
      const x = shell[i], y = shell[i + 1], z = shell[i + 2];
      if (x === 0 || y === 0 || z === 0 || x === 4 || y === 4 || z === 4) cells.push(x, y, z);
    }
    const s = buildMesh(Int32Array.from(cells), null);
    const h = raycastVoxels(s, 2.5, 2.5, 2.5, 1, 0, 0)!;
    expect([h.x, h.y, h.z]).toEqual([4, 2, 2]);
    expect(h.nx).toBe(-1); // inner wall faces the viewer
  });

  it('respects the slice range', () => {
    const h = raycastVoxels(m, 11.5, 40, 31.5, 0, -1, 0, { min: [-1e9, -1e9, -1e9], max: [1e9, 21, 1e9] })!;
    expect(h.y).toBe(21);
  });

  it('works for rays parallel to an axis inside the slab and with negative coordinates', () => {
    const neg = buildMesh(cube(3, -5, -5, -5), null);
    const h = raycastVoxels(neg, -3.5, -3.5, 10, 0, 0, -1)!;
    expect([h.x, h.y, h.z]).toEqual([-4, -4, -3]);
    expect(h.nz).toBe(1);
  });

  it('agrees with brute force on random rays', () => {
    const cells = Int32Array.from([0, 0, 0, 1, 0, 0, 2, 1, 0, 3, 3, 3, 3, 2, 3, 1, 3, 2]);
    const mm = buildMesh(cells, null);
    const set = new Set<string>();
    for (let i = 0; i < cells.length; i += 3) set.add(`${cells[i]},${cells[i + 1]},${cells[i + 2]}`);
    let seed = 12345;
    const rnd = () => { seed = (seed * 1664525 + 1013904223) >>> 0; return seed / 4294967296; };
    for (let n = 0; n < 500; n++) {
      const o = [rnd() * 10 - 3, rnd() * 10 - 3, rnd() * 10 - 3];
      const d = [rnd() - 0.5, rnd() - 0.5, rnd() - 0.5];
      const hit = raycastVoxels(mm, o[0], o[1], o[2], d[0], d[1], d[2]);
      // brute force: fine marching
      let ref: string | null = null;
      const len = Math.hypot(d[0], d[1], d[2]);
      for (let t = 0; t < 30 && !ref; t += 0.002) {
        const k = `${Math.floor(o[0] + d[0] / len * t)},${Math.floor(o[1] + d[1] / len * t)},${Math.floor(o[2] + d[2] / len * t)}`;
        if (set.has(k)) ref = k;
      }
      expect(hit ? `${hit.x},${hit.y},${hit.z}` : null).toBe(ref);
    }
  });
});
