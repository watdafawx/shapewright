import { describe, expect, it } from 'vitest';
import { arrayRepeat, merge, radialArray, stack, type MergeMode } from '../src/tools/index.js';
import { at, makeGrid, states } from './tools-util.js';

const S = 'minecraft:stone', D = 'minecraft:dirt', A = 'minecraft:air';
const row = (cells: Array<string | null>, origin: [number, number, number] = [0, 0, 0]) => makeGrid([cells.length, 1, 1], (x) => cells[x], origin);

describe('merge truth tables (same box, A = [S S . .], B = [D . D .])', () => {
  const a = row([S, S, null, null]);
  const b = row([D, null, D, null]);
  const table: Array<[MergeMode, string[]]> = [
    ['overlay', [D, S, D, A]],
    ['underlay', [S, S, D, A]],
    ['union-keep-a', [S, S, D, A]],
    ['subtract', [A, S, A, A]],
    ['intersect', [S, A, A, A]],
    ['xor', [A, S, D, A]],
  ];
  it.each(table)('%s', (mode, expected) => {
    const r = merge(a, b, [0, 0, 0], mode);
    expect(r.size).toEqual([4, 1, 1]);
    expect(states(r)).toEqual(expected);
  });
  it('intersect keep b', () => {
    expect(states(merge(a, b, [0, 0, 0], 'intersect', { keep: 'b' }))).toEqual([D, A, A, A]);
  });
});

describe('merge boxes and offsets', () => {
  it('union box covers both, offset in world space', () => {
    const a = row([S, S], [10, 5, 5]);
    const b = row([D, D], [0, 0, 0]);
    const r = merge(a, b, [11, 5, 5], 'overlay'); // b lands at x=11..12
    expect(r.origin).toEqual([10, 5, 5]);
    expect(r.size).toEqual([3, 1, 1]);
    expect(states(r)).toEqual([S, D, D]);
  });
  it('subtract keeps a box and clips b', () => {
    const a = row([S, S, S], [0, 0, 0]);
    const b = row([D, D, D, D, D], [0, 0, 0]);
    const r = merge(a, b, [2, 0, 0], 'subtract');
    expect(r.size).toEqual([3, 1, 1]);
    expect(states(r)).toEqual([S, S, A]);
  });
  it('intersect box is the overlap, empty when disjoint', () => {
    const a = row([S, S, S, S], [0, 0, 0]);
    const b = row([D, D, D], [0, 0, 0]);
    const r = merge(a, b, [2, 0, 0], 'intersect');
    expect(r.origin).toEqual([2, 0, 0]);
    expect(r.size).toEqual([2, 1, 1]);
    expect(states(r)).toEqual([S, S]);
    expect(merge(a, b, [50, 0, 0], 'intersect').size).toEqual([0, 0, 0]);
  });
  it('xor with offset, 3D', () => {
    const a = makeGrid([2, 2, 2], () => S);
    const b = makeGrid([2, 2, 2], () => D);
    const r = merge(a, b, [1, 1, 1], 'xor');
    expect(r.size).toEqual([3, 3, 3]);
    expect(at(r, 0, 0, 0)).toBe(S);
    expect(at(r, 1, 1, 1)).toBe(A); // both
    expect(at(r, 2, 2, 2)).toBe(D);
    expect(r.voxels.reduce((n, v) => n + (v ? 1 : 0), 0)).toBe(8 + 8 - 2);
  });
  it('empty inputs', () => {
    const e = makeGrid([0, 0, 0], () => null);
    const a = row([S]);
    expect(states(merge(e, a, [0, 0, 0], 'overlay'))).toEqual([S]);
    expect(states(merge(a, e, [0, 0, 0], 'overlay'))).toEqual([S]);
    expect(merge(e, e).size).toEqual([0, 0, 0]);
    expect(merge(e, a, [0, 0, 0], 'subtract').size).toEqual([0, 0, 0]);
  });
});

