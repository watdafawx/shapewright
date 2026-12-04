import { describe, expect, it } from 'vitest';
import { defaultParams, generate, partBoxes } from '../src/gen';
import { Grid } from '../src/gen/grid';
import { rotateGrid } from '../src/gen/transform';
import type { Part } from '../src/gen/types';

const part = (type: string, size: number, x: number, y: number, z: number): Part => ({
  shape: { ...defaultParams(type), size }, operation: 'UNITE', x, y, z, block: '', repeat: 1, camo: '',
});

describe('partBoxes', () => {
  it('matches the cells the part contributes', () => {
    const p = defaultParams('CYLINDER');
    p.size = 4;
    p.parts = [part('BOX', 2, 30, 0, 0)];
    const boxes = partBoxes(p);
    expect(boxes).toHaveLength(2); // the part, then the main shape
    const res = generate(p);
    let lo = [1e9, 1e9, 1e9], hi = [-1e9, -1e9, -1e9];
    for (let i = 0; i < res.labels.length; i++) {
      if (res.labels[i] !== 0) continue;
      for (let a = 0; a < 3; a++) { lo[a] = Math.min(lo[a], res.cells[i * 3 + a]); hi[a] = Math.max(hi[a], res.cells[i * 3 + a]); }
    }
    expect(boxes[0]).toEqual({ lo, hi });
  });
  it('follows the offset one block at a time', () => {
    const p = defaultParams('CYLINDER');
    p.parts = [part('BOX', 2, 0, 0, 0)];
    const a = partBoxes(p)[0]!;
    p.parts[0].x += 3;
    const b = partBoxes(p)[0]!;
    expect(b.lo[0] - a.lo[0]).toBe(3);
    expect(b.hi[0] - a.hi[0]).toBe(3);
  });
});

describe('rotate sign', () => {
  it('a positive rotate_y turns +z toward +x (right-handed about y)', () => {
    const g = Grid.box([-5, 0, -5], [5, 0, 5]);
    g.d.fill(0);
    g.set(0, 0, 0, 1);
    g.set(0, 0, 3, 1);
    g.set(0, 0, 2, 1); // marks the +z end
    const r = rotateGrid(g, 0, 90, 0);
    const xs: number[] = [];
    for (let x = -6; x <= 6; x++) if (r.get(x, 0, 1) !== 0) xs.push(x);
    console.log('rotate_y 90 voxels at x =', xs.join(','));
    // +z end (two voxels) must land on the +x side for a right-handed turn
    expect(xs[xs.length - 1] - xs[xs.length - 2]).toBe(1);
  });
});

describe('rotate sign, other axes', () => {
  const line = (axis: 0 | 1 | 2): Grid => {
    const g = Grid.box([-5, -5, -5], [5, 5, 5]);
    g.d.fill(0);
    const at = (t: number): void => { const v = [0, 0, 0]; v[axis] = t; g.set(v[0], v[1], v[2], 1); };
    at(0); at(2); at(3); // thick end at +axis
    return g;
  };
  const ends = (g: Grid, along: 0 | 1 | 2): number[] => {
    const out: number[] = [];
    for (let t = -6; t <= 6; t++) { const v = [0, 0, 0]; v[along] = t; if (g.get(v[0], v[1], v[2]) !== 0) out.push(t); }
    return out;
  };
  it('rotate_x turns +y toward +z', () => {
    const r = rotateGrid(line(1), 90, 0, 0);
    const z = ends(r, 2);
    expect(z[z.length - 1] - z[z.length - 2]).toBe(1);
  });
  it('rotate_z turns +x toward +y', () => {
    const r = rotateGrid(line(0), 0, 0, 90);
    const y: number[] = [];
    for (let t = -6; t <= 6; t++) for (let x = -6; x <= 6; x++) if (r.get(x, t, 0) !== 0) { y.push(t); break; }
    expect(y[y.length - 1] - y[y.length - 2]).toBe(1);
  });
});

describe('partBoxes main entry', () => {
  it('puts the main shape box last', () => {
    const p = defaultParams('SPHERE');
    p.size = 6;
    const boxes = partBoxes(p);
    expect(boxes).toHaveLength(1);
    const b = boxes[0]!;
    expect(b.hi[0] - b.lo[0] + 1).toBe(13);
  });
});

describe('partBoxes in generated space', () => {
  const cellsOf = (p: ReturnType<typeof defaultParams>, label: number): { lo: number[]; hi: number[] } => {
    const res = generate(p);
    const lo = [1e9, 1e9, 1e9], hi = [-1e9, -1e9, -1e9];
    for (let i = 0; i < res.labels.length; i++) {
      if (res.labels[i] !== label) continue;
      for (let a = 0; a < 3; a++) { lo[a] = Math.min(lo[a], res.cells[i * 3 + a]); hi[a] = Math.max(hi[a], res.cells[i * 3 + a]); }
    }
    return { lo, hi };
  };
  it('follows a quarter turn of the main shape', () => {
    const p = defaultParams('CYLINDER');
    p.size = 4;
    p.values.rotate_y = 90;
    p.parts = [part('BOX', 2, 12, 0, 3)];
    const boxes = partBoxes(p);
    expect(boxes[0]).toEqual(cellsOf(p, 0));
  });
  it('follows a turn about x together with a centre anchor', () => {
    const p = defaultParams('CYLINDER');
    p.size = 4;
    p.values.rotate_x = 90;
    p.values.anchor = 1;
    p.parts = [part('BOX', 2, 0, 9, 4)];
    const boxes = partBoxes(p);
    expect(boxes[0]).toEqual(cellsOf(p, 0));
  });
  it('moves the main box with the anchor', () => {
    const p = defaultParams('BOX');
    p.size = 3;
    p.values.anchor = 1;
    p.values.anchor_x = 5;
    p.parts = [part('BOX', 2, 10, 0, 0)];
    const boxes = partBoxes(p);
    expect(boxes[1]).toEqual(cellsOf(p, -1));
  });
});
