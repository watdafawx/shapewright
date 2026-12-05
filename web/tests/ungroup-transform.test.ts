// Ungrouping a group that does something (offset, rotation, mirror, repeat, operation) keeps the build; what the members cannot
// take over is reported in `lost`, and bakeGroup keeps it as one sculpt. Every check compares real generate() output.

import { describe, expect, it } from 'vitest';
import { bakeShape, defaultParams, generate, normalize } from '../src/gen';
import { MAX_PARTS } from '../src/gen/params';
import type { Group, Operation, Part, ShapeParams } from '../src/gen/types';
import {
  bakeGroup, bakeProbe, cellBlocksOfGrid, cellsOfGrid, duplicateBlocker, duplicateCapacity, duplicateGroup, membersOf, moveToGroup, planUngroup, removeFromGroup,
  ungroup, ungroupNeedsBounds, type MemberBounds,
} from '../src/ui/groupOps';

const shape = (type: string, size: number, v: Record<string, number> = {}): ShapeParams => normalize({ ...defaultParams(type), size, values: { ...defaultParams(type).values, ...v } });
const part = (s: ShapeParams, x: number, y: number, z: number, over: Partial<Part> = {}): Part =>
  ({ shape: s, operation: 'UNITE', x, y, z, block: '', repeat: 1, camo: '', ...over });
const grp = (id: string, over: Partial<Group> = {}): Group => ({ id, operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1, ...over });
const mk = (parts: Part[], groups: Group[], main: ShapeParams = shape('BOX', 3)): ShapeParams => normalize({ ...main, parts, groups });
const inGroup = (p: Part, group = 'g1'): Part => ({ ...p, group });

/** member bounds like the editor gets them: the tight cell bounds of the part's own shape before its turn */
const boundsFor = (p: ShapeParams): MemberBounds => (i) => bakeShape(normalize({ ...p.parts[i].shape, parts: [] })).tight();

/** every cell with its label, sorted; `map` renames part labels (new index -> old index) */
function canon(p: ShapeParams, map?: number[]): string {
  const r = generate(p);
  const out: string[] = [];
  for (let i = 0; i < r.labels.length; i++) {
    const l = r.labels[i];
    out.push(`${r.cells[i * 3]},${r.cells[i * 3 + 1]},${r.cells[i * 3 + 2]}:${l < 0 || !map ? l : map[l]}`);
  }
  return out.sort().join(';');
}
const cellsOnly = (p: ShapeParams): string => canon(p).replace(/:-?\d+/g, '');

/** ungroup g1 with bounds; the result must build exactly what the group built (labels follow the parts through `order`) */
function exact(p: ShapeParams, group = 'g1'): ShapeParams {
  const plan = planUngroup(p, group, boundsFor(p))!;
  expect(plan.lost).toEqual([]);
  expect(plan.params.groups?.some((g) => g.id === group)).toBeFalsy();
  expect(canon(plan.params, plan.order)).toBe(canon(p));
  return plan.params;
}

// asymmetric pieces: a rotation that goes wrong cannot hide behind symmetry
const L = (): Part[] => [
  inGroup(part(shape('BOX', 3, { length: 5, height: 2 }), 4, 0, 1)),
  inGroup(part(shape('WEDGE', 4), 2, 3, -3)),
  inGroup(part(shape('CONE', 3), 7, 1, 2, { block: 'minecraft:stone' })),
];

describe('offset', () => {
  it('moves the members by the group offset, mirror planes with them', () => {
    const p = mk([inGroup(part(shape('WEDGE', 4), 3, 0, 0, { shape: { ...shape('WEDGE', 4), mirror: { x: 8 } } })), inGroup(part(shape('BOX', 2), 8, 1, 2))], [grp('g1', { x: 5, y: 2, z: -3 })]);
    const flat = exact(p);
    expect(flat.parts[0].x).toBe(8);
    expect(flat.parts[0].shape.mirror).toEqual({ x: 18 });
  });
  it('a hidden group stays hidden: its members are hidden, nothing appears', () => {
    const p = mk(L(), [grp('g1', { x: 2, hidden: true })]);
    const flat = exact(p);
    expect(flat.parts.every((q) => q.shape.hidden)).toBe(true);
  });
});