describe('arrayRepeat', () => {
  const t = makeGrid([2, 1, 1], (x) => (x === 0 ? S : D));
  it('repeats with gaps', () => {
    const r = arrayRepeat(t, { nx: 3, gapX: 1 });
    expect(r.size).toEqual([8, 1, 1]);
    expect(states(r)).toEqual([S, D, A, S, D, A, S, D]);
    expect(stack).toBe(arrayRepeat);
  });
  it('3D array size and placement', () => {
    const r = arrayRepeat(t, { nx: 2, ny: 3, nz: 2, gapX: 0, gapY: 2, gapZ: 1 });
    expect(r.size).toEqual([4, 7, 3]);
    expect(at(r, 0, 0, 0)).toBe(S);
    expect(at(r, 2, 0, 0)).toBe(S);
    expect(at(r, 0, 1, 0)).toBe(A);
    expect(at(r, 0, 3, 0)).toBe(S);
    expect(at(r, 0, 6, 0)).toBe(S);
    expect(at(r, 1, 0, 2)).toBe(D);
    expect(r.voxels.reduce((n, v) => n + (v ? 1 : 0), 0)).toBe(2 * 2 * 3 * 2);
  });
  it('negative gaps overlap, later copies only fill air', () => {
    const r = arrayRepeat(t, { nx: 3, gapX: -1 });
    expect(r.size).toEqual([4, 1, 1]);
    expect(states(r)).toEqual([S, D, D, D]); // copy 2 starts at x=1: S there is blocked by D of copy 1
  });
  it('default is a copy', () => {
    expect(states(arrayRepeat(t))).toEqual([S, D]);
  });
});

describe('radialArray', () => {
  it('4 copies of one block around the centre of a 3x1x3 grid', () => {
    const g = makeGrid([3, 1, 3], (x, _y, z) => (x === 2 && z === 1 ? S : null));
    const r = radialArray(g, { count: 4 });
    expect(r.size).toEqual([3, 1, 3]);
    const set = new Set<string>();
    for (let z = 0; z < 3; z++) for (let x = 0; x < 3; x++) if (at(r, x, 0, z) !== A) set.add(`${x},${z}`);
    expect(set).toEqual(new Set(['2,1', '1,2', '0,1', '1,0']));
  });
  it('rotates blockstates with each copy', () => {
    const st = 'minecraft:oak_stairs[facing=north,half=bottom]';
    const g = makeGrid([3, 1, 3], (x, _y, z) => (x === 2 && z === 1 ? st : null));
    const r = radialArray(g, { count: 4 });
    expect(at(r, 2, 0, 1)).toBe(st);
    expect(at(r, 1, 0, 2)).toBe('minecraft:oak_stairs[facing=east,half=bottom]');
    expect(at(r, 0, 0, 1)).toBe('minecraft:oak_stairs[facing=south,half=bottom]');
    expect(at(r, 1, 0, 0)).toBe('minecraft:oak_stairs[facing=west,half=bottom]');
    const fixed = radialArray(g, { count: 4, rotateStates: false });
    expect(at(fixed, 1, 0, 2)).toBe(st);
  });
  it('even sizes rotate exactly and a pivot outside the grid works', () => {
    const g = makeGrid([2, 1, 2], (x, _y, z) => (x === 0 && z === 0 ? S : null));
    const r = radialArray(g, { count: 4 });
    expect(r.voxels.reduce((n, v) => n + (v ? 1 : 0), 0)).toBe(4);
    // pivot at x=-2, z=0 (to the west): 2 copies = a second block mirrored through the pivot
    const one = makeGrid([1, 1, 1], () => S);
    const r2 = radialArray(one, { count: 2, pivot: [-2, 0] });
    expect(r2.size).toEqual([5, 1, 1]);
    expect(r2.origin[0]).toBe(-4);
    expect(states(r2)).toEqual([S, A, A, A, S]);
  });
  it('copies do not overlap-overwrite and count 1 is a copy; other axes', () => {
    const g = makeGrid([2, 3, 2], (_x, y, z) => (y === 1 && z === 0 ? S : null));
    expect(states(radialArray(g, { count: 1 }))).toEqual(states(g));
    const r = radialArray(makeGrid([3, 3, 1], (x, y) => (x === 2 && y === 1 ? S : null)), { count: 4, axis: 'z' });
    expect(r.size).toEqual([3, 3, 1]);
    expect(r.voxels.reduce((n, v) => n + (v ? 1 : 0), 0)).toBe(4);
  });
  it('8 copies at 45 degrees stay within bounds and keep every copy', () => {
    const g = makeGrid([1, 1, 7], (_x, _y, z) => (z === 6 ? S : null)); // pivot defaults to centre z=3
    const r = radialArray(g, { count: 8 });
    expect(r.voxels.reduce((n, v) => n + (v ? 1 : 0), 0)).toBeGreaterThanOrEqual(8);
  });
});
