import { describe, expect, it } from 'vitest';
import { defaultParams, normalize } from '../src/gen';
import type { Group, Part, ShapeParams } from '../src/gen/types';
import { skippedForGroup } from '../src/gen/modsSkipped';
import { defaultMod } from '../src/gen/mods';
import { groupDropGap, membersOf, moveGroupBlock } from '../src/ui/groupOps';
import { groupSel } from '../src/ui/groupSel';
import { MAIN_SEL, historySnap, mapPartIndices, selectionAfterHistoryMap } from '../src/ui/outlinerLogic';

const cube = (size: number, name?: string): ShapeParams => ({ ...defaultParams('BOX'), size, ...(name ? { name } : {}) });
const part = (x: number, group?: string, size = 3, name?: string): Part => ({ shape: cube(size, name), operation: 'UNITE', x, y: 0, z: 0, block: '', repeat: 1, camo: '', ...(group ? { group } : {}) });
const grp = (id: string, over: Partial<Group> = {}): Group => ({ id, operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1, ...over });
const mk = (parts: Part[], groups?: Group[]): ShapeParams => normalize({ ...cube(3), parts, ...(groups ? { groups } : {}) });
const xs = (p: ShapeParams): number[] => p.parts.map((q) => q.x);

describe('moveGroupBlock', () => {
  // parts: x=0 free, x=1 g1, x=2 g1, x=3 free, x=4 g2, x=5 g2
  const base = (): ShapeParams => mk([part(0), part(1, 'g1'), part(2, 'g1'), part(3), part(4, 'g2'), part(5, 'g2')], [grp('g1'), grp('g2')]);
  it('moves the member block to a later gap, keeping member order', () => {
    const r = moveGroupBlock(base(), 'g1', 4)!;
    expect(xs(r.params)).toEqual([0, 3, 1, 2, 4, 5]);
    expect(membersOf(r.params, 'g1')).toEqual([2, 3]);
  });
  it('moves to the front', () => {
    expect(xs(moveGroupBlock(base(), 'g2', 0)!.params)).toEqual([4, 5, 0, 1, 2, 3]);
  });
  it('moving to where it already is is a no-op (null)', () => {
    expect(moveGroupBlock(base(), 'g1', 1)).toBeNull();
    expect(moveGroupBlock(base(), 'g1', 3)).toBeNull();
    expect(moveGroupBlock(base(), 'nope', 0)).toBeNull();
  });
  it('gather: non-contiguous members become one block', () => {
    const p = mk([part(0, 'g1'), part(1), part(2, 'g1')], [grp('g1')]);
    expect(xs(moveGroupBlock(p, 'g1', 3)!.params)).toEqual([1, 0, 2]);
  });
  it('a gap inside another group is snapped to its nearest edge, never splitting it', () => {
    const r = moveGroupBlock(base(), 'g1', 5)!; // between the two g2 parts
    expect(membersOf(r.params, 'g2')).toEqual(membersOf(r.params, 'g2').map((v, i, a) => a[0] + i)); // contiguous
    expect(r.gap === 4 || r.gap === 6).toBe(true);
  });
  it('does not touch the input and keeps groups / offsets', () => {
    const p = base(); const snap = JSON.stringify(p);
    const r = moveGroupBlock(p, 'g1', 6)!;
    expect(JSON.stringify(p)).toBe(snap);
    expect(r.params.groups).toEqual(p.groups);
    expect(r.order).toEqual([0, 3, 4, 5, 1, 2]);
  });
  it('groupDropGap: before / after an ungrouped part or another group block', () => {
    const p = base();
    expect(groupDropGap(p, 'g1', { part: 3 }, false)).toBe(3);
    expect(groupDropGap(p, 'g1', { part: 3 }, true)).toBe(4);
    expect(groupDropGap(p, 'g1', { group: 'g2' }, false)).toBe(4);
    expect(groupDropGap(p, 'g1', { group: 'g2' }, true)).toBe(6);
    expect(groupDropGap(p, 'g1', { part: 5 }, true)).toBe(6); // a part of g2 = g2's block
    expect(groupDropGap(p, 'g1', { group: 'g1' }, true)).toBeNull();
    expect(groupDropGap(p, 'g1', { part: 2 }, false)).toBeNull(); // own member
  });
});