describe('rotation (orientation)', () => {
  const turns = [0, 90, 180, -90];
  it('every quarter turn about every pivot keeps cells and labels', () => {
    let n = 0;
    for (const rx of turns) for (const ry of turns) for (const rz of turns) {
      if (!rx && !ry && !rz) continue;
      for (const anchor of [0, 1, 2, 3] as const) {
        const pivot = anchor === 0 ? undefined : { anchor, x: anchor === 2 ? 1 : 0, y: 0, z: anchor === 3 ? -1 : 0 };
        const p = mk(L(), [grp('g1', { x: 3, y: 1, z: -2, rx, ry, rz, ...(pivot ? { pivot } : {}) })]);
        exact(p);
        n++;
      }
    }
    expect(n).toBe(252);
  });
  it('members that turn themselves compose with the group turn', () => {
    const own = [[0, 0, 0], [90, 0, 0], [0, 90, 90], [180, 90, -90], [-90, 0, 90]];
    for (const [a, b, c] of own) {
      const parts = [
        inGroup(part(shape('WEDGE', 4, { rotate_x: a, rotate_y: b, rotate_z: c }), 3, 1, 0)),
        inGroup(part(shape('BOX', 3, { length: 6, height: 2, rotate_y: 90 }), -4, 0, 2)),
      ];
      for (const r of [{ rx: 90 }, { ry: 90 }, { rz: 90 }, { rx: 90, ry: 180, rz: -90 }]) exact(mk(parts, [grp('g1', { x: 2, ...r })]));
    }
  });
  it('a single part and parts that are not sitting on the ground', () => {
    exact(mk([inGroup(part(shape('CONE', 5), 0, 4, 0))], [grp('g1', { rx: 180 })]));
    exact(mk([inGroup(part(shape('PYRAMID', 6), -3, -5, 2))], [grp('g1', { rz: 90, y: -2 })]));
  });
  it('only the pivot quarter turns need bounds; the rest asks for none', () => {
    const p = mk(L(), [grp('g1', { ry: 90 })]);
    expect(ungroupNeedsBounds(p, 'g1')).toEqual([0, 1, 2]);
    expect(ungroupNeedsBounds(mk(L(), [grp('g1', { ry: 45 })]), 'g1')).toEqual([]);
    expect(ungroupNeedsBounds(mk(L(), [grp('g1', { x: 4 })]), 'g1')).toEqual([]);
  });
  it('no bounds, or an angle that resamples: the rotation is reported and dropped, the offset stays', () => {
    const p = mk(L(), [grp('g1', { ry: 90, x: 3 })]);
    const noBounds = planUngroup(p, 'g1')!;
    expect(noBounds.lost).toEqual(['rotation']);
    expect(noBounds.params.parts.map((q) => q.x)).toEqual([7, 5, 10]);
    expect(planUngroup(mk(L(), [grp('g1', { ry: 45 })]), 'g1', boundsFor(p))!.lost).toEqual(['rotation']);
  });
  it('a member that mirrors or repeats cannot carry a rotation', () => {
    const m = [inGroup(part({ ...shape('WEDGE', 4), mirror: { x: 0 } }, 3, 0, 0)), inGroup(part(shape('BOX', 2), 6, 0, 0))];
    expect(planUngroup(mk(m, [grp('g1', { ry: 90 })]), 'g1', boundsFor(mk(m, [grp('g1')])))!.lost).toEqual(['rotation']);
    const r = [inGroup(part(shape('WEDGE', 4), 3, 0, 0, { repeat: 3 }))];
    expect(planUngroup(mk(r, [grp('g1', { rz: 90 })]), 'g1', boundsFor(mk(r, [grp('g1')])))!.lost).toEqual(['rotation']);
  });
});

