import { beforeEach, describe, expect, it } from 'vitest';
import { defaultParams, generate, normalize } from '../src/gen';
import { expandInstances, instanceIssues, isDerivedPart, resolveInstances, resolvedPartCount } from '../src/gen/instances';
import type { Group, Part, ShapeParams } from '../src/gen/types';
import { paramsFromJson, paramsToJson, paramsToShareCode, webOnlyWarning } from '../src/io';
import { decodeShape, encodeShape } from '../src/io/presets';
import { resolveGroupPick, groupModeBlockReason } from '../src/ui/gizmoLogic';
import { moveToGroup } from '../src/ui/groupOps';
import { groupSel } from '../src/ui/groupSel';
import { createInstance, instanceBlocker, instanceCount, instanceName, isInstance, makeUnique, originalOf } from '../src/ui/instanceOps';
import { MAIN_SEL, buildRows, clipboardPayload, decodeClipboard, encodeClipboard } from '../src/ui/outlinerLogic';
import { Store, decodeShare, defaultProject, deserialize, encodeShare, snapshot } from '../src/ui/store';

// minimal localStorage for node (the Store saves through it)
const mem = new Map<string, string>();
(globalThis as unknown as { localStorage: Storage }).localStorage = {
  getItem: (k: string) => mem.get(k) ?? null,
  setItem: (k: string, v: string) => { mem.set(k, String(v)); },
  removeItem: (k: string) => { mem.delete(k); },
  clear: () => mem.clear(),
  key: () => null,
  get length() { return mem.size; },
} as Storage;
beforeEach(() => mem.clear());

const shape = (type: 'BOX' | 'SPHERE', size: number, values: Record<string, number> = {}): ShapeParams => {
  const d = defaultParams(type);
  return { ...d, size, values: { ...d.values, ...values } };
};
const part = (x: number, over: Partial<Part> = {}, s: ShapeParams = shape('BOX', 3)): Part =>
  ({ shape: s, operation: 'UNITE', x, y: 0, z: 0, block: '', repeat: 1, camo: '', ...over });
const grp = (id: string, over: Partial<Group> = {}): Group => ({ id, operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1, ...over });
const mk = (parts: Part[], groups?: Group[]): ShapeParams => normalize({ ...shape('BOX', 3), parts, ...(groups ? { groups } : {}) });
const cells = (p: ShapeParams): string => {
  const r = generate(p); const out: string[] = [];
  for (let i = 0; i < r.cells.length; i += 3) out.push(`${r.cells[i]},${r.cells[i + 1]},${r.cells[i + 2]}`);
  return out.sort().join(';');
};
/** params with every link removed, for comparing against hand-made copies */
const plain = (p: ShapeParams): ShapeParams => normalize({
  ...p,
  parts: p.parts.map((q) => { const c = { ...q }; delete c.id; delete c.instanceOf; return c; }),
  ...(p.groups ? { groups: p.groups.map((g) => { const c = { ...g }; delete c.instanceOf; return c; }) } : {}),
});

