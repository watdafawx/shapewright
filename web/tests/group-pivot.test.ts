import { describe, expect, it } from 'vitest';
import { defaultParams, generate, generateWithBoxes, groupBoxes, normalize, partBoxes } from '../src/gen';
import { boundsCenter, groupPivotPoint, groupTurned, pivotMoved, rotateAboutPivot } from '../src/gen/groupPivot';
import { Grid } from '../src/gen/grid';
import { normalizeGroups } from '../src/gen/params';
import { rotationMatrix } from '../src/gen/transform';
import type { Group, Part, ShapeParams } from '../src/gen/types';
import { decodeShape, encodeShape, paramsFromJson, paramsToJson, paramsToShareCode } from '../src/io/presets';
import { webOnlyFeatures, webOnlyWarning } from '../src/io/webOnly';

const cube = (size: number): ShapeParams => ({ ...defaultParams('BOX'), size });
const part = (x: number, y: number, z: number, size: number, group?: string): Part =>
  ({ shape: cube(size), operation: 'UNITE', x, y, z, block: '', repeat: 1, camo: '', ...(group ? { group } : {}) });
const grp = (over: Partial<Group> = {}): Group => ({ id: 'g1', operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1, ...over });

// six single-block markers far out on every axis pin the build's bounds (and so the placement anchor), so the group's
// cells can be compared in absolute coordinates whatever the rotation does to its own extent
const MARKERS = [[-40, 0, 0], [40, 0, 0], [0, -40, 0], [0, 40, 0], [0, 0, -40], [0, 0, 40]];
const GROUP_PART = MARKERS.length;
function scene(g: Partial<Group> | null, size = 3, at = [5, 2, 3]): ShapeParams {
  const parts = [...MARKERS.map((m) => part(m[0], m[1], m[2], 1)), part(at[0], at[1], at[2], size, g ? 'g1' : undefined)];
  return normalize({ ...cube(1), parts, ...(g ? { groups: [grp(g)] } : {}) });
}

/** cells of the group's member (label = its part index) */
function memberCells(p: ShapeParams): number[][] {
  const r = generate(p), out: number[][] = [];
  for (let i = 0, n = 0; i < r.cells.length; i += 3, n++) if (r.labels[n] === GROUP_PART) out.push([r.cells[i], r.cells[i + 1], r.cells[i + 2]]);
  return out;
}
const key = (cs: number[][]): string[] => cs.map((c) => c.join(',')).sort();
const bounds = (cs: number[][]): { lo: number[]; hi: number[] } => ({
  lo: [0, 1, 2].map((a) => Math.min(...cs.map((c) => c[a]))), hi: [0, 1, 2].map((a) => Math.max(...cs.map((c) => c[a]))),
});

/** brute force: every cell c becomes P + R (c - P) */
function bruteRotate(cs: number[][], rx: number, ry: number, rz: number, p: number[]): number[][] {
  const m = rotationMatrix(rx, ry, rz);
  return cs.map((c) => {
    const d = [c[0] - p[0], c[1] - p[1], c[2] - p[2]];
    return [0, 1, 2].map((a) => Math.round(m[a * 3] * d[0] + m[a * 3 + 1] * d[1] + m[a * 3 + 2] * d[2]) + p[a]);
  });
}

