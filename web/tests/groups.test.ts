import { describe, expect, it } from 'vitest';
import { defaultParams, generate, generateWithBoxes, normalize } from '../src/gen';
import { groupBoxes } from '../src/gen/index';
import { decodeShape, encodeShape } from '../src/io/presets';
import type { Part, ShapeParams } from '../src/gen/types';

const cube = (size: number): ShapeParams => ({ ...defaultParams('BOX'), size });
const part = (x: number, op: Part['operation'] = 'UNITE', group?: string, size = 3): Part =>
  ({ shape: cube(size), operation: op, x, y: 0, z: 0, block: '', repeat: 1, camo: '', ...(group ? { group } : {}) });
const keyset = (p: ShapeParams): Set<string> => {
  const r = generate(p); const s = new Set<string>();
  for (let i = 0; i < r.cells.length; i += 3) s.add(`${r.cells[i]},${r.cells[i + 1]},${r.cells[i + 2]}`);
  return s;
};
const grp = (over: object = {}) => ({ id: 'g1', operation: 'UNITE' as const, x: 0, y: 0, z: 0, repeat: 1, ...over });

describe('groups', () => {
  it('a plain group changes nothing', () => {
    const base = { ...cube(3), parts: [part(5), part(10)] };
    const grouped = normalize({ ...base, parts: [part(5, 'UNITE', 'g1'), part(10, 'UNITE', 'g1')], groups: [grp()] });
    expect(keyset(grouped)).toEqual(keyset(normalize(base)));
  });
  it('moving the group moves every member', () => {
    const mk = (x: number) => normalize({ ...cube(3), parts: [part(5, 'UNITE', 'g1'), part(10, 'UNITE', 'g1')], groups: [grp({ x })] });
    const a = keyset(mk(0)), b = keyset(mk(7));
    const mainOnly = keyset(normalize(cube(3)));
    const shifted = new Set([...a].filter((k) => !mainOnly.has(k)).map((k) => { const [x, y, z] = k.split(',').map(Number); return `${x + 7},${y},${z}`; }));
    for (const k of shifted) expect(b.has(k)).toBe(true);
  });
  it('hidden group leaves its members out', () => {
    const p = normalize({ ...cube(3), parts: [part(5, 'UNITE', 'g1')], groups: [grp({ hidden: true })] });
    expect(keyset(p)).toEqual(keyset(normalize(cube(3))));
  });
  it('group mods apply to the whole group, not the main shape', () => {
    const mods = [{ kind: 'mirror' as const, on: true, v: {} }];
    const p = normalize({ ...cube(3), parts: [part(5, 'UNITE', 'g1')], groups: [grp({ mirror: { x: 0 } })] });
    expect(keyset(p).size).toBeGreaterThan(keyset(normalize({ ...cube(3), parts: [part(5)] })).size);
    void mods;
  });
  it('a subtract inside a group cuts the group and leaves the main shape alone', () => {
    const mainKeys = keyset(normalize(cube(3)));
    const uncut = keyset(normalize({ ...cube(3), parts: [part(8, 'UNITE', 'g1', 5)], groups: [grp()] }));
    const p = keyset(normalize({ ...cube(3), parts: [part(8, 'UNITE', 'g1', 5), part(8, 'SUBTRACT', 'g1', 3)], groups: [grp()] }));
    expect(p.size).toBeLessThan(uncut.size);
    for (const k of mainKeys) expect(p.has(k)).toBe(true);
  });
  it('group boxes come in groups order and follow the offset', () => {
    const p = normalize({ ...cube(3), parts: [part(5, 'UNITE', 'g1')], groups: [grp({ x: 4 })] });
    const r = generateWithBoxes(p);
    const plain = generateWithBoxes(normalize({ ...cube(3), parts: [part(5)] }));
    expect(r.groupBoxes.length).toBe(1);
    expect(r.groupBoxes[0]!.lo[0]).toBe(plain.boxes[0]!.lo[0] + 4);
    expect(groupBoxes(p)[0]).toEqual(r.groupBoxes[0]);
  });
  it('drops unknown group ids and caps ids', () => {
    const p = normalize({ ...cube(3), parts: [part(5, 'UNITE', 'nope')], groups: [grp(), grp({ id: 'bad id!' })] });
    expect(p.parts[0].group).toBeUndefined();
    expect(p.groups?.length).toBe(1);
  });
  it('drops a group whose id is not a string instead of throwing', () => {
    const o = JSON.parse(JSON.stringify(encodeShape(normalize({ ...cube(3), parts: [part(5, 'UNITE', 'g1')], groups: [grp(), grp({ id: 'g2' })] }))));
    o.groups[0].id = 7;
    o.groups[1].id = null;
    const back = decodeShape(o);
    expect(back.groups ?? []).toEqual([]);
  });
  it('round-trips through encodeShape', () => {
    const p = normalize({ ...cube(3), parts: [part(5, 'UNITE', 'g1')], groups: [grp({ name: 'Wing', x: 2, hidden: true })] });
    const back = decodeShape(JSON.parse(JSON.stringify(encodeShape(p))));
    expect(back.groups).toEqual(p.groups);
    expect(back.parts[0].group).toBe('g1');
  });
});

describe('group labels survive the group transforms', () => {
  const labelsOf = (p: ShapeParams): Set<number> => new Set(generate(p).labels);
  for (const extra of [{ repeat: 3 }, { mirror: { x: 0 } }, { mods: [{ kind: 'grow' as const, on: true, v: { amount: 1 } }] }]) {
    it(`keeps the member's own label with ${JSON.stringify(extra)}`, () => {
      const p = normalize({ ...cube(3), parts: [part(8, 'UNITE', 'g1')], groups: [grp(extra)] });
      expect(labelsOf(p).has(0)).toBe(true);
    });
  }
});

describe('groups on a sculpt main', () => {
  it('keeps groups when the main shape is a sculpt', () => {
    const sculpt = { ...defaultParams('SCULPT'), parts: [part(5, 'UNITE', 'g1')], groups: [grp()] };
    const p = normalize(sculpt);
    expect(p.groups?.length).toBe(1);
    expect(p.parts[0].group).toBe('g1');
  });
});