describe('resolveInstances: part instances', () => {
  it('returns its input untouched when nothing is linked', () => {
    const p = mk([part(5)]);
    expect(resolveInstances(p)).toBe(p);
  });

  it('copies the original definition and keeps the instance own transform', () => {
    const src = part(5, { id: 'a', block: 'minecraft:stone', camo: 'minecraft:dirt' }, shape('SPHERE', 6));
    const inst = part(20, { instanceOf: 'a', operation: 'SUBTRACT', repeat: 3, y: 4 }, { ...shape('BOX', 4, { rotate_y: 90 }), name: 'Copy', hidden: true });
    const p = mk([src, inst]);
    const q = p.parts[1];
    expect(q.shape.type).toBe('SPHERE');
    expect(q.block).toBe('minecraft:stone');
    expect(q.camo).toBe('minecraft:dirt');
    expect(q).toMatchObject({ x: 20, y: 4, operation: 'SUBTRACT', repeat: 3, instanceOf: 'a' });
    expect(q.shape.size).toBe(4);
    expect(q.shape.name).toBe('Copy');
    expect(q.shape.hidden).toBe(true);
    if ('rotate_y' in q.shape.values) expect(q.shape.values.rotate_y).toBe(90);
  });

  it('edits to the original flow into the instance', () => {
    const p = mk([part(5, { id: 'a' }, shape('BOX', 3)), part(20, { instanceOf: 'a' })]);
    const edited = structuredClone(p);
    edited.parts[0].shape = shape('SPHERE', 3);
    edited.parts[0].block = 'minecraft:oak_planks';
    const n = normalize(edited);
    expect(n.parts[1].shape.type).toBe('SPHERE');
    expect(n.parts[1].block).toBe('minecraft:oak_planks');
  });

  it('is idempotent', () => {
    const p = mk([part(5, { id: 'a' }, shape('SPHERE', 5)), part(20, { instanceOf: 'a' })]);
    expect(normalize(p)).toEqual(p);
    expect(resolveInstances(p)).toEqual(p);
  });

  it('shortens chains to the original', () => {
    const p = mk([part(5, { id: 'a' }), part(10, { id: 'b', instanceOf: 'a' }), part(15, { instanceOf: 'b' })]);
    expect(p.parts[2].instanceOf).toBe('a');
    expect(p.parts[1].instanceOf).toBe('a');
  });

  it('repairs a cycle: the first one becomes the original', () => {
    const p = mk([part(5, { id: 'a', instanceOf: 'b' }), part(10, { id: 'b', instanceOf: 'a' })]);
    expect(p.parts[0].instanceOf).toBeUndefined();
    expect(p.parts[1].instanceOf).toBe('a');
  });

  it('repairs a link to a missing original without throwing: the first instance takes over the id', () => {
    const p = mk([part(5, { instanceOf: 'gone' }, shape('SPHERE', 5)), part(10, { instanceOf: 'gone' })]);
    expect(p.parts[0].instanceOf).toBeUndefined();
    expect(p.parts[0].id).toBe('gone');
    expect(p.parts[1].instanceOf).toBe('gone');
    expect(p.parts[1].shape.type).toBe('SPHERE');
  });

  it('drops a duplicate part id (a copy of an original is a plain part)', () => {
    const p = mk([part(5, { id: 'a' }), part(10, { id: 'a' })]);
    expect(p.parts[0].id).toBe('a');
    expect(p.parts[1].id).toBeUndefined();
  });

  it('ignores malformed ids and links', () => {
    const p = mk([part(5, { id: 'bad id!' }), part(10, { instanceOf: 'x'.repeat(40) })]);
    expect(p.parts[0].id).toBeUndefined();
    expect(p.parts[1].instanceOf).toBeUndefined();
  });
});

describe('resolveInstances: group instances', () => {
  const base = (): ShapeParams => mk(
    [part(5, { group: 'g1' }), part(9, { group: 'g1', operation: 'SUBTRACT' }, shape('SPHERE', 2)), part(30)],
    [grp('g1', { name: 'Tower', mods: [] }), grp('g2', { instanceOf: 'g1', x: 40, rx: 90 })],
  );

  it('makes member copies with the same relative offsets, appended at the end', () => {
    const p = base();
    expect(p.parts).toHaveLength(5);
    expect(p.parts[2].x).toBe(30);
    expect(p.parts[3]).toMatchObject({ group: 'g2', x: 5 });
    expect(p.parts[4]).toMatchObject({ group: 'g2', x: 9, operation: 'SUBTRACT' });
    expect(p.parts[4].shape.type).toBe('SPHERE');
    expect(p.groups![1]).toMatchObject({ id: 'g2', instanceOf: 'g1', x: 40, rx: 90 });
    expect(isDerivedPart(p, 3)).toBe(true);
    expect(isDerivedPart(p, 0)).toBe(false);
  });

  it('member edits of the original flow into the instance; removed members disappear', () => {
    const p = base();
    const e = structuredClone(p);
    e.parts[0].x = 7;
    const n = normalize(e);
    expect(n.parts[3].x).toBe(7);
    const r = structuredClone(n);
    r.parts.splice(1, 1);
    const m = normalize(r);
    expect(m.parts.filter((q) => q.group === 'g2')).toHaveLength(1);
    expect(m.parts).toHaveLength(3);
  });

  it('the instance group follows the original mods', () => {
    const p = base();
    const e = structuredClone(p);
    e.groups![0].mods = [{ type: 'HOLLOW', enabled: true, values: {} } as never];
    const n = normalize(e);
    expect(JSON.stringify(n.groups![1].mods)).toBe(JSON.stringify(n.groups![0].mods));
  });

  it('never goes past the part cap and reports the missing members', () => {
    const parts = Array.from({ length: 10 }, (_, i) => part(i * 4, { group: 'g1' }));
    const p = mk(parts, [grp('g1'), grp('g2', { instanceOf: 'g1' })]);
    expect(p.parts).toHaveLength(16);
    expect(instanceIssues(p)).toEqual([{ group: 'g2', missing: 4 }]);
    expect(resolvedPartCount(p)).toBe(20);
  });

  it('a deleted original group: the first instance takes over and keeps its members', () => {
    const p = base();
    const e = structuredClone(p);
    e.parts = e.parts.filter((q) => q.group !== 'g1');
    e.groups = e.groups!.filter((g) => g.id !== 'g1');
    const n = normalize(e);
    expect(n.groups![0].instanceOf).toBeUndefined();
    expect(n.parts.filter((q) => q.group === 'g2')).toHaveLength(2);
  });

  it('links among groups: chains shortened, cycles repaired', () => {
    const p = mk([part(5, { group: 'g1' })], [grp('g1'), grp('g2', { instanceOf: 'g1' }), grp('g3', { instanceOf: 'g2' })]);
    expect(p.groups![2].instanceOf).toBe('g1');
    const c = mk([part(5, { group: 'g1' })], [grp('g1', { instanceOf: 'g2' }), grp('g2', { instanceOf: 'g1' })]);
    expect(c.groups![0].instanceOf).toBeUndefined();
    expect(c.groups![1].instanceOf).toBe('g1');
  });
});