describe('groupPivotPoint', () => {
  const b = { lo: [2, 4, -6], hi: [8, 9, 3] };
  it('Center is the whole-block middle of the bounds (same as rotateGrid)', () => {
    expect(groupPivotPoint(b)).toEqual([5, 6, -2]);
    expect(groupPivotPoint(b, { anchor: 0, x: 0, y: 0, z: 0 })).toEqual([5, 6, -2]);
    expect(boundsCenter(b)).toEqual([5, 6, -2]);
  });
  it('Base center keeps the centre x/z and the lowest y', () => { expect(groupPivotPoint(b, { anchor: 1, x: 0, y: 0, z: 0 })).toEqual([5, 4, -2]); });
  it('Min and Max corner', () => {
    expect(groupPivotPoint(b, { anchor: 2, x: 0, y: 0, z: 0 })).toEqual([2, 4, -6]);
    expect(groupPivotPoint(b, { anchor: 3, x: 0, y: 0, z: 0 })).toEqual([8, 9, 3]);
  });
  it('offsets are added to the anchor point', () => {
    expect(groupPivotPoint(b, { anchor: 2, x: 1, y: -2, z: 30 })).toEqual([3, 2, 24]);
    expect(groupPivotPoint(b, { anchor: 3, x: -8, y: 0, z: 0 })).toEqual([0, 9, 3]);
    expect(groupPivotPoint(b, { anchor: 1, x: 0, y: 10, z: 0 })).toEqual([5, 14, -2]);
  });
  it('undefined pivot = default', () => { expect(groupPivotPoint(b, undefined)).toEqual(groupPivotPoint(b, { anchor: 0, x: 0, y: 0, z: 0 })); });
  it('helpers tell default from set', () => {
    expect(pivotMoved(undefined)).toBe(false);
    expect(pivotMoved({ anchor: 0, x: 0, y: 0, z: 0 })).toBe(false);
    expect(pivotMoved({ anchor: 1, x: 0, y: 0, z: 0 })).toBe(true);
    expect(pivotMoved({ anchor: 0, x: 0, y: 1, z: 0 })).toBe(true);
    expect(groupTurned({})).toBe(false);
    expect(groupTurned({ ry: 360 })).toBe(false);
    expect(groupTurned({ rz: 15 })).toBe(true);
  });
});

const solid = (hi: number[]): Grid => { const g = Grid.box([0, 0, 0], hi); g.d.fill(1); return g; };

describe('rotateAboutPivot', () => {
  it('a cube turned 90 degrees about its Min corner lands where the maths says', () => {
    const g = solid([2, 2, 2]);
    const r = rotateAboutPivot(g, 0, 90, 0, [0, 0, 0]).tight()!;
    // Ry(90): x' = z, z' = -x, so the cube swings into -z
    expect(r.lo).toEqual([0, 0, -2]);
    expect(r.hi).toEqual([2, 2, 0]);
  });
  it('is a no-op for no turn or an empty grid', () => {
    const g = solid([1, 1, 1]);
    expect(rotateAboutPivot(g, 0, 0, 0, [5, 5, 5])).toBe(g);
    expect(rotateAboutPivot(g, 360, 0, 0, [5, 5, 5])).toBe(g);
    const e = Grid.empty();
    expect(rotateAboutPivot(e, 0, 90, 0, [0, 0, 0])).toBe(e);
  });
  it('does not keep rotateGrid\'s lowest-layer fix: a base-centre turn about X really swings below the base', () => {
    const g = solid([2, 2, 2]);
    const r = rotateAboutPivot(g, 90, 0, 0, [1, 0, 1]).tight()!;
    expect(r.lo[1]).toBe(-1); // z in 0..2 about z=1 lands on y -1..1
    expect(r.hi[1]).toBe(1);
  });
});