describe('selection across undo (index mapping)', () => {
  const snap = (...names: string[]) => historySnap(mk(names.map((n, i) => part(i * 10, undefined, 3, n.split('/')[0] || undefined)).map((q, i) => ({ ...q, x: Number(names[i].split('/')[1] ?? i * 10) }))));
  it('identical lists map to themselves', () => {
    const a = snap('a', 'a', 'a');
    expect(mapPartIndices(a, a)).toEqual([0, 1, 2]);
  });
  it('same type+name parts: undo of a delete in the middle keeps the later ones in place', () => {
    const before = snap('A/0', 'A/1', 'A/2');
    const after = snap('A/0', 'A/2'); // part 1 gone
    expect(mapPartIndices(before, after)).toEqual([0, -1, 1]);
    expect(selectionAfterHistoryMap([2], 2, before, after)).toEqual({ sel: [1], primary: 1 });
    expect(selectionAfterHistoryMap([1], 1, before, after)).toEqual({ sel: [MAIN_SEL], primary: MAIN_SEL });
  });
  it('undo of an insert: the parts behind shift back', () => {
    const before = snap('A/0', 'A/9', 'A/1');
    const after = snap('A/0', 'A/1');
    expect(selectionAfterHistoryMap([0, 2], 2, before, after)).toEqual({ sel: [0, 1], primary: 1 });
  });
  it('reorder of look-alike parts follows each part, not the index', () => {
    const before = snap('A/0', 'A/1', 'A/2');
    const after = snap('A/2', 'A/0', 'A/1');
    expect(mapPartIndices(before, after)).toEqual([1, 2, 0]);
    expect(selectionAfterHistoryMap([0], 0, before, after)).toEqual({ sel: [1], primary: 1 });
  });
  it('in-place edit of the selected part keeps the selection', () => {
    const before = snap('A/0', 'A/1');
    const after = snap('A/0', 'A/5');
    expect(selectionAfterHistoryMap([1], 1, before, after)).toEqual({ sel: [1], primary: 1 });
  });
  it('a retyped part is dropped (never lands on a different object)', () => {
    const a = historySnap(mk([part(0, undefined, 3, 'a')]));
    const p2 = mk([part(0, undefined, 3, 'b')]);
    expect(selectionAfterHistoryMap([0], 0, a, historySnap(p2))).toEqual({ sel: [MAIN_SEL], primary: MAIN_SEL });
  });
  it('main stays, groups follow their id', () => {
    const before = historySnap(mk([part(0, 'g1'), part(1, 'g2')], [grp('g1'), grp('g2')]));
    const after = historySnap(mk([part(1, 'g2')], [grp('g2')]));
    expect(selectionAfterHistoryMap([MAIN_SEL, groupSel(1)], groupSel(1), before, after)).toEqual({ sel: [MAIN_SEL, groupSel(0)], primary: groupSel(0) });
    expect(selectionAfterHistoryMap([groupSel(0)], groupSel(0), before, after)).toEqual({ sel: [MAIN_SEL], primary: MAIN_SEL });
  });
});

describe('group modifier skip notes', () => {
  it('no active mods = nothing skipped; unknown group = nothing', () => {
    const p = mk([part(0, 'g1')], [grp('g1')]);
    expect(skippedForGroup(p, 'g1')).toEqual([]);
    expect(skippedForGroup(p, 'zz')).toEqual([]);
  });
  it('a group stack that explodes the output reports a skipped modifier with its index', () => {
    const mods = Array.from({ length: 6 }, () => ({ ...defaultMod('array'), v: { ...defaultMod('array').v, count: 32, dx: 200, dy: 200, dz: 200 } }));
    const p = mk([part(0, 'g1', 6)], [grp('g1', { mods })]);
    const r = skippedForGroup(p, 'g1');
    expect(r).not.toBeNull();
    expect(r!.length).toBeGreaterThan(0);
    expect(r![0].index).toBeGreaterThanOrEqual(0);
  });
});
