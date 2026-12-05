import { describe, expect, it } from 'vitest';
import { defaultParams, generate, partBoxes, groupBoxes } from '../src/gen';
import { MAX_MODS, defaultMod } from '../src/gen/mods';
import { cubeSculpt } from '../src/gen/sculptCode';
import type { Group, Modifier, Part, ShapeParams } from '../src/gen/types';
import { MAIN_SEL, dragTargetKey } from '../src/ui/gizmoLogic';
import { groupSel } from '../src/ui/groupSel';
import {
  applyScale, applyStretchFactors, axisPermutation, boxDims, clearScale, composeFactors, currentFactors, dimsFactor, effectiveRelative, factorValue,
  isNeutral, isUniform, localToWorldFactors, lockedFactors, objectFrame, relativeFactors, scaleBlockedReason, scaleStart, scaleText,
  setInstanceScale, stretchEditStart, withInstanceScale, worldToLocalDims, worldToLocalFactors, type Factors,
} from '../src/ui/scaleLogic';

const stretch = (v: Factors, on = true): Modifier => ({ ...defaultMod('stretch'), on, v: { x: v[0], y: v[1], z: v[2] } });
const fill = (n: number): Modifier[] => Array.from({ length: n }, () => defaultMod('hollow'));
const part = (type: string, size = 4, extra: Partial<Part> = {}): Part => ({ shape: { ...defaultParams(type), size }, operation: 'UNITE', x: 0, y: 0, z: 0, block: '', repeat: 1, camo: '', ...extra });
const grp = (id = 'a', extra: Partial<Group> = {}): Group => ({ id, operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1, ...extra });
const sculpt = (n = 8): ShapeParams => ({ ...defaultParams('SCULPT'), sculpt: cubeSculpt(n) });
const dimsOf = (p: ShapeParams, i: number): number[] => boxDims(partBoxes(p)[i]!);

describe('factor helpers', () => {
  it('factorValue clamps to 0.1..4, keeps 4 decimals, snaps to 0.05 on drags', () => {
    expect(factorValue(0.01)).toBe(0.1);
    expect(factorValue(9)).toBe(4);
    expect(factorValue(1.23456)).toBe(1.2346);
    expect(factorValue(1.23, true)).toBe(1.25);
    expect(factorValue(NaN)).toBe(1);
  });
  it('relativeFactors: free = uniform, axis = one, plane = the others', () => {
    expect(relativeFactors(2, -1)).toEqual([2, 2, 2]);
    expect(relativeFactors(2, 1)).toEqual([1, 2, 1]);
    expect(relativeFactors(2, 1, true)).toEqual([2, 1, 2]);
  });
  it('composeFactors multiplies and clamps per axis', () => {
    expect(composeFactors([2, 1, 0.5], [2, 1, 0.1], false)).toEqual([4, 1, 0.1]);
    expect(composeFactors([1, 1, 1], [1.02, 1, 1], true)).toEqual([1, 1, 1]);
  });
  it('neutral / uniform', () => {
    expect(isNeutral([1, 1, 1])).toBe(true);
    expect(isNeutral([1, 1.01, 1])).toBe(false);
    expect(isUniform([2, 2, 2])).toBe(true);
    expect(isUniform([2, 2, 1])).toBe(false);
  });
});

describe('lock proportions and exact dimensions', () => {
  it('locked: the other axes keep their ratio', () => {
    expect(lockedFactors([1, 2, 0.5], 0, 2)).toEqual([2, 4, 1]);
  });
  it('locked: stops where an axis would leave 0.1..4 (never bends the shape)', () => {
    expect(lockedFactors([1, 2, 0.5], 0, 3)).toEqual([2, 4, 1]); // y caps at 4
    const low = lockedFactors([1, 2, 0.5], 0, 0.01); // z caps at 0.1
    expect(low[2]).toBe(0.1);
    expect(low[0] / low[2]).toBeCloseTo(2, 3);
  });
  it('dimsFactor: unlocked changes one axis, locked all of them', () => {
    expect(dimsFactor([1, 1, 1], [8, 8, 8], 1, 16, false)).toEqual([1, 2, 1]);
    expect(dimsFactor([1, 1, 1], [8, 8, 8], 1, 16, true)).toEqual([2, 2, 2]);
  });
  it('dimsFactor refines: re-measured dims bring the factor closer', () => {
    let f: Factors = [1, 1, 1];
    let dims = [8, 8, 8];
    f = dimsFactor(f, dims, 0, 13, false);
    dims = [Math.round(8 * f[0]), 8, 8]; // a box one block off, as the generator can leave it
    dims[0] -= 1;
    f = dimsFactor(f, dims, 0, 13, false);
    expect(f[0]).toBeGreaterThan(13 / 8);
  });
  it('dimsFactor never targets under 1 block', () => {
    expect(dimsFactor([1, 1, 1], [8, 8, 8], 0, 0, false)[0]).toBeCloseTo(1 / 8, 4);
  });
});

