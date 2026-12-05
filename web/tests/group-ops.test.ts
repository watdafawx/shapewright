import { describe, expect, it } from 'vitest';
import { defaultParams, generate, normalize } from '../src/gen';
import type { Group, Part, ShapeParams } from '../src/gen/types';
import {
  deleteGroup, duplicateGroup, groupBlocker, groupParts, membersOf, moveToGroup, pruneEmptyGroups, remapGroupIndices, removeFromGroup, setGroup, ungroup,
} from '../src/ui/groupOps';

const cube = (size: number): ShapeParams => ({ ...defaultParams('BOX'), size });
const part = (x: number, group?: string, size = 3, op: Part['operation'] = 'UNITE'): Part =>
  ({ shape: cube(size), operation: op, x, y: 0, z: 0, block: '', repeat: 1, camo: '', ...(group ? { group } : {}) });
const grp = (id: string, over: Partial<Group> = {}): Group => ({ id, operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1, ...over });
const mk = (parts: Part[], groups?: Group[]): ShapeParams => normalize({ ...cube(3), parts, ...(groups ? { groups } : {}) });
const cells = (p: ShapeParams): string => {
  const r = generate(p); const out: string[] = [];
  for (let i = 0; i < r.cells.length; i += 3) out.push(`${r.cells[i]},${r.cells[i + 1]},${r.cells[i + 2]}`);
  return out.sort().join(';');
};

describe('groupParts / ungroup', () => {
  it('grouping a plain set of parts keeps the generated cells', () => {
    const p = mk([part(5), part(10), part(15)]);
    const res = groupParts(p, [0, 1])!;
    expect(res.params.groups).toHaveLength(1);
    expect(res.params.groups![0]).toMatchObject({ id: res.groupId, name: 'Group 1', operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1 });
    expect(membersOf(res.params, res.groupId)).toEqual([0, 1]);
    expect(res.params.parts[2].group).toBeUndefined();
    expect(cells(normalize(res.params))).toBe(cells(p));
  });
  it('does not touch its input', () => {
    const p = mk([part(5)]);
    const snap = JSON.stringify(p);
    groupParts(p, [0]);
    expect(JSON.stringify(p)).toBe(snap);
  });
  it('refuses with no parts or at the group cap', () => {
    const p = mk([part(5)]);
    expect(groupParts(p, [])).toBeNull();
    expect(groupParts(p, [7])).toBeNull();
    expect(groupBlocker(p, [0])).toBe('');
    const many = mk(Array.from({ length: 9 }, (_, i) => part(i * 4, i < 8 ? `g${i}` : undefined)), Array.from({ length: 8 }, (_, i) => grp(`g${i}`)));
    expect(many.groups).toHaveLength(8);
    expect(groupParts(many, [8])).toBeNull();
    expect(groupBlocker(many, [8])).toMatch(/limit/);
  });
  it('picks unique ids and names', () => {
    const p = mk([part(5, 'g1'), part(9)], [grp('g1', { name: 'Group 2' })]);
    const res = groupParts(p, [1])!;
    expect(res.groupId).toBe('g2');
    expect(res.name).toBe('Group 3');
  });
  it('ungroup keeps world positions even with an offset', () => {
    const p = mk([part(5, 'g1'), part(10, 'g1')], [grp('g1', { x: 4, y: 1 })]);
    const flat = ungroup(p, 'g1');
    expect(flat.groups).toBeUndefined();
    expect(flat.parts.map((q) => [q.x, q.y, q.group])).toEqual([[9, 1, undefined], [14, 1, undefined]]);
    expect(cells(normalize(flat))).toBe(cells(p));
  });
  it('group then ungroup is the identity on cells', () => {
    const p = mk([part(5), part(10, undefined, 3, 'SUBTRACT')]);
    const back = ungroup(groupParts(p, [0, 1])!.params, 'g1');
    expect(cells(normalize(back))).toBe(cells(p));
    expect(back.parts.map((q) => q.group)).toEqual([undefined, undefined]);
  });
});

