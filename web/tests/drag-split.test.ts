// Drag preview split (gen/dragSplit.ts): rest + moving must build exactly the cells of the whole build, and a plain move must
// equal the moving half shifted by moveOnlyDelta. Every check runs the real generator.
import { describe, expect, it } from 'vitest';
import { defaultParams, generate, generateWithBoxes, normalize } from '../src/gen';
import { mergeBoxes, moveOnlyDelta, splitParams, splitPlan } from '../src/gen/dragSplit';
import type { Group, Part, ShapeParams } from '../src/gen/types';
import { groupSel } from '../src/ui/groupSel';

const shape = (type: string, size: number, v: Record<string, number> = {}): ShapeParams => normalize({ ...defaultParams(type), size, values: { ...defaultParams(type).values, ...v } });
const part = (s: ShapeParams, x: number, y: number, z: number, over: Partial<Part> = {}): Part => ({ shape: s, operation: 'UNITE', x, y, z, block: '', repeat: 1, camo: '', ...over });
const grp = (id: string, over: Partial<Group> = {}): Group => ({ id, operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1, ...over });
const mk = (parts: Part[], groups: Group[] = [], main: ShapeParams = shape('SPHERE', 8)): ShapeParams => normalize({ ...main, parts, groups });

const cellSet = (p: ShapeParams, shift: number[] = [0, 0, 0]): Set<string> => {
  const c = generate(p).cells;
  const out = new Set<string>();
  for (let i = 0; i < c.length; i += 3) out.add(`${c[i] + shift[0]},${c[i + 1] + shift[1]},${c[i + 2] + shift[2]}`);
  return out;
};
const sorted = (s: Set<string>): string[] => [...s].sort();
const union = (a: Set<string>, b: Set<string>): Set<string> => new Set([...a, ...b]);

const scenes = (): { name: string; p: ShapeParams; ids: number[] }[] => [
  { name: 'one part', p: mk([part(shape('BOX', 5), 10, 0, 0), part(shape('CYLINDER', 4), -9, 2, 1)]), ids: [0] },
  { name: 'turned part with repeat', p: mk([part(shape('BOX', 5, { rotate_y: 90, length: 9 }), 7, 1, -3, { repeat: 3 }), part(shape('BOX', 3), -8, 0, 0)]), ids: [0] },
  { name: 'two parts', p: mk([part(shape('BOX', 4), 9, 0, 0), part(shape('BOX', 3), -9, 0, 0), part(shape('SPHERE', 3), 0, 9, 0)]), ids: [0, 2] },
  {
    name: 'whole turned group with mods',
    p: mk([part(shape('BOX', 4), 0, 0, 0, { group: 'g1' }), part(shape('BOX', 3), 5, 0, 0, { group: 'g1' }), part(shape('BOX', 3), -12, 0, 0)],
      [grp('g1', { x: 10, ry: 90, mods: [{ kind: 'hollow', on: true, v: {} }] as Group['mods'] })]),
    ids: [groupSel(0)],
  },
  { name: 'member of a plain group', p: mk([part(shape('BOX', 4), 0, 0, 0, { group: 'g1' }), part(shape('BOX', 3), 6, 0, 0, { group: 'g1' })], [grp('g1', { x: 5 })]), ids: [1] },
];

describe('drag split', () => {
  it('rest + moving build exactly the whole build', () => {
    for (const s of scenes()) {
      const drag = splitPlan(s.p, s.ids);
      expect(drag, s.name).not.toBeNull();
      const { rest, moving } = splitParams(s.p, drag!);
      expect(sorted(union(cellSet(rest), cellSet(moving))), s.name).toEqual(sorted(cellSet(s.p)));
    }
  });

  it('a plain move is the moving half shifted by moveOnlyDelta', () => {
    for (const s of scenes()) {
      const drag = splitPlan(s.p, s.ids)!;
      const next = structuredClone(s.p);
      if (s.ids[0] <= -100) { next.groups![0].x += 3; next.groups![0].z -= 2; }
      else for (const i of drag) { next.parts[i].x += 3; next.parts[i].y += 1; next.parts[i].z -= 2; }
      const d = moveOnlyDelta(s.p, next, drag);
      if (s.name.includes('repeat')) { expect(d, s.name).toBeNull(); continue; }
      expect(d, s.name).not.toBeNull();
      expect(sorted(cellSet(splitParams(next, drag).moving)), s.name).toEqual(sorted(cellSet(splitParams(s.p, drag).moving, d!)));
      // and the rest does not move at all
      expect(sorted(cellSet(splitParams(next, drag).rest)), s.name).toEqual(sorted(cellSet(splitParams(s.p, drag).rest)));
    }
  });

  it('a shape change is not a plain move', () => {
    const p = scenes()[0].p;
    const next = structuredClone(p);
    next.parts[0].shape.size = 7;
    expect(moveOnlyDelta(p, next, [0])).toBeNull();
    const other = structuredClone(p);
    other.parts[1].x += 1; // a part that is not dragged
    expect(moveOnlyDelta(p, other, [0])).toBeNull();
  });

  it('keeps the full rebuild where parts interact or the build moves as a whole', () => {
    const base = scenes()[0].p;
    expect(splitPlan(mk(base.parts, [], shape('SPHERE', 8, { rotate_y: 90 })), [0])).toBeNull();
    expect(splitPlan(mk(base.parts, [], shape('SPHERE', 8, { anchor: 2 })), [0])).toBeNull();
    expect(splitPlan(mk([base.parts[0], { ...base.parts[1], operation: 'SUBTRACT' }]), [0])).toBeNull();
    expect(splitPlan(base, [-2])).toBeNull();
    const g = mk([part(shape('BOX', 4), 0, 0, 0, { group: 'g1' }), part(shape('BOX', 3), 6, 0, 0, { group: 'g1' })], [grp('g1', { ry: 90 })]);
    expect(splitPlan(g, [1])).toBeNull(); // half of a turned group
    expect(splitPlan(g, [groupSel(0)])).toEqual([0, 1]);
  });

  it('merges the boxes back in build order', () => {
    const s = scenes()[2];
    const drag = splitPlan(s.p, s.ids)!;
    const { rest, moving } = splitParams(s.p, drag);
    const r = generateWithBoxes(rest), m = generateWithBoxes(moving), full = generateWithBoxes(s.p);
    expect(mergeBoxes(s.p, drag, r.boxes, m.boxes, r.groupBoxes, m.groupBoxes)).toEqual({ boxes: full.boxes, groupBoxes: full.groupBoxes });
  });
});