describe('turned objects: local vs world axes', () => {
  it('unturned: identity', () => {
    const p = defaultParams('BOX');
    expect(axisPermutation(objectFrame(p, MAIN_SEL))).toEqual({ perm: [0, 1, 2], sign: [1, 1, 1] });
  });
  it('a quarter turn about y swaps x and z', () => {
    const p = defaultParams('BOX');
    p.values.rotate_y = 90;
    const frame = objectFrame(p, MAIN_SEL);
    const w = localToWorldFactors([2, 1, 3], frame)!;
    expect(w.map((v) => Math.round(v))).toEqual([3, 1, 2]);
    expect(worldToLocalFactors(w, frame)!.map((v) => Math.round(v))).toEqual([2, 1, 3]);
    expect(worldToLocalDims([5, 6, 7], frame)).toEqual([7, 6, 5]);
  });
  it('a 45 degree turn only scales uniformly', () => {
    const p = defaultParams('BOX');
    p.values.rotate_y = 45;
    const frame = objectFrame(p, MAIN_SEL);
    expect(axisPermutation(frame)).toBeNull();
    expect(worldToLocalFactors([2, 1, 1], frame)).toBeNull();
    expect(worldToLocalFactors([2, 2, 2], frame)).toEqual([2, 2, 2]);
  });
  it('a part inherits the main shape and group turns', () => {
    const p = defaultParams('BOX');
    p.values.rotate_y = 90;
    p.groups = [grp('a', { ry: 90 })];
    p.parts = [part('BOX', 4, { group: 'a' })];
    const f = objectFrame(p, 0);
    expect(axisPermutation(f)).toMatchObject({ perm: [0, 1, 2] }); // 180 about y: x and z flip sign
    expect(axisPermutation(f)!.sign).toEqual([-1, 1, -1]);
  });
});

describe('stretch modifier edits', () => {
  it('finds the first stretch, on or off', () => {
    const st = stretchEditStart([defaultMod('hollow'), stretch([2, 1, 1], false)], 'end')!;
    expect(st).toMatchObject({ index: 1, created: false, v: [2, 1, 1] });
  });
  it('a new stretch goes last for a shape, first for a group, and leaves again at 1,1,1', () => {
    const shape = { mods: [defaultMod('hollow')] };
    const st = stretchEditStart(shape.mods, 'end')!;
    applyStretchFactors(shape, st, [2, 1, 1]);
    expect(shape.mods.map((m) => m.kind)).toEqual(['hollow', 'stretch']);
    applyStretchFactors(shape, st, [3, 1, 1]); // same one on later steps
    expect(shape.mods).toHaveLength(2);
    expect(shape.mods[1].v).toMatchObject({ x: 3 });
    applyStretchFactors(shape, st, [1, 1, 1]);
    expect(shape.mods.map((m) => m.kind)).toEqual(['hollow']);

    const g: { mods?: Modifier[] } = { mods: [defaultMod('hollow')] };
    applyStretchFactors(g, stretchEditStart(g.mods, 'top')!, [1, 2, 1]);
    expect(g.mods!.map((m) => m.kind)).toEqual(['stretch', 'hollow']);
  });
  it('an emptied stack drops the mods key', () => {
    const o: { mods?: Modifier[] } = {};
    const st = stretchEditStart(o.mods, 'end')!;
    applyStretchFactors(o, st, [2, 2, 2]);
    expect(o.mods).toHaveLength(1);
    applyStretchFactors(o, st, [1, 1, 1]);
    expect('mods' in o).toBe(false);
  });
  it('an existing stretch is edited and switched on, never removed', () => {
    const o = { mods: [stretch([2, 1, 1], false)] };
    const st = stretchEditStart(o.mods, 'end')!;
    applyStretchFactors(o, st, [1, 1, 1]);
    expect(o.mods).toHaveLength(1);
    expect(o.mods[0]).toMatchObject({ on: true, v: { x: 1, y: 1, z: 1 } });
  });
  it('no room: a full stack without a stretch gives null', () => {
    expect(stretchEditStart(fill(MAX_MODS), 'end')).toBeNull();
    expect(stretchEditStart([...fill(MAX_MODS - 1), stretch([2, 1, 1])], 'end')).not.toBeNull();
  });
});

