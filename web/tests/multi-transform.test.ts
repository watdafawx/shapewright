import { beforeEach, describe, expect, it } from 'vitest';
import { defaultParams, groupBoxes, partBoxes } from '../src/gen';
import { MAX_MODS, defaultMod } from '../src/gen/mods';
import { cubeSculpt } from '../src/gen/sculptCode';
import { rotationMatrix } from '../src/gen/transform';
import type { Group, Part, ShapeParams } from '../src/gen/types';
import { MAIN_SEL, type Box } from '../src/ui/gizmoLogic';
import { groupSel } from '../src/ui/groupSel';
import {
  addCorrections, axisRotation, boxCorrections, eulerFromMatrix, middleCell, multiScaleBlock, multiStart, pivotPoint, rotateMulti, scaleMulti,
  wrapDegrees, type MultiStart, type Targets,
} from '../src/ui/multiTransform';
import { boxDims, currentFactors } from '../src/ui/scaleLogic';
import { Store, defaultProject } from '../src/ui/store';

const mem = new Map<string, string>();
(globalThis as unknown as { localStorage: Storage }).localStorage = {
  getItem: (k: string) => mem.get(k) ?? null, setItem: (k: string, v: string) => { mem.set(k, String(v)); }, removeItem: (k: string) => { mem.delete(k); },
  clear: () => mem.clear(), key: () => null, get length() { return mem.size; },
} as Storage;
beforeEach(() => mem.clear());

const box = (type: string, size: number, x: number, y = 0, z = 0, extra: Partial<Part> = {}): Part => ({
  shape: { ...defaultParams(type), size }, operation: 'UNITE', x, y, z, block: '', repeat: 1, camo: '', ...extra,
});
const sculptPart = (x: number, y = 0, z = 0, extra: Partial<Part> = {}): Part => ({ ...box('BOX', 1, x, y, z, extra), shape: { ...defaultParams('SCULPT'), sculpt: cubeSculpt(6) } });
const grp = (id: string, extra: Partial<Group> = {}): Group => ({ id, operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1, ...extra });
const main = (): ShapeParams => { const p = defaultParams('BOX'); p.size = 1; return p; };

/** the boxes of the build as the app asks the worker for them */
function boxOfFor(p: ShapeParams): (id: number) => Box | null {
  const parts = partBoxes(p), groups = groupBoxes(p);
  return (id) => (id <= -100 ? groups[-100 - id] : id >= 0 ? parts[id] : null) ?? null;
}
const centre = (b: Box): number[] => [0, 1, 2].map((a) => (b!.lo[a] + b!.hi[a] + 1) / 2);

/** run a write on a fresh draft with the running corrections, then ask the boxes, then correct; returns the settled draft */
function run(start: ShapeParams, ids: number[], step: (draft: ShapeParams, ms: MultiStart, extra: Map<number, [number, number, number]>) => { targets: Targets }): { draft: ShapeParams; targets: Targets; ms: MultiStart } {
  const ms = multiStart(start, ids, boxOfFor(start))!;
  const extra = new Map<number, [number, number, number]>();
  let draft = structuredClone(start), targets: Targets = new Map();
  for (let i = 0; i < 4; i++) {
    draft = structuredClone(start);
    targets = step(draft, ms, extra).targets;
    const fix = boxCorrections(targets, (id) => boxOfFor(draft)(id) as Box, [draft.values.rotate_x ?? 0, draft.values.rotate_y ?? 0, draft.values.rotate_z ?? 0]);
    if (!fix.size) break;
    addCorrections(extra, fix);
  }
  return { draft, targets, ms };
}

describe('angle helpers', () => {
  it('wrapDegrees wraps to -180..180 and never gives -0', () => {
    expect(wrapDegrees(190)).toBe(-170);
    expect(wrapDegrees(-190)).toBe(170);
    expect(wrapDegrees(180)).toBe(-180);
    expect(Object.is(wrapDegrees(360), 0)).toBe(true);
  });
  it('eulerFromMatrix round-trips rotationMatrix', () => {
    for (const [x, y, z] of [[0, 0, 0], [90, 0, 0], [0, 90, 0], [0, 0, -45], [30, 45, 60], [-120, 15, 150], [90, 90, 0], [0, -90, 30]]) {
      const m = rotationMatrix(x, y, z);
      const e = eulerFromMatrix(m);
      const back = rotationMatrix(e[0], e[1], e[2]);
      m.forEach((v, i) => expect(back[i]).toBeCloseTo(v, 6));
    }
  });
  it('quarter turns come out as exact angles', () => {
    expect(eulerFromMatrix(rotationMatrix(0, 90, 0))).toEqual([0, 90, 0]);
    expect(eulerFromMatrix(axisRotation(2, -90))).toEqual([0, 0, -90]);
  });
  it('middleCell is the generator centre', () => {
    expect(middleCell({ lo: [0, 0, 0], hi: [4, 4, 4] })).toEqual([2, 2, 2]);
    expect(middleCell({ lo: [-4, 0, -4], hi: [4, 8, 4] })).toEqual([0, 4, 0]);
    expect(middleCell({ lo: [0, 0, 0], hi: [3, 3, 3] })).toEqual([1, 1, 1]);
  });
});

