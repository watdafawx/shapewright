import { describe, expect, it } from 'vitest';
import { CELL_MAIN, Grid } from '../src/gen/grid';
import { allFaces, dominantDir, type Faces } from '../src/gen/sculpt';
import { FALLOFF_KINDS, autoScaleAxes, buildField, cleanFalloff, falloffWeight, moveFacesSoft, normalOffset, scaleFaces } from '../src/gen/sculptProportional';

function box(lo: number[], hi: number[]): Grid {
  const g = Grid.box(lo, hi);
  g.d.fill(CELL_MAIN);
  return g;
}

/** a hollow tube round the y axis: outer radius r, one block thick wall, y 0..h-1 */
function tube(r: number, h: number): Grid {
  const g = Grid.box([-r, 0, -r], [r, h - 1, r]);
  for (let y = 0; y < h; y++) for (let x = -r; x <= r; x++) for (let z = -r; z <= r; z++) {
    const d2 = x * x + z * z;
    if (d2 <= r * r + r && d2 > (r - 1) * (r - 1) + (r - 1)) g.set(x, y, z, CELL_MAIN);
  }
  return g;
}

/** the faces of the tube's outer wall at height y */
function ring(g: Grid, y: number): Faces {
  const all = allFaces(g), out: number[] = [];
  for (let i = 0; i < all.length; i += 4) {
    const [x, cy, z, d] = [all[i], all[i + 1], all[i + 2], all[i + 3]];
    if (cy !== y || d >> 1 === 1) continue;
    const dot = d === 0 ? x : d === 1 ? -x : d === 4 ? z : -z;
    if (dot > 0) out.push(x, cy, z, d);
  }
  return Int32Array.from(out);
}

const cellsOf = (g: Grid): Set<string> => {
  const s = new Set<string>();
  const l = g.toList();
  for (let i = 0; i < l.length; i += 3) s.add(`${l[i]},${l[i + 1]},${l[i + 2]}`);
  return s;
};
/** widest horizontal reach of the cells in one row */
function reach(g: Grid, y: number): number {
  let m = 0;
  const l = g.toList();
  for (let i = 0; i < l.length; i += 3) if (l[i + 1] === y) m = Math.max(m, Math.hypot(l[i], l[i + 2]));
  return m;
}
const rows = (g: Grid, from: number, to: number): string[] => [...cellsOf(g)].filter((k) => { const y = Number(k.split(',')[1]); return y >= from && y <= to; }).sort();
/** number of 26-connected pieces */
function pieces(g: Grid): number {
  const left = cellsOf(g);
  let n = 0;
  while (left.size) {
    n++;
    const first = left.values().next().value as string;
    left.delete(first);
    const stack = [first];
    while (stack.length) {
      const [x, y, z] = stack.pop()!.split(',').map(Number);
      for (let dx = -1; dx <= 1; dx++) for (let dy = -1; dy <= 1; dy++) for (let dz = -1; dz <= 1; dz++) {
        const k = `${x + dx},${y + dy},${z + dz}`;
        if (left.delete(k)) stack.push(k);
      }
    }
  }
  return n;
}
/** top y of the column x,z (-1 when empty) */
function top(g: Grid, x: number, z: number): number {
  const b = g.tight()!;
  for (let y = b.hi[1]; y >= b.lo[1]; y--) if (g.get(x, y, z) !== 0) return y;
  return -1;
}

describe('falloff weights', () => {
  it('are 1 at the selection, 0 at the radius and fall in between for every kind', () => {
    for (const kind of FALLOFF_KINDS) {
      expect(falloffWeight(kind, 0)).toBe(1);
      expect(falloffWeight(kind, 1)).toBe(0);
      expect(falloffWeight(kind, 2)).toBe(0);
      let last = 1;
      for (let i = 1; i <= 9; i++) {
        const w = falloffWeight(kind, i / 10);
        expect(w).toBeGreaterThan(0);
        expect(w).toBeLessThanOrEqual(last + 1e-9);
        last = w;
      }
    }
    expect(falloffWeight('smooth', 0.5)).toBeCloseTo(0.5);
    expect(falloffWeight('linear', 0.25)).toBeCloseTo(0.75);
    expect(falloffWeight('sharp', 0.5)).toBeLessThan(falloffWeight('linear', 0.5));
    expect(falloffWeight('sphere', 0.5)).toBeGreaterThan(falloffWeight('linear', 0.5));
    expect(falloffWeight('constant', 0.9)).toBe(1);
  });
  it('cleanFalloff repairs bad input', () => {
    expect(cleanFalloff({ kind: 'nope' as never, radius: NaN })).toEqual({ kind: 'smooth', radius: 0 });
    expect(cleanFalloff({ kind: 'linear', radius: 1e9 }).radius).toBe(64);
    expect(cleanFalloff({ radius: -3 }).radius).toBe(0);
  });
});