describe('instance scale helpers', () => {
  it('setInstanceScale deletes at 1,1,1', () => {
    const o: { instanceScale?: [number, number, number] } = {};
    setInstanceScale(o, [2, 1, 1]);
    expect(o.instanceScale).toEqual([2, 1, 1]);
    setInstanceScale(o, [1, 1, 1]);
    expect('instanceScale' in o).toBe(false);
  });
  it('withInstanceScale appends one final stretch, only with a free slot', () => {
    const base = [defaultMod('hollow')];
    const out = withInstanceScale(base, [2, 1, 3]);
    expect(out.map((m) => m.kind)).toEqual(['hollow', 'stretch']);
    expect(out[1].v).toMatchObject({ x: 2, y: 1, z: 3 });
    expect(base).toHaveLength(1); // input untouched
    expect(withInstanceScale(base, [1, 1, 1])).toHaveLength(1);
    expect(withInstanceScale(fill(MAX_MODS), [2, 1, 1])).toHaveLength(MAX_MODS);
  });
});

describe('scaleStart / applyScale', () => {
  it('a sized shape scales uniformly through Size and keeps its stretch untouched', () => {
    const p = defaultParams('BOX');
    p.size = 10;
    const s = scaleStart(p, MAIN_SEL)!;
    expect(s).toMatchObject({ sizeOk: true, target: 'stretch', size: 10 });
    const r = applyScale(p, s, [1.5, 1.5, 1.5], false)!;
    expect(r.size).toBe(15);
    expect(p.mods).toBeUndefined();
  });
  it('a per-axis scale on a sized shape uses Stretch and puts Size back', () => {
    const p = defaultParams('BOX');
    p.size = 10;
    const s = scaleStart(p, MAIN_SEL)!;
    applyScale(p, s, [1.5, 1.5, 1.5], false);
    const r = applyScale(p, s, [2, 1, 1], false)!;
    expect(r.size).toBeNull();
    expect(p.size).toBe(10);
    expect(p.mods!.map((m) => m.kind)).toEqual(['stretch']);
    expect(p.mods![0].v).toMatchObject({ x: 2, y: 1, z: 1 });
    applyScale(p, s, [1.5, 1.5, 1.5], false); // back to uniform: stretch leaves, size returns
    expect(p.mods).toBeUndefined();
    expect(p.size).toBe(15);
  });
  it('sculpt: uniform and per-axis both go through Stretch (no size)', () => {
    const p = sculpt();
    const s = scaleStart(p, MAIN_SEL)!;
    expect(s.sizeOk).toBe(false);
    const r = applyScale(p, s, [2, 2, 2], false)!;
    expect(r).toMatchObject({ v: [2, 2, 2], size: null });
    expect(p.mods![0].v).toMatchObject({ x: 2, y: 2, z: 2 });
  });
  it.each(['SCHEMATIC', 'TEXT'])('%s scales through Stretch', (type) => {
    const p = defaultParams(type);
    const s = scaleStart(p, MAIN_SEL)!;
    expect(s.sizeOk).toBe(false);
    expect(applyScale(p, s, [1, 3, 1], false)!.v).toEqual([1, 3, 1]);
    expect(p.mods![0].kind).toBe('stretch');
  });
  it('a sculpt part: stretch goes last, after its other modifiers', () => {
    const p = defaultParams('BOX');
    p.parts = [part('SCULPT', 1, { shape: { ...sculpt(), mods: [defaultMod('hollow')] } })];
    const s = scaleStart(p, 0)!;
    applyScale(p, s, [2, 1, 1], false);
    expect(p.parts[0].shape.mods!.map((m) => m.kind)).toEqual(['hollow', 'stretch']);
  });
  it('a group stretches through its own mods at the top', () => {
    const p = defaultParams('BOX');
    p.parts = [part('BOX', 4, { group: 'a' })];
    p.groups = [grp('a', { mods: [defaultMod('hollow')] })];
    const s = scaleStart(p, groupSel(0))!;
    expect(s.sizeOk).toBe(false);
    applyScale(p, s, [1, 2, 1], false);
    expect(p.groups[0].mods!.map((m) => m.kind)).toEqual(['stretch', 'hollow']);
  });
  it('is absolute: running the same step twice gives the same result', () => {
    const p = sculpt();
    const s = scaleStart(p, MAIN_SEL)!;
    applyScale(p, s, [2, 1, 1], false);
    const once = JSON.stringify(p);
    applyScale(p, s, [2, 1, 1], false);
    expect(JSON.stringify(p)).toBe(once);
  });
  it('scales on top of an existing stretch', () => {
    const p = sculpt();
    p.mods = [stretch([2, 1, 1])];
    const s = scaleStart(p, MAIN_SEL)!;
    expect(s.v).toEqual([2, 1, 1]);
    expect(applyScale(p, s, [1.5, 2, 1], false)!.v).toEqual([3, 2, 1]);
  });
  it('clamps at 4 and at 0.1', () => {
    const p = sculpt();
    p.mods = [stretch([3, 1, 1])];
    const s = scaleStart(p, MAIN_SEL)!;
    expect(applyScale(p, s, [3, 0.01, 1], false)!.v).toEqual([4, 0.1, 1]);
  });
  it('missing object: null', () => {
    expect(scaleStart(defaultParams('BOX'), 5)).toBeNull();
    expect(scaleStart(defaultParams('BOX'), groupSel(2))).toBeNull();
  });
});