describe('delete / duplicate', () => {
  it('deleteGroup removes members and the group', () => {
    const p = mk([part(5, 'g1'), part(9), part(12, 'g1')], [grp('g1')]);
    const d = deleteGroup(p, 'g1');
    expect(d.parts).toHaveLength(1);
    expect(d.groups).toBeUndefined();
    expect(deleteGroup(p, 'nope')).toBe(p);
  });
  it('duplicateGroup copies members, offsets +2 x and names it', () => {
    const p = mk([part(5, 'g1'), part(9, 'g1')], [grp('g1', { name: 'Wing', mirror: { x: 0 } })]);
    const r = duplicateGroup(p, 'g1')!;
    expect(r.copied).toBe(2);
    expect(r.params.parts).toHaveLength(4);
    expect(r.params.groups![1]).toMatchObject({ id: r.groupId, name: 'Wing copy', x: 2, mirror: { x: 0 } });
    expect(membersOf(r.params, r.groupId)).toEqual([2, 3]);
    expect(r.params.groups![0].x).toBe(0);
  });
  it('duplicateGroup is all or nothing at the 16 part cap', () => {
    const parts = Array.from({ length: 14 }, (_, i) => part(i * 4, 'g1'));
    const p = mk(parts, [grp('g1')]);
    expect(duplicateGroup(p, 'g1')).toBeNull();
    const eight = mk(Array.from({ length: 8 }, (_, i) => part(i * 4, 'g1')), [grp('g1')]);
    const r = duplicateGroup(eight, 'g1')!;
    expect(r.copied).toBe(8);
    expect(r.params.parts).toHaveLength(16);
    const full = mk(Array.from({ length: 16 }, (_, i) => part(i * 4, 'g1')), [grp('g1')]);
    expect(duplicateGroup(full, 'g1')).toBeNull();
  });
  it('duplicateGroup refuses at the group cap', () => {
    const gs = Array.from({ length: 8 }, (_, i) => grp(`g${i + 1}`));
    const p = mk([part(5, 'g1')], gs);
    expect(duplicateGroup(p, 'g1')).toBeNull();
  });
});

describe('join / leave keep the world position', () => {
  it('moveToGroup and removeFromGroup round-trip the cells', () => {
    const p = mk([part(5), part(10, 'g1')], [grp('g1', { x: 3 })]);
    const joined = moveToGroup(p, [0], 'g1');
    expect(joined.parts[0]).toMatchObject({ group: 'g1', x: 2 });
    expect(cells(normalize(joined))).toBe(cells(p));
    const left = removeFromGroup(joined, [0]);
    expect(left.parts[0].group).toBeUndefined();
    expect(left.parts[0].x).toBe(5);
    expect(cells(normalize(left))).toBe(cells(p));
  });
  it('moving between two offset groups keeps the position', () => {
    const p = mk([part(4, 'a'), part(20, 'b')], [grp('a', { x: 1 }), grp('b', { x: 7, y: 2 })]);
    const m = moveToGroup(p, [0], 'b');
    expect(m.parts[0]).toMatchObject({ group: 'b', x: -2, y: -2 });
    expect(cells(normalize(m))).toBe(cells(p));
  });
  it('a group left empty disappears', () => {
    const p = mk([part(5, 'g1')], [grp('g1', { x: 2 })]);
    const out = removeFromGroup(p, [0]);
    expect(out.groups).toBeUndefined();
    expect(out.parts[0].x).toBe(7);
    expect(pruneEmptyGroups(p)).toBe(p);
  });
  it('no-ops return the same object', () => {
    const p = mk([part(5, 'g1'), part(8)], [grp('g1')]);
    expect(moveToGroup(p, [0], 'g1')).toBe(p);
    expect(removeFromGroup(p, [1])).toBe(p);
    expect(moveToGroup(p, [1], 'missing')).toBe(p);
  });
});

describe('setGroup and index remap', () => {
  it('patches and clears fields', () => {
    const p = mk([part(5, 'g1')], [grp('g1', { mirror: { x: 0 } })]);
    const a = setGroup(p, 'g1', { x: 6, hidden: true, mirror: undefined, name: 'Wing' });
    expect(a.groups![0]).toMatchObject({ x: 6, hidden: true, name: 'Wing' });
    expect(a.groups![0].mirror).toBeUndefined();
    expect(p.groups![0].x).toBe(0);
    expect(setGroup(p, 'nope', { x: 1 })).toBe(p);
  });
  it('remapGroupIndices follows groups by id', () => {
    const before = [grp('a'), grp('b'), grp('c')];
    const after = [grp('a'), grp('c')];
    expect(remapGroupIndices([0, 1, 2], before, after)).toEqual([0, 1]);
  });
});
