import { describe, expect, it } from 'vitest';
import { defaultParams, generate, normalize } from '../src/gen';
import type { Group, Part, ShapeParams } from '../src/gen/types';
import { groupSel } from '../src/ui/groupSel';
import {
  MAIN_SEL, buildRows, clipboardPayload, decodeClipboard, decodeClipboardG, dropParts, encodeClipboard, encodeClipboardG, groupsOf, inRowOrder, pastePlan,
  pruneSelectionG, rangeSelectRows, remapGroupSel, reshape, selectionAfterHistoryG, structKeys,
} from '../src/ui/outlinerLogic';

const cube = (size: number): ShapeParams => ({ ...defaultParams('BOX'), size });
const part = (x: number, group?: string, size = 3): Part => ({ shape: cube(size), operation: 'UNITE', x, y: 0, z: 0, block: '', repeat: 1, camo: '', ...(group ? { group } : {}) });
const grp = (id: string, over: Partial<Group> = {}): Group => ({ id, operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1, ...over });
const mk = (parts: Part[], groups?: Group[]): ShapeParams => normalize({ ...cube(3), parts, ...(groups ? { groups } : {}) });
const cells = (p: ShapeParams): string => {
  const r = generate(p); const out: string[] = [];
  for (let i = 0; i < r.cells.length; i += 3) out.push(`${r.cells[i]},${r.cells[i + 1]},${r.cells[i + 2]}`);
  return out.sort().join(';');
};
const ids = (rows: { id: number }[]): number[] => rows.map((r) => r.id);

describe('buildRows', () => {
  it('no groups: main then every part', () => {
    expect(ids(buildRows(mk([part(5), part(9)])))).toEqual([MAIN_SEL, 0, 1]);
  });
  it('group row sits at its first member with members indented beneath, in parts order', () => {
    const p = mk([part(1), part(5, 'g1'), part(9), part(13, 'g1')], [grp('g1')]);
    const rows = buildRows(p);
    expect(rows.map((r) => `${r.kind}${r.kind === 'part' ? r.part : r.kind === 'group' ? r.group : ''}:${r.indent}`)).toEqual(['main:0', 'part0:0', 'group0:0', 'part1:1', 'part3:1', 'part2:0']);
    expect(rows[2].id).toBe(groupSel(0));
  });
  it('collapsed groups hide their members', () => {
    const p = mk([part(5, 'g1'), part(9, 'g1'), part(13)], [grp('g1')]);
    expect(ids(buildRows(p, new Set(['g1'])))).toEqual([MAIN_SEL, groupSel(0), 2]);
  });
  it('empty groups come last', () => {
    const p = mk([part(5)], [grp('g1')]);
    // normalize keeps a memberless group; rows still list it
    expect(ids(buildRows(p))).toEqual([MAIN_SEL, 0, groupSel(0)]);
  });
  it('group indices follow groups[] order, not first-member order', () => {
    const p = mk([part(5, 'b'), part(9, 'a')], [grp('a'), grp('b')]);
    expect(ids(buildRows(p))).toEqual([MAIN_SEL, groupSel(1), 0, groupSel(0), 1]);
  });
});