describe('multiStart', () => {
  it('drops the main shape and parts whose group is selected; null with nothing movable or a missing box', () => {
    const p = main();
    p.parts = [box('BOX', 2, 10, 0, 0), box('BOX', 2, -10, 0, 0, { group: 'a' }), box('BOX', 2, 0, 0, 10)];
    p.groups = [grp('a')];
    const ms = multiStart(p, [MAIN_SEL, 0, 1, groupSel(0)], boxOfFor(p))!;
    expect(ms.items.map((i) => i.id).sort()).toEqual([-100, 0]);
    expect(multiStart(p, [MAIN_SEL], boxOfFor(p))).toBeNull();
    expect(multiStart(p, [0, 2], () => null)).toBeNull();
  });
  it('the pivot is the middle cell of the joint box', () => {
    const p = main();
    p.parts = [box('BOX', 2, -10, 0, 0), box('BOX', 2, 10, 0, 0)];
    const ms = multiStart(p, [0, 1], boxOfFor(p))!;
    const bs = partBoxes(p);
    const lo = [Math.min(bs[0]!.lo[0], bs[1]!.lo[0]), Math.min(bs[0]!.lo[1], bs[1]!.lo[1]), Math.min(bs[0]!.lo[2], bs[1]!.lo[2])];
    const hi = [Math.max(bs[0]!.hi[0], bs[1]!.hi[0]), Math.max(bs[0]!.hi[1], bs[1]!.hi[1]), Math.max(bs[0]!.hi[2], bs[1]!.hi[2])];
    expect(ms.pivot).toEqual(middleCell({ lo, hi }));
    expect(pivotPoint(ms)).toEqual(ms.pivot.map((v) => v + 0.5));
  });
});