describe('expandInstances and mod export', () => {
  const linked = (): ShapeParams => mk(
    [part(5, { id: 'a' }, shape('SPHERE', 4)), part(20, { instanceOf: 'a', y: 3 }), part(40, { group: 'g1' })],
    [grp('g1'), grp('g2', { instanceOf: 'g1', x: 10 })],
  );

  it('drops every link and gives the same cells as hand-made copies', () => {
    const p = linked();
    const e = expandInstances(p);
    expect(e.parts.every((q) => q.id === undefined && q.instanceOf === undefined)).toBe(true);
    expect(e.groups!.every((g) => g.instanceOf === undefined)).toBe(true);
    expect(cells(e)).toBe(cells(p));
    expect(cells(e)).toBe(cells(plain(p)));
  });

  it('design json and EBS1 carry no links', () => {
    const p = linked();
    const json = paramsToJson(p);
    expect(json).not.toMatch(/instanceOf/);
    expect(json).not.toMatch(/"id":"a"/);
    const back = paramsFromJson(json);
    expect(back.parts).toHaveLength(p.parts.length);
    expect(back.parts.every((q) => q.instanceOf === undefined && q.id === undefined)).toBe(true);
    expect(cells(back)).toBe(cells(p));
    expect(cells(paramsFromJson(paramsToShareCode(p)))).toBe(cells(p));
  });

  it('webOnlyWarning notes the expansion only when there are instances', () => {
    expect(webOnlyWarning(linked())).toMatch(/plain copies/);
    expect(webOnlyWarning(mk([part(5)]))).not.toMatch(/plain copies/);
  });
});

describe('project formats keep the links', () => {
  const p = mk([part(5, { id: 'a' }, shape('SPHERE', 4)), part(20, { instanceOf: 'a' }), part(40, { group: 'g1' })], [grp('g1'), grp('g2', { instanceOf: 'g1' })]);

  it('encodeShape / decodeShape round-trip', () => {
    const back = normalize(decodeShape(encodeShape(p)));
    expect(back).toEqual(p);
  });

  it('snapshot, serialize and share codes round-trip', () => {
    const proj = { ...defaultProject(), params: p };
    expect(deserialize(snapshot(proj)).params).toEqual(p);
    expect(decodeShare(encodeShare(proj)).params).toEqual(p);
  });

  it('omits the fields when unset and old files still load', () => {
    const plainP = mk([part(5)]);
    const enc = JSON.stringify(encodeShape(plainP));
    expect(enc).not.toMatch(/instanceOf|"id"/);
    expect(normalize(decodeShape(JSON.parse(enc)))).toEqual(plainP);
  });

  it('clipboard keeps the links', () => {
    const back = decodeClipboard(encodeClipboard(p.parts.slice(0, 2)))!;
    expect(back[0].id).toBe('a');
    expect(back[1].instanceOf).toBe('a');
  });
});