describe('selection helpers', () => {
  const p = mk([part(1), part(5, 'g1'), part(9, 'g1')], [grp('g1')]);
  const rows = buildRows(p);
  it('range selects across a group row in visible order', () => {
    expect(rangeSelectRows(rows, 0, 1)).toEqual([0, groupSel(0), 1]);
    expect(rangeSelectRows(rows, 2, MAIN_SEL)).toEqual([MAIN_SEL, 0, groupSel(0), 1, 2]);
    expect(rangeSelectRows(rows, 99, 1)).toEqual([1]);
  });
  it('orders and splits a selection', () => {
    expect(inRowOrder([2, groupSel(0), MAIN_SEL, 0], rows)).toEqual([MAIN_SEL, 0, groupSel(0), 2]);
    expect(groupsOf([groupSel(2), 1, groupSel(0)])).toEqual([0, 2]);
  });
  it('prunes parts and groups that no longer exist', () => {
    expect(pruneSelectionG([MAIN_SEL, 0, 3, groupSel(0), groupSel(1)], 2, 1)).toEqual([MAIN_SEL, 0, groupSel(0)]);
  });
  it('group selections follow their group by id', () => {
    const a = [grp('a'), grp('b'), grp('c')], b = [grp('a'), grp('c')];
    expect(remapGroupSel([groupSel(2), groupSel(1), 4, MAIN_SEL], a, b)).toEqual([groupSel(1), 4, MAIN_SEL]);
  });
  it('undo that removes the group drops its selection, others stay', () => {
    const before = structKeys(p);
    const after = structKeys(mk([part(1), part(5), part(9)]));
    expect(selectionAfterHistoryG([groupSel(0), 0], groupSel(0), before, after)).toEqual({ sel: [0], primary: 0 });
    expect(selectionAfterHistoryG([groupSel(0)], groupSel(0), before, after)).toEqual({ sel: [MAIN_SEL], primary: MAIN_SEL });
  });
  it('unchanged structure keeps everything', () => {
    const k = structKeys(p);
    expect(selectionAfterHistoryG([groupSel(0), 2], 2, k, k)).toEqual({ sel: [groupSel(0), 2], primary: 2 });
  });
  it('a renamed group id counts as a different group', () => {
    const before = structKeys(p);
    const after = structKeys(mk([part(1), part(5, 'zz'), part(9, 'zz')], [grp('zz')]));
    expect(selectionAfterHistoryG([groupSel(0)], groupSel(0), before, after).primary).toBe(MAIN_SEL);
  });
});

describe('dropParts', () => {
  it('moves into a group keeping cells; labels stay with the parts', () => {
    const p = mk([part(1), part(5, 'g1'), part(9)], [grp('g1', { x: 2 })]);
    const r = dropParts(p, [2], 2, 'g1')!;
    expect(r.created).toEqual([2]);
    expect(r.params.parts[2]).toMatchObject({ group: 'g1', x: 7 });
    expect(cells(normalize(r.params))).toBe(cells(p));
  });
  it('moves out to the root and reorders', () => {
    const p = mk([part(1), part(5, 'g1'), part(9, 'g1')], [grp('g1', { x: 2 })]);
    const r = dropParts(p, [2], 0, undefined)!;
    expect(r.created).toEqual([0]);
    expect(r.params.parts[0]).toMatchObject({ x: 11 });
    expect(r.params.parts[0].group).toBeUndefined();
    expect(cells(normalize(r.params))).toBe(cells(p));
  });
  it('moving the last member out removes the empty group', () => {
    const p = mk([part(5, 'g1')], [grp('g1')]);
    const r = dropParts(p, [0], 1, undefined)!;
    expect(r.params.groups).toBeUndefined();
  });
  it('is a no-op when nothing changes', () => {
    const p = mk([part(1), part(5, 'g1')], [grp('g1')]);
    expect(dropParts(p, [1], 1, 'g1')).toBeNull();
    expect(dropParts(p, [0], 1, undefined)).toBeNull();
    expect(dropParts(p, [0], 0, 'missing')).toBeNull();
    expect(dropParts(p, [], 0, undefined)).toBeNull();
  });
  it('reorder inside a group is allowed', () => {
    const p = mk([part(1, 'g1'), part(5, 'g1'), part(9, 'g1')], [grp('g1')]);
    const r = dropParts(p, [2], 0, 'g1')!;
    expect(r.params.parts.map((q) => q.x)).toEqual([9, 1, 5]);
    expect(r.created).toEqual([0]);
  });
});