describe('weight field', () => {
  it('is 1 on the selection and decays with the straight-line distance', () => {
    const g = box([0, 0, 0], [10, 0, 10]);
    const f = buildField(g, Int32Array.of(5, 0, 5, 2), { kind: 'linear', radius: 4 })!;
    const w = (x: number, z: number): number => f.w[(0 * f.size[2] + (z - f.lo[2])) * f.size[0] + (x - f.lo[0])];
    expect(w(5, 5)).toBe(1);
    expect(w(6, 5)).toBeCloseTo(0.75, 5);
    expect(w(5, 7)).toBeCloseTo(0.5, 5);
    expect(w(5, 9)).toBe(0);
    expect(w(6, 6)).toBeCloseTo(1 - Math.SQRT2 / 4, 5);
    expect(f.center).toEqual([5, 0, 5]);
  });
  it('is null for no selection', () => {
    expect(buildField(box([0, 0, 0], [2, 2, 2]), new Int32Array(0), { radius: 2 })).toBeNull();
    expect(buildField(Grid.empty(), Int32Array.of(0, 0, 0, 2), { radius: 2 })).toBeNull();
    expect(buildField(box([0, 0, 0], [2, 2, 2]), Int32Array.of(50, 50, 50, 2), { radius: 2 })).toBeNull();
  });
});