describe('group rotation in the generator (vs brute force)', () => {
  const anchors = [0, 1, 2, 3] as const;
  const turns: [number, number, number][] = [[0, 90, 0], [90, 0, 0], [0, 0, 90], [0, 180, 0], [0, -90, 0], [90, 90, 0], [180, 0, 90]];
  for (const size of [2, 3]) for (const a of anchors) for (const [rx, ry, rz] of turns) {
    it(`box ${size}, anchor ${a}, turn ${rx}/${ry}/${rz}`, () => {
      const pivot = { anchor: a, x: 0, y: 0, z: 0 };
      const before = memberCells(scene({}, size));
      const bb = bounds(before);
      expect(before.length).toBeGreaterThan(8);
      const p = groupPivotPoint(bb, pivot);
      const got = memberCells(scene({ rx, ry, rz, pivot }, size));
      expect(key(got)).toEqual(key(bruteRotate(before, rx, ry, rz, p)));
    });
  }
  it('pivot offsets move the centre of the turn', () => {
    const before = memberCells(scene({}));
    const bb = bounds(before);
    for (const off of [[3, 0, 0], [0, -4, 2], [-7, 5, 9]]) {
      const pivot = { anchor: 2 as const, x: off[0], y: off[1], z: off[2] };
      const p = groupPivotPoint(bb, pivot);
      expect(p).toEqual([bb.lo[0] + off[0], bb.lo[1] + off[1], bb.lo[2] + off[2]]);
      expect(key(memberCells(scene({ ry: 90, pivot }))).join('|')).toBe(key(bruteRotate(before, 0, 90, 0, p)).join('|'));
    }
  });
  it('the group offset comes after the turn', () => {
    const before = memberCells(scene({}));
    const p = groupPivotPoint(bounds(before), { anchor: 2, x: 0, y: 0, z: 0 });
    const moved = bruteRotate(before, 0, 90, 0, p).map((c) => [c[0] + 4, c[1] - 1, c[2] + 2]);
    expect(key(memberCells(scene({ ry: 90, pivot: { anchor: 2, x: 0, y: 0, z: 0 }, x: 4, y: -1, z: 2 })))).toEqual(key(moved));
  });
  it('a member keeps its own label after a rotation (two members, two labels)', () => {
    const parts = [...MARKERS.map((m) => part(m[0], m[1], m[2], 1)), part(5, 0, 0, 3, 'g1'), part(5, 5, 0, 3, 'g1')];
    const p = normalize({ ...cube(1), parts, groups: [grp({ ry: 90, pivot: { anchor: 2, x: 0, y: 0, z: 0 } })] });
    const r = generate(p);
    const count = (l: number): number => { let n = 0; for (let i = 0; i < r.labels.length; i++) if (r.labels[i] === l) n++; return n; };
    expect(count(GROUP_PART)).toBeGreaterThan(20);
    expect(count(GROUP_PART + 1)).toBeGreaterThan(20);
  });
  it('rotation 0 and any pivot leave the cells exactly as without a group turn', () => {
    const plain = generate(scene({}));
    for (const pivot of [{ anchor: 0 as const, x: 0, y: 0, z: 0 }, { anchor: 3 as const, x: 5, y: -2, z: 1 }]) {
      const r = generate(scene({ pivot }));
      expect(Array.from(r.cells)).toEqual(Array.from(plain.cells));
      expect(Array.from(r.labels)).toEqual(Array.from(plain.labels));
    }
  });
  it('Center with a turn about its own centre equals a plain rotateGrid turn (no correction)', () => {
    const before = memberCells(scene({}, 3));
    const p = boundsCenter(bounds(before));
    expect(key(memberCells(scene({ rz: 90 }, 3)))).toEqual(key(bruteRotate(before, 0, 0, 90, p)));
  });
});

describe('groupBoxes follow the rotation', () => {
  it('a quarter turn about the Min corner swings the drawn box with the cells', () => {
    const before = memberCells(scene({}));
    const bb = bounds(before);
    const pivot = { anchor: 2 as const, x: 0, y: 0, z: 0 };
    const p = groupPivotPoint(bb, pivot);
    for (const [rx, ry, rz] of [[0, 90, 0], [90, 0, 0], [0, 0, -90], [90, 90, 0]]) {
      const params = scene({ rx, ry, rz, pivot });
      const box = groupBoxes(params)[0]!;
      const want = bounds(bruteRotate(before, rx, ry, rz, p));
      expect({ lo: box.lo, hi: box.hi }).toEqual(want);
      // and the cells agree with the box
      expect(bounds(memberCells(params))).toEqual(want);
    }
  });
  it('an unturned group keeps the member box; the box carries the pivot cell', () => {
    const params = scene({ pivot: { anchor: 3, x: 1, y: 0, z: 0 } });
    const box = groupBoxes(params)[0]!;
    const bb = bounds(memberCells(params));
    expect({ lo: box.lo, hi: box.hi }).toEqual(bb);
    expect(box.pivot).toEqual([bb.hi[0] + 1, bb.hi[1], bb.hi[2]]);
  });
  it('the group offset moves box and pivot together', () => {
    const a = groupBoxes(scene({ ry: 90 }))[0]!;
    const b = groupBoxes(scene({ ry: 90, x: 3, y: 2, z: -1 }))[0]!;
    expect(b.lo).toEqual([a.lo[0] + 3, a.lo[1] + 2, a.lo[2] - 1]);
    expect(b.pivot).toEqual([a.pivot![0] + 3, a.pivot![1] + 2, a.pivot![2] - 1]);
  });
  it('generateWithBoxes and groupBoxes agree; part boxes are untouched', () => {
    const params = scene({ ry: 90, pivot: { anchor: 2, x: 0, y: 0, z: 0 } });
    expect(generateWithBoxes(params).groupBoxes).toEqual(groupBoxes(params));
    expect(partBoxes(params)).toHaveLength(params.parts.length + 1);
  });
});