describe('mirror and repeat', () => {
  it('the group mirror goes onto the members, on the offset plane', () => {
    for (const mirror of [{ x: 0 }, { x: 5 }, { y: -3 }, { z: 4 }, { x: 2, z: -1 }, { x: 1, y: 3, z: 0 }]) {
      exact(mk(L(), [grp('g1', { mirror, x: 3, y: 1, z: -2 })]));
    }
  });
  it('members that mirror on other axes keep their own mirror next to the group one', () => {
    const parts = [inGroup(part({ ...shape('WEDGE', 4), mirror: { y: 3 } }, 5, 0, 1)), inGroup(part(shape('BOX', 2), -4, 1, 2))];
    exact(mk(parts, [grp('g1', { mirror: { x: 0 }, x: 2, z: 1 })]));
  });
  it('the same axis twice is not a mirror any more: reported, dropped', () => {
    const parts = [inGroup(part({ ...shape('WEDGE', 4), mirror: { x: 3 } }, 5, 0, 1))];
    expect(planUngroup(mk(parts, [grp('g1', { mirror: { x: 0 } })]), 'g1')!.lost).toEqual(['mirror']);
  });
  it('mirror plus rotation: the rotation is carried, the mirror (it comes first) is reported', () => {
    const p = mk(L(), [grp('g1', { mirror: { x: 0 }, ry: 90 })]);
    expect(planUngroup(p, 'g1', boundsFor(p))!.lost).toEqual(['mirror']);
  });
  it('the group repeat becomes the members\' repeat, also after a turn and an offset', () => {
    for (const repeat of [2, 3, 4, 6]) {
      const q = mk(L(), [grp("g1", { repeat, x: 3, z: -2, y: 1 })]);
      expect(cellsOnly(planUngroup(q, "g1")!.params)).toBe(cellsOnly(q));
      const p = mk(L(), [grp('g1', { repeat, ry: 90, x: 2 })]);
      const plan = planUngroup(p, 'g1', boundsFor(p))!;
      expect(plan.lost).toEqual([]);
      expect(cellsOnly(plan.params)).toBe(cellsOnly(p)); // labels of repeated copies differ: unlabelled before, the part after
    }
  });
  it('two repeats do not compose', () => {
    const parts = [inGroup(part(shape('WEDGE', 4), 5, 0, 1, { repeat: 3 }))];
    expect(planUngroup(mk(parts, [grp('g1', { repeat: 2 })]), 'g1')!.lost).toContain('repeat');
  });
  it('a repeated member moves along the repeat axis only: sideways it would change the ring', () => {
    const parts = [inGroup(part(shape('WEDGE', 4), 5, 0, 1, { repeat: 3 })), inGroup(part(shape('BOX', 2), -4, 1, 2))];
    exact(mk(parts, [grp('g1', { y: 3 })])); // FLAT main: the axis is y
    expect(planUngroup(mk(parts, [grp('g1', { x: 3 })]), 'g1')!.lost).toEqual(['offset']);
  });
});