describe('stack full', () => {
  it('blocks a non-neutral scale when no stretch and no slot', () => {
    const p = sculpt();
    p.mods = fill(MAX_MODS);
    const s = scaleStart(p, MAIN_SEL)!;
    expect(s.room).toBe(false);
    expect(applyScale(p, s, [2, 1, 1], false)).toBeNull();
    expect(p.mods).toHaveLength(MAX_MODS);
    expect(scaleBlockedReason(s, [2, 1, 1], false)).toMatch(/full/);
    expect(scaleBlockedReason(s, [1, 1, 1], false)).toBeNull(); // neutral never needs room
  });
  it('a full stack that already holds a stretch is fine', () => {
    const p = sculpt();
    p.mods = [...fill(MAX_MODS - 1), stretch([1, 1, 1])];
    const s = scaleStart(p, MAIN_SEL)!;
    expect(s.room).toBe(true);
    expect(applyScale(p, s, [2, 1, 1], false)).not.toBeNull();
  });
});

describe('linked objects (instanceScale)', () => {
  const linked = (): ShapeParams => {
    const p = defaultParams('BOX');
    p.parts = [part('BOX', 4, { group: 'a', id: 'p1' }), part('BOX', 4, { group: 'b', instanceOf: 'p1' })];
    p.groups = [grp('a', { mods: [defaultMod('hollow')] }), grp('b', { instanceOf: 'a', mods: [defaultMod('hollow')] })];
    return p;
  };
  it('a linked group writes Group.instanceScale and leaves g.mods alone', () => {
    const p = linked();
    const s = scaleStart(p, groupSel(1))!;
    expect(s).toMatchObject({ target: 'instance', room: true });
    const r = applyScale(p, s, [2, 1, 3], false)!;
    expect(r.v).toEqual([2, 1, 3]);
    expect(p.groups![1].instanceScale).toEqual([2, 1, 3]);
    expect(p.groups![1].mods!.map((m) => m.kind)).toEqual(['hollow']);
    applyScale(p, s, [1, 1, 1], false);
    expect('instanceScale' in p.groups![1]).toBe(false);
  });
  it('a linked sculpt part writes Part.instanceScale', () => {
    const p = defaultParams('BOX');
    const original = part('SCULPT', 1, { shape: sculpt(), id: 'q' });
    p.parts = [original, part('SCULPT', 1, { shape: sculpt(), instanceOf: 'q' })];
    const s = scaleStart(p, 1)!;
    applyScale(p, s, [1, 2, 1], false);
    expect(p.parts[1].instanceScale).toEqual([1, 2, 1]);
    expect(p.parts[1].shape.mods).toBeUndefined();
    expect(p.parts[0].instanceScale).toBeUndefined();
  });
  it('continues from an instanceScale already there', () => {
    const p = linked();
    p.groups![1].instanceScale = [2, 1, 1];
    const s = scaleStart(p, groupSel(1))!;
    expect(s.v).toEqual([2, 1, 1]);
    expect(applyScale(p, s, [1, 1.5, 1], false)!.v).toEqual([2, 1.5, 1]);
  });
  it('needs a free slot for the final Stretch: full stack blocks, neutral is fine', () => {
    const p = linked();
    p.groups![1].mods = fill(MAX_MODS);
    const s = scaleStart(p, groupSel(1))!;
    expect(s.room).toBe(false);
    expect(applyScale(p, s, [2, 1, 1], false)).toBeNull();
    expect(p.groups![1].instanceScale).toBeUndefined();
    expect(scaleBlockedReason(s, [2, 1, 1], false)).toMatch(/free modifier slot/);
    expect(applyScale(p, s, [1, 1, 1], false)).not.toBeNull();
  });
  it('clearScale removes the instance scale only', () => {
    const p = linked();
    p.groups![1].instanceScale = [2, 1, 1];
    expect(clearScale(p, groupSel(1))).toBe(true);
    expect(p.groups![1].instanceScale).toBeUndefined();
    expect(p.groups![1].mods).toHaveLength(1);
    expect(clearScale(p, groupSel(1))).toBe(false);
  });
});