describe('rotate about the shared pivot', () => {
  const two = (): ShapeParams => { const p = main(); p.parts = [box('BOX', 2, -10, 0, 0), box('BOX', 2, 10, 0, 0)]; return p; };

  it('180 about y swaps the two sides and turns each by 180', () => {
    const start = two();
    const before = [centre(partBoxes(start)[0]!), centre(partBoxes(start)[1]!)];
    const { draft } = run(start, [0, 1], (d, ms, extra) => rotateMulti(d, ms, 1, 180, extra));
    expect(draft.parts[0].shape.values.rotate_y).toBe(-180);
    expect(draft.parts[1].shape.values.rotate_y).toBe(-180);
    const after = [centre(partBoxes(draft)[0]!), centre(partBoxes(draft)[1]!)];
    expect(Math.abs(after[0][0] - before[1][0])).toBeLessThanOrEqual(1);
    expect(Math.abs(after[1][0] - before[0][0])).toBeLessThanOrEqual(1);
    expect(Math.abs(after[0][2] - before[1][2])).toBeLessThanOrEqual(1);
  });
  it('90 about y orbits x onto z (box centres within one block of the exact target)', () => {
    const start = two();
    const { draft, targets } = run(start, [0, 1], (d, ms, extra) => rotateMulti(d, ms, 1, 90, extra));
    for (const [id, want] of targets) {
      const have = centre(partBoxes(draft)[id]!);
      for (let a = 0; a < 3; a++) expect(Math.abs(have[a] - want[a])).toBeLessThanOrEqual(1);
    }
    // the two parts now lie along z, not x
    const c0 = centre(partBoxes(draft)[0]!), c1 = centre(partBoxes(draft)[1]!);
    expect(Math.abs(c0[2] - c1[2])).toBeGreaterThan(15);
    expect(Math.abs(c0[0] - c1[0])).toBeLessThanOrEqual(2);
  });
  it('turn is added to the existing turn (a part already turned 90 on y)', () => {
    const start = two();
    start.parts[0].shape.values.rotate_y = 90;
    const ms = multiStart(start, [0, 1], boxOfFor(start))!;
    const d = structuredClone(start);
    rotateMulti(d, ms, 1, 90, undefined);
    expect(d.parts[0].shape.values.rotate_y).toBe(-180);
    expect(d.parts[1].shape.values.rotate_y).toBe(90);
  });
  it('a turn about x on a part already turned about y composes in world axes', () => {
    const start = two();
    start.parts[0].shape.values.rotate_y = 90;
    const ms = multiStart(start, [0], boxOfFor(start))!;
    const d = structuredClone(start);
    rotateMulti(d, ms, 0, 90, undefined);
    const v = d.parts[0].shape.values;
    const got = rotationMatrix(v.rotate_x ?? 0, v.rotate_y ?? 0, v.rotate_z ?? 0);
    const want = rotationMatrix(0, 0, 0);
    void want;
    const expectM = (() => { const a = axisRotation(0, 90), b = rotationMatrix(0, 90, 0); const o = new Array<number>(9).fill(0); for (let i = 0; i < 3; i++) for (let j = 0; j < 3; j++) for (let k = 0; k < 3; k++) o[i * 3 + j] += a[i * 3 + k] * b[k * 3 + j]; return o; })();
    got.forEach((x, i) => expect(x).toBeCloseTo(expectM[i], 6));
  });
  it('a group in the selection turns through rx/ry/rz', () => {
    const p = main();
    p.parts = [box('BOX', 2, -10, 0, 0, { group: 'a' }), box('BOX', 2, 10, 0, 0)];
    p.groups = [grp('a')];
    const { draft } = run(p, [groupSel(0), 1], (d, ms, extra) => rotateMulti(d, ms, 1, 90, extra));
    expect(draft.groups![0].ry).toBe(90);
    expect(draft.parts[1].shape.values.rotate_y).toBe(90);
    expect(draft.groups![0].rx).toBeUndefined();
  });
  it('a member part of a selected group is not turned on its own', () => {
    const p = main();
    p.parts = [box('BOX', 2, -10, 0, 0, { group: 'a' }), box('BOX', 2, 10, 0, 0)];
    p.groups = [grp('a')];
    const { draft } = run(p, [0, groupSel(0), 1], (d, ms, extra) => rotateMulti(d, ms, 1, 90, extra));
    expect(draft.parts[0].shape.values.rotate_y ?? 0).toBe(0);
  });
  it('is absolute: the same step twice gives the same draft', () => {
    const start = two();
    const ms = multiStart(start, [0, 1], boxOfFor(start))!;
    const d = structuredClone(start);
    rotateMulti(d, ms, 1, 45, undefined);
    const once = JSON.stringify(d);
    rotateMulti(d, ms, 1, 45, undefined);
    expect(JSON.stringify(d)).toBe(once);
  });
  it('0 degrees leaves everything where it was', () => {
    const start = two();
    const ms = multiStart(start, [0, 1], boxOfFor(start))!;
    const d = structuredClone(start);
    rotateMulti(d, ms, 1, 0, undefined);
    expect(d.parts.map((q) => [q.x, q.y, q.z])).toEqual(start.parts.map((q) => [q.x, q.y, q.z]));
  });
  it('under a turned main shape the offsets still land on the right world move', () => {
    const start = two();
    start.values.rotate_y = 90;
    const { draft, targets } = run(start, [0, 1], (d, ms, extra) => rotateMulti(d, ms, 1, 90, extra));
    for (const [id, want] of targets) {
      const have = centre(partBoxes(draft)[id]!);
      for (let a = 0; a < 3; a++) expect(Math.abs(have[a] - want[a])).toBeLessThanOrEqual(1);
    }
  });
  it('readout names the angle, axis and count', () => {
    const start = two();
    const ms = multiStart(start, [0, 1], boxOfFor(start))!;
    expect(rotateMulti(structuredClone(start), ms, 1, 90).text).toBe('+90° Y (2)');
    expect(rotateMulti(structuredClone(start), ms, 2, -45).text).toBe('-45° Z (2)');
  });
});