describe('operation', () => {
  it('a Subtract group makes Subtract members; Unite members in a Unite group stay', () => {
    const p = mk(L(), [grp('g1', { operation: 'SUBTRACT', x: 1 })], shape('BOX', 12, { length: 14, height: 8 }));
    const flat = exact(p);
    expect(flat.parts.map((q) => q.operation)).toEqual(['SUBTRACT', 'SUBTRACT', 'SUBTRACT']);
  });
  it('one part carries any group operation', () => {
    for (const operation of ['UNITE', 'SUBTRACT', 'INTERSECT', 'EXCLUDE'] as Operation[]) {
      const p = mk([inGroup(part(shape('BOX', 5), 1, 0, 1))], [grp('g1', { operation, x: 1 })], shape('BOX', 7));
      const flat = exact(p);
      expect(flat.parts[0].operation).toBe(operation);
    }
  });
  it('a cut inside the group combines first: reported, and the cut then also hits the main shape', () => {
    const parts = [inGroup(part(shape('BOX', 5), 4, 0, 0)), inGroup(part(shape('BOX', 3), 1, 1, 0, { operation: 'SUBTRACT' }))];
    const p = mk(parts, [grp('g1')], shape('BOX', 5));
    const plan = planUngroup(p, 'g1')!;
    expect(plan.lost).toEqual(['operation']);
    expect(cellsOnly(plan.params)).not.toBe(cellsOnly(p));
  });
  it('several parts in an Intersect group combine first', () => {
    const parts = [inGroup(part(shape('BOX', 5), 4, 0, 0)), inGroup(part(shape('BOX', 5), 6, 0, 0))];
    expect(planUngroup(mk(parts, [grp('g1', { operation: 'INTERSECT' })]), 'g1')!.lost).toEqual(['operation']);
  });
  it('members sit where the group built, so a cut between them cannot reach the late member', () => {
    const cut = part(shape('BOX', 3), 2, 0, 0, { operation: 'SUBTRACT' });
    const p = mk([inGroup(part(shape('BOX', 3), 2, 0, 0)), cut, inGroup(part(shape('BOX', 3), 3, 0, 0))], [grp('g1')], shape('BOX', 3));
    const plan = planUngroup(p, 'g1')!;
    expect(plan.lost).toEqual([]);
    expect(plan.order).toEqual([0, 2, 1]);
    expect(plan.params.parts[2].operation).toBe('SUBTRACT');
    expect(canon(plan.params, plan.order)).toBe(canon(p));
  });
});

describe('what cannot be moved', () => {
  it('modifiers are reported and dropped; disabled ones are not', () => {
    const mods = [{ kind: 'taper' as const, on: true, v: { amount: 50 } }];
    const p = mk(L(), [grp('g1', { mods, x: 2 })]);
    expect(planUngroup(p, 'g1')!.lost).toEqual(['modifiers']);
    expect(planUngroup(mk(L(), [grp('g1', { mods: [{ ...mods[0], on: false }], x: 2 })]), 'g1')!.lost).toEqual([]);
  });
  it('a position beyond 512 is reported', () => {
    const p = mk([inGroup(part(shape('BOX', 2), 500, 0, 0))], [grp('g1', { x: 30 })]);
    expect(planUngroup(p, 'g1')!.lost).toEqual(['offset']);
  });
  it('unknown group: nothing happens', () => {
    const p = mk(L(), [grp('g1')]);
    expect(planUngroup(p, 'nope')).toBeNull();
    expect(ungroup(p, 'nope')).toBe(p);
  });
  it('an empty group is just removed', () => {
    const p = mk([part(shape('BOX', 2), 3, 0, 0)], [grp('g1', { x: 3 })]);
    const plan = planUngroup(p, 'g1')!;
    expect(plan.params.groups).toBeUndefined();
    expect(plan.params.parts).toHaveLength(1);
  });
  it('ungroup does not touch its input', () => {
    const p = mk(L(), [grp('g1', { ry: 90, mirror: { x: 0 }, repeat: 3 })]);
    const snap = JSON.stringify(p);
    ungroup(p, 'g1', boundsFor(p));
    expect(JSON.stringify(p)).toBe(snap);
  });
});

