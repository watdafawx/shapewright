import { describe, expect, it } from 'vitest';
import { defaultParams, normalize } from '../src/gen';
import type { Part, ShapeParams } from '../src/gen/types';
import { MAIN_SEL, worldToStoredDelta } from '../src/ui/gizmoLogic';
import { groupSel } from '../src/ui/groupSel';
import { alignAll, alignBlockReason, alignButtonTitle, alignDelta, alignLabel, alignTargets, boxOfId, shiftBox, snapCandidates, snapReadout, snapTargets } from '../src/ui/snapLogic';

const b = (lo: number[], hi: number[]) => ({ lo, hi });
const cube = (size: number): ShapeParams => ({ ...defaultParams('BOX'), size });
const part = (name: string, group?: string): Part => ({ shape: { ...cube(3), name }, operation: 'UNITE', x: 0, y: 0, z: 0, block: '', repeat: 1, camo: '', ...(group ? { group } : {}) });
const grp = (id: string, name?: string) => ({ id, operation: 'UNITE' as const, x: 0, y: 0, z: 0, repeat: 1, ...(name ? { name } : {}) });

describe('alignDelta', () => {
  const t = b([10, 0, 0], [14, 4, 4]); // 5 wide: faces 10 and 15
  it('min / max line faces up', () => {
    expect(alignDelta(b([0, 0, 0], [2, 2, 2]), t, 0, 'min')).toBe(10);
    expect(alignDelta(b([0, 0, 0], [2, 2, 2]), t, 0, 'max')).toBe(12);
  });
  it('before / after touch without overlap', () => {
    const m = b([0, 0, 0], [2, 2, 2]);
    expect(alignDelta(m, t, 0, 'before')).toBe(7); // m.hi 9, t.lo 10
    expect(alignDelta(m, t, 0, 'after')).toBe(15); // m.lo 15, t.hi 14
  });
  it('center: odd spans exact, even difference rounds toward +', () => {
    expect(alignDelta(b([0, 0, 0], [2, 2, 2]), t, 0, 'center')).toBe(11); // 3 in 5: cells 11..13
    expect(alignDelta(b([0, 0, 0], [3, 3, 3]), t, 0, 'center')).toBe(11); // 4 in 5: 10.5 -> 11
    expect(alignDelta(b([0, 0, 0], [1, 1, 1]), b([0, 0, 0], [4, 4, 4]), 1, 'center')).toBe(2); // 1.5 -> 2
  });
  it('negative coordinates and no -0', () => {
    const m = b([-3, 0, 0], [-1, 0, 0]);
    const tg = b([-10, 0, 0], [-6, 0, 0]);
    expect(alignDelta(m, tg, 0, 'center')).toBe(-6);
    expect(alignDelta(m, tg, 0, 'before')).toBe(-10);
    expect(Object.is(alignDelta(m, m, 0, 'min'), 0)).toBe(true);
    expect(alignDelta(b([-3, 0, 0], [-2, 0, 0]), b([-5, 0, 0], [-1, 0, 0]), 0, 'center')).toBe(0); // -0.5 -> 0 (toward +)
  });
  it('alignAll centres every axis', () => {
    expect(alignAll(b([0, 0, 0], [0, 0, 0]), b([4, 4, 4], [6, 6, 6]))).toEqual([5, 5, 5]);
  });
  it('result sits where described', () => {
    const m = b([2, 2, 2], [5, 9, 3]);
    for (const mode of ['min', 'max', 'before', 'after', 'center'] as const) for (let a = 0; a < 3; a++) {
      const d = alignDelta(m, t, a, mode), s = shiftBox(m, [a === 0 ? d : 0, a === 1 ? d : 0, a === 2 ? d : 0]);
      if (mode === 'min') expect(s.lo[a]).toBe(t.lo[a]);
      if (mode === 'max') expect(s.hi[a]).toBe(t.hi[a]);
      if (mode === 'before') expect(s.hi[a]).toBe(t.lo[a] - 1);
      if (mode === 'after') expect(s.lo[a]).toBe(t.hi[a] + 1);
      if (mode === 'center') expect(Math.abs(s.lo[a] + s.hi[a] - t.lo[a] - t.hi[a])).toBeLessThanOrEqual(1);
    }
  });
});

