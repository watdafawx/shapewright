import { describe, expect, it } from 'vitest';
import { Grid } from '../src/gen/grid';
import { planeToSum, planeToValue, sumToPlane, sumToValue, valueToPlane, valueToSum } from '../src/gen/mirrorPlane';
import { reflectPlanes } from '../src/gen/mods';
import { mirrorEdit } from '../src/gen/sculpt';

const cellSet = (g: Grid): string[] => {
  const b = g.tight(); const out: string[] = [];
  if (!b) return out;
  for (let x = b.lo[0]; x <= b.hi[0]; x++) for (let y = b.lo[1]; y <= b.hi[1]; y++) for (let z = b.lo[2]; z <= b.hi[2]; z++) if (g.get(x, y, z) !== 0) out.push(`${x},${y},${z}`);
  return out.sort();
};
const list = (...c: number[][]): Grid => Grid.fromList(Int32Array.from(c.flat()));

describe('mirror plane convention', () => {
  it('round trips: plane <-> value <-> sum, half blocks included', () => {
    for (const pos of [-3, -1.5, -0.5, 0, 0.5, 1, 2.5, 7]) {
      expect(valueToPlane(planeToValue(pos))).toBe(pos);
      expect(sumToPlane(planeToSum(pos))).toBe(pos);
    }
    for (const v of [-7, -1, 0, 1, 2, 5, 14]) {
      expect(planeToValue(valueToPlane(v))).toBe(v);
      expect(sumToValue(valueToSum(v))).toBe(v);
      expect(planeToSum(valueToPlane(v))).toBe(valueToSum(v));
    }
  });
  it('plane position p = value / 2: value 0 swaps cell 0 and -1, value 2 swaps 0 and 1', () => {
    expect(planeToValue(0)).toBe(0);
    expect(planeToValue(1)).toBe(2);
    expect(planeToValue(0.5)).toBe(1);
  });
  it('sculpt symmetry through the shared helper equals reflectPlanes for every axis and plane', () => {
    for (const pos of [-2, -0.5, 0, 0.5, 1, 3]) {
      for (let axis = 0; axis < 3; axis++) {
        const c = [2, -1, 4];
        const after = list(c);
        const sums: (number | null)[] = [null, null, null];
        sums[axis] = planeToSum(pos);
        const sculpt = mirrorEdit(Grid.empty(), after, sums)!;
        const key = 'xyz'[axis] as 'x' | 'y' | 'z';
        const reflected = reflectPlanes(list(c), { [key]: planeToValue(pos) });
        expect(cellSet(sculpt)).toEqual(cellSet(reflected));
      }
    }
  });
});