describe('instanceOps', () => {
  it('names an instance after its original', () => {
    expect(instanceName('Tower')).toBe('Tower (instance)');
    expect(instanceName('x'.repeat(60)).length).toBeLessThanOrEqual(40);
  });

  it('creates a part instance right after the part, offset, with a link and an id on the original', () => {
    const p = mk([part(5, {}, shape('SPHERE', 4)), part(30)]);
    const res = createInstance(p, 0, 'Part 1 (instance)');
    if ('error' in res) throw new Error(res.error);
    expect(res.id).toBe(1);
    expect(res.label).toBe('Duplicate as instance');
    const n = normalize(res.params);
    expect(n.parts).toHaveLength(3);
    expect(n.parts[0].id).toBeDefined();
    expect(n.parts[1]).toMatchObject({ instanceOf: n.parts[0].id, x: 7 });
    expect(n.parts[1].shape.name).toBe('Part 1 (instance)');
    expect(n.parts[2].x).toBe(30);
    expect(isInstance(n, 1)).toBe(true);
    expect(originalOf(n, 1)).toBe(0);
    expect(instanceCount(n, 0)).toBe(1);
    expect(p.parts).toHaveLength(2);
  });

  it('an instance of an instance links to the original', () => {
    const p = mk([part(5, { id: 'a' }), part(20, { instanceOf: 'a' })]);
    const res = createInstance(p, 1, 'again');
    if ('error' in res) throw new Error(res.error);
    expect(normalize(res.params).parts[2]).toMatchObject({ instanceOf: 'a', x: 22 });
  });

  it('creates a group instance and its member copies', () => {
    const p = mk([part(5, { group: 'g1' }), part(9, { group: 'g1' })], [grp('g1', { name: 'Tower' })]);
    const res = createInstance(p, groupSel(0), 'Tower (instance)');
    if ('error' in res) throw new Error(res.error);
    expect(res.id).toBe(groupSel(1));
    expect(res.label).toBe('Duplicate group as instance');
    const n = normalize(res.params);
    expect(n.groups![1]).toMatchObject({ instanceOf: 'g1', x: 2, name: 'Tower (instance)' });
    expect(n.parts.filter((q) => q.group === n.groups![1].id)).toHaveLength(2);
    expect(instanceCount(n, groupSel(0))).toBe(1);
    expect(originalOf(n, groupSel(1))).toBe(groupSel(0));
  });

  it('copies only main geometry and links new instances back to main after a project round trip', () => {
    const p = mk([part(12)]);
    p.values.rotate_y = 90;
    const copied = clipboardPayload(p, [MAIN_SEL]).parts;
    expect(copied).toHaveLength(1);
    expect(copied[0].shape.parts).toHaveLength(0);
    expect(copied[0].shape.values.rotate_y).toBe(0);
    const result = createInstance(p, MAIN_SEL, 'Linked main');
    if ('error' in result) throw Error(result.error);
    const n = decodeShape(encodeShape(normalize(result.params)));
    expect(originalOf(n, result.id)).toBe(MAIN_SEL);
    expect(instanceCount(n, MAIN_SEL)).toBe(1);
    n.hollow = true;
    expect(normalize(n).parts[result.id].shape.hollow).toBe(true);
    expect(expandInstances(n).parts[result.id].instanceOf).toBeUndefined();
  });

  it('keeps local instance scale through source edits, save/load, export and make unique', () => {
    const p = mk([part(2, { group: 'g1' })], [grp('g1'), grp('g2', { x: 20, instanceOf: 'g1', instanceScale: [2, 1, 1] })]);
    const n = decodeShape(encodeShape(p));
    n.groups![0].mods = [{ kind: 'mirror', on: true, v: { x: 1 } }];
    const updated = normalize(n);
    const stack = updated.groups![1].mods!;
    expect(stack.map(m => m.kind)).toEqual(['mirror', 'stretch']);
    expect(stack[1].v.x).toBe(2);
    expect(normalize(updated)).toEqual(updated);
    const exported = expandInstances(updated);
    expect(exported.groups![1].instanceScale).toBeUndefined();
    expect(cells(exported)).toBe(cells(updated));
    expect(normalize(makeUnique(updated, groupSel(1))!).groups![1].mods).toEqual(stack);
  });

  it('deleting the source preserves differently scaled copies', () => {
    const p = mk([part(0, { group: 'g1' })], [
      grp('g1'), grp('g2', { instanceOf: 'g1', instanceScale: [2, 1, 1] }),
      grp('g3', { instanceOf: 'g1', instanceScale: [1, 3, 1] }),
    ]);
    const copies = normalize({ ...p, groups: p.groups!.slice(1), parts: p.parts.filter(q => q.group !== 'g1') });
    expect(copies.groups!.map(g => g.mods)).toEqual(p.groups!.slice(1).map(g => g.mods));
    expect(normalize(copies)).toEqual(copies);
  });

  it('blocks at the caps, with no selection and on derived parts', () => {
    const full = mk(Array.from({ length: 16 }, (_, i) => part(i * 4)));
    expect('error' in createInstance(full, 0, 'x')).toBe(true);
    expect(instanceBlocker(full, -1)).toMatch(/main shape/);
    const roomy = mk(Array.from({ length: 10 }, (_, i) => part(i * 4, { group: 'g1' })), [grp('g1')]);
    const res = createInstance(roomy, groupSel(0), 'x');
    expect('error' in res && res.error).toMatch(/Not enough room/);
    const g = mk([part(5, { group: 'g1' })], [grp('g1'), grp('g2', { instanceOf: 'g1' })]);
    expect(instanceBlocker(g, 1)).toMatch(/instance the group/);
    const eight = mk([part(5, { group: 'g0' })], Array.from({ length: 8 }, (_, i) => grp(`g${i}`)));
    expect(instanceBlocker(eight, groupSel(0))).toMatch(/limit/);
  });

  it('make unique keeps the current content and drops the link', () => {
    const p = mk([part(5, { id: 'a' }, shape('SPHERE', 4)), part(20, { instanceOf: 'a' })]);
    const u = normalize(makeUnique(p, 1)!);
    expect(u.parts[1].instanceOf).toBeUndefined();
    expect(u.parts[1].shape.type).toBe('SPHERE');
    expect(cells(u)).toBe(cells(p));
    expect(makeUnique(p, 0)).toBeNull();
    const g = mk([part(5, { group: 'g1' })], [grp('g1'), grp('g2', { instanceOf: 'g1' })]);
    const ug = normalize(makeUnique(g, groupSel(1))!);
    expect(ug.groups![1].instanceOf).toBeUndefined();
    expect(ug.parts.filter((q) => q.group === 'g2')).toHaveLength(1);
    expect(isDerivedPart(ug, 1)).toBe(false);
  });
});