describe('snapCandidates', () => {
  const target = b([10, 0, 0], [14, 4, 4]);
  it('snaps a near face and reports a guide', () => {
    const r = snapCandidates(b([6, 0, 0], [9, 3, 3]), [target], 2, [0]); // max face 10 vs target min face 10: d=0 'before'? hi 9 -> touching at 0
    expect(r.delta[0]).toBe(0);
    expect(r.guides).toHaveLength(1);
    expect(r.guides[0]).toMatchObject({ axis: 0, kind: 'before', pos: 10 });
  });
  it('pulls to the nearest candidate within threshold, nothing beyond', () => {
    const near = snapCandidates(b([5, 0, 0], [7, 2, 2]), [target], 2, [0]);
    expect(near.delta[0]).toBe(2); // hi 7 -> 9 touches
    const far = snapCandidates(b([-20, 0, 0], [-18, 2, 2]), [target], 2, [0]);
    expect(far.delta).toEqual([0, 0, 0]);
    expect(far.guides).toEqual([]);
  });
  it('only the listed axes snap', () => {
    const m = b([9, 1, 1], [11, 3, 3]);
    const r = snapCandidates(m, [target], 2, [0]);
    expect(r.guides.every((g) => g.axis === 0)).toBe(true);
    expect(r.delta[1]).toBe(0);
    expect(r.delta[2]).toBe(0);
  });
  it('prefers a face over a centre when equally near; centre guide is at the middle', () => {
    const face = snapCandidates(b([11, 0, 0], [13, 0, 0]), [b([10, 0, 0], [14, 0, 0])], 2, [0]);
    expect(face.guides[0].kind).toBe('center'); // 3 in 5: centred exactly at d=0, nearer than any face (d=1)
    expect(face.guides[0].pos).toBe(12.5);
    const tie = snapCandidates(b([9, 0, 0], [11, 0, 0]), [b([10, 0, 0], [14, 0, 0])], 1, [0]); // min d=1, center d=2 > thr, before d=-1+... 
    expect(['min', 'before']).toContain(tie.guides[0].kind);
  });
  it('picks the nearest of several targets; skips null boxes; negative coords', () => {
    const r = snapCandidates(b([-8, 0, 0], [-6, 0, 0]), [null, b([-20, 0, 0], [-15, 0, 0]), b([-5, 0, 0], [-1, 0, 0])], 2, [0]);
    expect(r.guides[0].target).toBe(2);
    expect(r.delta[0]).toBe(0); // hi -6 touches lo -5? before: -5-1-(-6) = 0
  });
  it('span covers both boxes after the snap', () => {
    const r = snapCandidates(b([5, 0, 0], [7, 2, 2]), [target], 2, [0]);
    expect(r.guides[0].span[0]).toEqual([7, 15]);
    expect(r.guides[0].span[1]).toEqual([0, 5]);
  });
  it('readout', () => {
    expect(snapReadout([])).toBe('');
    expect(snapReadout([{ axis: 0, kind: 'min' }, { axis: 2, kind: 'center' }])).toBe('snapped: X face, Z center');
  });
});

describe('align targets, labels, reasons', () => {
  const p = normalize({ ...cube(5), name: 'Tower', parts: [part('Wing', 'g1'), part('Fin', 'g1'), part('Door'), part('Roof', 'g2')], groups: [grp('g1', 'Arm'), grp('g2')] });
  it('part: main, others, never itself or its own group', () => {
    const t = alignTargets(p, 0);
    expect(t.map((x) => x.label)).toEqual(['Main', 'Door', 'Roof', 'Group 2']);
    expect(t[0].id).toBe(MAIN_SEL);
  });
  it('group: never itself or its member parts', () => {
    const t = alignTargets(p, groupSel(0));
    expect(t.map((x) => x.label)).toEqual(['Main', 'Door', 'Roof', 'Group 2']);
    expect(t.some((x) => x.key === 'group:g1')).toBe(false);
  });
  it('label builder', () => {
    expect(alignLabel(p, 2, 3, { mode: 'center', axis: 0 })).toBe('Align Door to Roof: center X');
    expect(alignLabel(p, 0, MAIN_SEL, { mode: 'before', axis: 2 })).toBe('Align Wing to Main: touch low side Z');
    expect(alignLabel(p, groupSel(0), 2, 'all')).toBe('Align Arm to Door: center all');
  });
  it('button title and block reasons', () => {
    expect(alignButtonTitle('center', 1, 'Main')).toContain('Center Y');
    expect(alignBlockReason(false, b([0, 0, 0], [1, 1, 1]), b([0, 0, 0], [1, 1, 1]), 'Main')).toMatch(/Waiting/);
    expect(alignBlockReason(true, null, b([0, 0, 0], [1, 1, 1]), 'Main')).toMatch(/no blocks/);
    expect(alignBlockReason(true, b([0, 0, 0], [1, 1, 1]), null, 'Door')).toMatch(/Door/);
    expect(alignBlockReason(true, b([0, 0, 0], [1, 1, 1]), b([0, 0, 0], [1, 1, 1]), 'Door')).toBeNull();
  });
  it('boxOfId maps parts, main (last) and groups', () => {
    const boxes = [b([0, 0, 0], [1, 1, 1]), b([2, 0, 0], [3, 1, 1]), b([9, 9, 9], [9, 9, 9])];
    const gb = [b([5, 5, 5], [6, 6, 6])];
    expect(boxOfId(boxes, gb, 1)).toBe(boxes[1]);
    expect(boxOfId(boxes, gb, MAIN_SEL)).toBe(boxes[2]);
    expect(boxOfId(boxes, gb, groupSel(0))).toBe(gb[0]);
    expect(boxOfId(boxes, gb, groupSel(3))).toBeNull();
  });
  it('world delta turns into the stored offset through the main turn', () => {
    expect(worldToStoredDelta([4, 0, 0], [0, 90, 0])).not.toEqual([4, 0, 0]);
    expect(worldToStoredDelta([4, 0, 0], [0, 0, 0])).toEqual([4, 0, 0]);
  });
});

describe('snapTargets', () => {
  const p = normalize({ ...cube(5), parts: [part('A', 'g1'), part('B', 'g1'), part('C'), part('D', 'g2')], groups: [grp('g1'), grp('g2')] });
  const boxes = [1, 2, 3, 4, 5].map((n) => b([n, 0, 0], [n, 0, 0])); // A B C D main
  const gb = [b([10, 0, 0], [10, 0, 0]), b([20, 0, 0], [20, 0, 0])];
  const xs = (r: ReturnType<typeof snapTargets>) => r.map((x) => x?.lo[0]);
  it('part in a group: not itself, not its group', () => { expect(xs(snapTargets(p, boxes, gb, [0]))).toEqual([3, 4, 5, 20]); });
  it('whole group: not its members nor itself', () => { expect(xs(snapTargets(p, boxes, gb, [groupSel(0)]))).toEqual([3, 4, 5, 20]); });
  it('multi: union of exclusions', () => { expect(xs(snapTargets(p, boxes, gb, [2, groupSel(1)]))).toEqual([1, 2, 5, 10]); });
});