describe('normalizeGroups', () => {
  it('drops default fields', () => {
    const [g] = normalizeGroups([grp({ rx: 0, ry: 0, rz: 0, pivot: { anchor: 0, x: 0, y: 0, z: 0 } })]);
    expect(g).not.toHaveProperty('rx');
    expect(g).not.toHaveProperty('ry');
    expect(g).not.toHaveProperty('rz');
    expect(g).not.toHaveProperty('pivot');
  });
  it('clamps rotation to -180..180 and the pivot to its ranges', () => {
    const [g] = normalizeGroups([grp({ rx: 500, ry: -999, rz: 45, pivot: { anchor: 9 as 3, x: 9999, y: -9999, z: 3.6 } })]);
    expect(g.rx).toBe(180);
    expect(g.ry).toBe(-180);
    expect(g.rz).toBe(45);
    expect(g.pivot).toEqual({ anchor: 3, x: 512, y: -512, z: 4 });
  });
  it('junk becomes the default', () => {
    const [g] = normalizeGroups([grp({ rx: NaN, ry: 'x' as unknown as number, pivot: { anchor: -4 as 0, x: NaN, y: 2, z: 0 } })]);
    expect(g).not.toHaveProperty('rx');
    expect(g).not.toHaveProperty('ry');
    expect(g.pivot).toEqual({ anchor: 0, x: 0, y: 2, z: 0 });
  });
  it('a pivot with only the anchor moved is kept', () => {
    expect(normalizeGroups([grp({ pivot: { anchor: 2, x: 0, y: 0, z: 0 } })])[0].pivot).toEqual({ anchor: 2, x: 0, y: 0, z: 0 });
  });
  it('normalize() keeps them through a shape', () => {
    expect(scene({ ry: 90, pivot: { anchor: 1, x: 2, y: 0, z: 0 } }).groups![0]).toMatchObject({ ry: 90, pivot: { anchor: 1, x: 2, y: 0, z: 0 } });
  });
});

describe('presets round trip', () => {
  const p = scene({ rx: 15, ry: -90, rz: 180, pivot: { anchor: 3, x: -4, y: 0, z: 12 } });
  it('encodeShape / decodeShape', () => {
    const json = encodeShape(p) as { groups: Record<string, unknown>[] };
    expect(json.groups[0]).toMatchObject({ rx: 15, ry: -90, rz: 180, pivot: { anchor: 3, x: -4, y: 0, z: 12 } });
    expect(decodeShape(JSON.parse(JSON.stringify(json))).groups).toEqual(p.groups);
  });
  it('design file and share code', () => {
    expect(paramsFromJson(paramsToJson(p)).groups).toEqual(p.groups);
    expect(paramsToShareCode(p).length).toBeGreaterThan(10);
  });
  it('defaults stay out of the file', () => {
    const json = encodeShape(scene({ rx: 0 })) as { groups: Record<string, unknown>[] };
    expect(Object.keys(json.groups[0]).sort()).toEqual(['id', 'operation', 'x', 'y', 'z']);
    const only = encodeShape(scene({ ry: 30 })) as { groups: Record<string, unknown>[] };
    expect(only.groups[0]).toHaveProperty('ry', 30);
    expect(only.groups[0]).not.toHaveProperty('rx');
    expect(only.groups[0]).not.toHaveProperty('pivot');
  });
  it('decode tolerates a file without the fields', () => {
    const old = decodeShape(JSON.parse(JSON.stringify(encodeShape(scene({})))));
    expect(old.groups![0]).not.toHaveProperty('ry');
    expect(old.groups![0]).not.toHaveProperty('pivot');
  });
});

describe('web-only warning', () => {
  it('a plain group says groups only', () => { expect(webOnlyFeatures(scene({}))).toEqual(['groups']); });
  it('a rotated group is listed', () => {
    expect(webOnlyFeatures(scene({ ry: 90 }))).toEqual(['groups', 'group rotation']);
    expect(webOnlyWarning(scene({ rz: -15 }))).toContain('group rotation');
  });
  it('a group pivot is listed', () => {
    expect(webOnlyFeatures(scene({ pivot: { anchor: 1, x: 0, y: 0, z: 0 } }))).toEqual(['groups', 'group pivots']);
    expect(webOnlyFeatures(scene({ ry: 90, pivot: { anchor: 3, x: 1, y: 0, z: 0 } }))).toEqual(['groups', 'group rotation', 'group pivots']);
  });
});