describe('scale about the shared pivot', () => {
  const two = (): ShapeParams => { const p = main(); p.parts = [sculptPart(-14), sculptPart(14)]; return p; };

  it('uniform 2x: both sculpts get a Stretch of 2 and drift away from the pivot', () => {
    const start = two();
    const gap = centre(partBoxes(start)[1]!)[0] - centre(partBoxes(start)[0]!)[0];
    const { draft, targets } = run(start, [0, 1], (d, ms, extra) => {
      const r = scaleMulti(d, ms, [2, 2, 2], false, extra);
      if ('reason' in r) throw new Error(r.reason);
      return r;
    });
    for (const i of [0, 1]) expect(currentFactors(draft, i)).toEqual([2, 2, 2]);
    const g2 = centre(partBoxes(draft)[1]!)[0] - centre(partBoxes(draft)[0]!)[0];
    expect(g2).toBeGreaterThanOrEqual(gap * 2 - 2);
    expect(g2).toBeLessThanOrEqual(gap * 2 + 2);
    for (const [id, want] of targets) {
      const have = centre(partBoxes(draft)[id]!);
      for (let a = 0; a < 3; a++) expect(Math.abs(have[a] - want[a])).toBeLessThanOrEqual(1.5);
    }
  });
  it('sized shapes scale through Size and the distances scale with them', () => {
    const p = main();
    p.parts = [box('BOX', 2, -12), box('BOX', 2, 12)];
    const { draft } = run(p, [0, 1], (d, ms, extra) => { const r = scaleMulti(d, ms, [2, 2, 2], false, extra); if ('reason' in r) throw new Error(r.reason); return r; });
    expect(draft.parts[0].shape.size).toBe(4);
    expect(draft.parts[0].shape.mods).toBeUndefined();
  });
  it('per-axis (world x) stretches only along x', () => {
    const start = two();
    const ms = multiStart(start, [0, 1], boxOfFor(start))!;
    const d = structuredClone(start);
    const r = scaleMulti(d, ms, [2, 1, 1], false);
    expect('reason' in r).toBe(false);
    for (const i of [0, 1]) expect(currentFactors(d, i)).toEqual([2, 1, 1]);
  });
  it('per-axis world x on a part turned a quarter about y stretches local z', () => {
    const start = two();
    start.parts[0].shape.values.rotate_y = 90;
    const ms = multiStart(start, [0, 1], boxOfFor(start))!;
    const d = structuredClone(start);
    scaleMulti(d, ms, [3, 1, 1], false);
    const f = currentFactors(d, 0);
    expect(f.map((v) => Math.round(v * 100) / 100).filter((v) => v !== 1)).toEqual([3]);
    expect(f[0]).toBe(1); // local x is not the one: it lies along world z now
    expect(currentFactors(d, 1)).toEqual([3, 1, 1]);
  });
  it('a 45 degree turned object blocks a per-axis scale, all or none', () => {
    const start = two();
    start.parts[1].shape.values.rotate_y = 45;
    const ms = multiStart(start, [0, 1], boxOfFor(start))!;
    const d = structuredClone(start);
    const r = scaleMulti(d, ms, [2, 1, 1], false);
    expect(r).toMatchObject({ reason: expect.stringMatching(/turned/) });
    expect(JSON.stringify(d)).toBe(JSON.stringify(start)); // nothing written
    expect(multiScaleBlock(ms, [2, 2, 2])).toBeNull(); // uniform still works
    const u = scaleMulti(d, ms, [2, 2, 2], false);
    expect('reason' in u).toBe(false);
  });
  it('a full stack on one object blocks the whole scale (all or none)', () => {
    const start = two();
    start.parts[1].shape.mods = Array.from({ length: MAX_MODS }, () => defaultMod('hollow'));
    const ms = multiStart(start, [0, 1], boxOfFor(start))!;
    const d = structuredClone(start);
    const r = scaleMulti(d, ms, [2, 2, 2], false);
    expect(r).toMatchObject({ reason: expect.stringMatching(/full/) });
    expect(currentFactors(d, 0)).toEqual([1, 1, 1]);
  });
  it('a linked group in the selection takes the scale as instanceScale, mods untouched', () => {
    const p = main();
    p.parts = [box('BOX', 2, 0, 0, 0, { group: 'a', id: 'p1' }), box('BOX', 2, 20, 0, 0, { group: 'b', instanceOf: 'p1' })];
    p.groups = [grp('a'), grp('b', { instanceOf: 'a', mods: [defaultMod('hollow')] })];
    const ms = multiStart(p, [groupSel(0), groupSel(1)], boxOfFor(p))!;
    const d = structuredClone(p);
    const r = scaleMulti(d, ms, [2, 1, 1], false);
    expect('reason' in r).toBe(false);
    expect(d.groups![1].instanceScale).toEqual([2, 1, 1]);
    expect(d.groups![1].mods!.map((m) => m.kind)).toEqual(['hollow']);
    expect(d.groups![0].mods!.map((m) => m.kind)).toEqual(['stretch']);
  });
  it('a linked group with a full stack has no room for its final Stretch', () => {
    const p = main();
    p.parts = [box('BOX', 2, 0, 0, 0, { group: 'a', id: 'p1' }), box('BOX', 2, 20, 0, 0, { group: 'b', instanceOf: 'p1' })];
    p.groups = [grp('a'), grp('b', { instanceOf: 'a', mods: Array.from({ length: MAX_MODS }, () => defaultMod('hollow')) })];
    const ms = multiStart(p, [groupSel(1)], boxOfFor(p))!;
    expect(multiScaleBlock(ms, [2, 1, 1])).toMatch(/free modifier slot/);
  });
  it('scale 1 changes nothing', () => {
    const start = two();
    const ms = multiStart(start, [0, 1], boxOfFor(start))!;
    const d = structuredClone(start);
    scaleMulti(d, ms, [1, 1, 1], false);
    expect(JSON.stringify(d)).toBe(JSON.stringify(start));
  });
  it('readout names the factor and count', () => {
    const start = two();
    const ms = multiStart(start, [0, 1], boxOfFor(start))!;
    const r = scaleMulti(structuredClone(start), ms, [1.5, 1.5, 1.5], false);
    expect('text' in r && r.text).toBe('Scale 1.5x (2)');
  });
});