describe('clipboard', () => {
  const p = mk([part(1), part(5, 'g1'), part(9, 'g1'), part(13, 'g2')], [grp('g1', { x: 3, mirror: { x: 0 } }), grp('g2', { x: 1 })]);
  it('a selected group brings its members and itself', () => {
    const c = clipboardPayload(p, [groupSel(0)]);
    expect(c.parts.map((q) => q.x)).toEqual([5, 9]);
    expect(c.groups.map((g) => g.id)).toEqual(['g1']);
  });
  it('all members selected also brings the group; a partial pick leaves the group and keeps world position', () => {
    expect(clipboardPayload(p, [1, 2]).groups.map((g) => g.id)).toEqual(['g1']);
    const part1 = clipboardPayload(p, [1]);
    expect(part1.groups).toEqual([]);
    expect(part1.parts[0]).toMatchObject({ x: 8 });
    expect(part1.parts[0].group).toBeUndefined();
  });
  it('round trips with groups', () => {
    const c = clipboardPayload(p, [groupSel(0), 0]);
    const back = decodeClipboardG(encodeClipboardG(c.parts, c.groups))!;
    expect(back.parts.map((q) => [q.x, q.group])).toEqual([[1, undefined], [5, 'g1'], [9, 'g1']]);
    expect(back.groups).toHaveLength(1);
    expect(back.groups[0]).toMatchObject({ id: 'g1', x: 3, mirror: { x: 0 } });
  });
  it('stays backward compatible: no groups writes the old array form, and old text decodes', () => {
    const parts = [part(2), part(4)];
    const text = encodeClipboardG(parts, []);
    expect(text).toBe(encodeClipboard(parts));
    expect(decodeClipboard(text)).toHaveLength(2);
    expect(decodeClipboardG(text)!.groups).toEqual([]);
    expect(decodeClipboardG(encodeClipboard(parts))!.parts).toHaveLength(2);
    expect(decodeClipboardG('hello')).toBeNull();
  });
  it('an older build ignores the new object form instead of misreading it', () => {
    const c = clipboardPayload(p, [groupSel(0)]);
    expect(decodeClipboard(encodeClipboardG(c.parts, c.groups))).toBeNull();
  });
  it('drops member ids with no matching group', () => {
    const text = encodeClipboardG([part(5, 'ghost')], [grp('real')]);
    const back = decodeClipboardG(text)!;
    expect(back.parts[0].group).toBeUndefined();
  });
});

describe('pastePlan', () => {
  it('re-ids pasted groups so they never collide', () => {
    const p = mk([part(1, 'g1')], [grp('g1')]);
    const plan = pastePlan(p, [part(5, 'g1')], [grp('g1', { name: 'W' })], 1);
    expect(plan.groups).toHaveLength(1);
    expect(plan.groups[0].id).toBe('g2');
    expect(plan.parts[0]).toMatchObject({ group: 'g2', x: 6 });
    expect(plan.created).toEqual([1]);
  });
  it('shares one new group between its members', () => {
    const plan = pastePlan(mk([part(1)]), [part(5, 'x'), part(9, 'x')], [grp('x')], 1);
    expect(plan.groups).toHaveLength(1);
    expect(plan.parts.map((q) => q.group)).toEqual([plan.groups[0].id, plan.groups[0].id]);
  });
  it('at the group cap members paste ungrouped at their world position', () => {
    const gs = Array.from({ length: 8 }, (_, i) => grp(`g${i + 1}`));
    const p = mk([part(1, 'g1')], gs);
    const plan = pastePlan(p, [part(5, 'x')], [grp('x', { x: 4 })], 0);
    expect(plan.groups).toEqual([]);
    expect(plan.parts[0].group).toBeUndefined();
    expect(plan.parts[0].x).toBe(9);
  });
  it('is limited by free part slots', () => {
    const p = mk(Array.from({ length: 15 }, (_, i) => part(i * 4)));
    const plan = pastePlan(p, [part(1), part(2), part(3)], [], 1);
    expect(plan.fit).toBe(1);
    expect(plan.parts).toHaveLength(1);
  });
});

describe('reshape keeps groups on the main shape', () => {
  it('main keeps its groups, parts do not get any', () => {
    const p = mk([part(5, 'g1')], [grp('g1')]);
    expect(reshape(p, 'SPHERE', true).groups).toEqual(p.groups);
    expect(reshape(p, 'SPHERE', false).groups).toBeUndefined();
  });
});
