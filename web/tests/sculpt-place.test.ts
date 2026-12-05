// cellMaps (gen/index.ts): the exact integer map from the generated cells of a sculpt back to its own cells, through the part's own
// turn and offset, its group's turn about the group pivot and offset, the main shape's turn and the anchor. Every claim is checked
// against generate() cell by cell.

import { describe, expect, it } from 'vitest';
import { cellMaps, defaultParams, generate, normalize } from '../src/gen';
import { Grid } from '../src/gen/grid';
import { SCULPT, decodeSculpt, encodeSculpt } from '../src/gen/sculptCode';
import type { Group, Part, ShapeParams } from '../src/gen/types';

/** an L that no turn maps onto itself, so a wrong map shows */
function lShape(): Grid {
  const g = new Grid(-2, 0, -1, 4, 4, 3);
  for (let x = -2; x < 2; x++) for (let y = 0; y < 2; y++) for (let z = -1; z < 2; z++) g.set(x, y, z, 1);
  for (let x = -2; x < 0; x++) for (let y = 2; y < 4; y++) for (let z = -1; z < 2; z++) g.set(x, y, z, 1);
  g.set(1, 2, 0, 1); // a nub, so even mirror-like turns differ
  return g;
}
export const L_CODE = encodeSculpt(lShape());

const sculpt = (values: Record<string, number> = {}, code = L_CODE): ShapeParams => normalize({ ...defaultParams(SCULPT), sculpt: code, values: { ...defaultParams(SCULPT).values, ...values } });
const partOf = (shape: ShapeParams, extra: Partial<Part> = {}): Part => ({ shape, operation: 'UNITE', x: 0, y: 0, z: 0, block: '', repeat: 1, camo: '', ...extra });

/** the cells a map claims for the sculpt: own cell s -> output cell q = m^T (s - t) */
function mapped(g: Grid, m: number[], t: number[]): Set<string> {
  const out = new Set<string>();
  for (let j = 0; j < g.sy; j++) for (let k = 0; k < g.sz; k++) for (let i = 0; i < g.sx; i++) {
    if (g.d[(j * g.sz + k) * g.sx + i] === 0) continue;
    const s = [g.x0 + i - t[0], g.y0 + j - t[1], g.z0 + k - t[2]];
    // m^T s
    out.add([0, 1, 2].map((a) => m[a] * s[0] + m[3 + a] * s[1] + m[6 + a] * s[2]).join(','));
  }
  return out;
}
function generated(p: ShapeParams, label: number): Set<string> {
  const r = generate(p), out = new Set<string>();
  for (let i = 0; i < r.labels.length; i++) if (r.labels[i] === label) out.add(`${r.cells[i * 3]},${r.cells[i * 3 + 1]},${r.cells[i * 3 + 2]}`);
  return out;
}
function expectExact(p: ShapeParams, label: number, g: Grid): void {
  const maps = cellMaps(p, label);
  expect(maps).not.toBeNull();
  expect(maps).toHaveLength(1);
  const got = mapped(g, maps![0].m, maps![0].t), want = generated(p, label);
  expect([...got].sort()).toEqual([...want].sort());
}

const TURNS = [0, 90, 180, 270];

describe('cellMaps: the main sculpt', () => {
  it('every quarter turn about every axis, every anchor mode with offsets', () => {
    let n = 0;
    for (const rx of [0, 90, 270]) for (const ry of TURNS) for (const rz of [0, 180, 90]) for (const anchor of [0, 1, 2, 3]) {
      const p = sculpt({ rotate_x: rx, rotate_y: ry, rotate_z: rz, anchor, anchor_x: 2, anchor_y: -3, anchor_z: 5 });
      expectExact(p, -1, lShape());
      n++;
    }
    expect(n).toBe(144);
  });

  it('with parts that move the turn pivot and the anchor', () => {
    for (const ry of [0, 90, 180]) for (const anchor of [0, 1, 2, 3]) {
      const p = sculpt({ rotate_y: ry, rotate_x: 90, anchor, anchor_y: 1 });
      p.parts = [partOf(sculpt({}), { x: 11, y: 4, z: -7 })];
      expectExact(normalize(p), -1, lShape());
      expectExact(normalize(p), 0, lShape());
    }
  });
});