describe('bake appearance', () => {
  const baked = (p: ShapeParams, id = 'g1') => {
    const probe = bakeProbe(p, id)!;
    const res = bakeGroup(p, id, generate(probe).cells);
    if ('error' in res) throw new Error(res.error);
    return res;
  };
  it('keeps what the members cannot take over: modifiers, a cut, a 45 degree turn, mirror with turn', () => {
    const cases: Group[] = [
      grp('g1', { mods: [{ kind: 'taper', on: true, v: { amount: 50 } }], x: 2 }),
      grp('g1', { ry: 45, x: 1 }),
      grp('g1', { mirror: { x: 0 }, rx: 90, repeat: 3, z: 2 }),
      grp('g1', { operation: 'INTERSECT', x: 1 }),
    ];
    for (const g of cases) {
      const p = mk(L(), [g], shape('BOX', 9, { length: 10, height: 6 }));
      const res = baked(p);
      expect(res.params.groups).toBeUndefined();
      expect(res.params.parts).toHaveLength(1);
      expect(res.params.parts[0].shape.type).toBe('SCULPT');
      expect(cellsOnly(res.params)).toBe(cellsOnly(p));
    }
  });
  it('a cut inside the group stays inside it', () => {
    const parts = [inGroup(part(shape('BOX', 5), 4, 0, 0)), inGroup(part(shape('BOX', 3), 1, 1, 0, { operation: 'SUBTRACT' }))];
    const p = mk(parts, [grp('g1')], shape('BOX', 5));
    expect(cellsOnly(baked(p).params)).toBe(cellsOnly(p));
  });
  it('sits where the group was among the other parts, with the group operation', () => {
    const before = part(shape('BOX', 2), -6, 0, 0), after = part(shape('BOX', 2), 0, 6, 0, { operation: 'SUBTRACT' });
    const p = mk([before, inGroup(part(shape('WEDGE', 4), 5, 0, 0)), inGroup(part(shape('BOX', 2), 7, 0, 0)), after], [grp('g1', { operation: 'SUBTRACT', ry: 45 })]);
    const res = baked(p);
    expect(res.order).toEqual([0, 1, 3]);
    expect(res.partIndex).toBe(1);
    expect(res.params.parts.map((q) => q.operation)).toEqual(['UNITE', 'SUBTRACT', 'SUBTRACT']);
    expect(cellsOnly(res.params)).toBe(cellsOnly(p));
  });
  it('keeps a shared block, merges different ones and says so', () => {
    const same = [inGroup(part(shape('BOX', 2), 5, 0, 0, { block: 'minecraft:stone' })), inGroup(part(shape('BOX', 2), 8, 0, 0, { block: 'minecraft:stone' }))];
    const a = baked(mk(same, [grp('g1', { ry: 45 })]));
    expect(a.params.parts[0].block).toBe('minecraft:stone');
    expect(a.blocksMerged).toBe(false);
    const mixed = [...same.slice(0, 1), inGroup(part(shape('BOX', 2), 8, 0, 0, { block: 'minecraft:dirt' }))];
    const b = baked(mk(mixed, [grp('g1', { ry: 45 })]));
    expect(b.params.parts[0].block).toBe('');
    expect(b.blocksMerged).toBe(true);
  });
  it('an instance group bakes too (its members are concrete copies)', () => {
    const p = mk([...L(), ...L().map((q) => ({ ...q, group: 'g2' }))], [grp('g1'), grp('g2', { x: 9, ry: 45, instanceOf: 'g1' })]);
    expect(cellsOnly(baked(p, 'g2').params)).toBe(cellsOnly(p));
  });
  it('says why it cannot: nothing in the group, or too big for a sculpt', () => {
    const empty = mk([inGroup(part(shape('BOX', 2), 3, 0, 0, { shape: { ...shape('BOX', 2), hidden: true } }))], [grp('g1')]);
    expect(bakeGroup(empty, 'g1', new Int32Array(0))).toEqual({ error: 'The group has no blocks to bake.' });
    const far = bakeGroup(mk(L(), [grp('g1')]), 'g1', Int32Array.from([0, 0, 0, 300, 0, 0]));
    expect('error' in far && far.error).toMatch(/Too large/);
    expect(bakeGroup(empty, 'zzz', new Int32Array(3))).toEqual({ error: 'No such group.' });
  });
  it('keeps member blocks: a Unite group of two blocks bakes into one sculpt per block', () => {
    const p = mk([inGroup(part(shape('BOX', 2), 0, 0, 0, { block: 'minecraft:stone' })), inGroup(part(shape('BOX', 2), 6, 0, 0, { block: 'minecraft:oak_planks' }))], [grp('g1')]);
    const res = bakeGroup(p, 'g1', Int32Array.from([0, 0, 0, 6, 0, 0, 7, 0, 0]), ['minecraft:stone', 'minecraft:oak_planks', 'minecraft:oak_planks']);
    if ('error' in res) throw new Error(res.error);
    expect(res.params.parts.map((q) => q.block)).toEqual(['minecraft:stone', 'minecraft:oak_planks']);
    expect(res.partIndices).toEqual([0, 1]);
    expect(res.blocksMerged).toBe(false);
    const sub = mk(p.parts, [grp('g1', { operation: 'SUBTRACT' })]);
    const one = bakeGroup(sub, 'g1', Int32Array.from([0, 0, 0, 6, 0, 0]), ['minecraft:stone', 'minecraft:oak_planks']);
    expect('error' in one ? one : one.params.parts).toHaveLength(1);
  });
  it('cellBlocksOfGrid lists the block of each filled cell', () => {
    expect(cellBlocksOfGrid({ origin: [0, 0, 0], size: [3, 1, 1], palette: ['minecraft:air', 'minecraft:stone', 'minecraft:oak_planks'], voxels: Uint16Array.from([2, 0, 1]) })).toEqual(['minecraft:oak_planks', 'minecraft:stone']);
  });
  it('cellsOfGrid skips air', () => {
    const cells = cellsOfGrid({ origin: [1, 2, 3], size: [2, 1, 1], palette: ['minecraft:air', 'minecraft:stone', 'minecraft:cave_air'], voxels: Uint16Array.from([1, 2]) });
    expect([...cells]).toEqual([1, 2, 3]);
  });
});