describe('scaleFaces', () => {
  const g = tube(6, 13);
  const loop = ring(g, 6);

  it('grows a ring and its neighbours follow, falling off to nothing at the radius', () => {
    expect(loop.length).toBeGreaterThan(0);
    const r = scaleFaces(g, loop, 1.5, { axes: [true, false, true], falloff: { kind: 'smooth', radius: 4 } })!;
    expect(r).not.toBeNull();
    const before = reach(g, 6), mid = reach(r.grid, 6);
    expect(mid).toBeGreaterThan(before * 1.3);
    const near = reach(r.grid, 5), nearer = reach(r.grid, 4);
    expect(near).toBeGreaterThan(reach(g, 5) + 0.5);
    expect(near).toBeLessThan(mid);
    expect(nearer).toBeGreaterThan(reach(g, 4) - 1e-9);
    expect(nearer).toBeLessThan(near + 1e-9);
    // beyond the radius nothing changed
    expect(rows(r.grid, 0, 2)).toEqual(rows(g, 0, 2));
    expect(rows(r.grid, 10, 12)).toEqual(rows(g, 10, 12));
    // the wall stays whole and the selection went with the ring
    expect(pieces(r.grid)).toBe(1);
    expect(r.faces.length).toBeGreaterThan(0);
    for (let i = 0; i < r.faces.length; i += 4) expect(r.faces[i + 1]).toBe(6);
  });

  it('shrinks a ring and pulls the neighbours in', () => {
    const r = scaleFaces(g, loop, 0.5, { axes: [true, false, true], falloff: { kind: 'smooth', radius: 4 } })!;
    expect(reach(r.grid, 6)).toBeLessThan(reach(g, 6) * 0.7);
    expect(reach(r.grid, 5)).toBeLessThan(reach(g, 5));
    expect(reach(r.grid, 5)).toBeGreaterThan(reach(r.grid, 6) - 1e-9);
    expect(rows(r.grid, 0, 2)).toEqual(rows(g, 0, 2));
    expect(pieces(r.grid)).toBe(1);
  });

  it('with falloff 0 only the selection (and the bridge to its neighbours) moves', () => {
    const r = scaleFaces(g, loop, 1.5, { axes: [true, false, true], falloff: { radius: 0 } })!;
    expect(r).not.toBeNull();
    expect(reach(r.grid, 6)).toBeGreaterThan(reach(g, 6) * 1.3);
    expect(rows(r.grid, 0, 4)).toEqual(rows(g, 0, 4));
    expect(rows(r.grid, 8, 12)).toEqual(rows(g, 8, 12));
    expect(pieces(r.grid)).toBe(1);
  });

  it('a field built once gives the same result', () => {
    const opt = { axes: [true, false, true] as const, falloff: { kind: 'smooth' as const, radius: 3 } };
    const a = scaleFaces(g, loop, 1.4, opt)!;
    const b = scaleFaces(g, loop, 1.4, { ...opt, field: buildField(g, loop, opt.falloff) })!;
    expect(cellsOf(b.grid)).toEqual(cellsOf(a.grid));
  });

  it('scales a whole block about its centre, per axis when asked', () => {
    const b = box([0, 0, 0], [3, 3, 3]);
    const r = scaleFaces(b, allFaces(b), 2)!;
    expect(r.grid.count()).toBe(512);
    expect(r.grid.tight()).toEqual({ lo: [-2, -2, -2], hi: [5, 5, 5] });
    const x = scaleFaces(b, allFaces(b), 2, { axes: [true, false, false] })!;
    expect(x.grid.tight()).toEqual({ lo: [-2, 0, 0], hi: [5, 3, 3] });
    const v = scaleFaces(b, allFaces(b), [2, 1, 1])!;
    expect(cellsOf(v.grid)).toEqual(cellsOf(x.grid));
  });

  it('soft-scales a flat patch: the surface bulges instead of leaving a step', () => {
    const b = box([0, 0, 0], [15, 5, 15]);
    const patch: number[] = [];
    for (let x = 6; x <= 9; x++) for (let z = 6; z <= 9; z++) patch.push(x, 5, z, 2);
    const r = scaleFaces(b, Int32Array.from(patch), 2, { falloff: { kind: 'smooth', radius: 4 } })!;
    expect(r).not.toBeNull();
    expect(pieces(r.grid)).toBe(1);
    // the patch spreads out in its plane (auto axes would lock y; here y was free, the column heights stay close)
    expect(r.grid.count()).toBeGreaterThan(0);
    expect(r.faces.length).toBeGreaterThanOrEqual(16);
  });

  it('is null for no-ops, empty selections, nonsense and growth beyond the limit', () => {
    expect(scaleFaces(g, loop, 1)).toBeNull();
    expect(scaleFaces(g, new Int32Array(0), 2)).toBeNull();
    expect(scaleFaces(g, loop, NaN)).toBeNull();
    expect(scaleFaces(g, loop, 2, { axes: [false, false, false] })).toBeNull();
    expect(scaleFaces(g, Int32Array.of(99, 99, 99, 0), 2)).toBeNull();
    expect(scaleFaces(Grid.empty(), loop, 2)).toBeNull();
    const wide = box([0, 0, 0], [99, 3, 3]);
    expect(scaleFaces(wide, allFaces(wide), 4)).toBeNull(); // 400 blocks wide
    const fits = scaleFaces(wide, allFaces(wide), 2, { axes: [true, false, false] })!;
    expect(fits.grid.tight()!.hi[0] - fits.grid.tight()!.lo[0] + 1).toBeLessThanOrEqual(256);
    expect(fits.grid.tight()!.hi[0] - fits.grid.tight()!.lo[0] + 1).toBeGreaterThanOrEqual(198);
  });

  it('does not change the grid it was given', () => {
    const before = cellsOf(g);
    scaleFaces(g, loop, 1.5, { falloff: { radius: 3 } });
    expect(cellsOf(g)).toEqual(before);
  });
});

