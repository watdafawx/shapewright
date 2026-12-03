import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { fitGenerate, type FitMode } from '../src/fit';
import { normalize } from '../src/gen';
import type { ShapeParams } from '../src/gen/types';

interface Case {
  type: string; size: number; values: Record<string, number>; orientation: ShapeParams['orientation'];
  hollow: boolean; text: string; mode: FitMode; cells: number[]; states: string[];
}
const cases = JSON.parse(readFileSync(new URL('../fixtures/fit.json', import.meta.url), 'utf8')) as Case[];
const family = { full: 'minecraft:stone_bricks', slab: 'minecraft:stone_brick_slab', stairs: 'minecraft:stone_brick_stairs' };

describe('Java continuous shape fitting', () => {
  for (const [index, c] of cases.entries()) it(`${index}: ${c.type}/${c.size}/${c.orientation}/${c.hollow}/${c.mode}`, () => {
    const p = normalize({ type: c.type, size: c.size, values: c.values, orientation: c.orientation,
      hollow: c.hollow, sizing: 'SCREEN', schematic: c.text, parts: [], centerBlock: '', path: [] });
    const grid = fitGenerate(p, c.mode, family), [sx, sy, sz] = grid.size;
    const cells: number[] = [], states: string[] = [];
    for (let y = 0; y < sy; y++) for (let z = 0; z < sz; z++) for (let x = 0; x < sx; x++) {
      const state = grid.voxels[x + sx * (z + sz * y)];
      if (!state) continue;
      cells.push(x + grid.origin[0], y + grid.origin[1], z + grid.origin[2]);
      states.push(grid.palette[state]);
    }
    expect(cells).toEqual(c.cells);
    expect(states).toEqual(c.states);
  });
});