describe('box corrections', () => {
  it('moves by the whole blocks missing, ignores sub-block gaps, and goes through the main turn', () => {
    const targets: Targets = new Map([[0, [10, 5, 5]], [1, [0.4, 0.4, 0.4]]]);
    const boxOf = (id: number): Box => (id === 0 ? { lo: [0, 0, 0], hi: [9, 9, 9] } : { lo: [0, 0, 0], hi: [0, 0, 0] });
    const fix = boxCorrections(targets, boxOf, [0, 0, 0]);
    expect(fix.get(0)).toEqual([5, 0, 0]);
    expect(fix.has(1)).toBe(false);
    const turned = boxCorrections(targets, boxOf, [0, 90, 0]);
    expect(turned.get(0)!.map((v) => Math.round(v))).not.toEqual([5, 0, 0]);
  });
  it('addCorrections sums per object', () => {
    const sum = new Map<number, [number, number, number]>();
    addCorrections(sum, new Map([[0, [1, 0, 0]]]));
    addCorrections(sum, new Map([[0, [0, 2, 0]], [1, [3, 3, 3]]]));
    expect(sum.get(0)).toEqual([1, 2, 0]);
    expect(sum.get(1)).toEqual([3, 3, 3]);
  });
});

describe('undo (one step per gesture)', () => {
  it('a scale gesture inside a transaction is one undo step with its label', () => {
    const s = new Store(defaultProject());
    s.update((pr) => { pr.params.parts = [sculptPart(-14), sculptPart(14)]; }, { label: 'setup' });
    const start = structuredClone(s.state.params);
    s.beginTransaction('Scale selection');
    for (const f of [1.2, 1.5, 2]) {
      const ms = multiStart(start, [0, 1], boxOfFor(start))!;
      s.update((pr) => { pr.params = structuredClone(start); const r = scaleMulti(pr.params, ms, [f, f, f], true); if ('reason' in r) throw new Error(r.reason); });
    }
    s.commitTransaction();
    expect(currentFactors(s.state.params, 0)).toEqual([2, 2, 2]);
    expect(s.undoLabel).toBe('Scale selection');
    s.undo();
    expect(currentFactors(s.state.params, 0)).toEqual([1, 1, 1]);
    expect(s.undoLabel).toBe('setup');
    s.redo();
    expect(currentFactors(s.state.params, 1)).toEqual([2, 2, 2]);
  });
  it('a cancelled gesture leaves no trace', () => {
    const s = new Store(defaultProject());
    s.update((pr) => { pr.params.parts = [sculptPart(-14), sculptPart(14)]; }, { label: 'setup' });
    const start = structuredClone(s.state.params);
    s.beginTransaction('Rotate selection');
    const ms = multiStart(start, [0, 1], boxOfFor(start))!;
    s.update((pr) => { pr.params = structuredClone(start); rotateMulti(pr.params, ms, 1, 90); });
    s.cancelTransaction();
    expect(s.state.params.parts[0].shape.values.rotate_y ?? 0).toBe(0);
    expect(s.undoLabel).toBe('setup');
  });
  it('boxDims helper agrees with the generator box', () => {
    const p = main();
    p.parts = [sculptPart(0)];
    expect(boxDims(partBoxes(p)[0]!)).toEqual([6, 6, 6]);
  });
});