describe('clearScale / currentFactors / readouts', () => {
  it('reset removes the stretch and keeps the other modifiers', () => {
    const p = sculpt();
    p.mods = [defaultMod('hollow'), stretch([2, 3, 1])];
    expect(currentFactors(p, MAIN_SEL)).toEqual([2, 3, 1]);
    expect(clearScale(p, MAIN_SEL)).toBe(true);
    expect(p.mods.map((m) => m.kind)).toEqual(['hollow']);
    expect(currentFactors(p, MAIN_SEL)).toEqual([1, 1, 1]);
    expect(clearScale(p, MAIN_SEL)).toBe(false);
  });
  it('scaleText', () => {
    expect(scaleText({ v: [1.5, 1.5, 1.5], size: null })).toBe('Scale 1.5x');
    expect(scaleText({ v: [2, 1, 0.5], size: null })).toBe('Scale X 2 · Y 1 · Z 0.5');
    expect(scaleText({ v: [1, 1, 1], size: 18 })).toBe('Size 18 (uniform)');
  });
  it('effectiveRelative: what changed, in world axes', () => {
    const p = defaultParams('BOX');
    p.values.rotate_y = 90;
    p.mods = [stretch([1, 1, 1])];
    const s = scaleStart(p, MAIN_SEL)!;
    const r = applyScale(p, s, [2, 1, 1], false)!; // local x doubles: it lies along world z
    expect(effectiveRelative(s, r).map((v) => Math.round(v))).toEqual([1, 1, 2]);
  });
});