describe('moving parts between groups keeps their mirror', () => {
  it('into and out of a group with an offset', () => {
    const mirrored = part({ ...shape('WEDGE', 4), mirror: { x: 12, z: -4 } }, 5, 1, 2);
    const p = mk([mirrored, inGroup(part(shape('BOX', 2), 9, 0, 0))], [grp('g1', { x: 3, y: 1, z: 2 })]);
    const joined = moveToGroup(p, [0], 'g1');
    expect(joined.parts[0].shape.mirror).toEqual({ x: 6, z: -8 });
    expect(canon(joined)).toBe(canon(p));
    const left = removeFromGroup(joined, [0]);
    expect(left.parts[0].shape.mirror).toEqual({ x: 12, z: -4 });
    expect(canon(left)).toBe(canon(p));
  });
});

describe('duplicate group: all of it or nothing', () => {
  const full = (members: number, extra: number): ShapeParams =>
    mk([...Array.from({ length: members }, (_, i) => inGroup(part(shape('BOX', 2), i * 3, 0, 0))), ...Array.from({ length: extra }, (_, i) => part(shape('BOX', 2), i * 3, 5, 0))], [grp('g1')]);
  it('copies every member when they fit', () => {
    const r = duplicateGroup(full(4, 8), 'g1')!;
    expect(r.copied).toBe(4);
    expect(r.total).toBe(4);
    expect(r.params.parts).toHaveLength(16);
    expect(membersOf(r.params, r.groupId)).toHaveLength(4);
  });
  it('one part too many: no group, no parts, and the reason names the numbers', () => {
    const p = full(4, 9); // 13 parts, 3 free, 4 needed
    expect(duplicateCapacity(p, 'g1')).toEqual({ need: 4, free: 3, groupsFree: 7 });
    expect(duplicateBlocker(p, 'g1')).toBe(`Duplicating needs 4 free parts, 3 left (limit ${MAX_PARTS}).`);
    expect(duplicateGroup(p, 'g1')).toBeNull();
    expect(p.parts).toHaveLength(13);
    expect(p.groups).toHaveLength(1);
  });
  it('a single missing part is singular', () => {
    expect(duplicateBlocker(full(1, 15), 'g1')).toBe(`Duplicating needs 1 free part, 0 left (limit ${MAX_PARTS}).`);
  });
  it('the group cap blocks it, a fitting group does not', () => {
    const gs = Array.from({ length: 8 }, (_, i) => grp(`g${i + 1}`));
    expect(duplicateBlocker(mk([inGroup(part(shape('BOX', 2), 0, 0, 0))], gs), 'g1')).toMatch(/Group limit/);
    expect(duplicateBlocker(full(2, 0), 'g1')).toBe('');
    expect(duplicateBlocker(full(2, 0), 'nope')).toBe('No such group.');
  });
  it('an instance group counts the parts of its original, not what it holds right now', () => {
    const base = mk([...L(), ...Array.from({ length: 6 }, (_, i) => part(shape('BOX', 2), i * 3, 7, 0))], [grp('g1')]);
    const withInst = normalize({ ...base, groups: [...base.groups!, grp('g2', { instanceOf: 'g1', x: 9 })] }); // 9 + 3 copies = 12
    expect(withInst.parts).toHaveLength(12);
    const c = duplicateCapacity(withInst, 'g2')!;
    expect(c).toEqual({ need: 3, free: 4, groupsFree: 6 });
    const r = duplicateGroup(withInst, 'g2')!;
    expect(r.params.groups!.find((g) => g.id === r.groupId)!.instanceOf).toBe('g1');
    expect(normalize(r.params).parts).toHaveLength(15);
    const tight = normalize({ ...withInst, parts: [...withInst.parts, ...Array.from({ length: 2 }, (_, i) => part(shape('BOX', 2), i * 3, 9, 0))] });
    expect(duplicateGroup(tight, 'g2')).toBeNull();
  });
  it('copied parts get their own ids; a copied instance follows the copy of its original', () => {
    const orig = inGroup(part(shape('BOX', 2), 0, 0, 0, { id: 'p1' }));
    const inst = inGroup(part(shape('BOX', 2), 4, 0, 0, { instanceOf: 'p1' }));
    const outside = part(shape('BOX', 2), 0, 8, 0, { instanceOf: 'p1' });
    const p = mk([orig, inst, outside], [grp('g1')]);
    const r = duplicateGroup(p, 'g1')!;
    const copies = membersOf(r.params, r.groupId).map((i) => r.params.parts[i]);
    expect(copies[0].id).toBeDefined();
    expect(copies[0].id).not.toBe('p1');
    expect(copies[1].instanceOf).toBe(copies[0].id);
    const ids = r.params.parts.map((q) => q.id).filter(Boolean);
    expect(new Set(ids).size).toBe(ids.length);
    expect(normalize(r.params).parts.map((q) => q.id)).toEqual(r.params.parts.map((q) => q.id));
  });
  it('the copy lands 2 blocks over and the original is untouched', () => {
    const p = full(2, 0);
    const snap = JSON.stringify(p);
    const r = duplicateGroup(p, 'g1')!;
    expect(r.params.groups![1]).toMatchObject({ id: r.groupId, x: 2, name: 'Group 1 copy' });
    expect(JSON.stringify(p)).toBe(snap);
  });
});

describe('instances and ungroup', () => {
  it('an instance group dissolves into plain parts that build the same', () => {
    const base = mk(L(), [grp('g1')]);
    const p = normalize({ ...base, groups: [...base.groups!, grp('g2', { instanceOf: 'g1', x: 9, ry: 90 })] });
    expect(p.parts.filter((q) => q.group === 'g2')).toHaveLength(3);
    const plan = planUngroup(p, 'g2', boundsFor(p))!;
    expect(plan.lost).toEqual([]);
    expect(canon(plan.params, plan.order)).toBe(canon(p));
    expect(plan.params.groups!.map((g) => g.id)).toEqual(['g1']);
  });
  it('dissolving the original keeps its instances (the first takes over)', () => {
    const base = mk(L(), [grp('g1')]);
    const p = normalize({ ...base, groups: [...base.groups!, grp('g2', { instanceOf: 'g1', x: 9 })] });
    const plan = planUngroup(p, 'g1', boundsFor(p))!;
    expect(plan.lost).toEqual([]);
    const after = normalize(plan.params);
    expect(canon(after, plan.order.map((_, i) => i))).toBe(canon(normalize(plan.params)));
    expect(cellsOnly(after)).toBe(cellsOnly(p));
  });
});