describe('UI logic around instance groups', () => {
  const p = mk([part(5, { group: 'g1' }), part(30)], [grp('g1'), grp('g2', { instanceOf: 'g1' })]);

  it('outliner rows hide the members of an instance group', () => {
    const rows = buildRows(p);
    expect(rows.filter((r) => r.kind === 'group')).toHaveLength(2);
    expect(rows.some((r) => r.kind === 'part' && r.part === 2)).toBe(false);
  });

  it('parts cannot be moved into an instance group', () => {
    expect(moveToGroup(p, [1], 'g2')).toBe(p);
  });

  it('a click on a member copy selects the instance group', () => {
    expect(resolveGroupPick(p, 2, -1, '0,0,0', null).sel).toBe(groupSel(1));
    expect(resolveGroupPick(p, 2, groupSel(1), '0,0,0', '0,0,0').sel).toBe(groupSel(1));
  });

  it('scale works on an instance group too (through instanceScale)', () => {
    expect(groupModeBlockReason('scale', true)).toBeNull();
    expect(groupModeBlockReason('scale')).toBeNull();
    expect(groupModeBlockReason('move', true)).toBeNull();
  });
});

describe('store', () => {
  it('creating an instance is one undo step with a label, and undo removes it', () => {
    const s = new Store(defaultProject());
    s.update((pr) => { pr.params = mk([part(5)]); }, { label: 'setup' });
    const res = createInstance(s.state.params, 0, 'Part 1 (instance)');
    if ('error' in res) throw new Error(res.error);
    s.update((pr) => { pr.params = res.params; }, { label: res.label });
    expect(s.state.params.parts).toHaveLength(2);
    expect(s.undoLabel).toBe('Duplicate as instance');
    s.undo();
    expect(s.state.params.parts).toHaveLength(1);
  });
});