describe('cellMaps: a part', () => {
  const build = (shape: ShapeParams, part: Partial<Part> = {}, main: Record<string, number> = {}): ShapeParams => {
    const p = defaultParams('BOX');
    p.size = 2;
    p.values = { ...p.values, ...main };
    p.parts = [partOf(shape, part)];
    return normalize(p);
  };

  it('own turns (all quarter combinations) and offsets, with a turned and anchored main shape', () => {
    for (const rx of [0, 90]) for (const ry of TURNS) for (const rz of [0, 270]) for (const mr of [0, 90, 180]) for (const anchor of [0, 2]) {
      const p = build(sculpt({ rotate_x: rx, rotate_y: ry, rotate_z: rz }), { x: 5, y: 2, z: -4 }, { rotate_y: mr, anchor, anchor_x: -2, anchor_z: 3 });
      expectExact(p, 0, lShape());
    }
  });

  it('a part that moved the main shape\'s bounds shifts the pivot', () => {
    const near = build(sculpt({ rotate_y: 90 }), { x: 2 }, { rotate_y: 90, anchor: 1 });
    const far = build(sculpt({ rotate_y: 90 }), { x: 20 }, { rotate_y: 90, anchor: 1 });
    expectExact(near, 0, lShape());
    expectExact(far, 0, lShape());
    expect(JSON.stringify(cellMaps(near, 0))).not.toBe(JSON.stringify(cellMaps(far, 0)));
  });
});

describe('cellMaps: a part in a group', () => {
  const build = (shape: ShapeParams, part: Partial<Part>, group: Partial<Group>, main: Record<string, number> = {}): ShapeParams => {
    const p = defaultParams('BOX');
    p.size = 2;
    p.values = { ...p.values, ...main };
    const other = partOf(sculpt({}, L_CODE), { x: -6, y: 0, z: 9, group: 'g1' });
    p.parts = [partOf(shape, { ...part, group: 'g1' }), other];
    p.groups = [{ id: 'g1', operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1, ...group }];
    return normalize(p);
  };

  it('translated group', () => {
    expectExact(build(sculpt({}), { x: 5, y: 2, z: -4 }, { x: 10, y: 1, z: 7 }), 0, lShape());
  });

  it('rotated group about every pivot anchor, every axis, with part turns and offsets', () => {
    let n = 0;
    for (const anchor of [0, 1, 2, 3] as const) for (const [rx, ry, rz] of [[0, 90, 0], [0, 180, 0], [0, 270, 0], [90, 0, 0], [0, 0, 270], [90, 90, 0], [180, 0, 90]]) {
      const p = build(sculpt({ rotate_y: 90 }), { x: 5, y: 2, z: -4 }, { x: 10, y: 1, z: 7, rx, ry, rz, pivot: { anchor, x: 1, y: 0, z: -2 } });
      expectExact(p, 0, lShape());
      n++;
    }
    expect(n).toBe(28);
  });

  it('rotated group inside a turned, anchored main shape', () => {
    for (const mr of [90, 180]) for (const anchor of [0, 1, 3]) {
      const p = build(sculpt({}), { x: 5 }, { x: 3, ry: 90, rx: 90 }, { rotate_y: mr, rotate_z: 90, anchor, anchor_x: 1, anchor_y: 2 });
      expectExact(p, 0, lShape());
    }
  });

  it('the second member of the same group maps with the same turn', () => {
    const p = build(sculpt({}), { x: 5 }, { x: 3, ry: 90 });
    expectExact(p, 1, lShape());
  });
});

describe('cellMaps: not a whole-cell map', () => {
  it('a turn that is not a quarter turn gives null', () => {
    const p = defaultParams('BOX');
    p.parts = [partOf(sculpt({ rotate_y: 45 }))];
    expect(cellMaps(normalize(p), 0)).toBeNull();
    const q = defaultParams('BOX');
    q.values.rotate_y = 30;
    q.parts = [partOf(sculpt({}))];
    expect(cellMaps(normalize(q), 0)).toBeNull();
  });

  it('Path sizing gives null', () => {
    const p = sculpt({});
    p.sizing = 'PATH';
    p.path = new Int32Array([10, 0, 0]);
    expect(cellMaps(normalize(p), -1)).toBeNull();
  });

  it('decodes to the same sculpt', () => {
    expect(decodeSculpt(L_CODE).count()).toBe(lShape().count());
  });
});