describe('moveFacesSoft', () => {
  const slab = box([0, 0, 0], [11, 7, 11]);
  const region: number[] = [];
  for (let x = 4; x <= 7; x++) for (let z = 4; z <= 7; z++) region.push(x, 7, z, 2);
  const faces = Int32Array.from(region);

  it('raises the region and the surface around it falls off smoothly', () => {
    const r = moveFacesSoft(slab, faces, normalOffset(dominantDir(faces), 3), { kind: 'smooth', radius: 3 })!;
    expect(top(r.grid, 5, 5)).toBe(10);
    const side = top(r.grid, 3, 5), side2 = top(r.grid, 2, 5);
    expect(side).toBeGreaterThan(7);
    expect(side).toBeLessThan(10);
    expect(side2).toBeLessThanOrEqual(side);
    expect(top(r.grid, 0, 5)).toBe(7); // beyond the radius
    expect(top(r.grid, 11, 11)).toBe(7);
    expect(pieces(r.grid)).toBe(1);
    for (let i = 0; i < r.faces.length; i += 4) expect(r.faces[i + 1]).toBe(10);
    expect(r.faces.length / 4).toBe(16);
  });

  it('pushes the region in and dents the surface around it', () => {
    const r = moveFacesSoft(slab, faces, [0, -3, 0], { kind: 'smooth', radius: 3 })!;
    expect(top(r.grid, 5, 5)).toBe(4);
    const side = top(r.grid, 3, 5);
    expect(side).toBeGreaterThan(4);
    expect(side).toBeLessThan(7);
    expect(top(r.grid, 0, 5)).toBe(7);
    expect(r.grid.count()).toBeLessThan(slab.count());
    expect(pieces(r.grid)).toBe(1);
  });

  it('with falloff 0 only the selection moves', () => {
    const r = moveFacesSoft(slab, faces, [0, 3, 0], { radius: 0 })!;
    expect(top(r.grid, 5, 5)).toBe(10);
    expect(top(r.grid, 2, 5)).toBe(7);
    expect(top(r.grid, 9, 5)).toBe(7);
    expect(pieces(r.grid)).toBe(1);
    // the selection is bridged to its neighbours (one column of slope), everything further out is untouched
    for (let x = 0; x < 12; x++) for (let z = 0; z < 12; z++) {
      const far = x <= 2 || x >= 9 || z <= 2 || z >= 9;
      if (far) { expect(top(r.grid, x, z)).toBe(7); for (let y = 0; y < 8; y++) expect(r.grid.get(x, y, z)).toBe(1); }
    }
  });

  it('moves sideways too and keeps the selection on the moved cells', () => {
    const r = moveFacesSoft(slab, faces, [2, 0, 0], { kind: 'linear', radius: 2 })!;
    expect(r).not.toBeNull();
    const xs = new Set<number>();
    for (let i = 0; i < r.faces.length; i += 4) xs.add(r.faces[i]);
    expect(Math.min(...xs)).toBeGreaterThanOrEqual(6);
  });

  it('is null for a zero offset, nonsense, an empty selection or leaving the limit', () => {
    expect(moveFacesSoft(slab, faces, [0, 0, 0], { radius: 3 })).toBeNull();
    expect(moveFacesSoft(slab, faces, [NaN, NaN, NaN], { radius: 3 })).toBeNull();
    expect(moveFacesSoft(slab, new Int32Array(0), [0, 1, 0], { radius: 3 })).toBeNull();
    expect(moveFacesSoft(slab, Int32Array.of(-40, -40, -40, 2), [0, 1, 0], { radius: 3 })).toBeNull();
    const tall = box([0, 0, 0], [3, 250, 3]);
    const topFaces: number[] = [];
    for (let x = 0; x <= 3; x++) for (let z = 0; z <= 3; z++) topFaces.push(x, 250, z, 2);
    expect(moveFacesSoft(tall, Int32Array.from(topFaces), [0, 20, 0], { radius: 0 })).toBeNull();
  });
});

describe('helpers', () => {
  it('autoScaleAxes leaves out the axis a selection is one block thick along', () => {
    const g = tube(6, 13);
    expect(autoScaleAxes(ring(g, 6))).toEqual([true, false, true]);
    expect(autoScaleAxes(Int32Array.of(1, 2, 3, 0))).toEqual([true, true, true]);
    expect(autoScaleAxes(new Int32Array(0))).toEqual([true, true, true]);
    const b = box([0, 0, 0], [3, 3, 3]);
    expect(autoScaleAxes(allFaces(b))).toEqual([true, true, true]);
    expect(autoScaleAxes(Int32Array.of(4, 0, 0, 0, 4, 1, 0, 0, 4, 0, 1, 0))).toEqual([false, true, true]);
  });
  it('normalOffset follows the direction index', () => {
    expect(normalOffset(0, 2)).toEqual([2, 0, 0]);
    expect(normalOffset(3, 2)).toEqual([0, -2, 0]);
    expect(normalOffset(99, 2)).toEqual([0, 0, 0]);
  });
});

describe('performance', () => {
  it('a soft scale of a big sculpt stays interactive', () => {
    const b = box([0, 0, 0], [95, 95, 95]);
    const patch: number[] = [];
    for (let x = 40; x < 56; x++) for (let z = 40; z < 56; z++) patch.push(x, 95, z, 2);
    const t = Date.now();
    const r = scaleFaces(b, Int32Array.from(patch), 1.6, { axes: [true, false, true], falloff: { kind: 'smooth', radius: 10 } });
    expect(r).not.toBeNull();
    expect(Date.now() - t).toBeLessThan(8000);
  });
});