describe('generated results (real generator)', () => {
  it('sculpt: Stretch scales the box per axis and the base stays put', () => {
    const p = sculpt(8);
    p.mods = [stretch([2, 1, 0.5])];
    const b = partBoxes(p)[0]; // no parts: the main box is the only entry
    expect(b).not.toBeNull();
    expect(boxDims(b!)).toEqual([16, 8, 4]);
  });
  it('applyScale on a sculpt part grows exactly its box', () => {
    const p = defaultParams('BOX');
    p.parts = [part('SCULPT', 1, { shape: sculpt(8) })];
    const base = dimsOf(p, 0);
    const s = scaleStart(p, 0)!;
    applyScale(p, s, [2, 1, 1], false);
    expect(dimsOf(p, 0)).toEqual([base[0] * 2, base[1], base[2]]);
    const lowBefore = partBoxes({ ...p, parts: [part('SCULPT', 1, { shape: sculpt(8) })] })[0]!.lo[1];
    expect(partBoxes(p)[0]!.lo[1]).toBe(lowBefore);
  });
  it('a stretched part generates more cells than before', () => {
    const p = defaultParams('BOX');
    p.parts = [part('SCULPT', 1, { shape: sculpt(8) })];
    const before = generate(p).cells.length;
    applyScale(p, scaleStart(p, 0)!, [2, 2, 2], false);
    expect(generate(p).cells.length).toBeGreaterThan(before);
  });
  it('group scale: Stretch widens the member cells on that axis only (the group box itself ignores group mods)', () => {
    const p = defaultParams('BOX');
    p.parts = [part('BOX', 4, { group: 'a' })];
    p.groups = [grp('a')];
    const extent = (q: ShapeParams): number[] => {
      const r = generate(q);
      const lo = [1e9, 1e9, 1e9], hi = [-1e9, -1e9, -1e9];
      for (let i = 0; i < r.labels.length; i++) if (r.labels[i] === 0) for (let k = 0; k < 3; k++) { lo[k] = Math.min(lo[k], r.cells[i * 3 + k]); hi[k] = Math.max(hi[k], r.cells[i * 3 + k]); }
      return [hi[0] - lo[0] + 1, hi[1] - lo[1] + 1, hi[2] - lo[2] + 1];
    };
    const before = extent(p);
    applyScale(p, scaleStart(p, groupSel(0))!, [3, 1, 1], false);
    const after = extent(p);
    expect(after[0]).toBe(before[0] * 3);
    expect(after[1]).toBe(before[1]);
    expect(after[2]).toBe(before[2]);
    expect(boxDims(groupBoxes(p)[0]!)).toEqual(before); // known: the group box is the members' boxes joined, group mods not included
  });
  it('exact dimensions: a few refine steps land on the requested size (unlocked)', () => {
    const p = defaultParams('BOX');
    p.parts = [part('SCULPT', 1, { shape: sculpt(8) })];
    const target = 21;
    for (let i = 0; i < 4 && dimsOf(p, 0)[0] !== target; i++) {
      const s = scaleStart(p, 0)!;
      const f = dimsFactor(s.v, dimsOf(p, 0), 0, target, false);
      applyScale(p, s, [f[0] / s.v[0], 1, 1], false);
    }
    expect(dimsOf(p, 0)[0]).toBe(target);
  });
  it('lock proportions keep the box ratio', () => {
    const p = defaultParams('BOX');
    p.parts = [part('SCULPT', 1, { shape: sculpt(8) })];
    const s0 = scaleStart(p, 0)!;
    const f = dimsFactor(s0.v, dimsOf(p, 0), 0, 16, true);
    applyScale(p, s0, [f[0] / s0.v[0], f[1] / s0.v[1], f[2] / s0.v[2]], false);
    expect(dimsOf(p, 0)).toEqual([16, 16, 16]);
  });
});

describe('drag identity survives a scale (the gizmo aborts a drag whose target key changed)', () => {
  it('main, part and group keys do not change when their Stretch is written', () => {
    const p = defaultParams('BOX');
    p.parts = [part('SCULPT', 1, { shape: sculpt(), group: 'a' }), part('BOX', 4)];
    p.groups = [grp('a')];
    for (const id of [MAIN_SEL, 0, 1, groupSel(0)]) {
      const before = dragTargetKey(p, id);
      const q = structuredClone(p);
      expect(applyScale(q, scaleStart(q, id)!, [1, 2, 1], false)).not.toBeNull();
      expect(dragTargetKey(q, id)).toBe(before);
    }
  });
  it('a linked group keeps its key when instanceScale is written', () => {
    const p = defaultParams('BOX');
    p.parts = [part('BOX', 4, { group: 'a', id: 'p1' }), part('BOX', 4, { group: 'b', instanceOf: 'p1' })];
    p.groups = [grp('a'), grp('b', { instanceOf: 'a' })];
    const before = dragTargetKey(p, groupSel(1));
    applyScale(p, scaleStart(p, groupSel(1))!, [2, 1, 1], false);
    expect(dragTargetKey(p, groupSel(1))).toBe(before);
  });
  it('a different object at the index still changes the key', () => {
    const p = defaultParams('BOX');
    p.parts = [part('BOX', 4), part('CYLINDER', 4)];
    const k = dragTargetKey(p, 0);
    p.parts.reverse();
    expect(dragTargetKey(p, 0)).not.toBe(k);
  });
});
